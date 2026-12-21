package roro.stellar.manager.ui.navigation.components

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.icons.CouiIcons
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar as CouiNavigationBar
import com.itos.coui.shape.CouiCapsuleShape
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.R
import roro.stellar.manager.compat.BuildUtils
import roro.stellar.manager.ui.features.manager.ManagerActivity
import roro.stellar.manager.ui.navigation.routes.MainScreen
import roro.stellar.manager.ui.theme.BottomBarStyle
import roro.stellar.manager.ui.theme.ThemeMode
import roro.stellar.manager.ui.theme.ThemePreferences
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
private fun mainScreenIcon(screen: MainScreen, selected: Boolean): ImageVector =
    if (selected) screen.iconFilled else screen.icon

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
            // 选中项实心纯色，未选中项发白/变淡，切换页面时对比更明显。
            selectedColor = if (dark) Color.White else Color.Black,
            unselectedColor = if (dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.4f),
            onSelection = { onItemClick(it) }
        )
    }
}

@Composable
private fun SwipeableNavBar(
    itemCount: Int,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    edgePaddingPx: Float = 0f,
    content: @Composable (dragFraction: Float?, dragModifier: Modifier) -> Unit
) {
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    val haptics = LocalHapticFeedback.current
    val dragModifier = Modifier.pointerInput(itemCount, edgePaddingPx) {
        fun positionAt(x: Float): Float {
            val usable = (size.width - edgePaddingPx * 2f).coerceAtLeast(1f)
            return (((x - edgePaddingPx) / usable) * itemCount - 0.5f)
                .coerceIn(0f, (itemCount - 1).toFloat())
        }
        fun indexAt(position: Float): Int =
            (position + 0.5f).toInt().coerceIn(0, itemCount - 1)

        detectHorizontalDragGestures(
            onDragStart = { offset ->
                dragPosition = positionAt(offset.x)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            onHorizontalDrag = { change, _ ->
                val oldIndex = dragPosition?.let(::indexAt)
                val position = positionAt(change.position.x)
                if (oldIndex != indexAt(position)) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                dragPosition = position
            },
            onDragEnd = {
                val target = dragPosition?.let(::indexAt)
                dragPosition = null
                target?.let(onSelect)
            },
            onDragCancel = { dragPosition = null }
        )
    }
    content(dragPosition, dragModifier)
}

@Composable
private fun MaterialBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    val count = MainScreen.entries.size
    SwipeableNavBar(count, selectedIndex, onItemClick) { dragFraction, dragModifier ->
        val animatedPosition by animateFloatAsState(
            targetValue = selectedIndex.toFloat(),
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            label = "materialBarPosition"
        )
        val position = dragFraction ?: animatedPosition
        val activeIndex = (position + 0.5f).toInt().coerceIn(0, count - 1)
        val density = LocalDensity.current

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .navigationBarsPadding()
                .then(dragModifier)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
            ) {
                val itemWidthPx = with(density) { (maxWidth / count).toPx() }
                val indicatorWidthPx = with(density) { 64.dp.toPx() }
                val indicatorHeightPx = with(density) { 32.dp.toPx() }
                val indicatorTopPx = with(density) { 12.dp.toPx() }
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = ((position + 0.5f) * itemWidthPx - indicatorWidthPx / 2f).roundToInt(),
                                y = indicatorTopPx.roundToInt()
                            )
                        }
                        .size(64.dp, 32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().height(80.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    MainScreen.entries.forEachIndexed { index, screen ->
                        val isSelected = index == activeIndex
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable { onItemClick(index) }
                                .padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier.size(64.dp, 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = mainScreenIcon(screen, isSelected),
                                    contentDescription = stringResource(screen.labelRes),
                                    tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(screen.labelRes),
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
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
    val count = MainScreen.entries.size
    val edgePaddingPx = with(LocalDensity.current) { 20.dp.toPx() }
    SwipeableNavBar(count, selectedIndex, onItemClick, edgePaddingPx) { dragFraction, dragModifier ->
        val animatedPosition by animateFloatAsState(
            targetValue = selectedIndex.toFloat(),
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            label = "liquidGlassBarPosition"
        )
        val position = dragFraction ?: animatedPosition
        Box(
            modifier = dragModifier
                .fillMaxWidth()
                .navigationBarsPadding()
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
                    val weight = (1f - abs(index - position)).coerceIn(0f, 1f)
                    val selected = weight > 0.5f
                    val contentColor = lerp(
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        MaterialTheme.colorScheme.primary,
                        weight
                    )
                    val itemBrush = Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.20f * weight),
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.06f * weight)
                        )
                    )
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
                            imageVector = mainScreenIcon(screen, selected),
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
}

@Composable
fun StandardBottomNavigation(
    selectedIndex: Int,
    onItemClick: (Int) -> Unit
) {
    val style = ThemePreferences.bottomBarStyle.value
    when {
        style == BottomBarStyle.LIQUID_GLASS ->
            LiquidGlassBottomNavigation(selectedIndex, onItemClick)
        style == BottomBarStyle.COUI && BuildUtils.atLeast34 ->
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
