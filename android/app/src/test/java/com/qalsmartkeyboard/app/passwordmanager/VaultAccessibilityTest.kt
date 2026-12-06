package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TalkBack basics of the shared vault pieces and the new screens, checked from code (package H, R3-14): every field and
 * control has a name, headings are marked, a switch row or radio row is one focus stop with its state, touch targets are at
 * least 48dp, and a problem is announced and not shown by colour alone. What TalkBack actually says needs a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultAccessibilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun heightDp(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().touchBoundsInRoot.height / compose.density.density
    private fun widthDp(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().touchBoundsInRoot.width / compose.density.density
    private fun assertTarget(what: String, node: SemanticsNodeInteraction) {
        assertTrue("$what is ${widthDp(node)} x ${heightDp(node)}dp", widthDp(node) >= 48f && heightDp(node) >= 48f)
    }
    private fun has(key: androidx.compose.ui.semantics.SemanticsPropertyKey<*>) = SemanticsMatcher.keyIsDefined(key)

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { VaultBackdrop { content() } }
        compose.waitForIdle()
    }

    // ------------------------------------------------------------------ names

    @Test fun everyFieldHasItsLabelInTheFieldItselfPasswordFieldsToo() {
        show {
            Column {
                VaultInput("", {}, "Website name")
                VaultPasswordInput("Master password", "", {}, visible = false) {}
            }
        }
        compose.onNode(hasSetTextAction() and hasText("Website name")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("Master password")).assertExists()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(2)
    }

    @Test fun theShowPasswordButtonSaysWhatItDoesAndIsATouchTarget() {
        show { VaultPasswordInput("Pw", "x", {}, visible = false) {} }
        assertTarget("show password", compose.onNodeWithContentDescription(str(R.string.pm_show_password)))
    }

    @Test fun theClearSearchButtonIsNamedAndBigEnough() {
        show { VaultSearchInput("abc", {}, "Search") }
        assertTarget("clear search", compose.onNodeWithContentDescription(str(R.string.pm_clear_search)))
    }

    @Test fun theBackButtonIsNamedAndTheTitleIsAHeading() {
        show { VaultHeader("Settings", {}) }
        assertTarget("back", compose.onNodeWithContentDescription(str(R.string.pm_back)))
        compose.onNodeWithText("Settings").assert(has(SemanticsProperties.Heading))
    }

    @Test fun theEmptyStateTitleIsAHeadingAndItsButtonsAreTargets() {
        show { VaultEmptyState("Nothing yet", "Add one", "Add password", {}, "Import", {}) }
        compose.onNodeWithText("Nothing yet").assert(has(SemanticsProperties.Heading))
        assertTarget("primary", compose.onNode(hasText("Add password") and hasClickAction()))
        assertTarget("secondary", compose.onNode(hasText("Import") and hasClickAction()))
    }

    // ------------------------------------------------------------------ state without colour

    @Test fun anErrorBannerIsAnnouncedAndItsWordsCarryTheMeaning() {
        show { VaultErrorBanner("Wrong password") }
        compose.onNodeWithText("Wrong password").assertExists()
        compose.onAllNodes(has(SemanticsProperties.LiveRegion)).assertCountEquals(1)
    }

    @Test fun aChecklistItemSaysDoneOrNotDoneInWords() {
        show {
            Column {
                VaultChecklistItem("12 characters", true)
                VaultChecklistItem("A number", false)
            }
        }
        compose.onNode(hasText("12 characters")).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.pm_check_done)))
        compose.onNode(hasText("A number")).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.pm_check_not_done)))
    }

    @Test fun aSwitchRowIsOneFocusStopWithTheSwitchRoleAndA48dpTarget() {
        var value = false
        show { VaultSwitchRow("Use symbols", value, { value = it }, subtitle = "Adds ! and #") }
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        val row = compose.onNode(isToggleable())
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        assertTarget("switch row", row)
        row.performClick()
        compose.waitForIdle()
        assertTrue(value)
    }

    @Test fun theSegmentedControlHasOneSelectableTargetPerOptionAndTheRoleItIsGiven() {
        show {
            Column {
                VaultSegmentedControl(listOf("Master password", "Recovery key", "A very long translated label that must wrap"), 0) {}
                VaultSegmentedControl(listOf("1 minute", "5 minutes"), 1, role = Role.RadioButton) {}
            }
        }
        compose.onAllNodes(isSelectable()).assertCountEquals(5)
        for (i in 0 until 5) assertTarget("segment $i", compose.onAllNodes(isSelectable())[i])
        compose.onAllNodes(isSelectable())[0].assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        compose.onAllNodes(isSelectable())[3].assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onAllNodes(isSelectable())[0].assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onAllNodes(isSelectable())[1].assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test fun aNavigationRowAndButtonsAreTargets() {
        show {
            Column {
                VaultNavRow("Set up quick access", "Autofill and more") {}
                VaultPrimaryButton("Save") {}
                VaultSecondaryButton("Cancel") {}
            }
        }
        assertTarget("nav row", compose.onNode(hasText("Set up quick access") and hasClickAction()))
        assertTarget("primary", compose.onNode(hasText("Save") and hasClickAction()))
        assertTarget("secondary", compose.onNode(hasText("Cancel") and hasClickAction()))
    }

    @Test fun aDialogTextButtonIsATarget() {
        show { VaultConfirmDialog("Delete?", "It is gone.", "Delete", destructive = true, onConfirm = {}, onDismiss = {}) }
        assertTarget("confirm", compose.onNode(hasText("Delete") and hasClickAction()))
        assertTarget("cancel", compose.onNode(hasText(str(R.string.pm_cancel)) and hasClickAction()))
    }

    // ------------------------------------------------------------------ the generator and the picker

    @Test fun theGeneratorsControlsAreNamedAndLargeEnough() {
        show { PasswordGeneratorDialog({ "Abcdefghijkl1" }, PasswordGenerator.Options(length = 20), {}, {}, {}) }
        assertTarget("shorter", compose.onNodeWithContentDescription(str(R.string.pm_length_shorter)))
        assertTarget("longer", compose.onNodeWithContentDescription(str(R.string.pm_length_longer)))
        assertTarget("close", compose.onNodeWithContentDescription(str(R.string.pm_close)))
        assertTarget("new password", compose.onNodeWithContentDescription(str(R.string.pm_regenerate)))
        assertTarget("copy", compose.onNodeWithContentDescription(str(R.string.pm_copy)))
        // The slider is named by its current length instead of reading as an unnamed bar.
        compose.onNodeWithContentDescription(str(R.string.pm_length, 20)).assertExists()
        // Five options, each a single toggleable row.
        compose.onAllNodes(isToggleable()).assertCountEquals(5)
        for (i in 0 until 5) assertTarget("option $i", compose.onAllNodes(isToggleable())[i])
        assertTarget("use", compose.onNode(hasText(str(R.string.pm_use_this_password)) and hasClickAction()))
    }

    @Test fun theCategoryPickerIsOneRadioPerCategoryAndTheCurrentOneIsSelected() {
        val current = VaultEntryPayload.Category.entries.first()
        show { CategoryPickerDialog(current, {}, {}) }
        val rows = compose.onAllNodes(isSelectable())
        rows.assertCountEquals(VaultEntryPayload.Category.entries.size)
        for (i in VaultEntryPayload.Category.entries.indices) {
            assertTarget("category $i", rows[i])
            rows[i].assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        }
        rows[0].assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rows[1].assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
        assertEquals(1, (0 until VaultEntryPayload.Category.entries.size).count { i ->
            rows[i].fetchSemanticsNode().config[SemanticsProperties.Selected]
        })
    }
}
