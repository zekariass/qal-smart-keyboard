package com.qalsmartkeyboard.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** The modes each language has (owner, 2026-12-24): am/ti are Phonetic or Fidel; English is its own language. */
class LanguageModeTest {
    private val phonetic = InputMode.PHONETIC_LATIN_TO_NATIVE
    private val fidel = InputMode.DIRECT_SCRIPT_LAYOUT

    @Test fun amharicAndTigrinyaArePhoneticOrFidelWithPhoneticByDefault() {
        for (code in listOf("am", "ti")) {
            assertEquals(listOf(phonetic, fidel), LanguageRules.allowedModes(code))
            assertEquals(phonetic, LanguageRules.defaultMode(code))
            assertEquals(phonetic, KeyboardSettings.DEFAULT.language(code)!!.inputMode)
        }
    }

    @Test fun aStoredLatinModeInAmharicOrTigrinyaBecomesPhonetic() {
        val s = KeyboardSettings(
            languages = listOf("am", "ti", "om").map { TypingLanguageSetting(it, inputMode = InputMode.LATIN_PASSTHROUGH) },
        ).sanitized()
        assertEquals(phonetic, s.language("am")!!.inputMode)
        assertEquals(phonetic, s.language("ti")!!.inputMode)
        assertEquals(InputMode.LATIN_PASSTHROUGH, s.language("om")!!.inputMode)
    }
}
