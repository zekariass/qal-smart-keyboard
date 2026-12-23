package com.qalsmartkeyboard.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ZekeyButton, ZekeyChip, SegmentedControl and SliderCard: semantics, 200% font scale and dark mode. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class ControlsTest {
    @get:Rule val compose = createComposeRule()

    private val density get() = compose.density.density

    // ---------------------------------------------------------------- Button

    @Test fun everyVariantIsAButtonAndClicks() {
        val clicked = mutableListOf<String>()
        compose.showThemed {
            Column {
                ZekeyButtonVariant.entries.forEach { v ->
                    ZekeyButton(v.name, onClick = { clicked += v.name }, variant = v)
                }
            }
        }
        ZekeyButtonVariant.entries.forEach { v ->
            compose.onNode(hasText(v.name))
                .assertHasClickAction()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .performClick()
        }
        assertEquals(ZekeyButtonVariant.entries.map { it.name }, clicked)
    }

    @Test fun sizeMIs48dpAndSizeSIsBetween36And48WithA48dpTouchTarget() {
        compose.showThemed {
            Column {
                ZekeyButton("Medium", {}, size = ZekeyButtonSize.M)
                ZekeyButton("Small", {}, size = ZekeyButtonSize.S)
            }
        }
        val m = compose.onNode(hasText("Medium"))
        val s = compose.onNode(hasText("Small"))
        assertEquals(48f, m.heightDp(), 0.6f)
        assertTrue("S is ${s.heightDp()} dp", s.heightDp() in 35.5f..48.5f)
        assertTrue(m.touchHeightDp(density) >= 47.5f)
        assertTrue(s.touchHeightDp(density) >= 47.5f)
    }

    @Test fun leadingIconDoesNotChangeTheName() {
        compose.showThemed { ZekeyButton("Add", {}, leadingIcon = ZekeyIcons.Check.painter()) }
        compose.onNode(hasText("Add")).assertIsDisplayed()
        compose.onAllNodes(hasContentDescription("Check")).assertCountEquals(0)
    }

    @Test fun disabledButtonIsDisabledAndIgnoresTaps() {
        var clicks = 0
        compose.showThemed { ZekeyButton("Save", { clicks++ }, enabled = false) }
        compose.onNode(hasText("Save")).assertIsNotEnabled().performClick()
        assertEquals(0, clicks)
    }

    @Test fun loadingKeepsTheSizeAnnouncesBusyAndIgnoresTaps() {
        var clicks = 0
        var loading by mutableStateOf(false)
        compose.showThemed { ZekeyButton("Continue", { clicks++ }, loading = loading) }
        val before = compose.onNode(hasText("Continue"))
        val w = before.widthDp()
        val h = before.heightDp()
        loading = true
        compose.waitForIdle()
        val node = compose.onNode(hasText("Continue"))
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Loading"))
        assertEquals(w, node.widthDp(), 0.01f)
        assertEquals(h, node.heightDp(), 0.01f)
        node.performClick()
        assertEquals(0, clicks)
    }

    @Test fun idleButtonHasNoBusyState() {
        compose.showThemed { ZekeyButton("Continue", {}) }
        compose.onNode(hasText("Continue")).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)).assertIsEnabled()
    }

    @Test fun buttonWrapsAndGrowsAt200PercentFontScale() {
        val scale = mutableFloatStateOf(1f)
        compose.showScalable(scale) { ZekeyButton(LONG_TEXT, {}) }
        val normal = compose.onNode(hasClickAction()).heightDp()
        scale.floatValue = 2f
        compose.waitForIdle()
        compose.onNodeWithText(LONG_TEXT, useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        assertTrue(compose.onNode(hasClickAction()).heightDp() > normal)
    }

    @Test fun smallButtonKeepsItsLabelAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) { ZekeyButton("Undo", {}, size = ZekeyButtonSize.S) }
        compose.onNodeWithText("Undo", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        assertTrue(compose.onNode(hasClickAction()).heightDp() >= 36f)
    }

    @Test fun buttonRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            Column { ZekeyButtonVariant.entries.forEach { ZekeyButton(it.name, {}, variant = it) } }
        }
        probe.assertDark()
        ZekeyButtonVariant.entries.forEach { compose.onNode(hasText(it.name)).assertIsDisplayed() }
    }

    // ---------------------------------------------------------------- Chip

    @Test fun chipIsSelectableWithItsSelectedState() {
        var selected by mutableStateOf(false)
        compose.showThemed { ZekeyChip("Light", selected = selected, onClick = { selected = !selected }) }
        val chip = compose.onNode(isSelectable() and hasText("Light"))
        chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertIsNotSelected()
        chip.performClick()
        compose.onNode(isSelectable() and hasText("Light")).assertIsSelected()
        assertTrue(compose.onNode(hasText("Light")).touchHeightDp(density) >= 47.5f)
    }

    @Test fun proChipIsReadAsPro() {
        compose.showThemed { ZekeyChip("Gradient", selected = false, onClick = {}, pro = true) }
        compose.onNode(isSelectable() and hasText("Gradient") and hasContentDescription("Pro")).assertIsDisplayed()
    }

    @Test fun plainChipHasNoProMarker() {
        compose.showThemed { ZekeyChip("Light", selected = true, onClick = {}) }
        compose.onAllNodes(hasContentDescription("Pro")).assertCountEquals(0)
    }

    @Test fun disabledChipIsDisabled() {
        compose.showThemed { ZekeyChip("Light", selected = false, onClick = {}, enabled = false) }
        compose.onNode(hasText("Light")).assertIsNotEnabled()
    }

    @Test fun chipGrowsAndKeepsItsTextAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) { ZekeyChip("Ethiopian", selected = true, onClick = {}, pro = true) }
        compose.onNodeWithText("Ethiopian", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        assertTrue(compose.onNode(isSelectable()).heightDp() > 36f)
    }

    @Test fun chipRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            ZekeyChip("Dark", selected = true, onClick = {}, pro = true)
        }
        probe.assertDark()
        compose.onNode(hasText("Dark")).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- SegmentedControl

    @Test fun segmentsAreRadioButtonsWithOneSelected() {
        var index by mutableStateOf(0)
        compose.showThemed { SegmentedControl(listOf("Western", "Ethiopic"), index, { index = it }) }
        compose.onNode(hasText("Western")).assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onNode(hasText("Ethiopic")).assertIsNotSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onAllNodes(isSelectable()).assertCountEquals(2)
        compose.onNode(hasText("Ethiopic")).performClick()
        assertEquals(1, index)
        compose.onNode(hasText("Ethiopic")).assertIsSelected()
        compose.onNode(hasText("Western")).assertIsNotSelected()
    }

    @Test fun segmentsAreAtLeast40dpInsideA48dpTrack() {
        compose.showThemed { SegmentedControl(listOf("A", "B", "C", "D"), 2, {}) }
        listOf("A", "B", "C", "D").forEach { assertTrue(compose.onNode(hasText(it)).heightDp() >= 39.5f) }
    }

    @Test fun disabledSegmentsIgnoreTaps() {
        var picked = -1
        compose.showThemed { SegmentedControl(listOf("One", "Two"), 0, { picked = it }, enabled = false) }
        compose.onNode(hasText("Two")).assertIsNotEnabled().performClick()
        assertEquals(-1, picked)
    }

    @Test fun segmentsWrapAtTheSameHeightAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) {
            SegmentedControl(listOf("Western numerals", "Ethiopic numerals"), 0, {})
        }
        compose.onNodeWithText("Western numerals", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        compose.onNodeWithText("Ethiopic numerals", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        assertEquals(compose.onNode(hasText("Western numerals")).heightDp(), compose.onNode(hasText("Ethiopic numerals")).heightDp(), 0.01f)
        assertTrue(compose.onNode(hasText("Western numerals")).heightDp() > 40f)
    }

    @Test fun segmentedControlRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            SegmentedControl(listOf("Light", "Dark"), 1, {})
        }
        probe.assertDark()
        compose.onNode(hasText("Dark")).assertIsSelected()
    }

    // ---------------------------------------------------------------- SliderCard

    @Test fun sliderIsOneProgressNodeWithTitleAndValue() {
        var value by mutableFloatStateOf(0.4f)
        compose.showThemed { SliderCard("Key height", "40%", value, { value = it }, helper = "Taller keys are easier to hit.") }
        val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        slider.assert(hasContentDescription("Key height"))
        slider.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "40%"))
        compose.onNodeWithText("Taller keys are easier to hit.").assertIsDisplayed()
        compose.onNodeWithText("40%").assertIsDisplayed()
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
        assertEquals(0.8f, value, 0.001f)
    }

    @Test fun disabledSliderIsDisabled() {
        compose.showThemed { SliderCard("Volume", "0%", 0f, {}, enabled = false) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertIsNotEnabled()
    }

    @Test fun sliderCardWrapsItsTextAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) {
            SliderCard(LONG_TEXT, "100%", 1f, {}, valueRange = 0f..1f, helper = LONG_TEXT)
        }
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true).onFirst().assertIsDisplayed().assertTextNotClipped()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertIsDisplayed()
    }

    @Test fun sliderCardRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            SliderCard("Dark", "50%", 0.5f, {})
        }
        probe.assertDark()
        compose.onNodeWithText("50%").assertIsDisplayed()
    }

}
