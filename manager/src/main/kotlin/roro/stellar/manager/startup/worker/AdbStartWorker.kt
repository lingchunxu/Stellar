package roro.stellar.manager.startup.worker

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Build
import roro.stellar.manager.compat.BuildUtils.atLeast29
import roro.stellar.manager.compat.BuildUtils.atLeast31
import roro.stellar.manager.compat.BuildUtils.atLeast34
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.lifecycle.Observer
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import roro.stellar.Stellar
import roro.stellar.manager.AppConstants
import roro.stellar.manager.R
import roro.stellar.manager.StellarSettings
import roro.stellar.manager.adb.AdbAuthRequiredException
import roro.stellar.manager.adb.AdbConnectGuard
import roro.stellar.manager.adb.AdbMdns
import roro.stellar.manager.adb.AdbWirelessHelper
import roro.stellar.manager.startup.notification.BootStartNotifications
import roro.stellar.manager.util.EnvironmentUtils
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.milliseconds

class AdbStartWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = AppConstants.TAG
        private const val UNIQUE_WORK_NAME = "stellar_adb_boot_start"
        private const val SCRIPT_FALLBACK_WORK_NAME = "stellar_script_boot_adb_fallback"
        private const val KEY_MODE = "mode"
        private const val MODE_START_STELLAR = "start_stellar"
        private const val MODE_PREPARE_TCPIP = "prepare_tcpip"
        private const val MAX_RETRY_ATTEMPTS = 3

        fun enqueue(context: Context) {
            enqueue(context, MODE_START_STELLAR)
        }

        fun enqueuePrepareTcpip(context: Context) {
            enqueue(context, MODE_PREPARE_TCPIP)
        }

        /**
         * SCRIPT 模式下的延迟兜底自启：等待 90 秒让 root 脚本先尝试启动；
         * 独立队列名，不与普通 ADB 自启互相 REPLACE，使用 KEEP 避免重复任务叠加。
         */
        fun enqueueScriptBootFallback(context: Context) {
            val constraintsBuilder = Constraints.Builder()
            if (EnvironmentUtils.getAdbTcpPort() <= 0) {
                constraintsBuilder.setRequiredNetworkType(NetworkType.UNMETERED)
            }
            val request = OneTimeWorkRequestBuilder<AdbStartWorker>()
                .setConstraints(constraintsBuilder.build())
                .setInitialDelay(90L, java.util.concurrent.TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_MODE to MODE_START_STELLAR))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                SCRIPT_FALLBACK_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        private fun enqueue(context: Context, mode: String) {
            val constraintsBuilder = Constraints.Builder()
            if (EnvironmentUtils.getAdbTcpPort() <= 0) {
                constraintsBuilder.setRequiredNetworkType(NetworkType.UNMETERED)
            }
            val constraints = constraintsBuilder.build()

            val request = OneTimeWorkRequestBuilder<AdbStartWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_MODE to mode))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )

            BootStartNotifications.showNotification(
                context,
                context.getString(R.string.boot_start_waiting_wifi)
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(SCRIPT_FALLBACK_WORK_NAME)
            BootStartNotifications.dismiss(context)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override suspend fun doWork(): Result {
        try {
            val mode = inputData.getString(KEY_MODE) ?: MODE_START_STELLAR
            setForeground(createForegroundInfo(
                applicationContext.getString(
                    if (mode == MODE_PREPARE_TCPIP) {
                        R.string.boot_start_preparing_tcpip
                    } else {
                        R.string.boot_start_enabling_wireless_adb
                    }
                )
            ))

            if (mode == MODE_START_STELLAR && Stellar.pingBinder()) {
                Log.i(TAG, "Stellar 已在运行，无需重启")
                BootStartNotifications.dismiss(applicationContext)
                return Result.success()
            }

            // 用户正在前台启动页配对/查看端口时，后台自启不得发起竞争连接，
            // 否则第二个 socket 可能把系统授权/配对弹窗顶掉。
            if (mode == MODE_START_STELLAR && AdbConnectGuard.isForegroundBusy()) {
                Log.i(TAG, "前台启动/配对进行中，跳过本次后台 ADB 自启")
                return Result.success()
            }

            // 没有成功配对/连接过时不自动尝试：无线 ADB 的 TLS 握手会触发系统
            // 「允许无线调试」授权框，后台反复重试就会变成连续弹窗。
            if (!StellarSettings.isWirelessTrusted() && StellarSettings.isWirelessAuthFailed()) {
                Log.i(TAG, "无线调试尚未配对，跳过自动连接")
                BootStartNotifications.showNotification(
                    applicationContext,
                    applicationContext.getString(R.string.need_pairing_to_connect)
                )
                return Result.failure()
            }

            val cr = applicationContext.contentResolver
            if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) != 1) {
                Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1)
            }
            if (Settings.Global.getLong(cr, "adb_allowed_connection_time", 0L) != 0L) {
                Settings.Global.putLong(cr, "adb_allowed_connection_time", 0L)
            }

            // 先复用上次成功连接的端口（端口没变就完全不需要 mDNS），
            // 端口失效后再回退到系统属性端口和 mDNS 发现。
            val wirelessHelper = AdbWirelessHelper()
            val savedEndpoint = StellarSettings.getWirelessEndpoint()
                ?.takeIf { (host, savedPort) -> wirelessHelper.isPortReachable(host, savedPort) }
            val systemPort = EnvironmentUtils.getAdbTcpPort()
                .takeIf { it in 1..65535 && wirelessHelper.isPortReachable("127.0.0.1", it) }
            val host = savedEndpoint?.first ?: "127.0.0.1"
            val port = savedEndpoint?.second ?: systemPort ?: waitForAdbPort(cr)

            setForeground(createForegroundInfo(
                applicationContext.getString(
                    if (mode == MODE_PREPARE_TCPIP) {
                        R.string.boot_start_preparing_tcpip
                    } else {
                        R.string.boot_start_connecting
                    }
                )
            ))

            if (mode == MODE_PREPARE_TCPIP) {
                val targetPort = StellarSettings.getPreferences()
                    .getString(StellarSettings.TCPIP_PORT, "")
                    ?.toIntOrNull()
                    ?.takeIf { it in 1..65535 }

                if (targetPort == null) {
                    return retryWithNotification(
                        applicationContext.getString(R.string.tcpip_port_not_configured)
                    )
                }

                val prepared = try {
                    AdbStarter.prepareTcpip(host, port, targetPort)
                } catch (e: AdbAuthRequiredException) {
                    Log.w(TAG, "无线调试密钥失效，停止自动重试以避免重复弹窗", e)
                    StellarSettings.markWirelessAuthFailed()
                    BootStartNotifications.showNotification(
                        applicationContext,
                        applicationContext.getString(R.string.need_pairing_to_connect)
                    )
                    return Result.failure()
                }
                if (!prepared) {
                    Log.w(TAG, "ADB TCP/IP prepare failed")
                    return retryWithNotification(
                        applicationContext.getString(R.string.boot_start_prepare_tcpip_failed)
                    )
                }

                Settings.Global.putInt(cr, "adb_wifi_enabled", 0)
                BootStartNotifications.dismiss(applicationContext)
                return Result.success()
            }

            val started = try {
                AdbStarter.startAdb(host, port)
            } catch (e: AdbAuthRequiredException) {
                Log.w(TAG, "无线调试密钥失效，停止自动重试以避免重复弹窗", e)
                StellarSettings.markWirelessAuthFailed()
                BootStartNotifications.showNotification(
                    applicationContext,
                    applicationContext.getString(R.string.need_pairing_to_connect)
                )
                return Result.failure()
            }
            if (!started) {
                Log.w(TAG, "ADB 连接失败")
                return retryWithNotification(
                    applicationContext.getString(R.string.boot_start_connect_failed)
                )
            }

            if (AdbStarter.waitForBinder()) {
                Log.i(TAG, "Stellar 服务已通过 ADB 在开机时成功启动")
                StellarSettings.setLastLaunchMethod(StellarSettings.LaunchMethod.ADB)
                Settings.Global.putInt(cr, "adb_wifi_enabled", 0)
                BootStartNotifications.dismiss(applicationContext)
                return Result.success()
            }

            Log.w(TAG, "等待 Binder 超时")
            return retryWithNotification(
                applicationContext.getString(R.string.boot_start_binder_timeout)
            )
        } catch (e: CancellationException) {
            when {
                !atLeast31 -> {
                    BootStartNotifications.showNotification(
                        applicationContext,
                        applicationContext.getString(R.string.boot_start_connect_failed)
                    )
                }
                stopReason == WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> {
                    BootStartNotifications.showNotification(
                        applicationContext,
                        applicationContext.getString(R.string.boot_start_waiting_wifi)
                    )
                }
                stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP -> {
                    BootStartNotifications.dismiss(applicationContext)
                }
                else -> {
                    BootStartNotifications.showNotification(
                        applicationContext,
                        applicationContext.getString(R.string.boot_start_connect_failed)
                    )
                }
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AdbStartWorker 异常", e)
            if (Stellar.pingBinder()) {
                BootStartNotifications.dismiss(applicationContext)
                return Result.success()
            }
            return when (e) {
                is TimeoutException -> retryWithNotification(
                    applicationContext.getString(R.string.boot_start_port_not_found)
                )
                is SecurityException -> {
                    val messageRes = if (e.message?.contains("本地网络权限") == true) {
                        R.string.need_local_network_permission
                    } else {
                        R.string.need_pairing_to_connect
                    }
                    BootStartNotifications.showNotification(
                        applicationContext,
                        applicationContext.getString(messageRes)
                    )
                    Result.failure()
                }
                else -> retryWithNotification(
                    applicationContext.getString(R.string.boot_start_connect_failed)
                )
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun waitForAdbPort(cr: ContentResolver): Int = callbackFlow {
        setForegroundAsync(createForegroundInfo(
            applicationContext.getString(R.string.boot_start_discovering_port)
        ))

        val observer = Observer<Int> { port ->
            if (port > 0) {
                trySend(port)
            }
        }
        val adbMdns = AdbMdns(
            context = applicationContext,
            serviceType = AdbMdns.TLS_CONNECT,
            observer = observer,
            onPermissionRequired = {
                // 缺少 ACCESS_LOCAL_NETWORK 时 mDNS 永远不会返回结果，
                // 直接结束等待，避免 WorkManager 无意义地反复重试。
                close(SecurityException("缺少本地网络权限"))
            }
        )

        var awaitingAuth = false
        var timeoutJob: Job? = null
        var unlockReceiver: BroadcastReceiver? = null

        fun startDiscoveryWithTimeout() {
            adbMdns.start()
            timeoutJob?.cancel()
            timeoutJob = launch {
                delay(30_000L.milliseconds)
                close(TimeoutException("mDNS 发现超时"))
            }
        }

        fun handleAuth() {
            val km = applicationContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (km.isKeyguardLocked) {
                setForegroundAsync(createForegroundInfo(
                    applicationContext.getString(R.string.boot_start_waiting_unlock)
                ))
                val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
                unlockReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (intent.action == Intent.ACTION_USER_PRESENT) {
                            context.unregisterReceiver(this)
                            unlockReceiver = null
                            Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
                        }
                    }
                }
                applicationContext.registerReceiver(unlockReceiver, filter)
            } else {
                awaitingAuth = true
            }
            timeoutJob?.cancel()
            adbMdns.stop()
        }

        val adbWifiObserver = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                when (Settings.Global.getInt(cr, "adb_wifi_enabled", 0)) {
                    0 -> {
                        if (awaitingAuth) {
                            close(SecurityException("无线调试网络未授权"))
                        } else {
                            handleAuth()
                        }
                    }
                    1 -> startDiscoveryWithTimeout()
                }
            }
        }

        if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) != 1) {
            Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
        }
        cr.registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"), false, adbWifiObserver)
        startDiscoveryWithTimeout()

        awaitClose {
            adbMdns.stop()
            timeoutJob?.cancel()
            cr.unregisterContentObserver(adbWifiObserver)
            unlockReceiver?.let { applicationContext.unregisterReceiver(it) }
        }
    }.first()

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return createForegroundInfo(
            applicationContext.getString(R.string.boot_start_enabling_wireless_adb)
        )
    }

    private fun retryWithNotification(message: String): Result {
        BootStartNotifications.showNotification(applicationContext, message)
        // 限制后台自启的重试次数，避免连接失败时按退避周期无限重试、反复唤醒应用。
        return if (runAttemptCount >= MAX_RETRY_ATTEMPTS) Result.failure() else Result.retry()
    }

    private fun createForegroundInfo(message: String): ForegroundInfo {
        val notification = BootStartNotifications.buildStartingNotification(applicationContext, message)
        return if (atLeast34) {
            ForegroundInfo(
                BootStartNotifications.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else if (atLeast29) {
            ForegroundInfo(
                BootStartNotifications.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(
                BootStartNotifications.NOTIFICATION_ID,
                notification
            )
        }
    }
}
