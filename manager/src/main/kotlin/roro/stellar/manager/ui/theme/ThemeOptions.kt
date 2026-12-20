package roro.stellar.manager.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/** 底栏样式：Material 3 / LiquidGlass / COUI。 */
enum class BottomBarStyle(val value: String) {
    MATERIAL("material"),
    LIQUID_GLASS("liquid_glass"),
    COUI("coui");

    companion object {
        fun fromValue(value: String?): BottomBarStyle = entries.find { it.value == value } ?: COUI
    }
}

/** 页面切换动画。 */
enum class PageTransitionStyle(val value: String) {
    DEFAULT("default"),
    FADE("fade"),
    SLIDE("slide"),
    NONE("none");

    companion object {
        fun fromValue(value: String?): PageTransitionStyle = entries.find { it.value == value } ?: DEFAULT
    }
}

/** 色彩风格（调色板生成策略）。 */
enum class CouiColorStyle(val value: String, val label: String) {
    TONAL_SPOT("tonal_spot", "TonalSpot"),
    VIBRANT("vibrant", "Vibrant"),
    EXPRESSIVE("expressive", "Expressive"),
    CONTENT("content", "Content"),
    NEUTRAL("neutral", "Neutral"),
    MONOCHROME("monochrome", "Monochrome");

    companion object {
        fun fromValue(value: String?): CouiColorStyle = entries.find { it.value == value } ?: TONAL_SPOT
    }
}

/** 色彩标准（Material Color Utilities 规范版本表现）。 */
enum class CouiColorSpec(val value: String, val label: String) {
    SPEC_2025("spec_2025", "SPEC_2025"),
    SPEC_2021("spec_2021", "SPEC_2021");

    companion object {
        fun fromValue(value: String?): CouiColorSpec = entries.find { it.value == value } ?: SPEC_2025
    }
}

/** 强调色预设：0 表示跟随系统动态取色（Monet）。 */
val ThemeAccentPresets: List<Int> = listOf(
    0,
    0xFFE91E63.toInt(),
    0xFF8B5CF6.toInt(),
    0xFF5B5F97.toInt(),
    0xFF3B82F6.toInt(),
    0xFF06B6D4.toInt(),
    0xFF22C55E.toInt(),
    0xFFF59E0B.toInt()
)

private fun hsvOf(argb: Int): FloatArray {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(argb, hsv)
    return hsv
}

private fun colorOfHsv(h: Float, s: Float, v: Float): Color =
    Color(android.graphics.Color.HSVToColor(floatArrayOf(
        ((h % 360f) + 360f) % 360f,
        s.coerceIn(0f, 1f),
        v.coerceIn(0f, 1f)
    )))

private fun isLight(color: Color): Boolean = color.luminance() > 0.45f

/**
 * 根据选中的强调色、色彩风格与色彩标准派生一组 Material 3 色彩角色。
 * 只覆盖强调色相关角色，页面/卡片底色仍使用宿主 surface/background。
 */
fun applyAccentToScheme(
    base: ColorScheme,
    accentArgb: Int,
    dark: Boolean,
    style: CouiColorStyle,
    spec: CouiColorSpec
): ColorScheme {
    val hsv = hsvOf(accentArgb)
    var h = hsv[0]
    var s = hsv[1]
    var v = hsv[2]

    when (style) {
        CouiColorStyle.TONAL_SPOT -> s *= 0.92f
        CouiColorStyle.VIBRANT -> {
            s = (s * 1.18f).coerceAtMost(1f)
            v = (v * 1.04f).coerceAtMost(1f)
        }
        CouiColorStyle.EXPRESSIVE -> {
            h += 12f
            s = (s * 1.22f).coerceAtMost(1f)
        }
        CouiColorStyle.CONTENT -> s *= 0.82f
        CouiColorStyle.NEUTRAL -> s *= 0.38f
        CouiColorStyle.MONOCHROME -> s = 0f
    }

    val toneScale = if (spec == CouiColorSpec.SPEC_2025) 0.96f else 1.0f
    val primary = colorOfHsv(h, s, if (dark) v * toneScale else v.coerceAtLeast(0.45f))
    val onPrimary = if (isLight(primary)) Color(0xFF1B1B1F) else Color.White

    val surface = base.surface
    val containerMix = if (spec == CouiColorSpec.SPEC_2025) 0.24f else 0.34f
    val accentForContainer = if (dark) lerp(primary, Color.White, 0.30f) else primary
    val primaryContainer = lerp(
        surface,
        accentForContainer,
        if (dark) containerMix * 1.15f else containerMix
    ).copy(alpha = 1f)
    val onPrimaryContainer = if (isLight(primaryContainer)) Color(0xFF1B1B1F) else Color(0xFFF3F0F7)

    val secondary = colorOfHsv(h + 8f, (s * 0.55f).coerceAtMost(1f), if (dark) v * 0.9f else v.coerceAtLeast(0.5f))
    val onSecondary = if (isLight(secondary)) Color(0xFF1B1B1F) else Color.White
    val secondaryContainer = lerp(surface, accentForContainer, containerMix * 0.55f)
    val onSecondaryContainer = if (isLight(secondaryContainer)) Color(0xFF1B1B1F) else Color(0xFFF1EEF6)

    val tertiaryHue = when (style) {
        CouiColorStyle.EXPRESSIVE -> h + 70f
        CouiColorStyle.VIBRANT -> h - 40f
        else -> h + 55f
    }
    val tertiary = colorOfHsv(tertiaryHue, (s * 0.8f).coerceAtMost(1f), if (dark) v * 0.95f else v.coerceAtLeast(0.5f))
    val onTertiary = if (isLight(tertiary)) Color(0xFF1B1B1F) else Color.White
    val tertiaryContainer = lerp(surface, tertiary, containerMix * 0.85f)
    val onTertiaryContainer = if (isLight(tertiaryContainer)) Color(0xFF1B1B1F) else Color(0xFFF1EEF6)

    val inversePrimary = lerp(primary, Color.White, 0.35f)

    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        inversePrimary = inversePrimary
    )
}

/** 依据圆角比例构建 Material 3 形状表。 */
fun stellarShapesFor(cornerRadiusDp: Int): Shapes {
    val scale = cornerRadiusDp.coerceIn(0, 32) / 16f
    fun s(base: Int) = RoundedCornerShape((base * scale).coerceAtLeast(0f).dp)
    return Shapes(
        extraSmall = s(4),
        small = s(8),
        medium = s(12),
        large = s(16),
        extraLarge = s(28)
    )
}

/** 依据圆角比例构建应用形状表（使用 COUI 的 CouiShape）。 */
fun appShapesFor(cornerRadiusDp: Int): AppShapes {
    val scale = cornerRadiusDp.coerceIn(0, 32) / 16f
    fun r(base: Int) = (base * scale).coerceAtLeast(0f)
    return AppShapes(
        iconMedium18 = com.itos.coui.shape.CouiShape(r(18).dp),
        iconSmall = com.itos.coui.shape.CouiShape(r(12).dp),
        cardLarge = com.itos.coui.shape.CouiShape(r(24).dp),
        cardMedium24 = com.itos.coui.shape.CouiShape(r(24).dp),
        cardMedium = com.itos.coui.shape.CouiShape(r(16).dp),
        buttonMedium = com.itos.coui.shape.CouiShape(r(16).dp),
        buttonSmall14 = com.itos.coui.shape.CouiShape(r(14).dp),
        inputField = com.itos.coui.shape.CouiShape(r(16).dp),
        dialog = com.itos.coui.shape.CouiShape(r(28).dp),
        dialogContent = com.itos.coui.shape.CouiShape(r(16).dp),
        tag = com.itos.coui.shape.CouiShape(r(6).dp),
        fab = com.itos.coui.shape.CouiShape(r(16).dp)
    )
}
