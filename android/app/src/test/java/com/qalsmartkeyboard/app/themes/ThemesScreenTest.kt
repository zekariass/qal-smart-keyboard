package com.qalsmartkeyboard.app.themes

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import com.qalsmartkeyboard.ime.theme.RemoteThemeParser
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The theme picker on the JVM (Robolectric): sections, the applied mark, preview, Apply, the Premium prompt and the
 * rewarded-ad gate. Free themes apply directly, Premium-tier themes need Premium, the six gradients and the custom
 * theme cost one ad.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class ThemesScreenTest {
    @get:Rule val compose = createComposeRule()

    private val previewed = ArrayList<String>()
    private val applied = ArrayList<String>()
    private var closed = 0
    private var unlocks = 0
    private val adWatches = ArrayList<String>()

    @After fun clearRemoteThemes() = RemoteThemeCatalog.clear()

    private fun show(
        appliedId: String = "system",
        previewId: String? = null,
        access: PremiumThemeAccess = PremiumThemeAccess.NOT_ON_PLAN,
        systemDark: Boolean = false,
    ) = compose.setContent {
        ThemesScreen(
            appliedId = appliedId, previewId = previewId, access = access, systemDark = systemDark,
            onPreview = { previewed += it }, onClosePreview = { closed++ }, onApply = { applied += it },
            onUnlock = { unlocks++ }, onBack = {}, onWatchAd = { adWatches += it },
        )
    }

    @Test fun listShowsEveryGroupWithEveryTheme() {
        show()
        for (heading in listOf("Light", "Dark", "Gradient", "Custom theme")) compose.onNodeWithText(heading).assertExists()
        compose.onNodeWithText("System").assertExists()
        for (t in ThemeCatalog.all) compose.onNodeWithText(t.name).assertExists()
    }

    @Test fun groupsPartitionTheCatalogue() {
        val all = ThemeGroup.entries.flatMap { ThemePickerModel.idsIn(it) }
        assertEquals(setOf("system", "custom") + ThemeCatalog.all.map { it.id }, all.toSet())
        assertEquals(all.size, all.toSet().size)
        assertEquals(listOf("custom"), ThemePickerModel.idsIn(ThemeGroup.CUSTOM))
        assertEquals(ThemeGroup.CUSTOM, ThemeGroup.entries.last()) // the custom card closes the gallery
        assertTrue(ThemePickerModel.idsIn(ThemeGroup.GRADIENT).containsAll(listOf("night_gradient", "sunrise_gradient", "pastel_rainbow")))
        assertTrue(ThemePickerModel.idsIn(ThemeGroup.DARK).containsAll(listOf("deep_navy", "meskel", "midnight")))
        assertEquals("system", ThemePickerModel.idsIn(ThemeGroup.LIGHT).first())
    }

    @Test fun premiumCardsAreBadgedAndLockedWithoutPremium() {
        show(access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onAllNodesWithText("Premium").assertCountEquals(ThemeCatalog.premium.size)
        compose.onNodeWithContentDescription("Aurora, Premium theme, locked").assertExists()
        compose.onNodeWithContentDescription("Midnight").assertExists() // free: no badge, no lock
    }

    @Test fun adCardsCarryTheWatchAdBadgeWithoutPremium() {
        show(access = PremiumThemeAccess.SIGNED_OUT)
        // The six gradient themes and the custom card.
        compose.onAllNodesWithText("Watch ad").assertCountEquals(ThemeCatalog.rewardedAd.size + 1)
        compose.onNodeWithContentDescription("Twilight, Watch ad to unlock").assertExists()
    }

    @Test fun aPremiumAccountSeesNoBadgesOrLocks() {
        show(access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Watch ad").assertCountEquals(0)
        compose.onNodeWithContentDescription("Twilight").assertExists()
        compose.onNodeWithContentDescription("Aurora, Premium theme").assertExists() // still labelled, no longer locked
    }

    @Test fun theAppliedThemeIsMarked() {
        show(appliedId = "midnight")
        compose.onAllNodesWithText("Applied").assertCountEquals(1)
        compose.onNodeWithContentDescription("Midnight, Applied").assertExists()
    }

    @Test fun anUnknownStoredIdCountsAsSystem() {
        show(appliedId = "neon")
        compose.onNodeWithContentDescription("System, Applied").assertExists()
    }

    @Test fun tappingACardOpensThePreviewWithoutApplying() {
        show()
        compose.onNodeWithText("Ocean Blue").performScrollTo().performClick()
        compose.onNodeWithText("Aurora").performScrollTo().performClick()
        assertEquals(listOf("ocean_blue", "aurora"), previewed)
        assertTrue(applied.isEmpty())
    }

    @Test fun aClassicPreviewAppliesDirectlyForAnyone() {
        show(previewId = ThemeCatalog.CLASSIC_LIGHT_ID, access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onNodeWithText("Apply theme").assertIsEnabled().performClick()
        assertEquals(listOf(ThemeCatalog.CLASSIC_LIGHT_ID), applied)
        assertEquals(1, closed)
    }

    @Test fun aFreePreviewAppliesWithoutAnAdWhenSignedOut() {
        // The account state does not matter for a free theme (the model test covers every state).
        show(previewId = "forest_green", access = PremiumThemeAccess.SIGNED_OUT)
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
        compose.onAllNodesWithText("Unlock with Premium").assertCountEquals(0)
        compose.onNodeWithText("Apply theme").assertIsEnabled().performClick()
        assertEquals(listOf("forest_green"), applied)
        assertTrue(adWatches.isEmpty() && unlocks == 0)
    }

    @Test fun anAdThemePreviewOffersTheAdInsteadOfApply() {
        show(previewId = "twilight", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onAllNodesWithText("Apply theme").assertCountEquals(0)
        compose.onNodeWithText("Watch ad to apply").assertIsEnabled().performClick()
        assertEquals(listOf("twilight"), adWatches)
        assertTrue("the reward, not the tap, applies", applied.isEmpty())
        assertEquals(0, unlocks)
    }

    @Test fun aPremiumThemePreviewOffersThePlansNotAnAd() {
        show(previewId = "aurora", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onAllNodesWithText("Apply theme").assertCountEquals(0)
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
        compose.onNodeWithText("Your plan does not include Premium themes.").assertExists()
        compose.onNodeWithText("Unlock with Premium").assertIsEnabled().performClick()
        assertEquals(1, unlocks)
        assertTrue(applied.isEmpty() && adWatches.isEmpty())
    }

    @Test fun thePremiumPromptSaysWhyWhenSignedOut() {
        show(previewId = "emerald", access = PremiumThemeAccess.SIGNED_OUT)
        compose.onNodeWithText("Sign in to use Premium themes that belong to your account.").assertExists()
        compose.onNodeWithText("Unlock with Premium").assertExists()
    }

    @Test fun thePremiumPromptAsksToConnectWhenThePlanNeedsACheck() {
        show(previewId = "emerald", access = PremiumThemeAccess.NEEDS_CHECK)
        compose.onNodeWithText("Connect to the internet once so we can check your plan.").assertExists()
        compose.onNodeWithText("Unlock with Premium").assertExists()
    }

    @Test fun premiumAppliesEveryTierDirectlyWithoutAnAdOrAPrompt() {
        show(previewId = "aurora", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
        compose.onAllNodesWithText("Unlock with Premium").assertCountEquals(0)
        compose.onNodeWithText("Apply theme").performClick()
        assertEquals(listOf("aurora"), applied)
    }

    @Test fun premiumAppliesAnAdThemeWithoutWatching() {
        show(previewId = "meadow", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
        compose.onNodeWithText("Apply theme").performClick()
        assertEquals(listOf("meadow"), applied)
    }

    @Test fun signedOutUsersWatchAdsToo() {
        show(previewId = "twilight", access = PremiumThemeAccess.SIGNED_OUT)
        compose.onNodeWithText("Watch ad to apply").performClick()
        assertEquals(listOf("twilight"), adWatches)
    }

    @Test fun theAppliedThemeCannotBeAppliedAgain() {
        show(appliedId = "lavender", previewId = "lavender")
        compose.onNodeWithText("Applied").assertIsNotEnabled()
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
    }

    @Test fun systemCardPreviewsTheDeviceMode() {
        show(appliedId = "midnight", previewId = "system", systemDark = true)
        compose.onNodeWithText("Classic Light or Classic Dark, following your phone.").assertExists()
        compose.onNodeWithContentDescription("Preview of the System keyboard theme").assertExists()
        compose.onNodeWithText("Apply theme").assertExists() // system is free: no ad
    }

    @Test fun aBackendPublishedThemeIsAdGatedLikeAnyOther() {
        installRewardedTestTheme()
        show(previewId = "rewarded_test", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onNodeWithText("Watch ad to apply").assertExists().performClick()
        assertEquals(listOf("rewarded_test"), adWatches)
        assertTrue(applied.isEmpty())
    }

    @Test fun whenTheBackendSaysTheAdIsOffTheScreenSaysSoInsteadOfOfferingIt() {
        val theme = RemoteThemeParser.parse("twilight", "Twilight", "REWARDED_AD", rewardedManifest(), rewardEnabled = false)
            ?: error("test theme manifest rejected")
        RemoteThemeCatalog.replace(listOf(theme))
        show(previewId = "twilight", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onNodeWithText("No advertisement is available right now.").assertExists()
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
        compose.onAllNodesWithText("Apply theme").assertCountEquals(0)
    }

    @Test fun premiumAppliesABackendPublishedThemeDirectly() {
        installRewardedTestTheme()
        show(previewId = "rewarded_test", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
        compose.onNodeWithText("Apply theme").performClick()
        assertEquals(listOf("rewarded_test"), applied)
    }

    @Test fun rewardCodesAreShownAsWordsNotAsCodes() {
        installRewardedTestTheme()
        compose.setContent {
            ThemesScreen(
                appliedId = "system", previewId = "rewarded_test", access = PremiumThemeAccess.NOT_ON_PLAN, systemDark = false,
                onPreview = {}, onClosePreview = {}, onApply = {}, onUnlock = {}, onBack = {},
                rewardedState = RewardedThemeState(message = "REWARDED", error = "REWARD_SESSION_UNAVAILABLE"),
            )
        }
        compose.onNodeWithText("Theme unlocked.").assertExists()
        compose.onNodeWithText("Rewards are temporarily unavailable.").assertExists()
        compose.onAllNodesWithText("REWARD_SESSION_UNAVAILABLE").assertCountEquals(0)
    }

    @Test fun theBusyAdDisablesTheWatchButton() {
        compose.setContent {
            ThemesScreen(
                appliedId = "system", previewId = "twilight", access = PremiumThemeAccess.NOT_ON_PLAN, systemDark = false,
                onPreview = {}, onClosePreview = {}, onApply = {}, onUnlock = {}, onBack = {},
                rewardedState = RewardedThemeState(busy = true),
            )
        }
        compose.onAllNodesWithText("Watch ad to apply").assertCountEquals(0)
        compose.onNodeWithText("Please wait…").assertIsNotEnabled()
    }

    private fun installRewardedTestTheme() {
        val theme = RemoteThemeParser.parse(
            "rewarded_test", "Rewarded Test", "REWARDED_AD", rewardedManifest(),
            rewardPermanent = true, rewardEnabled = true, premiumAccessEnabled = false,
        ) ?: error("test theme manifest rejected")
        RemoteThemeCatalog.replace(listOf(theme))
    }

    private fun rewardedManifest(): String = """
        {"schemaVersion":1,"tokens":{
          "isLight":false,"bgTop":"FF112233","bgBottom":"FF102030","key":"FF334455","special":"FF223344","pressed":"FF556677",
          "accent":"FF778899","onAccent":"FFFFFFFF","accentText":"FF778899","keyText":"FFE0E0E0","specialText":"FFE0E0E0",
          "hintText":"FFAAAAAA","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":7,
          "stripBg":"FF112233","stripText":"FFE0E0E0","stripDivider":"FF223344","warn":"FFFFAA00","popupBg":"FF334455",
          "popupText":"FFFFFFFF","popupBorder":"FF556677"
        }}
    """.trimIndent()
}
