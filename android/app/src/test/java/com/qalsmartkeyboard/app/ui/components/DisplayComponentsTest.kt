package com.qalsmartkeyboard.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** StatusCard, ZekeyBadge, EmptyState, Meter and ZekeyBottomSheet: semantics, 200% font scale and dark mode. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class DisplayComponentsTest {
    @get:Rule val compose = createComposeRule()

    // ---------------------------------------------------------------- StatusCard

    @Test fun successCardIsOneStopReadAsSuccess() {
        compose.showThemed { StatusCard(ZekeyStatus.Success, "Keyboard enabled", body = "Zekey is ready.") }
        compose.onNode(hasText("Keyboard enabled") and hasText("Zekey is ready.") and hasContentDescription("Success")).assertIsDisplayed()
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test fun warningCardIsReadAsWarningAndItsActionIsItsOwnButton() {
        var clicks = 0
        compose.showThemed {
            StatusCard(ZekeyStatus.Warning, "Microphone is off", body = "Allow it to dictate.", actionLabel = "Open settings", onAction = { clicks++ })
        }
        compose.onNode(hasContentDescription("Warning") and hasText("Microphone is off")).assertIsDisplayed()
        compose.onNode(hasText("Open settings") and hasClickAction()).performClick()
        assertEquals(1, clicks)
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    @Test fun cardTitleAndBodyWrapAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) {
            StatusCard(ZekeyStatus.Warning, LONG_TEXT, body = LONG_TEXT, actionLabel = "Fix it", onAction = {})
        }
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true)[0].assertIsDisplayed().assertTextNotClipped()
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true)[1].assertIsDisplayed().assertTextNotClipped()
        compose.onNode(hasText("Fix it") and hasClickAction()).assertIsDisplayed()
    }

    @Test fun statusCardRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            Column {
                StatusCard(ZekeyStatus.Success, "Done")
                StatusCard(ZekeyStatus.Warning, "Careful")
            }
        }
        probe.assertDark()
        compose.onNodeWithText("Done").assertIsDisplayed()
        compose.onNodeWithText("Careful").assertIsDisplayed()
    }

    // ---------------------------------------------------------------- Badge

    private fun label(id: Int) = context().getString(id)

    @Test fun everyBadgeShowsItsStringResource() {
        compose.showThemed {
            Column {
                ZekeyBadgeKind.entries.forEach { ZekeyBadge(it) }
            }
        }
        listOf(R.string.zk_badge_free, R.string.zk_badge_one_ad, R.string.zk_badge_in_use, R.string.zk_badge_ai, R.string.zk_badge_recommended)
            .forEach { compose.onNodeWithText(label(it)).assertIsDisplayed() }
        assertEquals("\u25b6 1 ad", label(R.string.zk_badge_one_ad))
    }

    @Test fun badgeIsNotInteractive() {
        compose.showThemed { ZekeyBadge(ZekeyBadgeKind.Recommended) }
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test fun badgeKeepsItsTextAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) { ZekeyBadge(ZekeyBadgeKind.OneAd) }
        compose.onNodeWithText(label(R.string.zk_badge_one_ad), useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
    }

    @Test fun badgeRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            ZekeyBadge(ZekeyBadgeKind.Ai)
        }
        probe.assertDark()
        compose.onNodeWithText(label(R.string.zk_badge_ai)).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- EmptyState

    @Test fun emptyStateHasAHeadingAndUpToTwoActions() {
        var primary = 0
        var secondary = 0
        compose.showThemed {
            EmptyState(
                icon = ZekeyIcons.Warning.painter(),
                title = "No passwords yet",
                body = "Passwords you save appear here.",
                primaryAction = ZekeyAction("Add password") { primary++ },
                secondaryAction = ZekeyAction("Import") { secondary++ },
            )
        }
        compose.onNode(hasText("No passwords yet") and hasText("Passwords you save appear here.")).assertIsDisplayed()
        compose.onAllNodes(hasClickAction()).assertCountEquals(2)
        compose.onNode(hasText("Add password") and hasClickAction()).performClick()
        compose.onNode(hasText("Import") and hasClickAction()).performClick()
        assertEquals(1, primary)
        assertEquals(1, secondary)
    }

    @Test fun emptyStateWithoutActionsHasNoButtons() {
        compose.showThemed { EmptyState(icon = ZekeyIcons.Warning.painter(), title = "Nothing here") }
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
        compose.onNodeWithText("Nothing here").assertIsDisplayed()
    }

    @Test fun emptyStateWrapsAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) {
            EmptyState(
                icon = ZekeyIcons.Warning.painter(),
                title = LONG_TEXT,
                body = LONG_TEXT,
                primaryAction = ZekeyAction("Try again") {},
                secondaryAction = ZekeyAction("Go back") {},
            )
        }
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true)[0].assertIsDisplayed().assertTextNotClipped()
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true)[1].assertIsDisplayed().assertTextNotClipped()
        compose.onNode(hasText("Try again") and hasClickAction()).assertIsDisplayed()
        compose.onNode(hasText("Go back") and hasClickAction()).assertIsDisplayed()
    }

    @Test fun emptyStateRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            EmptyState(icon = ZekeyIcons.Warning.painter(), title = "Dark", primaryAction = ZekeyAction("Go") {})
        }
        probe.assertDark()
        compose.onNodeWithText("Dark").assertIsDisplayed()
    }

    // ---------------------------------------------------------------- Meter

    @Test fun meterIsOneProgressNodeReadAsTwelveOfFifty() {
        compose.showThemed { Meter(12, 50, label = "Translations today") }
        val meter = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        meter.assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(12f, 0f..50f)))
        meter.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "12 of 50"))
        meter.assert(hasContentDescription("Translations today"))
        compose.onNodeWithText("12 of 50", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Translations today", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aiMeterHasTheSameSemantics() {
        compose.showThemed { Meter(30, 50, ai = true) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "30 of 50"))
    }

    @Test fun meterClampsAValueAboveTheMax() {
        compose.showThemed { Meter(80, 50) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "50 of 50"))
    }

    @Test fun meterFollowsItsValue() {
        val value = mutableFloatStateOf(1f)
        compose.showThemed { Meter(value.floatValue.toInt(), 10) }
        value.floatValue = 7f
        compose.waitForIdle()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "7 of 10"))
    }

    @Test fun meterTextIsNotClippedAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) { Meter(12, 50, label = LONG_TEXT) }
        compose.onNodeWithText(LONG_TEXT, useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        compose.onNodeWithText("12 of 50", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
    }

    @Test fun meterRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            Meter(5, 10, ai = true, label = "AI credits")
        }
        probe.assertDark()
        compose.onNodeWithText("5 of 10", useUnmergedTree = true).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- BottomSheet

    @Test fun sheetShowsHeadingContentAndActions() {
        var primary = 0
        compose.showThemed {
            ZekeyBottomSheet(
                onDismissRequest = {},
                title = "Use this theme?",
                actions = {
                    ZekeyButton("Not now", {}, variant = ZekeyButtonVariant.Ghost)
                    ZekeyButton("Watch ad", { primary++ })
                },
            ) {
                Text("It costs one ad.")
            }
        }
        compose.onNode(hasText("Use this theme?") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText("It costs one ad.").assertIsDisplayed()
        compose.onNode(hasText("Watch ad") and hasClickAction()).performClick()
        assertEquals(1, primary)
        compose.onNode(hasText("Not now") and hasClickAction()).assertIsDisplayed()
    }

    @Test fun sheetWithoutActionsStillShowsItsTitleAtDark200Percent() {
        val probe = TokenProbe()
        compose.showThemed(dark = true, fontScale = 2f) {
            ProbeTokens(probe)
            ZekeyBottomSheet(onDismissRequest = {}, title = LONG_TEXT) { Text("Body") }
        }
        probe.assertDark()
        compose.onNodeWithText(LONG_TEXT, useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
    }
}
