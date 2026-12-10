package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.theme.KeyboardTheme

/**
 * The hues of the AI tools grid's section headers (ADR 0041): Fix text is blue, Understand & reply is emerald,
 * Change tone is violet (the brand family), in the light or dark variant that reads on the keyboard background.
 * The tiles themselves draw in the theme's key colours, as every grid tile does — the hue marks the headers only.
 */
object AiSectionColors {

    /** The saturated hue of a section for headers, tuned for the theme's lightness. */
    fun hue(section: AiSection, light: Boolean): Int = when (section) {
        AiSection.FIX_TEXT -> if (light) 0xFF2563EB.toInt() else 0xFF60A5FA.toInt()
        AiSection.UNDERSTAND_REPLY -> if (light) 0xFF059669.toInt() else 0xFF34D399.toInt()
        AiSection.CHANGE_TONE -> if (light) 0xFF7C3AED.toInt() else 0xFFA78BFA.toInt()
    }

    /** The section header's text colour. */
    fun header(section: AiSection, theme: KeyboardTheme): Int = hue(section, theme.isLight)
}
