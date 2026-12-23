package com.qalsmartkeyboard.app.billing

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import java.text.NumberFormat
import kotlin.math.roundToInt
import com.qalsmartkeyboard.ime.R as ImeR

private enum class PaywallTab { PREMIUM, CREDITS, ADS }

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
    var tab by rememberSaveable { mutableStateOf(if (focusCredits) PaywallTab.CREDITS.name else PaywallTab.PREMIUM.name) }
    var customerCenter by rememberSaveable { mutableStateOf(false) }
    var packChoice by rememberSaveable { mutableStateOf<String?>(null) }
    val effectivePack = packChoice?.takeIf { code -> state.packs.any { it.productCode == code } }
        ?: state.packs.getOrNull(state.packs.size / 2)?.productCode
    if (focusCredits) LaunchedEffect(Unit) { actions.creditsFocused() }

    Box(modifier.fillMaxSize().background(paywallBackgroundBrush())) {
        Column(Modifier.fillMaxSize()) {
            PaywallHeader(
                onClose = onClose,
                restoring = state.restoring,
                onRestore = if (state.buyer == BuyerKind.REGISTERED) actions.restore else actions.signIn,
            )
            SegmentedControl(
                selected = PaywallTab.valueOf(tab),
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 8.dp),
            ) { tab = it.name }
            state.message?.let { Message(it, actions) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                when (PaywallTab.valueOf(tab)) {
                    PaywallTab.PREMIUM -> PremiumTab(state, actions, onManage = { openPlaySubscriptions(context) }, onCustomerCenter = { customerCenter = true })
                    PaywallTab.CREDITS -> CreditsTab(state, actions, effectivePack) { packChoice = it }
                    PaywallTab.ADS -> watchAdsContent(Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(20.dp).navigationBarsPadding())
            }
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

@Composable
private fun PaywallHeader(onClose: () -> Unit, restoring: Boolean, onRestore: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().statusBarsPadding().height(76.dp)) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(42.dp)
                        .clip(CircleShape)
                        .background(Color(0x33241735))
                        .border(1.dp, PaywallBorder, CircleShape)
                        .clickable(role = Role.Button, onClick = onClose)
                        .testTag("paywall_close"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(ImeR.drawable.zk_ic_x), contentDescription = stringResource(R.string.pw_close), tint = PaywallText, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.heightIn(min = 42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .border(1.dp, PaywallBorder, RoundedCornerShape(21.dp))
                        .then(if (!restoring) Modifier.clickable(role = Role.Button, onClick = onRestore) else Modifier)
                        .padding(horizontal = 13.dp)
                        .testTag("paywall_restore")
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (restoring) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = PaywallLight)
                    } else {
                        Icon(painterResource(R.drawable.ic_pw_restore), contentDescription = null, tint = PaywallLight, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.pw_restore), color = PaywallText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                }
            }
            CrownGlow(Modifier.align(Alignment.Center).size(66.dp))
        }
        val title = stringResource(R.string.pw_title)
        Text(
            buildAnnotatedString {
                val premium = title.substringAfterLast(' ')
                append(title.removeSuffix(premium))
                withStyle(SpanStyle(color = PaywallBright)) { append(premium) }
            },
            color = PaywallText,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
        )
        Text(
            stringResource(R.string.pw_subtitle),
            color = PaywallTextSecondary,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun CrownGlow(modifier: Modifier = Modifier, iconSize: androidx.compose.ui.unit.Dp = 42.dp) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(PaywallBright.copy(alpha = 0.62f), PaywallPrimary.copy(alpha = 0.18f), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.62f,
                ),
                radius = size.minDimension * 0.62f,
            )
        }
        Icon(painterResource(ImeR.drawable.zk_ic_crown), contentDescription = null, tint = PaywallLight, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun SegmentedControl(selected: PaywallTab, modifier: Modifier = Modifier, onSelect: (PaywallTab) -> Unit) {
    Row(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(29.dp))
            .background(Color(0xAA120D1E))
            .border(1.dp, PaywallBorder, RoundedCornerShape(29.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Segment(selected == PaywallTab.PREMIUM, ImeR.drawable.zk_ic_crown, stringResource(R.string.pw_tab_pro), Modifier.weight(1f).testTag("paywall_tab_pro")) { onSelect(PaywallTab.PREMIUM) }
        Segment(selected == PaywallTab.CREDITS, R.drawable.ic_pw_coins, stringResource(R.string.pw_tab_credits), Modifier.weight(1f).testTag("paywall_tab_credits")) { onSelect(PaywallTab.CREDITS) }
        Segment(selected == PaywallTab.ADS, R.drawable.ic_pw_play, stringResource(R.string.pw_tab_ads), Modifier.weight(1f).testTag("paywall_tab_ads")) { onSelect(PaywallTab.ADS) }
    }
}

@Composable
private fun Segment(selected: Boolean, icon: Int, title: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(25.dp))
            .then(if (selected) Modifier.background(paywallGradientBrush()) else Modifier)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 4.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (selected) PaywallOnGradient else PaywallTextSecondary
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(7.dp))
        Text(title, color = tint, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun orderedOffers(offers: List<StoreOffer>): List<StoreOffer> {
    val rank = mapOf("MONTHLY" to 0, "ANNUAL" to 1, "SEMIANNUAL" to 2)
    return offers.sortedBy { rank[it.period] ?: 3 }
}

private fun annualSavings(offers: List<StoreOffer>): Int {
    val monthly = offers.firstOrNull { it.period == "MONTHLY" }?.priceAmountMicros ?: return 0
    val annual = offers.firstOrNull { it.period == "ANNUAL" }?.priceAmountMicros ?: return 0
    if (monthly <= 0 || annual <= 0) return 0
    val pct = ((monthly - annual / 12.0) / monthly * 100).roundToInt()
    return if (pct in 1..99) pct else 0
}

private fun formatMicros(amountMicros: Long, currencyCode: String): String? = try {
    val format = NumberFormat.getCurrencyInstance()
    format.currency = java.util.Currency.getInstance(currencyCode)
    format.format(amountMicros / 1e6)
} catch (_: IllegalArgumentException) {
    null
}

@Composable
private fun PremiumTab(state: PlansState, actions: PlansActions, onManage: () -> Unit, onCustomerCenter: () -> Unit) {
    val active = state.current?.isFree == false
    val offers = orderedOffers(state.storeOffers)
    Column(
        Modifier.padding(horizontal = 5.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.verticalGradient(listOf(PaywallCardElevated, PaywallCard)))
            .border(1.dp, PaywallBorder, RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GoPremiumCard()
        if (active) {
            PremiumActivePanel(state)
            TextButton(onClick = onCustomerCenter, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("paywall_customer_center")) {
                Text(stringResource(R.string.pw_customer_center), color = PaywallLight)
            }
        } else if (offers.isEmpty()) {
            EmptyNote()
        } else {
            val savings = annualSavings(offers)
            val monthly = offers.firstOrNull { it.period == "MONTHLY" }
            val annual = offers.firstOrNull { it.period == "ANNUAL" }
            val comparison = if (monthly != null && annual != null && monthly.currencyCode == annual.currencyCode && monthly.priceAmountMicros > 0) {
                formatMicros(monthly.priceAmountMicros * 12, monthly.currencyCode)
            } else {
                null
            }
            offers.forEach { offer ->
                SubscriptionRow(
                    offer = offer,
                    savings = savings,
                    comparisonPrice = comparison.takeIf { offer.period == "ANNUAL" && savings > 0 },
                    selected = offer.id == state.selectedOffer,
                ) { actions.selectOffer(offer.id) }
            }
            val starting = state.checkout.step == CheckoutStep.STARTING
            val guest = state.buyer != BuyerKind.REGISTERED
            val offer = state.storeOffers.firstOrNull { it.id == state.selectedOffer }
            PaywallPrimaryButton(
                label = stringResource(R.string.pw_cta_pro),
                icon = ImeR.drawable.zk_ic_crown,
                onClick = if (guest) actions.signIn else actions.buyFromStore,
                enabled = !starting && (guest || offer != null),
                loading = starting,
                testTag = "paywall_buy",
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        ReassuranceRow(onManage)
        PremiumBenefits(state)
    }
}

@Composable
private fun GoPremiumCard() {
    Box(
        Modifier.fillMaxWidth()
            .heightIn(min = 132.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val first = Path().apply {
                moveTo(0f, size.height * 0.48f)
                cubicTo(size.width * 0.25f, size.height * 0.18f, size.width * 0.45f, size.height * 0.78f, size.width, size.height * 0.28f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(first, Brush.horizontalGradient(listOf(Color.Transparent, PaywallPrimary.copy(alpha = 0.25f), PaywallBright.copy(alpha = 0.08f))))
            val second = Path().apply {
                moveTo(0f, size.height * 0.72f)
                cubicTo(size.width * 0.36f, size.height * 0.38f, size.width * 0.58f, size.height * 0.96f, size.width, size.height * 0.55f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(second, Brush.horizontalGradient(listOf(Color.Transparent, PaywallBright.copy(alpha = 0.18f), Color.Transparent)))
        }
        Row(Modifier.fillMaxSize().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(stringResource(R.string.pw_go_premium), color = PaywallText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(5.dp))
                Text(stringResource(R.string.pw_go_premium_body), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
            }
            CrownIllustration(Modifier.width(102.dp).height(104.dp))
        }
    }
}

@Composable
private fun CrownIllustration(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width * 0.58f
            val cy = size.height * 0.72f
            drawCircle(
                brush = Brush.radialGradient(listOf(PaywallBright.copy(alpha = 0.58f), PaywallPrimary.copy(alpha = 0.16f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(cx, size.height * 0.35f), radius = size.minDimension * 0.52f),
                radius = size.minDimension * 0.52f,
                center = androidx.compose.ui.geometry.Offset(cx, size.height * 0.35f),
            )
            drawOval(Color(0xFF321B4F), topLeft = androidx.compose.ui.geometry.Offset(cx - size.width * 0.31f, cy - size.height * 0.09f), size = androidx.compose.ui.geometry.Size(size.width * 0.62f, size.height * 0.18f))
            drawRect(Brush.verticalGradient(listOf(Color(0xFF2A1544), Color(0xFF130A20))), topLeft = androidx.compose.ui.geometry.Offset(cx - size.width * 0.31f, cy), size = androidx.compose.ui.geometry.Size(size.width * 0.62f, size.height * 0.25f))
            drawOval(Color(0xFF5B2B82), topLeft = androidx.compose.ui.geometry.Offset(cx - size.width * 0.31f, cy - size.height * 0.08f), size = androidx.compose.ui.geometry.Size(size.width * 0.62f, size.height * 0.16f))
        }
        Icon(
            painterResource(ImeR.drawable.zk_ic_crown),
            contentDescription = null,
            tint = PaywallLight,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(58.dp),
        )
    }
}

@Composable
private fun SubscriptionRow(offer: StoreOffer, savings: Int, comparisonPrice: String?, selected: Boolean, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.fillMaxWidth()
            .testTag("sub_card_" + offer.id)
            .clip(shape)
            .background(if (selected) Brush.horizontalGradient(listOf(PaywallPrimary.copy(alpha = 0.26f), PaywallCardElevated)) else Brush.horizontalGradient(listOf(PaywallCard, PaywallCard)))
            .border(if (selected) 2.dp else 1.dp, if (selected) PaywallBright else PaywallBorder.copy(alpha = 0.75f), shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 13.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioDot(selected)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(planTitle(offer), color = PaywallText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (offer.period == "ANNUAL" && savings > 0) {
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.clip(RoundedCornerShape(11.dp)).background(paywallGradientBrush()).padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Text(stringResource(R.string.pw_save_value, savings), color = PaywallOnGradient, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(planSubtitle(offer), color = PaywallTextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(offer.price, color = PaywallText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                    priceSuffix(offer.period)?.let { Text(it, color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium) }
                }
                comparisonPrice?.let {
                    Text(it, color = PaywallTextSecondary.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall, textDecoration = TextDecoration.LineThrough)
                }
            }
        }
    }
}

@Composable
private fun planTitle(offer: StoreOffer): String = when (offer.period) {
    "MONTHLY" -> stringResource(R.string.pw_monthly)
    "ANNUAL" -> stringResource(R.string.pw_yearly)
    else -> offer.title
}

@Composable
private fun planSubtitle(offer: StoreOffer): String = when (offer.period) {
    "MONTHLY" -> stringResource(R.string.pw_billed_monthly)
    "ANNUAL" -> stringResource(R.string.pw_billed_yearly)
    "SEMIANNUAL" -> stringResource(R.string.pw_six_months_of_pro)
    else -> offer.title
}

@Composable
private fun priceSuffix(period: String): String? = when (period) {
    "ANNUAL" -> stringResource(R.string.pw_per_year)
    "SEMIANNUAL" -> stringResource(R.string.pw_per_six_months)
    "MONTHLY" -> stringResource(R.string.pw_per_month)
    else -> null
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        Modifier.size(25.dp).border(2.dp, if (selected) PaywallBright else PaywallTextSecondary.copy(alpha = 0.65f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(13.dp).clip(CircleShape).background(PaywallBright))
    }
}

@Composable
private fun PremiumActivePanel(state: PlansState) {
    val until = state.current?.untilMs?.let { stringResource(R.string.pw_pro_active_until, MoneyFormat.date(it)) }
        ?: stringResource(R.string.pw_pro_active_body)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PaywallPrimary.copy(alpha = 0.13f)).border(1.dp, PaywallBorder, RoundedCornerShape(18.dp)).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CrownGlow(Modifier.size(52.dp), iconSize = 28.dp)
        Text(stringResource(R.string.pw_pro_active), color = PaywallText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        Text(until, color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ReassuranceRow(onManage: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        ReassuranceItem(R.drawable.ic_pw_restore, stringResource(R.string.pw_cancel_anytime), Modifier.weight(1f), null, null)
        ReassuranceDivider()
        ReassuranceItem(R.drawable.ic_pw_play, stringResource(R.string.pw_manage_google_play), Modifier.weight(1.25f), onManage, "paywall_manage")
        ReassuranceDivider()
        ReassuranceItem(ImeR.drawable.zk_ic_shield, stringResource(R.string.pw_secure_private), Modifier.weight(1f), null, null)
    }
}

@Composable
private fun ReassuranceItem(icon: Int, label: String, modifier: Modifier, onClick: (() -> Unit)?, tag: String?) {
    Row(
        modifier.heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = PaywallLight, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = PaywallTextSecondary, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun ReassuranceDivider() {
    Box(Modifier.padding(horizontal = 5.dp).width(1.dp).height(26.dp).background(PaywallBorder))
}

@Composable
private fun PremiumBenefits(state: PlansState) {
    val benefits = benefitRows(state.premiumBenefits)
    if (benefits.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, PaywallBorder))))
            Text(stringResource(R.string.pw_benefits_title), color = PaywallText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp).semantics { heading() })
            Box(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(PaywallBorder, Color.Transparent))))
        }
        benefits.forEach { BenefitRow(it) }
    }
}

private data class BenefitSpec(val icon: Int, val title: Int, val body: Int)

@Composable
private fun benefitRows(codes: List<String>): List<BenefitSpec> {
    return codes.mapNotNull {
        when (it) {
            "MONTHLY_AI_ALLOWANCES" -> BenefitSpec(R.drawable.ic_pw_infinity, R.string.pw_benefit_allowances_title, R.string.pw_benefit_allowances_body)
            "ALL_AI_FEATURES" -> BenefitSpec(ImeR.drawable.zk_ic_sparkles, R.string.pw_benefit_all_ai_title, R.string.pw_benefit_all_ai_body)
            "PREMIUM_THEMES" -> BenefitSpec(R.drawable.ic_pw_layers, R.string.pw_benefit_themes_title, R.string.pw_benefit_themes_body)
            "VOICE_AND_REALTIME_ALLOWANCES" -> BenefitSpec(ImeR.drawable.zk_ic_mic, R.string.pw_benefit_voice_title, R.string.pw_benefit_voice_body)
            "AD_FREE" -> BenefitSpec(ImeR.drawable.zk_ic_shield, R.string.pw_benefit_ad_free_title, R.string.pw_benefit_ad_free_body)
            "EARLY_ACCESS" -> BenefitSpec(ImeR.drawable.zk_ic_sparkles, R.string.pw_benefit_early_access_title, R.string.pw_benefit_early_access_body)
            else -> null
        }
    }.distinctBy { it.title }
}

@Composable
private fun BenefitRow(benefit: BenefitSpec) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(PaywallCard)
            .border(1.dp, PaywallBorder.copy(alpha = 0.8f), RoundedCornerShape(17.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(PaywallPrimary.copy(alpha = 0.24f)), contentAlignment = Alignment.Center) {
            Icon(painterResource(benefit.icon), contentDescription = null, tint = PaywallLight, modifier = Modifier.size(23.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(benefit.title), color = PaywallText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Icon(painterResource(ImeR.drawable.zk_ic_check), contentDescription = null, tint = PaywallSuccess, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun CreditsTab(state: PlansState, actions: PlansActions, selectedPack: String?, onSelectPack: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(stringResource(R.string.pw_buy_credits_title), color = PaywallText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.pw_buy_credits_body), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
        }
        state.credits?.let { credits -> BalanceCard(credits) }
        if (state.packs.isEmpty()) {
            EmptyNote()
        } else {
            state.packs.forEach { pack ->
                CreditPackRow(pack, pack.productCode == selectedPack) { onSelectPack(pack.productCode) }
            }
            val starting = state.checkout.step == CheckoutStep.STARTING
            val guest = state.buyer != BuyerKind.REGISTERED
            val pack = state.packs.firstOrNull { it.productCode == selectedPack }
            val price = pack?.displayPrice
            val label = when {
                guest -> stringResource(R.string.pay_sign_in_to_buy)
                pack != null && price != null -> stringResource(R.string.pw_cta_credits, NumberFormat.getIntegerInstance().format(pack.credits), price)
                else -> stringResource(R.string.pw_buy_credits_title)
            }
            PaywallPrimaryButton(
                label = label,
                icon = R.drawable.ic_pw_coins,
                onClick = {
                    if (guest) actions.signIn() else pack?.let { actions.buyPack(it.productCode) }
                },
                enabled = !starting && (guest || price != null),
                loading = starting,
                testTag = "paywall_buy",
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(stringResource(R.string.pw_credits_note), color = PaywallTextSecondary, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = actions.openHistory, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("credit_history_open")) {
                Text(stringResource(R.string.pay_credits_history), color = PaywallLight)
            }
        }
    }
}

@Composable
private fun BalanceCard(credits: CreditsInfo) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PaywallCardElevated).border(1.dp, PaywallBorder, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(PaywallPrimary.copy(alpha = 0.24f)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_pw_coins), contentDescription = null, tint = PaywallLight, modifier = Modifier.size(27.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.pw_your_balance), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
            Text(NumberFormat.getIntegerInstance().format(credits.balance), color = PaywallText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CreditPackRow(pack: CreditPack, selected: Boolean, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth()
            .testTag("pack_card_" + pack.productCode)
            .clip(shape)
            .background(if (selected) PaywallPrimary.copy(alpha = 0.22f) else PaywallCard)
            .border(if (selected) 2.dp else 1.dp, if (selected) PaywallBright else PaywallBorder.copy(alpha = 0.75f), shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 13.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioDot(selected)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(pack.name, color = PaywallText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(pluralStringResource(R.plurals.pay_credits_count, pack.credits.toInt(), pack.credits.toInt()), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
        }
        pack.displayPrice?.let { Text(it, color = PaywallText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun EmptyNote() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 26.dp).clip(RoundedCornerShape(18.dp)).background(PaywallCard).border(1.dp, PaywallBorder.copy(alpha = 0.7f), RoundedCornerShape(18.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.pw_empty_title), color = PaywallText, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.pw_empty_body), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}
