package com.qalsmartkeyboard.app.a11y

import androidx.compose.ui.test.junit4.createComposeRule
import com.qalsmartkeyboard.app.billing.BuyerKind
import com.qalsmartkeyboard.app.billing.CreditPack
import com.qalsmartkeyboard.app.billing.CreditsInfo
import com.qalsmartkeyboard.api.billing.Money
import com.qalsmartkeyboard.app.billing.PaywallScreen
import com.qalsmartkeyboard.app.billing.PlansActions
import com.qalsmartkeyboard.app.billing.PlansPhase
import com.qalsmartkeyboard.app.billing.PlansState
import com.qalsmartkeyboard.app.billing.StoreOffer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U5.7: the server-driven paywall (plans, credits, every phase) at 200% font size. The texts here are samples; the screen draws what the server sends. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class PaywallFontScaleTest {
    @get:Rule val compose = createComposeRule()

    private val benefits = listOf("MONTHLY_AI_ALLOWANCES", "ALL_AI_FEATURES", "PREMIUM_THEMES", "VOICE_AND_REALTIME_ALLOWANCES", "AD_FREE", "UNLIMITED_PASSWORDS", "EARLY_ACCESS")
    private val offers = listOf(
        StoreOffer("pkg_month", "prod_month", "MONTHLY", "Premium (Zekey)", "ZQ 7 777,77", 7_777_770_000, "USD"),
        StoreOffer("pkg_year", "prod_year", "ANNUAL", "Premium (Zekey)", "ZQ 1 234,56 per year", 1_234_560_000, "USD"),
    )
    private val packs = listOf(
        CreditPack("PACK_S", "Small bag of credits", null, 17, null, Money(100, "USD", 2), "QQ 0.17", "store_s", "credits", "store_s"),
        CreditPack("PACK_M", "Medium bag of credits", null, 120, null, Money(500, "USD", 2), "QQ 1.20", "store_m", "credits", "store_m"),
        CreditPack("PACK_L", "Large bag of credits", null, 500, null, Money(1500, "USD", 2), "QQ 4.50", "store_l", "credits", "store_l"),
    )

    private val ready = PlansState(
        phase = PlansPhase.READY, buyer = BuyerKind.REGISTERED, storeFlow = true, storeOffers = offers, selectedOffer = "pkg_year",
        packs = packs, premiumBenefits = benefits, credits = CreditsInfo(40, null, 0),
    )

    @Test fun thePremiumTabFitsAndEveryPhaseFits() {
        compose.sweepAt200(
            "Paywall",
            listOf("Premium tab" to ready) + PlansPhase.entries.filter { it != PlansPhase.READY }.map { "phase $it" to PlansState(phase = it) },
        ) { state -> PaywallScreen(state, PlansActions(), onClose = {}, focusCredits = false, watchAdsContent = {}) }
    }

    @Test fun theCreditsTabFits() {
        compose.sweepAt200("Paywall, Credits tab", listOf("credits" to ready)) { state ->
            PaywallScreen(state, PlansActions(), onClose = {}, focusCredits = true, watchAdsContent = {})
        }
    }
}
