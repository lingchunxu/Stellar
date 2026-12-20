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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar as CouiNavigationBar
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.compat.BuildUtils
import roro.stellar.manager.ui.navigation.routes.MainScreen

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
private fun CouiBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    val renderer = remember { CouiFloatingRenderer() }
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    val items = MainScreen.entries.map { screen ->
        CouiNavigationItem(
            stringResource(screen.labelRes),
            screen.icon,
            screen.iconFilled
        )
    }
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
            dark = dark,
            onSelection = { onItemClick(it) }
        )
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
        NavigationBar {
            MainScreen.entries.forEachIndexed { index, screen ->
                val isSelected = selectedIndex == index

                NavigationBarItem(
                    icon = {
                        Icon(
                            imageVector = if (isSelected) screen.iconFilled else screen.icon,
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
                            imageVector = if (isSelected) screen.iconFilled else screen.icon,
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
