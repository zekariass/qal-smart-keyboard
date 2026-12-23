package com.qalsmartkeyboard.ime

import android.text.InputType
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.NumeralStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U1.4 (Figma "4 · Numbers & symbols", `5:571`): the Amharic and Tigrinya symbols pages. Row 1: digits with the Ethiopic
 * numerals as corner hints; row 2: `@ # ብር _ & - + ( ) /`; row 3: the page switch, the Ge'ez marks and `! ?`; bottom: ABC where
 * ?123 is on the letters page, a comma, the ፩፪ numeral toggle, space, period and Enter. Latin languages keep their pages.
 */
class SymbolsGeezLayoutTest {
    private val ethiopic = listOf("፩", "፪", "፫", "፬", "፭", "፮", "፯", "፰", "፱")
    private val western = "123456789".map { it.toString() }

    private fun session(lang: String, kind: LayoutKind, s: KeyboardSettings = KeyboardSettings.DEFAULT): CoreTestEnv.Session {
        val p = SettingsPreferences({ s })
        return CoreTestEnv.Session(type = InputType.TYPE_CLASS_TEXT, languages = p, prefs = p).also { it.mode(TypingMode(lang, kind)) }
    }

    private fun CoreTestEnv.Session.symbols(): KeyboardLayout {
        tap(key(KeyKind.TO_SYMBOLS))
        return c.layout
    }

    private val modes = listOf("am" to LayoutKind.FIDEL, "am" to LayoutKind.PHONETIC, "ti" to LayoutKind.FIDEL, "ti" to LayoutKind.PHONETIC)

    @Test fun theSymbolsPageRowsAreTheDesignsForAmharicAndTigrinya() {
        for ((lang, kind) in modes) {
            val rows = session(lang, kind).symbols().rows
            val what = "$lang $kind"
            assertEquals(what, 4, rows.size)
            // Row 1: Western digits, the Ethiopic numeral as the hint; the 0 key has none (Ethiopic has no zero).
            assertEquals(what, "1234567890".map { it.toString() }, rows[0].map { it.text })
            assertEquals(what, ethiopic + "", rows[0].map { it.hint })
            // Row 2.
            assertEquals(what, listOf("@", "#", "ብር", "_", "&", "-", "+", "(", ")", "/"), rows[1].map { it.text })
            // Row 3: the =\< page key, the five Ge'ez marks, ! and ?, delete.
            assertEquals(what, listOf(KeyKind.TO_SYMBOLS_2) + List(5) { KeyKind.CHAR } + List(2) { KeyKind.CHAR } + KeyKind.BACKSPACE, rows[2].map { it.kind })
            assertEquals(what, listOf("።", "፣", "፤", "፥", "፦", "!", "?"), rows[2].filter { it.kind == KeyKind.CHAR }.map { it.text })
            assertEquals(what, "=\\<", rows[2].first().label)
            // Bottom row.
            assertEquals(what, listOf(KeyKind.TO_LETTERS, KeyKind.CHAR, KeyKind.NUMERAL_TOGGLE, KeyKind.SPACE, KeyKind.CHAR, KeyKind.ENTER), rows[3].map { it.kind })
            assertEquals(what, listOf("ABC", ",", "፩፪"), rows[3].take(3).map { it.label })
            assertEquals(what, ".", rows[3][4].text)
        }
    }

    @Test fun everyRowFillsTheTenUnitsOfTheLettersPage() {
        for ((lang, kind) in modes) {
            val s = session(lang, kind)
            for (row in s.symbols().rows) assertEquals("$lang $kind", 10f, row.sumOf { it.weight.toDouble() }.toFloat(), 0.001f)
        }
    }

    @Test fun abcSitsWhereQuestion123SitsOnTheLettersPage() {
        for ((lang, kind) in modes) {
            val s = session(lang, kind)
            val lettersBottom = s.c.layout.rows.last()
            val q = lettersBottom.first()
            assertEquals(KeyKind.TO_SYMBOLS, q.kind)
            val abc = s.symbols().rows.last().first()
            assertEquals(KeyKind.TO_LETTERS, abc.kind)
            assertEquals("$lang $kind: same left edge (first key of the bottom row) and same width", q.weight, abc.weight, 0f)
            // Both rows are ten units wide and start with that key: the key is where the finger left it.
            assertEquals(0, lettersBottom.indexOf(q))
            // And on the second symbols page too.
            s.tap(s.key(KeyKind.TO_SYMBOLS_2))
            assertEquals(abc.weight, s.c.layout.rows.last().first().weight, 0f)
            assertEquals(KeyKind.TO_LETTERS, s.c.layout.rows.last().first().kind)
        }
    }

    @Test fun theNumeralToggleFlipsRowOneAndTheHintsSwapAndBack() {
        for ((lang, kind) in modes) {
            val s = session(lang, kind)
            s.tap(s.key(KeyKind.TO_SYMBOLS))
            assertEquals(western, s.c.layout.rows[0].take(9).map { it.text })
            assertFalse(s.c.numeralsFlipped)
            s.tap(s.key(KeyKind.NUMERAL_TOGGLE))
            assertTrue(s.c.numeralsFlipped)
            val row = s.c.layout.rows[0]
            assertEquals("$lang $kind", ethiopic + "፲", row.map { it.text })
            assertEquals("hints swap to the Western digits", "1234567890".map { it.toString() }, row.map { it.hint })
            s.tap(row[2])
            assertEquals("፫", s.ed.text.toString())
            // The page switch keeps it; the second page has the same row.
            s.tap(s.key(KeyKind.TO_SYMBOLS_2))
            assertEquals(ethiopic + "፲", s.c.layout.rows[0].map { it.text })
            s.tap(s.key(KeyKind.TO_SYMBOLS))
            s.tap(s.key(KeyKind.NUMERAL_TOGGLE))
            assertFalse(s.c.numeralsFlipped)
            assertEquals(western, s.c.layout.rows[0].take(9).map { it.text })
            assertEquals(ethiopic + "", s.c.layout.rows[0].map { it.hint })
        }
    }

    @Test fun withTheEthiopicNumeralStyleTheToggleGoesTheOtherWay() {
        val s = session("am", LayoutKind.FIDEL, KeyboardSettings.DEFAULT.copy(numeralStyle = NumeralStyle.ETHIOPIC, numeralStyleChosen = true))
        s.tap(s.key(KeyKind.TO_SYMBOLS))
        assertEquals(ethiopic + "፲", s.c.layout.rows[0].map { it.text })
        s.tap(s.key(KeyKind.NUMERAL_TOGGLE))
        assertEquals("1234567890".map { it.toString() }, s.c.layout.rows[0].map { it.text })
    }

    @Test fun theBirrKeyTypesTheWordAndKeepsTheDollarAndPercentOnLongPress() {
        val s = session("am", LayoutKind.PHONETIC)
        s.tap(s.key(KeyKind.TO_SYMBOLS))
        val birr = s.c.layout.rows[1][2]
        assertEquals("ብር", birr.label)
        assertEquals(listOf("$", "%"), birr.popup.map { it.text })
        s.pick(birr.popup[0])
        assertTrue(s.ed.text.endsWith("$"))
    }

    @Test fun everySymbolOfTheOldPagesIsStillReachable() {
        val old = "@#$%&-+()/*\"':;!?~`|,._^{}[]<>=\\£€¥°©®™•"
        for ((lang, kind) in modes) {
            val s = session(lang, kind)
            s.tap(s.key(KeyKind.TO_SYMBOLS))
            val first = s.c.layout.rows.flatten()
            s.tap(s.key(KeyKind.TO_SYMBOLS_2))
            val reachable = (first + s.c.layout.rows.flatten()).flatMap { listOf(it.text) + it.popup.map { p -> p.text } }.joinToString("")
            for (c in old) assertTrue("$lang $kind lost $c", c in reachable)
        }
    }

    @Test fun latinLanguagesAndTheEnglishModeKeepTheirSymbolsPage() {
        val en = session("en", LayoutKind.ENGLISH)
        val rows = en.symbols().rows
        assertEquals(5, rows.size) // digits, @#$%&-+()/, *"':;!?~`|, =\<,._, bottom
        assertEquals(listOf("@", "#", "$", "%", "&", "-", "+", "(", ")", "/"), rows[1].map { it.text })
        assertTrue(rows.flatten().none { it.kind == KeyKind.NUMERAL_TOGGLE })
        assertEquals(1.5f, rows.last().first().weight, 0f) // ABC as before
        val abcAm = session("am", LayoutKind.ABC)
        assertTrue(abcAm.symbols().rows.flatten().none { it.kind == KeyKind.NUMERAL_TOGGLE })
    }

    @Test fun theFlipResetsInTheNextField() {
        val s = session("am", LayoutKind.FIDEL)
        s.tap(s.key(KeyKind.TO_SYMBOLS))
        s.tap(s.key(KeyKind.NUMERAL_TOGGLE))
        assertTrue(s.c.numeralsFlipped)
        s.c.startField(InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0))
        assertFalse(s.c.numeralsFlipped)
    }
}
