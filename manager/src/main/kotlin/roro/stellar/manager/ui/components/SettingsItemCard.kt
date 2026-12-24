package roro.stellar.manager.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.itos.coui.icon.Icon as CouiIcon
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Item
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import roro.stellar.manager.ui.theme.AppSpacing

/** COUI 列表卡片容器：统一圆角、底色与裁切，供设置页等分组使用。 */
@Composable
fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = CouiPageDefaults.themeColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CouiPageDefaults.shape)
            .background(colors.card),
        content = content
    )
}

@Composable
fun SettingsSwitchCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true
) {
    val colors = CouiPageDefaults.themeColors()
    SettingsCard(modifier = modifier) {
        Item(
            modifier = Modifier.fillMaxWidth(),
            iconSize = 40.dp,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 18.dp,
                vertical = 14.dp
            ),
            icon = {
                IconContainer(
                    icon = icon,
                    containerColor = iconContainerColor,
                    iconColor = iconColor
                )
            },
            trailing = {
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    enabled = enabled
                )
            },
            title = {
                CouiText(
                    text = title,
                    kind = CouiTextKind.ItemTitle,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            summary = {
                CouiText(
                    text = subtitle,
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        )
    }
}

@Composable
fun SettingsClickableCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    iconColor: Color = MaterialTheme.colorScheme.primary
) {
    val colors = CouiPageDefaults.themeColors()
    SettingsCard(modifier = modifier) {
        Item(
            modifier = Modifier.fillMaxWidth(),
            iconSize = 40.dp,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 18.dp,
                vertical = 14.dp
            ),
            icon = {
                IconContainer(
                    icon = icon,
                    containerColor = iconContainerColor,
                    iconColor = iconColor
                )
            },
            trailing = {
                CouiIcon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.summary,
                    modifier = Modifier.size(20.dp)
                )
            },
            onClick = onClick,
            title = {
                CouiText(
                    text = title,
                    kind = CouiTextKind.ItemTitle,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            summary = {
                CouiText(
                    text = subtitle,
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        )
    }
}

@Composable
fun SettingsInnerSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = CouiPageDefaults.themeColors()
    Item(
        modifier = modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = 0.dp,
            vertical = 6.dp
        ),
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled
            )
        },
        title = {
            CouiText(
                text = title,
                kind = CouiTextKind.ItemTitle,
                modifier = Modifier.fillMaxWidth()
            )
        },
        summary = {
            CouiText(
                text = subtitle,
                kind = CouiTextKind.ItemSummary,
                color = colors.summary,
                modifier = Modifier.fillMaxWidth()
            )
        }
    )
}

@Composable
fun SettingsExpandableCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    content: @Composable () -> Unit
) {
    val rotationAngle by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "expand_arrow"
    )

    val colors = CouiPageDefaults.themeColors()
    SettingsCard(modifier = modifier) {
        Item(
            modifier = Modifier.fillMaxWidth(),
            iconSize = 40.dp,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 18.dp,
                vertical = 14.dp
            ),
            icon = {
                IconContainer(
                    icon = icon,
                    containerColor = iconContainerColor,
                    iconColor = iconColor
                )
            },
            trailing = {
                CouiIcon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = colors.summary,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(rotationAngle)
                )
            },
            onClick = { onExpandChange(!expanded) },
            title = {
                CouiText(
                    text = title,
                    kind = CouiTextKind.ItemTitle,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            summary = {
                CouiText(
                    text = subtitle,
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        )

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = CouiPageDefaults.rowPadding,
                        end = CouiPageDefaults.rowPadding,
                        bottom = CouiPageDefaults.rowPadding
                    ),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.cardSpacing)
            ) {
                content()
            }
        }
    }
}
