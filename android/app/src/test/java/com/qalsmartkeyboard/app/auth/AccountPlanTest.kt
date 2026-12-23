package com.qalsmartkeyboard.app.auth

import com.qalsmartkeyboard.app.home.AiAllowance
import com.qalsmartkeyboard.app.home.HomePlan
import com.qalsmartkeyboard.app.monetization.RewardedCreditsState
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiPeriod
import com.qalsmartkeyboard.ime.ai.AiQuotaHint
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountPlanTest {
    private fun daily(remaining: Int?, limit: Int?) = AiQuotaHint(remaining, limit, AiPeriod.DAILY, null)

    @Test fun theCardReadsTheMeValues() {
        val state = AccountPlan.of(
            AiAvailability(planLabel = "  Basic ", planRank = 0, quota = mapOf(AiTaskKind.REWRITE to daily(18, 20)), creditBalance = 40),
            signedIn = true,
        )
        assertEquals(HomePlan.FREE, state.plan)
        assertEquals("Basic", state.planName)
        assertEquals(AiAllowance(18, 20), state.allowance)
        assertEquals(40L, state.credits)
        assertTrue(state.showGetPremium)
    }

    @Test fun aPaidPlanHasNoUpgrade() {
        val state = AccountPlan.of(AiAvailability(planLabel = "Plus", planRank = 3), signedIn = true)
        assertEquals(HomePlan.PREMIUM, state.plan)
        assertFalse(state.showGetPremium)
    }

    @Test fun anUnknownPlanShowsNothingInvented() {
        val state = AccountPlan.of(null, signedIn = true)
        assertEquals(HomePlan.UNKNOWN, state.plan)
        assertNull(state.planName)
        assertNull(state.allowance)
        assertNull(state.credits)
        assertFalse(state.showGetPremium)
    }

    @Test fun aBlankPlanLabelIsNotAName() {
        assertNull(AccountPlan.of(AiAvailability(planLabel = "  ", planRank = 0), signedIn = true).planName)
    }

    @Test fun rewardedShowsOnlyForALoadedPlacementThatIsOn() {
        assertFalse(AccountPlan.rewardedVisible(null))
        assertFalse(AccountPlan.rewardedVisible(RewardedCreditsState(loading = true, enabled = true)))
        assertFalse(AccountPlan.rewardedVisible(RewardedCreditsState(loading = false, enabled = false)))
        assertFalse(AccountPlan.rewardedVisible(RewardedCreditsState(loading = false, enabled = false, error = "ADS_UNAVAILABLE")))
        assertTrue(AccountPlan.rewardedVisible(RewardedCreditsState(loading = false, enabled = true)))
    }
}
