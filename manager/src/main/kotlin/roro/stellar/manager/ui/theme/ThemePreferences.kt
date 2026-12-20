package roro.stellar.manager.ui.theme

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import roro.stellar.manager.R
import roro.stellar.manager.StellarSettings
import roro.stellar.manager.StellarSettings.BOTTOM_BAR_STYLE
import roro.stellar.manager.StellarSettings.COLOR_SPEC
import roro.stellar.manager.StellarSettings.COLOR_STYLE
import roro.stellar.manager.StellarSettings.MORE_COUI
import roro.stellar.manager.StellarSettings.PAGE_TRANSITION
import roro.stellar.manager.StellarSettings.THEME_ACCENT
import roro.stellar.manager.StellarSettings.THEME_CORNER_RADIUS
import roro.stellar.manager.StellarSettings.THEME_MODE

enum class ThemeMode(val value: String) {
    LIGHT("light"),
    DARK("dark"),
    AUTO("auto");

    companion object {
        fun fromValue(value: String): ThemeMode = entries.find { it.value == value } ?: AUTO
    }
}

enum class StartPage(val value: String) {
    HOME("home"),
    APPS("apps"),
    TERMINAL("terminal");

    companion object {
        fun fromValue(value: String): StartPage = entries.find { it.value == value } ?: HOME
    }
}

object ThemePreferences {

    private var _themeMode: MutableState<ThemeMode>? = null
    private var _startPage: MutableState<StartPage>? = null
    private var _accentColor: MutableState<Int>? = null
    private var _cornerRadius: MutableState<Int>? = null
    private var _bottomBarStyle: MutableState<BottomBarStyle>? = null
    private var _pageTransition: MutableState<PageTransitionStyle>? = null
    private var _colorStyle: MutableState<CouiColorStyle>? = null
    private var _colorSpec: MutableState<CouiColorSpec>? = null
    private var _moreCoui: MutableState<Boolean>? = null

    val themeMode: MutableState<ThemeMode>
        get() {
            if (_themeMode == null) {
                val savedValue = StellarSettings.getPreferences()
                    .getString(THEME_MODE, ThemeMode.AUTO.value) ?: ThemeMode.AUTO.value
                _themeMode = mutableStateOf(ThemeMode.fromValue(savedValue))
            }
            return _themeMode!!
        }

    val startPage: MutableState<StartPage>
        get() {
            if (_startPage == null) {
                val savedValue = StellarSettings.getPreferences()
                    .getString(StellarSettings.START_PAGE, StartPage.HOME.value) ?: StartPage.HOME.value
                _startPage = mutableStateOf(StartPage.fromValue(savedValue))
            }
            return _startPage!!
        }

    /** 强调色 ARGB；0 表示跟随系统动态取色。 */
    val accentColor: MutableState<Int>
        get() {
            if (_accentColor == null) {
                _accentColor = mutableStateOf(
                    StellarSettings.getPreferences().getInt(THEME_ACCENT, 0)
                )
            }
            return _accentColor!!
        }

    /** 圆角基准 dp（默认 16dp）。 */
    val cornerRadius: MutableState<Int>
        get() {
            if (_cornerRadius == null) {
                _cornerRadius = mutableStateOf(
                    StellarSettings.getPreferences()
                        .getInt(THEME_CORNER_RADIUS, StellarSettings.DEFAULT_CORNER_RADIUS)
                )
            }
            return _cornerRadius!!
        }

    val bottomBarStyle: MutableState<BottomBarStyle>
        get() {
            if (_bottomBarStyle == null) {
                _bottomBarStyle = mutableStateOf(
                    BottomBarStyle.fromValue(
                        StellarSettings.getPreferences().getString(BOTTOM_BAR_STYLE, null)
                    )
                )
            }
            return _bottomBarStyle!!
        }

    val pageTransition: MutableState<PageTransitionStyle>
        get() {
            if (_pageTransition == null) {
                _pageTransition = mutableStateOf(
                    PageTransitionStyle.fromValue(
                        StellarSettings.getPreferences().getString(PAGE_TRANSITION, null)
                    )
                )
            }
            return _pageTransition!!
        }

    val colorStyle: MutableState<CouiColorStyle>
        get() {
            if (_colorStyle == null) {
                _colorStyle = mutableStateOf(
                    CouiColorStyle.fromValue(
                        StellarSettings.getPreferences().getString(COLOR_STYLE, null)
                    )
                )
            }
            return _colorStyle!!
        }

    val colorSpec: MutableState<CouiColorSpec>
        get() {
            if (_colorSpec == null) {
                _colorSpec = mutableStateOf(
                    CouiColorSpec.fromValue(
                        StellarSettings.getPreferences().getString(COLOR_SPEC, null)
                    )
                )
            }
            return _colorSpec!!
        }

    val moreCoui: MutableState<Boolean>
        get() {
            if (_moreCoui == null) {
                _moreCoui = mutableStateOf(
                    StellarSettings.getPreferences().getBoolean(MORE_COUI, true)
                )
            }
            return _moreCoui!!
        }

    fun setThemeMode(mode: ThemeMode) {
        themeMode.value = mode
        StellarSettings.getPreferences().edit { putString(THEME_MODE, mode.value) }
    }

    fun setStartPage(page: StartPage) {
        startPage.value = page
        StellarSettings.getPreferences().edit { putString(StellarSettings.START_PAGE, page.value) }
    }

    fun setAccentColor(argb: Int) {
        accentColor.value = argb
        StellarSettings.getPreferences().edit { putInt(THEME_ACCENT, argb) }
    }

    fun setCornerRadius(dp: Int) {
        val value = dp.coerceIn(0, 32)
        cornerRadius.value = value
        StellarSettings.getPreferences().edit { putInt(THEME_CORNER_RADIUS, value) }
    }

    fun setBottomBarStyle(style: BottomBarStyle) {
        bottomBarStyle.value = style
        StellarSettings.getPreferences().edit { putString(BOTTOM_BAR_STYLE, style.value) }
    }

    fun setPageTransition(style: PageTransitionStyle) {
        pageTransition.value = style
        StellarSettings.getPreferences().edit { putString(PAGE_TRANSITION, style.value) }
    }

    fun setColorStyle(style: CouiColorStyle) {
        colorStyle.value = style
        StellarSettings.getPreferences().edit { putString(COLOR_STYLE, style.value) }
    }

    fun setColorSpec(spec: CouiColorSpec) {
        colorSpec.value = spec
        StellarSettings.getPreferences().edit { putString(COLOR_SPEC, spec.value) }
    }

    fun setMoreCoui(enabled: Boolean) {
        moreCoui.value = enabled
        StellarSettings.getPreferences().edit { putBoolean(MORE_COUI, enabled) }
    }

    /**
     * 浮动底栏（COUI / LiquidGlass）需要给正文留出的底部空间；
     * 主壳层对浮动底栏不再用 padding 裁掉内容，否则底栏拿不到可采样的页面内容。
     */
    val floatingBottomBarInset: Dp
        get() {
            val style = bottomBarStyle.value
            val more = moreCoui.value
            val floating = style == BottomBarStyle.LIQUID_GLASS ||
                (style == BottomBarStyle.COUI && more && roro.stellar.manager.compat.BuildUtils.atLeast34)
            return if (floating) 76.dp else 0.dp
        }

    fun getThemeModeDisplayNameRes(mode: ThemeMode): Int = when (mode) {
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
        ThemeMode.AUTO -> R.string.theme_auto
    }

    fun getStartPageDisplayNameRes(page: StartPage): Int = when (page) {
        StartPage.HOME -> R.string.nav_home
        StartPage.APPS -> R.string.nav_apps
        StartPage.TERMINAL -> R.string.nav_terminal
    }
}
