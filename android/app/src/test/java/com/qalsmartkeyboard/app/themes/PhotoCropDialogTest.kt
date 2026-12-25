package com.qalsmartkeyboard.app.themes

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.ui.components.showThemed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The crop-and-dim step on the JVM: its controls, and what Use photo hands back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp", application = Application::class)
class PhotoCropDialogTest {
    @get:Rule val compose = createComposeRule()

    private val photo = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
    private val confirmed = ArrayList<Pair<PhotoCrop, Float>>()
    private var cancels = 0

    private fun show() = compose.showThemed { PhotoCropDialog(photo, onCancel = { cancels++ }, onConfirm = { c, d -> confirmed += c to d }) }

    @Test fun theStepShowsItsFrameAndControls() {
        show()
        compose.onNodeWithText("Crop and dim").assertExists()
        compose.onNodeWithContentDescription("Photo crop frame. Drag to move the photo.").assertExists()
        compose.onNodeWithTag(CROP_ZOOM_TAG).assertExists()
        compose.onNodeWithTag(CROP_DIM_TAG).assertExists()
        compose.onNodeWithTag(CROP_USE_TAG).assertExists()
    }

    @Test fun usePhotoHandsBackTheDefaultCropAndTheDefaultDim() {
        show()
        compose.onNodeWithTag(CROP_USE_TAG).performClick()
        val (crop, dim) = confirmed.single()
        assertEquals(PhotoCrop(), crop)
        assertEquals(ThemePhotos.DEFAULT_DIM, dim, 0.0001f)
        assertTrue(dim in 0f..ThemePhotos.MAX_DIM)
    }

    @Test fun cancelHandsBackNothing() {
        show()
        compose.onNodeWithTag(CROP_CANCEL_TAG).performClick()
        assertEquals(1, cancels)
        assertTrue(confirmed.isEmpty())
    }
}
