package com.qalsmartkeyboard.ime.sticker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Stickers tab's share of the panel's one search (U2.5): bundled captions, every word, any case. */
class StickerSearchTest {
    private fun ids(q: String) = StickerSearch.search(q).map { it.pack.key + "/" + it.sticker.id }

    @Test fun aBlankQueryFindsNothing() {
        assertTrue(StickerSearch.search("").isEmpty())
        assertTrue(StickerSearch.search("   ").isEmpty())
    }

    @Test fun aWordMatchesAnywhereInACaptionWhateverTheCase() {
        assertTrue("love/ilu" in ids("I LOVE"))
        assertTrue("reactions/love" in ids("love it"))
        assertTrue("greetings/hello" in ids("hel"))
    }

    @Test fun everyWordOfTheQueryMustMatch() {
        assertEquals(listOf("love/ilu"), ids("love you"))
        assertTrue(ids("love banana").isEmpty())
    }

    @Test fun gezCaptionsAreFoundByTheirOwnLetters() {
        assertTrue("love/fikir" in ids("ፍቅር"))
    }

    @Test fun resultsKeepPackOrderAndAreCapped() {
        val all = StickerSearch.search("a")
        assertTrue(all.size <= StickerSearch.MAX_RESULTS)
        val order = StickerPacks.ALL.map { it.id }
        assertEquals(all.map { it.pack }, all.map { it.pack }.sortedBy { order.indexOf(it) })
    }
}
