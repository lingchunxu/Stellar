package roro.stellar.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import roro.stellar.Stellar
import roro.stellar.manager.AppConstants
import roro.stellar.manager.StellarSettings
import roro.stellar.manager.startup.worker.AdbStartWorker

class BootCompleteReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val mode = StellarSettings.getBootMode()
        when (mode) {
            StellarSettings.BootMode.BROADCAST -> StellarReceiverStarter.start(context)
            StellarSettings.BootMode.TCPIP_PREWARM -> AdbStartWorker.enqueuePrepareTcpip(context)
            StellarSettings.BootMode.SCRIPT -> {
                // SCRIPT 模式平时由 root 脚本（service.d）拉起。临时 Root 冷重启后会消失，
                // 脚本不会执行；这里排一个延迟 90 秒的 ADB 兜底任务：若 root 脚本已把服务拉起，
                // 兜底任务会因 Stellar 已运行直接成功退出；否则自动走 ADB 自启（前台忙时自动退避）。
                if (!Stellar.pingBinder()) {
                    Log.i(AppConstants.TAG, "SCRIPT 模式：排入延迟 90 秒的 ADB 自启兜底任务")
                    AdbStartWorker.enqueueScriptBootFallback(context)
                }
            }
            StellarSettings.BootMode.NONE -> return
        }
    }
}
