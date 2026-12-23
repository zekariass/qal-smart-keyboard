package com.qalsmartkeyboard.ime

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import com.qalsmartkeyboard.ime.CandidateStripView.Target
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiBlock
import com.qalsmartkeyboard.ime.ai.AiLink
import com.qalsmartkeyboard.ime.ai.AiPanel
import com.qalsmartkeyboard.ime.ai.AiQuickAction
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import com.qalsmartkeyboard.ime.ai.AiToolbarController
import com.qalsmartkeyboard.ime.ai.AiToolbarView
import com.qalsmartkeyboard.ime.ai.EditorAiAccess
import com.qalsmartkeyboard.ime.ai.FakeAiActions
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.ToolContext
import com.qalsmartkeyboard.ime.toolbar.ToolEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The one bar above the keys (ADR 0035, 0041, U1.1): its states (idle, composing, tool panel, sensitive field) and its fixed height. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeyboardBarTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()

    private inner class H(text: String = "Hello there.") {
        val actions = FakeAiActions()
        val ed = FakeEditor(text)
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, text.length, text.length) }
        val strip = CandidateStripView(ctx)
        val ai = AiToolbarView(ctx)
        val controller = AiToolbarController(
            actions = actions,
            editor = EditorAiAccess(adapter) { adapter.finishComposition() },
            post = { it() },
            copyToClipboard = {},
            onChanged = { ai.render() },
        )
        val bar = KeyboardBar(ctx, strip, ai)
        val tools = ArrayList<Tool>()

        init {
            ai.controller = controller
            bar.onTool = { tools += it }
            controller.onFieldStarted(InputProfile.DEFAULT, "com.example.chat")
            strip.setModes(listOf(LayoutKind.PHONETIC, LayoutKind.FIDEL, LayoutKind.ABC), LayoutKind.PHONETIC)
            layout()
        }

        /** Measures and lays out the bar at phone width; returns the bar height. */
        fun layout(): Int {
            bar.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
            return bar.measuredHeight
        }

        fun targets() = strip.slots().map { it.target }
    }

    private val barPx get() = (CandidateStripView.HEIGHT_DP * d).toInt()
    private fun cands(vararg s: String) = s.map { Suggestion(it, SuggestionKind.TRANSLITERATION) }

    private fun shortcutTools(h: H) = h.targets().filterIsInstance<Target.Shortcut>().map { it.tool }

    private fun locks(h: H) = h.strip.slots().filter { it.target is Target.Shortcut }.associate { (it.target as Target.Shortcut).tool to it.locked }

    @Test fun idleShowsToolsPillAndPinnedShortcutsOnOneBar() {
        val h = H()
        assertEquals(barPx, h.layout())
        val t = h.targets()
        assertEquals(Target.Tools, t[0])
        assertEquals(Target.Pill, t[1])
        // The Figma bar: Write pill, Translate, Clipboard, Emoji, Settings (Theme is a Tools hub tile).
        assertEquals(listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS), shortcutTools(h))
        assertEquals("no panel above the bar when idle", View.GONE, h.ai.visibility)
        // The strip and, over it, the inline autofill row (ADR 0051), hidden without chips: no AI row (retired, ADR 0041).
        assertEquals(listOf<View>(h.strip, h.bar.inlineRow), (0 until h.bar.childCount).map { h.bar.getChildAt(it) })
        assertEquals(View.GONE, h.bar.inlineRow.visibility)
        assertEquals(0, h.actions.refreshCount) // showing the keyboard never refreshes (D40)
    }

    @Test fun everyIconButtonIsAFullHeightTargetOfAtLeast44dp() {
        val h = H()
        h.strip.micShown = true
        h.layout()
        for (s in h.strip.slots()) {
            assertTrue("${s.target} ${s.hit.width() / d} dp", s.hit.width() >= 44f * d - 0.5f)
            assertEquals("${s.target} height", barPx.toFloat(), s.hit.height(), 1f)
        }
        // The icon buttons are 44 dp wide; the Write pill is 89 x 36 dp.
        val shortcuts = h.strip.slots().filter { it.target is Target.Shortcut && it.target != Target.Shortcut(Tool.AI) }
        for (s in shortcuts) assertEquals("${s.target}", 44f * d, s.shape.width(), 0.5f)
        val write = h.strip.slots().single { it.target == Target.Shortcut(Tool.AI) }
        assertEquals(89f * d, write.shape.width(), 0.5f)
        assertEquals(36f * d, write.shape.height(), 0.5f)
        // The microphone is the last one, flush with the bar's right end; targets never overlap.
        val mic = h.strip.slots().last()
        assertEquals(Target.Mic, mic.target)
        assertEquals(widthPx.toFloat(), mic.hit.right, 0.5f)
        for ((a, b) in h.strip.slots().zipWithNext()) assertTrue("${a.target} / ${b.target}", a.hit.right <= b.hit.left + 0.5f)
    }

    @Test fun buttonsAreSpreadEvenlyAcrossTheWholeBar() {
        fun check(mic: Boolean, widthDp: Int) {
            val h = H()
            h.strip.micShown = mic
            h.strip.setModes(emptyList(), LayoutKind.ABC)
            val w = (widthDp * d).toInt()
            h.bar.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            h.bar.layout(0, 0, w, h.bar.measuredHeight)
            val slots = h.strip.slots()
            val gaps = slots.zipWithNext { a, b -> b.shape.left - a.shape.right }
            assertTrue("mic=$mic width=$widthDp: $gaps", gaps.max() - gaps.min() < 1f)
            assertEquals(4f * d, slots.first().shape.left, 1f)
            assertEquals(w - 4f * d, slots.last().shape.right, 1f)
        }
        for (widthDp in listOf(360, 411, 600, 914)) for (mic in listOf(true, false)) check(mic, widthDp)
    }

    /** Owner request: nothing drops off the bar when it does not fit — the middle scrolls sideways on a drag. */
    @Test fun whenShortcutsDoNotFitTheyScrollSidewaysInsteadOfDropping() {
        val h = H()
        h.strip.micShown = true
        h.strip.setModes(emptyList(), LayoutKind.ABC)
        val narrow = (260 * d).toInt()
        h.bar.measure(View.MeasureSpec.makeMeasureSpec(narrow, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        h.bar.layout(0, 0, narrow, h.bar.measuredHeight)
        // Every tool of the field is a slot (Emoji is gone below 380 dp): Settings is off the right edge at first.
        assertEquals(listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.SETTINGS), shortcutTools(h))
        assertTrue(h.strip.slots().first { it.target == Target.Shortcut(Tool.SETTINGS) }.hit.isEmpty)
        assertTrue(h.strip.slots().first { it.target == Target.Shortcut(Tool.AI) }.hit.width() > 0f)
        // A sideways drag across the middle scrolls them into reach (no tool tap fires).
        fun touch(action: Int, x: Float) = h.strip.onTouchEvent(
            android.view.MotionEvent.obtain(0L, 0L, action, x, (barPx / 2).toFloat(), 0),
        )
        val (midStart, midEnd) = h.strip.middleRange()
        touch(android.view.MotionEvent.ACTION_DOWN, midEnd - 8f)
        touch(android.view.MotionEvent.ACTION_MOVE, midEnd - 60f) // past the slop: the sideways drag starts
        touch(android.view.MotionEvent.ACTION_MOVE, midStart - 200f) // drag far past the end: clamps at the last icon
        assertTrue("a full drag reaches the last icon", h.strip.slots().first { it.target == Target.Shortcut(Tool.SETTINGS) }.hit.width() >= 44f * d - 0.5f)
        val write = h.strip.slots().first { it.target == Target.Shortcut(Tool.AI) }
        assertTrue("the Write pill scrolled partly off", write.hit.width() < write.shape.width())
        touch(android.view.MotionEvent.ACTION_UP, midStart - 200f)
        assertTrue(h.tools.isEmpty())
    }

    /** The settings gear stays a bar shortcut at every width, within reach without a drag from 320 dp (the mode pill gives way first). */
    @Test fun theSettingsGearStaysOnTheBarAtEveryWidth() {
        for (dp in listOf(320, 360, 384, 411, 600)) {
            val h = H()
            h.strip.micShown = true
            val w = (dp * d).toInt()
            h.bar.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            h.bar.layout(0, 0, w, h.bar.measuredHeight)
            assertTrue("$dp dp: ${shortcutTools(h)}", Tool.SETTINGS in shortcutTools(h))
            assertEquals("$dp dp", listOf(Tool.AI, Tool.TRANSLATE), shortcutTools(h).take(2))
            // Every shortcut is whole and within reach (no drag), the targets at least 44 dp wide.
            for (s in h.strip.slots().filter { it.target is Target.Shortcut }) {
                assertTrue("$dp dp ${s.target}", s.hit.width() >= 44 * d - 0.5f)
                assertTrue("$dp dp ${s.target} whole", s.hit.width() >= s.shape.width() - 0.5f)
            }
        }
    }

    @Test fun withoutAPillTheShortcutsFollowTheToolsButton() {
        val h = H()
        h.strip.setModes(emptyList(), LayoutKind.ENGLISH)
        h.layout()
        assertEquals(Target.Tools, h.targets().first())
        assertEquals(listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS), shortcutTools(h))
    }

    @Test fun theAiShortcutGoesToTheToolsControllerAndSendsNothing() {
        // ADR 0041: the service routes it (ToolsController.activate) to the AI tools grid in place of the keys.
        val h = H()
        h.strip.activate(Target.Shortcut(Tool.AI))
        assertEquals(listOf(Tool.AI), h.tools)
        assertEquals(barPx, h.layout())
        assertTrue(h.actions.submitted.isEmpty())
        assertFalse(h.ed.calls.any { it == "getTextBeforeCursor" || it == "getSelectedText" })
        assertEquals(View.GONE, h.ai.visibility)
    }

    @Test fun theTranslateShortcutGoesToTheService() {
        // ADR 0037: the bar routes the shortcut to the service (ToolHost.openTranslate), which opens the translate panel.
        val h = H()
        h.strip.activate(Target.Shortcut(Tool.TRANSLATE))
        assertEquals(listOf(Tool.TRANSLATE), h.tools)
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun composingKeepsTheGridAndMicAndFillsTheMiddleWithSuggestions() {
        val h = H()
        h.strip.micShown = true
        h.strip.show(cands("ሰላም", "ሰላማ"))
        assertEquals(barPx, h.layout())
        // The grid stays at the left and the microphone at the right; between them the candidates, Space's word in the middle.
        assertEquals(listOf(Target.Tools, Target.Candidate(1), Target.Candidate(0), Target.Mic), h.targets())
        // The grid opens the tools hub while composing (there is no back chevron any more).
        val opened = ArrayList<String>()
        h.strip.onTools = { opened += "tools" }
        h.strip.activate(Target.Tools)
        assertEquals(listOf("tools"), opened)
        // Typing on (a new list) keeps the suggestions; the word done brings the shortcuts back.
        h.strip.show(cands("ሰላም", "ሰላማ", "ሰለ"))
        assertEquals(listOf(Target.Tools, Target.Candidate(1), Target.Candidate(0), Target.Candidate(2), Target.Mic), h.targets())
        h.strip.show(emptyList())
        h.layout()
        assertEquals(listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD), shortcutTools(h).take(3))
    }

    @Test fun thePillCyclesPhoneticFidelEnglishPhonetic() {
        // Owner request: the mode pill is a toggle, not a dropdown — each tap moves to the next mode and
        // the middle keeps its shortcuts (no option buttons appear).
        val h = H()
        val picked = ArrayList<LayoutKind>()
        h.strip.onModeSelected = { picked += it }
        val modes = listOf(LayoutKind.PHONETIC, LayoutKind.FIDEL, LayoutKind.ABC)
        h.strip.activate(Target.Pill)
        h.strip.setModes(modes, LayoutKind.FIDEL)
        h.strip.activate(Target.Pill)
        h.strip.setModes(modes, LayoutKind.ABC)
        h.strip.activate(Target.Pill)
        assertEquals(listOf(LayoutKind.FIDEL, LayoutKind.ABC, LayoutKind.PHONETIC), picked)
        assertEquals(listOf(Tool.AI, Tool.TRANSLATE), shortcutTools(h).take(2)) // no chooser in the middle
        // The tools panel's Writing mode tile cycles the same way.
        h.strip.setModes(modes, LayoutKind.PHONETIC)
        h.strip.cycleMode()
        assertEquals(LayoutKind.FIDEL, picked.last())
    }

    @Test fun anOpenToolPanelLeavesOnlyBackAndTitle() {
        val h = H()
        h.strip.micShown = true
        h.strip.panelTitle = "AI tools"
        assertEquals(barPx, h.layout())
        assertEquals(listOf(Target.Tools, Target.Title), h.targets())
        assertEquals("AI tools", h.strip.slots()[1].label)
        h.strip.panelTitle = null
        h.layout()
        assertEquals(Target.Mic, h.targets().last())
    }

    @Test fun sensitiveFieldsShowNoAiNoCandidatesNoClipboardOrEmoji() {
        val h = H()
        val password = InputProfile.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE, false, 0)
        h.bar.fieldContext = { ToolContext(password) }
        h.controller.onFieldStarted(password, "com.example.bank")
        h.strip.setModes(emptyList(), LayoutKind.ABC) // the controller offers no writing modes there
        h.strip.show(emptyList())
        assertEquals(barPx, h.layout())
        assertEquals(listOf(Target.Tools, Target.Shortcut(Tool.PASSWORD_MANAGER), Target.Shortcut(Tool.SETTINGS)), h.targets())
        assertFalse(h.bar.toolContext().aiReady)
        assertEquals(View.GONE, h.ai.visibility)
        // Even a stray quick action cannot run here.
        h.controller.run(AiQuickAction.GRAMMAR)
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun everySensitiveKindHidesTheAiShortcuts() {
        val kinds = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_CLASS_DATETIME,
            InputType.TYPE_NULL,
        )
        for (t in kinds) {
            val h = H()
            val p = InputProfile.from(t, 0, false, 0)
            h.bar.fieldContext = { ToolContext(p) }
            h.controller.onFieldStarted(p, "x")
            h.layout()
            assertFalse("inputType $t", h.bar.toolContext().aiReady)
            assertTrue("inputType $t", shortcutTools(h).none { it == Tool.TRANSLATE || it == Tool.AI })
        }
        val h = H()
        val incognito = InputProfile.from(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, false, 0)
        h.bar.fieldContext = { ToolContext(incognito) }
        h.controller.onFieldStarted(incognito, "x")
        h.layout()
        assertTrue("incognito: no AI", shortcutTools(h).none { it == Tool.TRANSLATE || it == Tool.AI })
        assertFalse("incognito: no clipboard", shortcutTools(h).contains(Tool.CLIPBOARD))
    }

    @Test fun aSignedOutPlanStateLocksTheAiShortcutsButNotTheOthers() {
        val h = H()
        h.actions.availability = AiAvailability(block = AiBlock.SIGNED_OUT)
        h.ai.render()
        h.layout()
        val locked = locks(h)
        assertEquals(true, locked[Tool.TRANSLATE])
        assertEquals(true, locked[Tool.AI])
        assertEquals(false, locked[Tool.CLIPBOARD])
        assertTrue(h.bar.toolContext().aiBlocked)
    }

    @Test fun aPlanWithoutAnyAiLocksTheAiEntryOnly() {
        val h = H()
        h.actions.availability = AiAvailability(entitled = setOf(AiTaskKind.TRANSLATE))
        h.ai.render()
        h.layout()
        assertEquals(false, locks(h)[Tool.TRANSLATE])
        assertEquals(false, locks(h)[Tool.AI]) // translation is one of the AI tools: the entry still offers it
        h.actions.availability = AiAvailability(entitled = emptySet())
        h.ai.render()
        h.layout()
        assertEquals(true, locks(h)[Tool.AI])
        assertTrue(h.bar.toolContext().aiLocked)
    }

    @Test fun aQuickActionWhileSignedOutShowsTheSignInPanelAboveTheBar() {
        val h = H()
        h.actions.availability = AiAvailability(block = AiBlock.SIGNED_OUT)
        h.controller.run(AiQuickAction.GRAMMAR)
        assertTrue(h.controller.panel is AiPanel.Failed)
        assertEquals(View.VISIBLE, h.ai.visibility)
        assertTrue(h.actions.submitted.isEmpty())
        assertEquals(barPx, h.layout())
        assertEquals(AiLink.SIGN_IN, (h.controller.panel as AiPanel.Failed).failure.link)
    }

    @Test fun theBarKeepsOneHeightAcrossEveryState() {
        val h = H()
        val heights = ArrayList<Int>()
        heights += h.layout()
        h.strip.show(cands("ሰላም")); heights += h.layout()
        h.strip.show(emptyList()); heights += h.layout()
        h.strip.activate(Target.Pill); heights += h.layout()
        h.strip.micShown = true; heights += h.layout()
        h.strip.panelTitle = "Tools"; heights += h.layout()
        h.strip.panelTitle = null
        h.strip.setModes(emptyList(), LayoutKind.ENGLISH); heights += h.layout()
        h.controller.onFieldStarted(InputProfile.from(InputType.TYPE_CLASS_NUMBER, 0, false, 0), null); heights += h.layout()
        assertEquals(listOf(barPx), heights.distinct())
    }

    @Test fun beforeTheAiIsAttachedThereAreNoAiShortcuts() {
        val strip = CandidateStripView(ctx)
        val ai = AiToolbarView(ctx)
        KeyboardBar(ctx, strip, ai)
        strip.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        strip.layout(0, 0, strip.measuredWidth, strip.measuredHeight)
        val tools = strip.slots().mapNotNull { (it.target as? Target.Shortcut)?.tool }
        assertEquals(listOf(Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS), tools)
    }
}
