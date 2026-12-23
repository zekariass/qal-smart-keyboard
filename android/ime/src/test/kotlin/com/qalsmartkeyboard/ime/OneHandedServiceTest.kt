package com.qalsmartkeyboard.ime

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import com.qalsmartkeyboard.ime.toolbar.LayoutPanelView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * U2.9 at the service level: the Layout panel's One-handed card docks the keys with the rail beside them, the rail's buttons
 * switch side and return to full width, a panel that replaces the keys hides keys and rail together, and the keyboard window's
 * insets and touchable region are exactly those of full width: the bar stays full width and the rail fills the gap, so the
 * touchable region still covers bar, keys and rail and the app gets the same space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class OneHandedServiceTest {
    @After fun reset() = AiActionsHolder.resetForTest()

    @Suppress("UNCHECKED_CAST")
    private fun <T> KeyboardImeService.field(name: String): T? {
        val f = KeyboardImeService::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(this) as T?
    }

    /** The service with its input view in an activity window (insets read window locations), laid out. */
    private class Rig {
        val s: KeyboardImeService = Robolectric.buildService(KeyboardImeService::class.java).create().get()
        val root: View = s.onCreateInputView()
        val act: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        init {
            act.setContentView(FrameLayout(act).apply { addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) })
            settle()
        }

        fun settle() {
            shadowOf(s.mainLooper).idle()
            root.requestLayout()
            shadowOf(act.mainLooper).idle()
            val w = act.window.decorView
            w.measure(View.MeasureSpec.makeMeasureSpec(w.width.takeIf { it > 0 } ?: 1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(w.height.takeIf { it > 0 } ?: 2340, View.MeasureSpec.EXACTLY))
            w.layout(0, 0, w.measuredWidth, w.measuredHeight)
        }

        fun insets(): InputMethodService.Insets = InputMethodService.Insets().also { s.onComputeInsets(it) }
    }

    private fun View.rectInWindow(): IntArray {
        val loc = IntArray(2)
        getLocationInWindow(loc)
        return intArrayOf(loc[0], loc[1], loc[0] + width, loc[1] + height)
    }

    @Test fun oneHandedKeepsTheInsetsAndTheTouchableRegionOverBarKeysAndRail() {
        val r = Rig()
        val s = r.s
        val area = s.field<KeyAreaView>("keyArea")!!
        val keys = s.field<KeyboardSurface>("surface")!!
        val bar = s.field<View>("bar")!!
        if (area.shape.oneHanded) area.expandButton.performClick() // the settings store is shared by the tests of this class
        r.settle()
        assertEquals(KeyboardMode.FULL, area.shape.mode)
        val fullInsets = r.insets()
        val fullKeys = keys.rectInWindow()
        val fullArea = area.rectInWindow()

        // The Layout panel's One-handed card.
        val panel = s.field<LayoutPanelView>("layoutPanel")!!
        panel.onMode(KeyboardMode.ONE_HANDED)
        r.settle()
        assertEquals(KeyboardMode.ONE_HANDED, area.shape.mode)
        val docked = area.shape.side
        val insets = r.insets()
        // Insets and touchable region: unchanged.
        assertEquals(fullInsets.contentTopInsets, insets.contentTopInsets)
        assertEquals(fullInsets.visibleTopInsets, insets.visibleTopInsets)
        assertEquals(InputMethodService.Insets.TOUCHABLE_INSETS_VISIBLE, insets.touchableInsets)
        assertEquals(fullInsets.touchableInsets, insets.touchableInsets)
        // The touchable region (everything below the visible top, the whole window width) covers the bar, keys and rail.
        val windowW = r.root.width
        val windowH = r.root.rectInWindow()[3]
        val top = insets.visibleTopInsets
        val barR = bar.rectInWindow()
        val areaR = area.rectInWindow()
        val keysR = keys.rectInWindow()
        assertTrue("bar ${barR.toList()} below $top", barR[1] >= top && barR[3] <= windowH)
        assertEquals(0, barR[0])
        assertEquals(windowW, barR[2])
        assertTrue("key area ${areaR.toList()} below $top", areaR[1] >= top && areaR[3] <= windowH)
        assertEquals(fullArea.toList(), areaR.toList()) // the key area keeps its place and size
        assertEquals(0, areaR[0])
        assertEquals(windowW, areaR[2])
        // The keys: narrowed, docked, same height; the rail with its buttons on the other side, inside the region.
        assertEquals(fullKeys[1], keysR[1])
        assertEquals(fullKeys[3], keysR[3])
        assertTrue(keysR[2] - keysR[0] < windowW)
        if (docked == OneHandedSide.RIGHT) assertEquals(windowW, keysR[2]) else assertEquals(0, keysR[0])
        for (b in listOf(area.switchButton, area.expandButton)) {
            assertEquals(View.VISIBLE, b.visibility)
            val br = b.rectInWindow()
            val besideKeys = if (docked == OneHandedSide.RIGHT) br[0] >= 0 && br[2] <= keysR[0] else br[0] >= keysR[2] && br[2] <= windowW
            assertTrue("${br.toList()}", besideKeys && br[1] >= top && br[3] <= windowH)
        }
    }

    @Test fun theRailSwitchesSideAndExpandsAndAPanelHidesKeysAndRailTogether() {
        val r = Rig()
        val s = r.s
        val area = s.field<KeyAreaView>("keyArea")!!
        s.field<LayoutPanelView>("layoutPanel")!!.onMode(KeyboardMode.ONE_HANDED)
        r.settle()
        assertTrue(area.shape.oneHanded)
        val before = area.shape.side
        assertTrue(area.switchButton.performClick())
        r.settle()
        val now = KeyboardShape(KeyboardMode.ONE_HANDED, before.other)
        assertEquals(now, area.shape)
        if (now.side == OneHandedSide.LEFT) assertEquals(0, area.keys.left) else assertEquals(r.root.width, area.keys.right)
        // A panel in the keys' place (the tools grid): keys and rail go away together, the panel is full width.
        val tools = s.field<Lazy<Any>>("tools\$delegate")!!.value
        tools.javaClass.getMethod("toggleTools").invoke(tools)
        r.settle()
        assertEquals(View.GONE, area.visibility)
        val toolsPanel = s.field<View>("toolsPanel")!!
        assertEquals(View.VISIBLE, toolsPanel.visibility)
        assertEquals(r.root.width, toolsPanel.width)
        tools.javaClass.getMethod("close").invoke(tools)
        r.settle()
        assertEquals(View.VISIBLE, area.visibility)
        assertEquals(now, area.shape)
        // Full width again.
        assertTrue(area.expandButton.performClick())
        r.settle()
        assertEquals(KeyboardMode.FULL, area.shape.mode)
        assertEquals(View.GONE, area.switchButton.visibility)
        assertEquals(r.root.width, area.keys.width)
        // The panel opens with the mode in force selected.
        assertNotNull(s.field<LayoutPanelView>("layoutPanel"))
        assertEquals(KeyboardMode.FULL, s.field<LayoutPanelView>("layoutPanel")!!.modeInForce())
    }
}
