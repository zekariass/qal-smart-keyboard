package com.qalsmartkeyboard.app.auth

import com.qalsmartkeyboard.app.home.AiAllowance
import com.qalsmartkeyboard.app.home.HomeAi
import com.qalsmartkeyboard.app.home.HomePlan
import com.qalsmartkeyboard.app.monetization.RewardedCreditsState
import com.qalsmartkeyboard.ime.ai.AiAvailability

/**
 * What the Account page's plan card shows (Figma 32:642), decided from the cached `/me/entitlements` state the app
 * already keeps ([AiAvailability]); no call of its own. Nothing here is a client constant for a plan: [planName] is the
 * server's label, and only when the server sent none does the card fall back to the generic "Free plan" / "Premium"
 * words (the caller supplies them).
 */
data class AccountPlanState(
    val plan: HomePlan,
    /** The server's name of the plan, or null when it sent none. */
    val planName: String?,
    /** The daily AI allowance (`/me/entitlements` quota), or null when no daily figure is known. */
    val allowance: AiAllowance?,
    /** The prepaid AI credit balance in whole credits (`creditBalance`), or null while unknown. */
    val credits: Long?,
    /** "Get Premium": only on a known free plan (as Home's "Get Pro"); Premium and unknown plans see no upsell. */
    val showGetPremium: Boolean,
)

object AccountPlan {
    fun of(availability: AiAvailability?, signedIn: Boolean): AccountPlanState {
        val plan = HomeAi.plan(availability, signedIn)
        return AccountPlanState(
            plan = plan,
            planName = availability?.planLabel?.trim()?.takeIf { it.isNotEmpty() },
            allowance = HomeAi.allowance(availability?.quota),
            credits = availability?.creditBalance?.takeIf { it >= 0 },
            showGetPremium = plan == HomePlan.FREE,
        )
    }

    /**
     * "Earn free credits" is offered only while the backend's rewarded placement is on: a loaded config that says
     * `enabled`. Loading, off, failed or not asked (signed out) all hide it.
     */
    fun rewardedVisible(state: RewardedCreditsState?): Boolean = state != null && !state.loading && state.enabled
}
