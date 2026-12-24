package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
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
 * AI), and in every step no action of its fixed header or footer is squeezed or cut off by that height; the compact
 * typing strips are exactly the bar's height. A portrait phone here, a phone held sideways in [AiKeyAreaLandscapeTest]
 * (the shortest key area); the whole stack in the service is measured in `AiFieldSessionServiceTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class AiKeyAreaTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).roundToInt()
    private val width get() = ctx.resources.displayMetrics.widthPixels
    private val config get() = ctx.resources.configuration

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
        // As the service does (U5.4): a phone held sideways leaves out the number row.
        c.compactHeight = { KeyboardMetrics.isShortLandscape(config.screenWidthDp, config.screenHeightDp) }
        c.startField(InputProfile.DEFAULT)
        val k = KeyboardSurface(ctx).also { it.controller = c }
        measure(k)
        k.preferredHeightPx()
    }

    /** Content that scrolls may lie outside the panel; everything else is fixed and must fit. */
    private fun scrolls(v: View) = v is ScrollView || v is HorizontalScrollView || v is AbsListView ||
        v.javaClass.name.let { "RecyclerView" in it || "NestedScrollView" in it }

    /**
     * The panel is forced to the key area's height, so checking that height alone proves nothing: here every control of
     * the fixed parts (header and footer: back, keyboard, Cancel, Retry, Insert ...) is laid out whole inside [root] and
     * at least at its own minimum height (48 dp for the footer's buttons), i.e. not squeezed by a vertical layout that ran
     * out of room. Controls inside the scrolling body are reachable by scrolling and are not checked.
     */
    private fun assertNoControlCut(step: String, root: View, hasFixedControls: Boolean = true) {
        val bad = ArrayList<String>()
        var checked = 0
        fun walk(v: View, top: Int, left: Int) {
            if (v.visibility != View.VISIBLE || scrolls(v)) return
            if (v !== root && v.isClickable) {
                checked++
                val name = (v.contentDescription ?: (v as? TextView)?.text ?: v.javaClass.simpleName).toString()
                if (v.height <= 0 || v.height < v.minimumHeight) bad += "'$name' squeezed to ${(v.height / d).roundToInt()} dp"
                if (top < 0 || top + v.height > root.height) bad += "'$name' cut: ${top}..${top + v.height} of ${root.height} px"
                if (left < 0 || left + v.width > root.width) bad += "'$name' wider than the panel"
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) {
                val c = v.getChildAt(i)
                walk(c, top + c.top - v.scrollY, left + c.left - v.scrollX)
            }
        }
        walk(root, 0, 0)
        if (hasFixedControls) assertTrue("$step: the fixed parts have controls", checked > 0)
        assertTrue("$step (key area ${(keyArea / d).roundToInt()} dp): $bad", bad.isEmpty())
    }

    /** Exactly the key area tall, and nothing fixed is cut. */
    private fun assertFits(step: String, v: View, hasFixedControls: Boolean = true) {
        assertEquals(step, keyArea, v.measuredHeight)
        assertNoControlCut(step, v, hasFixedControls)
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
        assertFits("tools grid", grid, hasFixedControls = false) // all tiles scroll; its title is in the bar
    }

    @Test fun assistIsExactlyTheKeyAreaInEveryStep() {
        val panel = AiPanelView(ctx)
        val (ws, actions) = workspace(panel)
        ws.openAssist(AiAssistAction.REPLY)
        measure(panel)
        assertFits("compose", panel)
        ws.assist.source.set("Are you coming tonight? ".repeat(30))
        ws.assist.run()
        measure(panel)
        assertFits("working", panel)
        actions.answer(0, FakeAiActions.ok("A long answer. ".repeat(80)))
        measure(panel)
        assertFits("a long result", panel)
        ws.assist.backToEdit()
        ws.assist.run()
        actions.answer(1, FakeAiActions.fail(AiFailure.Timeout))
        measure(panel)
        assertFits("an error", panel)
    }

    @Test fun emailIsExactlyTheKeyAreaInEveryStep() {
        val panel = AiPanelView(ctx)
        val (ws, actions) = workspace(panel)
        ws.openEmail()
        measure(panel)
        assertFits("compose", panel)
        ws.email.instructions.set("Ask the landlord to fix the heater. ".repeat(20))
        ws.email.generate()
        measure(panel)
        assertFits("working", panel)
        actions.answer(0, FakeAiActions.ok("Subject: Heater\n\nDear landlord,\n" + "Please fix it. ".repeat(60)))
        measure(panel)
        assertFits("result", panel)
    }

    @Test fun theChatIsExactlyTheKeyAreaWithALongConversation() {
        val chat = ChatPanelView(ctx)
        val (ws, actions) = workspace(chat = chat)
        ws.openChat()
        measure(chat)
        assertFits("empty", chat)
        repeat(3) { i ->
            ws.chat.input.set("Question number $i ".repeat(8))
            ws.chat.send()
            actions.answer(i, FakeAiActions.ok("An answer. ".repeat(60)))
        }
        measure(chat)
        assertFits("a long conversation scrolls", chat)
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
        assertFits("working", view)
        actions.answer(0, FakeAiActions.ok("A long rewrite. ".repeat(100)))
        measure(view)
        assertFits("a long review", view)
        c.retry()
        actions.answer(1, FakeAiActions.fail(AiFailure.Timeout))
        measure(view)
        assertFits("an error", view)
    }

    @Test fun theCompactStripsAreExactlyTheBarHeight() {
        // The real bar, measured (40 dp on a phone held sideways, 48 dp otherwise), not a constant.
        val barView = CandidateStripView(ctx)
        measure(barView)
        val bar = barView.measuredHeight
        assertEquals(dp(KeyboardMetrics.barHeightDp(config.screenWidthDp, config.screenHeightDp)), bar)
        val field = AiFieldBar(ctx)
        measure(field)
        assertEquals(bar, field.measuredHeight)
        val translate = TranslateFieldBar(ctx)
        measure(translate)
        assertEquals(bar, translate.measuredHeight)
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
