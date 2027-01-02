package roro.stellar.server

import android.app.ActivityManager
import android.app.ActivityManagerHidden
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.RemoteException
import android.os.SystemClock
import rikka.hidden.compat.ActivityManagerApis
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.adapter.ProcessObserverAdapter
import rikka.hidden.compat.adapter.UidObserverAdapter
import roro.stellar.StellarApiConstants.PERMISSION_KEY
import roro.stellar.StellarApiConstants.PERMISSION_STELLAR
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
 * 后台合并与节流的 Binder 分发器：
 * - 不在系统回调线程做 PackageManager/ContentProvider 投递，全部丢到专用后台 Handler；
 * - onUidIdle 不做任何投递或唤醒，让休眠应用正常休眠；
 * - 不用静态「占坑」UID/PID 列表，改用在线客户端存活检查 + 最小重试间隔去重，避免漏投；
 * - 只对配置过或声明支持的应用投递，常规应用状态抖动不触发 PackageManager 查询与日志刷屏。
 */
object BinderSender {
    private val LOGGER = Logger("BinderSender")
    private var stellarService: StellarService? = null
    private var initialManagerUid: Int = -1

    private val dispatchThread by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        HandlerThread("StellarBinderDispatch").apply { start() }
    }
    private val dispatchHandler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Handler(dispatchThread.looper)
    }

    private val pendingLock = Any()
    private val pendingTasks = HashMap<Int, Runnable>()
    private val lastAttemptAt = ConcurrentHashMap<Int, Long>()
    private val lastDeliveredAt = ConcurrentHashMap<Int, Long>()
    private val failureCounts = ConcurrentHashMap<Int, Int>()
    private val supportCache = ConcurrentHashMap<Int, Pair<Long, Boolean>>()

    @Volatile
    private var lastManagerUidCheckAt: Long = 0L

    private const val DEBOUNCE_MS = 1_000L
    private const val MIN_ATTEMPT_INTERVAL_MS = 5_000L
    private const val MIN_REDELIVER_INTERVAL_MS = 20_000L
    private const val MANAGER_MIN_INTERVAL_MS = 10_000L
    private const val SUPPORT_CACHE_TTL_MS = 120_000L
    private const val FAILURE_BACKOFF_MAX_MS = 60_000L
    private const val MAX_TASKS = 128
    private const val CACHE_CLEANUP_SIZE = 256
    private const val MANAGER_UID_CHECK_INTERVAL_MS = 30_000L
    private const val SHIZUKU_MANAGER_PERMISSION = "moe.shizuku.manager.permission.MANAGER"

    fun register(stellarService: StellarService?) {
        BinderSender.stellarService = stellarService
        synchronized(pendingLock) {
            pendingTasks.values.forEach { dispatchHandler.removeCallbacks(it) }
            pendingTasks.clear()
        }
        lastAttemptAt.clear()
        lastDeliveredAt.clear()
        failureCounts.clear()
        supportCache.clear()
        lastManagerUidCheckAt = 0L

        val ai = PackageManagerCompat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, 0)
        if (ai != null) {
            initialManagerUid = ai.uid
        }

        try {
            ActivityManagerApis.registerProcessObserver(ProcessObserver())
        } catch (tr: Throwable) {
            LOGGER.e(tr, "注册进程观察者失败")
        }

        if (Build.VERSION.SDK_INT >= 26) {
            var flags = ActivityManagerHidden.UID_OBSERVER_GONE or ActivityManagerHidden.UID_OBSERVER_ACTIVE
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
        dispatchHandler.post {
            try {
                val runningProcesses = getRunningAppProcesses()
                if (runningProcesses.isEmpty()) return@post
                val handledUids = HashSet<Int>()
                for (process in runningProcesses) {
                    val uid = process.uid
                    if (!handledUids.add(uid)) continue
                    val entry = configManager.find(uid) ?: continue
                    if (entry.permissions.none { it.value == ConfigManager.FLAG_GRANTED }) continue
                    sendBinder(uid, process.pid, force = true)
                    lastDeliveredAt[uid] = SystemClock.elapsedRealtime()
                }
            } catch (tr: Throwable) {
                LOGGER.w(tr, "启动补发 Binder 失败")
            }
        }
    }

    private fun scheduleUidCheck(uid: Int) {
        if (uid < 0) return
        synchronized(pendingLock) {
            // 已有待执行任务时直接合并（不反复顺延，避免持续抖动导致饥饿漏投）
            if (pendingTasks.containsKey(uid)) return
            if (pendingTasks.size >= MAX_TASKS) return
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
        if (isManagerUid(uid)) {
            val now = SystemClock.elapsedRealtime()
            if (initialManagerUid != -1 && now - lastManagerUidCheckAt >= MANAGER_UID_CHECK_INTERVAL_MS) {
                lastManagerUidCheckAt = now
                val ai = PackageManagerCompat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, 0)
                if (ai != null && ai.uid != initialManagerUid) {
                    LOGGER.w("检测到管理器 UID 变化：%d -> %d，退出服务", initialManagerUid, ai.uid)
                    exitProcess(ServerConstants.MANAGER_APP_NOT_FOUND)
                }
            }
            // 管理器已持有 Binder 时绝不通过 ContentProvider 唤醒它
            if (stellarService?.hasAttachedManagerClient(uid) == true) return
            if (!throttle(uid, MANAGER_MIN_INTERVAL_MS)) return
            sendBinder(uid, -1, force = true)
            return
        }

        if (stellarService?.hasLiveClientForSender(uid) == true) return
        if (!shouldHandleUid(uid)) return

        val now = SystemClock.elapsedRealtime()
        val baseInterval = if (lastDeliveredAt.containsKey(uid)) MIN_REDELIVER_INTERVAL_MS else MIN_ATTEMPT_INTERVAL_MS
        val failures = failureCounts[uid] ?: 0
        val backoff = if (failures > 0) {
            val shift = (failures - 1).coerceAtMost(4)
            (MIN_ATTEMPT_INTERVAL_MS shl shift).coerceAtMost(FAILURE_BACKOFF_MAX_MS)
        } else {
            0L
        }
        val interval = (baseInterval + backoff).coerceAtMost(FAILURE_BACKOFF_MAX_MS)
        if (!throttle(uid, interval)) return

        if (sendBinder(uid, -1, force = false)) {
            lastDeliveredAt[uid] = now
            failureCounts.remove(uid)
        } else {
            failureCounts[uid] = failures + 1
        }
        pruneCachesIfNeeded(now)
    }

    private fun throttle(uid: Int, intervalMs: Long): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = lastAttemptAt[uid]
        if (last != null && now - last < intervalMs) return false
        lastAttemptAt[uid] = now
        return true
    }

    private fun pruneCachesIfNeeded(now: Long) {
        if (lastAttemptAt.size > CACHE_CLEANUP_SIZE) {
            val cutoff = now - 300_000L
            lastAttemptAt.entries.removeAll { it.value < cutoff }
            lastDeliveredAt.entries.removeAll { it.value < cutoff }
        }
        if (supportCache.size > CACHE_CLEANUP_SIZE) {
            supportCache.entries.removeAll { now - it.value.first >= SUPPORT_CACHE_TTL_MS }
        }
    }

    private fun isManagerUid(uid: Int): Boolean =
        stellarService?.permissionEnforcer?.isManager(
            roro.stellar.server.communication.CallerContext(uid, 0)
        ) == true

    private fun isConfiguredTarget(uid: Int): Boolean {
        val entry = stellarService?.configManagerForSender?.find(uid) ?: return false
        return entry.permissions.isNotEmpty()
    }

    private fun shouldHandleUid(uid: Int): Boolean {
        if (isConfiguredTarget(uid)) return true
        val now = SystemClock.elapsedRealtime()
        val cached = supportCache[uid]
        if (cached != null && now - cached.first < SUPPORT_CACHE_TTL_MS) return cached.second
        val supported = hasDeclaredSupportUncached(uid)
        supportCache[uid] = now to supported
        return supported
    }

    private fun hasDeclaredSupportUncached(uid: Int): Boolean {
        return try {
            val packages = PackageManagerApis.getPackagesForUidNoThrow(uid)
            if (packages.isEmpty()) return false
            val userId = uid / PER_USER_RANGE
            for (packageName in packages) {
                val pi = PackageManagerCompat.getPackageInfo(
                    packageName,
                    (PackageManager.GET_META_DATA or PackageManager.GET_PROVIDERS).toLong(),
                    userId
                ) ?: continue
                if (ProviderDiscovery.hasStellarProvider(pi) || ProviderDiscovery.hasShizukuProvider(pi)) {
                    return true
                }
                val metaData = pi.applicationInfo?.metaData ?: continue
                if (metaData.getBoolean(ShizukuApiConstants.META_DATA_KEY, false) ||
                    metaData.getString(ShizukuApiConstants.META_DATA_KEY)?.equals("true", ignoreCase = true) == true
                ) {
                    return true
                }
                val declared = metaData.getString(PERMISSION_KEY, "")
                    .split(",").map { it.trim() }
                if (declared.contains(PERMISSION_STELLAR)) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun sendBinder(uid: Int, pid: Int, force: Boolean): Boolean {
        if (!force) {
            if (isManagerUid(uid)) {
                if (stellarService?.hasAttachedManagerClient(uid) == true) return false
            } else if (stellarService?.hasLiveClientForSender(uid) == true) {
                return false
            }
        }

        val packages = PackageManagerApis.getPackagesForUidNoThrow(uid)
        if (packages.isEmpty()) return false

        val userId = uid / PER_USER_RANGE
        for (packageName in packages) {
            try {
                val pi = PackageManagerCompat.getPackageInfo(
                    packageName,
                    (PackageManager.GET_META_DATA or PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS).toLong(),
                    userId
                ) ?: continue
                val appInfo = pi.applicationInfo ?: continue

                if (pi.packageName == MANAGER_APPLICATION_ID) {
                    val sent = BinderDistributor.sendBinderToManager(stellarService, userId)
                    if (sent) return true
                    continue
                }

                val hasStellarProvider = ProviderDiscovery.hasStellarProvider(pi)
                val hasShizukuProvider = ProviderDiscovery.hasShizukuProvider(pi)
                val metaData = appInfo.metaData

                if (metaData != null) {
                    val declared = metaData.getString(PERMISSION_KEY, "")
                        .split(",").map { it.trim() }
                    if (declared.contains(PERMISSION_STELLAR) || hasStellarProvider) {
                        val sent = BinderDistributor.sendBinderToUserApp(stellarService, packageName, userId)
                        if (sent) return true
                        continue
                    }
                    val shizukuSupport =
                        metaData.getBoolean(ShizukuApiConstants.META_DATA_KEY, false) ||
                            metaData.getString(ShizukuApiConstants.META_DATA_KEY)?.equals("true", ignoreCase = true) == true ||
                            hasShizukuProvider
                    if (shizukuSupport) {
                        if (pi.requestedPermissions?.contains(SHIZUKU_MANAGER_PERMISSION) == true) continue
                        val sent = BinderDistributor.sendShizukuBinderToUserApp(
                            stellarService?.shizukuServiceIntercept, packageName, userId
                        )
                        if (sent) return true
                        continue
                    }
                } else {
                    if (hasStellarProvider) {
                        val sent = BinderDistributor.sendBinderToUserApp(stellarService, packageName, userId)
                        if (sent) return true
                        continue
                    }
                    if (hasShizukuProvider) {
                        if (pi.requestedPermissions?.contains(SHIZUKU_MANAGER_PERMISSION) == true) continue
                        val sent = BinderDistributor.sendShizukuBinderToUserApp(
                            stellarService?.shizukuServiceIntercept, packageName, userId
                        )
                        if (sent) return true
                        continue
                    }
                }
            } catch (t: Throwable) {
                LOGGER.w(t, "sendBinder：处理包 %s 时异常，继续下一个包", packageName)
            }
        }
        return false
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
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private class ProcessObserver : ProcessObserverAdapter() {
        override fun onForegroundActivitiesChanged(pid: Int, uid: Int, foregroundActivities: Boolean) {
            if (foregroundActivities) scheduleUidCheck(uid)
        }

        override fun onProcessDied(pid: Int, uid: Int) {
            // 清理失败计数让冷启动进程首次投递不被退避影响
            failureCounts.remove(uid)
        }

        override fun onProcessStateChanged(pid: Int, uid: Int, procState: Int) {
            scheduleUidCheck(uid)
        }
    }

    private class UidObserver : UidObserverAdapter() {
        override fun onUidActive(uid: Int) {
            scheduleUidCheck(uid)
        }

        override fun onUidCachedChanged(uid: Int, cached: Boolean) {
            if (!cached) scheduleUidCheck(uid)
        }

        override fun onUidIdle(uid: Int, disabled: Boolean) {
            // 空闲是进入休眠的信号，绝不反向投递唤醒
        }

        override fun onUidGone(uid: Int, disabled: Boolean) {
            cancelUidCheck(uid)
            supportCache.remove(uid)
            failureCounts.remove(uid)
            lastDeliveredAt.remove(uid)

            if (!isManagerUid(uid)) return
            LOGGER.d("管理器 UID gone（uid=%d），2 秒后检查是否卸载", uid)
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
