package roro.stellar.manager.ui.features.settings

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.switch.Switch as CouiSwitch
import roro.stellar.manager.R
import roro.stellar.manager.ui.components.IconContainer
import roro.stellar.manager.ui.components.StellarSegmentedSelector
import roro.stellar.manager.ui.navigation.components.FixedTopAppBar
import roro.stellar.manager.ui.theme.AppShape
import roro.stellar.manager.ui.theme.AppSpacing
import roro.stellar.manager.ui.theme.BottomBarStyle
import roro.stellar.manager.ui.theme.CouiColorSpec
import roro.stellar.manager.ui.theme.CouiColorStyle
import roro.stellar.manager.ui.theme.PageTransitionStyle
import roro.stellar.manager.ui.theme.ThemeAccentPresets
import roro.stellar.manager.ui.theme.ThemeMode
import roro.stellar.manager.ui.theme.ThemePreferences
import kotlin.math.roundToInt

private enum class ThemeOptionDialog {
    COLOR_STYLE, COLOR_SPEC, BOTTOM_BAR_STYLE, PAGE_TRANSITION
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThemeSettingsScreen(onBackClick: () -> Unit) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val horizontalPadding = if (isLandscape) 48.dp else AppSpacing.screenHorizontalPadding
    val scrollState = rememberScrollState()
    val topBarBackdrop = rememberCouiBackdrop()

    var dialog by remember { mutableStateOf<ThemeOptionDialog?>(null) }

    val accentColor = ThemePreferences.accentColor.value
    val themeMode = ThemePreferences.themeMode.value
    val cornerRadius = ThemePreferences.cornerRadius.value
    val colorStyle = ThemePreferences.colorStyle.value
    val colorSpec = ThemePreferences.colorSpec.value
    val bottomBarStyle = ThemePreferences.bottomBarStyle.value
    val pageTransition = ThemePreferences.pageTransition.value
    val moreCoui = ThemePreferences.moreCoui.value

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            FixedTopAppBar(
                title = stringResource(R.string.theme_settings),
                backdrop = topBarBackdrop,
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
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
                .couiBackdrop(topBarBackdrop)
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(scrollState)
                .padding(paddingValues)
                .padding(horizontal = horizontalPadding)
                .padding(bottom = AppSpacing.screenBottomPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.cardSpacing)
        ) {
            Spacer(Modifier.height(AppSpacing.topBarContentSpacing))

            // 主题色（强调色）
            SectionTitle(stringResource(R.string.accent_color))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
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
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(fillBrush)
                            .then(
                                if (selected) Modifier.border(
                                    width = 3.dp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    shape = CircleShape
                                ) else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            )
                            .clickable { ThemePreferences.setAccentColor(argb) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = if (isDynamic) MaterialTheme.colorScheme.onPrimary else Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
            Text(
                text = if (accentColor == 0) stringResource(R.string.accent_dynamic)
                else stringResource(R.string.accent_custom),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // 深浅模式
            val modeLabels = ThemeMode.entries.associateWith {
                stringResource(ThemePreferences.getThemeModeDisplayNameRes(it))
            }
            StellarSegmentedSelector(
                items = ThemeMode.entries.toList(),
                selectedItem = themeMode,
                onItemSelected = { ThemePreferences.setThemeMode(it) },
                itemLabel = { modeLabels[it] ?: "" }
            )

            // 圆角
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = AppShape.shapes.cardMedium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.corner_radius),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = cornerRadiusLabel(cornerRadius),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = cornerRadius.toFloat(),
                        onValueChange = { ThemePreferences.setCornerRadius(it.roundToInt()) },
                        valueRange = 4f..28f
                    )
                }
            }

            // 选项行
            ThemeOptionCard(
                icon = Icons.Default.Palette,
                title = stringResource(R.string.color_style),
                value = colorStyle.label,
                onClick = { dialog = ThemeOptionDialog.COLOR_STYLE }
            )
            ThemeOptionCard(
                icon = Icons.Default.ColorLens,
                title = stringResource(R.string.color_spec),
                value = colorSpec.label,
                onClick = { dialog = ThemeOptionDialog.COLOR_SPEC }
            )
            ThemeOptionCard(
                icon = Icons.Default.Style,
                title = stringResource(R.string.bottom_bar_style),
                value = bottomBarStyleLabel(bottomBarStyle),
                onClick = { dialog = ThemeOptionDialog.BOTTOM_BAR_STYLE }
            )
            ThemeOptionCard(
                icon = Icons.Default.SwapHoriz,
                title = stringResource(R.string.page_transition),
                value = pageTransitionLabel(pageTransition),
                onClick = { dialog = ThemeOptionDialog.PAGE_TRANSITION }
            )

            // 更多 COUI
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = AppShape.shapes.cardMedium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AppSpacing.cardPadding),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconContainer(
                        icon = Icons.Default.AutoAwesome,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconColor = MaterialTheme.colorScheme.tertiary
                    )
                    Spacer(Modifier.width(AppSpacing.iconTextSpacing))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.more_coui),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(AppSpacing.titleSubtitleSpacing))
                        Text(
                            text = stringResource(R.string.more_coui_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    CouiSwitch(
                        checked = moreCoui,
                        onCheckedChange = { ThemePreferences.setMoreCoui(it) }
                    )
                }
            }
        }
    }

    dialog?.let { current ->
        val title: String
        val options: List<String>
        val selectedLabel: String
        when (current) {
            ThemeOptionDialog.COLOR_STYLE -> {
                title = stringResource(R.string.color_style)
                options = CouiColorStyle.entries.map { it.label }
                selectedLabel = colorStyle.label
            }
            ThemeOptionDialog.COLOR_SPEC -> {
                title = stringResource(R.string.color_spec)
                options = CouiColorSpec.entries.map { it.label }
                selectedLabel = colorSpec.label
            }
            ThemeOptionDialog.BOTTOM_BAR_STYLE -> {
                title = stringResource(R.string.bottom_bar_style)
                options = BottomBarStyle.entries.map { bottomBarStyleLabel(it) }
                selectedLabel = bottomBarStyleLabel(bottomBarStyle)
            }
            ThemeOptionDialog.PAGE_TRANSITION -> {
                title = stringResource(R.string.page_transition)
                options = PageTransitionStyle.entries.map { pageTransitionLabel(it) }
                selectedLabel = pageTransitionLabel(pageTransition)
            }
        }
        BasicAlertDialog(onDismissRequest = { dialog = null }) {
            Surface(
                shape = AppShape.shapes.dialog,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp
            ) {
                Column(modifier = Modifier.padding(AppSpacing.dialogPadding)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(12.dp))
                    options.forEachIndexed { index, option ->
                        val isSelected = option == selectedLabel
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppShape.shapes.cardMedium)
                                .clickable {
                                    when (current) {
                                        ThemeOptionDialog.COLOR_STYLE ->
                                            ThemePreferences.setColorStyle(CouiColorStyle.entries[index])
                                        ThemeOptionDialog.COLOR_SPEC ->
                                            ThemePreferences.setColorSpec(CouiColorSpec.entries[index])
                                        ThemeOptionDialog.BOTTOM_BAR_STYLE ->
                                            ThemePreferences.setBottomBarStyle(BottomBarStyle.entries[index])
                                        ThemeOptionDialog.PAGE_TRANSITION ->
                                            ThemePreferences.setPageTransition(PageTransitionStyle.entries[index])
                                    }
                                    dialog = null
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = isSelected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = option,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun ThemeOptionCard(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = AppShape.shapes.cardMedium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.cardPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconContainer(
                icon = icon,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                iconColor = MaterialTheme.colorScheme.secondary
            )
            Spacer(Modifier.width(AppSpacing.iconTextSpacing))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun cornerRadiusLabel(radiusDp: Int): String = when {
    radiusDp < 12 -> stringResource(R.string.corner_small)
    radiusDp < 20 -> stringResource(R.string.corner_medium)
    else -> stringResource(R.string.corner_large)
}

@Composable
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
