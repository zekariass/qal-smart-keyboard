package com.qalsmartkeyboard.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/*
 * Type ramp from docs/specs/design-tokens-2026-12.md. The app uses the system font (it covers Ethiopic through
 * Noto Sans Ethiopic), so every style keeps FontFamily.Default. Letter spacing is the spec's percentage of the
 * font size, as em. The spec's Keyboard styles belong to :ime and are not part of this ramp.
 */
private fun style(weight: FontWeight, size: Int, line: Int, spacingEm: Float = 0f) = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = spacingEm.em,
)

private val Display = style(FontWeight.Bold, 32, 40, -0.02f)
private val Headline = style(FontWeight.Bold, 24, 32, -0.01f)
private val TitleL = style(FontWeight.SemiBold, 20, 28, -0.005f)
private val TitleM = style(FontWeight.SemiBold, 17, 24, -0.003f)
private val BodyL = style(FontWeight.Normal, 16, 24)
private val BodyM = style(FontWeight.Normal, 14, 20)
private val BodyS = style(FontWeight.Normal, 13, 18)
private val LabelL = style(FontWeight.SemiBold, 15, 20)
private val LabelM = style(FontWeight.Medium, 13, 16)
private val LabelS = style(FontWeight.SemiBold, 11, 14, 0.04f)

val Typography = Typography(
    // Material roles without a spec style reuse the nearest one so nothing falls back to the M3 defaults.
    displayLarge = Display,
    displayMedium = Display,
    displaySmall = Display,
    headlineLarge = Headline,
    headlineMedium = Headline,
    headlineSmall = Headline,
    titleLarge = TitleL,
    titleMedium = TitleM,
    titleSmall = LabelL,
    bodyLarge = BodyL,
    bodyMedium = BodyM,
    bodySmall = BodyS,
    labelLarge = LabelL,
    labelMedium = LabelM,
    labelSmall = LabelS,
)

/** Corner radii: extraSmall 8, small 12, medium 16, large 20 (cards), extraLarge 28 (sheets). */
val ZekeyShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Spacing scale (dp) from the Dimensions collection. */
object ZekeySpacing {
    val s2 = 2.dp
    val s4 = 4.dp
    val s6 = 6.dp
    val s8 = 8.dp
    val s12 = 12.dp
    val s16 = 16.dp
    val s20 = 20.dp
    val s24 = 24.dp
    val s32 = 32.dp
    val s40 = 40.dp
}
