package com.qalsmartkeyboard.app.billing

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** U5.3 (Figma `35:605`): the plans page when the offers cannot load, on the JVM (Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class PlansOfflineStateTest {
    @get:Rule val compose = createComposeRule()

    private var retries = 0

    private fun show(state: PlansState) {
        compose.setContent { PlansScreen(state, PlansActions(retry = { retries++ })) }
    }

    @Test fun offlineIsTheEmptyStateWithTryAgainAndNoPlanOrPrice() {
        // The state a failed load leaves: nothing offered, nothing priced.
        show(PlansState(phase = PlansPhase.OFFLINE, buyer = BuyerKind.REGISTERED))
        compose.onNodeWithTag(PLANS_OFFLINE_TAG).assertIsDisplayed()
        compose.onNodeWithText("You're offline").assertIsDisplayed()
        compose.onNodeWithText("Connect to the internet to see the plans.").assertIsDisplayed()
        compose.onAllNodesWithText("Try again").assertCountEquals(1)
        // Nothing the client could invent: no price, no plan name, no purchase button.
        compose.onAllNodesWithText("ETB", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Premium", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Subscribe", substring = true).assertCountEquals(0)
    }

    @Test fun tryAgainRefetchesThePlans() {
        show(PlansState(phase = PlansPhase.OFFLINE, buyer = BuyerKind.REGISTERED))
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Try again").performClick()
        assertEquals("each tap is one reload through the existing retry action", 2, retries)
    }

    @Test fun theOtherLoadFailuresKeepTheirOwnPages() {
        show(PlansState(phase = PlansPhase.ERROR, buyer = BuyerKind.REGISTERED))
        compose.onAllNodesWithText("You're offline").assertCountEquals(0)
    }
}
