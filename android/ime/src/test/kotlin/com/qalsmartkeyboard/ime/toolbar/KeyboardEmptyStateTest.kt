package com.qalsmartkeyboard.ime.toolbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.Button
import androidx.core.view.ViewCompat
import androidx.core.graphics.ColorUtils
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** U5.3: the keyboard's one empty and error state (Figma `35:605`): words, one next step, the theme's own contrast. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
class KeyboardEmptyStateTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    private fun layout(v: View, widthDp: Float = 360f) {
        v.measure(View.MeasureSpec.makeMeasureSpec((widthDp * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
    }

    @Test fun titleBodyAndTheTwoButtonsAreWiredAndTouchable() {
        var primary = 0
        var secondary = 0
        val v = KeyboardEmptyState(ctx)
        v.bind(
            ThemeCatalog.classic(true), ToolIcon.PERSON, "Title", "Body",
            primary = EmptyStateAction("Go", ToolIcon.FINGERPRINT, "p") { primary++ },
            secondary = EmptyStateAction("Later", tag = "s") { secondary++ },
        )
        layout(v)
        assertTrue("the title is a heading", ViewCompat.isAccessibilityHeading(v.titleView!!))
        assertEquals("Body", v.bodyView!!.text.toString())
        assertEquals("p", v.primaryButton!!.tag)
        assertNotNull("the glyph before the label", v.primaryButton!!.compoundDrawables[0])
        assertNull(v.secondaryButton!!.compoundDrawables[0])
        for (b in listOf(v.primaryButton!!, v.secondaryButton!!)) {
            assertTrue("${b.text} is at least 48 dp high", b.height >= (48 * d).toInt() - 1)
            assertEquals(Button::class.java.name, b.createAccessibilityNodeInfo().className)
        }
        v.primaryButton!!.performClick()
        v.secondaryButton!!.performClick()
        v.secondaryButton!!.performClick()
        assertEquals(1, primary)
        assertEquals(2, secondary)
    }

    @Test fun aStateWithoutButtonsHasNone() {
        val v = KeyboardEmptyState(ctx)
        v.bind(ThemeCatalog.classic(true), ToolIcon.CLIPBOARD, "Nothing", null)
        layout(v)
        assertNull(v.primaryButton)
        assertNull(v.secondaryButton)
        assertNull(v.bodyView)
    }

    @Test fun rebindingReplacesTheContentInsteadOfStackingIt() {
        val v = KeyboardEmptyState(ctx)
        repeat(3) { v.bind(ThemeCatalog.classic(true), ToolIcon.LOCK, "T$it", "B", primary = EmptyStateAction("A") {}) }
        layout(v)
        assertEquals("T2", v.titleView!!.text.toString())
        assertEquals("circle, title, body and the button row", 4, v.childCount)
    }

    @Test fun compactIsAStripThatIsShorterThanTheStackedLayout() {
        val theme = ThemeCatalog.classic(true)
        val stacked = KeyboardEmptyState(ctx).also { it.bind(theme, ToolIcon.MIC, "Allow the microphone", "Zekey listens only while the voice panel is open and never keeps your voice.", primary = EmptyStateAction("Allow") {}) }
        val strip = KeyboardEmptyState(ctx).also { it.bind(theme, ToolIcon.MIC, "Allow the microphone", "Zekey listens only while the voice panel is open and never keeps your voice.", primary = EmptyStateAction("Allow") {}, compact = true) }
        layout(stacked)
        layout(strip)
        assertTrue("${strip.height} < ${stacked.height}", strip.height < stacked.height)
        assertEquals(android.widget.LinearLayout.HORIZONTAL, strip.orientation)
    }

    @Test fun everyThemeKeepsTheContrastOfTheColoursTheViewUses() {
        // The pairs the view draws: glyph on the circle (key), title on the panel, body on the panel, button label on its fill.
        for (t in ThemeCatalog.all) {
            val name = t.javaClass.simpleName
            assertTrue("$name accent text on key", ColorUtils.calculateContrast(t.accentText, t.key) >= 3.0)
            assertTrue("$name on-accent on accent", ColorUtils.calculateContrast(t.onAccent, t.accent) >= 4.5)
            for (stop in t.backgroundStops) {
                assertTrue("$name strip text on background", ColorUtils.calculateContrast(t.stripText, stop) >= 4.5)
                assertTrue("$name hint text on background", ColorUtils.calculateContrast(t.hintText, stop) >= 3.0)
            }
            val v = KeyboardEmptyState(ctx)
            v.bind(t, ToolIcon.LOCK, "Title", "Body", primary = EmptyStateAction("Go") {}, secondary = EmptyStateAction("Later") {})
            layout(v)
            v.draw(Canvas(Bitmap.createBitmap(maxOf(1, v.width), maxOf(1, v.height), Bitmap.Config.ARGB_8888)))
            assertEquals(t.stripText, v.titleView!!.currentTextColor)
            assertEquals(t.hintText, v.bodyView!!.currentTextColor)
            assertEquals(t.onAccent, v.primaryButton!!.currentTextColor)
            assertEquals(t.accentText, v.secondaryButton!!.currentTextColor)
        }
    }
}
