package com.qalsmartkeyboard.app.auth

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.monetization.RewardedCreditsState
import com.qalsmartkeyboard.app.ui.components.showThemed
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiPeriod
import com.qalsmartkeyboard.ime.ai.AiQuotaHint
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Account page (U4.4, Figma 32:642): profile card, plan card from `/me` values, the rewarded button, links, sign out. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1200dp", application = Application::class)
class AccountScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun hasState(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private val free = AiAvailability(
        planLabel = "Basic",
        planRank = 0,
        quota = mapOf(AiTaskKind.REWRITE to AiQuotaHint(18, 20, AiPeriod.DAILY, null)),
        creditBalance = 40,
    )
    private val premium = AiAvailability(
        planLabel = "Zekey Plus",
        planRank = 2,
        quota = mapOf(AiTaskKind.REWRITE to AiQuotaHint(150, 200, AiPeriod.DAILY, null)),
        creditBalance = 1200,
    )

    private fun show(
        status: AccountStatus = AccountStatus.Registered,
        availability: AiAvailability? = free,
        rewarded: RewardedCreditsState? = null,
        label: String? = "selam.t@mail.com",
        onEarn: () -> Unit = {},
        onSignOut: () -> Unit = {},
        links: AccountLinks = AccountLinks(),
    ) = compose.showThemed {
        AccountSection(
            status, onSignIn = {}, onSignOut = onSignOut, label = label, availability = availability,
            rewarded = rewarded, onEarnCredits = onEarn, links = links,
        )
    }

    @Test fun theMeterAndCreditsComeFromTheMeValues() {
        show()
        compose.onNode(hasState("18 of 20")).assertExists()
        compose.onNodeWithContentDescription("AI actions today").assertExists()
        compose.onNodeWithText("AI credits").assertExists()
        compose.onNodeWithText("40").assertExists()
        // the server's plan name is shown, not a client constant
        compose.onNodeWithText("Basic").assertExists()
    }

    @Test fun anotherPlanShowsItsOwnFiguresAndNoUpgrade() {
        show(availability = premium)
        compose.onNode(hasState("150 of 200")).assertExists()
        compose.onNodeWithText("Zekey Plus").assertExists()
        compose.onNodeWithText("1,200").assertExists()
        compose.onNodeWithText("Get Premium").assertDoesNotExist()
    }

    @Test fun getPremiumShowsOnAFreePlanAndLeadsToThePlans() {
        var upgrades = 0
        show(links = AccountLinks(onGetPremium = { upgrades++ }))
        compose.onNodeWithText("Get Premium").performClick()
        assertEquals(1, upgrades)
    }

    @Test fun withoutKnownFiguresTheCardShowsNoMeterAndNoCredits() {
        show(availability = null)
        compose.onNodeWithContentDescription("AI actions today").assertDoesNotExist()
        compose.onNodeWithText("AI credits").assertDoesNotExist()
        compose.onNodeWithText("Get Premium").assertDoesNotExist() // an unknown plan gets no upsell
    }

    @Test fun theRewardedButtonIsHiddenWhenThePlacementIsOff() {
        show(rewarded = RewardedCreditsState(loading = false, enabled = false))
        compose.onNodeWithText("Earn free credits").assertDoesNotExist()
    }

    @Test fun theRewardedButtonIsHiddenWhileLoadingOrNotAsked() {
        show(rewarded = RewardedCreditsState(loading = true, enabled = true))
        compose.onNodeWithText("Earn free credits").assertDoesNotExist()
    }

    @Test fun theRewardedButtonShowsWhenThePlacementIsOnAndWatchesAnAd() {
        var taps = 0
        show(rewarded = RewardedCreditsState(loading = false, enabled = true, credits = 5, remainingToday = 3), onEarn = { taps++ })
        compose.onNodeWithText("Earn free credits").performClick()
        assertEquals(1, taps)
    }

    @Test fun theRewardedOutcomeIsExplainedInWords() {
        show(rewarded = RewardedCreditsState(loading = false, enabled = true, message = "REWARDED"))
        compose.onNodeWithText("Reward added to your credits.").assertExists()
    }

    @Test fun noRewardedButtonWithoutAnAccount() {
        show(status = AccountStatus.SignedOut(null), rewarded = RewardedCreditsState(loading = false, enabled = true))
        compose.onNodeWithTag(ACCOUNT_PLAN_TAG).assertDoesNotExist()
        compose.onNodeWithText("Earn free credits").assertDoesNotExist()
        compose.onNodeWithText("You are not signed in. Typing works without an account.").assertExists()
    }

    @Test fun theProfileCardNamesWhoIsSignedIn() {
        show()
        compose.onNodeWithTag(ACCOUNT_PROFILE_TAG).assertIsDisplayed()
        compose.onNodeWithText("selam.t@mail.com").assertExists()
        compose.onNodeWithText("Signed in").assertExists()
    }

    @Test fun signOutAsksFirstAndSaysTheKeyboardKeepsWorking() {
        var out = 0
        show(onSignOut = { out++ })
        compose.onNodeWithText("Sign out").performClick()
        compose.onNodeWithText("Sign out?").assertExists()
        compose.onNodeWithText("You will be signed out on this device. The keyboard keeps working.").assertExists()
        assertEquals(0, out)
        // the dialog's own button
        compose.onAllNodesWithTextLast("Sign out").performClick()
        assertEquals(1, out)
    }

    @Test fun theLinksLeadToThePlansHistoryBackupAndPrivacy() {
        val hit = mutableListOf<String>()
        show(
            links = AccountLinks(
                onPlans = { hit += "plans" }, onCreditHistory = { hit += "history" },
                onPasswordBackup = { hit += "backup" }, onPrivacy = { hit += "privacy" },
            ),
        )
        for (title in listOf("Plans & payment", "Credit history", "Password backup", "Privacy & data")) {
            compose.onNodeWithText(title).performClick()
        }
        assertEquals(listOf("plans", "history", "backup", "privacy"), hit)
    }

    @Test fun creditHistoryIsForAccountsOnly() {
        show(status = AccountStatus.Guest, label = null, links = AccountLinks(onCreditHistory = {}, onPlans = {}))
        compose.onNodeWithText("Credit history").assertDoesNotExist()
        compose.onNodeWithText("Plans & payment").assertExists()
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextLast(text: String) =
    onAllNodesWithText(text).let { it[it.fetchSemanticsNodes().size - 1] }
