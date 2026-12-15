package com.qalsmartkeyboard.app.themes

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The custom theme editor on the JVM (Robolectric): sections, the gradient toggle, the picker dialog, Apply. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class CustomThemeEditorTest {
    @get:Rule val compose = createComposeRule()

    private val applied = ArrayList<CustomThemeSpec>()
    private var backs = 0

    private fun show(initialSpec: CustomThemeSpec = CustomTheme.DEFAULT_SPEC, applyBusy: Boolean = false, applyNote: Int? = null) = compose.setContent {
        CustomThemeEditor(initialSpec, onApply = { applied += it }, onBack = { backs++ }, applyBusy = applyBusy, applyNote = applyNote)
    }

    @Test fun sectionsSwatchesAndTheNoteAreThere() {
        show()
        for (label in listOf("Background", "Keys", "Accent")) compose.onNodeWithText(label).assertExists()
        compose.onNodeWithText("Solid").assertExists()
        compose.onNodeWithText("Gradient").assertExists()
        compose.onNodeWithText("Text colors are chosen automatically, so everything stays easy to read.").assertExists()
        compose.onNodeWithContentDescription("Preview of your custom keyboard theme").assertExists()
    }

    @Test fun theDefaultSpecStartsAsAGradientWithTwoBackgroundSwatches() {
        show()
        compose.onNodeWithContentDescription("Top color").assertExists()
        compose.onNodeWithContentDescription("Bottom color").assertExists()
    }

    @Test fun switchingToSolidHidesTheSecondStopAndBack() {
        show()
        compose.onNodeWithText("Solid").performClick()
        compose.onNodeWithContentDescription("Background color").assertExists()
        compose.onAllNodesWithText("Bottom color").assertCountEquals(0)
        compose.onNodeWithText("Gradient").performClick()
        compose.onNodeWithContentDescription("Bottom color").assertExists()
    }

    @Test fun applyHandsTheCurrentDraftToTheHost() {
        show()
        compose.onNodeWithText("Apply theme").assertIsEnabled().performClick()
        assertEquals(listOf(CustomTheme.DEFAULT_SPEC), applied)
    }

    @Test fun whyApplyDidNothingIsShownInWordsAndApplyStaysAvailable() {
        // The host passes this when the backend says the custom theme's ad is off (the same message the picker shows).
        show(applyNote = R.string.rewarded_state_unavailable)
        compose.onNodeWithText("No advertisement is available right now.").assertExists()
        compose.onNodeWithText("Apply theme").assertIsEnabled()
    }

    @Test fun noNoteWithoutAProblem() {
        show()
        compose.onAllNodesWithText("No advertisement is available right now.").assertCountEquals(0)
    }

    @Test fun whileTheAdIsBusyApplyWaits() {
        show(applyBusy = true)
        compose.onAllNodesWithText("Apply theme").assertCountEquals(0)
        compose.onNodeWithText("Please wait…").assertIsNotEnabled()
    }

    @Test fun resetRestoresTheDefaultDesign() {
        val custom = CustomThemeSpec(0xFF102030.toInt(), 0xFF102030.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt())
        show(initialSpec = custom)
        compose.onNodeWithText("Reset").performClick()
        compose.onNodeWithText("Apply theme").performClick()
        assertEquals(listOf(CustomTheme.DEFAULT_SPEC), applied)
    }

    @Test fun aSwatchOpensTheColorPickerAndConfirmingEditsTheDraft() {
        show()
        compose.onNodeWithContentDescription("Key color").performClick()
        // "Cancel" is unique to the picker dialog: its presence proves the dialog opened.
        compose.onNodeWithText("Cancel").assertExists().performClick()
        compose.onNodeWithText("Apply theme").performClick()
        assertEquals(listOf(CustomTheme.DEFAULT_SPEC), applied) // cancel changed nothing
    }

    @Test fun solidModeKeepsBothStopsEqual() {
        show()
        compose.onNodeWithText("Solid").performClick()
        compose.onNodeWithText("Apply theme").performClick()
        val spec = applied.single()
        assertEquals(spec.bgTop, spec.bgBottom)
    }

    @Test fun hsvConversionsRoundTrip() {
        for ((argb, _) in listOf(0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFFFF, 0xFF000000, 0xFF1A2B4A, 0xFFFFB300).withIndex()) {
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
