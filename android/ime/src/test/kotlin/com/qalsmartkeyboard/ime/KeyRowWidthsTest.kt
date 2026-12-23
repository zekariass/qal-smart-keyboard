package com.qalsmartkeyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** U5.4: key widths in a row on a phone held sideways (pure JVM). */
class KeyRowWidthsTest {
    private fun ch(c: String, w: Float = 1f) = Key(KeyKind.CHAR, c, c, w)
    private fun spacer(w: Float) = Key(KeyKind.CHAR, "", "", w)
    private val shiftRow = listOf(Key(KeyKind.SHIFT, "s", weight = 1.5f)) + "zxcvbnm".map { ch(it.toString()) } + Key(KeyKind.BACKSPACE, "b", weight = 1.5f)
    private val bottom = listOf(
        Key(KeyKind.TO_SYMBOLS, "?123", weight = 1.25f), ch(","), Key(KeyKind.GLOBE, "EN"),
        Key(KeyKind.SPACE, " ", " ", 4.25f), ch("."), Key(KeyKind.ENTER, "", weight = 1.5f),
    )
    private val middle = listOf(spacer(0.5f)) + "asdfghjkl".map { ch(it.toString()) } + spacer(0.5f)

    private val portrait = 360f
    private val landscape = 800f

    @Test fun functionKeysKeepTheirPortraitWidthAndLettersGrow() {
        val p = KeyRowWidths.widths(shiftRow, portrait, portrait)
        val l = KeyRowWidths.widths(shiftRow, landscape, portrait)
        assertEquals(p.first(), l.first(), 0.01f) // shift
        assertEquals(p.last(), l.last(), 0.01f) // backspace
        for (i in 1..7) assertTrue(l[i] > p[i] * 2)
        assertEquals(landscape, l.sum(), 0.01f)
    }

    @Test fun theBottomRowKeepsEveryKeyButTheSpaceBar() {
        val p = KeyRowWidths.widths(bottom, portrait, portrait)
        val l = KeyRowWidths.widths(bottom, landscape, portrait)
        for (i in bottom.indices) if (bottom[i].kind != KeyKind.SPACE) assertEquals("key $i", p[i], l[i], 0.01f)
        assertTrue(l[3] > p[3] * 2)
        assertEquals(landscape, l.sum(), 0.01f)
    }

    @Test fun aLetterOnlyRowStretchesByWeightSpacersIncluded() {
        val l = KeyRowWidths.widths(middle, landscape, portrait)
        assertEquals(landscape, l.sum(), 0.01f)
        assertEquals(l[1] / 2, l[0], 0.01f) // the 0.5 spacer stays half a key
        assertEquals(l[1], l[5], 0.01f)
        assertFalse(KeyRowWidths.keepsPortraitWidth(middle.first(), middle))
        assertFalse(KeyRowWidths.keepsPortraitWidth(middle[1], middle))
    }

    @Test fun portraitAndNarrowerRowsAreSharedByWeight() {
        for (row in listOf(shiftRow, bottom, middle)) {
            val total = row.sumOf { it.weight.toDouble() }.toFloat()
            for (w in listOf(portrait, 300f)) {
                val widths = KeyRowWidths.widths(row, w, portrait)
                row.forEachIndexed { i, k -> assertEquals(w * k.weight / total, widths[i], 0.01f) }
            }
        }
        // Not a phone held sideways: the portrait width is unknown.
        val total = shiftRow.sumOf { it.weight.toDouble() }.toFloat()
        KeyRowWidths.widths(shiftRow, landscape, 0f).forEachIndexed { i, w -> assertEquals(landscape * shiftRow[i].weight / total, w, 0.01f) }
    }

    @Test fun otherLayoutsStillFillTheRow() {
        val symbols = listOf(Key(KeyKind.TO_SYMBOLS_2, "=<", weight = 1.5f)) + "*\"'".map { ch(it.toString()) } + Key(KeyKind.BACKSPACE, "b", weight = 1.5f)
        val fidelLast = listOf(
            Key(KeyKind.FIDEL_CONSONANT, "ሀ", "h"), Key(KeyKind.FIDEL_CONSONANT, "ለ", "l"), Key(KeyKind.BACKSPACE, "b"),
        )
        val vowels = (1..7).map { Key(KeyKind.FIDEL_VOWEL, "v$it", order = it) }
        val urlBottom = listOf(Key(KeyKind.TO_SYMBOLS, "?123", weight = 1.25f), ch("/"), Key(KeyKind.SPACE, " ", " ", 2f), ch("."), ch(".com", 1.5f), Key(KeyKind.ENTER, "", weight = 1.5f))
        val onlyFunction = listOf(Key(KeyKind.SHIFT, "s"), Key(KeyKind.BACKSPACE, "b"))
        for (row in listOf(symbols, fidelLast, vowels, urlBottom, onlyFunction)) {
            val l = KeyRowWidths.widths(row, landscape, portrait)
            assertEquals(landscape, l.sum(), 0.01f)
            assertTrue(l.all { it > 0f })
        }
        // The URL row's punctuation keys are function keys too.
        val p = KeyRowWidths.widths(urlBottom, portrait, portrait)
        val l = KeyRowWidths.widths(urlBottom, landscape, portrait)
        for (i in listOf(0, 1, 3, 4, 5)) assertEquals("key $i", p[i], l[i], 0.01f)
    }

    @Test fun portraitWidthPrefersTheSmallestWidth() {
        assertEquals(411, KeyRowWidths.portraitWidthDp(411, 891, 387))
        assertEquals(387, KeyRowWidths.portraitWidthDp(0, 891, 387))
    }
}
