package roro.stellar.server.util

import android.os.Bundle
import android.os.IBinder
import android.util.Log
import rikka.hidden.compat.ActivityManagerApis
import roro.stellar.server.api.IContentProviderUtils
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

data class LogEntry(
    val timestamp: Long,
    val level: Int,
    val tag: String?,
    val message: String
) {
    fun getLevelName(): String = when (level) {
        Log.VERBOSE -> "V"
        Log.DEBUG -> "D"
        Log.INFO -> "I"
        Log.WARN -> "W"
        Log.ERROR -> "E"
        Log.ASSERT -> "A"
        else -> "?"
    }

    fun format(): String {
        val dateFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())
        return "${dateFormat.format(Date(timestamp))} ${getLevelName()}/$tag: $message"
    }
}

class Logger(private val tag: String?) {

    companion object {
        private const val MAX_LOG_ENTRIES = 500
        private const val DEFAULT_RETENTION_HOURS = 24
        private const val DEFAULT_REPORT_LEVEL = Log.VERBOSE
        private const val MAX_PENDING_PERSIST = 5000
        private const val PROVIDER = "roro.stellar.manager.stellar"

        /** Fallback buffer used only before the Rust log core is loaded. */
        private val logBuffer = CopyOnWriteArrayList<LogEntry>()
        private val pendingPersist = ArrayList<String>()
        private val persistLock = Any()
        private var flushScheduled = false
        private val executor = Executors.newSingleThreadExecutor()

        @Volatile
        private var nativeReady = false

        @Volatile
        private var providerReady = false

        @Volatile
        private var retentionHours = DEFAULT_RETENTION_HOURS

        @Volatile
        private var reportLevel = DEFAULT_REPORT_LEVEL

        /**
         * Loads libstellar_log.so from the manager APK native library directory.
         * Called from StellarService once managerApplicationInfo is available.
         * Logs recorded before this point are migrated into the Rust buffer.
         */
        @JvmStatic
        fun initNative(nativeLibraryDir: String?) {
            if (nativeReady || nativeLibraryDir.isNullOrEmpty()) return
            val library = File(nativeLibraryDir, "libstellar_log.so").absolutePath
            if (!NativeLog.load(library)) return
            nativeReady = true
            NativeLog.configure(retentionHours, reportLevel, MAX_LOG_ENTRIES)

            val early = logBuffer.toList()
            logBuffer.clear()
            early.forEach { entry ->
                val line = NativeLog.add(entry.level, entry.tag ?: "null", entry.message, entry.timestamp)
                if (line != null) enqueuePersist(line)
            }
        }

        @JvmStatic
        fun configure(retentionHoursValue: Int, reportLevelValue: Int) {
            retentionHours = if (retentionHoursValue >= 0) retentionHoursValue else DEFAULT_RETENTION_HOURS
            reportLevel = if (reportLevelValue in Log.VERBOSE..Log.ASSERT) {
                reportLevelValue
            } else {
                DEFAULT_REPORT_LEVEL
            }
            if (nativeReady) {
                NativeLog.configure(retentionHours, reportLevel, MAX_LOG_ENTRIES)
            } else {
                pruneFallback()
            }
        }

        private fun callProvider(method: String, arg: String?, lines: ArrayList<String>? = null): Bundle? {
            val token: IBinder? = null
            var provider: android.content.IContentProvider? = null
            return try {
                provider = ActivityManagerApis.getContentProviderExternal(PROVIDER, 0, token, PROVIDER)
                    ?: return null
                val extras = Bundle()
                if (lines != null) extras.putStringArrayList("lines", lines)
                IContentProviderUtils.callCompat(provider, null, PROVIDER, method, arg, extras)
            } catch (_: Throwable) {
                null
            } finally {
                if (provider != null) {
                    try { ActivityManagerApis.removeContentProviderExternal(PROVIDER, token) } catch (_: Throwable) {}
                }
            }
        }

        private fun enqueuePersist(line: String) {
            val shouldSchedule = synchronized(persistLock) {
                pendingPersist.add(line)
                while (pendingPersist.size > MAX_PENDING_PERSIST) pendingPersist.removeAt(0)
                if (providerReady && !flushScheduled) {
                    flushScheduled = true
                    true
                } else {
                    false
                }
            }
            if (shouldSchedule) {
                executor.execute { flushPendingLogs() }
            }
        }

        /**
         * 合并写入日志：一批日志一次 ContentProvider 调用与一次数据库事务完成，
         * 避免每条日志都走 Binder + 数据库删除/插入事务（后台高频日志时非常耗电）。
         */
        private fun flushPendingLogs() {
            while (true) {
                val batch: List<String> = synchronized(persistLock) {
                    if (pendingPersist.isEmpty()) {
                        flushScheduled = false
                        null
                    } else {
                        val count = pendingPersist.size.coerceAtMost(100)
                        val copy = ArrayList(pendingPersist.subList(0, count))
                        pendingPersist.subList(0, count).clear()
                        copy
                    }
                } ?: return
                callProvider("saveLogs", null, ArrayList(batch))
            }
        }

        private fun pruneFallback() {
            if (retentionHours <= 0) return
            val cutoff = System.currentTimeMillis() - retentionHours * 3_600_000L
            logBuffer.removeAll { it.timestamp < cutoff }
        }

        @JvmStatic
        fun initProvider() {
            // Keep logs persisted by previous service sessions; retention is
            // enforced by the manager database and by the Rust log core.
            val shouldSchedule = synchronized(persistLock) {
                providerReady = true
                if (pendingPersist.isNotEmpty() && !flushScheduled) {
                    flushScheduled = true
                    true
                } else {
                    false
                }
            }
            if (shouldSchedule) {
                executor.execute { flushPendingLogs() }
            }
        }

        @JvmStatic
        fun getLogsSince(sinceTimestamp: Long): List<String> {
            if (nativeReady) {
                return NativeLog.getLogsSince(sinceTimestamp)?.toList() ?: emptyList()
            }
            pruneFallback()
            return logBuffer.filter { it.timestamp >= sinceTimestamp }.map { it.format() }
        }

        @JvmStatic
        fun getLogsFormatted(): List<String> {
            if (nativeReady) {
                return NativeLog.getLogs()?.toList() ?: emptyList()
            }
            pruneFallback()
            return logBuffer.map { it.format() }
        }

        @JvmStatic
        fun clearLogs() {
            if (nativeReady) {
                NativeLog.clear()
            } else {
                logBuffer.clear()
            }
            synchronized(persistLock) { pendingPersist.clear() }
            if (!providerReady) return
            executor.execute { callProvider("clearLogs", null) }
        }

        @JvmStatic
        internal fun addLog(level: Int, tag: String?, message: String) {
            val now = System.currentTimeMillis()
            val line = if (nativeReady) {
                NativeLog.add(level, tag ?: "null", message, now)
            } else {
                val entry = LogEntry(now, level, tag, message)
                logBuffer.add(entry)
                while (logBuffer.size > MAX_LOG_ENTRIES) logBuffer.removeAt(0)
                pruneFallback()
                if (level >= reportLevel) entry.format() else null
            }
            if (line != null) enqueuePersist(line)
        }
    }

    fun v(msg: String) = println(Log.VERBOSE, msg)
    fun v(fmt: String, vararg args: Any?) = println(Log.VERBOSE, String.format(Locale.ENGLISH, fmt, *args))
    fun v(msg: String?, tr: Throwable?) = println(Log.VERBOSE, msg + '\n' + Log.getStackTraceString(tr))

    fun d(msg: String) = println(Log.DEBUG, msg)
    fun d(fmt: String, vararg args: Any?) = println(Log.DEBUG, String.format(Locale.ENGLISH, fmt, *args))
    fun d(msg: String?, tr: Throwable?) = println(Log.DEBUG, msg + '\n' + Log.getStackTraceString(tr))

    fun i(msg: String) = println(Log.INFO, msg)
    fun i(fmt: String, vararg args: Any?) = println(Log.INFO, String.format(Locale.ENGLISH, fmt, *args))
    fun i(msg: String?, tr: Throwable?) = println(Log.INFO, msg + '\n' + Log.getStackTraceString(tr))

    fun w(msg: String) = println(Log.WARN, msg)
    fun w(fmt: String, vararg args: Any?) = println(Log.WARN, String.format(Locale.ENGLISH, fmt, *args))
    fun w(tr: Throwable?, fmt: String, vararg args: Any?) = println(Log.WARN, String.format(Locale.ENGLISH, fmt, *args) + '\n' + Log.getStackTraceString(tr))
    fun w(msg: String?, tr: Throwable?) = println(Log.WARN, msg + '\n' + Log.getStackTraceString(tr))

    fun e(msg: String) = println(Log.ERROR, msg)
    fun e(fmt: String, vararg args: Any?) = println(Log.ERROR, String.format(Locale.ENGLISH, fmt, *args))
    fun e(msg: String?, tr: Throwable?) = println(Log.ERROR, msg + '\n' + Log.getStackTraceString(tr))
    fun e(tr: Throwable?, fmt: String, vararg args: Any?) = println(Log.ERROR, String.format(Locale.ENGLISH, fmt, *args) + '\n' + Log.getStackTraceString(tr))

    fun println(priority: Int, msg: String): Int {
        addLog(priority, tag, msg)
        return Log.println(priority, tag, msg)
    }
}
