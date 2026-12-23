package com.qalsmartkeyboard.ime.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Where the custom theme's photo lives and how the keyboard reads it. The editor (in the app) crops, dims and scales the
 * picture before it stores it, so what is here is exactly what the keyboard draws: no crop or dim settings exist on this
 * side. A file's name carries its id (`bg-<8 hex>.jpg`), so a new picture is a new file and the cache never goes stale.
 * Local files only: nothing here touches the network.
 */
object ThemeBackgrounds {
    const val DIR_NAME = "custom_theme"

    /** The folder of the stored (applied) picture. */
    fun dir(context: Context): File = File(context.filesDir, DIR_NAME)

    fun fileName(id: Int): String = "bg-%08x.jpg".format(id)

    fun file(dir: File, id: Int): File = File(dir, fileName(id))

    /** Deletes every picture in [dir] except the one with id [keep] (pass 0 to delete them all). */
    fun prune(dir: File, keep: Int) {
        val keepName = if (keep != 0) fileName(keep) else null
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("bg-") && f.name.endsWith(".jpg") && f.name != keepName) f.delete()
        }
    }

    /** The picture in [file], or null when it is missing or not a readable image (the keyboard then draws the colors). */
    fun decode(file: File): Bitmap? = try {
        if (file.isFile) BitmapFactory.decodeFile(file.path) else null
    } catch (_: OutOfMemoryError) {
        null
    }

    @Volatile private var cachedId = 0
    @Volatile private var cached: Bitmap? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** The picture for [id] if it is already in memory; no disk access. */
    fun cachedBitmap(id: Int): Bitmap? = if (id != 0 && id == cachedId) cached else null

    /**
     * Makes the picture for [id] available: [onReady] runs on the main thread, at once when it is cached, otherwise after
     * a background decode (with null when the file is gone or unreadable). Only the latest picture is kept in memory.
     */
    fun load(context: Context, id: Int, onReady: (Bitmap?) -> Unit) {
        if (id == 0) {
            onReady(null)
            return
        }
        cachedBitmap(id)?.let {
            onReady(it)
            return
        }
        val dir = dir(context.applicationContext)
        Thread({
            val bitmap = decode(file(dir, id))
            if (bitmap != null) {
                cached = bitmap
                cachedId = id
            }
            main.post { onReady(bitmap) }
        }, "qal-theme-photo").start()
    }
}
