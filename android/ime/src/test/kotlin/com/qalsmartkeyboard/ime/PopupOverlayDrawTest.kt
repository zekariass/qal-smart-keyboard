package com.qalsmartkeyboard.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U1.4: the overlay draws the preview bubble and the popup panel with the theme's tokens, in every theme, at the design's size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PopupOverlayDrawTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val w = (394 * d).toInt()
    private val h = (400 * d).toInt()

    private fun overlay(): PopupOverlay = PopupOverlay(ctx).also {
        it.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        it.layout(0, 0, w, h)
    }

    private fun PopupOverlay.render(): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    private val forms = listOf("ሰ", "ሱ", "ሲ", "ሳ", "ሴ", "ስ", "ሶ", "ሷ").map { PopupItem(it) }

    @Test fun thePreviewBubbleDrawsItsSurfaceInTheThemesPopupColour() {
        for (t in ThemeCatalog.all) {
            val o = overlay().also { it.theme = t }
            val bw = KeyPreview.WIDTH_DP * d
            val bh = KeyPreview.HEIGHT_DP * d
            o.showPreview("ሰ", 100f * d, 100f * d, bw, bh)
            val bmp = o.render()
            // The bubble's middle (away from the glyph's strokes) is the popup surface colour; outside it nothing is drawn.
            assertEquals(t.id, t.popupBg, bmp.getPixel((100f * d + 4f * d).toInt(), (100f * d + bh / 2).toInt()))
            assertEquals(t.id, 0, bmp.getPixel(10, 10))
            // The bubble's corners are rounded (radius 12): the very corner is not the surface colour.
            assertNotEquals(t.id, t.popupBg, bmp.getPixel((100f * d + 1f).toInt(), (100f * d + 1f).toInt()))
        }
    }

    @Test fun thePanelIsDrawnWithTheHighlightedCellSoftAccentAndEveryThemeDraws() {
        val p = PopupGeometry.panel(forms.size, 8, 20f * d, 180f * d, 214f * d, 250f * d, w.toFloat(), d)
        for (t in ThemeCatalog.all) {
            val o = overlay().also { it.theme = t }
            o.show(forms, p.cols, p.cellW, p.cellH, p.left, p.top, 2, p.pad)
            val plain = o.render()
            // The panel body is the popup colour; the selected cell's background is not.
            val padPx = (p.pad * 0.5f).toInt()
            assertEquals(t.id, t.popupBg, plain.getPixel((p.left + padPx).toInt(), (p.top + p.height / 2).toInt()))
            val cellLeft = p.left + p.pad + 2 * p.cellW
            val sel = plain.getPixel((cellLeft + p.cellW / 2).toInt(), (p.top + p.pad + 3f * d).toInt())
            assertNotEquals("${t.id} the selected cell is highlighted", t.popupBg, sel)
            // Another cell is not.
            assertEquals(t.id, t.popupBg, plain.getPixel((p.left + p.pad + 5.5f * p.cellW).toInt(), (p.top + p.pad + 3f * d).toInt()))
            // The panel stays inside the area.
            assertTrue(p.left >= 0f && p.right <= w)
        }
    }
}
