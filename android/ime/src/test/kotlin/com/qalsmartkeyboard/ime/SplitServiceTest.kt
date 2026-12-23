package com.qalsmartkeyboard.ime

import android.app.Activity
import android.graphics.Rect
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import com.qalsmartkeyboard.ime.toolbar.LayoutPanelView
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

/**
 * U5.5 at the service level on a 10-inch tablet held sideways: the Layout panel lists Split and one tap joins or splits the
 * keys; the bar stays whole across the top; the window, its insets and its touchable region are exactly those of full width
 * (the middle of a split keyboard is keyboard background, not a hole to the app); panels replace the keys at full width; the
 * views stay the same objects, so nothing typed is lost. Held upright there is no Split.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "sw800dp-w1280dp-h800dp-land-mdpi")
class SplitServiceTest {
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
                w.measure(View.MeasureSpec.makeMeasureSpec(w.width.takeIf { it > 0 } ?: 1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(w.height.takeIf { it > 0 } ?: 800, View.MeasureSpec.EXACTLY))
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

    /**
     * A mode card tapped; the new shape shows at once (the settings store answers on its own thread a moment later).
     */
    private fun Rig.mode(m: KeyboardMode) {
        s.field<LayoutPanelView>("layoutPanel")!!.onMode(m)
        val area = s.field<KeyAreaView>("keyArea")!!
        var tries = 0
        do {
            settle()
            if (area.shape.mode == m) break
            Thread.sleep(20)
        } while (++tries < 100)
        assertEquals(m, area.shape.mode)
    }

    @Test fun theLayoutPanelListsSplitAndOneTapJoinsOrSplitsTheKeys() {
        val r = Rig()
        val panel = r.s.field<LayoutPanelView>("layoutPanel")!!
        assertTrue(panel.showSplit())
        assertTrue(panel.modeAvailable(KeyboardMode.SPLIT))
        assertTrue(panel.modeAvailable(KeyboardMode.ONE_HANDED) && panel.modeAvailable(KeyboardMode.FLOATING))
        val keys = r.s.field<KeyboardSurface>("surface")!!
        r.mode(KeyboardMode.SPLIT)
        assertTrue(keys.split)
        assertEquals(KeyboardMode.SPLIT, panel.modeInForce())
        r.mode(KeyboardMode.FULL)
        assertFalse(keys.split)
        r.mode(KeyboardMode.SPLIT)
        assertTrue(keys.split)
        assertTrue(keys.placedHalves().all { it.second != null })
    }

    @Test fun splitKeepsTheWindowInsetsAndTouchableRegionOfFullWidthAndTheBarWhole() {
        val r = Rig()
        val area = r.s.field<KeyAreaView>("keyArea")!!
        val keys = r.s.field<KeyboardSurface>("surface")!!
        val bar = r.s.field<View>("bar")!!
        r.mode(KeyboardMode.FULL)
        val fullInsets = r.insets()
        val fullArea = area.rectInWindow()
        val fullBar = bar.rectInWindow()
        r.mode(KeyboardMode.SPLIT)
        val insets = r.insets()
        assertEquals(fullInsets.contentTopInsets, insets.contentTopInsets)
        assertEquals(fullInsets.visibleTopInsets, insets.visibleTopInsets)
        assertEquals(fullInsets.touchableInsets, insets.touchableInsets)
        assertEquals(fullInsets.touchableRegion.bounds, insets.touchableRegion.bounds)
        // The bar: whole across the top, unchanged; the key area and the keys: the whole width (the halves are drawn in it).
        assertEquals(fullBar, bar.rectInWindow())
        assertEquals(0, bar.rectInWindow().left)
        assertEquals(r.root.width, bar.rectInWindow().right)
        assertEquals(fullArea, area.rectInWindow())
        assertEquals(r.root.width, keys.width)
        assertTrue(area.rectInWindow().top >= insets.visibleTopInsets)
    }

    @Test fun panelsReplaceTheKeysAtFullWidthAndTheViewsStayTheSame() {
        val r = Rig()
        r.mode(KeyboardMode.SPLIT)
        val area = r.s.field<KeyAreaView>("keyArea")!!
        val keys = r.s.field<KeyboardSurface>("surface")!!
        val bar = r.s.field<View>("bar")!!
        val tools = r.s.field<Lazy<Any>>("tools\$delegate")!!.value
        tools.javaClass.getMethod("toggleTools").invoke(tools)
        r.settle()
        assertEquals(View.GONE, area.visibility)
        val toolsPanel = r.s.field<View>("toolsPanel")!!
        assertEquals(View.VISIBLE, toolsPanel.visibility)
        assertEquals(r.root.width, toolsPanel.width)
        tools.javaClass.getMethod("close").invoke(tools)
        r.settle()
        assertEquals(View.VISIBLE, area.visibility)
        assertTrue(keys.split)
        for (m in listOf(KeyboardMode.ONE_HANDED, KeyboardMode.FLOATING, KeyboardMode.FULL, KeyboardMode.SPLIT)) {
            r.mode(m)
            assertSame(keys, r.s.field<KeyboardSurface>("surface"))
            assertSame(bar, r.s.field<View>("bar"))
            assertSame(r.root, r.s.field<View>("inputRoot"))
            assertEquals(m == KeyboardMode.SPLIT, keys.split)
        }
    }

    @Test @Config(qualifiers = "sw800dp-w800dp-h1280dp-port-mdpi")
    fun heldUprightATabletHasNoSplit() {
        val r = Rig()
        val panel = r.s.field<LayoutPanelView>("layoutPanel")!!
        assertFalse(panel.showSplit())
        assertFalse(panel.modeAvailable(KeyboardMode.SPLIT))
        panel.onMode(KeyboardMode.SPLIT) // refused
        r.settle()
        assertFalse(r.s.field<KeyboardSurface>("surface")!!.split)
        assertTrue(r.s.field<KeyAreaView>("keyArea")!!.shape.mode != KeyboardMode.SPLIT)
    }
}
