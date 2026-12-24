package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.KeyboardLabels
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U2.3: the picker's search in each UI language (en, am, om, ti): the name in the UI language, the English name, the own
 * name and the code all find a language, case and accents ignored; the ALL LANGUAGES list is ordered by the UI names.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TranslatePickerSearchLocaleTest {
    private val prefs = AiLanguagePrefs.InMemory()
    private val d = TranslationDirection(prefs, { TranslationCatalogTest.SERVER }) { emptyList() }

    @Before fun setUp() {
        TranslationLanguages.current = TranslationCatalogTest.SERVER
    }

    @After fun tearDown() {
        TranslationLanguages.current = TranslationCatalog.BUNDLED
        KeyboardLabels.reset()
    }

    private fun load() = KeyboardLabels.load(RuntimeEnvironment.getApplication())

    private fun src(q: String) = d.allSources(q)

    /** What works in every UI language: own names, English names, codes, case and accents. */
    private fun checkCommon() {
        assertEquals(listOf("fr"), src("francais"))
        assertEquals(listOf("fr"), src("FRANÇ"))
        assertEquals("the English name in any UI language", "de", src("germ").first())
        assertEquals("the own name", listOf("de"), src("deutsch"))
        assertEquals("the code", "zh-CN", src("zh").first())
        assertEquals(listOf("he"), src("עבר"))
        assertTrue(src("qqqq").isEmpty())
        assertFalse("Detect only without a query", null in src("a"))
    }

    private fun checkOrderedByUiName() {
        val names = d.allSources().drop(1).map { AiLanguages.name(it!!) }
        val collator = java.text.Collator.getInstance(KeyboardLabels.current.locale).apply { strength = java.text.Collator.PRIMARY }
        assertEquals(names.sortedWith(collator), names)
        assertEquals(null, d.allSources().first())
    }

    @Test fun english() {
        assertEquals("en", KeyboardLabels.current.locale.language)
        checkCommon()
        assertEquals(listOf("en"), src("Engl"))
        assertEquals("am", src("amh").first())
        assertEquals("a later word of the name", "om", src("oromo").first())
        checkOrderedByUiName()
    }

    @Test @Config(qualifiers = "am") fun amharic() {
        load()
        assertEquals("እንግሊዝኛ", AiLanguages.name("en"))
        checkCommon()
        assertEquals(listOf("en"), src("እንግሊ"))
        assertEquals("ar", src("ዓረብ").first())
        assertEquals("the English name still finds it", "en", src("english").first())
        checkOrderedByUiName()
    }

    @Test @Config(qualifiers = "om") fun oromo() {
        load()
        assertEquals("Afaan Ingiliffaa", AiLanguages.name("en"))
        checkCommon()
        assertEquals(listOf("en"), src("ingil"))
        assertEquals("am", src("amaar").first())
        assertTrue("the shared word finds all of them", src("afaan").containsAll(listOf("en", "am", "ti", "om", "ar")))
        checkOrderedByUiName()
    }

    @Test @Config(qualifiers = "ti") fun tigrinya() {
        load()
        assertEquals("ኣምሓርኛ", AiLanguages.name("am"))
        checkCommon()
        assertEquals(listOf("am"), src("ኣምሓ"))
        assertEquals("en", src("እንግሊ").first())
        assertEquals("ti", src("ትግር").first())
        checkOrderedByUiName()
    }

    @Test fun destinationsLeaveTheSourceOutAndKeepTheProfiles() {
        val e = TranslationDirection(prefs, { TranslationCatalogTest.SERVER }) { listOf(AiDestination("p1", "Mum", "am", isProfile = true)) }
        e.chooseSource("en")
        assertFalse("en" in e.allDestinations().map { it.language })
        assertEquals("p1", e.allDestinations().last().id)
        assertEquals(listOf("lang:am", "p1"), e.allDestinations("amh").map { it.id })
        assertEquals(listOf("p1"), e.allDestinations("mum").map { it.id })
    }
}
