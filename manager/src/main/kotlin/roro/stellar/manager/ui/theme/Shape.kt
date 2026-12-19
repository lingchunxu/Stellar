package roro.stellar.manager.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.itos.coui.shape.CouiShape

/**
 * Material 3 shape scale, applied globally through [MaterialTheme].
 */
val StellarShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * App-level shape aliases using COUI's own [CouiShape] (the same continuous
 * corner shape used by COUI components), mapped onto the Material 3 scale.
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
    val shapes = AppShapes()
}
