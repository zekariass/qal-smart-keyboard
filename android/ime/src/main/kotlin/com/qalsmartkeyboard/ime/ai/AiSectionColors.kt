package com.qalsmartkeyboard.ime.ai

import android.graphics.Color
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.toolbar.TileColors

/**
 * The colour schemes of the AI tools grid's sections (ADR 0041): Fix text is blue, Understand & reply is emerald,
 * Change tone is violet (the brand family). The tile fill is the theme's key colour blended toward the section hue —
 * a soft tint that keeps every keyboard theme recognisable — and the glyph is the saturated hue, the light or dark
 * variant that reads on that tint. The section header takes the same hue.
 */
object AiSectionColors {

    /** The saturated hue of a section for glyphs and headers, tuned for the theme's lightness. */
    fun hue(section: AiSection, light: Boolean): Int = when (section) {
        AiSection.FIX_TEXT -> if (light) 0xFF2563EB.toInt() else 0xFF60A5FA.toInt()
        AiSection.UNDERSTAND_REPLY -> if (light) 0xFF059669.toInt() else 0xFF34D399.toInt()
        AiSection.CHANGE_TONE -> if (light) 0xFF7C3AED.toInt() else 0xFFA78BFA.toInt()
    }

    /** The tile colours of a section on [theme]: key fill tinted toward the hue, the glyph in the hue. */
    fun tile(section: AiSection, theme: KeyboardTheme): TileColors {
        val hue = hue(section, theme.isLight)
        val tintAlpha = if (theme.isLight) 0.20f else 0.34f
        return TileColors(
            background = blend(theme.key, hue, tintAlpha),
            pressed = blend(theme.key, hue, tintAlpha + 0.15f),
            icon = hue,
        )
    }

    /** The section header's text colour. */
    fun header(section: AiSection, theme: KeyboardTheme): Int = hue(section, theme.isLight)

    /** Per-channel interpolation of [base] toward [toward] by [alpha], keeping [base]'s opacity. */
    internal fun blend(base: Int, toward: Int, alpha: Float): Int {
        val a = Color.alpha(base)
        val r = (Color.red(base) * (1 - alpha) + Color.red(toward) * alpha).toInt()
        val g = (Color.green(base) * (1 - alpha) + Color.green(toward) * alpha).toInt()
        val b = (Color.blue(base) * (1 - alpha) + Color.blue(toward) * alpha).toInt()
        return Color.argb(a, r, g, b)
    }
}
