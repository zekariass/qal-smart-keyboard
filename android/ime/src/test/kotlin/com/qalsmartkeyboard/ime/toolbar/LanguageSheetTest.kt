package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.CoreTestEnv
import com.qalsmartkeyboard.ime.FidelVariant
import com.qalsmartkeyboard.ime.InputModeChoice
import com.qalsmartkeyboard.ime.KeyKind
import com.qalsmartkeyboard.ime.LayoutKind
import com.qalsmartkeyboard.ime.SettingsPreferences
import com.qalsmartkeyboard.ime.TypingMode
import com.qalsmartkeyboard.ime.ai.AiTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U1.2: the language & typing sheet with the real keyboard controller, core and settings adapter, wired as the service
 * wires it: the globe's long press opens it, a row switches language, the am/ti chip changes the input mode (saved and
 * read back after a restart), an open composition is committed before any switch, and the space bar names the language.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class LanguageSheetTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val keysPx = (250 * d).toInt()

    /** The keyboard as the service wires it; [settings] is the store, updated at once by every save. */
    private class Rig(initial: KeyboardSettings, ctx: Context, keysPx: Int, type: Int = InputType.TYPE_CLASS_TEXT) {
        private val widthPx = (411 * ctx.resources.displayMetrics.density).toInt()
        var settings = initial
        val prefs = SettingsPreferences(
            { settings },
            saveWritingMode = { l, m -> settings = settings.copy(writingModes = settings.writingModes + (l to m)) },
            saveSettings = { t -> settings = t(settings) },
            saveLastMode = { l, m -> settings = settings.copy(lastModes = settings.lastModes + (l to m)) },
        )
        val s = CoreTestEnv.Session(type = type, languages = prefs, prefs = prefs)
        val host = object : ToolHost {
            val calls = ArrayList<String>()
            override fun openTranslate() {}
            override fun runAiTool(tool: AiTool) {}
            override fun openEmoji() {}
            override fun startVoice() {}
            override fun openLanguages() { calls += "languages" }
            override fun openTheme() {}
            override fun openSettings() {}
            override fun switchLanguage(language: String) {
                s.c.switchLanguage(language)
                s.ed.deliver(s.adapter)
            }
            override fun closeOtherPanels() {
                s.c.commitComposition()
                s.ed.deliver(s.adapter)
            }
        }
        val tools = ToolsController(host, { ToolContext(s.c.profile, writingModes = s.c.languageSheetOffered) })
        val sheet = LanguageSheetView(ctx).also {
            it.heightProvider = { keysPx }
            it.rows = { s.c.languageRows() }
            it.onChoose = { l -> tools.chooseLanguage(l) }
            it.onCycleMode = { l ->
                s.c.cycleInputMode(l)
                s.ed.deliver(s.adapter)
            }
        }

        init {
            s.c.onLanguageSheet = { tools.openLanguageSheet() }
            s.c.onPreferencesChanged() // the first settings load, as the service does
        }

        fun longPressGlobe() {
            s.c.onLongPress(s.key(KeyKind.GLOBE))
            if (tools.panel == ToolPanel.LANGUAGE) show()
        }

        fun show() {
            sheet.render()
            sheet.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)
        }

        fun space(): String = s.key(KeyKind.SPACE).label
        fun hasVowelRow() = s.c.layout.rows.flatten().any { it.kind == KeyKind.FIDEL_VOWEL }
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private val phonetic = InputModeChoice(LayoutKind.PHONETIC)
    private val twoKey = InputModeChoice(LayoutKind.FIDEL, FidelVariant.TWO_KEY)
    private val longPress = InputModeChoice(LayoutKind.FIDEL, FidelVariant.LONG_PRESS)
    private val abc = InputModeChoice(LayoutKind.ABC)

    // ---------------------------------------------------------------- content

    @Test fun theSheetListsTheActiveLanguagesNativeNameFirstAndHowEachTypes() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.longPressGlobe()
        assertEquals(ToolPanel.LANGUAGE, r.tools.panel)
        assertEquals(keysPx, r.sheet.measuredHeight) // the key area's height: the keyboard keeps its size
        assertEquals(listOf("am", "ti", "om", "en"), r.sheet.shown.map { it.language })
        assertEquals(listOf(true, false, false, false), r.sheet.shown.map { it.current })
        val am = texts(r.sheet.rowFor("am")!!)
        assertEquals(listOf("አ", "አማርኛ", "Amharic", "Phonetic · selam → ሰላም", "Phonetic"), am)
        assertEquals(listOf("ት", "ትግርኛ", "Tigrinya", "Phonetic · selam → ሰላም", "Phonetic"), texts(r.sheet.rowFor("ti")!!))
        // Latin languages: their key arrangement and the real autocorrect setting (English on, Afaan Oromoo off by default).
        assertEquals(listOf("O", "Afaan Oromoo", "Oromo", "QWERTY · autocorrect off", "Qubee"), texts(r.sheet.rowFor("om")!!))
        assertEquals(listOf("A", "English", "English (US)", "QWERTY · autocorrect on", "QWERTY"), texts(r.sheet.rowFor("en")!!))
        // Every row with more than one input mode has a chip: am offers every mode the core and its pack support; om and en
        // their native layout and the temporary ABC (what the globe's long press cycled before U1.2).
        for (l in listOf("am", "ti", "om", "en")) assertNotNull(l, r.sheet.chipFor(l))
        assertEquals(listOf(phonetic, twoKey, longPress, abc), r.s.c.inputModes("am"))
        assertEquals(phonetic, r.s.c.inputModes("ti").first())
        assertEquals(listOf(InputModeChoice(LayoutKind.QUBEE), abc), r.s.c.inputModes("om"))
        assertEquals(listOf(InputModeChoice(LayoutKind.ENGLISH), abc), r.s.c.inputModes("en"))
    }

    @Test fun theModeChipKeepsItsSidePadding() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.longPressGlobe()
        val chip = r.sheet.chipFor("am")!!
        val d = chip.resources.displayMetrics.density
        // A plain InsetDrawable background used to replace this padding with its (zero) side insets.
        assertEquals((10 * d).toInt(), chip.paddingLeft)
        assertEquals((8 * d).toInt(), chip.paddingRight)
    }

    @Test fun theDescriptionFollowsTheSettings() {
        val r = Rig(
            KeyboardSettings.DEFAULT.copy(autocorrectEnglish = false, autocorrectOromo = true, latinLayouts = mapOf("en" to "DVORAK")),
            ctx, keysPx,
        )
        r.longPressGlobe()
        assertEquals("Dvorak · autocorrect off", texts(r.sheet.rowFor("en")!!)[3])
        assertEquals("Dvorak", r.sheet.chipFor("en")!!.text.toString()) // English's chip names its key arrangement
        assertEquals("QWERTY · autocorrect on", texts(r.sheet.rowFor("om")!!)[3])
    }

    @Test fun talkBackHearsNameHowItTypesAndTheSelectedStateAndTheChipNamesTheMode() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.longPressGlobe()
        // The view's description is what TalkBack reads (Robolectric's node info does not copy it).
        assertEquals("አማርኛ, Amharic, Phonetic · selam → ሰላም", r.sheet.rowFor("am")!!.contentDescription.toString())
        val am = r.sheet.rowFor("am")!!.createAccessibilityNodeInfo()
        assertEquals("android.widget.RadioButton", am.className)
        assertTrue(am.isCheckable && am.isChecked)
        assertFalse(r.sheet.rowFor("en")!!.createAccessibilityNodeInfo().isChecked)
        val chip = r.sheet.chipFor("am")!!
        val info = chip.createAccessibilityNodeInfo()
        assertEquals("Writing mode: Phonetic", chip.contentDescription.toString())
        assertTrue(chip.isClickable && chip.isFocusable)
        assertEquals("android.widget.Button", info.className)
        assertEquals("Change writing mode", info.actionList.first { it.id == AccessibilityNodeInfo.ACTION_CLICK }.label.toString())
        // Touch targets: rows and the chip at least 48 dp tall.
        assertTrue(chip.height >= (48 * d).toInt())
        for (l in listOf("am", "ti", "om", "en")) assertTrue(l, r.sheet.rowFor(l)!!.height >= (48 * d).toInt())
    }

    // ---------------------------------------------------------------- switching

    @Test fun theGlobeTapsToTheNextLanguageAndItsLongPressOpensTheSheet() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.s.tap(r.s.key(KeyKind.GLOBE))
        assertEquals("ti", r.s.c.language)
        assertEquals(ToolPanel.NONE, r.tools.panel)
        r.longPressGlobe()
        assertEquals(ToolPanel.LANGUAGE, r.tools.panel)
        assertEquals(TypingMode("ti", LayoutKind.PHONETIC), r.s.c.effectiveMode) // the long press switched nothing
    }

    @Test fun aRowSwitchesToItsLanguageAndClosesTheSheet() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.longPressGlobe()
        assertTrue(r.sheet.rowFor("om")!!.performClick())
        assertEquals(ToolPanel.NONE, r.tools.panel)
        assertEquals(TypingMode("om", LayoutKind.QUBEE), r.s.c.effectiveMode)
        assertEquals("Afaan Oromoo", r.space())
        // The current language's row just closes the sheet.
        r.longPressGlobe()
        assertTrue(r.sheet.shown.single { it.current }.language == "om")
        r.sheet.rowFor("om")!!.performClick()
        assertEquals(ToolPanel.NONE, r.tools.panel)
        assertEquals("om", r.s.c.language)
    }

    @Test fun theSpaceBarNamesTheLanguageInItsOwnScript() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        val seen = ArrayList<String>()
        repeat(4) {
            seen += r.space()
            r.s.tap(r.s.key(KeyKind.GLOBE))
        }
        assertEquals(listOf("አማርኛ", "ትግርኛ", "Afaan Oromoo", "English"), seen)
        r.s.c.selectInputMode("am", abc)
        assertEquals("am", r.s.c.language)
        assertEquals("አማርኛ · abc", r.space()) // Latin letters in Amharic say so
    }

    @Test fun theChipCyclesTheModesOfTheCurrentLanguageAndTheSheetStaysOpen() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.longPressGlobe()
        val seen = ArrayList<String>()
        repeat(4) {
            r.sheet.chipFor("am")!!.performClick()
            assertEquals(ToolPanel.LANGUAGE, r.tools.panel)
            seen += r.sheet.chipFor("am")!!.text.toString()
        }
        assertEquals(listOf("Two-key grid", "Long-press grid", "ABC", "Phonetic"), seen)
        assertEquals(TypingMode("am", LayoutKind.PHONETIC), r.s.c.effectiveMode)
        // Each step applied at once: the long-press grid has no vowel row.
        r.sheet.chipFor("am")!!.performClick()
        assertEquals(TypingMode("am", LayoutKind.FIDEL), r.s.c.effectiveMode)
        assertTrue(r.hasVowelRow())
        r.sheet.chipFor("am")!!.performClick()
        assertFalse(r.hasVowelRow())
        assertEquals("Long-press grid · ስ · ሰ ሱ ሲ ሳ ሴ ሶ", texts(r.sheet.rowFor("am")!!)[3])
    }

    @Test fun theModeSurvivesARestartThroughTheSettingsStore() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.s.c.selectInputMode("am", longPress)
        assertEquals(mapOf("am" to "FIDEL"), r.settings.writingModes)
        assertEquals(mapOf("am" to "LONG_PRESS"), r.settings.fidelLayouts)
        // A new keyboard session (service and controller rebuilt) over the same store.
        val again = Rig(r.settings, ctx, keysPx)
        assertEquals(TypingMode("am", LayoutKind.FIDEL), again.s.c.effectiveMode)
        assertEquals(longPress, again.s.c.inputMode("am"))
        assertFalse(again.hasVowelRow())
        // English (ABC) is remembered too.
        again.s.c.selectInputMode("am", abc)
        assertEquals(TypingMode.abc("am"), Rig(again.settings, ctx, keysPx).s.c.effectiveMode)
    }

    @Test fun theChipOfAnotherLanguageSavesItsModeWithoutSwitching() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.s.type("se")
        r.longPressGlobe() // opening the sheet commits the composition
        assertFalse(r.s.c.composing)
        val typed = r.s.ed.text.toString()
        assertTrue(typed.isNotEmpty())
        r.sheet.chipFor("ti")!!.performClick()
        assertEquals(ToolPanel.LANGUAGE, r.tools.panel)
        assertEquals(TypingMode("am", LayoutKind.PHONETIC), r.s.c.effectiveMode) // still Amharic, still Phonetic
        assertEquals(typed, r.s.ed.text.toString()) // the field is untouched
        assertEquals(InputModeChoice(LayoutKind.FIDEL, r.s.c.inputMode("ti").variant), r.s.c.inputMode("ti"))
        assertEquals("FIDEL", r.settings.writingModes["ti"])
        // A switch to Tigrinya lands on it, now and after a restart.
        r.sheet.rowFor("ti")!!.performClick()
        assertEquals(TypingMode("ti", LayoutKind.FIDEL), r.s.c.effectiveMode)
        val again = Rig(r.settings, ctx, keysPx)
        again.s.c.switchLanguage("ti")
        assertEquals(TypingMode("ti", LayoutKind.FIDEL), again.s.c.effectiveMode)
    }

    // ---------------------------------------------------------------- composer state

    @Test fun aModeSwitchCommitsAPendingFidelConsonantAndStartsAfresh() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.s.c.selectInputMode("am", twoKey)
        r.s.consonant("S")
        assertTrue(r.s.c.composing)
        assertEquals("S", r.s.c.pendingSeries)
        val pending = r.s.ed.composing
        assertTrue(pending.isNotEmpty())
        r.s.c.selectInputMode("am", longPress)
        r.s.ed.deliver(r.s.adapter)
        // The consonant is committed as shown (not lost, not carried into the new mode), nothing is composing.
        assertEquals(pending, r.s.ed.text.toString())
        assertEquals("", r.s.ed.composing)
        assertFalse(r.s.c.composing)
        assertNull(r.s.c.pendingSeries)
        assertTrue(r.s.c.fidelBarForms().isEmpty())
        // Typing goes on after it in the new mode (a tap on the long-press grid types the consonant's form).
        r.s.tap(r.s.c.layout.rows.flatten().first { k -> (k.kind == KeyKind.FIDEL_CONSONANT || k.kind == KeyKind.CHAR) && k.label.any { it in '\u1200'..'\u137F' } })
        r.s.c.commitComposition()
        r.s.ed.deliver(r.s.adapter)
        assertTrue(r.s.ed.text.toString().startsWith(pending))
        assertEquals(pending.length + 1, r.s.ed.text.length)
    }

    @Test fun aModeSwitchCommitsAPhoneticWordAsItsTransliteration() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.s.type("selam")
        assertTrue(r.s.c.composing)
        r.s.c.selectInputMode("am", twoKey)
        r.s.ed.deliver(r.s.adapter)
        assertFalse(r.s.c.composing)
        assertEquals("", r.s.ed.composing)
        val text = r.s.ed.text.toString()
        assertTrue(text.isNotEmpty())
        assertFalse(text, text.any { it in 'a'..'z' }) // committed as Ge'ez, never as the Latin keys or twice
        assertTrue(r.hasVowelRow())
    }

    // ---------------------------------------------------------------- Oromo and English: native layout ⇄ ABC

    @Test fun oromoReachesAbcAndComesBackThroughItsChip() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.longPressGlobe()
        r.sheet.rowFor("om")!!.performClick()
        assertEquals(TypingMode("om", LayoutKind.QUBEE), r.s.c.effectiveMode)
        r.longPressGlobe()
        val chip = r.sheet.chipFor("om")!!
        assertEquals("Qubee", chip.text.toString())
        assertEquals("Writing mode: Qubee", chip.contentDescription.toString())
        assertEquals("Change writing mode", chip.createAccessibilityNodeInfo().actionList.first { it.id == AccessibilityNodeInfo.ACTION_CLICK }.label.toString())
        chip.performClick()
        assertEquals(ToolPanel.LANGUAGE, r.tools.panel) // the sheet stays open
        assertEquals(TypingMode.abc("om"), r.s.c.effectiveMode)
        assertEquals("ABC", r.sheet.chipFor("om")!!.text.toString())
        assertEquals("Writing mode: ABC Latin", r.sheet.chipFor("om")!!.contentDescription.toString())
        assertEquals("ABC · Latin letters as typed", texts(r.sheet.rowFor("om")!!)[3])
        assertEquals("Afaan Oromoo · ABC", r.space())
        assertTrue(r.s.c.layout.rows.flatten().none { it.text == "'" }) // ABC: no hudhaa key on the letters
        r.sheet.chipFor("om")!!.performClick()
        assertEquals(TypingMode("om", LayoutKind.QUBEE), r.s.c.effectiveMode)
        assertEquals("Afaan Oromoo", r.space())
        // As before U1.2, Oromo's ABC is temporary: nothing is saved, a restart lands on Qubee.
        r.sheet.chipFor("om")!!.performClick()
        assertTrue(r.settings.writingModes.isEmpty())
        val again = Rig(r.settings, ctx, keysPx)
        again.s.c.switchLanguage("om")
        assertEquals(TypingMode("om", LayoutKind.QUBEE), again.s.c.effectiveMode)
    }

    @Test fun theOromoChipOnAnotherLanguageSwitchesToOromoInAbc() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.longPressGlobe()
        r.sheet.chipFor("om")!!.performClick()
        assertEquals(TypingMode.abc("om"), r.s.c.effectiveMode)
        assertEquals("om", r.sheet.shown.single { it.current }.language)
        // English too: QWERTY ⇄ ABC.
        r.sheet.chipFor("en")!!.performClick()
        assertEquals(TypingMode.abc("en"), r.s.c.effectiveMode)
        r.sheet.chipFor("en")!!.performClick()
        assertEquals(TypingMode("en", LayoutKind.ENGLISH), r.s.c.effectiveMode)
    }

    @Test fun anOromoLayoutSwitchCommitsTheOpenWordAndStartsAfresh() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        r.s.c.switchLanguage("om")
        r.s.type("akk")
        r.s.c.selectInputMode("om", abc)
        r.s.ed.deliver(r.s.adapter)
        assertEquals(TypingMode.abc("om"), r.s.c.effectiveMode)
        assertFalse(r.s.c.composing)
        assertEquals("", r.s.ed.composing)
        assertEquals("akk", r.s.ed.text.toString().lowercase()) // committed once, as typed
        assertTrue(r.s.c.candidates.isEmpty()) // ABC offers no suggestions
        r.s.type("a")
        r.s.c.cycleInputMode("om") // back to Qubee through the layout cycle
        r.s.ed.deliver(r.s.adapter)
        assertEquals(TypingMode("om", LayoutKind.QUBEE), r.s.c.effectiveMode)
        assertEquals("akka", r.s.ed.text.toString().lowercase())
        assertFalse(r.s.c.composing)
    }

    @Test fun arabicHasNoChip() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx)
        val ar = CoreTestEnv.Session(languages = com.qalsmartkeyboard.ime.EnabledLanguages { listOf("ar", "en") }, prefs = r.prefs)
        assertEquals("ar", ar.c.language)
        assertTrue(ar.c.inputModes("ar").isEmpty())
        assertEquals(2, ar.c.inputModes("en").size)
    }

    @Test fun noSheetWhereLanguagesCannotBeSwitched() {
        val r = Rig(KeyboardSettings.DEFAULT, ctx, keysPx, type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertFalse(r.s.c.languageSheetOffered)
        assertTrue(r.s.c.layout.rows.flatten().none { it.kind == KeyKind.GLOBE })
        r.tools.openLanguageSheet()
        assertEquals(ToolPanel.NONE, r.tools.panel)
        assertTrue(r.s.c.languageRows().all { it.modes.isEmpty() })
    }
}
