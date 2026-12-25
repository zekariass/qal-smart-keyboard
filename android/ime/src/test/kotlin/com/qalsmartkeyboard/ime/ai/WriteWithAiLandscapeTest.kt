package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.view.View
import com.qalsmartkeyboard.ime.ComposerUpdate
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.KeyboardController
import com.qalsmartkeyboard.ime.KeyboardMetrics
import com.qalsmartkeyboard.ime.KeyboardSurface
import com.qalsmartkeyboard.ime.TextSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * Finding #6: on a phone held sideways (360 dp tall) the quick actions' panel is only the short key area tall. The state's
 * actions sit in a fixed footer and the body scrolls, so Cancel, Retry and Close are always fully on screen at 48 dp.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w780dp-h360dp-land-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WriteWithAiLandscapeTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    private class Sink : TextSink {
        override fun apply(update: ComposerUpdate) {}
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private val width get() = ctx.resources.displayMetrics.widthPixels

    /** The key area's height on this screen, as the service gives the panel (ADR 0052). */
    private fun keyArea(): Int {
        val c = KeyboardController(Sink()) {}
        // As the service does (U5.4): a phone held sideways leaves out the number row, so four rows of 38 dp keys.
        c.compactHeight = { KeyboardMetrics.isShortLandscape(ctx.resources.configuration.screenWidthDp, ctx.resources.configuration.screenHeightDp) }
        c.startField(InputProfile.DEFAULT)
        val k = KeyboardSurface(ctx).also { it.controller = c }
        k.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return k.preferredHeightPx()
    }

    private class H(ctx: Context, height: Int) {
        val actions = FakeAiActions()
        val ed = FakeEditor("hey can we move the meeting to friday because i have a dentist thing and a long day after it")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, ed.text.length, ed.text.length) }
        val view = AiToolbarView(ctx)
        val c = AiToolbarController(actions, EditorAiAccess(adapter) {}, { it() }, {}, onChanged = { view.render() })

        init {
            view.controller = c
            view.heightProvider = { height }
            c.onFieldStarted(InputProfile.DEFAULT, "com.example.chat")
        }
    }

    private fun layout(v: View) {
        v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
    }

    /** [b] lies wholly inside [panel] and is at least 48 dp tall. */
    private fun assertFullyShown(name: String, panel: View, b: View) {
        // Not attached to a window (getLocationInWindow would answer 0): walk up to the panel.
        var top = 0
        var left = 0
        var cur: View = b
        while (cur !== panel) {
            top += cur.top - cur.scrollY
            left += cur.left - cur.scrollX
            cur = cur.parent as View
        }
        assertTrue("$name is laid out: ${b.width}x${b.height}", b.visibility == View.VISIBLE && b.width > 0)
        assertTrue("$name is at least 48 dp tall: ${b.height / d} dp", b.height >= (48 * d).roundToInt())
        assertTrue("$name lies inside the panel: top $top, bottom ${top + b.height}, panel ${panel.height}", top >= 0 && top + b.height <= panel.height)
        assertTrue("$name lies inside the width", left >= 0 && left + b.width <= panel.width)
    }

    @Test fun theKeyAreaIsShortHere() {
        val h = keyArea()
        assertTrue("a short landscape key area: ${h / d} dp", h < (200 * d).roundToInt())
    }

    @Test fun cancelIsFullyShownWhileWorking() {
        val height = keyArea()
        val h = H(ctx, height)
        h.c.run(AiQuickAction.REWRITE)
        layout(h.view)
        assertEquals(height, h.view.height)
        assertFullyShown("Cancel", h.view, h.view.cancelButton!!)
    }

    @Test fun retryAndCloseAreFullyShownAfterAFailure() {
        val height = keyArea()
        val h = H(ctx, height)
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        layout(h.view)
        assertEquals(height, h.view.height)
        val row = h.view.buttonRow()!!
        val labels = (0 until row.childCount).map { (row.getChildAt(it) as android.widget.TextView).text.toString() }
        assertEquals(listOf("Retry", "Close"), labels)
        for (i in 0 until row.childCount) assertFullyShown(labels[i], h.view, row.getChildAt(i))
    }

    @Test fun theResultActionsAreFullyShownAndTheBodyScrolls() {
        val height = keyArea()
        val h = H(ctx, height)
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("A long answer that goes on. ".repeat(20)))
        layout(h.view)
        val row = h.view.buttonRow()!!
        for (i in 0 until row.childCount) assertFullyShown((row.getChildAt(i) as android.widget.TextView).text.toString(), h.view, row.getChildAt(i))
        val scroll = h.view.bodyView.parent as android.widget.ScrollView
        assertTrue("the long result scrolls instead of pushing the buttons out", h.view.bodyView.height > scroll.height)
    }
}
