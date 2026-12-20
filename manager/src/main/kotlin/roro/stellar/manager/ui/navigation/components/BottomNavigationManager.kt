package roro.stellar.manager.ui.navigation.components

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar as CouiNavigationBar
import com.itos.coui.floatingactionbutton.CouiFabColor
import com.itos.coui.floatingactionbutton.CouiFabDefaults
import com.itos.coui.shape.CouiCapsuleShape
import com.itos.coui.shape.CouiShape
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.R
import roro.stellar.manager.compat.BuildUtils
import roro.stellar.manager.ui.features.manager.ManagerActivity
import roro.stellar.manager.ui.navigation.routes.MainScreen
import roro.stellar.manager.ui.theme.BottomBarStyle
import roro.stellar.manager.ui.theme.ThemeMode
import roro.stellar.manager.ui.theme.ThemePreferences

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
            screen.icon,
            screen.iconFilled
        )
    }
    val circleShape = remember { CouiShape(999.dp, cornerWeight = 2f) }
    val rightContainerColor = CouiFabDefaults.containerColor(CouiFabColor.Notes, dark)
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
            leftIcon = Icons.Default.Contrast,
            leftDescription = stringResource(R.string.toggle_theme_mode),
            leftVisible = true,
            onLeftClick = {
                val next = when (ThemePreferences.themeMode.value) {
                    ThemeMode.AUTO -> ThemeMode.LIGHT
                    ThemeMode.LIGHT -> ThemeMode.DARK
                    ThemeMode.DARK -> ThemeMode.AUTO
                }
                ThemePreferences.setThemeMode(next)
            },
            rightIcon = Icons.Default.Palette,
            rightDescription = stringResource(R.string.theme_settings),
            rightVisible = true,
            onRightClick = {
                context.startActivity(ManagerActivity.createThemeSettingsIntent(context))
            },
            rightContainerColor = rightContainerColor,
            dark = dark,
            lightColor = Color.White,
            circleShape = circleShape,
            capsuleShape = CouiCapsuleShape,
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

/**
 * LiquidGlass 底栏：胶囊形玻璃面板（半透明渐变 + 高光描边 + 选中高亮）。
 */
@Composable
private fun LiquidGlassBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    val topColor = if (dark) Color(0x40FFFFFF) else Color(0xF2FFFFFF)
    val midColor = if (dark) Color(0x1FFFFFFF) else Color(0xCCFFFFFF)
    val bottomColor = if (dark) Color(0x33FFFFFF) else Color(0xD9FFFFFF)
    val borderBrush = Brush.verticalGradient(
        if (dark) listOf(Color(0x80FFFFFF), Color(0x1AFFFFFF))
        else listOf(Color(0xFFFFFFFF), Color(0x40FFFFFF))
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp)
                .clip(CouiCapsuleShape)
                .background(Brush.verticalGradient(listOf(topColor, midColor, bottomColor)))
                .border(1.dp, borderBrush, CouiCapsuleShape)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MainScreen.entries.forEachIndexed { index, screen ->
                val selected = index == selectedIndex
                val contentColor = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                val itemBrush = if (selected) {
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
                        )
                    )
                } else {
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(vertical = 5.dp)
                        .clip(CouiCapsuleShape)
                        .background(itemBrush)
                        .clickable { onItemClick(index) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (selected) screen.iconFilled else screen.icon,
                        contentDescription = stringResource(screen.labelRes),
                        tint = contentColor,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(screen.labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = contentColor
                    )
                }
            }
        }
    }
}

@Composable
fun StandardBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    val style = ThemePreferences.bottomBarStyle.value
    val moreCoui = ThemePreferences.moreCoui.value
    when {
        style == BottomBarStyle.LIQUID_GLASS ->
            LiquidGlassBottomNavigation(selectedIndex, onItemClick)
        style == BottomBarStyle.COUI && moreCoui && BuildUtils.atLeast34 ->
            CouiBottomNavigation(selectedIndex, onItemClick)
        else ->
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
