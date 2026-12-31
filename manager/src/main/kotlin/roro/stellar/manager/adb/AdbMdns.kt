package roro.stellar.manager.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.lifecycle.Observer
import roro.stellar.manager.compat.BuildUtils
import roro.stellar.manager.compat.LocalNetwork
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Discovers the ADB wireless debugging port through mDNS.
 *
 * The discovery is protected by two independent watchdogs:
 * - a periodic [refreshRunnable] that recovers from a failed registration and
 *   re-issues the query once at half time;
 * - a hard [timeoutRunnable] that always calls [onMaxRefresh], even when
 *   NsdManager stops delivering callbacks. Previously a lost stop/start
 *   callback could leave the starter screen on "检测 ADB 端口" forever.
 *
 * On API 34+ services are resolved with [NsdManager.registerServiceInfoCallback],
 * because the deprecated `resolveService` can fail or return a null host on
 * newer releases; older releases keep using `resolveService`.
 */
@RequiresApi(Build.VERSION_CODES.R)
class AdbMdns(
    context: Context,
    private val serviceType: String,
    private val observer: Observer<Int>,
    private val onMaxRefresh: (() -> Unit)? = null,
    private val onStatusUpdate: ((String) -> Unit)? = null,
    private val maxRefreshCount: Int = MAX_REFRESH_COUNT,
    private val onPermissionRequired: (() -> Unit)? = null,
    totalTimeoutMillis: Long? = null
) {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var registered = false
    @Volatile
    private var running = false
    @Volatile
    private var pendingRestart = false
    @Volatile
    private var startFailedRetryCount = 0
    @Volatile
    private var serviceFound = false
    @Volatile
    private var resolving = false
    @Volatile
    private var resolveStartedAt = 0L
    @Volatile
    private var didMidRestart = false

    private var serviceName: String? = null
    private var listener: DiscoveryListener? = null
    private var resolveCallback: Any? = null
    private val nsdManager: NsdManager = context.getSystemService(NsdManager::class.java)

    private var executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var startedAt = 0L

    /** Hard upper bound for a whole discovery round. */
    private val timeoutMillis: Long = totalTimeoutMillis?.coerceAtLeast(2_000L)
        ?: (maxRefreshCount.coerceAtLeast(1) * CHECK_INTERVAL_MILLIS).coerceAtLeast(15_000L)

    private val timeoutRunnable = Runnable {
        if (running && !serviceFound) {
            Log.w(TAG, "服务发现超时（${timeoutMillis}ms），停止搜索")
            finishWithTimeout()
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!running || serviceFound) return

            val now = SystemClock.elapsedRealtime()

            // A resolve that never calls back must not block the retry loop.
            if (resolving && now - resolveStartedAt > RESOLVE_TIMEOUT_MILLIS) {
                Log.w(TAG, "解析服务超时，继续搜索")
                resolving = false
                unregisterResolveCallback()
            }

            if (!registered && !pendingRestart) {
                // discoverServices() failed or never registered: retry.
                if (startFailedRetryCount < MAX_START_RETRY) {
                    startFailedRetryCount++
                    startDiscoveryInternal()
                }
            } else if (!didMidRestart && registered && !pendingRestart && !resolving &&
                now - startedAt >= timeoutMillis / 2
            ) {
                // Refresh the query once if nothing was found by half time.
                didMidRestart = true
                Log.v(TAG, "刷新服务发现（第二次扫描）")
                restartDiscoveryNow()
            }

            mainHandler.postDelayed(this, TICK_MILLIS)
        }
    }

    fun start() {
        if (running) return

        // Android 17 blocks local network traffic for apps targeting SDK 37
        // until ACCESS_LOCAL_NETWORK is granted. Discovery would still report
        // "started" but never deliver a service.
        if (!LocalNetwork.hasAccess(appContext)) {
            Log.w(TAG, "缺少 ACCESS_LOCAL_NETWORK 权限，停止服务发现")
            onPermissionRequired?.invoke()
            return
        }

        running = true
        startFailedRetryCount = 0
        serviceFound = false
        resolving = false
        restoreResolveState()
        serviceName = null
        didMidRestart = false
        startedAt = SystemClock.elapsedRealtime()

        if (executor.isShutdown) {
            executor = Executors.newSingleThreadExecutor()
        }

        onStatusUpdate?.invoke("正在启动服务发现...")
        startDiscoveryInternal()
        mainHandler.postDelayed(refreshRunnable, TICK_MILLIS)
        mainHandler.postDelayed(timeoutRunnable, timeoutMillis)
    }

    private fun startDiscoveryInternal() {
        if (!running || registered || serviceFound) return

        try {
            listener = DiscoveryListener(this)
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            Log.v(TAG, "启动服务发现: $serviceType")
        } catch (e: Exception) {
            Log.e(TAG, "启动服务发现失败", e)
            registered = false
            scheduleRetryStart()
        }
    }

    private fun scheduleRetryStart() {
        if (!running) return
        if (startFailedRetryCount >= MAX_START_RETRY) {
            Log.e(TAG, "启动服务发现重试次数已达上限")
            return
        }
        startFailedRetryCount++
        Log.v(TAG, "将在 ${RETRY_DELAY_MILLIS}ms 后重试启动 (第 $startFailedRetryCount 次)")
        mainHandler.postDelayed({
            if (running && !registered) {
                startDiscoveryInternal()
            }
        }, RETRY_DELAY_MILLIS)
    }

    private fun restartDiscoveryNow() {
        if (!running || serviceFound) return
        if (!registered) {
            startDiscoveryInternal()
            return
        }
        pendingRestart = true
        try {
            listener?.let { nsdManager.stopServiceDiscovery(it) }
        } catch (e: Exception) {
            Log.w(TAG, "停止服务发现失败，直接重新开始", e)
            pendingRestart = false
            registered = false
            listener = null
            startDiscoveryInternal()
        }
    }

    fun stop() {
        if (!running) return
        running = false
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.removeCallbacks(timeoutRunnable)
        unregisterResolveCallback()
        resolving = false
        if (registered) {
            try {
                listener?.let { nsdManager.stopServiceDiscovery(it) }
            } catch (e: Exception) {
                Log.e(TAG, "停止服务发现失败", e)
            }
        }
        listener = null
        registered = false
        pendingRestart = false
    }

    fun destroy() {
        stop()
        executor.shutdown()
    }

    private fun finishWithTimeout() {
        stop()
        onMaxRefresh?.invoke()
    }

    private fun restoreResolveState() {
        resolveCallback = null
    }

    private fun unregisterResolveCallback() {
        val callback = resolveCallback
        resolveCallback = null
        if (callback != null && BuildUtils.atLeast34) {
            try {
                nsdManager.unregisterServiceInfoCallback(
                    callback as NsdManager.ServiceInfoCallback
                )
            } catch (_: Throwable) {
            }
        }
    }

    private fun onDiscoveryStart() {
        registered = true
        startFailedRetryCount = 0
    }

    private fun onDiscoveryStop() {
        registered = false
        if (pendingRestart && running) {
            pendingRestart = false
            mainHandler.postDelayed({
                if (running && !registered && !serviceFound) {
                    startDiscoveryInternal()
                }
            }, RESTART_DELAY_MILLIS)
        }
    }

    private fun onServiceFound(info: NsdServiceInfo) {
        if (!running || serviceFound || resolving) return
        resolving = true
        resolveStartedAt = SystemClock.elapsedRealtime()
        if (serviceName == null) serviceName = info.serviceName

        if (BuildUtils.atLeast34) {
            try {
                registerServiceInfoCallback34(info)
                return
            } catch (e: Throwable) {
                Log.w(TAG, "registerServiceInfoCallback 失败，回退 resolveService", e)
            }
        }
        resolveLegacy(info)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerServiceInfoCallback34(info: NsdServiceInfo) {
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                Log.w(TAG, "注册服务信息回调失败: $errorCode，回退 resolveService")
                mainHandler.post {
                    if (!running || serviceFound) return@post
                    resolveCallback = null
                    resolving = true
                    resolveStartedAt = SystemClock.elapsedRealtime()
                    try {
                        resolveLegacy(info)
                    } catch (e: Throwable) {
                        Log.e(TAG, "resolveService 失败", e)
                        resolving = false
                    }
                }
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                val hosts = try {
                    serviceInfo.hostAddresses ?: emptyList()
                } catch (_: Throwable) {
                    emptyList()
                }
                Log.v(TAG, "服务信息更新: ${serviceInfo.serviceName}, port=${serviceInfo.port}, hosts=$hosts")
                mainHandler.post {
                    onServiceResolvedInternal(serviceInfo.port, hosts)
                }
            }

            override fun onServiceLost() {
                mainHandler.post {
                    if (resolveCallback === this) {
                        unregisterResolveCallback()
                        resolving = false
                    }
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
            }
        }
        resolveCallback = callback
        nsdManager.registerServiceInfoCallback(info, executor, callback)
    }

    @Suppress("DEPRECATION")
    private fun resolveLegacy(info: NsdServiceInfo) {
        nsdManager.resolveService(info, ResolveListener(this))
    }

    private fun onServiceLost(info: NsdServiceInfo) {
        if (info.serviceName == serviceName) observer.onChanged(-1)
    }

    private fun onServiceResolvedLegacy(resolvedService: NsdServiceInfo) {
        val host = try {
            resolvedService.host
        } catch (_: Throwable) {
            null
        }
        val hosts = if (host != null) listOf(host) else emptyList()
        resetResolving()
        onServiceResolvedInternal(resolvedService.port, hosts)
    }

    private fun resetResolving() {
        resolving = false
    }

    private fun onServiceResolvedInternal(port: Int, hosts: List<InetAddress>) {
        if (!running || serviceFound) return
        val hostSnapshot = hosts.toList()
        executor.execute {
            try {
                if (!running || serviceFound) return@execute

                val local = isLocalService(hostSnapshot)
                // 配对端口不要做普通 TCP 探测：adbd 的配对服务只接受一次 TLS 握手，
                // 额外的连接/断开可能打断系统「使用配对码配对设备」会话并让弹窗消失。
                val isPairing = serviceType == TLS_PAIRING
                val reachable = port in 1..65535 && (isPairing || isServiceReachable(hostSnapshot, port))
                Log.v(TAG, "端口验证 port=$port local=$local reachable=$reachable")

                if (local && reachable) {
                    mainHandler.post {
                        if (running && !serviceFound) {
                            serviceFound = true
                            Log.i(TAG, "已发现服务，停止搜索，端口 $port")
                            stop()
                            observer.onChanged(port)
                        }
                    }
                } else {
                    mainHandler.post {
                        if (!serviceFound) resolving = false
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "服务验证失败", e)
                mainHandler.post { resolving = false }
            }
        }
    }

    private fun isLocalService(hosts: List<InetAddress>): Boolean {
        if (hosts.isEmpty()) {
            // No host information from NsdManager: mDNS discovery only sees
            // on-link services, so rely on the port probe below.
            return true
        }
        val localAddresses = try {
            NetworkInterface.getNetworkInterfaces()
                .asSequence()
                .flatMap { it.inetAddresses.asSequence() }
                .mapNotNull { it.hostAddress }
                .toSet()
        } catch (_: Throwable) {
            emptySet()
        }
        return hosts.any { address ->
            val hostAddress = address.hostAddress
            hostAddress != null && hostAddress in localAddresses ||
                address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress
        }
    }

    /**
     * Plain TCP connect check. Unlike [ServerSocket.bind] this works no matter
     * which interface adbd listens on (127.0.0.1, Wi-Fi IP or wildcard) and it
     * does not send any ADB handshake, so no authorization dialog appears.
     */
    private fun isServiceReachable(hosts: List<InetAddress>, port: Int): Boolean {
        val candidates = if (hosts.isNotEmpty()) hosts else listOf(InetAddress.getByName("127.0.0.1"))
        for (address in candidates) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, port), 500)
                    return true
                }
            } catch (_: Throwable) {
            }
        }
        // Fallback for adbd bound on the loopback interface only.
        if (hosts.any { !it.isLoopbackAddress }) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 500)
                    return true
                }
            } catch (_: Throwable) {
            }
        }
        return false
    }

    internal class DiscoveryListener(private val adbMdns: AdbMdns) : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            Log.v(TAG, "发现已开始: $serviceType")
            adbMdns.onDiscoveryStart()
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.e(TAG, "开始发现失败: $serviceType, errorCode=$errorCode")
            adbMdns.registered = false
            adbMdns.scheduleRetryStart()
        }

        override fun onDiscoveryStopped(serviceType: String) {
            Log.v(TAG, "发现已停止: $serviceType")
            adbMdns.onDiscoveryStop()
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.e(TAG, "停止发现失败: $serviceType, errorCode=$errorCode")
            adbMdns.registered = false
            adbMdns.pendingRestart = false
            if (adbMdns.running) {
                adbMdns.mainHandler.postDelayed({
                    if (adbMdns.running && !adbMdns.registered) {
                        adbMdns.startDiscoveryInternal()
                    }
                }, RESTART_DELAY_MILLIS)
            }
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            Log.v(TAG, "发现服务: ${serviceInfo.serviceName}")
            adbMdns.onServiceFound(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            Log.v(TAG, "服务丢失: ${serviceInfo.serviceName}")
            adbMdns.onServiceLost(serviceInfo)
        }
    }

    internal class ResolveListener(private val adbMdns: AdbMdns) : NsdManager.ResolveListener {
        override fun onResolveFailed(nsdServiceInfo: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "解析服务失败: ${nsdServiceInfo.serviceName}, errorCode=$errorCode")
            adbMdns.resolving = false
        }

        override fun onServiceResolved(nsdServiceInfo: NsdServiceInfo) {
            Log.v(
                TAG,
                "解析服务成功: ${nsdServiceInfo.serviceName}, host=${nsdServiceInfo.host}, port=${nsdServiceInfo.port}"
            )
            adbMdns.onServiceResolvedLegacy(nsdServiceInfo)
        }
    }

    companion object {
        const val TLS_CONNECT = "_adb-tls-connect._tcp"
        const val TLS_PAIRING = "_adb-tls-pairing._tcp"
        const val TAG = "AdbMdns"
        const val CHECK_INTERVAL_MILLIS = 3000L
        const val INITIAL_DELAY_MILLIS = 3000L
        const val RESTART_DELAY_MILLIS = 200L
        const val RETRY_DELAY_MILLIS = 500L
        const val TICK_MILLIS = 1000L
        const val RESOLVE_TIMEOUT_MILLIS = 5000L
        const val MAX_START_RETRY = 10
        const val MAX_REFRESH_COUNT = 15
    }
}
