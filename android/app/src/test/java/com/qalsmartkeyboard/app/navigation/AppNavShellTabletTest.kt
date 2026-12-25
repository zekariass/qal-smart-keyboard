package com.qalsmartkeyboard.app.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.navigation.AppDestination.Create
import com.qalsmartkeyboard.app.navigation.AppDestination.Home
import com.qalsmartkeyboard.app.navigation.AppDestination.Plans
import com.qalsmartkeyboard.app.navigation.AppDestination.Settings
import com.qalsmartkeyboard.app.navigation.AppDestination.SettingsPageRoute
import com.qalsmartkeyboard.app.navigation.AppDestination.Themes
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.app.ui.AppWindowSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The navigation shell at the three window width classes (U5.6): the bottom bar at compact widths exactly as before, a
 * navigation rail with the same four destinations and selection at medium and expanded widths, and what stays full screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class AppNavShellTabletTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var navigator: AppNavigator
    private var size by mutableStateOf(COMPACT)
    private var useConfiguration = false

    private fun show() {
        compose.setContent {
            val nav = rememberAppNavigator { }
            navigator = nav
            val content: @androidx.compose.runtime.Composable (AppDestination) -> Unit = { destination ->
                // A plain remember: it survives only while the screen keeps its place in the composition.
                var taps by remember { mutableIntStateOf(0) }
                Column {
                    Text("screen:$destination", Modifier.testTag(SCREEN))
                    Text("taps $taps", Modifier.testTag(TAP))
                    androidx.compose.material3.Button(onClick = { taps++ }, modifier = Modifier.testTag(BUTTON)) { Text("tap") }
                }
            }
            if (useConfiguration) {
                AppNavShell(nav) { destination, _, _ -> content(destination) }
            } else {
                AppNavShell(nav, windowSize = size) { destination, _, _ -> content(destination) }
            }
        }
        compose.waitForIdle()
    }

    private fun open(destination: AppDestination) {
        compose.runOnUiThread { navigator.open(destination) }
        compose.waitForIdle()
    }

    private fun bar() = compose.onAllNodesWithTag(BOTTOM_BAR_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun rail() = compose.onAllNodesWithTag(NAV_RAIL_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun railItem(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(NAV_RAIL_TAG)))

    private fun barItem(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)))

    private fun assertShown(destination: AppDestination) {
        assertEquals(destination, navigator.current)
        compose.onNodeWithTag(SCREEN).assertTextEquals("screen:$destination")
    }

    @Test fun compactShowsTheBottomBarAndNoRail() {
        size = COMPACT
        show()
        assertTrue(bar())
        assertFalse(rail())
        barItem("Home").assertIsSelected()
        for (label in TABS) barItem(label).assertExists()
    }

    @Test fun mediumShowsTheRailWithTheSameFourDestinations() {
        size = MEDIUM
        show()
        assertFalse(bar())
        assertTrue(rail())
        for (label in TABS) railItem(label).assertExists()
        railItem("Home").assertIsSelected()
        railItem("Themes").performClick()
        compose.waitForIdle()
        assertShown(Themes())
        railItem("Themes").assertIsSelected()
        railItem("Create").performClick()
        compose.waitForIdle()
        assertShown(Create)
        railItem("Settings").performClick()
        compose.waitForIdle()
        assertShown(Settings())
        railItem("Settings").assertIsSelected()
        railItem("Home").performClick()
        compose.waitForIdle()
        assertShown(Home)
    }

    @Test fun expandedShowsTheRailWithTheSameFourDestinations() {
        size = EXPANDED
        show()
        assertFalse(bar())
        assertTrue(rail())
        for (label in TABS) railItem(label).assertExists()
        railItem("Home").assertIsSelected()
        railItem("Settings").performClick()
        compose.waitForIdle()
        assertShown(Settings())
        railItem("Settings").assertIsSelected()
    }

    @Test fun aPhoneHeldSidewaysKeepsTheBottomBar() {
        size = AppWindowSize(915, 412)
        show()
        assertTrue(bar())
        assertFalse(rail())
    }

    @Config(qualifiers = "w1280dp-h800dp-land")
    @Test fun theRailFollowsTheWindowConfiguration() {
        useConfiguration = true
        show()
        assertTrue(rail())
        assertFalse(bar())
    }

    @Config(qualifiers = "w800dp-h1280dp")
    @Test fun aTabletHeldUprightGetsTheRailToo() {
        useConfiguration = true
        show()
        assertTrue(rail())
        assertFalse(bar())
    }

    private fun onSettingsPage(window: AppWindowSize) {
        size = window
        show()
        open(Settings())
        open(SettingsPageRoute(SettingsPage.KEYS_LAYOUT))
        assertFalse("no bottom bar on a page", bar())
    }

    @Test fun aSettingsPageIsFullScreenOnAPhone() {
        onSettingsPage(COMPACT)
        assertFalse(rail())
    }

    @Test fun aSettingsPageIsFullScreenAtMediumWidthWhereSettingsIsSinglePane() {
        onSettingsPage(MEDIUM)
        assertFalse(rail())
    }

    @Test fun aSettingsPageKeepsTheRailWhereSettingsIsTwoPane() {
        onSettingsPage(EXPANDED)
        assertTrue(rail())
        railItem("Settings").assertIsSelected()
    }

    @Test fun tappingSettingsOnTheRailWhileOnAPageGoesBackToTheList() {
        size = EXPANDED
        show()
        open(Settings())
        open(SettingsPageRoute(SettingsPage.KEYS_LAYOUT))
        railItem("Settings").performClick()
        compose.waitForIdle()
        assertShown(Settings())
    }

    @Test fun fullScreenDestinationsHideTheRail() {
        size = EXPANDED
        show()
        open(Plans())
        assertFalse(rail())
        assertFalse(bar())
    }

    @Test fun goingBackToATabRootBringsTheRailBack() {
        size = EXPANDED
        show()
        open(Plans())
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertShown(Home)
        assertTrue(rail())
    }

    @Test fun changingTheWindowSizeKeepsTheScreenAndItsState() {
        size = COMPACT
        show()
        compose.onNodeWithTag(BUTTON).performClick()
        compose.onNodeWithTag(TAP).assertTextEquals("taps 1")
        size = EXPANDED
        compose.waitForIdle()
        assertTrue(rail())
        assertFalse(bar())
        compose.onNodeWithTag(TAP).assertTextEquals("taps 1") // same place in the composition: not rebuilt
        size = COMPACT
        compose.waitForIdle()
        assertTrue(bar())
        assertFalse(rail())
        compose.onNodeWithTag(TAP).assertTextEquals("taps 1")
    }

    private companion object {
        const val SCREEN = "screen"
        const val TAP = "tap"
        const val BUTTON = "button"
        val TABS = listOf("Home", "Themes", "Create", "Settings")
        val COMPACT = AppWindowSize(360, 800)
        val MEDIUM = AppWindowSize(800, 1280)
        val EXPANDED = AppWindowSize(1280, 800)
    }
}
