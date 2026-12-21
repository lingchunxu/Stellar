package roro.stellar.manager

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import roro.stellar.manager.util.EmptySharedPreferencesImpl
import roro.stellar.manager.util.PortBlacklistUtils

object StellarSettings {
    const val NAME = "settings"
    const val BOOT_MODE = "boot_mode"
    const val TCPIP_PORT = "tcpip_port"
    const val TCPIP_PORT_ENABLED = "tcpip_port_enabled"
    const val BOOT_BROADCAST_ACCESSIBILITY_ENABLED = "boot_broadcast_accessibility_enabled"
    const val THEME_MODE = "theme_mode"
    const val START_PAGE = "start_page"
    const val THEME_ACCENT = "theme_accent"
    const val THEME_CORNER_RADIUS = "theme_corner_radius"
    const val PAGE_TRANSITION = "page_transition"
    const val BOTTOM_BAR_STYLE = "bottom_bar_style"
    const val COLOR_STYLE = "color_style"
    const val COLOR_SPEC = "color_spec"
    const val DEFAULT_CORNER_RADIUS = 16
    const val DROP_PRIVILEGES = "drop_privileges"
    const val WIRELESS_DEBUGGING_SU = "wireless_debugging_su"
    const val SHIZUKU_COMPAT_ENABLED = "shizuku_compat_enabled"
    const val ACCESSIBILITY_AUTO_START_PROMPTED = "accessibility_auto_start_prompted"
    const val LAST_VERSION_CODE = "last_version_code"
    const val DAEMON_ENABLED = "daemon_enabled"
    const val HIDE_BACKGROUND = "hide_background"
    const val WIRELESS_ADB_HOST = "wireless_adb_host"
    const val WIRELESS_ADB_PORT = "wireless_adb_port"
    const val WIRELESS_ADB_TRUSTED = "wireless_adb_trusted"
    const val WIRELESS_ADB_AUTH_FAILED = "wireless_adb_auth_failed"
    const val LOCAL_NETWORK_PERMISSION_REQUESTED = "local_network_permission_requested"
    const val LOG_RETENTION_HOURS = "log_retention_hours"
    const val LOG_REPORT_LEVEL = "log_report_level"
    const val DEFAULT_LOG_RETENTION_HOURS = 24
    const val DEFAULT_LOG_REPORT_LEVEL = 2

    enum class BootMode { NONE, BROADCAST, TCPIP_PREWARM, SCRIPT }

    enum class LaunchMethod { UNKNOWN, ROOT, ADB }
    const val LAST_LAUNCH_METHOD = "last_launch_method"

    fun getLastLaunchMethod(): LaunchMethod {
        val name = getPreferences().getString(LAST_LAUNCH_METHOD, LaunchMethod.UNKNOWN.name)
            ?: LaunchMethod.UNKNOWN.name
        return runCatching { LaunchMethod.valueOf(name) }.getOrDefault(LaunchMethod.UNKNOWN)
    }

    fun setLastLaunchMethod(method: LaunchMethod) {
        getPreferences().edit().putString(LAST_LAUNCH_METHOD, method.name).apply()
    }

    /**
     * 上一次成功启动服务时使用的无线调试地址。
     *
     * 无线调试端口在开关无线调试或重启后会变化，因此这个地址只作为快速路径；
     * 不可用时再退回 mDNS 发现。保存它可以让大多数后续启动完全跳过端口检测。
     */
    fun getWirelessEndpoint(): Pair<String, Int>? {
        val preferences = getPreferences()
        val host = preferences.getString(WIRELESS_ADB_HOST, null)?.takeIf { it.isNotBlank() }
            ?: return null
        val port = preferences.getInt(WIRELESS_ADB_PORT, -1)
        if (port !in 1..65535) return null
        return host to port
    }

    fun setWirelessEndpoint(host: String, port: Int) {
        if (port !in 1..65535) return
        getPreferences().edit()
            .putString(WIRELESS_ADB_HOST, host)
            .putInt(WIRELESS_ADB_PORT, port)
            .apply()
    }

    /**
     * 是否已经完成过无线调试配对（或成功用当前密钥连接过）。
     *
     * 一旦为 true，后续连接直接复用已保存的 ADB 密钥，不再进入配对流程，
     * 也不会用试探性握手触发系统「允许无线调试」弹窗。
     */
    fun isWirelessTrusted(): Boolean =
        getPreferences().getBoolean(WIRELESS_ADB_TRUSTED, false)

    fun setWirelessTrusted(trusted: Boolean = true) {
        val editor = getPreferences().edit().putBoolean(WIRELESS_ADB_TRUSTED, trusted)
        if (trusted) editor.putBoolean(WIRELESS_ADB_AUTH_FAILED, false)
        editor.apply()
    }

    /** 密钥已被设备明确拒绝，后台自动连接应停下来等用户重新配对。 */
    fun isWirelessAuthFailed(): Boolean =
        getPreferences().getBoolean(WIRELESS_ADB_AUTH_FAILED, false)

    fun markWirelessAuthFailed() {
        getPreferences().edit()
            .putBoolean(WIRELESS_ADB_TRUSTED, false)
            .putBoolean(WIRELESS_ADB_AUTH_FAILED, true)
            .apply()
    }

    fun wasLocalNetworkPermissionRequested(): Boolean =
        getPreferences().getBoolean(LOCAL_NETWORK_PERMISSION_REQUESTED, false)

    fun markLocalNetworkPermissionRequested() {
        getPreferences().edit()
            .putBoolean(LOCAL_NETWORK_PERMISSION_REQUESTED, true)
            .apply()
    }

    fun getLogRetentionHours(): Int =
        getPreferences().getInt(LOG_RETENTION_HOURS, DEFAULT_LOG_RETENTION_HOURS).let {
            if (it == 24 || it == 72 || it == 168) it else DEFAULT_LOG_RETENTION_HOURS
        }

    fun getLogReportLevel(): Int =
        getPreferences().getInt(LOG_REPORT_LEVEL, DEFAULT_LOG_REPORT_LEVEL).coerceIn(2, 7)

    fun setLogConfig(retentionHours: Int, reportLevel: Int) {
        getPreferences().edit()
            .putInt(LOG_RETENTION_HOURS, retentionHours.coerceAtLeast(0))
            .putInt(LOG_REPORT_LEVEL, reportLevel.coerceIn(2, 7))
            .apply()
    }

    /** Cutoff used to hide/delete logs older than the configured retention. */
    fun getLogCutoffMillis(now: Long = System.currentTimeMillis()): Long {
        val hours = getLogRetentionHours()
        return if (hours > 0) now - hours * 3_600_000L else Long.MIN_VALUE
    }

    fun getBootMode(): BootMode {
        val name = getPreferences().getString(BOOT_MODE, BootMode.NONE.name) ?: BootMode.NONE.name
        return runCatching { BootMode.valueOf(name) }.getOrDefault(BootMode.NONE)
    }

    fun setBootMode(mode: BootMode) {
        getPreferences().edit().putString(BOOT_MODE, mode.name).apply()
    }

    private var preferences: SharedPreferences? = null

    fun getPreferences(): SharedPreferences = preferences ?: EmptySharedPreferencesImpl()

    private fun getSettingsStorageContext(context: Context): Context {
        val storageContext = context.createDeviceProtectedStorageContext()
        return object : ContextWrapper(storageContext) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
                return try {
                    super.getSharedPreferences(name, mode)
                } catch (_: IllegalStateException) {
                    EmptySharedPreferencesImpl()
                }
            }
        }
    }

    fun initialize(context: Context) {
        if (preferences == null) {
            preferences = getSettingsStorageContext(context)
                .getSharedPreferences(NAME, Context.MODE_PRIVATE)

            preferences?.let { prefs ->
                if (prefs.getString(BOOT_MODE, null) == "ACCESSIBILITY") {
                    prefs.edit()
                        .putString(BOOT_MODE, BootMode.BROADCAST.name)
                        .putBoolean(BOOT_BROADCAST_ACCESSIBILITY_ENABLED, true)
                        .apply()
                }
                if (!prefs.contains(TCPIP_PORT_ENABLED)) {
                    prefs.edit().putBoolean(TCPIP_PORT_ENABLED, true).apply()
                }
                if (!prefs.contains(TCPIP_PORT)) {
                    var randomPort = PortBlacklistUtils.generateSafeRandomPort(1000, 9999, 100)
                    if (randomPort == -1) {
                        randomPort = 8765
                    }
                    prefs.edit().putString(TCPIP_PORT, randomPort.toString()).apply()
                }
            }
        }
    }
}
