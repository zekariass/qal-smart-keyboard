package com.qalsmartkeyboard.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.InputType as T
import android.view.View
import android.widget.TextView
import com.qalsmartkeyboard.ime.ai.AiLanguagePrefs
import com.qalsmartkeyboard.ime.ai.AiMessages
import com.qalsmartkeyboard.ime.ai.AiOutcome
import com.qalsmartkeyboard.ime.ai.AiResult
import com.qalsmartkeyboard.ime.ai.AiToolbarController
import com.qalsmartkeyboard.ime.ai.AiTool
import com.qalsmartkeyboard.ime.ai.AiWorkspace
import com.qalsmartkeyboard.ime.ai.ChatPanelView
import com.qalsmartkeyboard.ime.ai.ChatStarter
import com.qalsmartkeyboard.ime.ai.FakeAiEditor
import com.qalsmartkeyboard.ime.ai.FakeClipboard
import com.qalsmartkeyboard.ime.ai.AiToolbarView
import com.qalsmartkeyboard.ime.ai.EditorAiAccess
import com.qalsmartkeyboard.ime.ai.FakeAiActions
import com.qalsmartkeyboard.ime.emoji.EmojiDataTest
import com.qalsmartkeyboard.ime.emoji.EmojiLoader
import com.qalsmartkeyboard.ime.emoji.EmojiPanelView
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.CalculatorPanelView
import com.qalsmartkeyboard.ime.toolbar.ConverterPanelView
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.calendarNames
import com.qalsmartkeyboard.ime.toolbar.converterModeLabel
import com.qalsmartkeyboard.ime.toolbar.toolLabel
import com.qalsmartkeyboard.ime.utilities.ConverterMode
import com.qalsmartkeyboard.ime.theme.ThemeNames
import com.qalsmartkeyboard.ime.voice.VoiceLanguages
import com.qalsmartkeyboard.ime.wordart.WordArtCatalog
import com.qalsmartkeyboard.ime.wordart.WordArtStyleNames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * ADR 0032: the keyboard's bar, keys and emoji panel build and draw with the am, ti, om and ar resources (no missing
 * resource, no bad format argument), and the labels the pure code uses follow the UI language. In Arabic the number pads
 * of the panels stay left to right.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class UiLocalisationSmokeTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @After fun resetLabels() = KeyboardLabels.reset()

    private class Sink : TextSink {
        override fun apply(update: ComposerUpdate) {}
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private fun View.measureAndDraw(widthPx: Int) {
        measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, maxOf(1, measuredHeight))
        draw(Canvas(Bitmap.createBitmap(widthPx, maxOf(1, measuredHeight), Bitmap.Config.ARGB_8888)))
    }

    /** Builds and draws the bar, the keys and the emoji panel; returns every spoken key description. */
    private fun renderKeyboard(): List<String> {
        val c = ctx
        KeyboardLabels.load(c)
        val w = (411 * c.resources.displayMetrics.density).toInt()
        val actions = FakeAiActions()
        val ed = FakeEditor("Hello there.")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, 12, 12) }
        val strip = CandidateStripView(c)
        val ai = AiToolbarView(c)
        ai.controller = AiToolbarController(actions, EditorAiAccess(adapter) { adapter.finishComposition() }, { it() }, {}, onChanged = { ai.render() })
            .also { it.onFieldStarted(InputProfile.DEFAULT, "com.example.chat") }
        KeyboardBar(c, strip, ai).measureAndDraw(w)

        val controller = KeyboardController(Sink(), prefs = InMemoryModePreferences(), emojiLoader = EmojiLoader(EmojiDataTest.assets)) {}
        controller.startField(InputProfile.from(T.TYPE_CLASS_TEXT, 0, false, 0))
        val surface = KeyboardSurface(c).also { it.controller = controller }
        surface.measureAndDraw(w)
        val spoken = controller.layout.rows.flatten().filter { !it.isSpacer }.map { surface.spokenFor(it) }

        controller.emoji.open(true)
        EmojiPanelView(c).also { it.controller = controller; it.heightProvider = { (250 * c.resources.displayMetrics.density).toInt() } }.measureAndDraw(w)
        return spoken
    }

    private fun checkLocale(amharicName: String) {
        val c = ctx
        val spoken = renderKeyboard()
        val l = KeyboardLabels.current
        assertEquals(amharicName, l.languageAm)
        assertNotEquals(KeyboardLabels.ENGLISH.keyDelete, l.keyDelete)
        assertTrue(spoken.toString(), l.keyDelete in spoken)
        assertTrue(spoken.toString(), spoken.none { it.isBlank() })
        // Every theme and Word Art style has a name in this language, and every format string formats.
        ThemeCatalog.all.forEach { assertTrue(it.id, ThemeNames.name(c, it).isNotBlank()) }
        WordArtCatalog.all.forEach { assertTrue(it.id, WordArtStyleNames.label(c, it).isNotBlank()) }
        c.getString(R.string.ai_reply_option, 1, 3, "x")
        c.getString(R.string.wordart_row_disabled, "a", "b", "c")
        c.getString(R.string.kb_key_vowel_active, "ሀ", 2)
        checkUtilityStrings()
        checkChatStrings()
        checkStickerStrings()
        checkEmojiPanelStrings()
        // The platform names other voice languages in the UI language too.
        assertNotEquals("French (France)", VoiceLanguages.displayName("fr-FR"))
    }

    /** U2.5: the one panel's tab role, search texts and the one Emoji tool label resolve in this language. */
    private fun checkEmojiPanelStrings() {
        val c = ctx
        assertTrue(toolLabel(c, Tool.EMOJI).isNotBlank())
        for (id in listOf(R.string.emoji_tab_role, R.string.sticker_search, R.string.sticker_no_results, R.string.emoji_search, R.string.wordart_tab, R.string.tool_stickers)) {
            assertTrue(c.resources.getResourceName(id), c.getString(id).isNotBlank())
        }
        assertTrue(c.getString(R.string.emoji_search_active, "love").contains("love"))
        if (c.resources.configuration.locales[0].language != "en") {
            assertNotEquals("Search stickers", c.getString(R.string.sticker_search))
            assertNotEquals("No stickers found", c.getString(R.string.sticker_no_results))
        }
    }

    /** T8.7: every sticker string resolves in this language, formats take their arguments, and the labels are translated. */
    private fun checkStickerStrings() {
        val c = ctx
        val ids = R.string::class.java.fields.filter { it.name.startsWith("sticker_") || it.name == "tool_stickers" }
        assertTrue(ids.size >= 60)
        for (f in ids) assertTrue(f.name, c.getString(f.getInt(null)).isNotBlank())
        c.getString(R.string.sticker_pack_locked_desc, "x")
        c.getString(R.string.sticker_pack_item_locked_desc, "x")
        c.getString(R.string.sticker_item_desc, 1, 2)
        c.getString(R.string.sticker_size_desc, "x")
        c.getString(R.string.sticker_emoji_desc, "x")
        c.getString(R.string.sticker_ink_desc, "x")
        c.getString(R.string.sticker_shape_desc, "x")
        c.getString(R.string.sticker_fill_desc, 1)
        c.getString(R.string.sticker_status_full, 60)
        c.getString(R.string.sticker_field_spoken, "x", "y")
        if (c.resources.configuration.locales[0].language != "en") {
            assertNotEquals("Make", c.getString(R.string.sticker_make))
            assertNotEquals("My stickers", c.getString(R.string.sticker_tab_mine))
            assertNotEquals("Stickers", c.getString(R.string.tool_stickers))
        }
    }

    /** T8.3: the utilities' tiles, month arrays and format strings resolve in this language. */
    private fun checkUtilityStrings() {
        val c = ctx
        for (t in listOf(Tool.CALCULATOR, Tool.UNIT_CONVERTER, Tool.CURRENCY, Tool.CALENDAR, Tool.QR, Tool.DRAW)) {
            assertTrue("$t", toolLabel(c, t).isNotBlank())
        }
        val names = calendarNames(c)
        assertEquals(13, names.ethiopianMonths.size)
        assertEquals(12, names.gregorianMonths.size)
        assertTrue((names.ethiopianMonths + names.gregorianMonths + listOf(names.ethiopianEra, names.gregorianEra)).all { it.isNotBlank() })
        assertEquals(13, names.ethiopianMonths.toSet().size)
        c.getString(R.string.calc_expression_description, "1+1")
        c.getString(R.string.calc_result_description, "2")
        c.getString(R.string.conv_from, "km")
        c.getString(R.string.conv_to, "mi")
        c.getString(R.string.conv_rates_as_of, "2024-09-11")
        c.getString(R.string.conv_rates_stale, "2024-09-11")
        c.getString(R.string.cal_next, "x")
        c.getString(R.string.cal_previous, "x")
        c.getString(R.string.cal_date_description, "a", "b")
        ConverterMode.entries.forEach { assertTrue("$it", converterModeLabel(c, it).isNotBlank()) }
        checkDrawStrings()
    }

    /** T8.5: the Ask AI chat's strings resolve and format in this language, differ from the English ones, and the panel draws. */
    private fun checkChatStrings() {
        val c = ctx
        val ids = R.string::class.java.fields.filter { it.name.startsWith("chat_") || it.name == "tool_ask_ai" }
        assertTrue(ids.size >= 30)
        for (f in ids) assertTrue(f.name, c.getString(f.getInt(null)).isNotBlank())
        c.getString(R.string.chat_input_spoken, "x")
        c.getString(R.string.chat_reply_in_desc, "x")
        c.getString(R.string.chat_message_you_desc, "x")
        c.getString(R.string.chat_message_ai_desc, "x")
        for (s in ChatStarter.entries) {
            assertTrue("$s", AiMessages.starter(c, s).isNotBlank() && AiMessages.starterPrefill(c, s).isNotBlank())
            assertNotEquals("$s is translated", ENGLISH_STARTERS.getValue(s), AiMessages.starter(c, s))
        }
        assertNotEquals("Ask AI", c.getString(R.string.chat_title))
        assertNotEquals("Send", c.getString(R.string.chat_send))
        assertNotEquals("Ask AI", AiMessages.tool(c, AiTool.CHAT))
        val actions = FakeAiActions()
        lateinit var panel: ChatPanelView
        val ws = AiWorkspace(
            actions, FakeAiEditor("selected", "text"), FakeClipboard(), AiLanguagePrefs.InMemory(), post = { it() },
            keyboardLanguage = { "am" }, translateDefault = { "en" }, onChanged = { panel.render() },
        )
        panel = ChatPanelView(c).also { it.controller = ws.chat; it.heightProvider = { (316 * c.resources.displayMetrics.density).toInt() } }
        ws.openChat()
        panel.visibility = View.VISIBLE
        val w = (411 * c.resources.displayMetrics.density).toInt()
        panel.measureAndDraw(w) // the empty chat with its starters
        ws.chat.attachFieldText()
        ws.chat.input.set("Hi")
        ws.chat.send()
        actions.answer(0, AiOutcome.Success(AiResult("Hello", truncated = true)))
        panel.measureAndDraw(w) // a conversation, a cut-off reply, the field chip
        ws.chat.input.set("More")
        ws.chat.send()
        actions.answer(1, FakeAiActions.fail(com.qalsmartkeyboard.ime.ai.AiFailure.QuotaExceeded(null, true, true)))
        panel.measureAndDraw(w) // the quota banner with its two links
        val texts = ArrayList<String>()
        fun collect(v: View) { if (v is TextView) texts += v.text.toString(); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i)) }
        collect(panel)
        assertTrue(texts.toString(), texts.none { it == "Send" || it == "Insert" || it == "Reply in" })
    }

    private val ENGLISH_STARTERS = mapOf(
        ChatStarter.WRITE to "Write a message", ChatStarter.EXPLAIN_WORD to "Explain a word",
        ChatStarter.IMPROVE to "Improve my text", ChatStarter.BRAINSTORM to "Brainstorm ideas",
    )

    /** T8.4: every Draw & Sketch string resolves and its format arguments format in this language. */
    private fun checkDrawStrings() {
        val c = ctx
        val ids = R.string::class.java.fields.filter { it.name.startsWith("draw_") || it.name == "tool_draw" || it.name.startsWith("qr_insert_image") || it.name.startsWith("qr_share_image") }
        assertTrue(ids.size >= 50)
        for (f in ids) assertTrue(f.name, c.getString(f.getInt(null)).isNotBlank())
        c.getString(R.string.draw_bg_desc, "x")
        c.getString(R.string.draw_colour_desc, "x")
        c.getString(R.string.draw_gallery_item, 1, 2)
    }

    @Test @Config(qualifiers = "am-w411dp-h891dp-xxhdpi")
    fun amharicMonthNamesMatchTheCoreCalendar() {
        val am = calendarNames(ctx).ethiopianMonths
        for (m in 1..13) assertEquals("month $m", uniffi.qal_keyboard_core.ethiopianMonthName(m.toUInt()), am[m - 1])
    }

    @Test @Config(qualifiers = "am-w411dp-h891dp-xxhdpi")
    fun amharic() = checkLocale("አማርኛ")

    @Test @Config(qualifiers = "ti-w411dp-h891dp-xxhdpi")
    fun tigrinya() = checkLocale("ኣምሓርኛ")

    @Test @Config(qualifiers = "om-w411dp-h891dp-xxhdpi")
    fun oromo() = checkLocale("Afaan Amaaraa")

    @Test @Config(qualifiers = "ar-ldrtl-w411dp-h891dp-xxhdpi")
    fun arabic() = checkLocale("الأمهرية")

    /** Arabic mirrors the panels, but a number pad reads left to right: 1 stays left of 3 (calculator and converter). */
    @Test @Config(qualifiers = "ar-ldrtl-w411dp-h891dp-xxhdpi")
    fun arabicNumberPadsAreNotMirrored() {
        val w = (411 * ctx.resources.displayMetrics.density).toInt()
        for (panel in listOf(CalculatorPanelView(ctx), ConverterPanelView(ctx))) {
            panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
            panel.heightProvider = { (300 * ctx.resources.displayMetrics.density).toInt() }
            panel.render()
            panel.measureAndDraw(w)
            fun key(label: String) = panel.controls.filterIsInstance<TextView>().first { it.text.toString() == label }
            fun leftOf(v: View): Int = v.left + ((v.parent as? View)?.takeIf { it !== panel }?.let(::leftOf) ?: 0)
            for ((a, b) in listOf("1" to "2", "2" to "3", "7" to "8", "8" to "9")) {
                assertTrue("${panel.javaClass.simpleName}: $a is left of $b", leftOf(key(a)) < leftOf(key(b)))
            }
        }
    }

    @Test fun englishResourcesEqualTheBuiltInDefaults() {
        val l = KeyboardLabels.from(ctx)
        assertEquals("en", l.locale.language)
        assertEquals(KeyboardLabels.ENGLISH, l.copy(locale = KeyboardLabels.ENGLISH.locale))
        ThemeCatalog.all.forEach { assertEquals(it.name, ThemeNames.name(ctx, it)) }
        WordArtCatalog.all.forEach { assertEquals(it.label, WordArtStyleNames.label(ctx, it)) }
    }

    @Test fun everyThemeAndStyleHasAResource() {
        // The custom theme is not in the catalogue (its colors are the user's) but has its own name resource.
        assertEquals(ThemeCatalog.all.map { it.id }.toSet() + com.qalsmartkeyboard.ime.theme.CustomTheme.ID, ThemeNames.RES.keys)
        assertEquals(WordArtCatalog.all.map { it.id }.toSet(), WordArtStyleNames.RES.keys)
    }
}
