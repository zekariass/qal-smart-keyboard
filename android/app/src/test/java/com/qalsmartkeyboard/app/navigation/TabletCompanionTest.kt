package com.qalsmartkeyboard.app.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.FakePersonalWords
import com.qalsmartkeyboard.app.SettingsScreen
import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.app.settings.SETTINGS_DETAIL_PANE_TAG
import com.qalsmartkeyboard.app.settings.SETTINGS_DETAIL_PLACEHOLDER_TAG
import com.qalsmartkeyboard.app.settings.SETTINGS_LIST_PANE_TAG
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * The navigation rail and the two-pane Settings working together on an expanded tablet (U5.6), with the real settings
 * screen behind the shell: each settings page is a route of the back stack, so a choice in the list, Back, a keyboard link
 * and a configuration change all go through the same navigation as on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land", application = Application::class)
class TabletCompanionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dir: File = Files.createTempDirectory("tablet-companion").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )
    private lateinit var navigator: AppNavigator
    private var pending by mutableStateOf<DeepLinkAction?>(null)

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private val content: @androidx.compose.runtime.Composable () -> Unit = {
        val nav = rememberAppNavigator { }
        navigator = nav
        val settings by repository.settings.collectAsState(initial = KeyboardSettings.DEFAULT)
        AppNavShell(nav, pendingLink = pending, onLinkHandled = { pending = null }) { destination, appNav, _ ->
            when (destination) {
                is AppDestination.Settings, is AppDestination.SettingsPageRoute -> {
                    val page = (destination as? AppDestination.SettingsPageRoute)?.destination
                    SettingsScreen(
                        settings, repository,
                        navigator = remember(appNav, page) { appNav.settings(page) },
                        personalWords = FakePersonalWords(),
                        accountContent = { Text("Account page") },
                        appVersion = "1.0",
                    )
                }
                else -> Text("screen:$destination")
            }
        }
    }

    private fun show(restoration: StateRestorationTester? = null) {
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        compose.waitForIdle()
    }

    private fun railItem(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(NAV_RAIL_TAG)))

    private fun listRow(title: String) = compose.onNode(hasText(title) and hasAnyAncestor(hasTestTag(SETTINGS_LIST_PANE_TAG)))

    private fun detailShows(text: String) =
        compose.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(SETTINGS_DETAIL_PANE_TAG))).fetchSemanticsNodes().isNotEmpty()

    private fun placeholder() = compose.onAllNodesWithTag(SETTINGS_DETAIL_PLACEHOLDER_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun openSettings() {
        railItem("Settings").performClick()
        compose.waitForIdle()
    }

    @Test fun theSettingsTabShowsTheListAndAnEmptyDetailBesideTheRail() {
        show()
        openSettings()
        assertEquals(AppDestination.Settings(), navigator.current)
        railItem("Settings").assertIsSelected()
        listRow("Keys & layout").assertExists()
        assertTrue(placeholder())
    }

    @Test fun choosingARowOpensItsPageInTheDetailAndTheRailStays() {
        show()
        openSettings()
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        assertEquals(AppDestination.SettingsPageRoute(SettingsPage.KEYS_LAYOUT), navigator.current)
        assertTrue(detailShows("Key height"))
        listRow("Keys & layout").assertIsSelected()
        railItem("Settings").assertIsSelected()
        // Another choice replaces the page: the stack is Home, Settings, one page.
        listRow("Typing & autocorrect").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf(AppDestination.Home, AppDestination.Settings(), AppDestination.SettingsPageRoute(SettingsPage.TYPING)),
            navigator.stack,
        )
        // Back closes the detail and leaves the list.
        back()
        assertEquals(AppDestination.Settings(), navigator.current)
        assertTrue(placeholder())
        listRow("Keys & layout").assertExists()
    }

    @Test fun theSelectedPageSurvivesRotation() {
        val restoration = StateRestorationTester(compose)
        show(restoration)
        openSettings()
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(AppDestination.SettingsPageRoute(SettingsPage.KEYS_LAYOUT), navigator.current)
        assertTrue(detailShows("Key height"))
        listRow("Keys & layout").assertIsSelected()
        railItem("Settings").assertIsSelected()
    }

    @Test fun theSettingsTabRemembersItsPageWhileAnotherTabIsShown() {
        show()
        openSettings()
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        railItem("Home").performClick()
        compose.waitForIdle()
        assertEquals(AppDestination.Home, navigator.current)
        openSettings()
        assertEquals(AppDestination.SettingsPageRoute(SettingsPage.KEYS_LAYOUT), navigator.current)
        assertTrue(detailShows("Key height"))
    }

    @Test fun aKeyboardLinkOpensTheListWithItsPageSelected() {
        show()
        pending = DeepLinkAction.SHOW_KEYBOARD_LANGUAGES
        compose.waitForIdle()
        assertEquals(AppDestination.SettingsPageRoute(SettingsPage.LANGUAGES), navigator.current)
        assertTrue(detailShows("Languages & layouts"))
        listRow("Languages & layouts").assertIsSelected()
        railItem("Settings").assertIsSelected()
        assertFalse(placeholder())
    }
}
