package roro.stellar.manager.util

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import roro.stellar.manager.R

/**
 * Opens Android's developer options with vendor-friendly fallbacks.
 *
 * On some OEM ROMs (OriginOS / HyperOS / MIUI) the implicit
 * [Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS] intent is redirected to
 * the settings home page instead of the developer page. Trying the explicit
 * Settings activity and finally the device info page keeps the action usable.
 */
object DeveloperOptions {

    private const val SETTINGS_PACKAGE = "com.android.settings"
    private const val DEVELOPMENT_SETTINGS_CLASS =
        "com.android.settings.Settings\$DevelopmentSettingsActivity"

    fun isEnabled(context: Context): Boolean = try {
        Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
            0
        ) == 1
    } catch (_: Throwable) {
        false
    }

    /**
     * Jumps to developer options. When developer options are still disabled,
     * opens the "About phone" page instead and shows how to enable them.
     */
    fun open(context: Context): Boolean {
        if (!isEnabled(context)) {
            val opened = startFirstAvailable(context, aboutDeviceIntents())
            Toast.makeText(
                context,
                context.getString(R.string.enable_developer_options_hint),
                Toast.LENGTH_LONG
            ).show()
            return opened
        }

        val opened = startFirstAvailable(context, developerIntents())
        if (!opened) {
            Toast.makeText(context, context.getString(R.string.cannot_open_dev_options), Toast.LENGTH_SHORT).show()
        }
        return opened
    }

    private fun developerIntents(): List<Intent> = listOf(
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        },
        Intent().setComponent(ComponentName(SETTINGS_PACKAGE, DEVELOPMENT_SETTINGS_CLASS)),
        Intent(Settings.ACTION_SETTINGS)
    )

    private fun aboutDeviceIntents(): List<Intent> = listOf(
        Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )

    private fun startFirstAvailable(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            try {
                context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }
}
