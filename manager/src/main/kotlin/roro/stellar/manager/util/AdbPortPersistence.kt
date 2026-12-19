package roro.stellar.manager.util

import com.topjohnwu.superuser.Shell

/**
 * Persists the ADB TCP port so adbd listens on it right after boot, even when
 * Wi-Fi is not connected and wireless debugging cannot be enabled yet.
 */
object AdbPortPersistence {
    fun persistIfNeeded(port: Int): Boolean {
        if (port !in 1..65535) return false
        val current = try {
            android.os.SystemProperties.get("persist.adb.tcp.port", "")
        } catch (_: Throwable) {
            ""
        }
        if (current == port.toString()) return true
        return persist(port)
    }

    fun persist(port: Int): Boolean {
        if (port !in 1..65535) return false
        return try {
            Shell.cmd("setprop persist.adb.tcp.port $port").exec().isSuccess
        } catch (_: Throwable) {
            false
        }
    }
}
