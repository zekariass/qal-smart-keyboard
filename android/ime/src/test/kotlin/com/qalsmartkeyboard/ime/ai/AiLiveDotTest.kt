package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import com.qalsmartkeyboard.ime.CandidateStripView
import com.qalsmartkeyboard.ime.CandidateStripView.Target
import com.qalsmartkeyboard.ime.toolbar.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ADR 0052: a task that is parked with a session (or a running request) is marked by a small dot on its grid tile and on
 * the bar's AI entry, and announced to TalkBack as "in progress", so a parked task can be found and never forgotten.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiLiveDotTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    private fun pixels(v: View): IntArray {
        v.measure(View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        return drawn(v)
    }

    private fun drawn(v: View): IntArray {
        val bmp = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        return IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
    }

    private fun grid(live: Set<AiTool>) = AiToolsPanelView(ctx).also {
        it.heightProvider = { (260 * d).toInt() }
        it.tiles = { AiToolSet.tiles(AiAvailability(), live = live) }
        it.render()
    }

    @Test fun aLiveTileIsAnnouncedAsInProgressAndDrawnWithADot() {
        val plain = grid(emptySet())
        val live = grid(setOf(AiTool.TRANSLATE))
        assertEquals("Translate", plain.tileFor(AiTool.TRANSLATE)!!.contentDescription.toString())
        assertEquals("Translate, in progress", live.tileFor(AiTool.TRANSLATE)!!.contentDescription.toString())
        assertEquals("other tiles are unchanged", "Write Email", live.tileFor(AiTool.EMAIL)!!.contentDescription.toString())
        assertFalse("the dot is drawn", pixels(plain.tileFor(AiTool.TRANSLATE)!!).contentEquals(pixels(live.tileFor(AiTool.TRANSLATE)!!)))
        assertTrue(pixels(plain.tileFor(AiTool.EMAIL)!!).contentEquals(pixels(live.tileFor(AiTool.EMAIL)!!)))
    }

    @Test fun theToolSetMarksOnlyTheLiveTools() {
        val tiles = AiToolSet.tiles(AiAvailability(), live = setOf(AiTool.CHAT, AiTool.REPLY))
        assertEquals(setOf(AiTool.CHAT, AiTool.REPLY), tiles.filter { it.live }.map { it.tool }.toSet())
        assertTrue(AiToolSet.tiles(AiAvailability()).none { it.live })
    }

    @Test fun theBarsAiEntryShowsAKeptDotAndSaysSo() {
        val strip = CandidateStripView(ctx)
        strip.setShortcuts(listOf(com.qalsmartkeyboard.ime.toolbar.ToolEntry(Tool.TRANSLATE, false), com.qalsmartkeyboard.ime.toolbar.ToolEntry(Tool.AI, false)))
        strip.measure(View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        strip.layout(0, 0, strip.measuredWidth, strip.measuredHeight)
        val provider = strip.accessibilityNodeProvider!!
        fun name() = provider.createAccessibilityNodeInfo(strip.idOf(Target.Shortcut(Tool.AI)))!!.contentDescription.toString()
        val before = name()
        assertEquals("Write with AI", before)
        val plain = drawn(strip)
        strip.setKeptTools(setOf(Tool.AI))
        assertEquals("Write with AI, in progress", name())
        assertNotEquals(before, name())
        assertFalse("the dot is drawn", plain.contentEquals(drawn(strip)))
        strip.setKeptTools(emptySet())
        assertEquals(before, name())
    }
}
