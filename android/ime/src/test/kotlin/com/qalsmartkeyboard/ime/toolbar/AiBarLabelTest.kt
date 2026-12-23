package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.qalsmartkeyboard.ime.CandidateStripView
import com.qalsmartkeyboard.ime.CandidateStripView.Target
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.math.abs

/**
 * ADR 0041 / U1.1: the AI entry is the Write pill (the brand gradient, a sparkles mark and the label, 89 x 36 dp), the
 * same size whatever the font scale; open = a ring around it; the lock badge when locked; named "Write with AI"
 * (localised) for TalkBack. The tools panel's AI tile keeps the "AI" wordmark.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiBarLabelTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private val d = app.resources.displayMetrics.density
    private val widthPx = (360 * d).toInt()
    private val iconPx = CandidateStripView.ICON_DP * d

    private fun context(lang: String = "en", fontScale: Float = 1f): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale(lang)); this.fontScale = fontScale })

    private fun strip(ui: Context = app, theme: KeyboardTheme = ThemeCatalog.classicLight, locked: Boolean = false, active: Boolean = false): CandidateStripView =
        CandidateStripView(ui).also {
            it.theme = theme
            it.setShortcuts(listOf(ToolEntry(Tool.TRANSLATE), ToolEntry(Tool.AI, locked), ToolEntry(Tool.CLIPBOARD)))
            if (active) it.setActiveTools(setOf(Tool.AI))
            it.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            it.layout(0, 0, it.measuredWidth, it.measuredHeight)
        }

    private fun draw(s: CandidateStripView): Bitmap =
        Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888).also { s.draw(Canvas(it)) }

    private fun aiSlot(s: CandidateStripView) = s.slots().first { it.target == Target.Shortcut(Tool.AI) }

    private fun close(a: Int, b: Int, tol: Int = 40) =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b)) <= tol

    /** The bounds of what is drawn (differs from [bg]) within the slot's icon box (plus a margin). */
    private fun ink(bmp: Bitmap, cx: Float, cy: Float, bg: Int): Rect {
        val half = (iconPx / 2 + 3 * d).toInt()
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        for (y in (cy - half).toInt()..(cy + half).toInt()) for (x in (cx - half).toInt()..(cx + half).toInt()) {
            if (!close(bmp.getPixel(x, y), bg, 60)) {
                l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x + 1); b = maxOf(b, y + 1)
            }
        }
        return Rect(l, t, r, b)
    }

    /** A point of the 24-unit icon grid in px, for the icon centred on ([cx], [cy]). */
    private fun at(cx: Float, cy: Float, ux: Float, uy: Float) = Pair((cx + (ux - 12f) / 24f * iconPx).toInt(), (cy + (uy - 12f) / 24f * iconPx).toInt())

    @Test fun theEntryIsTheWritePillWithTheSparklesMarkAndItsLabel() {
        val theme = ThemeCatalog.classicLight
        val s = strip()
        val bmp = draw(s)
        val slot = aiSlot(s)
        // 89 x 36 dp, the brand gradient from violet to pink, in the bar's own colour around it.
        assertEquals(89f * d, slot.shape.width(), 0.5f)
        assertEquals(36f * d, slot.shape.height(), 0.5f)
        val cy = slot.shape.centerY().toInt()
        assertTrue("start", close(bmp.getPixel((slot.shape.left + 3 * d).toInt(), cy), CandidateStripView.WRITE_START, 30))
        assertTrue("end", close(bmp.getPixel((slot.shape.right - 3 * d).toInt(), cy), CandidateStripView.WRITE_END, 30))
        assertTrue("corner", close(bmp.getPixel((slot.shape.left + 1).toInt(), (slot.shape.top + 1).toInt()), theme.stripBg))
        // The sparkles mark and the label are white on it: white ink in the left (mark) and the right (label) halves.
        fun whites(x0: Float, x1: Float): Int {
            var n = 0
            for (y in slot.shape.top.toInt() until slot.shape.bottom.toInt()) for (x in x0.toInt() until x1.toInt()) if (close(bmp.getPixel(x, y), Color.WHITE, 60)) n++
            return n
        }
        val mid = slot.shape.centerX()
        assertTrue("the mark", whites(slot.shape.left, mid - 8 * d) > 10)
        assertTrue("the label", whites(mid - 8 * d, slot.shape.right) > 20)
    }

    @Test fun thePillDoesNotGrowWithTheFontScale() {
        val normal = strip(context(fontScale = 1f))
        val large = strip(context(fontScale = 2f))
        val a = ink(draw(normal), aiSlot(normal).hit.centerX(), aiSlot(normal).hit.centerY(), ThemeCatalog.classicLight.stripBg)
        val b = ink(draw(large), aiSlot(large).hit.centerX(), aiSlot(large).hit.centerY(), ThemeCatalog.classicLight.stripBg)
        assertEquals(a.width().toFloat(), b.width().toFloat(), 1f)
        assertEquals(a.height().toFloat(), b.height().toFloat(), 1f)
        assertEquals(aiSlot(normal).hit.width(), aiSlot(large).hit.width(), 0.5f)
    }

    @Test fun openIsARingAroundThePillAndTalkBackHearsItSelected() {
        for (theme in listOf(ThemeCatalog.classicLight, ThemeCatalog.classicDark)) {
            val idle = strip(theme = theme)
            val on = strip(theme = theme, active = true)
            val r = aiSlot(on).shape
            val top = Pair(r.centerX().toInt(), (r.top + 1.5f * d).toInt())
            assertTrue("${theme.id}: the ring", close(draw(on).getPixel(top.first, top.second), theme.stripText, 60))
            assertFalse("${theme.id}: none when idle", close(draw(idle).getPixel(top.first, top.second), theme.stripText, 60))
            assertTrue(on.accessibilityNodeProvider!!.createAccessibilityNodeInfo(on.idOf(Target.Shortcut(Tool.AI)))!!.isSelected)
        }
    }

    @Test fun lockedCarriesTheLockBadgeLikeTheOtherTools() {
        val theme = ThemeCatalog.classicLight
        val open = strip(theme = theme)
        val locked = strip(theme = theme, locked = true)
        val r = aiSlot(locked).shape
        val bx = r.right - 6f * d
        val by = r.bottom - 5f * d
        // The lock (the Zekey set's outline, in the hint colour) sits on a disc of the bar colour at the pill's lower right.
        val lockPixels = draw(locked)
        var inkPixels = 0
        for (y in (by - 5 * d).toInt()..(by + 5 * d).toInt()) for (x in (bx - 5 * d).toInt()..(bx + 5 * d).toInt()) {
            if (close(lockPixels.getPixel(x, y), theme.hintText, 60)) inkPixels++
        }
        assertTrue("the lock is drawn in the hint colour ($inkPixels px)", inkPixels > (4 * d).toInt())
        var differing = 0
        val a = draw(open)
        val b = draw(locked)
        for (y in (by - 6 * d).toInt()..(by + 6 * d).toInt()) for (x in (bx - 6 * d).toInt()..(bx + 6 * d).toInt()) {
            if (a.getPixel(x, y) != b.getPixel(x, y)) differing++
        }
        assertTrue("the badge is drawn ($differing px)", differing > (20 * d * d).toInt())
    }

    @Test fun talkBackHearsWriteWithAiInTheUiLanguage() {
        for ((lang, name) in listOf("en" to "Write with AI", "am" to "በAI ይጻፉ", "ti" to "ብAI ጽሓፍ", "om" to "AI'n barreessi")) {
            val s = strip(context(lang))
            val n = s.accessibilityNodeProvider!!.createAccessibilityNodeInfo(s.idOf(Target.Shortcut(Tool.AI)))!!
            assertEquals(lang, name, n.contentDescription.toString())
            assertEquals("android.widget.Button", n.className)
            assertTrue(n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK })
        }
        val locked = strip(locked = true)
        assertEquals(
            "Write with AI, locked",
            locked.accessibilityNodeProvider!!.createAccessibilityNodeInfo(locked.idOf(Target.Shortcut(Tool.AI)))!!.contentDescription.toString(),
        )
    }

    @Test fun theToolsPanelTileUsesTheSameMark() {
        assertEquals(ToolIcon.AI, Tool.AI.icon)
        assertTrue("the sparkle is no AI identifier any more", Tool.entries.none { it.icon == ToolIcon.ASSIST })
    }
}
