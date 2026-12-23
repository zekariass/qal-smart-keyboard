package com.qalsmartkeyboard.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The matching of the settings search (U3.7): case, accents, Ge'ez, several words, ranking and the highlight ranges. */
class SettingsSearchTest {
    private fun item(title: String, keywords: List<String> = emptyList(), extras: List<String> = emptyList()) =
        SettingsSearch.Item(title, keywords, extras)

    private fun match(item: SettingsSearch.Item, query: String) = SettingsSearch.match(item, SettingsSearch.tokens(query))

    @Test fun latinIgnoresCase() {
        val m = match(item("Haptic feedback"), "HAPTIC")
        assertNotNull(m)
        assertEquals(listOf(0..5), m!!.titleRanges)
    }

    @Test fun latinIgnoresAccentsInBothDirections() {
        assertNotNull(match(item("Café settings"), "cafe"))
        assertNotNull(match(item("Cafe settings"), "CAFÉ"))
        // An accent written as its own code point (e + U+0301) is the same letter.
        assertNotNull(match(item("Cafe\u0301"), "cafe"))
        assertNotNull(match(item("Cafe"), "cafe\u0301"))
    }

    @Test fun theHighlightCoversTheOriginalLettersOfAnAccentedWord() {
        val m = match(item("Un café noir"), "cafe")!!
        assertEquals(listOf(3..6), m.titleRanges) // "café", four letters
    }

    @Test fun theAfaanOromooApostropheMatchesStraightAndCurly() {
        assertNotNull(match(item("Qindaa\u2019ina"), "qindaa'ina"))
        assertNotNull(match(item("Qindaa'ina"), "qindaa\u2019ina"))
        assertNotNull(match(item("Bu\u02BCaa"), "bu'aa"))
    }

    @Test fun geezIsAPlainSubstringMatchOnNfcText() {
        val title = "የቁልፍ ሰሌዳ"
        val m = match(item(title), "ቁልፍ")!!
        assertEquals(listOf(1..3), m.titleRanges)
        assertNull(match(item(title), "ቁልፎች"))
        // Nothing is folded: a Ge'ez combining mark stays, so a query without it does not match a word with it.
        val withMark = "ሀ\u135F"
        assertEquals(2, SettingsSearch.fold(withMark).text.length)
        assertNull(match(item("ሀ\u135Fለ"), "ሀለ"))
        assertNotNull(match(item("ሀ\u135Fለ"), "ሀ\u135F"))
    }

    @Test fun geezMatchesAcrossAWordBoundaryOnlyWhenTheTextIsThere() {
        assertNotNull(match(item("መተየብና ራስ-ማስተካከያ"), "ራስ-ማ"))
        assertNull(match(item("መተየብና ራስ-ማስተካከያ"), "ራስማ"))
    }

    @Test fun severalWordsAllHaveToMatchAnywhere() {
        val i = item("Key height", keywords = listOf("taller", "size"))
        assertNotNull(match(i, "height key"))
        assertNotNull(match(i, "key taller"))
        assertNull(match(i, "key vibration"))
    }

    @Test fun aKeywordMatchHasNoTitleHighlight() {
        val m = match(item("Haptic feedback", keywords = listOf("vibration")), "vibr")!!
        assertTrue(m.titleRanges.isEmpty())
    }

    @Test fun theLanguageNameMatchesButIsNotHighlighted() {
        val m = match(item("Autocorrect · English", extras = listOf("English")), "english")!!
        assertEquals(listOf(14..20), m.titleRanges) // the title has it too
        val onlyExtra = match(item("Autocorrect · እንግሊዝኛ", extras = listOf("English")), "english")!!
        assertTrue(onlyExtra.titleRanges.isEmpty())
    }

    @Test fun overlappingAndAdjacentRangesMerge() {
        val m = match(item("Autocorrect"), "auto autoc correct")!!
        assertEquals(listOf(0..10), m.titleRanges)
    }

    @Test fun aBlankQueryMatchesNothing() {
        assertTrue(SettingsSearch.tokens("   ").isEmpty())
        assertTrue(SettingsSearch.search(listOf(item("Anything")), "  ").isEmpty())
    }

    @Test fun titlesRankAboveKeywordsAndPrefixesAboveInnerMatches() {
        val items = listOf(
            item("Vibration", keywords = listOf("haptic")), // keyword only
            item("Use haptic feedback"), // inside the title, at a word start
            item("Haptic feedback"), // title prefix
            item("Photographic memory"), // inside a word
        )
        val order = SettingsSearch.search(items, "haptic").map { it.first }
        assertEquals(listOf(2, 1, 0), order) // "Photographic" has no "haptic"
    }

    @Test fun equalScoresKeepTheIndexOrder() {
        val items = listOf(item("Autocorrect · English"), item("Autocorrect · Afaan Oromoo"))
        assertEquals(listOf(0, 1), SettingsSearch.search(items, "autocorrect").map { it.first })
    }
}
