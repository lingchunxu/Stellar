package roro.stellar.manager.adb

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import roro.stellar.manager.AppConstants
import roro.stellar.manager.StellarSettings
import roro.stellar.manager.StellarSettings.TCPIP_PORT
import roro.stellar.manager.StellarSettings.TCPIP_PORT_ENABLED
import roro.stellar.manager.startup.command.Starter
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

class AdbWirelessHelper {

    /**
     * 只用普通 TCP 连接检查端口是否有人监听。
     *
     * 不会发送 ADB CNXN/STLS 握手，所以即使当前 ADB 密钥尚未授权，
     * 也不会触发系统的「允许无线调试」弹窗。
     */
    fun isPortReachable(host: String, port: Int, timeoutMs: Int = 300): Boolean {
        if (port !in 1..65535) return false
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 完整发起一次 ADB 握手来判断密钥是否已授权。
     *
     * 注意：密钥未授权时每次调用都会触发系统「允许无线调试」弹窗。
     * 端口检测阶段请使用 [isPortReachable]，仅在真正需要连接时调用本方法。
     */
    fun hasAdbPermission(host: String, port: Int): Boolean {
        if (port !in 1..65535) return false

        val key = try {
            AdbKey(PreferenceAdbKeyStore(StellarSettings.getPreferences()), "stellar")
        } catch (_: Throwable) {
            return false
        }

        return try {
            AdbClient(host, port, key).use { client ->
                client.connect()
            }
            true
        } catch (_: SSLException) {
            false
        } catch (_: java.net.ConnectException) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun changeTcpipPortIfNeeded(
        host: String,
        port: Int,
        newPort: Int,
        key: AdbKey,
        commandOutput: StringBuilder,
        onOutput: (String) -> Unit
    ): Boolean {
        if (newPort !in 1..65535) {
            Log.w(AppConstants.TAG, "无效的TCP/IP端口: $newPort")
            return false
        }

        val maxRetries = 2
        for (attempt in 1..maxRetries) {
            try {
                var success = false
                AdbClient(host, port, key).use { client ->
                    try {
                        client.connect()
                    } catch (e: java.io.EOFException) {
                        // 握手阶段就被断开通常是密钥未授权；tcpip 执行后的
                        // 断开才是正常重启，交由后面按新端口是否可用来判断。
                        Log.w(AppConstants.TAG, "ADB 握手阶段连接被关闭，停止端口切换重试", e)
                        StellarSettings.markWirelessAuthFailed()
                        throw AdbAuthRequiredException(e)
                    }

                    client.tcpip(newPort) {
                        val output = String(it)
                        commandOutput.append(output).append("\n")
                        onOutput(commandOutput.toString())
                        if (output.contains(Regex("restarting in TCP mode port: [0-9]*"))) {
                            success = true
                        }
                    }
                }
                if (success) {
                    Thread.sleep(150)
                    return true
                }
            } catch (e: AdbAuthRequiredException) {
                throw e
            } catch (e: SSLException) {
                // 密钥未授权时重试只会反复触发系统授权弹窗，直接交给上层走配对流程。
                Log.w(AppConstants.TAG, "ADB 密钥未授权，停止端口切换重试", e)
                StellarSettings.markWirelessAuthFailed()
                throw e
            } catch (e: SocketTimeoutException) {
                // 握手超时通常是在等待系统授权框；重试会再次弹窗。
                Log.w(AppConstants.TAG, "ADB 握手超时，停止端口切换重试", e)
                throw e
            } catch (e: Exception) {
                // 检查输出是否包含成功消息
                if (commandOutput.contains("restarting in TCP mode port:")) {
                    Log.i(AppConstants.TAG, "端口切换成功（连接已断开，这是正常的）")
                    return true
                }

                // 连接断开可能意味着 tcpip 命令已执行，检查新端口是否可用
                Log.d(AppConstants.TAG, "连接断开，等待检查新端口 $newPort 是否可用...")
                Thread.sleep(250)

                if (waitForAdbPortAvailable(host, newPort, timeoutMs = 2500L)) {
                    Log.i(AppConstants.TAG, "端口切换成功: 新端口 $newPort 已可用")
                    return true
                }

                Log.w(AppConstants.TAG, "切换端口尝试 $attempt/$maxRetries 失败: ${e.message ?: "连接断开"}")
                if (attempt < maxRetries) {
                    Thread.sleep(300L * attempt)
                }
            }
        }
        return false
    }

    private fun waitForAdbPortAvailable(
        host: String,
        port: Int,
        timeoutMs: Long = 4000L
    ): Boolean {
        val intervalMs = 150L
        var elapsed = 0L
        Log.d(AppConstants.TAG, "等待 ADB 端口 ${host}:${port} 可用...")
        while (elapsed < timeoutMs) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 300)
                    Log.i(AppConstants.TAG, "ADB 端口 ${host}:${port} 已可用")
                    return true
                }
            } catch (e: Exception) {
                Log.v(AppConstants.TAG, "端口 $port 尚未就绪 (已等待 ${elapsed}ms): ${e.message}")
                Thread.sleep(intervalMs)
                elapsed += intervalMs
            }
        }
        Log.w(AppConstants.TAG, "等待 ADB 端口 ${host}:${port} 超时")
        return false
    }

    fun startStellarViaAdb(
        host: String,
        port: Int,
        coroutineScope: CoroutineScope,
        onOutput: (String) -> Unit,
        onError: (Throwable) -> Unit,
        onSuccess: () -> Unit = {}
    ) {
        coroutineScope.launch(Dispatchers.IO) {
            try {
                Log.d(AppConstants.TAG, "尝试通过ADB在${host}:${port}启动Stellar")

                val key = try {
                    AdbKey(
                        PreferenceAdbKeyStore(StellarSettings.getPreferences()), "stellar"
                    )
                } catch (e: Throwable) {
                    Log.e(AppConstants.TAG, "ADB密钥错误", e)
                    onError(AdbKeyException(e))
                    return@launch
                }

                if (!waitForAdbPortAvailable(host, port, timeoutMs = 3000L)) {
                    Log.w(AppConstants.TAG, "等待ADB端口${port}可用超时")
                    onError(Exception("等待ADB端口${port}可用超时"))
                    return@launch
                }

                try {
                    AdbClient(host, port, key).use { client ->
                        client.connect()
                        Log.i(AppConstants.TAG, "ADB已连接到${host}:${port}。正在执行启动命令...")

                        // shell 流被关闭只可能是命令已执行且服务进程 fork 完成，
                        // 因此只把这一段的 EOF 当作成功；connect() 阶段的 EOF 仍然失败。
                        try {
                            client.shellCommand(Starter.wirelessDebuggingCommand) { output ->
                                val outputString = String(output)
                                onOutput(outputString)
                                Log.d(AppConstants.TAG, "Stellar启动输出片段: $outputString")
                            }
                        } catch (_: java.io.EOFException) {
                            Log.i(AppConstants.TAG, "ADB shell 流已关闭（服务进程已 fork，这是正常的）")
                        } catch (e: SocketTimeoutException) {
                            Log.w(AppConstants.TAG, "ADB shell 命令执行超时", e)
                            throw AdbCommandTimeoutException()
                        }
                    }
                } catch (e: Throwable) {
                    Log.e(AppConstants.TAG, "ADB连接/命令执行失败", e)
                    if (e is SSLException || e is SocketTimeoutException) {
                        // 设备侧已撤销授权，清掉信任标记，下次重新走配对流程。
                        StellarSettings.markWirelessAuthFailed()
                    }
                    onError(e)
                    return@launch
                }

                Log.i(AppConstants.TAG, "通过ADB启动Stellar成功完成")
                StellarSettings.setWirelessEndpoint(host, port)
                StellarSettings.setWirelessTrusted(true)
                onSuccess()
            } catch (e: Throwable) {
                Log.e(AppConstants.TAG, "startStellarViaAdb中出错", e)
                onError(e)
            }
        }
    }

    fun changeTcpipPortAfterStart(
        host: String,
        port: Int,
        newPort: Int,
        coroutineScope: CoroutineScope,
        onOutput: (String) -> Unit,
        onError: (Throwable) -> Unit,
        onSuccess: () -> Unit
    ) {
        coroutineScope.launch(Dispatchers.IO) {
            try {
                if (newPort !in 1..65535 || newPort == port) {
                    Log.i(AppConstants.TAG, "无需切换端口")
                    onSuccess()
                    return@launch
                }

                val key = try {
                    AdbKey(
                        PreferenceAdbKeyStore(StellarSettings.getPreferences()), "stellar"
                    )
                } catch (e: Throwable) {
                    Log.e(AppConstants.TAG, "ADB密钥错误", e)
                    onError(AdbKeyException(e))
                    return@launch
                }

                val commandOutput = StringBuilder()
                val success = changeTcpipPortIfNeeded(host, port, newPort, key, commandOutput, onOutput)

                if (success) {
                    Log.i(AppConstants.TAG, "端口切换成功: $port -> $newPort")
                    onSuccess()
                } else {
                    onError(Exception("无法切换到端口 $newPort，请检查端口是否被占用"))
                }
            } catch (e: Throwable) {
                Log.e(AppConstants.TAG, "changeTcpipPortAfterStart出错", e)
                onError(e)
            }
        }
    }

    fun shouldChangePort(currentPort: Int): Pair<Boolean, Int> {
        val portEnabled = StellarSettings.getPreferences().getBoolean(TCPIP_PORT_ENABLED, true)
        if (!portEnabled) return false to -1

        val portStr = StellarSettings.getPreferences().getString(TCPIP_PORT, "")
        if (portStr.isNullOrEmpty()) return false to -1

        return try {
            val newPort = portStr.toInt()
            (newPort != currentPort && newPort in 1..65535) to newPort
        } catch (_: NumberFormatException) {
            false to -1
        }
    }
}
