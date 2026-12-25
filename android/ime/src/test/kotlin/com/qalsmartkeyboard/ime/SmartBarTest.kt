package com.qalsmartkeyboard.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.qalsmartkeyboard.ime.CandidateStripView.Target
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.ToolEntry
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * U1.1, the smart bar: each of its states (tools, suggestions) at 360, 412 and 600 dp, checking which buttons are
 * present and in which order, the middle slot's emphasis, the autocorrection's accent tint, the am/ti writing-mode pill
 * and the TalkBack labels. The Figma frames: page 04, "1 · Typing — idle", "2 · Typing — suggestions",
 * "8 · English — autocorrect". (The Fidel letter forms are the keyboard's bottom variant row, not on the bar.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SmartBarTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    private val widths = listOf(360, 412, 600)

    private val shortcuts = listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS).map { ToolEntry(it) }

    private fun strip(widthDp: Int, mic: Boolean = true): CandidateStripView = CandidateStripView(ctx).also {
        it.setShortcuts(shortcuts)
        it.micShown = mic
        val w = (widthDp * d).toInt()
        it.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        it.layout(0, 0, w, it.measuredHeight)
    }

    private fun CandidateStripView.targets() = slots().map { it.target }

    private fun CandidateStripView.bitmap(): Bitmap =
        Bitmap.createBitmap(measuredWidth, measuredHeight, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    private fun CandidateStripView.name(t: Target): String =
        accessibilityNodeProvider!!.createAccessibilityNodeInfo(idOf(t))!!.contentDescription.toString()

    private fun words(vararg s: String) = s.map { Suggestion(it, SuggestionKind.COMPLETION) }

    private fun near(a: Int, b: Int, tol: Int = 14) =
        abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) <= tol && abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) <= tol &&
            abs((a and 0xFF) - (b and 0xFF)) <= tol

    // ---------------------------------------------------------------- tools state

    /** Per width: Emoji is present from 380 dp up (360 dp: absent). */
    @Test fun theToolsStateIsGridWritePillTranslateClipboardEmojiSettingsVoice() {
        for (w in widths) {
            val s = strip(w)
            assertEquals(
                "$w dp",
                listOf(Target.Tools) + listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS)
                    .filter { it != Tool.EMOJI || w >= 380 }.map { Target.Shortcut(it) } + Target.Mic,
                s.targets(),
            )
            val slots = s.slots()
            // Left to right, every one whole on the bar (no scrolling at these widths), evenly spaced.
            assertEquals("$w dp", slots.sortedBy { it.shape.left }, slots)
            val gaps = slots.zipWithNext { a, b -> b.shape.left - a.shape.right }
            assertTrue("$w dp: $gaps", gaps.min() >= 0f && gaps.max() - gaps.min() < 1f)
            // Icon buttons: 44 dp wide targets; the Write pill 89 x 36 dp; the Translate pill 89 dp or more where every button
            // fits whole with it, else a 44 dp gradient icon button (owner 2026-12-25: Translate stands out like Write).
            for (sl in slots) {
                assertTrue("$w dp ${sl.target}", sl.hit.width() >= 44f * d - 0.5f)
                if (sl.target == Target.Shortcut(Tool.TRANSLATE)) {
                    assertTrue("$w dp translate ${sl.shape.width() / d}", abs(sl.shape.width() - 44f * d) < 0.5f || sl.shape.width() >= 89f * d - 0.5f)
                    assertEquals("$w dp translate", 36f * d, sl.shape.height(), 0.5f)
                } else if (sl.target != Target.Shortcut(Tool.AI)) assertEquals("$w dp ${sl.target}", 44f * d, sl.shape.width(), 0.5f)
            }
            val write = slots.single { it.target == Target.Shortcut(Tool.AI) }
            assertEquals(89f * d, write.shape.width(), 0.5f)
            assertEquals(36f * d, write.shape.height(), 0.5f)
            assertTrue("$w dp: the pill is not a locked icon", !write.locked)
        }
    }

    @Test fun emojiLeavesTheBarBelow380dpAndStaysFromThere() {
        for (w in listOf(320, 360, 379)) assertFalse("$w dp", Target.Shortcut(Tool.EMOJI) in strip(w).targets())
        for (w in listOf(380, 412, 600)) assertTrue("$w dp", Target.Shortcut(Tool.EMOJI) in strip(w).targets())
        // The rest of the bar is the same either way; Theme is not on the bar at any width.
        for (w in widths) assertFalse(Target.Shortcut(Tool.THEME) in strip(w).targets())
    }

    private val modes = listOf(LayoutKind.PHONETIC, LayoutKind.FIDEL)

    @Test fun withoutModesThereIsNoWritingModePillAndTheWritePillFollowsTheGrid() {
        // om, en, ar and password fields offer no writing modes: no pill.
        for (w in widths) {
            val s = strip(w)
            assertFalse("$w dp", Target.Mode in s.targets())
            assertEquals("$w dp", listOf(Target.Tools, Target.Shortcut(Tool.AI)), s.targets().take(2))
            s.show(words("a", "b", "c"))
            assertFalse("$w dp", Target.Mode in s.targets())
        }
    }

    @Test fun theWritingModePillSitsRightAfterTheGridInTheToolsState() {
        for (w in widths) {
            val s = strip(w)
            s.setModes(modes, LayoutKind.PHONETIC)
            assertEquals("$w dp", listOf(Target.Tools, Target.Mode, Target.Shortcut(Tool.AI)), s.targets().take(3))
            val slots = s.slots()
            assertEquals("$w dp", slots.sortedBy { it.shape.left }, slots)
            val pill = slots[1]
            assertTrue("$w dp touch ${pill.hit.width() / d}", pill.hit.width() >= 48f * d - 0.5f)
            assertTrue("$w dp shape", pill.shape.width() >= 48f * d - 0.5f && pill.shape.height() <= 32f * d)
            // From 412 dp every button is whole on the bar. On narrower bars the shortcuts no longer all fit beside the pill, so the
            // middle scrolls sideways (grid, pill and microphone keep their places; the gear is a drag away, not dropped).
            if (w >= 412) {
                val gaps = slots.zipWithNext { a, b -> b.shape.left - a.shape.right }
                assertTrue("$w dp: $gaps", gaps.min() >= 0f)
            } else {
                assertTrue("$w dp: the middle starts after the pill", s.middleRange().first >= pill.shape.right)
            }
            assertEquals("$w dp", Target.Shortcut(Tool.SETTINGS), s.targets().let { t -> t[t.indexOf(Target.Mic) - 1] }) // the gear stays
            s.bitmap()
        }
    }

    @Test fun theWritingModePillStaysBesideTheGridWhileComposingAndKeepsEveryCandidate() {
        for (w in widths) {
            val s = strip(w)
            s.setModes(modes, LayoutKind.FIDEL)
            s.show(words("ሰላም", "ሰላማ", "ሰለ", "ሰላሳ", "ሰማይ"))
            val slots = s.slots()
            assertEquals("$w dp", listOf(Target.Tools, Target.Mode), s.targets().take(2))
            assertEquals("$w dp", Target.Mic, slots.last().target)
            val pill = slots[1]
            assertTrue("$w dp touch", pill.hit.width() >= 48f * d - 0.5f)
            assertTrue("$w dp: the middle starts after the pill", s.middleRange().first >= pill.shape.right)
            assertEquals("$w dp: nothing dropped", 5, s.targets().count { it is Target.Candidate })
            assertEquals("ሀለመ", pill.label)
            s.bitmap()
        }
    }

    @Test fun theWritingModePillNamesTheModeByScriptAndATapTogglesPhoneticAndFidel() {
        val s = strip(412)
        var chosen: LayoutKind? = null
        s.onModeSelected = { chosen = it }
        s.setModes(modes, LayoutKind.PHONETIC)
        assertEquals(LanguageCatalog.writingModeLabel(LayoutKind.PHONETIC), s.slots()[1].label)
        s.activate(Target.Mode)
        assertEquals(LayoutKind.FIDEL, chosen)
        s.setModes(modes, LayoutKind.FIDEL)
        assertEquals("ሀለመ", s.slots()[1].label)
        s.cycleMode()
        assertEquals(LayoutKind.PHONETIC, chosen)
        // A real touch on the pill does the same.
        chosen = null
        val c = s.slots()[1].hit
        val t0 = android.os.SystemClock.uptimeMillis()
        for (a in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            s.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, t0, a, c.centerX(), c.centerY(), 0))
        }
        assertEquals(LayoutKind.PHONETIC, chosen) // the strip was last told Fidel is active
    }

    @Test fun theWritingModePillIsAnnouncedAndOffersChangeWritingMode() {
        val s = strip(412)
        s.setModes(modes, LayoutKind.PHONETIC)
        val n = s.accessibilityNodeProvider!!.createAccessibilityNodeInfo(s.idOf(Target.Mode))!!
        assertEquals("Writing mode: ${LanguageCatalog.spokenWritingMode(LayoutKind.PHONETIC)}", n.contentDescription.toString())
        assertTrue(n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK && it.label?.toString() == "Change writing mode" })
        assertEquals("android.widget.Button", n.className.toString())
    }

    @Test fun inlineChipsStartAfterTheWritingModePill() {
        for (w in widths) {
            val s = strip(w)
            s.setModes(modes, LayoutKind.PHONETIC)
            s.inlineShown = true
            assertEquals("$w dp", listOf(Target.Tools, Target.Mode, Target.Mic), s.targets())
            assertTrue("$w dp", s.middleRange().first >= s.slots()[1].shape.right)
        }
    }

    @Test fun theBarNeverShowsTheFidelFormsEvenWhileAConsonantIsPending() {
        // The forms are the keyboard's bottom variant row; the bar keeps word suggestions (here Fidel words).
        val s = strip(412)
        s.setModes(modes, LayoutKind.FIDEL)
        s.show(words("ሰላም", "ሰላማ", "ሰለ"))
        assertEquals(3, s.targets().count { it is Target.Candidate })
        assertEquals(setOf("ሰላም", "ሰላማ", "ሰለ"), s.slots().filter { it.target is Target.Candidate }.map { it.label }.toSet())
    }

    @Test fun theWritePillIsTheBrandGradientInEveryTheme() {
        val themes = listOf(ThemeCatalog.classicLight, ThemeCatalog.classicDark) + ThemeCatalog.all.filter { it.id != ThemeCatalog.classicLight.id }.take(4)
        for (theme in themes) {
            val s = strip(412)
            s.theme = theme
            val pill = s.slots().single { it.target == Target.Shortcut(Tool.AI) }.shape
            val bmp = s.bitmap()
            val y = pill.centerY().toInt()
            val left = bmp.getPixel((pill.left + 3f * d).toInt(), y)
            val right = bmp.getPixel((pill.right - 3f * d).toInt(), y)
            assertTrue("${theme.id}: left ${Integer.toHexString(left)}", near(left, CandidateStripView.WRITE_START))
            assertTrue("${theme.id}: right ${Integer.toHexString(right)}", near(right, CandidateStripView.WRITE_END))
        }
    }

    @Test fun inlineAutofillChipsKeepOnlyTheGridAndTheMic() {
        for (w in widths) {
            val s = strip(w)
            s.inlineShown = true
            assertEquals("$w dp", listOf(Target.Tools, Target.Mic), s.targets())
            // The chips' row sits between the grid and the mic (48 dp margins, see KeyboardBar.showInline); the mic's touch
            // target may reach up to 12 dp into it, never further.
            assertEquals(CandidateStripView.LEAD_DP * d, s.middleRange().first, 0.5f)
            val end = w * d - CandidateStripView.LEAD_DP * d
            assertTrue("$w dp", s.middleRange().second <= end + 0.5f && s.middleRange().second >= end - 12f * d - 0.5f)
        }
    }

    @Test fun theToolsStateTalkBackLabels() {
        val s = strip(412)
        assertEquals("Tools", s.name(Target.Tools))
        assertEquals("Write with AI", s.name(Target.Shortcut(Tool.AI)))
        assertEquals("Translate", s.name(Target.Shortcut(Tool.TRANSLATE)))
        assertEquals("Clipboard", s.name(Target.Shortcut(Tool.CLIPBOARD)))
        assertEquals("Emoji", s.name(Target.Shortcut(Tool.EMOJI)))
        assertEquals("Keyboard settings", s.name(Target.Shortcut(Tool.SETTINGS)))
        assertEquals("Voice typing", s.name(Target.Mic))
    }

    // ---------------------------------------------------------------- suggestions state

    @Test fun suggestionsKeepGridAndMicAndPutSpacesWordInTheBoldMiddleSlot() {
        for (w in widths) {
            val toolsState = strip(w)
            val s = strip(w)
            s.show(words("ሰላም", "ሰላማ", "ሰለ"))
            val slots = s.slots()
            assertEquals("$w dp", Target.Tools, slots.first().target)
            assertEquals("$w dp", Target.Mic, slots.last().target)
            // The grid and the mic are where the tools state has them.
            assertEquals("$w dp", toolsState.slots().first().shape.left, slots.first().shape.left, 0.5f)
            assertEquals("$w dp", toolsState.slots().last().shape.left, slots.last().shape.left, 0.5f)
            val cells = slots.filter { it.target is Target.Candidate }.sortedBy { it.shape.left }
            // Left | middle | right: the other two candidates around the composition Space commits.
            assertEquals("$w dp", listOf(1, 0, 2), cells.map { (it.target as Target.Candidate).index })
            assertEquals("$w dp", listOf(false, true, false), cells.map { it.primary })
            assertEquals("$w dp", w * d / 2, cells[1].shape.centerX(), 1f)
            // A third of the room between the grid and the mic each (about 99 dp on a 412 dp bar, less on 360, more on 600).
            for (c in cells) assertTrue("$w dp ${c.shape.width() / d}", c.shape.width() >= 80f * d)
            if (w >= 412) for (c in cells) assertTrue("$w dp ${c.shape.width() / d}", c.shape.width() >= 99f * d)
            s.bitmap() // draws without error
        }
    }

    @Test fun anAutocorrectionOfALatinWordIsTintedAndTheTypedWordIsQuotedAtTheLeft() {
        for (w in widths) {
            val s = strip(w)
            s.show(
                listOf(Suggestion("teh", SuggestionKind.TRANSLITERATION), Suggestion("the", SuggestionKind.CORRECTION), Suggestion("tea", SuggestionKind.COMPLETION)),
                autocorrect = 1,
            )
            val cells = s.slots().filter { it.target is Target.Candidate }.sortedBy { it.shape.left }
            assertEquals("$w dp", listOf("“teh”", "the", "tea"), cells.map { it.label })
            assertEquals("$w dp", listOf(false, true, false), cells.map { it.primary })
            assertEquals("$w dp", listOf(false, true, false), cells.map { it.autocorrect })
            assertEquals("$w dp", s.theme.accentText, s.labelColor(cells[1]))
            assertEquals("$w dp", s.theme.stripText, s.labelColor(cells[0]))
            assertEquals("$w dp", s.theme.stripText, s.labelColor(cells[2]))
            assertNotEquals(s.theme.accentText, s.theme.stripText)
            // The tint is what is drawn: the correction's glyph pixels carry the accent, the others do not.
            val bmp = s.bitmap()
            fun hasColour(c: android.graphics.RectF, colour: Int): Boolean {
                for (x in c.left.toInt() until c.right.toInt()) for (y in c.top.toInt() until c.bottom.toInt()) if (near(bmp.getPixel(x, y), colour, 4)) return true
                return false
            }
            assertTrue("$w dp: accent text drawn", hasColour(cells[1].shape, s.theme.accentText))
            assertFalse("$w dp: no accent in the typed slot", hasColour(cells[0].shape, s.theme.accentText))
        }
    }

    @Test fun theMiddleSlotIsDrawnSemiboldNotTheOthers() {
        val s = strip(412)
        s.show(words("ሰላም", "ሰላማ", "ሰለ"))
        val cells = s.slots().filter { it.target is Target.Candidate }.sortedBy { it.shape.left }
        assertEquals(listOf(false, true, false), cells.map { it.primary })
        // Same word in the middle slot versus a side slot: the semibold one has more ink.
        fun ink(text: String, slot: Int): Int {
            val t = strip(412)
            t.show(if (slot == 1) words(text, "x", "y") else words("x", text, "y"))
            val c = t.slots().filter { it.target is Target.Candidate }.sortedBy { it.shape.left }[slot]
            val bmp = t.bitmap()
            var n = 0
            for (x in c.shape.left.toInt() until c.shape.right.toInt()) for (y in c.shape.top.toInt() until c.shape.bottom.toInt()) {
                if (bmp.getPixel(x, y) != t.theme.stripBg) n++
            }
            return n
        }
        assertTrue("semibold has more ink than regular", ink("MMMM", 1) > ink("MMMM", 0))
    }

    @Test fun suggestionSlotsAnnounceTheWordAndTheMiddleOneSaysItIsInsertedWithSpace() {
        val s = strip(412)
        s.show(words("ሰላም", "ሰላማ", "ሰለ"))
        // U5.7: each reads its place among the slots, left to right; the middle one is what Space inserts.
        assertEquals("Suggestion 2 of 3, ሰላም, will be inserted with space", s.name(Target.Candidate(0)))
        assertEquals("Suggestion 1 of 3, ሰላማ", s.name(Target.Candidate(1)))
        assertEquals("Suggestion 3 of 3, ሰለ", s.name(Target.Candidate(2)))
        assertEquals("Tools", s.name(Target.Tools))
        // An autocorrection says so, and the typed word offers to be kept.
        s.show(listOf(Suggestion("teh", SuggestionKind.TRANSLITERATION), Suggestion("the", SuggestionKind.CORRECTION)), autocorrect = 1)
        assertEquals("Suggestion 2 of 2, the, auto-correction, will be inserted with space", s.name(Target.Candidate(1)))
        assertEquals("Suggestion 1 of 2, Keep what you typed: teh", s.name(Target.Candidate(0)))
    }

    @Test fun everyBarElementHasAContentDescriptionForTalkBack() {
        val s = strip(412)
        s.show(words("ሰላም", "ሰላማ"))
        fun describe(t: Target): String {
            val n: AccessibilityNodeInfo = s.accessibilityNodeProvider!!.createAccessibilityNodeInfo(s.idOf(t))!!
            return (n.contentDescription ?: n.text ?: "").toString()
        }
        s.setModes(modes, LayoutKind.PHONETIC)
        for (state in 0..2) {
            when (state) {
                1 -> s.show(emptyList())
                2 -> { s.panelTitle = "Language & typing"; s.panelAction = "Manage" } // U1.2
            }
            for (sl in s.slots()) assertTrue("state $state ${sl.target}", describe(sl.target).isNotBlank())
        }
    }
}
