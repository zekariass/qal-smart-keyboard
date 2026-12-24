package com.qalsmartkeyboard.app.themes

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Review fix 1 on the real host: a reward the backend verifies after the person left the Themes tab (the tab's state saved,
 * as the navigation does) or rotated the phone is applied once, and coming back shows it applied with the sheet or the
 * editor closed. Nothing is applied before the verified signal.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp", application = Application::class)
class ThemesHostRewardTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val flow = FakeRewardFlow()
    private val rewards = ThemeRewardHolder(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)).also { it.attach(flow) }
    private var applied by mutableStateOf("system")
    private var customSpec by mutableStateOf("")
    private val themes = object : ThemeStore {
        val stored = ArrayList<String>()
        override suspend fun set(id: String) {
            stored += id
            applied = id
        }
    }
    private val custom = object : CustomThemeStore {
        val saved = ArrayList<String>()
        override suspend fun save(encodedSpec: String) {
            saved += encodedSpec
            customSpec = encodedSpec
            applied = CustomTheme.ID
        }
    }
    private val photos by lazy { CustomThemePhotoFiles(folder.newFolder("draft"), folder.newFolder("stored")) }

    @Composable
    private fun Host(initialPreview: String? = null) {
        ThemesHost(
            appliedId = applied, store = themes, systemDark = false, onBack = null, initialPreview = initialPreview,
            customSpec = customSpec, customStore = custom, accessOverride = PremiumThemeAccess.NOT_ON_PLAN,
            rewards = rewards, connect = false, photos = photos,
        )
    }

    /** The Themes tab inside a tab switcher that saves its state when another tab is shown, as the app's navigation does. */
    private var onThemes by mutableStateOf(true)

    private fun showTabs(initialPreview: String? = null) = compose.setContent {
        QalSmartKeyboardTheme(darkTheme = false) {
            val tabs = rememberSaveableStateHolder()
            if (onThemes) tabs.SaveableStateProvider("themes") { Host(initialPreview) } else Text("Home tab")
        }
    }

    private fun verify(themeId: String) {
        compose.runOnIdle {
            flow.verify(themeId)
            runBlocking { rewards.onVerified(themeId) }
        }
        compose.waitForIdle()
    }

    private fun leave() {
        onThemes = false
        compose.waitForIdle()
        compose.onNodeWithText("Home tab").assertExists()
    }

    private fun comeBack() {
        onThemes = true
        compose.waitForIdle()
    }

    // ---------------------------------------------------------------- a gallery theme

    @Test fun aRewardVerifiedAfterLeavingTheTabIsAppliedOnceAndTheSheetIsClosedOnReturn() {
        showTabs(initialPreview = "aurora")
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).performClick()
        assertEquals(listOf("aurora"), flow.shown)
        assertTrue("watching the ad applies nothing", themes.stored.isEmpty())

        leave()
        verify("aurora")
        assertEquals(listOf("aurora"), themes.stored)

        comeBack()
        compose.onAllNodesWithTag(THEME_SHEET_WATCH_TAG).assertCountEquals(0)
        assertEquals("aurora", applied)
        assertEquals("applied exactly once", listOf("aurora"), themes.stored)
        assertNull(rewards.outcome)
    }

    @Test fun comingBackWhileItIsStillVerifyingShowsTheSheetWaitingAndAppliesOnTheVerifiedSignal() {
        showTabs(initialPreview = "aurora")
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).performClick()
        leave()
        comeBack()
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).assertExists()
        compose.onNodeWithText("Verifying your reward…").assertExists()
        assertTrue(themes.stored.isEmpty())
        verify("aurora")
        assertEquals(listOf("aurora"), themes.stored)
        compose.onAllNodesWithTag(THEME_SHEET_WATCH_TAG).assertCountEquals(0)
    }

    @Test fun aRewardVerifiedAcrossARotationIsAppliedOnce() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { QalSmartKeyboardTheme(darkTheme = false) { Host(initialPreview = "aurora") } }
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).assertExists()
        verify("aurora")
        assertEquals(listOf("aurora"), themes.stored)
        compose.onAllNodesWithTag(THEME_SHEET_WATCH_TAG).assertCountEquals(0)
        restoration.emulateSavedInstanceStateRestore()
        assertEquals(listOf("aurora"), themes.stored)
    }

    @Test fun aRewardForAnotherThemeAppliesNothingAndNothingAppliesUnverified() {
        showTabs(initialPreview = "aurora")
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).performClick()
        leave()
        verify("meskel")
        compose.runOnIdle {
            flow.end("AD_CLOSED_EARLY")
            runBlocking { rewards.onVerified("aurora") }
        }
        comeBack()
        assertTrue(themes.stored.isEmpty())
        assertEquals("system", applied)
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).assertExists()
    }

    // ---------------------------------------------------------------- the custom design

    @Test fun aCustomDesignVerifiedAfterLeavingTheTabIsInstalledOnceAndTheEditorIsClosedOnReturn() {
        showTabs()
        compose.onNodeWithTag(THEMES_CUSTOM_ENTRY_TAG).performClick()
        compose.onNodeWithTag(CUSTOM_SAVE_TAG).performClick()
        assertEquals(listOf(CustomTheme.ID), flow.shown)
        assertTrue(custom.saved.isEmpty())

        leave()
        verify(CustomTheme.ID)
        assertEquals(listOf(CustomTheme.DEFAULT_SPEC.encode()), custom.saved)

        comeBack()
        compose.onAllNodesWithTag(CUSTOM_SAVE_TAG).assertCountEquals(0)
        compose.onNodeWithTag(THEMES_CUSTOM_ENTRY_TAG).assertExists()
        assertEquals(CustomTheme.ID, applied)
        assertEquals(1, custom.saved.size)
    }

    @Test fun aCustomDesignWhosePhotoIsGoneKeepsTheRewardAndSaysSo() {
        customSpec = CustomTheme.DEFAULT_SPEC.copy(photoId = 4242).encode()
        showTabs()
        compose.onNodeWithTag(THEMES_CUSTOM_ENTRY_TAG).performClick()
        compose.onNodeWithTag(CUSTOM_SAVE_TAG).performClick()
        verify(CustomTheme.ID)
        assertTrue(custom.saved.isEmpty())
        compose.onNodeWithText("Your photo could not be saved. Choose it again: your ad still counts, so saving needs no new ad.").assertExists()
        // The kept reward pays for the next save: the button no longer asks for an ad.
        compose.onAllNodesWithText("Save and apply · ▶ 1 ad").assertCountEquals(0)
        compose.onNodeWithText("Save and apply").assertExists()
    }
}
