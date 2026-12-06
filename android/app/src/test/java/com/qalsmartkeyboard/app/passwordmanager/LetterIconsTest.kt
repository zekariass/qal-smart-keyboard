package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/** Section 4 / decision 14: letter icons with a stable colour per name and readable contrast. */
class LetterIconsTest {
    private fun channel(c: Float): Double = c.toDouble().let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    private fun luminance(c: Color) = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = luminance(a).let { la -> luminance(b).let { lb -> maxOf(la, lb) to minOf(la, lb) } }
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test fun everyPaletteColourIsReadableUnderItsLetter() {
        for (c in LetterIcons.palette) {
            assertTrue("contrast ${contrast(c.background, c.foreground)} for ${c.background}", contrast(c.background, c.foreground) >= 4.5)
        }
    }

    @Test fun thePaletteHasDistinctColours() {
        assertEquals(LetterIcons.palette.size, LetterIcons.palette.map { it.background }.toSet().size)
    }

    @Test fun theSameNameAlwaysGetsTheSameColourWhateverTheCaseOrSpacing() {
        assertSame(LetterIcons.coloursFor("Google"), LetterIcons.coloursFor("Google"))
        assertSame(LetterIcons.coloursFor("Google"), LetterIcons.coloursFor("  google "))
    }

    @Test fun colourIsPinnedForKnownNamesSoItNeverShiftsBetweenReleases() {
        // FNV-1a over UTF-8: these indexes must not change, or every user's icons change colour.
        val indexOf = { name: String -> LetterIcons.palette.indexOf(LetterIcons.coloursFor(name)) }
        assertEquals(listOf(indexOf("google"), indexOf("facebook"), indexOf("")), listOf(PINNED_GOOGLE, PINNED_FACEBOOK, PINNED_BLANK))
    }

    @Test fun differentNamesSpreadOverThePalette() {
        val used = listOf("Google", "Facebook", "GitHub", "Amazon", "Netflix", "Spotify", "Dropbox", "Reddit", "Slack", "Zoom", "ኢትዮ ቴሌኮም", "Bank")
            .map { LetterIcons.palette.indexOf(LetterIcons.coloursFor(it)) }.toSet()
        assertTrue("only ${used.size} colours used", used.size >= 4)
    }

    @Test fun theLetterIsTheFirstLetterOrDigitUpperCased() {
        assertEquals("G", LetterIcons.letterFor("google"))
        assertEquals("G", LetterIcons.letterFor("  google"))
        assertEquals("S", LetterIcons.letterFor("ßtore")) // sharp s upper-cases to two letters; only the first is shown
        assertEquals("1", LetterIcons.letterFor("1Password"))
        assertEquals("P", LetterIcons.letterFor("\"Post\""))
        assertEquals("አ", LetterIcons.letterFor("አማርኛ")) // Ethiopic letters pass through unchanged
        assertEquals("𝔸", LetterIcons.letterFor("𝔸bc")) // a surrogate pair is one character, never half of one
        assertEquals("?", LetterIcons.letterFor(""))
        assertEquals("?", LetterIcons.letterFor("   "))
        assertEquals("#", LetterIcons.letterFor("###"))
    }

    private companion object {
        const val PINNED_GOOGLE = 6
        const val PINNED_FACEBOOK = 1
        const val PINNED_BLANK = 5
    }
}
