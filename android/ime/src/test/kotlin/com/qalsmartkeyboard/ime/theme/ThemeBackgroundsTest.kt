package com.qalsmartkeyboard.ime.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The photo store's file naming and pruning (decoding is exercised on the device and in the app's tests). */
class ThemeBackgroundsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aFileNameCarriesTheIdAsEightHexDigits() {
        assertEquals("bg-0000002a.jpg", ThemeBackgrounds.fileName(42))
        assertEquals("bg-f0000001.jpg", ThemeBackgrounds.fileName(0xF0000001.toInt()))
    }

    @Test fun pruneKeepsOnlyTheNamedPicture() {
        val dir = folder.newFolder("custom_theme")
        for (id in listOf(1, 2, 3)) ThemeBackgrounds.file(dir, id).writeText("x")
        val other = java.io.File(dir, "notes.txt").also { it.writeText("keep") }
        ThemeBackgrounds.prune(dir, keep = 2)
        assertFalse(ThemeBackgrounds.file(dir, 1).exists())
        assertTrue(ThemeBackgrounds.file(dir, 2).exists())
        assertFalse(ThemeBackgrounds.file(dir, 3).exists())
        assertTrue(other.exists()) // only pictures are touched
        ThemeBackgrounds.prune(dir, keep = 0)
        assertFalse(ThemeBackgrounds.file(dir, 2).exists())
    }

    @Test fun aMissingPictureIsNotAnError() {
        assertNull(ThemeBackgrounds.cachedBitmap(0))
        assertNull(ThemeBackgrounds.cachedBitmap(12345))
        ThemeBackgrounds.prune(java.io.File(folder.root, "absent"), keep = 1) // no folder: nothing to do
    }
}
