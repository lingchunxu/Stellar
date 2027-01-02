package roro.stellar.server.binder

import android.content.IContentProvider
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcelable
import com.stellar.api.BinderContainer
import rikka.hidden.compat.ActivityManagerApis
import rikka.hidden.compat.DeviceIdleControllerApis
import roro.stellar.server.ServerConstants.MANAGER_APPLICATION_ID
import roro.stellar.server.api.IContentProviderUtils
import roro.stellar.server.shizuku.ShizukuApiConstants
import roro.stellar.server.shizuku.ShizukuServiceIntercept
import roro.stellar.server.util.Logger
import java.util.concurrent.ConcurrentHashMap

object BinderDistributor {
    private val LOGGER = Logger("BinderDistributor")

    // 重试用异步 Handler 执行，避免 Thread.sleep(300) 阻塞分发与回调线程
    private val retryThread by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        HandlerThread("StellarBinderRetry").apply { start() }
    }
    private val retryHandler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Handler(retryThread.looper)
    }

    // 同一包 20 秒内只加一次 30s 省电临时白名单（去重但保持 30s 连续覆盖），减少系统 Doze IPC
    private val lastWhitelistAt = ConcurrentHashMap<String, Long>()

    private fun addTempWhitelistThrottled(packageName: String, userId: Int) {
        val key = "$userId:$packageName"
        val now = System.currentTimeMillis()
        val last = lastWhitelistAt[key]
        if (last != null && now - last < 20_000L) return
        if (lastWhitelistAt.size > 512) lastWhitelistAt.clear()
        try {
            DeviceIdleControllerApis.addPowerSaveTempWhitelistApp(
                packageName, 30_000L, userId, 316, "shell"
            )
            lastWhitelistAt[key] = now
        } catch (tr: Throwable) {
            LOGGER.w(tr, "将用户 %d 的 %s 加入省电临时白名单失败", userId, packageName)
        }
    }

    private fun postRetry(onRetry: () -> Unit) {
        retryHandler.postDelayed({
            try {
                onRetry()
            } catch (tr: Throwable) {
                LOGGER.w(tr, "重试发送 Binder 异常")
            }
        }, 300L)
    }

    fun sendBinderToManager(binder: Binder?): Boolean {
        return sendBinderToManager(binder, 0)
    }

    fun sendBinderToManager(binder: Binder?, userId: Int): Boolean {
        return sendBinderInternal(
            packageName = MANAGER_APPLICATION_ID,
            userId = userId,
            providerSuffix = ".stellar",
            extraKey = "roro.stellar.manager.intent.extra.BINDER",
            binderContainer = BinderContainer(binder),
            logPrefix = "",
            retry = true,
            onRetry = { sendBinderToManager(binder, userId, retry = false) }
        )
    }

    private fun sendBinderToManager(binder: Binder?, userId: Int, retry: Boolean): Boolean {
        return sendBinderInternal(
            packageName = MANAGER_APPLICATION_ID,
            userId = userId,
            providerSuffix = ".stellar",
            extraKey = "roro.stellar.manager.intent.extra.BINDER",
            binderContainer = BinderContainer(binder),
            logPrefix = "",
            retry = retry,
            onRetry = { sendBinderToManager(binder, userId, retry = false) }
        )
    }

    fun sendBinderToUserApp(
        binder: Binder?,
        packageName: String?,
        userId: Int,
        retry: Boolean = true
    ): Boolean {
        return sendBinderInternal(
            packageName = packageName,
            userId = userId,
            providerSuffix = ".stellar",
            extraKey = "roro.stellar.manager.intent.extra.BINDER",
            binderContainer = BinderContainer(binder),
            logPrefix = "",
            retry = retry,
            onRetry = { sendBinderToUserApp(binder, packageName, userId, false) }
        )
    }

    fun sendShizukuBinderToUserApp(
        shizukuIntercept: ShizukuServiceIntercept?,
        packageName: String?,
        userId: Int,
        retry: Boolean = true
    ): Boolean {
        if (shizukuIntercept == null || packageName == null) return false

        return sendBinderInternal(
            packageName = packageName,
            userId = userId,
            providerSuffix = ".shizuku",
            extraKey = ShizukuApiConstants.EXTRA_BINDER,
            binderContainer = moe.shizuku.api.BinderContainer(shizukuIntercept.asBinder()),
            logPrefix = "Shizuku ",
            retry = retry,
            onRetry = { sendShizukuBinderToUserApp(shizukuIntercept, packageName, userId, false) }
        )
    }

    private fun sendBinderInternal(
        packageName: String?,
        userId: Int,
        providerSuffix: String,
        extraKey: String,
        binderContainer: Parcelable,
        logPrefix: String,
        retry: Boolean,
        onRetry: (() -> Unit)?
    ): Boolean {
        if (packageName == null) return false

        // 非空独立 token，保证 removeContentProviderExternal 能正确释放外部引用计数
        val token: IBinder = Binder()
        val name = "$packageName$providerSuffix"
        var provider: IContentProvider? = null

        try {
            // 保持官方「先放行临时白名单再拉 Provider」的顺序，确保被冻结的目标应用能被唤醒投递
            addTempWhitelistThrottled(packageName, userId)

            provider = ActivityManagerApis.getContentProviderExternal(name, userId, token, name)
            if (provider == null) {
                LOGGER.d("%sProvider 为 null：%s，userId=%d", logPrefix, name, userId)
                return false
            }
            if (!provider.asBinder().pingBinder()) {
                LOGGER.w("%sProvider 已失效：%s，userId=%d", logPrefix, name, userId)
                if (retry && onRetry != null) postRetry(onRetry)
                return false
            }

            val extra = Bundle()
            extra.putParcelable(extraKey, binderContainer)

            val reply = IContentProviderUtils.callCompat(provider, null, name, "sendBinder", null, extra)
            if (reply != null) {
                LOGGER.i("已向用户 %d 的应用 %s 发送 %sBinder", userId, packageName, logPrefix)
                return true
            }

            LOGGER.d("向用户 %d 的应用 %s 发送 %sBinder 失败：Provider 返回 null", userId, packageName, logPrefix)
            if (retry && onRetry != null) postRetry(onRetry)
            return false
        } catch (tr: Throwable) {
            LOGGER.w(tr, "向用户 %d 的应用 %s 发送 %sBinder 异常", userId, packageName, logPrefix)
            return false
        } finally {
            try {
                ActivityManagerApis.removeContentProviderExternal(name, token)
            } catch (_: Throwable) {
            }
        }
    }
}
