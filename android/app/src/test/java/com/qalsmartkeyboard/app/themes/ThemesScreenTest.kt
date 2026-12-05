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

/** The theme picker on the JVM (Robolectric): sections, badges, the applied mark, preview and Apply / Unlock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class ThemesScreenTest {
    @get:Rule val compose = createComposeRule()

    private val previewed = ArrayList<String>()
    private val applied = ArrayList<String>()
    private var unlocks = 0
    private var closed = 0
    private val adWatches = ArrayList<String>()

    @After fun clearRemoteThemes() = RemoteThemeCatalog.clear()

    private fun show(
        appliedId: String = "system",
        previewId: String? = null,
        access: PremiumThemeAccess = PremiumThemeAccess.NOT_ON_PLAN,
        systemDark: Boolean = false,
        rewardedAccess: (String) -> Boolean = { false },
    ) = compose.setContent {
        ThemesScreen(
            appliedId = appliedId, previewId = previewId, access = access, systemDark = systemDark,
            onPreview = { previewed += it }, onClosePreview = { closed++ }, onApply = { applied += it },
            onUnlock = { unlocks++ }, onBack = {}, onWatchAd = { adWatches += it }, rewardedAccess = rewardedAccess,
        )
    }

    @Test fun listShowsEveryGroupWithEveryTheme() {
        show()
        for (heading in listOf("Light", "Dark", "Gradient", "Premium themes")) compose.onNodeWithText(heading).assertExists()
        compose.onNodeWithText("System").assertExists()
        for (t in ThemeCatalog.all) compose.onNodeWithText(t.name).assertExists()
    }

    @Test fun groupsPartitionTheCatalogue() {
        val all = ThemeGroup.entries.flatMap { ThemePickerModel.idsIn(it) }
        assertEquals(setOf("system") + ThemeCatalog.all.map { it.id }, all.toSet())
        assertEquals(all.size, all.toSet().size)
        assertTrue(ThemePickerModel.idsIn(ThemeGroup.PREMIUM).all { ThemeCatalog.find(it)!!.isPremium })
        assertTrue(ThemePickerModel.idsIn(ThemeGroup.GRADIENT).containsAll(listOf("night_gradient", "sunrise_gradient", "pastel_rainbow")))
        assertTrue(ThemePickerModel.idsIn(ThemeGroup.DARK).containsAll(listOf("deep_navy", "meskel", "midnight")))
        assertEquals("system", ThemePickerModel.idsIn(ThemeGroup.LIGHT).first())
    }

    @Test fun aNewThemeIsFreeAndAppliesFromItsPreview() {
        show(previewId = "deep_navy", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onNodeWithText("Apply theme").assertIsEnabled().performClick()
        assertEquals(listOf("deep_navy"), applied)
    }

    @Test fun premiumCardsCarryABadgeAndFreeCardsDoNot() {
        show()
        compose.onAllNodesWithText("Premium").assertCountEquals(ThemeCatalog.premium.size)
        compose.onNodeWithContentDescription("Aurora, Premium theme, locked").assertExists()
        compose.onNodeWithContentDescription("Midnight").assertExists()
    }

    @Test fun anEntitledAccountSeesNoLock() {
        show(access = PremiumThemeAccess.ALLOWED)
        compose.onNodeWithContentDescription("Aurora, Premium theme").assertExists()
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

    @Test fun aFreePreviewOffersApply() {
        show(previewId = "forest_green")
        compose.onNodeWithText("Forest Green").assertExists()
        compose.onNodeWithText("Apply theme").assertIsEnabled().performClick()
        assertEquals(listOf("forest_green"), applied)
        assertEquals(1, closed)
        compose.onNodeWithContentDescription("Preview of the Forest Green keyboard theme").assertExists()
    }

    @Test fun aLockedPremiumPreviewOffersUnlockInsteadOfApply() {
        show(previewId = "aurora", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onAllNodesWithText("Apply theme").assertCountEquals(0)
        compose.onNodeWithText("Your plan does not include Premium themes.").assertExists()
        compose.onNodeWithText("Unlock with Premium").performClick()
        assertEquals(1, unlocks)
        assertTrue(applied.isEmpty())
    }

    @Test fun anEntitledPremiumPreviewCanBeApplied() {
        show(previewId = "aurora", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Unlock with Premium").assertCountEquals(0)
        compose.onNodeWithText("Apply theme").performClick()
        assertEquals(listOf("aurora"), applied)
    }

    @Test fun theAppliedThemeCannotBeAppliedAgain() {
        show(appliedId = "lavender", previewId = "lavender")
        compose.onNodeWithText("Applied").assertIsNotEnabled()
    }

    @Test fun aChosenPremiumThemeThatIsLockedExplainsWhy() {
        show(appliedId = "modern_gradient", access = PremiumThemeAccess.SIGNED_OUT)
        compose.onNodeWithText("Modern Gradient is a Premium theme").assertExists()
        compose.onNodeWithText("Your keyboard shows Classic Light for now. Sign in to use Premium themes that belong to your account.").assertExists()
        compose.onNodeWithText("Unlock with Premium").performClick()
        assertEquals(1, unlocks)
    }

    @Test fun noBannerWhenEntitledOrWhenTheAppliedThemeIsFree() {
        show(appliedId = "modern_gradient", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Modern Gradient is a Premium theme").assertCountEquals(0)
    }

    @Test fun systemCardPreviewsTheDeviceMode() {
        show(previewId = "system", systemDark = true)
        compose.onNodeWithText("Classic Light or Classic Dark, following your phone.").assertExists()
        compose.onNodeWithContentDescription("Preview of the System keyboard theme").assertExists()
    }
    @Test fun aRewardedThemeShowsOnlyTheBackendConfiguredUnlockChoices() {
        installRewardedTestTheme(rewardEnabled = true, premiumAccessEnabled = true)
        show(previewId = "rewarded_test", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onNodeWithText("Watch ad to unlock").assertExists().performClick()
        assertEquals(listOf("rewarded_test"), adWatches)
        compose.onNodeWithText("Unlock with Premium").assertExists().performClick()
        assertEquals(1, unlocks)
        assertTrue(applied.isEmpty())
    }

    @Test fun premiumDoesNotAppearForARewardedThemeWhenTheBackendDisallowsIt() {
        installRewardedTestTheme(rewardEnabled = true, premiumAccessEnabled = false)
        show(previewId = "rewarded_test", access = PremiumThemeAccess.NOT_ON_PLAN)
        compose.onNodeWithText("Watch ad to unlock").assertExists()
        compose.onAllNodesWithText("Unlock with Premium").assertCountEquals(0)
    }

    @Test fun premiumCanApplyARewardedThemeWhenTheBackendAllowsPremiumAccess() {
        installRewardedTestTheme(rewardEnabled = false, premiumAccessEnabled = true)
        show(previewId = "rewarded_test", access = PremiumThemeAccess.ALLOWED)
        compose.onAllNodesWithText("Watch ad to unlock").assertCountEquals(0)
        compose.onNodeWithText("Apply theme").performClick()
        assertEquals(listOf("rewarded_test"), applied)
    }

    @Test fun rewardCodesAreShownAsWordsNotAsCodes() {
        installRewardedTestTheme(rewardEnabled = true, premiumAccessEnabled = false)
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

    @Test fun aChosenRewardedThemeThatIsLockedExplainsWhyAndOpensItsPreview() {
        installRewardedTestTheme(rewardEnabled = true, premiumAccessEnabled = false)
        show(appliedId = "rewarded_test")
        compose.onNodeWithText("Rewarded Test is locked").assertExists()
        compose.onNodeWithText("Watch ad to unlock").performClick()
        assertEquals(listOf("rewarded_test"), previewed)
    }

    @Test fun theSettingsStripMarksALockedRewardedTheme() {
        installRewardedTestTheme(rewardEnabled = true, premiumAccessEnabled = false)
        compose.setContent {
            ThemeStrip("rewarded_test", PremiumThemeAccess.NOT_ON_PLAN, systemDark = false, onSelect = {}, onMore = {}, rewardedAccess = { false })
        }
        compose.onNodeWithContentDescription("Rewarded Test, Watch ad to unlock, Selected", ignoreCase = true).assertExists()
    }

    private fun installRewardedTestTheme(rewardEnabled: Boolean, premiumAccessEnabled: Boolean) {
        val theme = RemoteThemeParser.parse(
            "rewarded_test", "Rewarded Test", "REWARDED_AD", rewardedManifest(),
            rewardPermanent = true, rewardEnabled = rewardEnabled, premiumAccessEnabled = premiumAccessEnabled,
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
