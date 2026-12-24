package com.qalsmartkeyboard.ime.ai

import android.view.View
import com.qalsmartkeyboard.ime.ComposerUpdate
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U2.3 (Figma `19:722`; ADR 0037, ADR 0040): the language picker in place of the bar and the keys: back arrow, the search
 * field with the catalogue's count, RECENT chips (the current one first and checked, then the recent ones, most recent
 * first), ALL LANGUAGES with the own names in grey, the empty search, the strip of matches while the keys type, picking.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class TranslateLanguagesViewTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    private val actions = FakeAiActions().apply { catalog = TranslationCatalogTest.SERVER }
    private val ed = FakeEditor("")
    private val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, 0, 0) }
    private val list = TranslateLanguagesView(ctx)
    private val c = TranslateController(
        actions = actions,
        editor = EditorAiAccess(adapter) { adapter.finishComposition() },
        post = { it() },
        copyToClipboard = {},
        keyboardLanguage = { "en" },
        onChanged = { list.render() },
    )

    @Before fun setUp() {
        TranslationLanguages.current = TranslationCatalogTest.SERVER
        list.controller = c
        list.haptics = { false }
        list.heightProvider = { (288 * d).toInt() }
        c.onFieldStarted(InputProfile.DEFAULT, "com.example.chat")
        c.open()
    }

    @After fun tearDown() {
        TranslationLanguages.current = TranslationCatalog.BUNDLED
    }

    private fun measure(): Int {
        list.measure(View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return list.measuredHeight
    }

    private fun type(s: String) = c.search.sink.apply(ComposerUpdate(commit = s))

    @Test fun theDestinationPickerListsTheWholeCatalogueByNameWithTheOwnNamesBeside() {
        c.openPicker(TranslatePicker.DESTINATION)
        assertEquals((288 * d).toInt(), measure())
        assertEquals("the count is the catalogue's", "Translate to… search 11 languages", list.searchLabel)
        val labels = list.rows.map { it.first }
        assertEquals(
            listOf("Afaan Oromoo", "Amharic", "Arabic", "Chinese (Simplified)", "French", "German", "Hebrew", "Spanish", "Swahili", "Tigrinya", "Mum"),
            labels,
        )
        assertFalse("the source language is not offered", "English" in labels)
        assertFalse("Latin is a source only", "Latin" in labels)
        assertEquals(listOf("Amharic"), list.rows.filter { it.second }.map { it.first })
        assertEquals("Français", list.nameView("French")!!.text.toString())
        assertEquals("Kiswahili", list.nameView("Swahili")!!.text.toString())
        assertEquals(setOf("ar", "he"), list.rtlRows)
        assertEquals("French", list.rowView("French")!!.contentDescription.toString())
    }

    @Test fun theSourcePickerStartsWithDetectAndCountsTheSources() {
        c.openPicker(TranslatePicker.SOURCE)
        assertEquals("Translate from… search 12 languages", list.searchLabel)
        assertEquals("Detect language" to true, list.rows.first())
        assertTrue("Latin" in list.rows.map { it.first })
        assertEquals(listOf("Detect language" to true), list.recentChips.take(1))
    }

    @Test fun recentChipsPutTheCurrentOneFirstCheckedThenTheMostRecent() {
        c.openPicker(TranslatePicker.DESTINATION)
        list.rowView("French")!!.performClick()
        assertEquals(TranslatePicker.NONE, c.picker)
        assertEquals("fr", c.destination.language)
        c.openPicker(TranslatePicker.DESTINATION)
        list.rowView("German")!!.performClick()
        c.openPicker(TranslatePicker.DESTINATION)
        list.rowView("Hebrew")!!.performClick()
        c.openPicker(TranslatePicker.DESTINATION)
        assertEquals(listOf("Hebrew" to true, "German" to false, "French" to false), list.recentChips.take(3))
        // A chip picks like a row and moves to the front.
        list.recentChipView("French")!!.performClick()
        assertEquals("fr", c.destination.language)
        c.openPicker(TranslatePicker.DESTINATION)
        assertEquals(listOf("French" to true, "Hebrew" to false, "German" to false), list.recentChips.take(3))
        assertEquals("French", list.rows.single { it.second }.first)
    }

    @Test fun aPickedSourceIsRecordedAndChecked() {
        c.openPicker(TranslatePicker.SOURCE)
        list.rowView("Spanish")!!.performClick()
        assertEquals("es", c.direction.manualSource)
        c.openPicker(TranslatePicker.SOURCE)
        assertEquals(listOf("Spanish" to true, "Detect language" to false), list.recentChips.take(2))
        list.recentChipView("Detect language")!!.performClick()
        assertTrue(c.direction.isAuto)
        c.openPicker(TranslatePicker.SOURCE)
        assertEquals(listOf("Detect language" to true, "Spanish" to false), list.recentChips.take(2))
    }

    @Test fun theBackArrowReturnsWithNothingChanged() {
        c.openPicker(TranslatePicker.DESTINATION)
        val before = c.destination.id
        list.backView.performClick()
        assertEquals(TranslatePicker.NONE, c.picker)
        assertEquals(before, c.destination.id)
    }

    @Test fun theSearchTakesTheKeysAndShowsAStripOfMatches() {
        c.openPicker(TranslatePicker.SOURCE)
        assertEquals(View.GONE, list.searchClearView.visibility)
        list.searchView.performClick()
        assertTrue(c.searching)
        assertTrue(list.compact)
        val strip = measure()
        assertTrue("one row above the keys: $strip", strip in (40 * d).toInt()..(72 * d).toInt())
        type("deu")
        assertEquals(listOf("German" to false), list.rows)
        type("x")
        assertTrue(list.rows.isEmpty())
        assertTrue(list.showsNoMatch)
        c.search.sink.apply(ComposerUpdate(deleteBefore = 4))
        type("heb")
        list.rowView("Hebrew")!!.performClick()
        assertEquals("he", c.direction.manualSource)
        assertFalse(c.searching)
        assertEquals(TranslatePicker.NONE, c.picker)
    }

    @Test fun doneShowsTheFilteredListAndTheEmptyState() {
        c.openPicker(TranslatePicker.DESTINATION)
        list.searchView.performClick()
        type("zzz")
        c.stopSearchTyping()
        assertFalse(list.compact)
        assertEquals((288 * d).toInt(), measure())
        assertTrue(list.rows.isEmpty())
        assertTrue(list.showsNoMatch)
        assertTrue("no RECENT while searching", list.recentChips.isEmpty())
        assertEquals("zzz", list.searchLabel)
        assertEquals(View.VISIBLE, list.searchClearView.visibility)
        list.searchClearView.performClick()
        assertEquals("", c.search.text)
        assertFalse(list.showsNoMatch)
        assertEquals(11, list.rows.size)
    }

    @Test fun aNameThatStartsWithTheQueryComesFirst() {
        c.openPicker(TranslatePicker.DESTINATION)
        list.searchView.performClick()
        type("s")
        // "Spanish" and "Swahili" start with it; in "Chinese (Simplified)" only a later word does.
        assertEquals(listOf("Spanish", "Swahili", "Chinese (Simplified)"), list.rows.map { it.first })
    }

    @Test fun withoutAServerCatalogueTheListIsTheFiveLanguages() {
        actions.catalog = TranslationCatalog.BUNDLED
        TranslationLanguages.current = TranslationCatalog.BUNDLED
        c.openPicker(TranslatePicker.SOURCE)
        assertEquals("Translate from… search 5 languages", list.searchLabel)
        assertEquals(listOf("Detect language", "Afaan Oromoo", "Amharic", "Arabic", "English", "Tigrinya"), list.rows.map { it.first })
        assertNotNull(list.rowView("Arabic"))
    }
}
