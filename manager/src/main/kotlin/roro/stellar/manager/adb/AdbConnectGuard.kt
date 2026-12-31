package roro.stellar.manager.adb

/**
 * 前台启动/配对活动标记：用户正在启动页操作（尤其是打开系统配对弹窗、
 * 查看无线调试端口）期间，后台自启 Worker 必须避让，避免发起竞争连接
 * 把系统的授权/配对弹窗顶掉。
 */
object AdbConnectGuard {
    @Volatile
    private var busyUntil: Long = 0L

    @Synchronized
    fun markForegroundBusy(durationMs: Long = 180_000L) {
        val until = System.currentTimeMillis() + durationMs
        if (until > busyUntil) busyUntil = until
    }

    @Synchronized
    fun clearForegroundBusy() {
        busyUntil = 0L
    }

    fun isForegroundBusy(): Boolean = System.currentTimeMillis() < busyUntil
}
