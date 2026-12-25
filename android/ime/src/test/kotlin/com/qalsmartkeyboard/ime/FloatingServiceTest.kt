package com.qalsmartkeyboard.ime

import android.app.Activity
import android.graphics.Rect
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import com.qalsmartkeyboard.ime.toolbar.LayoutPanelView
import com.qalsmartkeyboard.ime.toolbar.Tool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * U2.10 at the service level: the Layout panel's Floating card turns the column into a card that floats over the app. The
 * window spans the screen, the content and visible insets are at its bottom (the app keeps the whole screen) and the touchable
 * region is the card's bounds, so a touch anywhere else goes to the app. Full width and one-handed keep their insets exactly.
 * Panels open inside the card at its width; a drag of the handle moves the card and is remembered; the Full width button docks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // a real Region for the touchable region
class FloatingServiceTest {
    @After fun reset() = AiActionsHolder.resetForTest()

    @Suppress("UNCHECKED_CAST")
    private fun <T> KeyboardImeService.field(name: String): T? {
        val f = KeyboardImeService::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(this) as T?
    }

    private class Rig {
        val s: KeyboardImeService = Robolectric.buildService(KeyboardImeService::class.java).create().get()
        val root: View = s.onCreateInputView()
        val act: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        init {
            act.setContentView(FrameLayout(act).apply { addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) })
            settle()
        }

        fun settle() {
            repeat(2) {
                shadowOf(s.mainLooper).idle()
                root.requestLayout()
                shadowOf(act.mainLooper).idle()
                val w = act.window.decorView
                w.measure(View.MeasureSpec.makeMeasureSpec(w.width.takeIf { it > 0 } ?: 1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(w.height.takeIf { it > 0 } ?: 2340, View.MeasureSpec.EXACTLY))
                w.layout(0, 0, w.measuredWidth, w.measuredHeight)
            }
        }

        fun insets(): InputMethodService.Insets = InputMethodService.Insets().also { s.onComputeInsets(it) }
    }

    private fun View.rectInWindow(): Rect {
        val loc = IntArray(2)
        getLocationInWindow(loc)
        return Rect(loc[0], loc[1], loc[0] + width, loc[1] + height)
    }

    /** The shape store is shared by the tests of this class: every test starts at full width. */
    private fun Rig.fullWidth() {
        choose(KeyboardMode.FULL)
        assertEquals(KeyboardMode.FULL, s.field<KeyAreaView>("keyArea")!!.shape.mode)
    }

    private fun Rig.floating() {
        choose(KeyboardMode.FLOATING)
        assertEquals(KeyboardMode.FLOATING, s.field<KeyAreaView>("keyArea")!!.shape.mode)
    }

    /**
     * Picks [mode] in the Layout panel until the keyboard shows it. The store is shared by this class's tests and is read
     * off the main thread: a fresh service may not have loaded the previous test's shape yet, so a first pick can be
     * a no-op that the late load then overrides. Bounded, so a real failure still fails.
     */
    private fun Rig.choose(mode: KeyboardMode) {
        val area = s.field<KeyAreaView>("keyArea")!!
        for (attempt in 0 until 50) {
            s.field<LayoutPanelView>("layoutPanel")!!.onMode(mode)
            settle()
            if (area.shape.mode == mode) return
            Thread.sleep(20)
        }
    }

    private fun Rig.card(): Rect = s.field<KeyboardColumn>("column")!!.rectInWindow()

    @Test fun floatingGivesTheAppTheWholeScreenAndOnlyTheCardTakesTouches() {
        val r = Rig()
        r.fullWidth()
        val full = r.insets()
        val stack = r.s.field<OverlayStack>("stack")!!
        assertFalse(stack.floating)

        r.floating()
        assertTrue(stack.floating)
        val column = r.s.field<KeyboardColumn>("column")!!
        assertTrue(column.floating)
        val root = r.root.rectInWindow()
        val card = r.card()
        // The window spans the screen (the card can go anywhere); the card is narrower and inside it.
        assertTrue("root $root", root.height() > card.height() * 2)
        assertTrue(card.width() < root.width())
        assertTrue("$card in $root", root.contains(card))
        val insets = r.insets()
        // Zero content inset: content and visible tops at the window's bottom.
        assertEquals(root.bottom, insets.contentTopInsets)
        assertEquals(root.bottom, insets.visibleTopInsets)
        assertEquals(InputMethodService.Insets.TOUCHABLE_INSETS_REGION, insets.touchableInsets)
        assertEquals(card, insets.touchableRegion.bounds)
        assertTrue(insets.touchableRegion.contains(card.centerX(), card.centerY()))
        // A point outside the card (above it, beside it) is not in the region: it goes to the app.
        assertFalse(insets.touchableRegion.contains(card.centerX(), card.top - 10))
        assertFalse(insets.touchableRegion.contains(root.left + 1, root.top + 1))
        if (card.left > root.left) assertFalse(insets.touchableRegion.contains(card.left - 1, card.centerY()))
        assertFalse(insets.touchableRegion.contains(card.centerX(), root.top + 1))
        // The card's parts: no headroom, no inset padding, the handle row last and shown.
        val handle = r.s.field<FloatingHandleRow>("handleRow")!!
        assertEquals(View.VISIBLE, handle.visibility)
        assertEquals(0, column.paddingLeft + column.paddingRight + column.paddingBottom)
        assertEquals(card.bottom, handle.rectInWindow().bottom)
        assertEquals(column.getChildAt(column.childCount - 1), handle)

        // Full width again: exactly the insets of before.
        assertTrue(handle.expandButton.performClick())
        r.settle()
        assertEquals(KeyboardMode.FULL, r.s.field<KeyAreaView>("keyArea")!!.shape.mode)
        assertFalse(stack.floating)
        assertEquals(View.GONE, handle.visibility)
        val back = r.insets()
        assertEquals(full.contentTopInsets, back.contentTopInsets)
        assertEquals(full.visibleTopInsets, back.visibleTopInsets)
        assertEquals(InputMethodService.Insets.TOUCHABLE_INSETS_VISIBLE, back.touchableInsets)
        // One-handed: unchanged too.
        r.s.field<LayoutPanelView>("layoutPanel")!!.onMode(KeyboardMode.ONE_HANDED)
        r.settle()
        val one = r.insets()
        assertEquals(full.contentTopInsets, one.contentTopInsets)
        assertEquals(full.visibleTopInsets, one.visibleTopInsets)
        assertEquals(InputMethodService.Insets.TOUCHABLE_INSETS_VISIBLE, one.touchableInsets)
        r.fullWidth()
    }

    @Test fun theCardFollowsTheWidthRuleAndItsRowsAreShorter() {
        val r = Rig()
        r.fullWidth()
        val keys = r.s.field<KeyboardSurface>("surface")!!
        val fullKeys = keys.height
        r.floating()
        val root = r.root.rectInWindow()
        val stack = r.s.field<OverlayStack>("stack")!!
        val d = r.root.resources.displayMetrics.density
        val usable = root.width() - stack.safe.left - stack.safe.right
        assertEquals(FloatingGeometry.cardWidthPx(root.width(), usable, d), r.card().width())
        // 360 dp: the 300 dp floor.
        assertEquals(300f * d, r.card().width().toFloat(), 2f)
        assertEquals(r.card().width(), keys.width)
        assertEquals(fullKeys * FloatingGeometry.ROW_FACTOR, keys.height.toFloat(), fullKeys * 0.02f)
        // Bottom-aligned inside the bounds by default, centred.
        val b = stack.bounds()
        assertTrue(b.contains(stack.cardRect()))
        r.fullWidth()
        assertEquals(fullKeys, keys.height)
    }

    @Test fun switchingModesKeepsTheSameViewsSoNothingTypedIsLost() {
        val r = Rig()
        r.fullWidth()
        val keys = r.s.field<KeyboardSurface>("surface")!!
        val area = r.s.field<KeyAreaView>("keyArea")!!
        val bar = r.s.field<View>("bar")!!
        for (m in listOf(KeyboardMode.FLOATING, KeyboardMode.ONE_HANDED, KeyboardMode.FLOATING, KeyboardMode.FULL)) {
            r.s.field<LayoutPanelView>("layoutPanel")!!.onMode(m)
            r.settle()
            assertEquals(m, area.shape.mode)
            // No new input view: the keys, the bar (candidates) and the root are the same objects.
            assertSame(keys, r.s.field<KeyboardSurface>("surface"))
            assertSame(bar, r.s.field<View>("bar"))
            assertSame(r.root, r.s.field<View>("inputRoot"))
        }
    }

    @Test fun panelsOpenInsideTheCardAtItsWidth() {
        val r = Rig()
        r.fullWidth()
        r.floating()
        val column = r.s.field<KeyboardColumn>("column")!!
        val area = r.s.field<KeyAreaView>("keyArea")!!
        val handle = r.s.field<FloatingHandleRow>("handleRow")!!
        val tools = r.s.field<Lazy<Any>>("tools\$delegate")!!.value
        val root = r.root.rectInWindow()
        for (tool in listOf(null, Tool.CLIPBOARD, Tool.EMOJI, Tool.LAYOUT, Tool.CALCULATOR)) {
            if (tool == null) tools.javaClass.getMethod("toggleTools").invoke(tools)
            else tools.javaClass.getMethod("activate", Tool::class.java).invoke(tools, tool)
            r.settle()
            assertEquals("$tool", View.GONE, area.visibility)
            val card = r.card()
            assertTrue("$tool: $card in $root", root.contains(card))
            // Every shown part of the card is the card's width and inside it; the handle row is still last.
            var shown = 0
            for (i in 0 until column.childCount) {
                val v = column.getChildAt(i)
                if (v.visibility != View.VISIBLE || v.height == 0) continue
                shown++
                val vr = v.rectInWindow()
                assertEquals("$tool ${v.javaClass.simpleName}", card.width(), vr.width())
                assertTrue("$tool ${v.javaClass.simpleName} $vr in $card", card.contains(vr))
            }
            assertTrue(shown >= 3) // the bar, the panel, the handle row
            assertEquals(View.VISIBLE, handle.visibility)
            assertEquals(card.bottom, handle.rectInWindow().bottom)
            tools.javaClass.getMethod("close").invoke(tools)
            if (tool == Tool.EMOJI) r.s.field<Lazy<KeyboardController>>("controller\$delegate")!!.value.emoji.close()
            r.settle()
            assertEquals("$tool", View.VISIBLE, area.visibility)
        }
        r.fullWidth()
    }

    @Test fun draggingTheHandleMovesTheCardAndTheNewPlaceIsRemembered() {
        val r = Rig()
        r.fullWidth()
        r.floating()
        val handle = r.s.field<FloatingHandleRow>("handleRow")!!
        val stack = r.s.field<OverlayStack>("stack")!!
        val start = r.card()
        val h = handle.rectInWindow()
        val x = h.left + handle.geometry.pill.exactCenterX()
        val y = h.exactCenterY()
        val t = SystemClock.uptimeMillis()
        val rootLoc = r.root.rectInWindow()
        fun send(action: Int, ex: Float, ey: Float, at: Long) =
            r.root.dispatchTouchEvent(MotionEvent.obtain(t, t + at, action, ex - rootLoc.left, ey - rootLoc.top, 0))
        send(MotionEvent.ACTION_DOWN, x, y, 0)
        send(MotionEvent.ACTION_MOVE, x, y - 400, 20)
        send(MotionEvent.ACTION_UP, x, y - 400, 40)
        val moved = r.card()
        assertEquals(start.top - 400, moved.top)
        assertEquals(start.left, moved.left)
        // Saved for this orientation: a new layout pass (or a new input view) puts it back there.
        val shapes = r.s.field<Lazy<KeyboardShapes>>("shapes\$delegate")!!.value
        assertEquals(stack.position, shapes.current.floating)
        assertTrue(shapes.current.floating.y < 1f)
        r.settle()
        assertEquals(moved, r.card())
        // TalkBack's Move down brings it 48 dp lower.
        val step = Math.round(FloatingGeometry.NUDGE_DP * r.root.resources.displayMetrics.density)
        val down = handle.createAccessibilityNodeInfo().actionList.first { it.label?.toString() == "Move down" }
        assertTrue(handle.performAccessibilityAction(down.id, null))
        r.settle()
        assertEquals(moved.top + step, r.card().top)
        r.fullWidth()
        // Back to the default place for the other tests.
        shapes.moveFloating(FloatingPosition.DEFAULT)
    }
}
