package roro.stellar.manager.util

import roro.stellar.manager.nativecore.StellarNative

object PortBlacklistUtils {

    fun isPortBlacklisted(port: Int): Boolean = StellarNative.isPortBlacklisted(port)

    fun generateSafeRandomPort(
        minPort: Int = 1000,
        maxPort: Int = 9999,
        maxAttempts: Int = 100
    ): Int = StellarNative.generateSafeRandomPort(minPort, maxPort, maxAttempts)
}
