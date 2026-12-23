package com.qalsmartkeyboard.ime

import android.text.InputType
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U5.5 (Figma `38:657`, TB2): which key goes to which half of the split keyboard ([SplitKeyboard.assign]), for every kind of
 * layout, and the split mode's availability and default ([KeyboardShapes]). Plain JVM: the layout model and the real core.
 */
class SplitAssignmentTest {
    private val text = InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0)
    private fun ctx(mode: TypingMode, numberRow: Boolean = true) = LayoutContext(mode = mode, numberRow = numberRow)
    private val en = TypingMode("en", LayoutKind.ENGLISH)

    private fun labels(keys: List<Key>) = keys.map { if (it.kind == KeyKind.SPACE) "␣" else it.label }

    /** The checks every split row passes: order kept, space in both halves, every other key in exactly one half. */
    private fun checkRow(row: List<Key>, cut: SplitRow, what: String) {
        val keys = row.filter { !it.isSpacer }
        val spaces = keys.count { it.kind == KeyKind.SPACE }
        assertEquals("$what: each half has the row's space keys", spaces, cut.left.count { it.kind == KeyKind.SPACE })
        assertEquals("$what: each half has the row's space keys", spaces, cut.right.count { it.kind == KeyKind.SPACE })
        // Left then right, without the right copy of the space, is the row in its own order: nothing lost, nothing moved.
        val joined = cut.left + cut.right.filter { it.kind != KeyKind.SPACE }
        assertEquals("$what: order kept", labels(keys), labels(joined))
        assertTrue("$what: no spacer in a half", (cut.left + cut.right).none { it.isSpacer })
        // Function keys stay at the outer ends, where the row has them.
        for (k in cut.left) assertFalse("$what: ${k.kind} is not on the left", k.kind == KeyKind.BACKSPACE || k.kind == KeyKind.ENTER)
        for (k in cut.right) {
            assertFalse(
                "$what: ${k.kind} is not on the right",
                k.kind in setOf(KeyKind.SHIFT, KeyKind.TO_SYMBOLS, KeyKind.TO_SYMBOLS_2, KeyKind.TO_LETTERS, KeyKind.GLOBE),
            )
        }
    }

    private fun checkAll(layout: KeyboardLayout, what: String) {
        val split = SplitKeyboard.assign(layout.rows)
        layout.rows.forEachIndexed { i, row -> checkRow(row, split[i], "$what row $i") }
    }

    @Test fun qwertyIsCutAsTheFrameDrawsIt() {
        val layout = Layouts.forPage(Page.LETTERS, text, ctx(en))
        val split = SplitKeyboard.assign(layout.rows)
        assertEquals(5, split.size)
        assertEquals("12345".map { it.toString() }, labels(split[0].left))
        assertEquals("67890".map { it.toString() }, labels(split[0].right))
        assertEquals("qwert".map { it.toString() }, labels(split[1].left))
        assertEquals("yuiop".map { it.toString() }, labels(split[1].right))
        // g sits on the middle; both sides have 4 keys without it, so it goes left (as drawn). The spacers are gone.
        assertEquals("asdfg".map { it.toString() }, labels(split[2].left))
        assertEquals("hjkl".map { it.toString() }, labels(split[2].right))
        assertEquals(listOf(KeyKind.SHIFT, KeyKind.CHAR, KeyKind.CHAR, KeyKind.CHAR, KeyKind.CHAR), split[3].left.map { it.kind })
        assertEquals("zxcv".map { it.toString() }, split[3].left.drop(1).map { it.label })
        assertEquals(listOf("b", "n", "m"), split[3].right.dropLast(1).map { it.label })
        assertEquals(KeyKind.BACKSPACE, split[3].right.last().kind)
        assertEquals(listOf(KeyKind.TO_SYMBOLS, KeyKind.CHAR, KeyKind.GLOBE, KeyKind.SPACE), split[4].left.map { it.kind })
        assertEquals(listOf(KeyKind.SPACE, KeyKind.CHAR, KeyKind.ENTER), split[4].right.map { it.kind })
        checkAll(layout, "QWERTY")
    }

    @Test fun bothSpaceKeysTypeASpaceTheLeftOneNamesTheLanguage() {
        val layout = Layouts.forPage(Page.LETTERS, text, ctx(en))
        val original = layout.rows.last().first { it.kind == KeyKind.SPACE }
        val bottom = SplitKeyboard.assign(layout.rows).last()
        val left = bottom.left.single { it.kind == KeyKind.SPACE }
        val right = bottom.right.single { it.kind == KeyKind.SPACE }
        for (s in listOf(left, right)) {
            assertEquals(" ", s.text)
            assertTrue(s.spoken, s.spoken.startsWith("Space"))
            assertEquals(original.popup, s.popup) // the language picker on a long press, either side
        }
        assertEquals(original.label, left.label)
        assertEquals(original.description, left.description)
        assertEquals("", right.label.trim())
        assertEquals("Space", right.spoken)
    }

    @Test fun theSpaceKeysFillTheirHalfToItsWidestRow() {
        val split = SplitKeyboard.assign(Layouts.forPage(Page.LETTERS, text, ctx(en)).rows)
        fun w(keys: List<Key>) = keys.sumOf { it.weight.toDouble() }.toFloat()
        // The shift row is the widest left half-row (1.5 + 4 = 5.5 keys); the right half's widest is five keys.
        assertEquals(5.5f, w(split[3].left), 1e-4f)
        assertEquals(5.5f, w(split[4].left), 1e-4f)
        assertEquals(5f, w(split[4].right), 1e-4f)
        assertEquals(2.25f, split[4].left.single { it.kind == KeyKind.SPACE }.weight, 1e-4f)
        assertEquals(2.5f, split[4].right.single { it.kind == KeyKind.SPACE }.weight, 1e-4f)
        // Never narrower than two keys.
        val tight = SplitKeyboard.assign(listOf(listOf(Key(KeyKind.CHAR, "a", "a"), Key(KeyKind.SPACE, " ", " ", 1f), Key(KeyKind.CHAR, "b", "b"))))
        assertTrue(tight[0].left.single { it.kind == KeyKind.SPACE }.weight >= SplitKeyboard.MIN_SPACE_UNITS)
    }

    @Test fun withoutTheNumberRowTheDigitsStayOnTheTopRowKeys() {
        val layout = Layouts.forPage(Page.LETTERS, text, ctx(en, numberRow = false))
        val split = SplitKeyboard.assign(layout.rows)
        assertEquals(4, split.size)
        assertEquals("qwert".map { it.toString() }, labels(split[0].left))
        assertEquals(listOf("1", "2", "3", "4", "5"), split[0].left.map { it.popup.first().label })
        checkAll(layout, "no number row")
    }

    @Test fun theSymbolsPagesSplitTheSameWay() {
        for (page in listOf(Page.SYMBOLS, Page.SYMBOLS_2)) {
            for (mode in listOf(en, TypingMode("am", LayoutKind.PHONETIC), TypingMode("ar", LayoutKind.ARABIC))) {
                val layout = Layouts.forPage(page, text, ctx(mode).copy(ethiopicNumerals = mode.language == "am"))
                checkAll(layout, "$page $mode")
                val split = SplitKeyboard.assign(layout.rows)
                // The digit row: five and five.
                assertEquals("$page $mode", 5, split[0].left.size)
                assertEquals("$page $mode", 5, split[0].right.size)
                assertEquals(KeyKind.TO_LETTERS, split.last().left.first().kind)
                assertEquals(KeyKind.ENTER, split.last().right.last().kind)
            }
        }
    }

    @Test fun amharicPhoneticKeepsItsHintsOnBothHalves() {
        val layout = Layouts.forPage(Page.LETTERS, text, ctx(TypingMode("am", LayoutKind.PHONETIC)))
        checkAll(layout, "am phonetic")
        val split = SplitKeyboard.assign(layout.rows)
        assertEquals(labels(layout.rows[1].take(5)), labels(split[1].left))
    }

    @Test fun theFidelGridTwoKeyAndLongPressSplitByPosition() {
        for (variant in listOf(FidelVariant.TWO_KEY, FidelVariant.LONG_PRESS)) {
            val prefs = CoreTestEnv.FidelFirst().also { it.setFidelVariant("am", variant) }
            val s = CoreTestEnv.Session(prefs = prefs)
            assertEquals(TypingMode("am", LayoutKind.FIDEL), s.c.effectiveMode)
            val layout = s.c.layout
            checkAll(layout, "Fidel $variant")
            val split = SplitKeyboard.assign(layout.rows)
            for ((i, row) in layout.rows.withIndex()) {
                val keys = row.filter { !it.isSpacer && it.kind != KeyKind.SPACE }
                if (keys.isEmpty()) continue
                // A row of equal keys: the halves differ by one key at most, the extra one on the left.
                if (keys.all { it.weight == keys.first().weight }) {
                    val l = split[i].left.size
                    val r = split[i].right.size
                    assertTrue("Fidel $variant row $i: $l / $r", l - r in 0..1)
                }
            }
            if (variant == FidelVariant.TWO_KEY) {
                val vowels = layout.rows.first { r -> r.any { it.kind == KeyKind.FIDEL_VOWEL } }
                val cut = SplitKeyboard.assign(vowels)
                assertTrue(cut.left.all { it.kind == KeyKind.FIDEL_VOWEL } && cut.right.all { it.kind == KeyKind.FIDEL_VOWEL })
                assertEquals(vowels.size, cut.left.size + cut.right.size)
            }
        }
    }

    @Test fun anArabicRowIsCutByPositionInItsOwnOrder() {
        val layout = Layouts.forPage(Page.LETTERS, text, ctx(TypingMode("ar", LayoutKind.ARABIC)))
        checkAll(layout, "Arabic")
        val split = SplitKeyboard.assign(layout.rows)
        // The physical left half is the start of the row as the surface draws it (index 0 at the left), not "start" by script.
        for ((i, row) in layout.rows.withIndex()) {
            val keys = row.filter { !it.isSpacer && it.kind != KeyKind.SPACE }
            val left = split[i].left.filter { it.kind != KeyKind.SPACE }
            assertEquals(labels(keys.take(left.size)), labels(left))
        }
    }

    @Test fun oddRowsGiveTheMiddleKeyToTheLighterSide() {
        fun row(vararg w: Float) = w.mapIndexed { i, x -> Key(KeyKind.CHAR, "k$i", "k$i", x) }
        // Seven equal keys: the fourth is on the middle; three on each side without it, so it goes left.
        assertEquals(listOf(4, 3), SplitKeyboard.assign(row(1f, 1f, 1f, 1f, 1f, 1f, 1f)).let { listOf(it.left.size, it.right.size) })
        // Nine equal keys between spacers (QWERTY's middle row): five and four.
        val nine = listOf(Key(KeyKind.CHAR, "", "", 0.5f)) + row(1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f) + Key(KeyKind.CHAR, "", "", 0.5f)
        assertEquals(listOf(5, 4), SplitKeyboard.assign(nine).let { listOf(it.left.size, it.right.size) })
        // On the middle but the left is already heavier: it goes right.
        val heavy = row(2f, 1f, 1f) // total 4, middle 2: the second key's centre is 2.5 → right; the first (centre 1) left
        assertEquals(listOf(1, 2), SplitKeyboard.assign(heavy).let { listOf(it.left.size, it.right.size) })
        val tie = row(1.5f, 1f, 1.5f) // total 4, the middle key centred at 2: 1.5 before it and 1.5 after → left
        assertEquals(listOf(2, 1), SplitKeyboard.assign(tie).let { listOf(it.left.size, it.right.size) })
        val leftHeavy = row(2f, 1f, 1f, 0f) // total 4, the second key centred at 2.5 → right
        assertEquals(1, SplitKeyboard.assign(leftHeavy).left.size)
        // An empty row and a one-key row.
        assertEquals(SplitRow(emptyList(), emptyList()), SplitKeyboard.assign(emptyList<Key>()))
        assertEquals(1, SplitKeyboard.assign(row(1f)).left.size)
    }

    @Test fun emailAndUrlRowsKeepTheirFunctionKeysOutside() {
        for (type in listOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI)) {
            val profile = InputProfile.from(InputType.TYPE_CLASS_TEXT or type, 0, false, 0)
            checkAll(Layouts.forPage(Page.LETTERS, profile, ctx(en)), "type $type")
        }
    }

    // ------------------------------------------------------------------ availability and defaults

    @Test fun splitExistsOnlyOnATabletHeldSideways() {
        assertTrue(KeyboardShapes.isAvailable(KeyboardMode.SPLIT, landscape = true, tablet = true))
        assertFalse(KeyboardShapes.isAvailable(KeyboardMode.SPLIT, landscape = false, tablet = true))
        assertFalse(KeyboardShapes.isAvailable(KeyboardMode.SPLIT, landscape = true, tablet = false))
        for (m in listOf(KeyboardMode.FULL, KeyboardMode.ONE_HANDED, KeyboardMode.FLOATING)) {
            for (l in listOf(true, false)) for (t in listOf(true, false)) assertTrue("$m $l $t", KeyboardShapes.isAvailable(m, l, t))
        }
        assertTrue(KeyboardShapes.isTablet(600))
        assertFalse(KeyboardShapes.isTablet(599))
    }

    @Test fun withNoChoiceATabletHeldSidewaysIsSplitAndEverythingElseFullWidth() {
        fun shown(stored: KeyboardShape, l: Boolean, t: Boolean) = KeyboardShapes.resolve(stored, l, t).mode
        assertEquals(KeyboardMode.SPLIT, shown(KeyboardShape.DEFAULT, l = true, t = true))
        assertEquals(KeyboardMode.FULL, shown(KeyboardShape.DEFAULT, l = false, t = true))
        assertEquals(KeyboardMode.FULL, shown(KeyboardShape.DEFAULT, l = true, t = false))
        assertEquals(KeyboardMode.FULL, shown(KeyboardShape.DEFAULT, l = false, t = false))
        // A stored choice wins.
        assertEquals(KeyboardMode.FULL, shown(KeyboardShape(KeyboardMode.FULL), l = true, t = true))
        assertEquals(KeyboardMode.ONE_HANDED, shown(KeyboardShape(KeyboardMode.ONE_HANDED), l = true, t = true))
        assertEquals(KeyboardMode.FLOATING, shown(KeyboardShape(KeyboardMode.FLOATING), l = true, t = true))
        // A stored split where it does not exist is full width.
        assertEquals(KeyboardMode.FULL, shown(KeyboardShape(KeyboardMode.SPLIT), l = false, t = true))
        assertEquals(KeyboardMode.FULL, shown(KeyboardShape(KeyboardMode.SPLIT), l = true, t = false))
        // The default stays "no choice made" when shown.
        assertTrue(KeyboardShapes.resolve(KeyboardShape.DEFAULT, true, true).auto)
    }

    @Test fun choicesAreRememberedPerOrientationAndSplitIsRefusedWhereItDoesNotExist() {
        val prefs = InMemoryModePreferences()
        var landscape = true
        var tablet = true
        val shapes = KeyboardShapes(prefs, tablet = { tablet }) { landscape }
        assertEquals(KeyboardMode.SPLIT, shapes.current.mode)
        assertFalse("already shown", shapes.choose(KeyboardMode.SPLIT))
        assertTrue(shapes.choose(KeyboardMode.FULL)) // one tap joins it
        assertEquals(KeyboardMode.FULL, shapes.current.mode)
        assertEquals(KeyboardShape(KeyboardMode.FULL), prefs.keyboardShape(true))
        assertTrue(shapes.choose(KeyboardMode.SPLIT))
        assertEquals(KeyboardMode.SPLIT, shapes.current.mode)
        // Upright: full width, Split refused, the landscape choice untouched.
        landscape = false
        assertEquals(KeyboardMode.FULL, shapes.current.mode)
        assertFalse(shapes.available(KeyboardMode.SPLIT))
        assertFalse(shapes.choose(KeyboardMode.SPLIT))
        assertTrue(shapes.choose(KeyboardMode.ONE_HANDED))
        landscape = true
        assertEquals(KeyboardMode.SPLIT, shapes.current.mode)
        // One-handed from split, then its Full width button: full width (not split).
        assertTrue(shapes.choose(KeyboardMode.ONE_HANDED))
        shapes.expand()
        assertEquals(KeyboardMode.FULL, shapes.current.mode)
        // On a phone the stored split shows as full width.
        assertTrue(shapes.choose(KeyboardMode.SPLIT))
        tablet = false
        assertEquals(KeyboardMode.FULL, shapes.current.mode)
        assertFalse(shapes.choose(KeyboardMode.SPLIT))
    }

    @Test fun theStoredNamesRoundTrip() {
        with(KeyboardShapes) {
            val d = com.qalsmartkeyboard.data.KeyboardSettings.DEFAULT
            assertEquals("AUTO", d.keyboardModeLandscape)
            assertEquals(KeyboardShape.DEFAULT, d.shape(true))
            val split = d.withShape(true, KeyboardShape(KeyboardMode.SPLIT))
            assertEquals("SPLIT", split.keyboardModeLandscape)
            assertEquals("AUTO", split.keyboardModePortrait)
            assertEquals(KeyboardShape(KeyboardMode.SPLIT), split.shape(true))
            assertEquals("AUTO", split.withShape(true, KeyboardShape.DEFAULT).keyboardModeLandscape)
            assertTrue(KeyboardShape.of("WOBBLY", null).auto)
        }
    }
}
