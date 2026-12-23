package com.qalsmartkeyboard.app.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.FakePersonalWords
import com.qalsmartkeyboard.app.SettingsScreen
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * Settings as a list and a detail pane (U5.6, Figma `38:925`) on the JVM: at expanded widths the list and the open page
 * stand side by side with the selected row highlighted; on a phone it stays one pane. The selection survives a saved-state
 * restore (rotation), Back closes the detail first, and the search field filters the list in place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land")
class SettingsTwoPaneTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dir: File = Files.createTempDirectory("settings-two-pane").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )
    private var privacyOpens = 0

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private val content: @androidx.compose.runtime.Composable () -> Unit = {
        val settings by repository.settings.collectAsState(initial = KeyboardSettings.DEFAULT)
        SettingsScreen(
            settings, repository,
            onOpenPrivacy = { privacyOpens++ },
            personalWords = FakePersonalWords(), // no native core on the JVM
            accountContent = { androidx.compose.material3.Text("Account page") },
            appVersion = "1.0",
            coreVersion = "0.1.0",
        )
    }

    private fun show() {
        compose.setContent(content)
        compose.waitForIdle()
    }

    private fun systemBack() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun inList(matcher: SemanticsMatcher) = matcher and hasAnyAncestor(hasTestTag(SETTINGS_LIST_PANE_TAG))

    private fun listRow(title: String) = compose.onNode(inList(hasText(title)))

    private fun detailShows(text: String) = compose.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(SETTINGS_DETAIL_PANE_TAG)))
        .fetchSemanticsNodes().isNotEmpty()

    private fun placeholder() = compose.onAllNodesWithTag(SETTINGS_DETAIL_PLACEHOLDER_TAG).fetchSemanticsNodes().isNotEmpty()

    @Test fun expandedShowsTheListAndAPlaceholderUntilARowIsChosen() {
        show()
        compose.onNodeWithTag(SETTINGS_LIST_PANE_TAG).assertExists()
        compose.onNodeWithTag(SETTINGS_DETAIL_PANE_TAG).assertExists()
        listRow("Languages & layouts").assertExists()
        assertTrue(placeholder())
        compose.onNodeWithText("Choose a setting").assertExists()
    }

    @Test fun aChosenRowOpensItsPageBesideTheListAndStaysHighlighted() {
        show()
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        // The page is in the detail pane, the list is still there, and the row is selected.
        assertTrue(detailShows("Key height"))
        listRow("Languages & layouts").assertExists()
        listRow("Keys & layout").assertIsSelected()
        listRow("Typing & autocorrect").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected)) // only the open page is marked
        assertTrue(!placeholder())
        // Choosing another row replaces the page; the highlight follows.
        listRow("Typing & autocorrect").performClick()
        compose.waitForIdle()
        listRow("Typing & autocorrect").assertIsSelected()
        assertTrue(!detailShows("Key height"))
    }

    @Test fun backClosesTheDetailFirstAndChoicesDoNotPileUp() {
        show()
        listRow("Typing & autocorrect").performClick()
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        systemBack()
        compose.waitForIdle()
        // One Back: the detail is closed (not the earlier choice), the list stays.
        assertTrue(placeholder())
        listRow("Keys & layout").assertExists()
    }

    @Test fun theFirstPageOfTheDetailHasNoBackArrowButANestedPageDoes() {
        show()
        listRow("Languages & layouts").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("Back").assertCountEquals(0)
        compose.onNodeWithTag(languageRowTag("am")).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("Back").assertCountEquals(1)
        compose.onNode(hasText("Languages & layouts") and hasAnyAncestor(hasTestTag(SETTINGS_LIST_PANE_TAG))).assertExists()
        // The arrow (and system Back) return to the first page, not to an empty detail.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("Back").assertCountEquals(0)
        assertTrue(!placeholder())
    }

    @Test fun theSelectionSurvivesAConfigurationChange() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent(content)
        compose.waitForIdle()
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertTrue(detailShows("Key height"))
        listRow("Keys & layout").assertIsSelected()
    }

    @Test fun theSearchTextSurvivesAConfigurationChangeToo() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent(content)
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_LIST_SEARCH_TAG).performTextInput("vibrat")
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        listRow("Keys & layout").assertExists()
        listRow("Languages & layouts").assertDoesNotExist()
    }

    @Test fun searchFiltersTheListInPlaceAndTheDetailStays() {
        show()
        listRow("Typing & autocorrect").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_LIST_SEARCH_TAG).performTextInput("vibrat")
        compose.waitForIdle()
        // "vibrate" is a setting on Keys & layout: only that row of the list is left, the open page does not move.
        listRow("Keys & layout").assertExists()
        listRow("Languages & layouts").assertDoesNotExist()
        listRow("Typing & autocorrect").assertDoesNotExist()
        compose.onAllNodesWithText("KEYBOARD").assertCountEquals(1) // the group with a match keeps its header
        compose.onAllNodesWithText("APP").assertCountEquals(0) // a group without one is gone
        assertTrue(detailShows("Typing & autocorrect"))
        // Choosing the match opens it.
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        assertTrue(detailShows("Key height"))
    }

    @Test fun anEmptySearchResultSaysSoAndClearingBringsTheListBack() {
        show()
        compose.onNodeWithTag(SETTINGS_LIST_SEARCH_TAG).performTextInput("zzzzqx")
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_LIST_NONE_TAG).assertExists()
        listRow("Keys & layout").assertDoesNotExist()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag(SETTINGS_LIST_NONE_TAG).assertCountEquals(0)
        listRow("Keys & layout").assertExists()
    }

    @Test fun rowsThatLeaveSettingsStillCallTheHost() {
        show()
        listRow("Privacy & data").performScrollTo().performClick()
        assertEquals(1, privacyOpens)
        assertTrue(placeholder()) // nothing opened in the detail pane
    }

    @Test fun keysAndLayoutShowsTheLivePreviewBesideTheControls() {
        show()
        listRow("Keys & layout").performClick()
        compose.waitForIdle()
        val controls = compose.onNode(hasText("Key height") and hasAnyAncestor(hasTestTag(SETTINGS_DETAIL_PANE_TAG))).getUnclippedBoundsInRoot()
        val preview = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        compose.onNodeWithText("LIVE PREVIEW", useUnmergedTree = true).assertExists() // the preview's own header, once
        assertTrue("preview ($preview) is to the right of the controls ($controls)", preview.left >= controls.right)
        // In view without scrolling: the whole preview is inside the 800 dp window, next to the first controls.
        assertTrue("preview ($preview) is in view", preview.top.value >= 0f && preview.bottom.value <= 800f)
    }

    @Config(qualifiers = "w360dp-h800dp")
    @Test fun aPhoneKeepsOnePane() {
        show()
        compose.onAllNodesWithTag(SETTINGS_LIST_PANE_TAG).assertCountEquals(0)
        compose.onAllNodesWithTag(SETTINGS_LIST_SEARCH_TAG).assertCountEquals(0)
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG).assertExists() // the search field that opens the search page
        compose.onNodeWithText("Keys & layout").performClick()
        compose.waitForIdle()
        // A full page: the list is gone, there is a back arrow, and the preview is under the controls.
        compose.onAllNodesWithText("Languages & layouts").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Back").assertCountEquals(1)
        val controls = compose.onNodeWithText("Key height").getUnclippedBoundsInRoot()
        val preview = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        assertTrue(preview.top >= controls.bottom)
    }

    @Config(qualifiers = "w800dp-h1280dp")
    @Test fun aTabletHeldUprightKeepsOnePaneToo() {
        show()
        compose.onAllNodesWithTag(SETTINGS_LIST_PANE_TAG).assertCountEquals(0)
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG).assertExists()
    }
}
