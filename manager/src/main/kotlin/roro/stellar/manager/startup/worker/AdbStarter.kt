package roro.stellar.manager.startup.worker

import android.util.Log
import kotlinx.coroutines.delay
import roro.stellar.Stellar
import roro.stellar.manager.AppConstants
import roro.stellar.manager.StellarSettings
import roro.stellar.manager.adb.AdbAuthRequiredException
import roro.stellar.manager.adb.AdbCommandTimeoutException
import roro.stellar.manager.adb.AdbWirelessHelper
import roro.stellar.manager.adb.AdbClient
import roro.stellar.manager.adb.AdbKey
import roro.stellar.manager.adb.PreferenceAdbKeyStore
import roro.stellar.manager.startup.command.Starter
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

object AdbStarter {

    private const val TAG = AppConstants.TAG

    /**
     * 连接到 ADB 并执行 starter 命令。
     * 带指数退避重试，最多 [maxRetries] 次。
     */
    suspend fun startAdb(host: String, port: Int, maxRetries: Int = 3): Boolean {
        val key = AdbKey(PreferenceAdbKeyStore(StellarSettings.getPreferences()), "stellar")
        var activePort = port
        val (shouldChange, newPort) = AdbWirelessHelper().shouldChangePort(activePort)

        if (shouldChange && newPort > 0) {
            for (attempt in 0 until maxRetries) {
                try {
                    AdbClient(host, activePort, key).use { client ->
                        client.connect()
                        // 只有 tcpip 命令执行后的连接断开是正常的；
                        // connect() 阶段的 EOF 不能当成切换成功。
                        try {
                            client.tcpip(newPort) { }
                        } catch (_: java.io.EOFException) {
                            // adbd 重启后断开
                        } catch (e: SocketTimeoutException) {
                            Log.w(TAG, "tcpip 命令执行超时", e)
                            throw AdbCommandTimeoutException()
                        }
                    }
                    activePort = newPort
                    break
                } catch (e: AdbCommandTimeoutException) {
                    Log.w(TAG, "端口切换命令超时，继续使用原端口 $activePort")
                    break
                } catch (e: SSLException) {
                    // 密钥未授权时继续重试只会反复触发系统授权弹窗。
                    Log.w(TAG, "无线调试密钥未授权，停止切换端口", e)
                    throw AdbAuthRequiredException(e)
                } catch (e: SocketTimeoutException) {
                    Log.w(TAG, "ADB 握手超时，停止切换端口以避免重复弹窗", e)
                    throw AdbAuthRequiredException(e)
                } catch (e: java.io.EOFException) {
                    Log.w(TAG, "ADB 握手被服务端关闭，停止切换端口", e)
                    throw AdbAuthRequiredException(e)
                } catch (e: Exception) {
                    Log.w(TAG, "ADB 端口切换尝试 ${attempt + 1}/$maxRetries 失败", e)
                    if (attempt < maxRetries - 1) {
                        delay(300L * (attempt + 1))
                    }
                }
            }
        }

        repeat(maxRetries) { attempt ->
            try {
                AdbClient(host, activePort, key).use { client ->
                    client.connect()
                    try {
                        client.shellCommand(Starter.wirelessDebuggingCommand) { /* consume output */ }
                    } catch (_: java.io.EOFException) {
                        // shell 流关闭是正常的（服务进程已 fork）
                    } catch (e: SocketTimeoutException) {
                        Log.w(TAG, "ADB shell 命令执行超时", e)
                        throw AdbCommandTimeoutException()
                    }
                }
                StellarSettings.setWirelessEndpoint(host, activePort)
                StellarSettings.setWirelessTrusted(true)
                return true
            } catch (e: AdbCommandTimeoutException) {
                Log.w(TAG, "ADB 命令超时，停止本次启动", e)
                return false
            } catch (e: SSLException) {
                Log.w(TAG, "无线调试密钥未授权，需要重新配对", e)
                throw AdbAuthRequiredException(e)
            } catch (e: SocketTimeoutException) {
                Log.w(TAG, "ADB 握手超时，停止自动重试以避免重复弹窗", e)
                throw AdbAuthRequiredException(e)
            } catch (e: java.io.EOFException) {
                Log.w(TAG, "ADB 握手被服务端关闭，停止自动重试", e)
                throw AdbAuthRequiredException(e)
            } catch (e: Exception) {
                Log.w(TAG, "ADB 启动尝试 ${attempt + 1}/$maxRetries 失败", e)
                if (attempt < maxRetries - 1) {
                    delay(1000L * (1 shl attempt)) // 1s, 2s, 4s, 8s
                }
            }
        }
        return false
    }

    suspend fun prepareTcpip(host: String, wirelessPort: Int, tcpipPort: Int, maxRetries: Int = 3): Boolean {
        if (tcpipPort !in 1..65535) return false

        val key = AdbKey(PreferenceAdbKeyStore(StellarSettings.getPreferences()), "stellar")
        repeat(maxRetries) { attempt ->
            try {
                AdbClient(host, wirelessPort, key).use { client ->
                    client.connect()
                    StellarSettings.setWirelessTrusted(true)
                    try {
                        client.tcpip(tcpipPort) {}
                    } catch (_: java.io.EOFException) {
                        // tcpip 命令执行后 adbd 重启，连接断开是正常的。
                    } catch (e: SocketTimeoutException) {
                        Log.w(TAG, "tcpip 命令执行超时", e)
                        throw AdbCommandTimeoutException()
                    }
                }
                return waitForTcpipPort(host, tcpipPort)
            } catch (e: AdbCommandTimeoutException) {
                Log.w(TAG, "tcpip 命令超时，停止 TCP/IP 准备", e)
                return false
            } catch (e: SSLException) {
                Log.w(TAG, "无线调试密钥未授权，停止 TCP/IP 准备", e)
                throw AdbAuthRequiredException(e)
            } catch (e: SocketTimeoutException) {
                Log.w(TAG, "ADB 握手超时，停止 TCP/IP 准备以避免重复弹窗", e)
                throw AdbAuthRequiredException(e)
            } catch (e: java.io.EOFException) {
                Log.w(TAG, "ADB 握手被服务端关闭，停止 TCP/IP 准备", e)
                throw AdbAuthRequiredException(e)
            } catch (e: Exception) {
                Log.w(TAG, "ADB TCP/IP prepare attempt ${attempt + 1}/$maxRetries failed", e)
            }

            if (attempt < maxRetries - 1) {
                delay(300L * (attempt + 1))
            }
        }
        return false
    }

    private suspend fun waitForTcpipPort(host: String, port: Int, timeoutMs: Long = 4000): Boolean {
        val interval = 150L
        var elapsed = 0L
        while (elapsed < timeoutMs) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 300)
                }
                return true
            } catch (_: Exception) {
                delay(interval)
                elapsed += interval
            }
        }
        return false
    }

    /**
     * 轮询等待 Stellar Binder 可用。
     */
    suspend fun waitForBinder(timeoutMs: Long = 30_000): Boolean {
        val interval = 300L
        var elapsed = 0L
        while (elapsed < timeoutMs) {
            if (Stellar.pingBinder()) return true
            delay(interval)
            elapsed += interval
        }
        return false
    }
}
