package roro.stellar.manager.ui.navigation.components

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.icons.CouiIcons
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar as CouiNavigationBar
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.R
import roro.stellar.manager.compat.BuildUtils
import roro.stellar.manager.ui.features.manager.ManagerActivity
import roro.stellar.manager.ui.navigation.routes.MainScreen
import roro.stellar.manager.ui.theme.ThemeMode
import roro.stellar.manager.ui.theme.ThemePreferences

@Composable
private fun mainScreenIcon(screen: MainScreen, filled: Boolean): ImageVector = when (screen) {
    MainScreen.Home -> CouiIcons.Filled.ShieldCheck
    MainScreen.Apps -> CouiIcons.Filled.Grid
    MainScreen.Terminal -> if (filled) screen.iconFilled else screen.icon
    MainScreen.Settings -> if (filled) CouiIcons.Filled.Setting else CouiIcons.Outlined.Setting
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
private fun CouiBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    val renderer = remember { CouiFloatingRenderer() }
    val context = LocalContext.current
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    val items = MainScreen.entries.map { screen ->
        CouiNavigationItem(
            stringResource(screen.labelRes),
            mainScreenIcon(screen, false),
            mainScreenIcon(screen, true)
        )
    }
    val themeToggleAction = CouiNavigationBarAction(
        icon = CouiIcons.Filled.DarkLight,
        contentDescription = stringResource(R.string.toggle_theme_mode),
        onClick = {
            val next = when (ThemePreferences.themeMode.value) {
                ThemeMode.AUTO -> ThemeMode.LIGHT
                ThemeMode.LIGHT -> ThemeMode.DARK
                ThemeMode.DARK -> ThemeMode.AUTO
            }
            ThemePreferences.setThemeMode(next)
        }
    )
    val themeSettingsAction = CouiNavigationBarAction(
        icon = CouiIcons.Filled.Setting,
        contentDescription = stringResource(R.string.theme_settings),
        onClick = {
            context.startActivity(ManagerActivity.createThemeSettingsIntent(context))
        },
        style = CouiNavigationBarDefaults.coloredActionStyle(dark = dark)
    )
    // 略微放大底栏：只放大 COUI NavigationBar 的密度，不影响页面其余部分。
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = density.density * 1.12f,
            fontScale = density.fontScale
        )
    ) {
        CouiNavigationBar(
            modifier = Modifier.fillMaxWidth(),
            renderer = renderer,
            items = items,
            selectedIndex = selectedIndex,
            leftAction = themeToggleAction,
            rightAction = themeSettingsAction,
            dark = dark,
            onSelection = { onItemClick(it) }
        )
    }
}

@Composable
private fun MaterialBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    NavigationBar {
        MainScreen.entries.forEachIndexed { index, screen ->
            val isSelected = selectedIndex == index

            NavigationBarItem(
                icon = {
                    Icon(
                        imageVector = mainScreenIcon(screen, isSelected),
                        contentDescription = stringResource(screen.labelRes),
                        modifier = Modifier.size(24.dp)
                    )
                },
                label = {
                    Text(text = stringResource(screen.labelRes))
                },
                selected = isSelected,
                onClick = { onItemClick(index) }
            )
        }
    }
}

@Composable
fun StandardBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    if (BuildUtils.atLeast34) {
        CouiBottomNavigation(selectedIndex, onItemClick)
    } else {
        MaterialBottomNavigation(selectedIndex, onItemClick)
    }
}

@Composable
fun StandardNavigationRail(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    NavigationRail(
        modifier = Modifier.fillMaxHeight()
    ) {
        Column(
            modifier = Modifier.fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MainScreen.entries.forEachIndexed { index, screen ->
                val isSelected = selectedIndex == index

                NavigationRailItem(
                    icon = {
                        Icon(
                            imageVector = mainScreenIcon(screen, isSelected),
                            contentDescription = stringResource(screen.labelRes),
                            modifier = Modifier.size(24.dp)
                        )
                    },
                    label = {
                        Text(text = stringResource(screen.labelRes))
                    },
                    selected = isSelected,
                    onClick = { onItemClick(index) }
                )
            }
        }
    }
}
