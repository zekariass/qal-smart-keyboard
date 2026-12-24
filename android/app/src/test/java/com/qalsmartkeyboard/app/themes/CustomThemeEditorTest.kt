package com.qalsmartkeyboard.app.themes

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.showThemed
import com.qalsmartkeyboard.ime.theme.CustomKeyStyle
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The custom theme editor on the JVM (Robolectric): the three steps, the cost on the button, the photo tab, and what Save hands the host. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp", application = Application::class)
class CustomThemeEditorTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val applied = ArrayList<CustomThemeSpec>()
    private var backs = 0

    private fun files() = CustomThemePhotoFiles(folder.newFolder("draft"), folder.newFolder("stored"))

    private fun show(
        initialSpec: CustomThemeSpec = CustomTheme.DEFAULT_SPEC,
        applyBusy: Boolean = false,
        status: SheetStatus? = null,
        costsAd: (CustomThemeSpec) -> Boolean = { true },
        photos: CustomThemePhotoFiles = files(),
    ) = compose.showThemed {
        CustomThemeEditor(initialSpec, onApply = { applied += it }, onBack = { backs++ }, applyBusy = applyBusy, status = status, costsAd = costsAd, photos = photos)
    }

    private fun save() = compose.onNodeWithTag(CUSTOM_SAVE_TAG)

    @Test fun theThreeStepsAreThere() {
        show()
        for (label in listOf("BACKGROUND", "KEYS", "KEY STYLE", "Color", "Gradient", "Photo", "Filled", "Outline", "No border")) {
            compose.onNodeWithText(label).assertExists()
        }
        compose.onNodeWithContentDescription("Preview of your custom keyboard theme").assertExists()
        // The retired "text color" and "accent" steps are not on the screen: text color is derived.
        compose.onAllNodesWithText("Accent").assertCountEquals(0)
    }

    @Test fun theCostIsOnTheSaveButtonWhenTheSaveCostsAnAd() {
        show(costsAd = { true })
        compose.onNodeWithText("Save and apply · ▶ 1 ad").assertExists()
    }

    @Test fun thereIsNoCostOnTheButtonForPremiumOrAnUnchangedDesign() {
        show(costsAd = { false })
        compose.onNodeWithText("Save and apply").assertExists()
        compose.onAllNodesWithText("Save and apply · ▶ 1 ad").assertCountEquals(0)
    }

    @Test fun theButtonIsPricedForTheDraftOnScreen() {
        // The host's rule decides per draft: here only a gradient costs, so switching to a solid color drops the cost.
        show(costsAd = { it.bgTop != it.bgBottom })
        compose.onNodeWithText("Save and apply · ▶ 1 ad").assertExists()
        compose.onNodeWithText("Color").performClick()
        compose.onNodeWithText("Save and apply").assertExists()
        compose.onAllNodesWithText("Save and apply · ▶ 1 ad").assertCountEquals(0)
    }

    @Test fun saveHandsTheCurrentDraftToTheHost() {
        show()
        save().assertIsEnabled().performClick()
        assertEquals(listOf(CustomTheme.DEFAULT_SPEC), applied)
    }

    @Test fun theDefaultSpecStartsAsAGradientWithTwoStopSwatches() {
        show()
        compose.onNodeWithContentDescription("Top color").assertExists()
        compose.onNodeWithContentDescription("Bottom color").assertExists()
    }

    @Test fun theColorTabHidesTheSecondStopAndSavesASolidBackground() {
        show()
        compose.onNodeWithText("Color").performClick()
        compose.onAllNodesWithText("Bottom color").assertCountEquals(0)
        save().performClick()
        val spec = applied.single()
        assertEquals(spec.bgTop, spec.bgBottom)
        compose.onNodeWithText("Gradient").performClick()
        compose.onNodeWithContentDescription("Bottom color").assertExists()
    }

    @Test fun aGradientPresetSetsBothStops() {
        show()
        compose.onNodeWithContentDescription("Gradient 2").performClick()
        save().performClick()
        val (top, bottom) = GRADIENT_PRESETS[1]
        assertEquals(top, applied.single().bgTop)
        assertEquals(bottom, applied.single().bgBottom)
    }

    @Test fun aKeyColorPresetAndAKeyStyleReachTheSavedSpec() {
        show()
        compose.onNodeWithContentDescription("Key color 5").performClick()
        compose.onNodeWithText("Outline").performClick()
        save().performClick()
        assertEquals(KEY_PRESETS[4], applied.single().key)
        assertEquals(CustomKeyStyle.OUTLINE, applied.single().keyStyle)
        assertEquals(0, applied.single().photoId)
    }

    @Test fun theAccentIsKeptEvenThoughItHasNoStep() {
        val custom = CustomTheme.DEFAULT_SPEC.copy(accent = 0xFF00AA55.toInt())
        show(initialSpec = custom)
        save().performClick()
        assertEquals(0xFF00AA55.toInt(), applied.single().accent)
    }

    @Test fun aKeyColorSwatchOpensThePickerAndCancelChangesNothing() {
        show()
        compose.onNodeWithContentDescription("Key color").performScrollTo().performClick()
        // "Cancel" is unique to the picker dialog: its presence proves the dialog opened.
        compose.onNodeWithText("Cancel").assertExists().performClick()
        save().performClick()
        assertEquals(listOf(CustomTheme.DEFAULT_SPEC), applied)
    }

    @Test fun thePhotoTabNeedsAPhotoBeforeItCanSave() {
        show()
        compose.onNodeWithText("Photo").performClick()
        compose.onNodeWithTag(CUSTOM_PHOTO_BUTTON_TAG).assertExists()
        compose.onNodeWithText("Choose photo").assertExists()
        compose.onNodeWithText("Your photo is cropped and dimmed first, so the keys stay readable.").assertExists()
        save().assertIsNotEnabled()
        save().performClick()
        assertTrue(applied.isEmpty())
    }

    @Test fun anAppliedPhotoReopensOnThePhotoTabAndSavesWithItsId() {
        val photos = files()
        val id = photos.saveDraft(Bitmap.createBitmap(ThemePhotos.OUT_WIDTH / 6, ThemePhotos.OUT_HEIGHT / 6, Bitmap.Config.ARGB_8888))
        val spec = CustomTheme.DEFAULT_SPEC.copy(photoId = id)
        show(initialSpec = spec, photos = photos)
        compose.onNodeWithText("Change photo").assertExists()
        save().assertIsEnabled().performClick()
        assertEquals(id, applied.single().photoId)
        assertEquals(spec, applied.single())
    }

    @Test fun leavingThePhotoTabSavesWithoutAPhoto() {
        val photos = files()
        val id = photos.saveDraft(Bitmap.createBitmap(10, 6, Bitmap.Config.ARGB_8888))
        show(initialSpec = CustomTheme.DEFAULT_SPEC.copy(photoId = id), photos = photos)
        compose.onNodeWithText("Gradient").performClick()
        save().performClick()
        assertEquals(0, applied.single().photoId)
    }

    @Test fun theAdFlowsLineIsShownAboveTheButton() {
        show(status = SheetStatus(R.string.themes_sheet_no_ad, isError = true))
        compose.onNodeWithText("No ad right now — try again later. Your theme has not changed.").assertExists()
        save().assertIsEnabled()
    }

    @Test fun whileTheAdIsBusyTheButtonIgnoresTaps() {
        show(applyBusy = true)
        save().performClick()
        assertTrue(applied.isEmpty())
    }

    // ---------------------------------------------------------------- while the apply is busy (review fix 2)

    @Test fun whileTheApplyIsBusyThePhotoButtonAndTheBackgroundChoicesWait() {
        val photos = files()
        val id = photos.saveDraft(Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888))
        val spec = CustomTheme.DEFAULT_SPEC.copy(photoId = id)
        show(initialSpec = spec, applyBusy = true, photos = photos)
        compose.onNodeWithTag(CUSTOM_PHOTO_BUTTON_TAG).assertIsNotEnabled()
        // The background tabs do not switch either: the photo being paid for stays on screen.
        compose.onNodeWithText("Gradient").performClick()
        compose.onNodeWithTag(CUSTOM_PHOTO_BUTTON_TAG).assertExists()
        compose.onNodeWithContentDescription("Key color 5").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithContentDescription("Key color").performScrollTo().assertIsNotEnabled().performClick()
        compose.onAllNodesWithText("Cancel").assertCountEquals(0) // no colour picker opened
    }

    @Test fun whileTheApplyIsBusyTheColorsAndTheKeyStyleDoNotChange() {
        show(applyBusy = true)
        compose.onNodeWithContentDescription("Gradient 2").assertIsNotEnabled().performClick()
        compose.onNodeWithContentDescription("Top color").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Key color 5").performScrollTo().performClick()
        compose.onNodeWithText("Outline").performScrollTo().performClick()
        compose.onNodeWithText("Color").performClick()
        compose.onNodeWithContentDescription("Bottom color").assertExists() // still the gradient tab
    }

    @Test fun onceTheApplyEndsTheControlsWorkAgain() {
        show(applyBusy = false)
        compose.onNodeWithContentDescription("Gradient 2").assertIsEnabled()
        compose.onNodeWithContentDescription("Key color 5").performScrollTo().assertIsEnabled()
    }

    @Test fun theFooterNoteIsThere() {
        show()
        compose.onNodeWithText("Your custom theme stays in the gallery.").assertExists()
    }

    @Test fun backIsReported() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun hsvConversionsRoundTrip() {
        for (argb in listOf(0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFFFF, 0xFF000000, 0xFF1A2B4A, 0xFFFFB300)) {
            val hsv = argbToHsv(argb.toInt())
            val back = hsvToArgb(hsv[0], hsv[1], hsv[2])
            fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
            for (shift in listOf(16, 8, 0)) {
                assertTrue("channel $shift of %08X vs %08X".format(argb, back), kotlin.math.abs(ch(argb.toInt(), shift) - ch(back, shift)) <= 1)
            }
        }
        assertEquals(0f, argbToHsv(0xFFFFFFFF.toInt())[1], 0.001f) // white: no saturation
        assertEquals(0f, argbToHsv(0xFF000000.toInt())[2], 0.001f) // black: no value
    }
}
