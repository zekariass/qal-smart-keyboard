package com.qalsmartkeyboard.app.themes

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.qalsmartkeyboard.ime.theme.ThemeBackgrounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The crop math, the crop-and-dim render and the picture files of the custom theme's photo background. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class ThemePhotosTest {
    @get:Rule val folder = TemporaryFolder()

    private fun near(expected: Int, actual: Int, tolerance: Int) = assertTrue("$actual is not within $tolerance of $expected", kotlin.math.abs(expected - actual) <= tolerance)

    private fun solid(w: Int, h: Int, color: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }

    @Test fun theWholeFrameCoversTheLargestFittingRectangleOfTheFramesShape() {
        val wide = ThemePhotos.cropRect(3000, 1000, PhotoCrop())
        assertEquals(1500, wide.width()) // height-limited: 1000 x 1.5
        assertEquals(1000, wide.height())
        val tall = ThemePhotos.cropRect(1000, 3000, PhotoCrop())
        assertEquals(1000, tall.width()) // width-limited
        near(667, tall.height(), 1)
        for (r in listOf(wide, tall)) assertEquals(ThemePhotos.ASPECT, r.width().toFloat() / r.height(), 0.01f)
    }

    @Test fun zoomShrinksTheWindowAndItNeverLeavesThePicture() {
        val full = ThemePhotos.cropRect(2000, 1500, PhotoCrop())
        val zoomed = ThemePhotos.cropRect(2000, 1500, PhotoCrop(zoom = 2f))
        assertEquals(full.width() / 2f, zoomed.width().toFloat(), 1f)
        for (crop in listOf(PhotoCrop(2f, 0f, 0f), PhotoCrop(2f, 1f, 1f), PhotoCrop(4f, 0.5f, 1f), PhotoCrop(9f, 0.5f, 0.5f))) {
            val r = ThemePhotos.cropRect(2000, 1500, crop)
            assertTrue("$crop -> $r", r.left >= 0 && r.top >= 0 && r.right <= 2000 && r.bottom <= 1500 && r.width() > 0 && r.height() > 0)
        }
    }

    @Test fun draggingMovesTheWindowTheOppositeWayAndStaysInside() {
        val start = PhotoCrop(zoom = 2f)
        val dragRight = ThemePhotos.adjust(2000, 1500, start, 0.2f, 0f, 1f)
        assertTrue("window moved left", dragRight.cx < start.cx)
        val farLeft = ThemePhotos.adjust(2000, 1500, start, 50f, 50f, 1f)
        val r = ThemePhotos.cropRect(2000, 1500, farLeft)
        assertEquals(0, r.left)
        assertEquals(0, r.top)
        // A pinch zooms, and the zoom stays in range.
        assertEquals(ThemePhotos.MAX_ZOOM, ThemePhotos.adjust(2000, 1500, start, 0f, 0f, 100f).zoom, 0f)
        assertEquals(1f, ThemePhotos.adjust(2000, 1500, start, 0f, 0f, 0.001f).zoom, 0f)
    }

    @Test fun renderMakesTheStoredSizeAndBakesInTheDim() {
        val white = solid(900, 600, Color.WHITE)
        val plain = ThemePhotos.render(white, PhotoCrop(), 0f)
        assertEquals(ThemePhotos.OUT_WIDTH, plain.width)
        assertEquals(ThemePhotos.OUT_HEIGHT, plain.height)
        assertEquals(Color.WHITE, plain.getPixel(500, 300))
        val dimmed = ThemePhotos.render(white, PhotoCrop(), 0.5f)
        val px = dimmed.getPixel(500, 300)
        near(127, Color.red(px), 2) // half black over white
        assertEquals(255, Color.alpha(px))
        // More than the cap is held at the cap: the picture stays recognisable.
        val capped = ThemePhotos.render(white, PhotoCrop(), 5f)
        near(255 - Math.round(ThemePhotos.MAX_DIM * 255f), Color.red(capped.getPixel(10, 10)), 2)
    }

    @Test fun renderCropsTheChosenPartOfThePicture() {
        // Left half red, right half blue: zoomed on the left edge, the result is all red.
        val src = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        for (x in 0 until 1200) for (y in 0 until 800) src.setPixel(x, y, if (x < 600) Color.RED else Color.BLUE)
        val left = ThemePhotos.render(src, PhotoCrop(zoom = 2f, cx = 0f, cy = 0.5f), 0f)
        assertEquals(Color.RED, left.getPixel(ThemePhotos.OUT_WIDTH - 5, 300))
        val right = ThemePhotos.render(src, PhotoCrop(zoom = 2f, cx = 1f, cy = 0.5f), 0f)
        assertEquals(Color.BLUE, right.getPixel(5, 300))
    }

    @Test fun averageColorsSplitTheTopAndBottomHalves() {
        val src = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        for (x in 0 until 120) for (y in 0 until 80) src.setPixel(x, y, if (y < 40) Color.rgb(200, 0, 0) else Color.rgb(0, 0, 100))
        val (top, bottom) = ThemePhotos.averageColors(src)
        near(200, Color.red(top), 6)
        near(100, Color.blue(bottom), 6)
        assertEquals(0xFF, top ushr 24)
        assertEquals(0xFF, bottom ushr 24)
    }

    @Test fun pictureIdsAreNeverZero() {
        assertNotEquals(0, ThemePhotos.newId(0L))
        assertNotEquals(0, ThemePhotos.newId(0x1_0000_0000L)) // the low 32 bits are what counts
        assertNotEquals(ThemePhotos.newId(1_000L), ThemePhotos.newId(2_000L))
    }

    // ---------------------------------------------------------------- the files

    private fun files() = CustomThemePhotoFiles(folder.newFolder("draft"), folder.newFolder("stored"))

    @Test fun aDraftIsFoundButNotYetTheKeyboardsPicture() {
        val photos = files()
        val id = photos.saveDraft(solid(60, 40, Color.GREEN))
        assertNotNull(photos.find(id))
        assertNotNull(ThemeBackgrounds.decode(photos.find(id)!!)) // a real, readable JPEG
        assertNull(photos.find(0))
        assertNull(photos.find(id + 1))
    }

    @Test fun installMovesTheDraftToTheKeyboardsFolderAndPrunesTheRest() {
        val draft = folder.newFolder("d")
        val stored = folder.newFolder("s")
        val photos = CustomThemePhotoFiles(draft, stored)
        val old = photos.saveDraft(solid(60, 40, Color.RED))
        assertTrue(photos.install(old))
        val next = photos.saveDraft(solid(60, 40, Color.BLUE).also { Thread.sleep(2) })
        assertNotEquals(old, next)
        assertTrue(ThemeBackgrounds.file(stored, old).isFile)
        assertFalse(ThemeBackgrounds.file(stored, next).isFile) // chosen, not applied: the keyboard still has the old one
        assertTrue(photos.install(next))
        assertTrue(ThemeBackgrounds.file(stored, next).isFile)
        assertFalse("the replaced picture is gone", ThemeBackgrounds.file(stored, old).isFile)
        assertEquals(0, draft.listFiles()!!.size) // drafts are cleared
        assertTrue(photos.install(next)) // re-saving the applied picture changes nothing
        assertTrue(ThemeBackgrounds.file(stored, next).isFile)
    }

    @Test fun installFailsWithoutStoringWhenThePictureExistsNowhere() {
        val photos = files()
        assertFalse(photos.install(1234))
    }

    @Test fun savingWithoutAPhotoRemovesTheStoredPicture() {
        val stored = folder.newFolder("s2")
        val photos = CustomThemePhotoFiles(folder.newFolder("d2"), stored)
        val id = photos.saveDraft(solid(60, 40, Color.RED))
        photos.install(id)
        assertTrue(photos.install(0))
        assertEquals(0, stored.listFiles()!!.size)
    }

    @Test fun discardingDraftsKeepsTheAppliedPicture() {
        val draft = folder.newFolder("d3")
        val stored = folder.newFolder("s3")
        val photos = CustomThemePhotoFiles(draft, stored)
        val applied = photos.saveDraft(solid(60, 40, Color.RED)).also { photos.install(it) }
        val unapplied = photos.saveDraft(solid(60, 40, Color.BLUE))
        photos.discardDrafts()
        assertFalse(ThemeBackgrounds.file(draft, unapplied).exists())
        assertTrue(ThemeBackgrounds.file(stored, applied).isFile)
        assertNull(photos.find(unapplied))
        assertNotNull(photos.find(applied))
    }

    @Test fun aPictureSavedInTheSameMillisecondStillGetsItsOwnId() {
        val photos = CustomThemePhotoFiles(folder.newFolder("d4"), folder.newFolder("s4"))
        val applied = photos.saveDraft(solid(4, 4, Color.RED)).also { photos.install(it) }
        // Back-to-back saves land in the same clock millisecond on a fast machine: none may reuse the applied id.
        repeat(20) { assertNotEquals(applied, photos.saveDraft(solid(4, 4, Color.BLUE))) }
    }
}
