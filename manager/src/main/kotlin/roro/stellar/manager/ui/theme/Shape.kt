package roro.stellar.manager.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.itos.coui.shape.CouiShape

/**
 * App-level shape aliases using COUI's own [CouiShape].
 * Corner radius follows the theme setting (圆角), default 16dp.
 */
@Immutable
data class AppShapes(
    val iconMedium18: Shape = CouiShape(18.dp),
    val iconSmall: Shape = CouiShape(12.dp),
    val cardLarge: Shape = CouiShape(24.dp),
    val cardMedium24: Shape = CouiShape(24.dp),
    val cardMedium: Shape = CouiShape(16.dp),
    val buttonMedium: Shape = CouiShape(16.dp),
    val buttonSmall14: Shape = CouiShape(14.dp),
    val inputField: Shape = CouiShape(16.dp),
    val dialog: Shape = CouiShape(28.dp),
    val dialogContent: Shape = CouiShape(16.dp),
    val tag: Shape = CouiShape(6.dp),
    val fab: Shape = CouiShape(16.dp),
)

object AppShape {
    private var currentRadiusDp: Int = 16
    private var currentShapes by mutableStateOf(AppShapes())

    val shapes: AppShapes
        get() = currentShapes

    fun updateCornerRadius(radiusDp: Int) {
        val clamped = radiusDp.coerceIn(0, 32)
        if (clamped == currentRadiusDp) return
        currentRadiusDp = clamped
        currentShapes = appShapesFor(clamped)
    }
}
