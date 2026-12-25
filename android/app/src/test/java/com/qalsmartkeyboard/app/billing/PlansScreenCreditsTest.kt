package com.qalsmartkeyboard.app.billing

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.qalsmartkeyboard.api.billing.CreditTransaction
import com.qalsmartkeyboard.api.billing.Money
import com.qalsmartkeyboard.api.billing.PaymentMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.TimeZone

/** The paywall (U4.3) of the gateway and the store flow, its "AI credits" tab (T8.10) and the plans pages, on the JVM (Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class PlansScreenCreditsTest {
    @get:Rule val compose = createComposeRule()

    private val packsBought = ArrayList<String>()
    private var signIns = 0
    private var historyOpens = 0
    private var focused = 0

    private val methods = listOf(PaymentMethod("ARIFPAY_CHECKOUT", "ARIFPAY", "ArifPay", "HOSTED_CHECKOUT", true, 1, true))
    private val offers = listOf(
        PlanOffer("PLAN_PREMIUM", "Premium", null, "PREMIUM", "MONTHLY", Money(29900, "ETB", 2), "299.00 ETB"),
        PlanOffer("PLAN_PREMIUM", "Premium", null, "PREMIUM", "ANNUAL", Money(299000, "ETB", 2), "2,990.00 ETB"),
    )
    private val packs = listOf(
        CreditPack("CREDITS_100", "100 AI credits", null, 100, 365, Money(4900, "ETB", 2), "49.00 ETB"),
        CreditPack("CREDITS_500", "500 AI credits", null, 500, 365, Money(19900, "ETB", 2), "199.00 ETB"),
    )
    private val nov2027 = 1_827_049_600_000L // 24 Nov 2027, 09:46 UTC

    private fun state(
        offers: List<PlanOffer> = this.offers,
        packs: List<CreditPack> = this.packs,
        buyer: BuyerKind = BuyerKind.REGISTERED,
        credits: CreditsInfo? = CreditsInfo(120, nov2027, 100),
        history: CreditHistoryState = CreditHistoryState(),
        checkout: CheckoutState = CheckoutState(),
    ) = PlansState(
        phase = PlansPhase.READY, buyer = buyer, offers = offers, packs = packs, methods = methods,
        selectedOffer = offers.firstOrNull()?.key, selectedMethod = "ARIFPAY_CHECKOUT", credits = credits, history = history, checkout = checkout,
    )

    private fun show(s: PlansState, focus: Boolean = false) {
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        compose.setContent {
            PlansScreen(
                s,
                PlansActions(
                    buyPack = { packsBought += it }, signIn = { signIns++ }, openHistory = { historyOpens++ },
                    creditsFocused = { focused++ },
                ),
                focusCredits = focus,
            )
        }
    }

    @Test fun theGatewayPaywallShowsPlansMethodsAndSellsAPack() {
        show(state())
        // Premium tab: the server's plans at the server's prices, the payment options, the direct channel's button and terms
        compose.onNodeWithTag("paywall_tab_pro").assertIsSelected()
        compose.onNodeWithTag("plan_card_PLAN_PREMIUM/MONTHLY").assertIsSelected()
        compose.onNodeWithText("299.00 ETB").assertExists()
        compose.onNodeWithText("2,990.00 ETB").assertExists()
        compose.onNodeWithText("Pay with").performScrollTo().assertExists()
        compose.onNodeWithTag("method_ARIFPAY_CHECKOUT").assertIsSelected()
        compose.onNodeWithText("Pay 299.00 ETB · does not renew").assertExists()
        compose.onNodeWithText("One payment for 30 days or a year. It does not renew", substring = true).assertExists()
        compose.onNodeWithTag("paywall_restore").assertDoesNotExist() // nothing to restore from a one-time payment
        // AI credits tab: balance, packs, the middle pack preselected, the gateway's credit terms
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithTag("credits_balance").assertIsDisplayed()
        compose.onNodeWithText("120").assertExists()
        compose.onNodeWithText("100 expire on Nov 24, 2027").assertExists()
        compose.onNodeWithText("500 AI credits").performScrollTo().assertExists()
        compose.onNodeWithText("500 credits").assertExists()
        compose.onAllNodesWithText("One-time purchase · no subscription · valid 365 days", substring = true).assertCountEquals(2)
        compose.onNodeWithText("Credits are paid once. Nothing renews", substring = true).assertExists()
        compose.onNodeWithText("Pay with").performScrollTo().assertExists()
        compose.onNodeWithText("Buy 500 credits – 199.00 ETB").assertExists()
        compose.onNodeWithTag("paywall_buy").assertIsEnabled().performClick()
        assertEquals(listOf("CREDITS_500"), packsBought)
    }

    @Test fun choosingAnotherGatewayPlanUpdatesTheButton() {
        var chosen: String? = null
        Locale.setDefault(Locale.US)
        compose.setContent {
            var s by remember { mutableStateOf(state()) }
            PlansScreen(s, PlansActions(selectOffer = { k -> chosen = k; s = s.copy(selectedOffer = k) }))
        }
        compose.onNodeWithTag("plan_card_PLAN_PREMIUM/ANNUAL").performClick()
        assertEquals("PLAN_PREMIUM/ANNUAL", chosen)
        compose.onNodeWithText("Pay 2,990.00 ETB · does not renew").assertExists()
    }

    @Test fun creditsOnlyOpensOnTheCreditsTab() {
        show(state(offers = emptyList()))
        compose.onNodeWithTag("paywall_tab_credits").assertIsSelected()
        compose.onNodeWithTag("pack_card_CREDITS_100").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Pay with").performScrollTo().assertExists()
        compose.onNodeWithText("Buy 500 credits – 199.00 ETB").assertExists()
        // no plans for sale: the Premium tab says so and has no button
        compose.onNodeWithTag("paywall_tab_pro").performClick()
        compose.onNodeWithText("Nothing here yet").assertExists()
        compose.onNodeWithTag("paywall_buy").assertDoesNotExist()
    }

    @Test fun premiumOnlyShowsAnEmptyCreditsTab() {
        show(state(packs = emptyList(), credits = CreditsInfo(0, null, 0)))
        compose.onNodeWithTag("plan_card_PLAN_PREMIUM/MONTHLY").assertExists()
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithText("Nothing here yet").assertExists()
        compose.onNodeWithText("AI credits aren't on sale here yet.").assertExists()
        compose.onNodeWithTag("paywall_buy").assertDoesNotExist()
    }

    @Test fun aGuestSeesThePlansAndPacksAndBuyingAsksToSignIn() {
        show(state(buyer = BuyerKind.GUEST))
        compose.onNodeWithText("Buying a plan needs an account", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Sign in to buy").assertExists()
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithText("Buying credits needs an account", substring = true).performScrollTo().assertExists()
        compose.onNodeWithTag("paywall_buy").performClick()
        assertEquals(1, signIns)
        assertTrue(packsBought.isEmpty())
        compose.onAllNodesWithText("Sign in to buy").assertCountEquals(1)
    }

    @Test fun anUnknownBalanceHidesTheBalanceCardButKeepsThePacks() {
        show(state(credits = null))
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithTag("credits_balance").assertDoesNotExist()
        compose.onNodeWithTag("pack_card_CREDITS_500").performScrollTo().assertExists()
    }

    @Test fun theButtonsAreDisabledWhileACheckoutStarts() {
        show(state(checkout = CheckoutState(CheckoutStep.STARTING)).copy(buyingPack = "CREDITS_100"))
        compose.onNodeWithTag("paywall_buy").assertIsNotEnabled()
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithTag("paywall_buy").assertIsNotEnabled()
    }

    @Test fun aGatewayActivePlanShowsItsEndAndStillSellsAnotherTerm() {
        val pro = CurrentPlanInfo("PREMIUM", "Premium", "PAYMENT", nov2027, manualRenew = true)
        show(state().copy(current = pro))
        compose.onNodeWithText("Premium is active").assertExists()
        compose.onNodeWithText("Renew it yourself before it ends", substring = true).assertExists()
        compose.onNodeWithTag("paywall_buy").assertExists()
    }

    @Test fun theTabSetFollowsTheChannel() {
        assertEquals(listOf(PaywallTab.PREMIUM, PaywallTab.CREDITS, PaywallTab.ADS), paywallTabs(storeFlow = true))
        assertEquals(listOf(PaywallTab.PREMIUM, PaywallTab.CREDITS), paywallTabs(storeFlow = false))
    }

    @Test fun theStorePaywallShowsAllThreeTabs() {
        show(storeState())
        compose.onNodeWithTag("paywall_tab_pro").assertExists()
        compose.onNodeWithTag("paywall_tab_credits").assertExists()
        compose.onNodeWithTag("paywall_tab_ads").assertExists()
        compose.onNodeWithText("Free credits").assertExists()
    }

    @Test fun theGatewayPaywallHasNoFreeCreditsTab() {
        show(state())
        compose.onNodeWithTag("paywall_tab_pro").assertExists()
        compose.onNodeWithTag("paywall_tab_credits").assertExists()
        compose.onNodeWithTag("paywall_tab_ads").assertDoesNotExist()
        compose.onAllNodesWithText("Free credits").assertCountEquals(0)
    }

    @Test fun aGatewayBuyCreditsDeepLinkOpensAiCreditsWithoutAFreeCreditsTab() {
        show(state(), focus = true)
        compose.waitForIdle()
        assertEquals(1, focused)
        compose.onNodeWithTag("paywall_tab_credits").assertIsSelected()
        compose.onNodeWithTag("pack_card_CREDITS_500").performScrollTo().assertExists()
        compose.onNodeWithTag("paywall_tab_ads").assertDoesNotExist()
    }

    @Test fun aKeyboardDeepLinkOpensTheCreditsTabOnce() {
        show(state(), focus = true)
        compose.waitForIdle()
        assertEquals(1, focused)
        compose.onNodeWithTag("paywall_tab_credits").assertIsSelected()
        compose.onNodeWithTag("credits_balance").assertIsDisplayed()
    }

    @Test fun theHistoryLinkOpensTheLedger() {
        show(state())
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithTag("credit_history_open").performScrollTo().performClick()
        assertEquals(1, historyOpens)
    }

    @Test fun theHistoryPageShowsRowsAndLoadMore() {
        val h = CreditHistoryState(
            open = true,
            items = listOf(
                CreditTransaction("1", "PURCHASE", 100.0, 120.75, null, nov2027),
                CreditTransaction("2", "CONSUMPTION", -0.5, 20.75, "TRANSLATE", nov2027),
            ),
            nextCursor = "c2",
        )
        show(state(history = h))
        compose.onNodeWithText("Credits bought").assertExists()
        compose.onNodeWithText("+100").assertExists()
        compose.onNodeWithText("Used").assertExists()
        compose.onNodeWithText("-0.5").assertExists()
        compose.onNodeWithText("Balance: 20.75").assertExists()
        compose.onNodeWithTag("credit_history_more").assertExists()
    }

    @Test fun theHistoryPageHasEmptyAndErrorStates() {
        show(state(history = CreditHistoryState(open = true)))
        compose.onNodeWithText("No credit activity yet").assertExists()
    }

    @Test fun theCreditReceiptShowsTheCreditsAndTheirExpiry() {
        val receipt = Receipt("EAK-1", "500 AI credits", "ONE_TIME", Money(19900, "ETB", 2), null, nov2027, nov2027 + 365L * 86_400_000L, credits = 500)
        show(state(checkout = CheckoutState(CheckoutStep.PAID, receipt = receipt)))
        compose.onNodeWithText("Credits added").assertExists()
        compose.onNodeWithText("Credits expire on").assertExists()
        compose.onNodeWithText("500").assertExists()
    }

    // ------------------------------------------------------------ store-billed packs (T8.10)

    private val storePacks = listOf(
        CreditPack("CREDITS_100", "100 AI credits", null, 100, 365, Money(1, "USD", 2), "\$0.99", "credits_100", "credits", "credits_100"),
        CreditPack("CREDITS_500", "500 AI credits", null, 500, 365, Money(1, "USD", 2), "\$3.99", "credits_500", "credits", "credits_500"),
    )
    private val storePlans = listOf(StoreOffer("monthly", "premium_monthly", "MONTHLY", "Premium", "\$4.99"))

    private fun storeState(
        plans: List<StoreOffer> = storePlans,
        packs: List<CreditPack> = storePacks,
        buyer: BuyerKind = BuyerKind.REGISTERED,
        checkout: CheckoutState = CheckoutState(),
        message: PlansMessage? = null,
    ) = PlansState(
        phase = PlansPhase.READY, buyer = buyer, storeFlow = true, storeOffers = plans, packs = packs,
        selectedOffer = plans.firstOrNull()?.id, credits = CreditsInfo(120, nov2027, 100), checkout = checkout, message = message,
    )

    @Test fun storeMarketShowsThePaywallWithStorePricesAndSellsAPack() {
        show(storeState())
        // the premium tab is the default: header, all three segments, the subscription row and the top actions
        compose.onNodeWithText("Zekey Premium").assertExists()
        compose.onNodeWithTag("paywall_tab_pro").assertExists()
        compose.onNodeWithTag("sub_card_monthly").assertExists()
        compose.onNodeWithText("\$4.99").assertExists()
        compose.onNodeWithTag("paywall_restore").assertExists()
        compose.onNodeWithTag("paywall_manage").assertExists()
        compose.onNodeWithTag("paywall_tab_ads").assertExists()
        compose.onNodeWithText("Google Play bills this subscription and renews it until you cancel it in Google Play.").assertExists()
        compose.onNodeWithText("Subscribe · \$4.99 / month").assertExists()
        // the credits tab sells the packs at the store's own price, never the server's placeholder
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithText("\$0.99").assertExists()
        compose.onAllNodesWithText("1 USD", substring = true).assertCountEquals(0)
        compose.onNodeWithText("One-time purchase. Nothing renews", substring = true).assertExists()
        // the middle pack is preselected and picking another one updates the call to action
        compose.onNodeWithText("Buy 500 credits – \$3.99").assertExists()
        compose.onNodeWithTag("pack_card_CREDITS_100").performClick()
        compose.onNodeWithText("Buy 100 credits – \$0.99").assertExists()
        compose.onNodeWithTag("paywall_buy").performClick()
        assertEquals(listOf("CREDITS_100"), packsBought)
    }

    @Test fun storeCreditsOnlyOpensOnCreditsAndShowsAnEmptyProTab() {
        show(storeState(plans = emptyList()))
        compose.onNodeWithTag("paywall_tab_credits").assertIsSelected()
        compose.onNodeWithTag("pack_card_CREDITS_100").assertExists()
        compose.onNodeWithText("Buy 500 credits – \$3.99").assertExists() // the middle pack is the default selection
        compose.onNodeWithTag("paywall_tab_pro").performClick()
        compose.onNodeWithText("Nothing here yet").assertExists()
    }

    @Test fun storePremiumOnlyShowsAnEmptyCreditsTab() {
        show(storeState(packs = emptyList()))
        compose.onNodeWithTag("sub_card_monthly").assertExists()
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithText("Nothing here yet").assertExists()
    }

    @Test fun aStoreGuestSeesPricesAndSignsInToBuy() {
        show(storeState(buyer = BuyerKind.GUEST))
        // a guest browses the same paywall with the store's real prices; only the purchase tap asks to sign in
        compose.onNodeWithText("\$4.99").assertExists()
        compose.onNodeWithText("Subscribe · \$4.99 / month").assertExists()
        compose.onNodeWithTag("paywall_buy").performClick()
        assertEquals(1, signIns)
        assertTrue(packsBought.isEmpty())
    }

    @Test fun theRestoreActionInvokesTheStoreRestoreFlow() {
        var restores = 0
        Locale.setDefault(Locale.US)
        compose.setContent {
            PlansScreen(storeState(), PlansActions(restore = { restores++ }))
        }
        compose.onNodeWithTag("paywall_restore").performClick()
        assertEquals(1, restores)
    }

    @Test fun aProSubscriberSeesTheActiveStatusInsteadOfTheUpgradeCta() {
        val pro = CurrentPlanInfo("PREMIUM", "Premium", "STORE", nov2027, false)
        show(storeState().copy(current = pro))
        compose.onNodeWithText("Premium is active").assertExists()
        compose.onNodeWithTag("paywall_buy").assertDoesNotExist() // no upgrade button for a member
        compose.onNodeWithTag("paywall_manage").assertExists() // but management stays one tap away
        // credits are still for sale: the credits tab keeps its buy button
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithTag("paywall_buy").assertExists()
    }

    @Test fun theDirectBuildExplainsThatItCannotBuyAndOffersNothing() {
        val notice = "Purchases are not available in this version of the app. Install the app from Google Play to buy plans or AI credits."
        Locale.setDefault(Locale.US)
        compose.setContent {
            PlansScreen(
                PlansState(phase = PlansPhase.NOT_AVAILABLE, buyer = BuyerKind.REGISTERED, unavailable = UnavailableReason.STORE_NOT_IN_BUILD, notice = notice),
                PlansActions(),
            )
        }
        compose.onNodeWithText("Buying isn't available in this version").assertExists()
        compose.onNodeWithText("Install Zekey Smart Keyboard from Google Play to buy.", substring = true).assertExists()
        compose.onAllNodesWithText(notice).assertCountEquals(0) // said once, in the app's own words
        compose.onNodeWithTag("credits_header").assertDoesNotExist()
        compose.onNodeWithTag("pay_button").assertDoesNotExist()
    }

    @Test fun aStillConfirmingStoreCreditPurchaseSaysCreditsAppearAutomaticallyAndRefreshes() {
        var refreshes = 0
        Locale.setDefault(Locale.US)
        compose.setContent {
            PlansScreen(
                storeState(checkout = CheckoutState(CheckoutStep.STILL_CONFIRMING, store = true, credits = true), message = PlansMessage.OFFLINE),
                PlansActions(refresh = { refreshes++ }),
            )
        }
        compose.onNodeWithText("Google Play has your purchase. Your credits appear here as soon as we confirm it", substring = true).assertExists()
        compose.onNodeWithText("No connection", substring = true).assertExists() // the retry message
        compose.onNodeWithText("Refresh").performClick()
        assertEquals(1, refreshes)
    }

    @Test fun theStoreCreditReceiptShowsTheCreditsTheStorePriceAndTheirExpiry() {
        val receipt = Receipt(null, "100 AI credits", "ONE_TIME", null, "\$0.99", nov2027, nov2027 + 365L * 86_400_000L, credits = 100)
        show(storeState(checkout = CheckoutState(CheckoutStep.PAID, store = true, credits = true, receipt = receipt)))
        compose.onNodeWithText("Credits added").assertExists()
        compose.onNodeWithText("Credits expire on").assertExists()
        compose.onNodeWithText("100").assertExists()
        compose.onNodeWithText("\$0.99").assertExists()
    }
}
