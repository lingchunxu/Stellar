package roro.stellar.server

import android.app.ActivityManager
import android.app.ActivityManagerHidden
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.RemoteException
import android.os.SystemClock
import android.text.TextUtils
import rikka.hidden.compat.ActivityManagerApis
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.adapter.ProcessObserverAdapter
import rikka.hidden.compat.adapter.UidObserverAdapter
import roro.stellar.StellarApiConstants.PERMISSION_KEY
import roro.stellar.StellarApiConstants.PERMISSION_STELLAR
import roro.stellar.StellarApiConstants.PERMISSIONS
import roro.stellar.server.ServerConstants.MANAGER_APPLICATION_ID
import roro.stellar.server.binder.BinderDistributor
import roro.stellar.server.shizuku.ShizukuApiConstants
import roro.stellar.server.util.Logger
import roro.stellar.server.util.PackageManagerCompat
import roro.stellar.server.util.ProviderDiscovery
import roro.stellar.server.util.UserHandleCompat.PER_USER_RANGE
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/**
 * 负责把服务端 Binder 推送给管理器以及声明了 Stellar / Shizuku 支持的应用。
 *
 * 功耗约束：系统会对全设备的 UID 状态变化回调我们的观察器，后台应用每分钟的
 * cached / active / idle 抖动可能有数百次。观察者回调运行在系统 Binder 线程上，
 * 因此回调里只做轻量合并排队，所有 PackageManager 查询、日志和 ContentProvider
 * 投递都在独立的 Dispatch 线程完成，并通过节流与在线客户端检查避免自激循环。
 */
object BinderSender {
    private val LOGGER = Logger("BinderSender")
    private var stellarService: StellarService? = null
    private var initialManagerUid: Int = -1

    /** 服务完成初始化并成功投递管理器 Binder 后才开启状态回调处理。 */
    @Volatile
    private var callbacksReady: Boolean = false

    private val dispatchThread by lazy(LazyThreadSafetyMode.NONE) {
        HandlerThread("StellarBinderDispatch").apply { start() }
    }
    private val dispatchHandler by lazy(LazyThreadSafetyMode.NONE) {
        Handler(dispatchThread.looper)
    }

    private val pendingLock = Any()
    private val pendingTasks = HashMap<Int, Runnable>()
    private val lastAttemptAt = ConcurrentHashMap<Int, Long>()
    private val supportCache = ConcurrentHashMap<Int, Pair<Long, Boolean>>()

    private const val DEBOUNCE_MS = 800L
    private const val MIN_ATTEMPT_INTERVAL_MS = 4_000L
    private const val MANAGER_MIN_ATTEMPT_INTERVAL_MS = 3_000L
    private const val SUPPORT_CACHE_TTL_MS = 60_000L

    private const val SHIZUKU_MANAGER_PERMISSION = "moe.shizuku.manager.permission.MANAGER"

    fun onServiceReady(configManager: ConfigManager) {
        callbacksReady = true
        dispatchHandler.post {
            try {
                sendBinderToAuthorizedRunningClients(configManager)
            } catch (tr: Throwable) {
                LOGGER.w(tr, "启动补发 Binder 失败")
            }
        }
    }

    fun register(stellarService: StellarService?) {
        BinderSender.stellarService = stellarService
        callbacksReady = false
        synchronized(pendingLock) {
            pendingTasks.values.forEach { dispatchHandler.removeCallbacks(it) }
            pendingTasks.clear()
        }
        lastAttemptAt.clear()
        supportCache.clear()

        val ai = PackageManagerCompat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, 0)
        if (ai != null) {
            initialManagerUid = ai.uid
            LOGGER.i("初始管理器 UID：%d", initialManagerUid)
        }

        try {
            ActivityManagerApis.registerProcessObserver(ProcessObserver())
        } catch (tr: Throwable) {
            LOGGER.e(tr, "注册进程观察者失败")
        }

        if (Build.VERSION.SDK_INT >= 26) {
            var flags =
                ActivityManagerHidden.UID_OBSERVER_GONE or ActivityManagerHidden.UID_OBSERVER_IDLE or ActivityManagerHidden.UID_OBSERVER_ACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                flags = flags or ActivityManagerHidden.UID_OBSERVER_CACHED
            }
            try {
                ActivityManagerApis.registerUidObserver(
                    UidObserver(),
                    flags,
                    ActivityManagerHidden.PROCESS_STATE_UNKNOWN,
                    null
                )
            } catch (tr: Throwable) {
                LOGGER.e(tr, "注册 UID 观察者失败")
            }
        }
    }

    fun sendBinderToAuthorizedRunningClients(configManager: ConfigManager) {
        val runningProcesses = getRunningAppProcesses()
        if (runningProcesses.isEmpty()) {
            LOGGER.w("启动补发 Binder：未获取到正在运行的进程")
            return
        }

        val handledUids = HashSet<Int>()
        for (process in runningProcesses) {
            val uid = process.uid
            if (!handledUids.add(uid)) continue

            val entry = configManager.find(uid) ?: continue
            if (entry.permissions.none { it.value == ConfigManager.FLAG_GRANTED }) {
                continue
            }

            try {
                LOGGER.i(
                    "启动补发 Binder：向已运行且已授权的 uid=%d 发送 Binder，process=%s",
                    uid,
                    process.processName
                )
                sendBinder(uid, process.pid, force = true)
            } catch (tr: Throwable) {
                LOGGER.w(tr, "启动补发 Binder：uid=%d 发送失败", uid)
            }
        }
    }

    private fun scheduleUidCheck(uid: Int) {
        if (!callbacksReady) return
        synchronized(pendingLock) {
            pendingTasks[uid]?.let { dispatchHandler.removeCallbacks(it) }
            val task = object : Runnable {
                override fun run() {
                    synchronized(pendingLock) {
                        pendingTasks.remove(uid)
                    }
                    try {
                        handleUid(uid)
                    } catch (t: Throwable) {
                        LOGGER.e(t, "处理 UID %d 状态变化异常", uid)
                    }
                }
            }
            pendingTasks[uid] = task
            dispatchHandler.postDelayed(task, DEBOUNCE_MS)
        }
    }

    private fun cancelUidCheck(uid: Int) {
        synchronized(pendingLock) {
            pendingTasks.remove(uid)?.let { dispatchHandler.removeCallbacks(it) }
        }
    }

    private fun handleUid(uid: Int) {
        if (!callbacksReady) return

        if (isManagerUid(uid)) {
            if (initialManagerUid != -1) {
                val ai = PackageManagerCompat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, 0)
                if (ai != null && ai.uid != initialManagerUid) {
                    LOGGER.w("检测到管理器 UID 变化：%d -> %d，退出服务", initialManagerUid, ai.uid)
                    exitProcess(ServerConstants.MANAGER_APP_NOT_FOUND)
                }
            }
            // 管理器已经持有有效 Binder 时，绝不再通过 ContentProvider 唤醒或发送 Binder，
            // 否则管理器进程被唤醒 → cached=false → 再次发送 Binder，形成自激循环。
            if (stellarService?.hasAttachedManagerClient(uid) == true) return
            if (!throttle(uid, MANAGER_MIN_ATTEMPT_INTERVAL_MS)) return
            sendBinder(uid, -1)
            return
        }

        if (!shouldHandleUid(uid)) return
        // 已有活跃客户端持有 Binder 时不需要重复投递，避免反复唤醒其 Provider。
        if (stellarService?.hasLiveClient(uid) == true) return
        if (!throttle(uid, MIN_ATTEMPT_INTERVAL_MS)) return
        sendBinder(uid, -1)
    }

    private fun throttle(uid: Int, intervalMs: Long): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = lastAttemptAt[uid] ?: return markAttempt(uid, now)
        if (now - last < intervalMs) return false
        return markAttempt(uid, now)
    }

    private fun markAttempt(uid: Int, now: Long): Boolean {
        lastAttemptAt[uid] = now
        return true
    }

    private fun isManagerUid(uid: Int): Boolean =
        stellarService?.permissionEnforcer?.isManager(
            roro.stellar.server.communication.CallerContext(uid, 0)
        ) == true

    private fun isConfiguredUid(uid: Int): Boolean =
        stellarService?.configManagerForBinderSender?.find(uid)?.permissions?.isNotEmpty() == true

    /** 判断 UID 下是否有声明 Stellar/Shizuku 支持的应用（元数据或 Provider），带缓存。 */
    private fun hasDeclaredSupport(uid: Int): Boolean {
        val now = SystemClock.elapsedRealtime()
        val cached = supportCache[uid]
        if (cached != null && now - cached.first < SUPPORT_CACHE_TTL_MS) return cached.second

        var supported = false
        try {
            val userId = uid / PER_USER_RANGE
            for (packageName in PackageManagerApis.getPackagesForUidNoThrow(uid)) {
                val pi = PackageManagerCompat.getPackageInfo(
                    packageName,
                    (PackageManager.GET_META_DATA or PackageManager.GET_PROVIDERS).toLong(),
                    userId
                ) ?: continue
                if (ProviderDiscovery.hasStellarProvider(pi) ||
                    ProviderDiscovery.hasShizukuProvider(pi)
                ) {
                    supported = true
                    break
                }
                val metaData = pi.applicationInfo?.metaData ?: continue
                val declared = metaData.getString(PERMISSION_KEY, "")
                    .split(",").map { it.trim() }
                if (declared.any { PERMISSIONS.contains(it) }) {
                    supported = true
                    break
                }
                if (metaData.getBoolean(ShizukuApiConstants.META_DATA_KEY, false) ||
                    metaData.getString(ShizukuApiConstants.META_DATA_KEY)
                        ?.equals("true", ignoreCase = true) == true
                ) {
                    supported = true
                    break
                }
            }
        } catch (_: Throwable) {
            supported = true // 查询失败时不丢弃投递机会
        }
        supportCache[uid] = now to supported
        return supported
    }

    private fun shouldHandleUid(uid: Int): Boolean =
        isManagerUid(uid) || isConfiguredUid(uid) || hasDeclaredSupport(uid)

    @Throws(RemoteException::class)
    private fun sendBinder(uid: Int, pid: Int, force: Boolean = false) {
        if (!force) {
            if (isManagerUid(uid) && stellarService?.hasAttachedManagerClient(uid) == true) return
            if (!isManagerUid(uid) && stellarService?.hasLiveClient(uid) == true) return
        }

        val packages = PackageManagerApis.getPackagesForUidNoThrow(uid)
        if (packages.isEmpty()) {
            LOGGER.v("sendBinder：uid=%d 没有关联包名", uid)
            return
        }

        LOGGER.i("sendBinder：准备向 uid=%d, pid=%d 发送 Binder，packages=%s", uid, pid, TextUtils.join(", ", packages))

        val userId = uid / PER_USER_RANGE
        for (packageName in packages) {
            try {
                val pi = PackageManagerCompat.getPackageInfo(
                    packageName,
                    (PackageManager.GET_META_DATA or PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS).toLong(),
                    userId
                )

                if (pi == null) {
                    LOGGER.w("sendBinder：无法获取包信息：%s", packageName)
                    continue
                }

                if (pi.applicationInfo == null) {
                    LOGGER.w("sendBinder：applicationInfo 为 null：%s", packageName)
                    continue
                }

                if (pi.packageName == MANAGER_APPLICATION_ID) {
                    LOGGER.i("sendBinder：向管理器发送 Binder：%s", packageName)
                    BinderDistributor.sendBinderToManager(stellarService, userId)
                    return
                }

                val hasStellarProvider = ProviderDiscovery.hasStellarProvider(pi)
                val hasShizukuProvider = ProviderDiscovery.hasShizukuProvider(pi)
                val metaData = pi.applicationInfo!!.metaData
                if (metaData != null) {
                    val permissions = metaData.getString(PERMISSION_KEY, "")
                    val declaredPermissions = permissions.split(",").map { it.trim() }
                    if (declaredPermissions.contains(PERMISSION_STELLAR) || hasStellarProvider) {
                        LOGGER.i("sendBinder：向用户应用发送 Stellar Binder：%s", packageName)
                        val sent = BinderDistributor.sendBinderToUserApp(stellarService, packageName, userId)
                        if (sent) return
                        LOGGER.v("sendBinder：向 %s 发送 Stellar Binder 失败，继续尝试同 UID 的其他包", packageName)
                        continue
                    }

                    val shizukuSupport =
                        metaData.getBoolean(ShizukuApiConstants.META_DATA_KEY, false) ||
                            metaData.getString(ShizukuApiConstants.META_DATA_KEY)
                                ?.equals("true", ignoreCase = true) == true ||
                            hasShizukuProvider

                    if (shizukuSupport) {
                        if (pi.requestedPermissions?.contains(SHIZUKU_MANAGER_PERMISSION) == true) {
                            LOGGER.i("sendBinder：跳过 Shizuku 管理器：%s", packageName)
                            continue
                        }

                        LOGGER.i("sendBinder：向应用发送 Shizuku Binder：%s", packageName)
                        val sent = BinderDistributor.sendShizukuBinderToUserApp(
                            stellarService?.shizukuServiceIntercept,
                            packageName,
                            userId
                        )
                        if (sent) return
                        LOGGER.v("sendBinder：向 %s 发送 Shizuku Binder 失败，继续尝试同 UID 的其他包", packageName)
                        continue
                    }
                } else {
                    if (hasStellarProvider) {
                        val sent = BinderDistributor.sendBinderToUserApp(stellarService, packageName, userId)
                        if (sent) return
                        continue
                    }
                    if (hasShizukuProvider) {
                        if (pi.requestedPermissions?.contains(SHIZUKU_MANAGER_PERMISSION) == true) {
                            continue
                        }
                        val sent = BinderDistributor.sendShizukuBinderToUserApp(
                            stellarService?.shizukuServiceIntercept,
                            packageName,
                            userId
                        )
                        if (sent) return
                        continue
                    }
                }
            } catch (t: Throwable) {
                LOGGER.e(t, "sendBinder：处理包 %s 时异常，继续下一个包", packageName)
            }
        }

        LOGGER.v("sendBinder：uid=%d 没有可投递的包，未发送 Binder", uid)
    }

    @Suppress("UNCHECKED_CAST")
    private fun getRunningAppProcesses(): List<ActivityManager.RunningAppProcessInfo> {
        return try {
            val service = ActivityManager::class.java
                .getDeclaredMethod("getService")
                .invoke(null)
            val method = service.javaClass.methods.firstOrNull {
                it.name == "getRunningAppProcesses" && it.parameterTypes.isEmpty()
            } ?: return emptyList()
            method.invoke(service) as? List<ActivityManager.RunningAppProcessInfo> ?: emptyList()
        } catch (tr: Throwable) {
            LOGGER.w(tr, "启动补发 Binder：获取正在运行的进程失败")
            emptyList()
        }
    }

    private class ProcessObserver : ProcessObserverAdapter() {
        @Throws(RemoteException::class)
        override fun onForegroundActivitiesChanged(
            pid: Int,
            uid: Int,
            foregroundActivities: Boolean
        ) {
            // 回调只排队合并，不在系统 Binder 线程做查询或投递。
            if (foregroundActivities) scheduleUidCheck(uid)
        }

        override fun onProcessDied(pid: Int, uid: Int) {
            // 进程死亡后由系统 cached/active/gone 回调驱动下一次检查，这里不做投递。
        }

        @Throws(RemoteException::class)
        override fun onProcessStateChanged(pid: Int, uid: Int, procState: Int) {
            // 进程状态变化非常频繁，统一合并到后台任务中评估。
            scheduleUidCheck(uid)
        }
    }

    private class UidObserver : UidObserverAdapter() {
        @Throws(RemoteException::class)
        override fun onUidActive(uid: Int) {
            scheduleUidCheck(uid)
        }

        @Throws(RemoteException::class)
        override fun onUidCachedChanged(uid: Int, cached: Boolean) {
            // 只在取消缓存（进程活跃）时检查，进入 cached 时不触发投递。
            if (!cached) scheduleUidCheck(uid)
        }

        @Throws(RemoteException::class)
        override fun onUidIdle(uid: Int, disabled: Boolean) {
            // UID 进入 idle 是要让系统休眠，绝不能反过来投递 Binder 或唤醒其 Provider。
        }

        @Throws(RemoteException::class)
        override fun onUidGone(uid: Int, disabled: Boolean) {
            cancelUidCheck(uid)
            lastAttemptAt.remove(uid)
            supportCache.remove(uid)

            if (!callbacksReady || !isManagerUid(uid)) return
            LOGGER.i("管理器 UID gone（uid=%d），2 秒后检查管理器是否卸载", uid)
            dispatchHandler.postDelayed({
                val ai = PackageManagerCompat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, 0)
                if (ai == null) {
                    LOGGER.w("管理器应用已卸载，退出服务")
                    exitProcess(ServerConstants.MANAGER_APP_NOT_FOUND)
                }
            }, 2000)
        }
    }

}
