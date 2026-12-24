package com.qalsmartkeyboard.app.settings

import android.content.Context
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.FidelVariant
import com.qalsmartkeyboard.ime.InputModeChoice
import com.qalsmartkeyboard.ime.LanguageCatalog
import com.qalsmartkeyboard.ime.LanguageRow
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.LayoutKind
import com.qalsmartkeyboard.ime.toolbar.languageDescription

/**
 * The two ways of typing the Fidel grid (ሀለመ) of Amharic and Tigrinya, as the language page's cards name them
 * ([FidelVariant]). There is no start-mode choice: the keyboard always opens these languages in Phonetic, and the mode
 * pill switches to the grid.
 */
enum class TypingModeCard(val variant: FidelVariant) {
    TWO_KEY(FidelVariant.TWO_KEY),
    LONG_PRESS(FidelVariant.LONG_PRESS),
}

object LanguageTyping {
    /** The grid cards a language offers: both for am and ti, none for the others. */
    fun cards(code: String): List<TypingModeCard> = if (LanguageCatalog.isEthiopic(code)) TypingModeCard.entries else emptyList()

    /** The way [code]'s grid is typed. */
    fun selected(settings: KeyboardSettings, code: String): TypingModeCard? {
        if (cards(code).isEmpty()) return null
        return if (FidelVariant.fromName(settings.fidelLayouts[code]) == FidelVariant.LONG_PRESS) TypingModeCard.LONG_PRESS else TypingModeCard.TWO_KEY
    }

    /** What picking [card] saves: the grid's way of typing. */
    fun apply(settings: KeyboardSettings, code: String, card: TypingModeCard): KeyboardSettings =
        if (card !in cards(code)) settings else settings.copy(fidelLayouts = settings.fidelLayouts + (code to card.variant.name))

    /** The keyboard-sheet row of [code] built from the saved settings. */
    fun row(settings: KeyboardSettings, code: String): LanguageRow {
        val kind = when (code) {
            "om" -> LayoutKind.QUBEE
            "en" -> LayoutKind.ENGLISH
            "ar" -> LayoutKind.ARABIC
            else -> LayoutKind.PHONETIC
        }
        return LanguageRow(
            language = code,
            current = false,
            mode = InputModeChoice(kind),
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
