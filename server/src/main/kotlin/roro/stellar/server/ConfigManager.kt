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

    private val mWriteRunner: Runnable = Runnable { saveToManager(config) }

    private val config: StellarConfig
    private val configLoadedFromManager: Boolean
    val packages: MutableMap<Int, PackageEntry>
        get() = synchronized(this) { LinkedHashMap(config.packages) }

    init {
        val loadResult = loadFromManagerWithStatus()
        this.config = loadResult.first
        this.configLoadedFromManager = loadResult.second
        // 全量扫描放到后台，查询阶段不持锁，避免阻塞服务端启动投递 Binder
        workerHandler.post { refreshConfigFromPackages() }
    }

    private fun refreshConfigFromPackages() {
        try {
            val discovered = LinkedHashMap<Int, MutableList<String>>()
            val shizukuUids = HashSet<Int>()
            for (userId in UserManagerApis.getUserIdsNoThrow()) {
                val installed = PackageManagerCompat.getInstalledPackagesNoThrow(
                    (PackageManager.MATCH_ALL or PackageManager.GET_META_DATA or PackageManager.GET_PROVIDERS).toLong(),
                    userId
                )
                for (pi in installed) {
                    val appInfo = pi?.applicationInfo ?: continue
                    if (pi.packageName == ServerConstants.MANAGER_APPLICATION_ID) continue
                    val meta = appInfo.metaData
                    val isStellar = meta?.getString(PERMISSION_KEY, "")?.split(",")
                        ?.map { it.trim() }?.any { PERMISSIONS.contains(it) } == true ||
                        ProviderDiscovery.hasStellarProvider(pi)
                    val isShizuku = meta?.getBoolean(ShizukuApiConstants.META_DATA_KEY, false) == true ||
                        meta?.getString(ShizukuApiConstants.META_DATA_KEY)?.equals("true", ignoreCase = true) == true ||
                        ProviderDiscovery.hasShizukuProvider(pi)
                    if (!isStellar && !isShizuku) continue
                    if (isShizuku) shizukuUids.add(appInfo.uid)
                    discovered.getOrPut(appInfo.uid) { ArrayList() }.let { list ->
                        if (!list.contains(pi.packageName)) list.add(pi.packageName)
                    }
                }
            }

            val permissionsByUid = HashMap<Int, LinkedHashSet<String>>()
            for ((uid, pkgs) in discovered) {
                val stellarPerms = LinkedHashSet<String>()
                for (pkg in pkgs) {
                    val applicationInfo = PackageManagerCompat.getApplicationInfo(
                        pkg, PackageManager.GET_META_DATA.toLong(), UserHandleCompat.getUserId(uid)
                    ) ?: continue
                    val rawMeta = applicationInfo.metaData?.getString(PERMISSION_KEY, "") ?: ""
                    for (p in rawMeta.split(",").map { it.trim() }) {
                        if (PERMISSIONS.contains(p)) stellarPerms.add(p)
                    }
                }
                val ordered = LinkedHashSet<String>()
                ordered.addAll(stellarPerms)
                if (shizukuUids.contains(uid)) ordered.add("shizuku")
                permissionsByUid[uid] = ordered
            }

            synchronized(this) {
                var changed = false
                for ((uid, pkgs) in discovered) {
                    val perms = permissionsByUid[uid] ?: continue
                    var entry = config.packages[uid]
                    if (entry == null) {
                        entry = PackageEntry()
                        config.packages[uid] = entry
                    }
                    for (pkg in pkgs) {
                        if (!entry.packages.contains(pkg)) {
                            entry.packages.add(pkg)
                            changed = true
                        }
                    }
                    if (perms.isNotEmpty()) {
                        val old = LinkedHashMap(entry.permissions)
                        val next = LinkedHashMap<String, Int>()
                        for (k in perms) next[k] = old[k] ?: FLAG_ASK
                        if (next != old) {
                            entry.permissions.clear()
                            entry.permissions.putAll(next)
                            changed = true
                        }
                    }
                }
                if (changed && configLoadedFromManager) {
                    scheduleWriteLocked()
                }
            }
        } catch (tr: Throwable) {
            LOGGER.w(tr, "后台刷新配置异常")
        }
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

    fun getAdbTcpPort(): Int {
        synchronized(this) {
            return config.adbTcpPort
        }
    }

    // 仅作 AIDL 接口兼容：UI 侧已自行将日志配置写入数据库
    fun setLogConfig(retentionHours: Int, reportLevel: Int) {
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
            val token: IBinder = android.os.Binder()
            return try {
                val provider = ActivityManagerApis.getContentProviderExternal(MANAGER_PROVIDER, 0, token, MANAGER_PROVIDER)
                    ?: return null
                IContentProviderUtils.callCompat(provider, null, MANAGER_PROVIDER, method, null, extras ?: Bundle())
            } catch (tr: Throwable) {
                LOGGER.e(tr, "ContentProvider 调用失败: %s", method)
                null
            } finally {
                try { ActivityManagerApis.removeContentProviderExternal(MANAGER_PROVIDER, token) } catch (_: Throwable) {}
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
            try {
                val json = GSON_OUT.toJson(config)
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
