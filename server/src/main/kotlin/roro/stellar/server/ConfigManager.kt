package roro.stellar.server

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import rikka.hidden.compat.ActivityManagerApis
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.UserManagerApis
import roro.stellar.StellarApiConstants.PERMISSIONS
import roro.stellar.StellarApiConstants.PERMISSION_KEY
import roro.stellar.StellarApiConstants.PERMISSION_STELLAR
import roro.stellar.server.StellarConfig.PackageEntry
import roro.stellar.server.api.IContentProviderUtils
import roro.stellar.server.ktx.workerHandler
import roro.stellar.server.shizuku.ShizukuApiConstants
import roro.stellar.server.util.Logger
import roro.stellar.server.util.PackageManagerCompat
import roro.stellar.server.util.ProviderDiscovery
import roro.stellar.server.util.UserHandleCompat

class ConfigManager {

    private val mWriteRunner: Runnable = Runnable { saveToManagerSnapshot() }

    private val config: StellarConfig
    private val configLoadedFromManager: Boolean
    val packages: MutableMap<Int, PackageEntry>
        get() = synchronized(this) { LinkedHashMap(config.packages) }

    init {
        val loadResult = loadFromManagerWithStatus()
        this.config = loadResult.first
        this.configLoadedFromManager = loadResult.second

        var changed = false

        for (entry in LinkedHashMap(config.packages)) {

            val packages = PackageManagerApis.getPackagesForUidNoThrow(entry.key)
            if (packages.isEmpty()) {
                LOGGER.i("remove config for uid %d since it has gone", entry.key)
                config.packages.remove(entry.key)
                changed = true
                continue
            }

            var needRemoving = true

            for (packageName in entry.value.packages) {
                if (packages.contains(packageName)) {
                    needRemoving = false
                    break
                }
            }

            val rawSize = entry.value.packages.size
            val s = LinkedHashSet(entry.value.packages)
            entry.value.packages.clear()
            entry.value.packages.addAll(s)
            val shrunkSize = entry.value.packages.size
            if (shrunkSize < rawSize) {
                LOGGER.w("entry.packages has duplicate! Shrunk. (%d -> %d)", rawSize, shrunkSize)
            }

            if (needRemoving) {
                LOGGER.i("remove config for uid %d since the packages for it changed", entry.key)
                config.packages.remove(entry.key)
                changed = true
            }
        }

        if (changed && configLoadedFromManager) {
            scheduleWriteLocked()
        }

        // 开机后系统繁忙时，遍历所有用户和已安装应用会阻塞数十秒，
        // 导致管理器在「等待 Binder 响应」阶段一直等不到服务。
        // 配置已从管理器加载完成，先让服务就绪并投递 Binder，包扫描放到后台。
        workerHandler.post { refreshPackageConfig() }
    }

    /**
     * 后台扫描已安装应用，自动补充声明了 Stellar 权限或 Provider 的应用配置，
     * 并重新计算每个配置条目的权限集合。
     *
     * 耗时的 PackageManager 查询都在锁外完成，只有结果合并时才持有锁，
     * 避免阻塞其它线程的权限查询。
     */
    private fun refreshPackageConfig() {
        val discovered = LinkedHashMap<Int, MutableList<String>>()
        try {
            for (userId in UserManagerApis.getUserIdsNoThrow()) {
                for (pi in PackageManagerCompat.getInstalledPackagesNoThrow(
                    (PackageManager.MATCH_ALL or PackageManager.GET_META_DATA or PackageManager.GET_PROVIDERS).toLong(),
                    userId
                )) {
                    if (
                        pi == null ||
                        pi.applicationInfo == null ||
                        (
                            pi.applicationInfo!!.metaData
                                ?.getString(PERMISSION_KEY, "")
                                ?.split(",")
                                ?.map { it.trim() }
                                ?.any { PERMISSIONS.contains(it) } != true &&
                                !ProviderDiscovery.hasStellarProvider(pi)
                        ) ||
                        pi.packageName == ServerConstants.MANAGER_APPLICATION_ID
                    ) {
                        continue
                    }

                    val uid = pi.applicationInfo!!.uid
                    val list = discovered.getOrPut(uid) { ArrayList() }
                    if (!list.contains(pi.packageName)) {
                        list.add(pi.packageName)
                    }
                }
            }
        } catch (tr: Throwable) {
            LOGGER.w(tr, "后台扫描已安装应用失败")
        }

        val snapshot = synchronized(this) { LinkedHashMap(config.packages) }
        val allUids = LinkedHashSet<Int>()
        allUids.addAll(snapshot.keys)
        allUids.addAll(discovered.keys)

        val permissionsByUid = HashMap<Int, Set<String>>()
        for (uid in allUids) {
            val permissions = LinkedHashSet<String>()
            try {
                val packages = PackageManagerApis.getPackagesForUidNoThrow(uid)
                for (packageName in packages) {
                    val applicationInfo = PackageManagerCompat.getApplicationInfo(
                        packageName, PackageManager.GET_META_DATA.toLong(),
                        UserHandleCompat.getUserId(uid)
                    ) ?: continue
                    for (permission in (applicationInfo.metaData?.getString(PERMISSION_KEY, "")
                        ?: "").split(",").map { it.trim() }) {
                        if (PERMISSIONS.contains(permission)) {
                            permissions.add(permission)
                        }
                    }
                    val packageInfo = PackageManagerCompat.getPackageInfo(
                        packageName,
                        (PackageManager.GET_META_DATA or PackageManager.GET_PROVIDERS).toLong(),
                        UserHandleCompat.getUserId(uid)
                    )
                    if (
                        applicationInfo.metaData?.getBoolean(ShizukuApiConstants.META_DATA_KEY, false) == true ||
                        packageInfo?.let { ProviderDiscovery.hasShizukuProvider(it) } == true
                    ) {
                        permissions.add("shizuku")
                    }
                }
            } catch (tr: Throwable) {
                LOGGER.w(tr, "后台刷新 uid=%d 的权限失败", uid)
                continue
            }
            permissionsByUid[uid] = permissions
        }

        synchronized(this) {
            var changed = false
            for ((uid, packages) in discovered) {
                val entry = findLocked(uid)
                if (entry == null) {
                    val newEntry = PackageEntry()
                    newEntry.permissions[PERMISSION_STELLAR] = FLAG_ASK
                    newEntry.packages.addAll(packages)
                    config.packages[uid] = newEntry
                    changed = true
                } else {
                    for (packageName in packages) {
                        if (!entry.packages.contains(packageName)) {
                            entry.packages.add(packageName)
                            changed = true
                        }
                    }
                }
            }

            for ((uid, permissions) in permissionsByUid) {
                val entry = findLocked(uid) ?: continue
                val permissionsToRemove = entry.permissions.keys.filter { it !in permissions }
                for (permissionKey in permissionsToRemove) {
                    entry.permissions.remove(permissionKey)
                    changed = true
                }
                for (permission in permissions) {
                    if (entry.permissions[permission] == null) {
                        entry.permissions[permission] = FLAG_ASK
                        changed = true
                    }
                }
            }

            if (changed && configLoadedFromManager) {
                scheduleWriteLocked()
            }
        }
    }

    private fun saveToManagerSnapshot() {
        val json = synchronized(this) { GSON_OUT.toJson(config) }
        saveToManagerJson(json)
    }

    private fun scheduleWriteLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (workerHandler.hasCallbacks(mWriteRunner)) {
                return
            }
        } else {
            workerHandler.removeCallbacks(mWriteRunner)
        }
        workerHandler.postDelayed(mWriteRunner, WRITE_DELAY)
    }

    private fun findLocked(uid: Int): PackageEntry? {
        return config.packages[uid]
    }

    fun find(uid: Int): PackageEntry? {
        synchronized(this) {
            return findLocked(uid)
        }
    }

    fun getPermissionFlag(uid: Int, permission: String): Int {
        synchronized(this) {
            return findLocked(uid)?.permissions?.get(permission) ?: FLAG_ASK
        }
    }

    fun findOldConfigByPackageName(currentUid: Int, packageName: String): Pair<Int, PackageEntry>? {
        synchronized(this) {
            for ((uid, entry) in config.packages) {
                if (uid == currentUid) {
                    continue
                }
                if (entry.packages.contains(packageName)) {
                    return Pair(uid, entry)
                }
            }
            return null
        }
    }

    fun createConfigWithAllPermissions(uid: Int, packageName: String) {
        synchronized(this) {
            val userId = UserHandleCompat.getUserId(uid)
            val applicationInfo = PackageManagerCompat.getApplicationInfo(
                packageName,
                PackageManager.GET_META_DATA.toLong(),
                userId
            )

            if (applicationInfo == null) {
                LOGGER.w("无法获取应用信息: %s, 使用默认权限", packageName)
                val packages = mutableListOf(packageName)
                updateLocked(uid, packages)
                return
            }

            val declaredPermissions = LinkedHashSet<String>()
            val metaDataPermissions = applicationInfo.metaData?.getString(PERMISSION_KEY, "") ?: ""
            for (permission in metaDataPermissions.split(",").map { it.trim() }) {
                if (PERMISSIONS.contains(permission)) {
                    declaredPermissions.add(permission)
                }
            }

            LOGGER.i("应用 %s 声明的权限: %s", packageName, declaredPermissions.toString())

            val entry = PackageEntry()
            entry.packages.add(packageName)

            for (permission in declaredPermissions) {
                entry.permissions[permission] = FLAG_ASK
            }

            if (entry.permissions.isEmpty()) {
                entry.permissions[PERMISSION_STELLAR] = FLAG_ASK
            }

            config.packages[uid] = entry
            scheduleWriteLocked()

            LOGGER.i("已创建配置: uid=%d, package=%s, permissions=%s",
                uid, packageName, entry.permissions.toString())
        }
    }

    private fun updateLocked(
        uid: Int,
        packages: MutableList<String>?
    ) {
        var entry = findLocked(uid)
        if (entry == null) {
            entry = PackageEntry()
            entry.permissions[PERMISSION_STELLAR] = FLAG_ASK
            config.packages[uid] = entry
        }
        if (packages != null) {
            for (packageName in packages) {
                if (entry.packages.contains(packageName)) {
                    continue
                }
                entry.packages.add(packageName)
            }
        }
        scheduleWriteLocked()
    }

    fun update(
        uid: Int,
        packages: MutableList<String>?
    ) {
        synchronized(this) {
            updateLocked(uid, packages)
        }
    }

    private fun updatePermissionLocked(uid: Int, permission: String, newFlag: Int) {
        var entry = findLocked(uid)
        if (entry == null) {
            entry = PackageEntry()
            val packages = PackageManagerApis.getPackagesForUidNoThrow(uid)
            entry.packages.addAll(packages)
            config.packages[uid] = entry
            LOGGER.i("为 uid=%d 创建新配置以保存权限 %s", uid, permission)
        } else if (entry.packages.isEmpty()) {
            entry.packages.addAll(PackageManagerApis.getPackagesForUidNoThrow(uid))
            LOGGER.i("为 uid=%d 的权限配置补全包名: %s", uid, entry.packages.toString())
        }
        entry.permissions[permission] = newFlag
        scheduleWriteLocked()
    }

    fun updatePermission(uid: Int, permission: String, newFlag: Int) {
        synchronized(this) {
            updatePermissionLocked(uid, permission, newFlag)
        }
    }

    private fun removeLocked(uid: Int) {
        config.packages.remove(uid)
        scheduleWriteLocked()
    }

    fun remove(uid: Int) {
        synchronized(this) {
            removeLocked(uid)
        }
    }

    fun isShizukuCompatEnabled(): Boolean {
        synchronized(this) {
            return config.shizukuCompatEnabled
        }
    }

    fun setShizukuCompatEnabled(enabled: Boolean) {
        synchronized(this) {
            if (config.shizukuCompatEnabled != enabled) {
                config.shizukuCompatEnabled = enabled
                LOGGER.i("Shizuku 兼容层状态已更改: %s", if (enabled) "启用" else "禁用")
                scheduleWriteLocked()
            }
        }
    }

    fun isAccessibilityAutoStartEnabled(): Boolean {
        return try {
            val freshConfig = loadFromManager()
            freshConfig.accessibilityAutoStart
        } catch (_: Throwable) {
            false
        }
    }

    fun isDaemonEnabled(): Boolean {
        synchronized(this) {
            return config.daemonEnabled
        }
    }

    fun setDaemonEnabled(enabled: Boolean) {
        synchronized(this) {
            if (config.daemonEnabled != enabled) {
                config.daemonEnabled = enabled
                LOGGER.i("进程守护状态已更改: %s", if (enabled) "启用" else "禁用")
                scheduleWriteLocked()
            }
        }
    }

    fun getAdbTcpPort(): Int {
        synchronized(this) {
            return config.adbTcpPort
        }
    }

    fun getLogRetentionHours(): Int {
        synchronized(this) {
            return config.logRetentionHours
        }
    }

    fun getLogReportLevel(): Int {
        synchronized(this) {
            return config.logReportLevel
        }
    }

    fun setLogConfig(retentionHours: Int, reportLevel: Int) {
        val normalizedRetention = retentionHours.coerceAtLeast(0)
        val normalizedLevel = reportLevel.coerceIn(android.util.Log.VERBOSE, android.util.Log.ASSERT)
        synchronized(this) {
            if (config.logRetentionHours != normalizedRetention || config.logReportLevel != normalizedLevel) {
                config.logRetentionHours = normalizedRetention
                config.logReportLevel = normalizedLevel
                Logger.configure(normalizedRetention, normalizedLevel)
                LOGGER.i("日志配置已更改: retentionHours=%d, reportLevel=%d", normalizedRetention, normalizedLevel)
                scheduleWriteLocked()
            }
        }
    }

    companion object {
        private val LOGGER: Logger = Logger("ConfigManager")

        const val FLAG_ASK: Int = 0
        const val FLAG_GRANTED: Int = 1
        const val FLAG_DENIED: Int = 2

        private val GSON_IN: Gson = GsonBuilder().create()
        private val GSON_OUT: Gson = GsonBuilder()
            .setVersion(StellarConfig.LATEST_VERSION.toDouble())
            .create()

        private const val WRITE_DELAY = 1000L
        private const val MANAGER_PROVIDER = "${ServerConstants.MANAGER_APPLICATION_ID}.stellar"

        private fun callProvider(method: String, extras: Bundle?): Bundle? {
            val token: IBinder? = null
            var provider: android.content.IContentProvider? = null
            return try {
                provider = ActivityManagerApis.getContentProviderExternal(MANAGER_PROVIDER, 0, token, MANAGER_PROVIDER)
                    ?: return null
                IContentProviderUtils.callCompat(provider, null, MANAGER_PROVIDER, method, null, extras ?: Bundle())
            } catch (tr: Throwable) {
                LOGGER.e(tr, "ContentProvider 调用失败: %s", method)
                null
            } finally {
                if (provider != null) {
                    try { ActivityManagerApis.removeContentProviderExternal(MANAGER_PROVIDER, token) } catch (_: Throwable) {}
                }
            }
        }

        fun loadFromManagerWithStatus(): Pair<StellarConfig, Boolean> {
            return try {
                val reply = callProvider("loadConfig", null)
                if (reply == null) {
                    LOGGER.w("从 manager 加载配置失败: 返回 null，使用默认值并跳过初始化写入")
                    return Pair(StellarConfig(), false)
                }
                val json = reply.getString("configJson")
                if (json != null) {
                    val config = GSON_IN.fromJson(json, StellarConfig::class.java) ?: StellarConfig()
                    Pair(config, true)
                } else {
                    LOGGER.i("manager 无配置，使用默认值")
                    Pair(StellarConfig(), true)
                }
            } catch (tr: Throwable) {
                LOGGER.w(tr, "从 manager 加载配置失败，使用默认值，跳过初始化写入")
                Pair(StellarConfig(), false)
            }
        }

        fun loadFromManager(): StellarConfig {
            return loadFromManagerWithStatus().first
        }

        fun saveToManager(config: StellarConfig) {
            val json = try {
                GSON_OUT.toJson(config)
            } catch (tr: Throwable) {
                LOGGER.e(tr, "序列化配置失败")
                return
            }
            saveToManagerJson(json)
        }

        private fun saveToManagerJson(json: String) {
            try {
                val extras = Bundle().apply { putString("configJson", json) }
                val result = callProvider("saveConfig", extras)
                if (result != null) {
                    LOGGER.v("配置已保存到 manager")
                } else {
                    LOGGER.w("保存配置到 manager 失败: 返回 null")
                }
            } catch (tr: Throwable) {
                LOGGER.e(tr, "保存配置到 manager 失败")
            }
        }
    }
}
