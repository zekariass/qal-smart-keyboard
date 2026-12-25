package com.qalsmartkeyboard.app.themes

import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.app.monetization.afterAdDismissed
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U-R1 as a matrix: theme tier x plan -> the tile label and the apply path (U4.1). Free themes are System and the two
 * classics; every other theme and the custom theme cost one rewarded ad per change; Premium never sees an ad or a label.
 * And the invariant behind it: nothing stores an ad theme without a verified reward.
 */
class ThemeAccessMatrixTest {
    private class FakeStore : ThemeStore {
        val saved = ArrayList<String>()
        override suspend fun set(id: String) { saved += id }
    }

    private val free = listOf(ThemeCatalog.SYSTEM_ID, ThemeCatalog.CLASSIC_LIGHT_ID, ThemeCatalog.CLASSIC_DARK_ID)
    private val adThemes = listOf("aurora", "meskel", "tibeb", "midnight", "night_gradient")
    private val custom = "custom"
    private val nonPremium = listOf(PremiumThemeAccess.SIGNED_OUT, PremiumThemeAccess.NOT_ON_PLAN, PremiumThemeAccess.NEEDS_CHECK)

    @Test fun freeThemesAreLabelledFreeAndApplyAtOnceForEveryPlan() = runBlocking {
        for (id in free) {
            for (access in nonPremium) {
                assertEquals("$id/$access", ThemeLabel.FREE, ThemePickerModel.labelFor(id, access))
                assertFalse(ThemePickerModel.isAdGated(id, access))
                val store = FakeStore()
                assertEquals(ApplyResult.APPLIED, ThemePickerModel(store).apply(id, access))
                assertEquals(listOf(id), store.saved)
            }
            assertEquals(ThemeLabel.NONE, ThemePickerModel.labelFor(id, PremiumThemeAccess.ALLOWED))
        }
    }

    @Test fun adAndCustomThemesAreLabelledOneAdAndNeedTheAdForANonPremiumUser() = runBlocking {
        for (id in adThemes + custom) {
            for (access in nonPremium) {
                assertEquals("$id/$access", ThemeLabel.ONE_AD, ThemePickerModel.labelFor(id, access))
                assertTrue(ThemePickerModel.isAdGated(id, access))
                val store = FakeStore()
                assertEquals(ApplyResult.NEEDS_AD, ThemePickerModel(store).apply(id, access))
                assertTrue("$id must not be stored without the reward", store.saved.isEmpty())
            }
        }
    }

    @Test fun premiumSeesNoLabelAndAppliesEveryThemeWithoutAnAd() = runBlocking {
        for (id in free + adThemes + custom) {
            assertEquals(ThemeLabel.NONE, ThemePickerModel.labelFor(id, PremiumThemeAccess.ALLOWED))
            assertFalse(ThemePickerModel.isAdGated(id, PremiumThemeAccess.ALLOWED))
            val store = FakeStore()
            assertEquals(ApplyResult.APPLIED, ThemePickerModel(store).apply(id, PremiumThemeAccess.ALLOWED))
            assertEquals(listOf(id), store.saved)
        }
    }

    @Test fun aThemeNeverAppliesWithoutAVerifiedReward() = runBlocking {
        val store = FakeStore()
        val model = ThemePickerModel(store)
        // Every state the ad flow passes through before (or instead of) a verified reward.
        val notRewarded = listOf(
            RewardedThemeState(),
            RewardedThemeState(busy = true),
            RewardedThemeState(busy = true, message = "AD_LOADING"),
            RewardedThemeState(busy = true, message = "VERIFYING"),
            RewardedThemeState(message = "VERIFICATION_PENDING"),
            RewardedThemeState(error = "AD_UNAVAILABLE"),
            RewardedThemeState(error = "AD_FAILED"),
            RewardedThemeState(error = "CONSENT_REQUIRED"),
            RewardedThemeState(error = "REWARD_SESSION_UNAVAILABLE"),
            RewardedThemeState(error = "REWARD_FAILED"),
            RewardedThemeState(error = "REWARD_EXPIRED"),
            RewardedThemeState(busy = true).afterAdDismissed(earned = false)!!,
        )
        for (state in notRewarded) {
            for (access in nonPremium) assertNull("$state/$access", model.applyVerified(state, access))
        }
        assertTrue("nothing was stored", store.saved.isEmpty())

        // Only the verified session (it sets unlockedThemeId) applies, and only that one theme.
        val verified = RewardedThemeState(message = "REWARDED", unlockedThemeId = "aurora")
        assertEquals(ApplyResult.APPLIED, model.applyVerified(verified, PremiumThemeAccess.NOT_ON_PLAN))
        assertEquals(listOf("aurora"), store.saved)
    }

    @Test fun anAdClosedEarlyIsNotARewardAndPollsNothing() {
        val busy = RewardedThemeState(busy = true, message = "AD_LOADING")
        val closed = busy.afterAdDismissed(earned = false)!!
        assertFalse(closed.busy)
        assertEquals("AD_CLOSED_EARLY", closed.error)
        assertNull(closed.message)
        assertNull(closed.unlockedThemeId)
        // A watched ad hands over to the backend poll (null = keep going), which alone can unlock.
        assertNull(busy.afterAdDismissed(earned = true))
    }

    @Test fun theEthiopianFilterIsMeskelAndTibeb() {
        assertEquals(setOf("meskel", "tibeb"), ThemePickerModel.ETHIOPIAN_IDS)
        assertEquals(setOf("meskel", "tibeb"), ThemePickerModel.filteredIds(ThemeFilter.ETHIOPIAN).toSet())
    }

    @Test fun filtersPartitionTheGalleryAndAllHasEverything() {
        val all = ThemePickerModel.filteredIds(ThemeFilter.ALL)
        assertEquals(all.size, all.toSet().size)
        assertFalse("the custom theme is its own entry, not a tile", "custom" in all)
        val parts = listOf(ThemeFilter.LIGHT, ThemeFilter.DARK, ThemeFilter.GRADIENT).flatMap { ThemePickerModel.filteredIds(it) }
        assertEquals(all.toSet(), parts.toSet())
        assertEquals(listOf("system", "classic_light", "classic_dark"), all.take(3))
        assertEquals(setOf("system") + ThemeCatalog.all.map { it.id }, all.toSet())
    }
}
