package com.qalsmartkeyboard.app.settings

import android.content.Context
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.LanguageRules
import com.qalsmartkeyboard.ime.FidelVariant
import com.qalsmartkeyboard.ime.InputModeChoice
import com.qalsmartkeyboard.ime.LanguageRow
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.LayoutKind
import com.qalsmartkeyboard.ime.toolbar.languageDescription

/**
 * The ways Amharic and Tigrinya can be typed, as the language page's mode cards and the keyboard's language & typing
 * sheet (U1.2) name them: Phonetic, the Fidel grid typed two-key or long-press ([FidelVariant]), and ABC (the English
 * writing mode). Every card is one saved setting: an [InputMode] plus, for the grid, the [FidelVariant].
 */
enum class TypingModeCard(val inputMode: InputMode, val variant: FidelVariant? = null) {
    PHONETIC(InputMode.PHONETIC_LATIN_TO_NATIVE),
    TWO_KEY(InputMode.DIRECT_SCRIPT_LAYOUT, FidelVariant.TWO_KEY),
    LONG_PRESS(InputMode.DIRECT_SCRIPT_LAYOUT, FidelVariant.LONG_PRESS),
    ABC(InputMode.LATIN_PASSTHROUGH),
}

object LanguageTyping {
    /** The cards a language offers: all four for the languages with several modes (am, ti), none for the others. */
    fun cards(code: String): List<TypingModeCard> =
        if (LanguageRules.allowedModes(code).size > 1) TypingModeCard.entries else emptyList()

    /** The card the keyboard opens [code] in (ADR 0044: the mode in force, and the grid's way of typing). */
    fun selected(settings: KeyboardSettings, code: String): TypingModeCard? {
        if (cards(code).isEmpty()) return null
        return when (settings.modeInForce(code)) {
            InputMode.PHONETIC_LATIN_TO_NATIVE -> TypingModeCard.PHONETIC
            InputMode.DIRECT_SCRIPT_LAYOUT ->
                if (FidelVariant.fromName(settings.fidelLayouts[code]) == FidelVariant.LONG_PRESS) TypingModeCard.LONG_PRESS else TypingModeCard.TWO_KEY
            InputMode.LATIN_PASSTHROUGH -> TypingModeCard.ABC
            null -> null
        }
    }

    /** What picking [card] saves: the mode (replacing what the keyboard remembered, ADR 0044) and the grid's variant. */
    fun apply(settings: KeyboardSettings, code: String, card: TypingModeCard): KeyboardSettings {
        val withMode = settings.withLanguageMode(code, card.inputMode)
        val variant = card.variant ?: return withMode
        return withMode.copy(fidelLayouts = withMode.fidelLayouts + (code to variant.name))
    }

    /** The keyboard-sheet row of [code] built from the saved settings. */
    fun row(settings: KeyboardSettings, code: String): LanguageRow {
        val kind = when (code) {
            "om" -> LayoutKind.QUBEE
            "en" -> LayoutKind.ENGLISH
            "ar" -> LayoutKind.ARABIC
            else -> when (selected(settings, code)) {
                TypingModeCard.TWO_KEY, TypingModeCard.LONG_PRESS -> LayoutKind.FIDEL
                TypingModeCard.ABC -> LayoutKind.ABC
                else -> LayoutKind.PHONETIC
            }
        }
        val variant = if (kind == LayoutKind.FIDEL) selected(settings, code)?.variant else null
        return LanguageRow(
            language = code,
            current = false,
            mode = InputModeChoice(kind, variant),
            modes = emptyList(),
            latin = LatinLayout.fromName(settings.latinLayouts[code]) ?: LatinLayout.DEFAULT,
            autocorrect = when (code) {
                "en" -> settings.autocorrectEnglish
                "om" -> settings.autocorrectOromo
                else -> false
            },
        )
    }

    /** "Phonetic · selam → ሰላም", "QWERTY · autocorrect on": how [code] types now, worded as on the keyboard's sheet. */
    fun description(context: Context, settings: KeyboardSettings, code: String): String =
        languageDescription(context, row(settings, code))
}
