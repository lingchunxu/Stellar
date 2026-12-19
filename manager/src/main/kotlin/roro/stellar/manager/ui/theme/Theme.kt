package roro.stellar.manager.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.compat.BuildUtils.atLeast31

private val StellarTypography = Typography()

/**
 * Host theme for both Material 3 and COUI components.
 *
 * COUI-Kit is initialised with `CouiMaterial3Style()` in
 * [roro.stellar.manager.StellarApplication], so COUI components follow the
 * Material color scheme. Following the COUI demo theme, pages and cards use
 * the Material container surfaces and [LocalCouiDarkTheme] tells COUI which
 * light/dark mode is active.
 */
@Composable
fun StellarTheme(
    themeMode: ThemeMode = ThemePreferences.themeMode.value,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val systemInDarkTheme = isSystemInDarkTheme()
    val darkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.AUTO -> systemInDarkTheme
    }

    // Color scheme is remembered per theme/context: dynamic*ColorScheme() is
    // expensive and used to be rebuilt whenever StellarTheme recomposed.
    val context = LocalContext.current
    val colorScheme = remember(darkTheme, dynamicColor, context) {
        val base = when {
            dynamicColor && atLeast31 -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            darkTheme -> darkColorScheme()
            else -> lightColorScheme()
        }
        base.copy(
            surface = base.surfaceContainer,
            background = base.surfaceContainer
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StellarTypography,
        shapes = StellarShapes
    ) {
        CompositionLocalProvider(
            LocalCouiDarkTheme provides darkTheme,
            LocalContentColor provides colorScheme.onBackground
        ) {
            content()
        }
    }
}
