package roro.stellar.manager.ui.features.settings

import com.itos.coui.icons.CouiIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiSingleChoiceItem
import com.itos.coui.dialog.SingleChoiceDialog
import com.itos.coui.icon.Icon as CouiIcon
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.shape.CouiShape
import com.itos.coui.slider.Slider as CouiSlider
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.R
import roro.stellar.manager.ui.navigation.components.FixedTopAppBar
import roro.stellar.manager.ui.theme.CouiColorSpec
import roro.stellar.manager.ui.theme.CouiColorStyle
import roro.stellar.manager.ui.theme.PageTransitionStyle
import roro.stellar.manager.ui.theme.ThemeAccentPresets
import roro.stellar.manager.ui.theme.ThemeMode
import roro.stellar.manager.ui.theme.BottomBarStyle
import roro.stellar.manager.ui.theme.ThemePreferences
import kotlin.math.roundToInt

private enum class ThemeOptionDialog { COLOR_STYLE, COLOR_SPEC, BOTTOM_BAR_STYLE, PAGE_TRANSITION }

/**
 * 主题设置页：完全使用 COUI 17.0.1 组件（Scaffold / TopAppBar / Group / Item /
 * SegmentedControl / Slider / SingleChoiceDialog）构建。
 */
@Composable
internal fun ThemeSettingsScreen(onBackClick: () -> Unit) {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    val colors = CouiPageDefaults.themeColors(dark)
    var dialog by remember { mutableStateOf<ThemeOptionDialog?>(null) }

    val accentColor = ThemePreferences.accentColor.value
    val themeMode = ThemePreferences.themeMode.value
    val cornerRadius = ThemePreferences.cornerRadius.value
    val colorStyle = ThemePreferences.colorStyle.value
    val colorSpec = ThemePreferences.colorSpec.value
    val pageTransition = ThemePreferences.pageTransition.value
    val bottomBarStyle = ThemePreferences.bottomBarStyle.value

    Scaffold(
        windowInsets = WindowInsets(0),
        topBar = {
            FixedTopAppBar(
                title = stringResource(R.string.theme_settings),
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        CouiIcon(
                            imageVector = CouiIcons.Filled.Back,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(paddingValues)
                .padding(bottom = 16.dp)
        ) {
            // 强调色
            Group(title = stringResource(R.string.accent_color), colors = colors) {
                Item(
                    title = { CouiText(text = stringResource(R.string.accent_color), kind = CouiTextKind.ItemTitle) },
                    summary = {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ThemeAccentPresets.forEach { argb ->
                                val selected = argb == accentColor
                                val isDynamic = argb == 0
                                val fillBrush = if (isDynamic) {
                                    Brush.sweepGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.tertiary,
                                            MaterialTheme.colorScheme.secondary,
                                            MaterialTheme.colorScheme.primary
                                        )
                                    )
                                } else {
                                    Brush.linearGradient(listOf(Color(argb), Color(argb)))
                                }
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CouiShape(999.dp))
                                        .background(fillBrush)
                                        .then(
                                            if (selected) {
                                                Modifier.border(3.dp, colors.title, CouiShape(999.dp))
                                            } else {
                                                Modifier.border(1.dp, colors.divider, CouiShape(999.dp))
                                            }
                                        )
                                        .clickable { ThemePreferences.setAccentColor(argb) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        CouiIcon(
                                            modifier = Modifier.size(20.dp),
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = if (isDynamic) colors.title else Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                )
            }

            // 深浅模式
            Group(title = stringResource(R.string.app_theme), colors = colors) {
                Item(
                    title = { CouiText(text = stringResource(R.string.app_theme), kind = CouiTextKind.ItemTitle) },
                    summary = {
                        SegmentedControl(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            labels = ThemeMode.entries.map {
                                stringResource(ThemePreferences.getThemeModeDisplayNameRes(it))
                            },
                            selectedIndex = ThemeMode.entries.indexOf(themeMode),
                            onSelected = { ThemePreferences.setThemeMode(ThemeMode.entries[it]) },
                            dark = dark
                        )
                    }
                )
            }

            // 圆角
            Group(colors = colors) {
                Item(
                    title = { CouiText(text = stringResource(R.string.corner_radius), kind = CouiTextKind.ItemTitle) },
                    trailing = {
                        CouiText(
                            text = cornerRadiusLabel(cornerRadius),
                            kind = CouiTextKind.ItemValue,
                            color = colors.accent,
                            textAlign = TextAlign.End
                        )
                    },
                    summary = {
                        CouiSlider(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            value = cornerRadius.toFloat(),
                            onValueChange = { ThemePreferences.setCornerRadius(it.roundToInt()) },
                            dark = dark,
                            valueRange = 4f..28f,
                            steps = 23,
                            showTickMarks = true
                        )
                    }
                )
            }

            // 其余选项
            Group(colors = colors) {
                ThemeOptionItem(
                    title = stringResource(R.string.color_style),
                    value = colorStyle.label,
                    colors = colors,
                    onClick = { dialog = ThemeOptionDialog.COLOR_STYLE }
                )
                Divider()
                ThemeOptionItem(
                    title = stringResource(R.string.color_spec),
                    value = colorSpec.label,
                    colors = colors,
                    onClick = { dialog = ThemeOptionDialog.COLOR_SPEC }
                )
                Divider()
                ThemeOptionItem(
                    title = stringResource(R.string.bottom_bar_style),
                    value = bottomBarStyleLabel(bottomBarStyle),
                    colors = colors,
                    onClick = { dialog = ThemeOptionDialog.BOTTOM_BAR_STYLE }
                )
                Divider()
                ThemeOptionItem(
                    title = stringResource(R.string.page_transition),
                    value = pageTransitionLabel(pageTransition),
                    colors = colors,
                    onClick = { dialog = ThemeOptionDialog.PAGE_TRANSITION }
                )
            }
        }
    }

    val currentDialog = dialog
    if (currentDialog != null) {
        val title: String
        val optionLabels: List<String>
        val selectedIndex: Int
        val onSelected: (Int) -> Unit
        when (currentDialog) {
            ThemeOptionDialog.COLOR_STYLE -> {
                title = stringResource(R.string.color_style)
                optionLabels = CouiColorStyle.entries.map { it.label }
                selectedIndex = colorStyle.ordinal
                onSelected = {
                    ThemePreferences.setColorStyle(CouiColorStyle.entries[it])
                    dialog = null
                }
            }
            ThemeOptionDialog.COLOR_SPEC -> {
                title = stringResource(R.string.color_spec)
                optionLabels = CouiColorSpec.entries.map { it.label }
                selectedIndex = colorSpec.ordinal
                onSelected = {
                    ThemePreferences.setColorSpec(CouiColorSpec.entries[it])
                    dialog = null
                }
            }
            ThemeOptionDialog.BOTTOM_BAR_STYLE -> {
                title = stringResource(R.string.bottom_bar_style)
                optionLabels = BottomBarStyle.entries.map { bottomBarStyleLabel(it) }
                selectedIndex = bottomBarStyle.ordinal
                onSelected = {
                    ThemePreferences.setBottomBarStyle(BottomBarStyle.entries[it])
                    dialog = null
                }
            }
            ThemeOptionDialog.PAGE_TRANSITION -> {
                title = stringResource(R.string.page_transition)
                optionLabels = PageTransitionStyle.entries.map { pageTransitionLabel(it) }
                selectedIndex = pageTransition.ordinal
                onSelected = {
                    ThemePreferences.setPageTransition(PageTransitionStyle.entries[it])
                    dialog = null
                }
            }
        }
        SingleChoiceDialog(
            visible = true,
            title = title,
            items = optionLabels.mapIndexed { index, label -> CouiSingleChoiceItem(index, label) },
            selectedValue = selectedIndex,
            onItemSelected = onSelected,
            onDismissRequest = { dialog = null },
            dark = dark
        )
    }
}

@Composable
private fun ThemeOptionItem(
    title: String,
    value: String,
    colors: com.itos.coui.layout.CouiPageColors,
    onClick: () -> Unit
) {
    Item(
        title = { CouiText(text = title, kind = CouiTextKind.ItemTitle) },
        summary = { CouiText(text = value, kind = CouiTextKind.ItemSummary, color = colors.summary) },
        trailing = {
            CouiIcon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null
            )
        },
        onClick = onClick
    )
}

@Composable
private fun cornerRadiusLabel(radiusDp: Int): String = when {
    radiusDp < 12 -> stringResource(R.string.corner_small)
    radiusDp < 20 -> stringResource(R.string.corner_medium)
    else -> stringResource(R.string.corner_large)
}

private fun bottomBarStyleLabel(style: BottomBarStyle): String = when (style) {
    BottomBarStyle.MATERIAL -> "Material"
    BottomBarStyle.LIQUID_GLASS -> "LiquidGlass"
    BottomBarStyle.COUI -> "COUI"
}

@Composable
private fun pageTransitionLabel(style: PageTransitionStyle): String = when (style) {
    PageTransitionStyle.DEFAULT -> stringResource(R.string.transition_default)
    PageTransitionStyle.FADE -> stringResource(R.string.transition_fade)
    PageTransitionStyle.SLIDE -> stringResource(R.string.transition_slide)
    PageTransitionStyle.NONE -> stringResource(R.string.transition_none)
}
