package roro.stellar.server.daemon

import roro.stellar.server.util.Logger

object DaemonManager {
    private val LOGGER = Logger("DaemonManager")

    fun startDaemon(serverPid: Int, startCommand: String): Int {
        try {
            // 不要全局 killall stellar_daemon：可能存在多个服务实例（Root 与 ADB），
            // 全局清理会让彼此的守护进程互相杀死，形成反复重启。
            val classpath = System.getProperty("java.class.path")
            if (classpath == null) {
                LOGGER.e("无法获取 CLASSPATH")
                return -1
            }

            val cmd = "CLASSPATH=$classpath app_process /system/bin --nice-name=stellar_daemon roro.stellar.server.daemon.StellarDaemon $serverPid '$startCommand' >/dev/null 2>&1 & echo \$!"
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
            val pid = process.inputStream.bufferedReader().readLine()?.toIntOrNull() ?: -1
            LOGGER.i("守护进程已启动，服务 PID=$serverPid, daemon PID=$pid")
            return pid
        } catch (e: Exception) {
            LOGGER.e(e, "启动守护进程失败")
            return -1
        }
    }

    fun stopDaemon(pid: Int) {
        if (pid <= 0) return
        try {
            Runtime.getRuntime().exec(arrayOf("sh", "-c", "kill -9 $pid 2>/dev/null || true"))
            LOGGER.i("已停止守护进程 PID=%d", pid)
        } catch (e: Exception) {
            LOGGER.e(e, "停止守护进程失败")
        }
    }
}
