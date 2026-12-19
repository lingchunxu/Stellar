package roro.stellar.manager.adb

open class AdbException : Exception {

    constructor(cause: Throwable) : super(cause)
    constructor()
}

class AdbInvalidPairingCodeException : AdbException()

class AdbKeyException(cause: Throwable) : AdbException(cause)

/**
 * 本机 ADB 密钥尚未被设备信任（或信任已被撤销）。
 *
 * 遇到它时不能自动重试：每次重新握手都会让系统再次弹出
 * 「允许无线调试」授权框，必须让用户重新配对一次。
 */
class AdbAuthRequiredException(cause: Throwable? = null) : Exception("无线调试未授权，需要重新配对", cause)

/** ADB 命令已发出但长时间无响应（避免无限等待卡住流程）。 */
class AdbCommandTimeoutException : Exception("ADB 命令执行超时")
