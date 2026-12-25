package com.qalsmartkeyboard.ime

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import com.qalsmartkeyboard.ime.CandidateStripView.Target
import com.qalsmartkeyboard.ime.ai.AiToolbarController
import com.qalsmartkeyboard.ime.ai.AiToolbarView
import com.qalsmartkeyboard.ime.ai.EditorAiAccess
import com.qalsmartkeyboard.ime.ai.FakeAiActions
import com.qalsmartkeyboard.ime.toolbar.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TalkBack: the drawn bar (tools button, pill, shortcuts including the "AI" mark, DRAFT tag, candidates, chooser options,
 * mic) and the keys are virtual accessibility nodes with a label, a role and working click actions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class BarAccessibilityTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()

    private inner class H {
        val actions = FakeAiActions()
        val ed = FakeEditor("Hello there.")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, 12, 12) }
        val strip = CandidateStripView(ctx)
        val ai = AiToolbarView(ctx)
        val controller = AiToolbarController(actions, EditorAiAccess(adapter) { adapter.finishComposition() }, { it() }, {}, onChanged = { ai.render() })
        val bar = KeyboardBar(ctx, strip, ai)
        val events = ArrayList<String>()

        init {
            ai.controller = controller
            controller.onFieldStarted(InputProfile.DEFAULT, "com.example.chat")
            strip.onSelect = { events += "select $it" }
            strip.onLongSelect = { events += "add $it" }
            strip.onPanelAction = { events += "action" }
            strip.onTools = { events += "tools" }
            val open = bar.onTool
            bar.onTool = { events += "tool $it"; open(it) }
            layout()
        }

        fun layout() {
            bar.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
        }

        val provider: AccessibilityNodeProvider get() = strip.accessibilityNodeProvider!!
        fun node(t: Target): AccessibilityNodeInfo = provider.createAccessibilityNodeInfo(strip.idOf(t))!!
        fun click(t: Target) = provider.performAction(strip.idOf(t), AccessibilityNodeInfo.ACTION_CLICK, null)
    }

    private fun AccessibilityNodeInfo.hasAction(id: Int) = actionList.any { it.id == id }
    private fun AccessibilityNodeInfo.actionLabel(id: Int) = actionList.firstOrNull { it.id == id }?.label?.toString()
    private val button = "android.widget.Button"

    @Test fun theHostListsOneNodePerElement() {
        val h = H()
        val host = h.provider.createAccessibilityNodeInfo(View.NO_ID)!!
        assertEquals(h.strip.slots().size, host.childCount)
        // Tools button and the shortcuts that fit at 411 dp without a mic: the whole Figma bar (no writing-mode pill since U1.2).
        assertEquals(
            listOf(Target.Tools) + listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS).map { Target.Shortcut(it) },
            h.strip.slots().map { it.target },
        )
    }

    @Test fun aPanelActionIsAButtonAfterTheHeading() {
        // U1.2: the language sheet's "Manage" sits at the bar's right end, after the back button and the title.
        val h = H()
        h.strip.panelTitle = "Language & typing"
        h.strip.panelAction = "Manage"
        h.layout()
        assertEquals(listOf(Target.Tools, Target.Title, Target.Action), h.strip.slots().map { it.target })
        val n = h.node(Target.Action)
        assertEquals(button, n.className)
        assertEquals("Manage", n.contentDescription.toString())
        assertTrue(n.isClickable)
        val r = android.graphics.Rect()
        n.getBoundsInParent(r)
        assertTrue("48 dp target", r.width() >= (48 * ctx.resources.displayMetrics.density).toInt() && r.height() >= (44 * ctx.resources.displayMetrics.density).toInt())
        assertTrue(h.click(Target.Action))
        assertEquals(listOf("action"), h.events)
        // The title ends before the action.
        assertTrue(h.strip.slots().first { it.target == Target.Title }.hit.right <= h.strip.slots().first { it.target == Target.Action }.hit.left)
    }

    @Test fun theWritePillIsAButtonNamedWriteWithAiThatOpensTheGrid() {
        // ADR 0041: the shortcut is the Write pill; TalkBack reads "Write with AI".
        val h = H()
        val n = h.node(Target.Shortcut(Tool.AI))
        assertEquals(button, n.className)
        assertEquals("Write with AI", n.contentDescription.toString())
        assertTrue(n.hasAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertFalse(n.isSelected)
        assertTrue(h.click(Target.Shortcut(Tool.AI)))
        assertEquals(listOf("tool AI"), h.events)
        assertTrue(h.actions.submitted.isEmpty())
        // Active while an AI panel or the result panel is open: selected for TalkBack.
        h.strip.setActiveTools(setOf(Tool.AI))
        h.layout()
        assertTrue(h.node(Target.Shortcut(Tool.AI)).isSelected)
    }

    @Test fun candidatesAreButtonsWithTheirTextAndAnAddToDictionaryLongClick() {
        val h = H()
        h.strip.show(listOf(Suggestion("ሰላም", SuggestionKind.TRANSLITERATION), Suggestion("ሰላማ", SuggestionKind.COMPLETION)))
        h.layout()
        // While composing the grid keeps the left end: still the named Tools button.
        val tools = h.node(Target.Tools)
        assertEquals(button, tools.className)
        assertEquals("Tools", tools.contentDescription.toString())
        // The middle slot is the word Space inserts, and says so; the others announce the word.
        val c0 = h.node(Target.Candidate(0))
        assertEquals(button, c0.className)
        assertEquals("ሰላም", c0.text.toString())
        assertEquals("Suggestion 2 of 2, ሰላም, will be inserted with space", c0.contentDescription.toString())
        assertTrue(c0.hasAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertEquals("Add to your dictionary", c0.actionLabel(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        assertEquals("Suggestion 1 of 2, ሰላማ", h.node(Target.Candidate(1)).contentDescription.toString())
        assertTrue(h.provider.performAction(h.strip.idOf(Target.Candidate(1)), AccessibilityNodeInfo.ACTION_CLICK, null))
        assertTrue(h.provider.performAction(h.strip.idOf(Target.Candidate(0)), AccessibilityNodeInfo.ACTION_LONG_CLICK, null))
        assertEquals(listOf("select 1", "add 0"), h.events)
        // The grid's accessibility click opens the tools hub.
        assertTrue(h.click(Target.Tools))
        assertEquals("tools", h.events.last())
    }

    @Test fun toolsButtonAndShortcutsAreNamedButtons() {
        val h = H()
        val tools = h.node(Target.Tools)
        assertEquals(button, tools.className)
        assertEquals("Tools", tools.contentDescription.toString())
        assertTrue(h.click(Target.Tools))
        val settings = h.node(Target.Shortcut(Tool.SETTINGS))
        assertEquals(button, settings.className)
        assertEquals("Keyboard settings", settings.contentDescription.toString())
        assertTrue(h.click(Target.Shortcut(Tool.SETTINGS)))
        assertEquals("Translate", h.node(Target.Shortcut(Tool.TRANSLATE)).contentDescription.toString())
        assertEquals("Clipboard", h.node(Target.Shortcut(Tool.CLIPBOARD)).contentDescription.toString())
        assertEquals(listOf("tools", "tool SETTINGS"), h.events)
    }

    @Test fun theTranslateShortcutIsSelectedWhileTranslateModeIsOn() {
        // ADR 0037: the active state (accent circle) tells TalkBack the shortcut's mode is on.
        val h = H()
        assertFalse(h.node(Target.Shortcut(Tool.TRANSLATE)).isSelected)
        h.strip.setActiveTools(setOf(Tool.TRANSLATE))
        h.layout()
        assertTrue(h.node(Target.Shortcut(Tool.TRANSLATE)).isSelected)
    }

    @Test fun lockedShortcutsSayTheyAreLocked() {
        val h = H()
        h.actions.availability = com.qalsmartkeyboard.ime.ai.AiAvailability(block = com.qalsmartkeyboard.ime.ai.AiBlock.SIGNED_OUT)
        h.ai.render()
        h.layout()
        assertEquals("Translate, locked", h.node(Target.Shortcut(Tool.TRANSLATE)).contentDescription.toString())
        assertEquals("Write with AI, locked", h.node(Target.Shortcut(Tool.AI)).contentDescription.toString())
        assertEquals("Clipboard", h.node(Target.Shortcut(Tool.CLIPBOARD)).contentDescription.toString())
    }

    @Test fun anOpenToolPanelLeavesABackButtonAndAHeading() {
        val h = H()
        h.strip.panelTitle = "Tools"
        h.layout()
        assertEquals(listOf(Target.Tools, Target.Title), h.strip.slots().map { it.target })
        assertEquals("Back to keyboard", h.node(Target.Tools).contentDescription.toString())
        val title = h.node(Target.Title)
        assertEquals("Tools", title.text.toString())
        assertTrue(title.isHeading)
        assertFalse(title.isClickable)
        assertTrue(h.click(Target.Tools))
        assertEquals(listOf("tools"), h.events)
    }

    @Test fun micIsAButtonNamedForItsState() {
        val h = H()
        h.strip.micShown = true
        h.layout()
        assertEquals(Target.Mic, h.strip.slots().last().target)
        assertEquals("Voice typing", h.node(Target.Mic).contentDescription.toString())
        h.strip.micActive = true
        assertEquals("Stop voice typing and insert the text", h.node(Target.Mic).contentDescription.toString())
    }

    @Test fun nodeBoundsMatchTheTouchTargets() {
        val h = H()
        for (s in h.strip.slots()) {
            val r = android.graphics.Rect()
            h.node(s.target).getBoundsInParent(r)
            assertEquals("${s.target}", s.hit.left.toInt(), r.left)
            assertTrue("${s.target}", r.width() > 0 && r.height() > 0)
        }
    }

    // ---------------------------------------------------------------- keys

    private class Sink : TextSink {
        val out = StringBuilder()
        override fun apply(update: ComposerUpdate) {
            repeat(update.deleteBefore) { if (out.isNotEmpty()) out.setLength(out.length - 1) }
            out.append(update.commit)
        }
        override fun sendEnterKey() { out.append('\n') }
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    @Test fun keysAreButtonNodesThatTypeOnAccessibilityClick() {
        val sink = Sink()
        val surface = KeyboardSurface(ctx)
        val controller = KeyboardController(sink) { surface.onLayoutChanged() }
        surface.controller = controller
        surface.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        surface.layout(0, 0, surface.measuredWidth, surface.measuredHeight)
        val provider = surface.accessibilityNodeProvider!!
        val host = provider.createAccessibilityNodeInfo(View.NO_ID)!!
        assertTrue("one node per key", host.childCount > 20)
        val nodes = (0 until 80).mapNotNull { id -> provider.createAccessibilityNodeInfo(id)?.let { id to it } }
            .filter { !it.second.contentDescription.isNullOrEmpty() }
        assertEquals(host.childCount, nodes.size)
        val (qId, q) = nodes.first { it.second.contentDescription.toString() == "q" }
        assertEquals(button, q.className)
        assertTrue(q.hasAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertTrue(provider.performAction(qId, AccessibilityNodeInfo.ACTION_CLICK, null))
        val (spaceId, _) = nodes.first { it.second.contentDescription.toString().startsWith("Space") }
        assertTrue(provider.performAction(spaceId, AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals("q ", sink.out.toString())
        val delete = nodes.first { it.second.contentDescription.toString() == "Delete" }
        assertEquals(button, delete.second.className)
        // U1.2: the globe's long press opens the language & typing sheet; TalkBack users get it as a named action.
        var sheets = 0
        controller.onLanguageSheet = { sheets++ }
        nodes.firstOrNull { it.second.contentDescription.toString() == "Switch language" }?.let { (globeId, globe) ->
            assertEquals("Language and typing", globe.actionLabel(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            assertTrue(provider.performAction(globeId, AccessibilityNodeInfo.ACTION_LONG_CLICK, null))
            assertEquals(1, sheets)
        }
        assertTrue(nodes.any { it.second.contentDescription.toString() == "Enter" })
    }
}
