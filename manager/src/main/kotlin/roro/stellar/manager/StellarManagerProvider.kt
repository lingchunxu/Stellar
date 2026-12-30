package roro.stellar.manager

import android.os.Bundle
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import roro.stellar.StellarProvider
import roro.stellar.manager.db.AppDatabase
import roro.stellar.manager.db.ConfigEntity
import roro.stellar.manager.db.LogEntity
import roro.stellar.server.StellarConfig

class StellarManagerProvider : StellarProvider() {

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val db = AppDatabase.get(context!!)
        when (method) {
            METHOD_GET_SHIZUKU_COMPAT -> {
                val value = db.configDao().get(KEY_SHIZUKU_COMPAT) ?: "true"
                return Bundle().apply { putBoolean(KEY_SHIZUKU_COMPAT, value.toBoolean()) }
            }
            METHOD_LOAD_CONFIG -> {
                val entries = db.configDao().getAll()
                val config = StellarConfig()
                var hasLogRetention = false
                var hasLogLevel = false
                entries.forEach { e ->
                    when (e.key) {
                        KEY_SHIZUKU_COMPAT -> config.shizukuCompatEnabled = e.value.toBoolean()
                        KEY_ACCESSIBILITY_AUTO_START -> config.accessibilityAutoStart = e.value.toBoolean()
                        KEY_DAEMON_ENABLED -> config.daemonEnabled = e.value.toBoolean()
                        KEY_LOG_RETENTION_HOURS -> {
                            config.logRetentionHours = e.value.toIntOrNull()?.coerceAtLeast(0) ?: StellarSettings.DEFAULT_LOG_RETENTION_HOURS
                            hasLogRetention = true
                        }
                        KEY_LOG_REPORT_LEVEL -> {
                            config.logReportLevel = e.value.toIntOrNull()?.coerceIn(2, 7) ?: StellarSettings.DEFAULT_LOG_REPORT_LEVEL
                            hasLogLevel = true
                        }
                        KEY_PACKAGES_JSON -> config.packages = GSON.fromJson(e.value,
                            object : TypeToken<MutableMap<Int, StellarConfig.PackageEntry>>() {}.type) ?: mutableMapOf()
                    }
                }
                if (!hasLogRetention) config.logRetentionHours = StellarSettings.getLogRetentionHours()
                if (!hasLogLevel) config.logReportLevel = StellarSettings.getLogReportLevel()
                config.adbTcpPort = StellarSettings.getPreferences()
                    .getString(StellarSettings.TCPIP_PORT, "")?.toIntOrNull() ?: 0
                return Bundle().apply { putString(KEY_CONFIG_JSON, GSON.toJson(config)) }
            }
            METHOD_SAVE_CONFIG -> {
                val json = extras?.getString(KEY_CONFIG_JSON) ?: return null
                val config = GSON.fromJson(json, StellarConfig::class.java) ?: return null
                db.configDao().setAll(listOf(
                    ConfigEntity(KEY_SHIZUKU_COMPAT, config.shizukuCompatEnabled.toString()),
                    ConfigEntity(KEY_ACCESSIBILITY_AUTO_START, config.accessibilityAutoStart.toString()),
                    ConfigEntity(KEY_DAEMON_ENABLED, config.daemonEnabled.toString()),
                    ConfigEntity(KEY_LOG_RETENTION_HOURS, config.logRetentionHours.toString()),
                    ConfigEntity(KEY_LOG_REPORT_LEVEL, config.logReportLevel.toString()),
                    ConfigEntity(KEY_ADB_TCP_PORT, config.adbTcpPort.toString()),
                    ConfigEntity(KEY_PACKAGES_JSON, GSON.toJson(config.packages))
                ))
                return Bundle()
            }
            METHOD_SAVE_LOG -> {
                val line = arg ?: return null
                val level = parseLogLevel(line)
                if (level < StellarSettings.getLogReportLevel()) return Bundle()
                val now = System.currentTimeMillis()
                cleanupLogsIfNeeded(db, now)
                db.logDao().insert(LogEntity(line = line, timestamp = now, level = level))
                return Bundle()
            }
            METHOD_SAVE_LOGS -> {
                val lines = extras?.getStringArrayList("lines") ?: return null
                if (lines.isEmpty()) return Bundle()
                val reportLevel = StellarSettings.getLogReportLevel()
                val now = System.currentTimeMillis()
                val entities = lines.mapNotNull { line ->
                    val level = parseLogLevel(line)
                    if (level < reportLevel) null
                    else LogEntity(line = line, timestamp = now, level = level)
                }
                cleanupLogsIfNeeded(db, now)
                if (entities.isNotEmpty()) {
                    db.runInTransaction {
                        db.logDao().insertAll(entities)
                    }
                }
                return Bundle()
            }
            METHOD_GET_LOGS -> {
                val retentionHours = StellarSettings.getLogRetentionHours()
                if (retentionHours > 0) {
                    db.logDao().deleteOlderThan(System.currentTimeMillis() - retentionHours * 3_600_000L)
                }
                val lines = db.logDao().getAll()
                return Bundle().apply { putStringArray(KEY_LOGS, lines.toTypedArray()) }
            }
            METHOD_CLEAR_LOGS -> {
                db.logDao().deleteAll()
                return Bundle()
            }
        }
        if (extras == null) return null
        return super.call(method, arg, extras)
    }

    private fun cleanupLogsIfNeeded(db: AppDatabase, now: Long) {
        val retentionHours = StellarSettings.getLogRetentionHours()
        if (retentionHours <= 0) return
        val shouldClean = synchronized(retentionLock) {
            if (now - lastRetentionCleanupAt >= RETENTION_CLEANUP_INTERVAL_MS) {
                lastRetentionCleanupAt = now
                true
            } else {
                false
            }
        }
        if (shouldClean) {
            db.logDao().deleteOlderThan(now - retentionHours * 3_600_000L)
        }
    }

    companion object {
        private val GSON = GsonBuilder().create()
        private val retentionLock = Any()
        @Volatile private var lastRetentionCleanupAt = 0L
        private const val RETENTION_CLEANUP_INTERVAL_MS = 5 * 60_000L
        private const val METHOD_SAVE_LOGS = "saveLogs"
        const val METHOD_GET_SHIZUKU_COMPAT = "getShizukuCompat"
        const val KEY_SHIZUKU_COMPAT = "shizukuCompat"
        const val KEY_ACCESSIBILITY_AUTO_START = "accessibilityAutoStart"
        const val KEY_DAEMON_ENABLED = "daemonEnabled"
        const val METHOD_LOAD_CONFIG = "loadConfig"
        const val METHOD_SAVE_CONFIG = "saveConfig"
        const val KEY_CONFIG_JSON = "configJson"
        const val KEY_PACKAGES_JSON = "packagesJson"
        const val METHOD_SAVE_LOG = "saveLog"
        const val METHOD_GET_LOGS = "getLogs"
        const val METHOD_CLEAR_LOGS = "clearLogs"
        const val KEY_LOGS = "logs"
        const val KEY_LOG_RETENTION_HOURS = "logRetentionHours"
        const val KEY_LOG_REPORT_LEVEL = "logReportLevel"
        const val KEY_ADB_TCP_PORT = "adbTcpPort"

        private fun parseLogLevel(line: String): Int = when {
            line.contains(" V/") -> 2
            line.contains(" D/") -> 3
            line.contains(" I/") -> 4
            line.contains(" W/") -> 5
            line.contains(" E/") -> 6
            line.contains(" A/") -> 7
            else -> 6
        }
    }
}
