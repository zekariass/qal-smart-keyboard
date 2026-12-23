package com.qalsmartkeyboard.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import com.qalsmartkeyboard.ime.CandidateStripView.Target
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U1.1: while composing the grid stays at the left and the mic at the right, three slots between them with Space's
 * word in the middle; more candidates (or long words) scroll sideways (no truncation, nothing dropped).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class CandidateStripSlotsTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()

    private fun strip(): CandidateStripView = CandidateStripView(ctx).also {
        it.setModes(listOf(LayoutKind.PHONETIC, LayoutKind.FIDEL, LayoutKind.ABC), LayoutKind.PHONETIC)
        it.micShown = true
        it.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        it.layout(0, 0, widthPx, it.measuredHeight)
    }

    private fun CandidateStripView.draw() = draw(Canvas(Bitmap.createBitmap(widthPx, measuredHeight, Bitmap.Config.ARGB_8888)))

    private fun words(vararg s: String) = s.map { Suggestion(it, SuggestionKind.COMPLETION) }

    /** Candidate indices left to right, as placed. */
    private fun CandidateStripView.order(): List<Int> =
        slots().filter { it.target is Target.Candidate }.sortedBy { it.shape.left }.map { (it.target as Target.Candidate).index }

    private fun CandidateStripView.touch(action: Int, x: Float) =
        onTouchEvent(MotionEvent.obtain(0L, 0L, action, x, (measuredHeight / 2).toFloat(), 0))

    @Test fun composingKeepsTheGridAndMicAndPutsSpacesWordInTheMiddleSlot() {
        val s = strip()
        s.show(words("ሰላ", "ሰላም", "ሠላ", "ሰላምታ", "ሰለ"))
        s.draw()
        val targets = s.slots().map { it.target }
        assertEquals(Target.Tools, targets.first()) // the grid keeps the tools button's place
        assertEquals(Target.Mic, targets.last())
        assertFalse(Target.Pill in targets)
        // Left slot, middle slot (what Space commits: the composition, candidate 0), right slot, then the rest.
        assertEquals(listOf(1, 0, 2, 3, 4), s.order())
        val primary = s.slots().single { it.primary }
        assertEquals(Target.Candidate(0), primary.target)
        assertEquals("the middle slot is centred on the bar", widthPx / 2f, primary.shape.centerX(), 1f)
        // A word is never cut to a share of the bar: each cell is as wide as its slot or its word.
        s.slots().filter { it.target is Target.Candidate }.forEach { assertTrue(it.shape.width() > 20f * d) }
    }

    @Test fun threeSlotsSitBetweenTheGridAndTheMicWithoutShiftingThem() {
        val tools = strip()
        val toolsGrid = tools.slots().first().shape
        val toolsMic = tools.slots().last().shape
        val s = strip()
        s.show(words("a", "b", "c"))
        val slots = s.slots()
        // "nothing jumps around": the grid and the mic are where the tools state puts them.
        fun same(a: android.graphics.RectF, b: android.graphics.RectF) =
            assertTrue("$a vs $b", abs(a.left - b.left) < 0.5f && abs(a.right - b.right) < 0.5f && abs(a.top - b.top) < 0.5f && abs(a.bottom - b.bottom) < 0.5f)
        same(toolsGrid, slots.first().shape)
        same(toolsMic, slots.last().shape)
        val cells = slots.filter { it.target is Target.Candidate }
        assertEquals(3, cells.size)
        val room = slots.last().hit.left - slots.first().hit.right
        cells.forEach { assertEquals(room / 3, it.shape.width() + 4f * d, 1f) }
    }

    @Test fun theGridOpensTheToolsHubWhileComposing() {
        val s = strip()
        s.setShortcuts(listOf(com.qalsmartkeyboard.ime.toolbar.ToolEntry(com.qalsmartkeyboard.ime.toolbar.Tool.SETTINGS)))
        var opened = 0
        s.onTools = { opened++ }
        s.show(words("se", "selam", "selamta"))
        s.activate(Target.Tools)
        assertEquals(1, opened)
        // Typing on (a new list) keeps the suggestions; an empty list leaves for the shortcuts.
        s.show(words("sa", "sab"))
        assertTrue(s.slots().any { it.target is Target.Candidate })
        s.show(emptyList())
        assertTrue(s.slots().none { it.target is Target.Candidate })
        assertTrue(s.slots().any { it.target is Target.Shortcut })
    }

    @Test fun anAutocorrectionIsSemiboldAccentTintedAndTheTypedWordIsQuotedAtTheLeft() {
        val s = strip()
        s.show(listOf(Suggestion("teh", SuggestionKind.TRANSLITERATION), Suggestion("the", SuggestionKind.CORRECTION), Suggestion("tea", SuggestionKind.COMPLETION)), autocorrect = 1)
        s.draw()
        assertEquals(listOf(0, 1, 2), s.order()) // typed | the correction Space applies | next candidate
        val primary = s.slots().single { it.primary }
        assertEquals(Target.Candidate(1), primary.target)
        assertTrue(primary.autocorrect)
        assertEquals(s.theme.accentText, s.labelColor(primary))
        val typed = s.slots().single { it.target == Target.Candidate(0) }
        assertEquals("“teh”", typed.label)
        assertTrue(typed.typed)
        assertEquals(s.theme.stripText, s.labelColor(typed))
        assertEquals(s.theme.stripText, s.labelColor(s.slots().single { it.target == Target.Candidate(2) }))
        // Tapping the typed word keeps it (the controller teaches the dictionary as before).
        var picked = -1
        s.onSelect = { picked = it }
        s.activate(Target.Candidate(0))
        assertEquals(0, picked)
    }

    @Test fun rightToLeftLanguagesMirrorTheSideSlots() {
        val s = strip()
        s.rtl = true
        s.show(words("a", "b", "c"))
        assertEquals(listOf(2, 0, 1), s.order())
    }

    @Test fun aLongListScrollsSidewaysInsteadOfDroppingWords() {
        val s = strip()
        var picked = -1
        s.onSelect = { picked = it }
        s.show((0 until 10).map { Suggestion("a-much-longer-suggestion-$it", SuggestionKind.COMPLETION) })
        // Every candidate is a slot: the last ones start scrolled off the right edge (empty hit).
        assertEquals(10, s.order().size)
        assertTrue(s.slots().first { it.target == Target.Candidate(9) }.hit.isEmpty)
        assertTrue(s.slots().first { it.target == Target.Candidate(0) }.hit.width() > 0f)
        // A sideways drag across the middle scrolls them into reach (no candidate tap fires).
        val (midStart, midEnd) = s.middleRange()
        s.touch(MotionEvent.ACTION_DOWN, midEnd - 8f)
        s.touch(MotionEvent.ACTION_MOVE, midEnd - 60f) // past the slop: the sideways drag starts
        s.touch(MotionEvent.ACTION_MOVE, midStart - 2000f) // drag far past the end: clamps at the last word
        assertTrue("a full drag reaches the last word", s.slots().first { it.target == Target.Candidate(9) }.hit.width() > 0f)
        assertTrue("the first word scrolled off", s.slots().first { it.target == Target.Candidate(0) }.hit.isEmpty)
        s.touch(MotionEvent.ACTION_UP, midStart - 2000f)
        assertEquals(-1, picked)
        // A tap on a visible word reports its core index.
        s.touch(MotionEvent.ACTION_DOWN, midEnd - 8f)
        s.touch(MotionEvent.ACTION_UP, midEnd - 8f)
        assertEquals(9, picked)
    }
}
