package com.qalsmartkeyboard.app.billing

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.api.billing.PaymentMethod
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import java.text.NumberFormat
import com.qalsmartkeyboard.ime.R as ImeR

internal enum class PaywallTab { PREMIUM, CREDITS, ADS }

/**
 * The tabs a channel shows. Free credits (rewarded ads) only in the store flow: direct builds never offered rewarded
 * ads, and whether they should is the owner's product decision, so the gateway keeps Premium and AI credits.
 */
internal fun paywallTabs(storeFlow: Boolean): List<PaywallTab> =
    if (storeFlow) listOf(PaywallTab.PREMIUM, PaywallTab.CREDITS, PaywallTab.ADS) else listOf(PaywallTab.PREMIUM, PaywallTab.CREDITS)

/** The widest the paywall's column grows on tablets and in landscape. */
private val MaxContentWidth = 560.dp

/**
 * The paywall (U4.3, Figma 32:485; ADR 0047) for both ways of buying: the store (`play`, RevenueCat) and the local
 * gateways (`direct`: telebirr, banks, cards through the hosted checkout). Tabs per channel ([paywallTabs]): Premium,
 * AI credits and, in the store flow only, Free credits (rewarded ads).
 *
 * Everything for sale is the server's or the store's (rule U-R3): plan cards from the store offering or the server's
 * products, prices exactly as formatted by the store or priced by the server, benefit lines from the server's benefit
 * codes, the payment options in the server's order. The client computes no price, per-month figure or saving. The
 * button and the terms under it follow the channel: the store's renewal wording, or the gateway's one payment that
 * does not renew.
 */
@Composable
fun PaywallScreen(
    state: PlansState,
    actions: PlansActions,
    onClose: () -> Unit,
    focusCredits: Boolean,
    modifier: Modifier = Modifier,
    watchAdsContent: @Composable (Modifier) -> Unit = { WatchAdsTab(it, onWalletRefresh = actions.retry) },
) {
    val context = LocalContext.current
    val opening = if (focusCredits || state.creditsOnly) PaywallTab.CREDITS else PaywallTab.PREMIUM
    var tab by rememberSaveable { mutableStateOf(opening.name) }
    var customerCenter by rememberSaveable { mutableStateOf(false) }
    var packChoice by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedPack = packChoice?.takeIf { code -> state.packs.any { it.productCode == code } }
        ?: state.packs.getOrNull(state.packs.size / 2)?.productCode
    if (focusCredits) LaunchedEffect(Unit) { actions.creditsFocused() }
    val tabs = paywallTabs(state.storeFlow)
    val current = PaywallTab.valueOf(tab).takeIf { it in tabs } ?: tabs.first()
    // At a very large font scale a fixed footer would cover most of the page: it then scrolls with the content.
    val fixedFooter = LocalDensity.current.fontScale <= 1.5f
    val footer: @Composable () -> Unit = {
        when (current) {
            PaywallTab.PREMIUM -> PremiumFooter(state, actions)
            PaywallTab.CREDITS -> CreditsFooter(state, actions, selectedPack)
            PaywallTab.ADS -> Unit
        }
    }

    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            PaywallTopBar(
                onClose = onClose,
                // Restoring is a store action; the gateway's one-time payments have nothing to restore.
                restore = if (state.storeFlow) (if (state.buyer == BuyerKind.REGISTERED) actions.restore else actions.signIn) else null,
                restoring = state.restoring,
            )
            Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().padding(horizontal = ZekeySpacing.s16),
                    verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
                ) {
                    PaywallHeader()
                    PaywallTabs(tabs, current) { tab = it.name }
                    state.message?.let { Message(it, actions) }
                    state.notice?.let { PaywallNote(it) }
                    when (current) {
                        PaywallTab.PREMIUM -> PremiumTab(state, actions, onManage = { openPlaySubscriptions(context) }, onCustomerCenter = { customerCenter = true })
                        PaywallTab.CREDITS -> CreditsTab(state, actions, selectedPack) { packChoice = it }
                        PaywallTab.ADS -> watchAdsContent(Modifier.fillMaxWidth())
                    }
                    if (!fixedFooter) footer()
                    Spacer(Modifier.height(ZekeySpacing.s16).navigationBarsPadding())
                }
            }
            if (fixedFooter) footer()
        }
        StoreCustomerCenterOverlay(customerCenter) { customerCenter = false }
    }
}

private fun openPlaySubscriptions(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/account/subscriptions"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

// ---------------------------------------------------------------- header and tabs

@Composable
private fun PaywallTopBar(onClose: () -> Unit, restore: (() -> Unit)?, restoring: Boolean) {
    val colors = ZekeyTheme.colors
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = ZekeySpacing.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp).testTag("paywall_close")) {
            Icon(painterResource(ImeR.drawable.zk_ic_x), contentDescription = stringResource(R.string.pw_close), tint = colors.iconDefault)
        }
        Spacer(Modifier.weight(1f))
        if (restore != null) {
            TextButton(onClick = restore, enabled = !restoring, modifier = Modifier.heightIn(min = 48.dp).testTag("paywall_restore")) {
                if (restoring) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.accent)
                    Spacer(Modifier.width(ZekeySpacing.s8))
                }
                Text(stringResource(R.string.pw_restore), color = colors.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PaywallHeader() {
    val colors = ZekeyTheme.colors
    Column(Modifier.fillMaxWidth().padding(top = ZekeySpacing.s4), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(MaterialTheme.shapes.medium).background(colors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(ImeR.drawable.zk_ic_crown), contentDescription = null, tint = colors.textOnAccent, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(ZekeySpacing.s16))
        Text(
            stringResource(R.string.pw_title),
            color = colors.textPrimary,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(ZekeySpacing.s6))
        Text(
            stringResource(R.string.pw_subtitle),
            color = colors.textSecondary,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = ZekeySpacing.s16),
        )
    }
}

/** Premium · AI credits · Free credits: one tab row (TalkBack: tabs with their selected state). */
@Composable
private fun PaywallTabs(shown: List<PaywallTab>, selected: PaywallTab, onSelect: (PaywallTab) -> Unit) {
    val colors = ZekeyTheme.colors
    val tabs = listOf(
        Triple(PaywallTab.PREMIUM, R.string.pw_tab_pro, "paywall_tab_pro"),
        Triple(PaywallTab.CREDITS, R.string.pay_credits_header, "paywall_tab_credits"),
        Triple(PaywallTab.ADS, R.string.pw43_tab_free_credits, "paywall_tab_ads"),
    ).filter { it.first in shown }
    val segment = MaterialTheme.shapes.extraSmall
    Row(
        Modifier.padding(top = ZekeySpacing.s8)
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceMuted)
            .padding(ZekeySpacing.s4)
            .selectableGroup(),
    ) {
        tabs.forEach { (value, label, tag) ->
            val isSelected = value == selected
            Box(
                Modifier.weight(1f)
                    .heightIn(min = 48.dp)
                    .fillMaxHeight()
                    .clip(segment)
                    .then(if (isSelected) Modifier.background(colors.surfaceRaised).border(1.dp, colors.borderSubtle, segment) else Modifier)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(value) })
                    .testTag(tag)
                    .padding(horizontal = ZekeySpacing.s4, vertical = ZekeySpacing.s6),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(label),
                    color = if (isSelected) colors.textPrimary else colors.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- Premium

@Composable
private fun PremiumTab(state: PlansState, actions: PlansActions, onManage: () -> Unit, onCustomerCenter: () -> Unit) {
    val active = state.current?.isFree == false
    if (active) {
        PremiumActivePanel(state)
        if (state.storeFlow) {
            TextButton(onClick = onCustomerCenter, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("paywall_customer_center")) {
                Text(stringResource(R.string.pw_customer_center), color = ZekeyTheme.colors.accent)
            }
        }
    }
    PremiumBenefits(state.premiumBenefits)
    if (state.storeFlow) {
        // A store subscriber manages the subscription in Google Play; there is nothing to buy on top.
        if (!active) {
            val offers = orderedOffers(state.storeOffers)
            if (offers.isEmpty()) {
                EmptyNote(stringResource(R.string.pw_empty_body))
            } else {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
                    offers.forEach { offer ->
                        StorePlanCard(offer, offer.id == state.selectedOffer) { actions.selectOffer(offer.id) }
                    }
                }
            }
        }
        TextButton(onClick = onManage, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("paywall_manage")) {
            Text(stringResource(R.string.pw_manage_google_play), color = ZekeyTheme.colors.accent)
        }
    } else {
        // A gateway plan is a term paid once: a member may buy another term before this one ends.
        if (state.offers.isEmpty()) {
            EmptyNote(stringResource(R.string.pay_unavailable_title))
        } else {
            val products = state.offers.groupBy { it.productCode }.values
            products.forEach { group ->
                val product = group.first()
                if (products.size > 1) PaywallSectionTitle(product.productName)
                product.description?.let { PaywallNote(it) }
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
                    group.forEach { offer ->
                        GatewayPlanCard(offer, offer.key == state.selectedOffer) { actions.selectOffer(offer.key) }
                    }
                }
            }
            PaymentMethods(state, actions)
            if (state.buyer != BuyerKind.REGISTERED) PaywallNote(stringResource(R.string.pay_guest_note))
        }
    }
}

/** The store's plans in a steady order: monthly, yearly, six months, then any other. */
private fun orderedOffers(offers: List<StoreOffer>): List<StoreOffer> {
    val rank = mapOf("MONTHLY" to 0, "ANNUAL" to 1, "SEMIANNUAL" to 2)
    return offers.sortedBy { rank[it.period] ?: 3 }
}

@Composable
private fun PremiumActivePanel(state: PlansState) {
    val colors = ZekeyTheme.colors
    val current = state.current
    val until = current?.untilMs?.let { stringResource(R.string.pw_pro_active_until, MoneyFormat.date(it)) }
        ?: stringResource(R.string.pw_pro_active_body)
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.accentSoft).padding(ZekeySpacing.s16)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
    ) {
        Text(stringResource(R.string.pw_pro_active), color = colors.textPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        Text(until, color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (!state.storeFlow && current?.manualRenew == true) {
            Text(stringResource(R.string.pay_plan_manual), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

/** The benefit lines: the server's benefit codes, each in the app's words (unknown codes are left out). */
@Composable
private fun PremiumBenefits(codes: List<String>) {
    val benefits = codes.mapNotNull(::benefitTitle).distinct()
    if (benefits.isEmpty()) return
    val colors = ZekeyTheme.colors
    PaywallCard(Modifier.testTag("paywall_benefits")) {
        benefits.forEach { title ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(colors.successSoft), contentAlignment = Alignment.Center) {
                    Icon(painterResource(ImeR.drawable.zk_ic_check), contentDescription = null, tint = colors.success, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(ZekeySpacing.s12))
                Text(stringResource(title), color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            }
        }
    }
}

private fun benefitTitle(code: String): Int? = when (code) {
    "MONTHLY_AI_ALLOWANCES" -> R.string.pw_benefit_allowances_title
    "ALL_AI_FEATURES" -> R.string.pw_benefit_all_ai_title
    "PREMIUM_THEMES" -> R.string.pw_benefit_themes_title
    "VOICE_AND_REALTIME_ALLOWANCES" -> R.string.pw_benefit_voice_title
    "AD_FREE" -> R.string.pw_benefit_ad_free_title
    "UNLIMITED_PASSWORDS" -> R.string.pw_benefit_unlimited_passwords_title
    "EARLY_ACCESS" -> R.string.pw_benefit_early_access_title
    else -> null
}

/** A store plan: the period in the app's words (the store's own title for any other period) and the store's price. */
@Composable
private fun StorePlanCard(offer: StoreOffer, selected: Boolean, onSelect: () -> Unit) {
    val title = when (offer.period) {
        "MONTHLY" -> stringResource(R.string.pw_monthly)
        "ANNUAL" -> stringResource(R.string.pw_yearly)
        "SEMIANNUAL" -> stringResource(R.string.pay_period_semiannual)
        else -> offer.title
    }
    val subtitle = when (offer.period) {
        "MONTHLY" -> stringResource(R.string.pw_billed_monthly)
        "ANNUAL" -> stringResource(R.string.pw_billed_yearly)
        "SEMIANNUAL" -> stringResource(R.string.pw43_billed_six_months)
        else -> null
    }
    PlanCard("sub_card_" + offer.id, title, subtitle, offer.price, selected, onSelect)
}

/** A gateway plan: the period in the app's words (the product's name for any other period) and the server's price. */
@Composable
private fun GatewayPlanCard(offer: PlanOffer, selected: Boolean, onSelect: () -> Unit) {
    PlanCard(
        tag = "plan_card_" + offer.key,
        title = periodName(offer.period) ?: offer.productName,
        subtitle = periodTerm(offer.period),
        price = gatewayPrice(offer),
        selected = selected,
        onSelect = onSelect,
    )
}

private fun gatewayPrice(offer: PlanOffer): String = offer.displayPrice ?: MoneyFormat.format(offer.price)

@Composable
private fun PlanCard(tag: String, title: String, subtitle: String?, price: String?, selected: Boolean, onSelect: () -> Unit) {
    val colors = ZekeyTheme.colors
    PaywallOption(selected = selected, onSelect = onSelect, testTag = tag) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (price != null) {
            Spacer(Modifier.width(ZekeySpacing.s8))
            Text(price, color = colors.textPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
        }
    }
}

/** "Pay with": the gateway's payment options in the server's order, the default first. */
@Composable
private fun PaymentMethods(state: PlansState, actions: PlansActions) {
    if (state.methods.isEmpty()) return
    PaywallSectionTitle(stringResource(R.string.pay_with_header))
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
        state.methods.forEach { m ->
            val colors = ZekeyTheme.colors
            PaywallOption(selected = m.methodCode == state.selectedMethod, onSelect = { actions.selectMethod(m.methodCode) }, testTag = "method_" + m.methodCode) {
                Column(Modifier.weight(1f)) {
                    Text(m.displayName, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    methodSummary(m)?.let { Text(it, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

@Composable
private fun methodSummary(m: PaymentMethod): String? {
    val parts = listOfNotNull(
        if (m.isDefault) stringResource(R.string.pay_method_recommended) else null,
        if (m.methodType == "HOSTED_CHECKOUT") stringResource(R.string.pay_method_hosted) else null,
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun PremiumFooter(state: PlansState, actions: PlansActions) {
    if (state.storeFlow && state.current?.isFree == false) return
    val starting = state.checkout.step == CheckoutStep.STARTING
    val guest = state.buyer != BuyerKind.REGISTERED
    if (state.storeFlow) {
        if (state.storeOffers.isEmpty()) return
        val offer = state.storeOffers.firstOrNull { it.id == state.selectedOffer }
        val label = offer?.let { o ->
            stringResource(R.string.pw43_cta_subscribe, listOfNotNull(o.price, priceSuffix(o.period)).joinToString(" "))
        } ?: stringResource(R.string.pay_buy_store)
        PaywallFooter(stringResource(R.string.pay_terms_store)) {
            PaywallPrimaryButton(
                label = label,
                icon = null,
                // A guest browses with the store's prices; the purchase tap asks to sign in first.
                onClick = if (guest) actions.signIn else actions.buyFromStore,
                enabled = !starting && (guest || offer != null),
                loading = starting,
                testTag = "paywall_buy",
            )
        }
    } else {
        if (state.offers.isEmpty()) return
        val offer = state.selected
        val label = when {
            guest -> stringResource(R.string.pay_sign_in_to_buy)
            offer != null -> stringResource(R.string.pw43_cta_pay_no_renew, gatewayPrice(offer))
            else -> stringResource(R.string.pay_buy_store)
        }
        PaywallFooter(stringResource(R.string.pay_terms)) {
            PaywallPrimaryButton(
                label = label,
                icon = null,
                onClick = if (guest) actions.signIn else actions.buy,
                enabled = !starting && (guest || state.selectedOffer != null),
                loading = starting,
                testTag = "paywall_buy",
            )
        }
    }
}

@Composable
private fun priceSuffix(period: String): String? = when (period) {
    "ANNUAL" -> stringResource(R.string.pw_per_year)
    "SEMIANNUAL" -> stringResource(R.string.pw_per_six_months)
    "MONTHLY" -> stringResource(R.string.pw_per_month)
    else -> null
}

// ---------------------------------------------------------------- AI credits

@Composable
private fun CreditsTab(state: PlansState, actions: PlansActions, selectedPack: String?, onSelectPack: (String) -> Unit) {
    state.credits?.let { CreditBalanceCard(it) }
    if (state.packs.isEmpty()) {
        EmptyNote(stringResource(if (state.storeFlow) R.string.pw_empty_body else R.string.pw43_credits_empty))
        return
    }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
        state.packs.forEach { pack ->
            CreditPackCard(pack, packPrice(state, pack), pack.productCode == selectedPack) { onSelectPack(pack.productCode) }
        }
    }
    if (!state.storeFlow) PaymentMethods(state, actions)
    if (state.buyer != BuyerKind.REGISTERED) PaywallNote(stringResource(R.string.pay_credits_guest_note))
    TextButton(onClick = actions.openHistory, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("credit_history_open")) {
        Text(stringResource(R.string.pay_credits_history), color = ZekeyTheme.colors.accent)
    }
}

/** A store market never shows the server's placeholder price: the store's own, or none (a guest has not met the store). */
private fun packPrice(state: PlansState, pack: CreditPack): String? =
    pack.displayPrice ?: if (state.storeFlow) null else MoneyFormat.format(pack.price)

/** The balance: "120", and "100 expire on 24 Nov 2027" under it when a lot expires. */
@Composable
private fun CreditBalanceCard(c: CreditsInfo) {
    val colors = ZekeyTheme.colors
    val expiry = c.nextExpiryMs?.let { ms ->
        stringResource(if (c.expiringUnits >= c.balance) R.string.pay_credits_expire_all else R.string.pay_credits_expire_some, c.expiringUnits, MoneyFormat.date(ms))
    }
    PaywallCard(Modifier.testTag("credits_balance").semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(colors.accentSoft), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_pw_coins), contentDescription = null, tint = colors.accent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(ZekeySpacing.s12))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.pay_credits_balance), color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                expiry?.let { Text(it, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
            }
            Spacer(Modifier.width(ZekeySpacing.s8))
            Text(NumberFormat.getIntegerInstance().format(c.balance), color = colors.textPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CreditPackCard(pack: CreditPack, price: String?, selected: Boolean, onSelect: () -> Unit) {
    val colors = ZekeyTheme.colors
    val terms = pack.validityDays?.let {
        stringResource(R.string.pay_pack_terms, pluralStringResource(R.plurals.pay_valid_days, it, it))
    } ?: stringResource(R.string.pay_pack_terms_short)
    PaywallOption(selected = selected, onSelect = onSelect, testTag = "pack_card_" + pack.productCode) {
        Column(Modifier.weight(1f)) {
            Text(pack.name, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(pluralStringResource(R.plurals.pay_credits_count, pack.credits.toInt(), pack.credits.toInt()), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            pack.description?.let { Text(it, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
            Text(terms, color = colors.textTertiary, style = MaterialTheme.typography.bodySmall)
        }
        if (price != null) {
            Spacer(Modifier.width(ZekeySpacing.s8))
            Text(price, color = colors.textPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun CreditsFooter(state: PlansState, actions: PlansActions, selectedPack: String?) {
    if (state.packs.isEmpty()) return
    val starting = state.checkout.step == CheckoutStep.STARTING
    val guest = state.buyer != BuyerKind.REGISTERED
    val pack = state.packs.firstOrNull { it.productCode == selectedPack }
    val price = pack?.let { packPrice(state, it) }
    val label = when {
        guest -> stringResource(R.string.pay_sign_in_to_buy)
        pack != null && price != null -> stringResource(R.string.pw_cta_credits, NumberFormat.getIntegerInstance().format(pack.credits), price)
        else -> stringResource(R.string.pw_buy_credits_title)
    }
    PaywallFooter(stringResource(if (state.storeFlow) R.string.pw_credits_note else R.string.pay_credits_terms)) {
        PaywallPrimaryButton(
            label = label,
            icon = null,
            onClick = { if (guest) actions.signIn() else pack?.let { actions.buyPack(it.productCode) } },
            enabled = !starting && (guest || price != null),
            loading = starting,
            testTag = "paywall_buy",
        )
    }
}

// ---------------------------------------------------------------- shared pieces

/** The bottom of a tab: its one button and, right under it, the channel's terms in the app's existing wording. */
@Composable
private fun PaywallFooter(terms: String, button: @Composable () -> Unit) {
    val colors = ZekeyTheme.colors
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(color = colors.borderSubtle)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().navigationBarsPadding()
                    .padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s12),
                verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                button()
                Text(
                    terms,
                    color = colors.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag("paywall_terms"),
                )
            }
        }
    }
}

@Composable
private fun PaywallSectionTitle(text: String) {
    Text(
        text,
        color = ZekeyTheme.colors.textPrimary,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = ZekeySpacing.s8).semantics { heading() },
    )
}

@Composable
private fun PaywallNote(text: String) {
    Text(text, color = ZekeyTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun EmptyNote(body: String) {
    val colors = ZekeyTheme.colors
    PaywallCard(Modifier.padding(vertical = ZekeySpacing.s8)) {
        Text(stringResource(R.string.pw_empty_title), color = colors.textPrimary, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text(body, color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
