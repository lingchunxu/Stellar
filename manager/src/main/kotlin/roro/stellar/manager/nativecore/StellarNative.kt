package roro.stellar.manager.nativecore

/**
 * JNI bridge to the Rust core (`libstellar_core.so`).
 *
 * All non-Android-framework logic lives in Rust:
 * - ADB wire protocol framing/checksums
 * - TCP port probing / selection / blacklist
 * - GitHub release JSON parsing and version parsing
 * - Pinyin search matching
 * - Environment queries (Wi-Fi IPv4, root, ADB TCP port)
 * - ADB pairing packet headers
 */
object StellarNative {

    init {
        System.loadLibrary("stellar_core")
    }

    @JvmStatic
    external fun adbEncodeMessage(command: Int, arg0: Int, arg1: Int, data: ByteArray?): ByteArray

    @JvmStatic
    external fun adbDecodeHeader(header: ByteArray): IntArray

    @JvmStatic
    external fun adbValidateMessage(
        command: Int,
        dataLength: Int,
        dataCrc: Int,
        magic: Int,
        data: ByteArray?
    ): Boolean

    @JvmStatic
    external fun adbChecksum(data: ByteArray?): Int

    @JvmStatic
    external fun isPortReachable(host: String, port: Int, timeoutMs: Int): Boolean

    @JvmStatic
    external fun waitForPort(host: String, port: Int, timeoutMs: Int, intervalMs: Int): Boolean

    @JvmStatic
    external fun resolveAdbPort(currentPort: Int, configuredPort: Int, portEnabled: Boolean): Int

    @JvmStatic
    external fun isPortBlacklisted(port: Int): Boolean

    @JvmStatic
    external fun generateSafeRandomPort(minPort: Int, maxPort: Int, maxAttempts: Int): Int

    @JvmStatic
    external fun parseReleaseJson(json: String): Array<String>?

    @JvmStatic
    external fun pinyinMatches(text: String, query: String): Boolean

    @JvmStatic
    external fun getWifiIpAddress(): String?

    @JvmStatic
    external fun isRooted(): Boolean

    @JvmStatic
    external fun getAdbTcpPort(): Int

    @JvmStatic
    external fun adbEncodePublicKey(modulus: ByteArray, exponent: Int, name: String): ByteArray

    @JvmStatic
    external fun pairingEncodeHeader(version: Int, type: Int, payload: Int): ByteArray

    @JvmStatic
    external fun pairingDecodeHeader(header: ByteArray): IntArray
}
