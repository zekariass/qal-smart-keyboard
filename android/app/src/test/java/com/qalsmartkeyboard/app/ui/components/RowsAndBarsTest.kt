package com.qalsmartkeyboard.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ZekeyAppBar, ListRow and GroupedCard: semantics, 200% font scale and dark mode. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class RowsAndBarsTest {
    @get:Rule val compose = createComposeRule()

    private val icon @androidx.compose.runtime.Composable get() = ZekeyIcons.Check.painter()

    // ---------------------------------------------------------------- AppBar

    @Test fun smallBarShowsTheTitleAsAHeadingAndGoesBack() {
        var back = 0
        compose.showThemed { ZekeyAppBar(title = "Keyboard", onBack = { back++ }) }
        compose.onNode(hasText("Keyboard") and isHeading()).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertHasClickAction().assertIsDisplayed().performClick()
        assertEquals(1, back)
        assertTrue(compose.onNodeWithContentDescription("Back").touchHeightDp(compose.density.density) >= 48f)
    }

    @Test fun barWithoutBackHasNoBackButton() {
        compose.showThemed { ZekeyAppBar(title = "Home") }
        compose.onAllNodes(hasContentDescription("Back")).assertCountEquals(0)
    }

    @Test fun twoActionsAreButtonsWithNamesAndClicks() {
        val clicked = mutableListOf<String>()
        compose.showThemed {
            ZekeyAppBar(
                title = "Passwords",
                actions = listOf(
                    ZekeyAppBarAction(icon, "Search") { clicked += "search" },
                    ZekeyAppBarAction(icon, "More") { clicked += "more" },
                ),
            )
        }
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("More").performClick()
        assertEquals(listOf("search", "more"), clicked)
    }

    @Test fun largeBarShowsOneTitleBelowTheBarAndMovesItOnCollapse() {
        var collapsed by mutableStateOf(false)
        compose.showThemed { ZekeyAppBar(title = "Settings", large = true, collapsed = collapsed, onBack = {}) }
        compose.onAllNodesWithText("Settings").assertCountEquals(1)
        val expandedHeight = compose.onNodeWithText("Settings").getUnclippedBoundsInRoot().top
        assertTrue("the expanded title sits below the 64 dp bar", expandedHeight >= 64.dp)
        collapsed = true
        compose.waitForIdle()
        compose.onAllNodesWithText("Settings").assertCountEquals(1)
        assertTrue(compose.onNodeWithText("Settings").getUnclippedBoundsInRoot().top < 64.dp)
    }

    @Test fun barKeepsItsTitleVisibleAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) { ZekeyAppBar(title = "Keyboard", onBack = {}) }
        compose.onNodeWithText("Keyboard", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        assertTrue(compose.onNodeWithContentDescription("Back").touchHeightDp(compose.density.density) >= 48f)
    }

    @Test fun largeBarGrowsAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) { ZekeyAppBar(title = "Keyboard settings", large = true) }
        compose.onNodeWithText("Keyboard settings", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
    }

    @Test fun barRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            ZekeyAppBar(title = "Dark", onBack = {})
        }
        probe.assertDark()
        compose.onNodeWithText("Dark").assertIsDisplayed()
    }

    // ---------------------------------------------------------------- ListRow

    @Test fun chevronRowIsOneClickableNodeWithTitleAndSubtitle() {
        var clicks = 0
        compose.showThemed {
            ListRow("Languages", subtitle = "Amharic, English", leadingIcon = icon, trailing = ListRowTrailing.Chevron, onClick = { clicks++ })
        }
        val row = compose.onNode(hasText("Languages")).assertHasClickAction()
        row.assert(hasText("Amharic, English"))
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onAllNodes(hasText("Languages")).assertCountEquals(1)
        row.performClick()
        assertEquals(1, clicks)
        assertTrue("a row with a subtitle is at least 64 dp", row.heightDp() >= 64f)
    }

    @Test fun rowWithoutSubtitleIsAtLeast56dp() {
        compose.showThemed { ListRow("About", trailing = ListRowTrailing.Chevron, onClick = {}) }
        assertTrue(compose.onNode(hasText("About")).heightDp() >= 56f)
    }

    @Test fun rowWithoutAnActionIsNotClickable() {
        compose.showThemed { ListRow("Version", trailing = ListRowTrailing.Value("1.0")) }
        compose.onNode(hasText("Version")).assert(hasText("1.0")).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test fun toggleRowIsOneSwitchWithItsState() {
        var checked by mutableStateOf(false)
        compose.showThemed {
            ListRow("Key sound", subtitle = "Click on each key", trailing = ListRowTrailing.Toggle(checked) { checked = it })
        }
        val row = compose.onNode(isToggleable())
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        row.assert(hasText("Key sound")).assertIsOff()
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        row.performClick()
        assertTrue(checked)
        compose.onNode(isToggleable()).assertIsOn()
        assertTrue(compose.onNode(isToggleable()).heightDp() >= 64f)
    }

    @Test fun disabledRowCannotBeUsed() {
        var clicks = 0
        compose.showThemed { ListRow("Locked", trailing = ListRowTrailing.Chevron, onClick = { clicks++ }, enabled = false) }
        compose.onNode(hasText("Locked")).assertIsNotEnabled().performClick()
        assertEquals(0, clicks)
    }

    @Test fun enabledRowIsEnabled() {
        compose.showThemed { ListRow("Open", trailing = ListRowTrailing.Chevron, onClick = {}) }
        compose.onNode(hasText("Open")).assertIsEnabled()
    }

    @Test fun valueRowShowsItsValue() {
        compose.showThemed { ListRow("Number style", trailing = ListRowTrailing.Value("Western"), onClick = {}) }
        compose.onNode(hasText("Number style")).assert(hasText("Western"))
    }

    @Test fun dividerStartsAtTheText() {
        assertEquals(16.dp, listRowTextInset(hasLeadingIcon = false))
        assertEquals(16.dp + 36.dp + 12.dp, listRowTextInset(hasLeadingIcon = true))
    }

    @Test fun rowGrowsWhenTheFontScaleGoesTo200Percent() {
        val scale = mutableFloatStateOf(1f)
        compose.showScalable(scale) { ListRow(LONG_TEXT, subtitle = LONG_TEXT, trailing = ListRowTrailing.Chevron, onClick = {}) }
        val normal = compose.onNode(hasClickAction()).heightDp()
        scale.floatValue = 2f
        compose.waitForIdle()
        val big = compose.onNode(hasClickAction()).heightDp()
        assertTrue("row at 200% ($big dp) is taller than at 100% ($normal dp)", big > normal)
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test fun toggleRowAt200PercentKeepsTitleAndSwitchAndGrows() {
        compose.showThemed(fontScale = 2f) {
            ListRow(LONG_TEXT, trailing = ListRowTrailing.Toggle(true) {})
        }
        compose.onNodeWithText(LONG_TEXT, useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
        assertTrue(compose.onNode(isToggleable()).heightDp() > 56f)
        compose.onNode(isToggleable()).assertIsOn()
    }

    @Test fun chevronRowAt200PercentShowsAllTextAndGrows() {
        compose.showThemed(fontScale = 2f) {
            ListRow(LONG_TEXT, subtitle = LONG_TEXT, trailing = ListRowTrailing.Chevron, onClick = {})
        }
        compose.onAllNodesWithText(LONG_TEXT, useUnmergedTree = true).assertCountEquals(2)
        assertTrue("grows beyond the 64 dp minimum", compose.onNode(hasClickAction()).heightDp() > 64f)
    }

    @Test fun rowRendersInDarkMode() {
        val probe = TokenProbe()
        compose.showThemed(dark = true) {
            ProbeTokens(probe)
            ListRow("Dark row", trailing = ListRowTrailing.Chevron, onClick = {})
        }
        probe.assertDark()
        compose.onNode(hasText("Dark row")).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- GroupedCard

    @Test fun cardHeaderIsAHeadingAndRowsStaySeparateNodes() {
        compose.showThemed {
            GroupedCard(header = "General") {
                Column {
                    ListRow("One", trailing = ListRowTrailing.Chevron, onClick = {}, showDivider = true)
                    ListRow("Two", trailing = ListRowTrailing.Chevron, onClick = {})
                }
            }
        }
        compose.onNode(hasText("GENERAL") and isHeading()).assertIsDisplayed()
        compose.onAllNodes(hasClickAction()).assertCountEquals(2)
    }

    @Test fun cardWithoutHeaderHasNoHeading() {
        compose.showThemed { GroupedCard { ListRow("Only") } }
        compose.onAllNodes(isHeading()).assertCountEquals(0)
    }

    @Test fun cardHeaderAt200PercentIsNotClipped() {
        compose.showThemed(fontScale = 2f) { GroupedCard(header = "Typing and suggestions") { ListRow("Row") } }
        compose.onNodeWithText("TYPING AND SUGGESTIONS", useUnmergedTree = true).assertIsDisplayed().assertTextNotClipped()
    }
}
