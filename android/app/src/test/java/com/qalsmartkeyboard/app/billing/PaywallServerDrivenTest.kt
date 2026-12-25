package com.qalsmartkeyboard.app.billing

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.api.billing.Money
import com.qalsmartkeyboard.api.billing.PaymentMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

/**
 * Rule U-R3: the paywall renders no price, saving or plan code of its own. Every price on screen is the store's or the
 * server's string, verbatim, however odd; with nothing from the server there is no price-like text at all; and no
 * billing string resource carries an amount.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class PaywallServerDrivenTest {
    @get:Rule val compose = createComposeRule()

    /** Every text and spoken label on screen (unmerged, so each piece is seen once). */
    private fun screenText(): List<String> =
        compose.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }

    private fun show(state: PlansState) {
        Locale.setDefault(Locale.US)
        compose.setContent {
            PaywallScreen(state, PlansActions(), onClose = {}, focusCredits = false, watchAdsContent = {})
        }
    }

    private fun assertNoneContains(vararg needles: String) {
        val text = screenText()
        needles.forEach { needle ->
            assertTrue("\"$needle\" is on screen: $text", text.none { it.contains(needle) })
        }
    }

    @Test fun storePlansShowTheStoresOwnStringsVerbatimAndNoSaving() {
        // A yearly plan far cheaper than twelve months: the client must still claim no saving (none is sent).
        val offers = listOf(
            StoreOffer("pkg_month", "prod_month_x", "MONTHLY", "Premium (Zekey)", "ZQ 7 777,77", 7_777_770_000, "USD"),
            StoreOffer("pkg_year", "prod_year_x", "ANNUAL", "Premium (Zekey)", "ZQ 1,01", 1_010_000, "USD"),
            StoreOffer("pkg_odd", "prod_odd_x", "OTHER", "Odd Plan Name ✦", "≈ 42 quux"),
        )
        val packs = listOf(CreditPack("PACK_CODE_Q", "Bag of Q", null, 17, null, Money(1, "USD", 2), "QQ 0.17", "store_q", "credits", "store_q"))
        show(
            PlansState(
                phase = PlansPhase.READY, buyer = BuyerKind.REGISTERED, storeFlow = true, storeOffers = offers,
                selectedOffer = "pkg_year", packs = packs, premiumBenefits = listOf("NOT_A_KNOWN_CODE"),
            ),
        )
        compose.onNodeWithText("ZQ 7 777,77").assertExists()
        compose.onNodeWithText("ZQ 1,01").assertExists()
        compose.onNodeWithText("≈ 42 quux").assertExists()
        compose.onNodeWithText("Odd Plan Name ✦").assertExists() // another period: the store's own name
        compose.onNodeWithText("Subscribe · ZQ 1,01 / year").assertExists()
        assertNoneContains("%", "Save", "prod_", "pkg_", "NOT_A_KNOWN_CODE", "PACK_CODE_Q", "1 USD", "0.01")
        compose.onNodeWithTag("paywall_benefits").assertDoesNotExist() // an unknown benefit code is left out
        compose.onNodeWithTag("paywall_tab_credits").performClick()
        compose.onNodeWithText("QQ 0.17").assertExists()
        compose.onNodeWithText("Buy 17 credits – QQ 0.17").assertExists()
        assertNoneContains("PACK_CODE_Q", "store_q", "0.01")
    }

    @Test fun gatewayPlansShowTheServersPricesVerbatimAndNoCodes() {
        val offers = listOf(
            PlanOffer("PRODUCT_CODE_Z", "Odd Product Name", null, "PLAN_CODE_Z", "MONTHLY", Money(123_456, "ETB", 2), "Br·1٬234.56 odd"),
            PlanOffer("PRODUCT_CODE_Z", "Odd Product Name", null, "PLAN_CODE_Z", "FORTNIGHTLY", Money(5, "ETB", 2), "Br·0.05 odd"),
        )
        val methods = listOf(PaymentMethod("METHOD_CODE_Z", "PROVIDER_CODE_Z", "Odd Wallet", "HOSTED_CHECKOUT", true, 1, true))
        show(
            PlansState(
                phase = PlansPhase.READY, buyer = BuyerKind.REGISTERED, offers = offers, methods = methods,
                selectedOffer = offers.first().key, selectedMethod = "METHOD_CODE_Z",
            ),
        )
        compose.onNodeWithText("Br·1٬234.56 odd").assertExists()
        compose.onNodeWithText("Br·0.05 odd").assertExists()
        compose.onNodeWithText("Pay Br·1٬234.56 odd · does not renew").assertExists()
        // a period the app has no word for shows the product's name, never the raw period or any code
        compose.onNodeWithText("Odd Product Name").assertExists()
        compose.onNodeWithText("Odd Wallet").assertExists()
        assertNoneContains("FORTNIGHTLY", "PRODUCT_CODE_Z", "PLAN_CODE_Z", "METHOD_CODE_Z", "PROVIDER_CODE_Z", "1,234.56", "%")
    }

    @Test fun aGatewayPriceWithoutADisplayStringIsTheServersMoney() {
        val offers = listOf(PlanOffer("P", "Premium", null, "PREMIUM", "MONTHLY", Money(98_765, "ETB", 2), null))
        show(PlansState(phase = PlansPhase.READY, buyer = BuyerKind.REGISTERED, offers = offers, selectedOffer = offers.first().key))
        compose.onNodeWithText(MoneyFormat.format(Money(98_765, "ETB", 2))).assertExists()
    }

    private fun assertNoPriceLikeTextWithNothingFromTheServer(storeFlow: Boolean) {
        val priceLike = Regex("""\d|[$€£¥]|\bBr\b|ETB|USD""")
        show(PlansState(phase = PlansPhase.READY, buyer = BuyerKind.REGISTERED, storeFlow = storeFlow))
        listOf("paywall_tab_pro", "paywall_tab_credits").forEach { tab ->
            compose.onNodeWithTag(tab).performClick()
            val offending = screenText().filter { priceLike.containsMatchIn(it) }
            assertEquals("$tab: price-like text", emptyList<String>(), offending)
            compose.onNodeWithTag("paywall_buy").assertDoesNotExist()
        }
    }

    @Test fun withNothingFromTheStoreNoPriceLikeTextAppears() = assertNoPriceLikeTextWithNothingFromTheServer(storeFlow = true)

    @Test fun withNothingFromTheServerNoPriceLikeTextAppears() = assertNoPriceLikeTextWithNothingFromTheServer(storeFlow = false)

    @Test fun noBillingStringResourceCarriesAnAmount() {
        val res = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")
        assertTrue("res not found from ${File(".").absolutePath}", res.isDirectory)
        val amount = Regex("""(\d[\d.,]*\s?(ETB|USD|EUR|Br|ብር|\$|€|£))|((ETB|USD|EUR|Br|ብር|\$|€|£)\s?\d)""")
        val placeholder = Regex("""%(\d+\$)?[a-z]""")
        val entry = Regex("""<string name="((?:pw|pw43|pay|plans|rewarded)_[a-z0-9_]*)"[^>]*>(.*?)</string>""")
        val files = res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty()
            .flatMap { dir -> dir.listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList() }
        var checked = 0
        val offending = files.flatMap { f ->
            entry.findAll(f.readText()).mapNotNull { m ->
                checked++
                val text = m.groupValues[2].replace(placeholder, "")
                "${f.parentFile.name}/${m.groupValues[1]}: ${m.groupValues[2]}".takeIf { amount.containsMatchIn(text) }
            }.toList()
        }
        assertTrue("no billing strings found", checked > 100)
        assertEquals(emptyList<String>(), offending)
    }
}
