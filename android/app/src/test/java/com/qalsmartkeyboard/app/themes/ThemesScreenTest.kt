package com.qalsmartkeyboard.app.themes

import android.app.Application
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.app.ui.components.showThemed
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Themes tab and its apply sheet on the JVM (Robolectric): tile labels per tier, the filters, free themes applying at
 * once, ad themes opening the sheet, and the sheet's states. No path through the screen applies an ad theme by itself.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp", application = Application::class)
class ThemesScreenTest {
    @get:Rule val compose = createComposeRule()

    private val previewed = ArrayList<String>()
    private val applied = ArrayList<String>()
    private var closed = 0
    private val adWatches = ArrayList<String>()
    private var premiumTaps = 0
    private var customTaps = 0

    @After fun clearRemoteThemes() = RemoteThemeCatalog.clear()

    private fun show(
        appliedId: String = "system",
        previewId: String? = null,
        access: PremiumThemeAccess = PremiumThemeAccess.NOT_ON_PLAN,
        reward: RewardedThemeState? = null,
    ) = compose.showThemed {
        ThemesScreen(
            appliedId = appliedId, previewId = previewId, access = access, systemDark = false,
            onPreview = { previewed += it }, onClosePreview = { closed++ }, onApply = { applied += it },
            onBack = null, rewardedState = reward, onWatchAd = { adWatches += it },
            onPremium = { premiumTaps++ }, onEditCustom = { customTaps++ },
        )
    }

    private fun tile(id: String) = compose.onNodeWithTag(themeTileTag(id)).performScrollTo()

    // ---------------------------------------------------------------- labels per tier

    private fun assertNonPremiumLabels(access: PremiumThemeAccess) {
        show(appliedId = "system", access = access)
        // System is in use; the two classics say Free; every other tile says "1 ad".
        compose.onAllNodesWithText("Free").assertCountEquals(2)
        compose.onAllNodesWithText("In use").assertCountEquals(1)
        val adTiles = ThemePickerModel.filteredIds(ThemeFilter.ALL).count { !ThemePickerModel.isFree(it) }
        // + 1: the Make-your-own entry also costs an ad.
        compose.onAllNodesWithText("▶ 1 ad").assertCountEquals(adTiles + 1)
        compose.onNodeWithText("Three themes are free. Every other theme takes one short ad each time you switch to it — or none with Premium.").assertExists()
    }

    @Test fun freeAndAdLabelsForANonPremiumAccount() = assertNonPremiumLabels(PremiumThemeAccess.NOT_ON_PLAN)
    @Test fun freeAndAdLabelsForASignedOutUser() = assertNonPremiumLabels(PremiumThemeAccess.SIGNED_OUT)
    @Test fun freeAndAdLabelsWhileThePlanIsStillBeingChecked() = assertNonPremiumLabels(PremiumThemeAccess.NEEDS_CHECK)

    @Test fun premiumSeesNoLabelsAndNoRule() {
        show(appliedId = "aurora", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Free").assertCountEquals(0)
        compose.onAllNodesWithText("▶ 1 ad").assertCountEquals(0)
        compose.onAllNodesWithText("Three themes are free.", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("In use").assertCountEquals(1) // a state, not a price label
        compose.onNodeWithTag(THEMES_CUSTOM_ENTRY_TAG).assertExists()
    }

    @Test fun theAppliedClassicShowsInUseInsteadOfFree() {
        show(appliedId = "classic_light")
        compose.onAllNodesWithText("In use").assertCountEquals(1)
        compose.onAllNodesWithText("Free").assertCountEquals(2) // System and Classic Dark
    }

    @Test fun anUnknownStoredIdCountsAsSystem() {
        show(appliedId = "neon")
        compose.onAllNodesWithText("In use").assertCountEquals(1)
    }

    // ---------------------------------------------------------------- filters

    @Test fun allShowsEveryGalleryThemeWithTheFreeOnesFirst() {
        show()
        val all = ThemePickerModel.filteredIds(ThemeFilter.ALL)
        assertEquals(listOf("system", "classic_light", "classic_dark"), all.take(3))
        for (id in all) compose.onNodeWithTag(themeTileTag(id)).assertExists()
    }

    @Test fun theFiltersNarrowTheGallery() {
        show()
        compose.onNodeWithTag(themeFilterTag(ThemeFilter.ETHIOPIAN)).performClick()
        compose.onNodeWithTag(themeTileTag("meskel")).assertExists()
        compose.onNodeWithTag(themeTileTag("tibeb")).assertExists()
        compose.onNodeWithTag(themeTileTag("aurora")).assertDoesNotExist()
        compose.onNodeWithTag(themeTileTag("system")).assertDoesNotExist()

        compose.onNodeWithTag(themeFilterTag(ThemeFilter.GRADIENT)).performClick()
        compose.onNodeWithTag(themeTileTag("night_gradient")).assertExists()
        compose.onNodeWithTag(themeTileTag("meskel")).assertDoesNotExist()

        compose.onNodeWithTag(themeFilterTag(ThemeFilter.LIGHT)).performClick()
        compose.onNodeWithTag(themeTileTag("system")).assertExists()
        compose.onNodeWithTag(themeTileTag("classic_dark")).assertDoesNotExist()

        compose.onNodeWithTag(themeFilterTag(ThemeFilter.DARK)).performClick()
        compose.onNodeWithTag(themeTileTag("classic_dark")).assertExists()
        compose.onNodeWithTag(themeTileTag("system")).assertDoesNotExist()

        compose.onNodeWithTag(themeFilterTag(ThemeFilter.ALL)).performClick()
        compose.onNodeWithTag(themeTileTag("system")).assertExists()
    }

    // ---------------------------------------------------------------- tapping a tile

    @Test fun aFreeThemeAppliesAtOnceWithoutASheet() {
        show(appliedId = "system")
        tile("classic_dark").performClick()
        assertEquals(listOf("classic_dark"), applied)
        assertTrue(previewed.isEmpty())
        compose.onAllNodesWithText("Watch ad and apply").assertCountEquals(0)
    }

    @Test fun anAdThemeOpensTheSheetAndNeverAppliesFromTheTap() {
        show()
        tile("aurora").performClick()
        assertEquals(listOf("aurora"), previewed)
        assertTrue("an ad theme is applied by the verified reward only", applied.isEmpty())
    }

    @Test fun premiumAppliesAnyThemeAtOnce() {
        show(access = PremiumThemeAccess.ALLOWED)
        tile("aurora").performClick()
        assertEquals(listOf("aurora"), applied)
        assertTrue(previewed.isEmpty())
    }

    @Test fun theThemeInUseAsksNothing() {
        show(appliedId = "aurora")
        tile("aurora").performClick()
        assertTrue(previewed.isEmpty() && applied.isEmpty())
    }

    @Test fun theCustomEntryOpensTheEditorAndLabelsItsCost() {
        show()
        compose.onNodeWithText("Make your own").assertExists()
        compose.onNodeWithText("Your photo or colors").assertExists()
        compose.onNodeWithTag(THEMES_CUSTOM_ENTRY_TAG).performClick()
        assertEquals(1, customTaps)
        assertTrue(applied.isEmpty() && previewed.isEmpty())
    }

    // ---------------------------------------------------------------- the sheet

    @Test fun theSheetSaysTheCostAndOffersPremiumAndNotNow() {
        show(previewId = "aurora")
        compose.onNodeWithText("Watch one short ad to switch to Aurora. Switching to another theme later takes another ad.").assertExists()
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).assertIsEnabled().performClick()
        assertEquals(listOf("aurora"), adWatches)
        assertTrue("watching the ad never applies on its own", applied.isEmpty())

        compose.onNodeWithTag(THEME_SHEET_PREMIUM_TAG).performClick()
        assertEquals(1, premiumTaps)
        assertEquals("Premium closes the sheet then opens the plans", 1, closed)

        compose.onNodeWithTag(THEME_SHEET_NOT_NOW_TAG).performClick()
        assertEquals(2, closed)
        assertTrue(applied.isEmpty())
    }

    @Test fun theSheetShowsForNoFreeThemeAndNotForPremium() {
        show(previewId = "classic_dark")
        compose.onAllNodesWithText("Watch ad and apply").assertCountEquals(0)
    }

    @Test fun premiumHasNoSheetEvenIfOneWasOpen() {
        show(previewId = "aurora", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Watch ad and apply").assertCountEquals(0)
    }

    @Test fun whileTheAdLoadsTheButtonSpinsAndTheOtherChoicesWait() {
        show(previewId = "aurora", reward = RewardedThemeState(busy = true, message = "AD_LOADING"))
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
        compose.onNodeWithText("Loading advertisement…").assertExists()
        compose.onNodeWithTag(THEME_SHEET_NOT_NOW_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(THEME_SHEET_PREMIUM_TAG).assertIsNotEnabled()
        assertTrue(applied.isEmpty())
    }

    @Test fun noAdSaysSoAndLeavesTheThemeUnchanged() {
        show(previewId = "aurora", reward = RewardedThemeState(error = "AD_UNAVAILABLE"))
        compose.onNodeWithText("No ad right now — try again later. Your theme has not changed.").assertExists()
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).assertIsEnabled()
        assertTrue(applied.isEmpty())
    }

    @Test fun anAdClosedEarlyAppliesNothing() {
        show(previewId = "aurora", reward = RewardedThemeState(error = "AD_CLOSED_EARLY"))
        compose.onNodeWithText("The ad was closed before it finished, so nothing was applied.").assertExists()
        compose.onNodeWithTag(THEME_SHEET_WATCH_TAG).assertIsEnabled()
        assertTrue(applied.isEmpty())
    }

    @Test fun rewardCodesAreShownAsWordsNotAsCodes() {
        show(previewId = "aurora", reward = RewardedThemeState(error = "REWARD_SESSION_UNAVAILABLE"))
        compose.onNodeWithText("Rewards are temporarily unavailable.").assertExists()
        compose.onAllNodesWithText("REWARD_SESSION_UNAVAILABLE").assertCountEquals(0)
    }
}
