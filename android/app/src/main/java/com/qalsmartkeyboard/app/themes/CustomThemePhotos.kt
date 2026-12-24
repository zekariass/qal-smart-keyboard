package com.qalsmartkeyboard.app.themes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.qalsmartkeyboard.ime.theme.ThemeBackgrounds
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The crop of a picked photo as the editor's crop step edits it: [zoom] (1 = the whole frame filled, more = closer) and
 * the center of the visible part as a fraction of the picture ([cx], [cy], 0..1). The frame has the keyboard preview's
 * shape ([ThemePhotos.ASPECT]); [ThemePhotos.cropRect] turns the state into pixels of the source.
 */
data class PhotoCrop(val zoom: Float = 1f, val cx: Float = 0.5f, val cy: Float = 0.5f)

/** The math and the file work of the custom theme's photo background; no UI, so it runs on the JVM in tests. */
object ThemePhotos {
    /** Width over height of the stored picture and of the crop frame (the keyboard preview's shape). */
    const val ASPECT = 1.5f
    const val OUT_WIDTH = 1080
    const val OUT_HEIGHT = 720
    const val MAX_ZOOM = 4f

    /** Dimming runs from none to this much black; more would make the picture hard to recognise. */
    const val MAX_DIM = 0.7f
    const val DEFAULT_DIM = 0.35f
    private const val JPEG_QUALITY = 88

    /**
     * The part of a [srcW] x [srcH] picture the frame shows: the largest rectangle of the frame's [ASPECT] that fits in
     * the picture, shrunk by [PhotoCrop.zoom] and centred on ([PhotoCrop.cx], [PhotoCrop.cy]) but never past an edge.
     */
    fun cropRect(srcW: Int, srcH: Int, crop: PhotoCrop): Rect {
        require(srcW > 0 && srcH > 0) { "empty picture" }
        val zoom = crop.zoom.coerceIn(1f, MAX_ZOOM)
        val fitW = if (srcW.toFloat() / srcH >= ASPECT) srcH * ASPECT else srcW.toFloat()
        val w = fitW / zoom
        val h = w / ASPECT
        val left = (crop.cx * srcW - w / 2f).coerceIn(0f, srcW - w)
        val top = (crop.cy * srcH - h / 2f).coerceIn(0f, srcH - h)
        return Rect(left.roundToInt(), top.roundToInt(), min(srcW, (left + w).roundToInt()), min(srcH, (top + h).roundToInt()))
    }

    /** [crop] after a drag of ([dxFrac], [dyFrac]) of the frame size and a pinch of [zoomBy], kept inside the picture. */
    fun adjust(srcW: Int, srcH: Int, crop: PhotoCrop, dxFrac: Float, dyFrac: Float, zoomBy: Float): PhotoCrop {
        val zoom = (crop.zoom * zoomBy).coerceIn(1f, MAX_ZOOM)
        val r = cropRect(srcW, srcH, crop.copy(zoom = zoom))
        // Dragging the picture right moves the visible window left, by the same share of the window.
        val cx = (crop.cx - dxFrac * r.width() / srcW).coerceIn(0f, 1f)
        val cy = (crop.cy - dyFrac * r.height() / srcH).coerceIn(0f, 1f)
        val rr = cropRect(srcW, srcH, PhotoCrop(zoom, cx, cy))
        // Normalise the center to what the clamped window really covers, so the state never drifts outside the picture.
        return PhotoCrop(zoom, (rr.exactCenterX() / srcW), (rr.exactCenterY() / srcH))
    }

    /**
     * The stored picture: [source] cropped to [crop], scaled to [OUT_WIDTH] x [OUT_HEIGHT] and darkened by [dim] (0..[MAX_DIM])
     * so key labels and the strip stay readable on it. The dim is baked in: the keyboard draws the file as it is.
     */
    fun render(source: Bitmap, crop: PhotoCrop, dim: Float): Bitmap {
        val src = cropRect(source.width, source.height, crop)
        val out = Bitmap.createBitmap(OUT_WIDTH, OUT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(source, src, Rect(0, 0, OUT_WIDTH, OUT_HEIGHT), Paint(Paint.FILTER_BITMAP_FLAG))
        val alpha = (dim.coerceIn(0f, MAX_DIM) * 255f).roundToInt()
        if (alpha > 0) canvas.drawColor(Color.argb(alpha, 0, 0, 0))
        return out
    }

    /**
     * The picture's average color of its top half and of its bottom half, opaque. They become the custom theme's background
     * colors, which every surface that does not draw the picture (panels, the candidate strip) uses.
     */
    fun averageColors(picture: Bitmap): Pair<Int, Int> {
        val small = Bitmap.createScaledBitmap(picture, 24, 16, true)
        val pixels = IntArray(24 * 16)
        small.getPixels(pixels, 0, 24, 0, 0, 24, 16)
        if (small !== picture) small.recycle()
        return averageOf(pixels, 0, 24 * 8) to averageOf(pixels, 24 * 8, 24 * 16)
    }

    internal fun averageOf(pixels: IntArray, from: Int, to: Int): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        for (i in from until to) {
            r += (pixels[i] shr 16) and 0xFF
            g += (pixels[i] shr 8) and 0xFF
            b += pixels[i] and 0xFF
        }
        val n = max(1, to - from)
        return 0xFF000000.toInt() or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    /** A new picture id: not 0 (that means "no photo"), and different for pictures chosen at different moments. */
    fun newId(now: Long = System.currentTimeMillis()): Int = (now and 0xFFFFFFFFL).toInt().let { if (it == 0) 1 else it }

    /** Writes [bitmap] as a JPEG file for [id] in [dir] and returns it. */
    fun writeJpeg(dir: File, id: Int, bitmap: Bitmap): File {
        dir.mkdirs()
        val file = ThemeBackgrounds.file(dir, id)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        return file
    }
}

/**
 * Where the editor keeps the pictures: a draft folder in the cache for a photo chosen but not yet applied, and the folder the
 * keyboard reads for the applied one ([stored], [ThemeBackgrounds.dir]). Choosing a photo only ever writes a draft;
 * [install] moves it to the keyboard's folder, which the host calls only after the reward is verified.
 */
class CustomThemePhotoFiles(private val draftDir: File, private val storedDir: File) {
    /** The picture file for [id]: the draft first, else the applied one; null when neither exists. */
    fun find(id: Int): File? {
        if (id == 0) return null
        return listOf(draftDir, storedDir).map { ThemeBackgrounds.file(it, id) }.firstOrNull { it.isFile }
    }

    /**
     * Stores the processed [bitmap] as a draft and returns its new id. The id is never one a stored picture already has
     * (two pictures saved within the same millisecond would otherwise share the clock's id, and the keyboard, which keys
     * its decoded picture by id, would keep drawing the old one). Earlier drafts are deleted, except [keep]: the picture of
     * a design whose rewarded ad is still being verified, which [install] needs once the reward arrives.
     */
    fun saveDraft(bitmap: Bitmap, keep: Int = 0): Int {
        var id = ThemePhotos.newId()
        while (id == 0 || find(id) != null) id++
        ThemeBackgrounds.prune(draftDir, keep = keep)
        ThemePhotos.writeJpeg(draftDir, id, bitmap)
        return id
    }

    /**
     * Makes picture [id] the applied one: copies the draft into the keyboard's folder (a no-op when it is already there),
     * then deletes every other picture there and the drafts. False when the picture exists nowhere, so the caller does not
     * save a spec that points at nothing.
     */
    fun install(id: Int): Boolean {
        if (id == 0) {
            ThemeBackgrounds.prune(storedDir, keep = 0)
            ThemeBackgrounds.prune(draftDir, keep = 0)
            return true
        }
        val target = ThemeBackgrounds.file(storedDir, id)
        if (!target.isFile) {
            val draft = ThemeBackgrounds.file(draftDir, id)
            if (!draft.isFile) return false
            storedDir.mkdirs()
            val temp = File(storedDir, target.name + ".tmp")
            draft.copyTo(temp, overwrite = true)
            if (!temp.renameTo(target)) {
                temp.delete()
                return false
            }
        }
        ThemeBackgrounds.prune(storedDir, keep = id)
        ThemeBackgrounds.prune(draftDir, keep = 0)
        return true
    }

    /** Drops the unapplied drafts (the editor was left without applying), except [keep] (a design still being paid for). */
    fun discardDrafts(keep: Int = 0) = ThemeBackgrounds.prune(draftDir, keep = keep)

    companion object {
        fun of(context: Context) = CustomThemePhotoFiles(File(context.cacheDir, "custom_theme_draft"), ThemeBackgrounds.dir(context))
    }
}
