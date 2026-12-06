package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.view.View
import com.qalsmartkeyboard.ime.CandidateStripView
import com.qalsmartkeyboard.ime.ComposerUpdate
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.KeyboardController
import com.qalsmartkeyboard.ime.KeyboardMetrics
import com.qalsmartkeyboard.ime.KeyboardSurface
import com.qalsmartkeyboard.ime.TextSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * ADR 0052: every AI surface sits in the key area at exactly the keys' height (the keyboard is never taller because of
 * AI), at 360 dp and with the largest font; the compact typing strips are exactly the bar's height; and the whole stack
 * (bar + strip + keys) is never taller than the normal typing keyboard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiKeyAreaTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).roundToInt()
    private val width = dp(360f)

    private class Sink : TextSink {
        override fun apply(update: ComposerUpdate) {}
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private fun measure(v: View, w: Int = width) {
        v.visibility = View.VISIBLE
        v.forceLayout()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
    }

    private val keyArea: Int by lazy {
        val c = KeyboardController(Sink()) {}
        c.startField(InputProfile.DEFAULT)
        val k = KeyboardSurface(ctx).also { it.controller = c }
        measure(k)
        k.preferredHeightPx()
    }

    private fun workspace(panel: AiPanelView? = null, chat: ChatPanelView? = null): Pair<AiWorkspace, FakeAiActions> {
        val actions = FakeAiActions()
        lateinit var ws: AiWorkspace
        ws = AiWorkspace(
            actions, FakeAiEditor("a text to work on", "field text"), FakeClipboard(ClipAvailability.NONE, null), AiLanguagePrefs.InMemory(),
            post = { it() }, keyboardLanguage = { "en" }, translateDefault = { "en" },
            onChanged = { panel?.render(); chat?.render() },
        )
        panel?.let { it.workspace = ws; it.heightProvider = { keyArea } }
        chat?.let { it.controller = ws.chat; it.heightProvider = { keyArea } }
        return ws to actions
    }

    @Test fun theKeyAreaIsTheTypingKeyboardsHeight() {
        assertTrue(keyArea > dp(150f))
    }

    @Test fun theToolsGridIsExactlyTheKeyArea() {
        val grid = AiToolsPanelView(ctx).also {
            it.heightProvider = { keyArea }
            it.tiles = { AiToolSet.tiles(AiAvailability(), live = setOf(AiTool.TRANSLATE)) }
            it.render()
        }
        measure(grid)
        assertEquals(keyArea, grid.measuredHeight)
    }

    @Test fun assistIsExactlyTheKeyAreaInEveryStep() {
        val panel = AiPanelView(ctx)
        val (ws, actions) = workspace(panel)
        ws.openAssist(AiAssistAction.REPLY)
        measure(panel)
        assertEquals("compose", keyArea, panel.measuredHeight)
        ws.assist.source.set("Are you coming tonight? ".repeat(30))
        ws.assist.run()
        measure(panel)
        assertEquals("working", keyArea, panel.measuredHeight)
        actions.answer(0, FakeAiActions.ok("A long answer. ".repeat(80)))
        measure(panel)
        assertEquals("a long result", keyArea, panel.measuredHeight)
        ws.assist.backToEdit()
        ws.assist.run()
        actions.answer(1, FakeAiActions.fail(AiFailure.Timeout))
        measure(panel)
        assertEquals("an error", keyArea, panel.measuredHeight)
    }

    @Test fun emailIsExactlyTheKeyAreaInEveryStep() {
        val panel = AiPanelView(ctx)
        val (ws, actions) = workspace(panel)
        ws.openEmail()
        measure(panel)
        assertEquals("compose", keyArea, panel.measuredHeight)
        ws.email.instructions.set("Ask the landlord to fix the heater. ".repeat(20))
        ws.email.generate()
        measure(panel)
        assertEquals("working", keyArea, panel.measuredHeight)
        actions.answer(0, FakeAiActions.ok("Subject: Heater\n\nDear landlord,\n" + "Please fix it. ".repeat(60)))
        measure(panel)
        assertEquals("result", keyArea, panel.measuredHeight)
    }

    @Test fun theChatIsExactlyTheKeyAreaWithALongConversation() {
        val chat = ChatPanelView(ctx)
        val (ws, actions) = workspace(chat = chat)
        ws.openChat()
        measure(chat)
        assertEquals("empty", keyArea, chat.measuredHeight)
        repeat(3) { i ->
            ws.chat.input.set("Question number $i ".repeat(8))
            ws.chat.send()
            actions.answer(i, FakeAiActions.ok("An answer. ".repeat(60)))
        }
        measure(chat)
        assertEquals("a long conversation scrolls", keyArea, chat.measuredHeight)
    }

    @Test fun theQuickActionCardIsExactlyTheKeyArea() {
        val actions = FakeAiActions()
        val ed = FakeEditor("Hello. How are you")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, ed.text.length, ed.text.length) }
        val view = AiToolbarView(ctx)
        val c = AiToolbarController(actions, EditorAiAccess(adapter) {}, { it() }, {}, onChanged = { view.render() })
        view.controller = c
        view.heightProvider = { keyArea }
        c.onFieldStarted(InputProfile.DEFAULT, "x")
        c.onToolbarOpened()
        c.run(AiQuickAction.REWRITE)
        measure(view)
        assertEquals("working", keyArea, view.measuredHeight)
        actions.answer(0, FakeAiActions.ok("A long rewrite. ".repeat(100)))
        measure(view)
        assertEquals("a long review", keyArea, view.measuredHeight)
        c.retry()
        actions.answer(1, FakeAiActions.fail(AiFailure.Timeout))
        measure(view)
        assertEquals("an error", keyArea, view.measuredHeight)
    }

    @Test fun theCompactStripsAreExactlyTheBarHeight() {
        val bar = dp(KeyboardMetrics.barHeightDp(ctx.resources.configuration.screenWidthDp, ctx.resources.configuration.screenHeightDp))
        assertEquals(dp(CandidateStripView.HEIGHT_DP), bar)
        val field = AiFieldBar(ctx)
        measure(field)
        assertEquals(bar, field.measuredHeight)
        val translate = TranslateFieldBar(ctx)
        measure(translate)
        assertEquals(bar, translate.measuredHeight)
    }

    @Test fun barStripAndKeysNeverExceedTheTypingKeyboardPlusTheBar() {
        // Typing into an AI field: strip (bar height) + keys. A normal keyboard: bar + keys. The same height.
        val bar = dp(CandidateStripView.HEIGHT_DP)
        val field = AiFieldBar(ctx)
        measure(field)
        assertTrue(field.measuredHeight + keyArea <= bar + keyArea)
    }

    @Test fun theGridAndTheTasksAreOneHeightSoMovingBetweenThemNeverResizes() {
        val panel = AiPanelView(ctx)
        val chat = ChatPanelView(ctx)
        val (ws, _) = workspace(panel, chat)
        val grid = AiToolsPanelView(ctx).also { it.heightProvider = { keyArea }; it.tiles = { AiToolSet.tiles(AiAvailability()) }; it.render() }
        val heights = ArrayList<Int>()
        measure(grid); heights += grid.measuredHeight
        ws.openAssist(); measure(panel); heights += panel.measuredHeight
        ws.openEmail(); measure(panel); heights += panel.measuredHeight
        ws.openChat(); measure(chat); heights += chat.measuredHeight
        assertEquals(setOf(keyArea), heights.toSet())
        assertFalse(heights.isEmpty())
    }
}
