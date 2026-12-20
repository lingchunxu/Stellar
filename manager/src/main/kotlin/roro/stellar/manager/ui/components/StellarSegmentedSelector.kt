package roro.stellar.manager.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.ui.theme.AppSpacing

/**
 * 分段选择器：直接使用 COUI 17.0.1 SegmentedControl。
 */
@Composable
fun <T> StellarSegmentedSelector(
    items: List<T>,
    selectedItem: T,
    onItemSelected: (T) -> Unit,
    itemLabel: (T) -> String,
    modifier: Modifier = Modifier,
    itemEnabled: (T) -> Boolean = { true },
    @Suppress("UNUSED_PARAMETER") itemHeight: Dp = AppSpacing.selectorItemHeight
) {
    if (items.isEmpty()) return
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
    SegmentedControl(
        modifier = modifier.fillMaxWidth(),
        labels = items.map(itemLabel),
        selectedIndex = selectedIndex,
        onSelected = { index ->
            val item = items.getOrNull(index)
            if (item != null && itemEnabled(item)) {
                onItemSelected(item)
            }
        },
        dark = dark
    )
}
