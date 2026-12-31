package com.qalsmartkeyboard.app.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.app.navigation.AppDestination.Create
import com.qalsmartkeyboard.app.navigation.AppDestination.CreativeStudio
import com.qalsmartkeyboard.app.navigation.AppDestination.EmailWriter
import com.qalsmartkeyboard.app.navigation.AppDestination.Home
import com.qalsmartkeyboard.app.navigation.AppDestination.PasswordManager
import com.qalsmartkeyboard.app.navigation.AppDestination.Plans
import com.qalsmartkeyboard.app.navigation.AppDestination.Privacy
import com.qalsmartkeyboard.app.navigation.AppDestination.Settings
import com.qalsmartkeyboard.app.navigation.AppDestination.SettingsPageRoute
import com.qalsmartkeyboard.app.navigation.AppDestination.SignIn
import com.qalsmartkeyboard.app.navigation.AppDestination.ThemePicker
import com.qalsmartkeyboard.app.navigation.AppDestination.Themes
import com.qalsmartkeyboard.app.settings.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The navigation shell (U3.1) with stand-in screens: every keyboard link opens its stack with the right Back behaviour,
 * the bottom bar shows on tab roots and keeps each tab's state, the stack survives a saved-state restore, and a link
 * that arrives behind a gate opens once the gate goes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class AppNavShellTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var navigator: AppNavigator
    private val exits = mutableListOf<Boolean>()
    private var pending by mutableStateOf<DeepLinkAction?>(null)
    private var shellShown by mutableStateOf(true)
    private var resolving by mutableStateOf(false)

    /** The shell with one text per screen (its destination) and a per-entry saved counter; [shellShown] stands for the gates. */
    private fun show(restoration: StateRestorationTester? = null) {
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            val nav = rememberAppNavigator { returnToTyping -> exits += returnToTyping }
            navigator = nav
            if (shellShown) {
                AppNavShell(nav, pendingLink = pending, onLinkHandled = { pending = null }, linkResolving = resolving) { destination, _, _ ->
                    var taps by rememberSaveable { mutableIntStateOf(0) }
                    Column {
                        Text("screen:$destination", Modifier.testTag(SCREEN))
                        Button(onClick = { taps++ }, modifier = Modifier.testTag(TAP)) { Text("taps $taps") }
                    }
                }
            }
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun open(destination: AppDestination) {
        compose.runOnUiThread { navigator.open(destination) }
        compose.waitForIdle()
    }

    private fun link(action: DeepLinkAction) {
        pending = action
        compose.waitForIdle()
    }

    private fun assertShown(destination: AppDestination) {
        assertEquals(destination, navigator.current)
        compose.onNodeWithTag(SCREEN).assertTextEquals("screen:$destination")
    }

    private fun barShown(): Boolean = compose.onAllNodesWithTag(BOTTOM_BAR_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun covered(): Boolean = compose.onAllNodesWithTag(LINK_COVER_TAG).fetchSemanticsNodes().isNotEmpty()

    @Test fun startsOnHomeWithTheBar() {
        show()
        assertShown(Home)
        assertEquals(listOf(Home), navigator.stack)
        assertTrue(barShown())
        compose.onNodeWithText("Home").assertIsSelected()
        assertFalse(covered())
    }

    @Test fun everyKeyboardLinkOpensItsStackAndBackFollowsIt() {
        // For each link: the screen shown, then what each Back shows; null = the app is left (true: back to typing).
        data class Expect(val backs: List<AppDestination>, val exit: Boolean)
        val expected = mapOf(
            DeepLinkAction.SHOW_PRIVACY to Expect(listOf(Settings(linked = true)), exit = false),
            DeepLinkAction.SHOW_SIGN_IN to Expect(listOf(Settings(fromKeyboard = true)), exit = true),
            DeepLinkAction.SHOW_PLANS to Expect(emptyList(), exit = true),
            DeepLinkAction.SHOW_CREDITS to Expect(emptyList(), exit = true),
            DeepLinkAction.SHOW_KEYBOARD_SETTINGS to Expect(emptyList(), exit = true),
            DeepLinkAction.SHOW_KEYBOARD_LANGUAGES to Expect(listOf(Settings(fromKeyboard = true)), exit = true),
            DeepLinkAction.SHOW_KEYBOARD_TRANSLATION to Expect(listOf(Settings(fromKeyboard = true)), exit = true),
            DeepLinkAction.SHOW_KEYBOARD_THEMES to Expect(emptyList(), exit = true),
            DeepLinkAction.SHOW_PASSWORD_MANAGER to Expect(emptyList(), exit = true),
            DeepLinkAction.SHOW_EMAIL_WRITER to Expect(emptyList(), exit = true),
        )
        show()
        for ((action, expect) in expected) {
            // Something unrelated is open first: the link replaces it.
            open(CreativeStudio("cards"))
            exits.clear()
            link(action)
            val stack = AppLinkStacks.of(action)!!
            assertEquals(action.name, stack, navigator.stack)
            assertShown(stack.last())
            assertFalse("$action: the cover goes once its screen shows", covered())
            assertNull("$action handled once", pending)
            assertEquals("$action: bar", stack.last().showsBottomBar, barShown())
            for (shownAfterBack in expect.backs) {
                back()
                assertShown(shownAfterBack)
                assertTrue(exits.isEmpty())
            }
            back()
            assertEquals("$action leaves the app (true: back to typing)", listOf(expect.exit), exits)
        }
    }

    @Test fun linksThatNavigateNowhereLeaveTheStack() {
        show()
        open(Plans())
        for (action in listOf(DeepLinkAction.NONE, DeepLinkAction.OPEN_STORE)) {
            link(action)
            assertEquals(listOf(Home, Plans()), navigator.stack)
        }
    }

    @Test fun insideTheAppBackPopsToTheTabRootThenHomeThenTheSystem() {
        show()
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        assertShown(Settings())
        open(SettingsPageRoute(SettingsPage.LANGUAGES))
        assertFalse("settings pages have no bar (Figma 26:1083)", barShown())
        open(SettingsPageRoute(SettingsPage.LANGUAGE, "am"))
        open(SignIn())
        back(); assertShown(SettingsPageRoute(SettingsPage.LANGUAGE, "am"))
        back(); assertShown(SettingsPageRoute(SettingsPage.LANGUAGES))
        back(); assertShown(Settings())
        assertTrue(barShown())
        back(); assertShown(Home)
        // Home is the start: nothing left to pop, so the next Back is the system's, never the shell's exit callback.
        assertNull(navigator.controller.previousBackStackEntry)
        assertTrue(exits.isEmpty())
    }

    @Test fun tabsKeepTheirOwnStateAndBackGoesHome() {
        show()
        compose.onNodeWithText("Themes").performClick()
        compose.waitForIdle()
        assertShown(Themes())
        compose.onNodeWithTag(TAP).performClick()
        compose.onNodeWithTag(TAP).performClick()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        assertShown(Create)
        compose.onNodeWithTag(TAP).performClick()
        // Leaving a tab saves its stack; only Home stays underneath.
        assertEquals(listOf(Home, Create), navigator.stack)
        compose.onNodeWithText("Themes").performClick()
        compose.waitForIdle()
        assertShown(Themes())
        compose.onNodeWithText("taps 2").assertExists()
        compose.onNodeWithText("Themes").assertIsSelected()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("taps 1").assertExists()
        // Tapping the tab shown changes nothing.
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Home, Create), navigator.stack)
        back()
        assertShown(Home)
    }

    @Test fun aScreenOpenedInATabReturnsToThatTab() {
        show()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        open(EmailWriter())
        assertFalse(barShown())
        open(Plans())
        back(); assertShown(EmailWriter())
        back(); assertShown(Create)
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        open(ThemePicker("sunset"))
        back(); assertShown(Settings())
        assertTrue(exits.isEmpty())
    }

    @Test fun aLinkForgetsItsTabsSavedStateButKeepsTheOthers() {
        show()
        // Settings and Create each keep a saved state; Themes is the tab open when the keyboard's gear is tapped.
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TAP).performClick()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        repeat(3) { compose.onNodeWithTag(TAP).performClick() }
        compose.onNodeWithText("Themes").performClick()
        compose.waitForIdle()
        repeat(2) { compose.onNodeWithTag(TAP).performClick() }
        link(DeepLinkAction.SHOW_KEYBOARD_SETTINGS)
        // The link's tab starts fresh; what was open is dropped; the other tab is untouched.
        assertEquals(listOf(Home, Settings(fromKeyboard = true)), navigator.stack)
        compose.onNodeWithText("taps 0").assertExists()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("taps 3").assertExists()
        compose.onNodeWithText("Themes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("taps 0").assertExists()
        // Back on the link's settings (still "from the keyboard") after a round trip, not the older ones.
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        assertShown(Settings(fromKeyboard = true))
        compose.onNodeWithText("taps 0").assertExists()
        back()
        assertEquals(listOf(true), exits)
    }

    @Test fun theStackSurvivesASavedStateRestore() {
        val restoration = StateRestorationTester(compose)
        show(restoration)
        compose.onNodeWithText("Themes").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TAP).performClick()
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        open(SettingsPageRoute(SettingsPage.LANGUAGE, "am"))
        compose.onNodeWithTag(TAP).performClick()
        compose.onNodeWithTag(TAP).performClick()
        val before = navigator
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertTrue("a new controller was restored", before !== navigator)
        assertEquals(listOf(Home, Settings(), SettingsPageRoute(SettingsPage.LANGUAGE, "am")), navigator.stack)
        compose.onNodeWithText("taps 2").assertExists()
        back()
        assertShown(Settings())
        // The Themes tab's saved state came back too.
        compose.onNodeWithText("Themes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("taps 1").assertExists()
    }

    @Test fun aKeyboardStackSurvivesASavedStateRestore() {
        val restoration = StateRestorationTester(compose)
        show(restoration)
        link(DeepLinkAction.SHOW_SIGN_IN)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(AppLinkStacks.of(DeepLinkAction.SHOW_SIGN_IN), navigator.stack)
        back()
        assertShown(Settings(fromKeyboard = true))
        back()
        assertEquals(listOf(true), exits)
    }

    @Test fun aLinkBehindAGateOpensWhenTheGateGoesAndTheStackOutlivesTheGate() {
        show()
        open(Privacy)
        // The update notice or setup shows: the shell is not composed; a link arrives meanwhile.
        shellShown = false
        compose.waitForIdle()
        link(DeepLinkAction.SHOW_PASSWORD_MANAGER)
        assertEquals("not opened behind the gate", DeepLinkAction.SHOW_PASSWORD_MANAGER, pending)
        assertEquals(listOf(Home, Privacy), navigator.stack)
        shellShown = true
        compose.waitForIdle()
        assertShown(PasswordManager(fromKeyboard = true))
        assertNull(pending)
        // Without a link, the stack is the one from before the gate.
        shellShown = false
        compose.waitForIdle()
        shellShown = true
        compose.waitForIdle()
        assertEquals(listOf(Home, PasswordManager(fromKeyboard = true)), navigator.stack)
    }

    @Test fun everyDestinationRoundTripsThroughTheGraph() {
        show()
        // Each destination's route resolves to its pattern and reads back with the same arguments (encoded ones too).
        val all = AppRoutesTest().allDestinations() + listOf(ThemePicker("a b/c\u00e9&x=1"), CreativeStudio("annotator"))
        for (destination in all) {
            open(destination)
            assertShown(destination)
        }
        assertEquals(listOf(Home) + all, navigator.stack)
    }

    @Test fun signInClosesOnlyItself() {
        show()
        open(Plans())
        compose.runOnUiThread { navigator.closeSignIn() }
        assertEquals("not on top: nothing popped", listOf(Home, Plans()), navigator.stack)
        open(SignIn())
        compose.runOnUiThread { navigator.closeSignIn() }
        compose.waitForIdle()
        assertShown(Plans())
    }

    @Test fun settingsPagesRunOnTheBackStack() {
        show()
        val pages = compose.runOnUiThread { navigator.settings(null) }
        assertTrue(pages.isHome)
        compose.runOnUiThread { pages.open(SettingsPage.LANGUAGE, "ti") }
        compose.waitForIdle()
        assertShown(SettingsPageRoute(SettingsPage.LANGUAGE, "ti"))
        val page = compose.runOnUiThread { navigator.settings((navigator.current as SettingsPageRoute).destination) }
        assertFalse(page.isHome)
        compose.runOnUiThread { page.back() }
        compose.waitForIdle()
        assertShown(Home)
    }

    @Test fun theHomeTabAlwaysShowsHome() {
        show()
        fun tap(label: String) {
            compose.onNodeWithText(label).performClick()
            compose.waitForIdle()
        }
        // From every other tab, more than once (the second round is where a restored stack would show up).
        repeat(2) {
            for (tab in listOf("Settings", "Themes", "Create")) {
                tap(tab)
                tap("Home")
                assertShown(Home)
                assertEquals(listOf(Home), navigator.stack)
                compose.onNodeWithText("Home").assertIsSelected()
            }
        }
        // After a keyboard link (the gear opens the settings over Home), then the tabs again.
        for (action in listOf(DeepLinkAction.SHOW_KEYBOARD_SETTINGS, DeepLinkAction.SHOW_KEYBOARD_THEMES)) {
            link(action)
            tap("Home")
            assertShown(Home)
            assertEquals(listOf(Home), navigator.stack)
            tap("Settings")
            tap("Home")
            assertShown(Home)
        }
    }

    @Test fun aLinkAtStartIsCoveredUntilItsScreenShows() {
        // The keyboard's gear on a cold start: the first frame is Home underneath, under the cover.
        pending = DeepLinkAction.SHOW_KEYBOARD_SETTINGS
        compose.mainClock.autoAdvance = false
        show()
        assertTrue("Home must not flash by before the link's screen", covered())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertShown(Settings(fromKeyboard = true))
        assertFalse(covered())
    }

    @Test fun theCoverStaysWhileTheActivityRoutesALink() {
        resolving = true
        show()
        assertTrue(covered())
        resolving = false
        compose.waitForIdle()
        assertFalse(covered())
        assertShown(Home)
    }

    private companion object {
        const val SCREEN = "screen"
        const val TAP = "tap"
    }
}
