package com.qalsmartkeyboard.ime

import android.text.InputType as T
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * am/ti writing modes (Phonetic, Fidel): the selector's options and selection, Phonetic as the mode every time the
 * language becomes active or a new field is started, and the phonetic key hints in the layout. Uses a fake composer
 * (no core) and the real settings adapter.
 */
class WritingModeTest {
    private class Sink : TextSink {
        val out = StringBuilder()
        var composing = ""
        override fun apply(update: ComposerUpdate) {
            repeat(update.deleteBefore) { if (out.isNotEmpty()) out.setLength(out.length - 1) }
            out.append(update.commit)
            composing = update.composing
        }
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    /** Supports every layout of the four languages; phonetic letters compose upper-cased; hints for am and ti. */
    private class Fake(private val hints: Map<String, PhoneticHints> = emptyMap(), private val fidel: Boolean = true) : Composer {
        var mode = TypingMode.abc("en")
        private var buf = ""
        override fun onKey(key: ComposerKey): ComposerUpdate {
            if (!mode.phonetic) return PassthroughComposer().onKey(key)
            return when (key) {
                is ComposerKey.Text -> { buf += key.text; ComposerUpdate(composing = buf.uppercase()) }
                ComposerKey.Commit, ComposerKey.Space -> ComposerUpdate(commit = buf.uppercase() + if (key == ComposerKey.Space) " " else "").also { buf = "" }
                else -> ComposerUpdate.NONE
            }
        }
        override fun selectCandidate(index: Int) = ComposerUpdate.NONE
        override fun reset() { buf = "" }
        override fun setMode(mode: TypingMode): Boolean { buf = ""; this.mode = mode; return supports(mode) }
        override fun supports(mode: TypingMode) = when (mode.kind) {
            LayoutKind.ABC -> true
            LayoutKind.FIDEL -> fidel && LanguageCatalog.isEthiopic(mode.language)
            LayoutKind.PHONETIC -> LanguageCatalog.isEthiopic(mode.language)
            LayoutKind.QUBEE -> mode.language == "om"
            LayoutKind.ENGLISH -> mode.language == "en"
            LayoutKind.ARABIC -> mode.language == "ar"
        }
        override fun isDraft(mode: TypingMode) = false
        override fun fidelGrid(language: String): FidelGrid? = null
        override fun phoneticHints(language: String) = hints[language]
    }

    private fun controller(prefs: ModePreferences = InMemoryModePreferences(), sink: Sink = Sink(), composer: Composer = Fake(), type: Int = T.TYPE_CLASS_TEXT): KeyboardController {
        val languages = prefs as? EnabledLanguages ?: DefaultEnabledLanguages
        return KeyboardController(sink, languages, prefs) {}.also {
            it.startField(InputProfile.from(type, 0, false, 0))
            it.composer = composer
        }
    }

    private fun KeyboardController.key(kind: KeyKind) = layout.rows.flatten().first { it.kind == kind }

    // ---------------------------------------------------------------- selector

    @Test fun amAndTiOfferPhoneticAndFidelOnly() {
        // The bar's mode toggle switches between the two; Phonetic is the default.
        val c = controller()
        assertEquals("am", c.language)
        assertEquals(listOf(LayoutKind.PHONETIC, LayoutKind.FIDEL), c.writingModeOptions)
        assertEquals(LayoutKind.PHONETIC, c.writingMode) // ADR 0007 U3 default
        c.switchLanguage("ti")
        assertEquals(listOf(LayoutKind.PHONETIC, LayoutKind.FIDEL), c.writingModeOptions)
        assertEquals(listOf("A→አ", "ሀለመ"), c.writingModeOptions.map { LanguageCatalog.writingModeLabel(it) })
    }

    @Test fun omAndEnHaveNoSelector() {
        val c = controller()
        c.switchLanguage("om")
        assertTrue(c.writingModeOptions.isEmpty())
        c.switchLanguage("en")
        assertTrue(c.writingModeOptions.isEmpty())
    }

    @Test fun fieldsThatStayLatinAndAnUnloadedCoreHaveNoSelector() {
        assertTrue(controller(type = T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD).writingModeOptions.isEmpty())
        assertTrue(controller(type = T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_EMAIL_ADDRESS).writingModeOptions.isEmpty())
        assertTrue(controller(composer = PassthroughComposer()).writingModeOptions.isEmpty())
        // Fidel data not loaded: nothing to choose between.
        assertTrue(controller(composer = Fake(fidel = false)).writingModeOptions.isEmpty())
    }

    @Test fun selectingAModeCommitsTheCompositionAndSwitchesTheLayout() {
        val sink = Sink()
        val c = controller(sink = sink)
        c.onKey(c.layout.rows.flatten().first { it.text == "s" })
        assertEquals("S", sink.composing)
        c.selectWritingMode(LayoutKind.ABC) // not offered: ignored
        assertEquals(LayoutKind.PHONETIC, c.writingMode)
        c.selectWritingMode(LayoutKind.FIDEL)
        assertEquals("S", sink.out.toString()) // committed, not lost
        assertEquals("", sink.composing)
        assertEquals(LayoutKind.FIDEL, c.writingMode)
        c.selectWritingMode(LayoutKind.QUBEE) // not offered: ignored
        assertEquals(LayoutKind.FIDEL, c.writingMode)
    }

    // ---------------------------------------------------------------- Phonetic every time

    @Test fun aLanguageSwitchAlwaysLandsOnPhonetic() {
        val c = controller()
        c.selectWritingMode(LayoutKind.FIDEL) // am
        c.switchLanguage("ti")
        assertEquals(LayoutKind.PHONETIC, c.writingMode)
        c.selectWritingMode(LayoutKind.FIDEL) // ti
        c.switchLanguage("en")
        c.switchLanguage("am")
        assertEquals(LayoutKind.PHONETIC, c.writingMode)
        c.switchLanguage("ti")
        assertEquals(LayoutKind.PHONETIC, c.writingMode)
    }

    @Test fun aNewFieldAndANewKeyboardStartInPhoneticButTheSameFieldKeepsThePick() {
        val stored = KeyboardSettings.DEFAULT
        val p = SettingsPreferences({ stored })
        val c = controller(p)
        val text = InputProfile.from(T.TYPE_CLASS_TEXT, 0, false, 0)
        c.selectWritingMode(LayoutKind.FIDEL)
        c.startField(text, sameField = true)
        c.onPreferencesChanged() // an unrelated settings change keeps the pick too
        assertEquals(LayoutKind.FIDEL, c.writingMode)
        c.startField(text)
        assertEquals(LayoutKind.PHONETIC, c.writingMode)
        assertEquals(LayoutKind.PHONETIC, controller(SettingsPreferences({ stored })).writingMode)
    }

    @Test fun aStoredFidelSettingDoesNotChangeTheStartMode() {
        val base = KeyboardSettings.DEFAULT
        val s = base.copy(languages = base.languages.map { if (it.languageCode == "am") it.copy(inputMode = InputMode.DIRECT_SCRIPT_LAYOUT) else it })
        val c = controller(SettingsPreferences({ s }))
        c.onPreferencesChanged()
        assertEquals(TypingMode("am", LayoutKind.PHONETIC), c.effectiveMode)
    }

    @Test fun omKeepsAbcTemporary() {
        val c = controller()
        c.switchLanguage("om")
        c.toggleAbc()
        assertTrue(c.effectiveMode.isAbc)
        c.switchLanguage("en")
        c.switchLanguage("om")
        assertEquals(TypingMode("om", LayoutKind.QUBEE), c.effectiveMode)
    }

    @Test fun theSheetsModeChipTogglesBothModesAndTheGlobeOpensTheSheet() {
        // U1.2: the writing modes are also on the language & typing sheet's chip; the globe's long press opens that sheet
        // and changes nothing by itself.
        val c = controller()
        var sheets = 0
        c.onLanguageSheet = { sheets++ }
        c.onLongPress(c.key(KeyKind.GLOBE))
        assertEquals(1, sheets)
        assertEquals(LayoutKind.PHONETIC, c.writingMode)
        val seen = ArrayList<LayoutKind>()
        repeat(2) { c.cycleInputMode("am"); seen += c.writingMode }
        assertEquals(listOf(LayoutKind.FIDEL, LayoutKind.PHONETIC), seen)
    }

    // ---------------------------------------------------------------- phonetic key hints in the layout

    private val hints = mapOf(
        "am" to PhoneticHints(mapOf('s' to "ስ", 'a' to "አ"), mapOf('s' to "ሽ")),
        "ti" to PhoneticHints(mapOf('s' to "ስ", 'q' to "ቕ"), emptyMap()),
    )

    @Test fun phoneticLettersCarryTheEnginesHintsPerLanguageAndShiftState() {
        val c = controller(composer = Fake(hints))
        val keys = c.layout.rows.flatten()
        val s = keys.first { it.text == "s" }
        assertEquals("ስ", s.hint)
        assertEquals("ሽ", s.shiftHint)
        assertEquals("አ", keys.first { it.text == "a" }.hint)
        val x = keys.first { it.text == "x" }
        assertEquals("", x.hint) // no single-key output: no hint
        assertEquals("", x.shiftHint)
        assertEquals("s", s.label) // the Latin letter stays the primary label
        c.switchLanguage("ti")
        val ti = c.layout.rows.flatten()
        assertEquals("ቕ", ti.first { it.text == "q" }.hint)
        assertEquals("", ti.first { it.text == "q" }.shiftHint)
    }

    @Test fun otherModesShowNoLetterHints() {
        val c = controller(composer = Fake(hints))
        c.switchLanguage("en")
        assertTrue(c.layout.rows.flatten().filter { it.isLetter }.all { it.hint.isEmpty() && it.shiftHint == null })
    }

    @Test fun hintDerivationKeepsOnlyEthiopicSingleKeyOutput() {
        val h = PhoneticHints.derive { key ->
            when (key) {
                "s" -> "ስ"
                "S" -> "ሽ"
                "a" -> "አ"
                "x" -> "x" // unmapped: echoes the letter
                "q" -> null
                "c" -> " "
                else -> ""
            }
        }
        assertEquals("ስ", h.lower('s'))
        assertEquals("ሽ", h.upper('s'))
        assertEquals("አ", h.lower('a'))
        assertEquals("", h.upper('a'))
        assertEquals("", h.lower('x'))
        assertEquals("", h.lower('q'))
        assertEquals("", h.lower('c'))
        assertFalse(h.isEmpty)
    }
}
