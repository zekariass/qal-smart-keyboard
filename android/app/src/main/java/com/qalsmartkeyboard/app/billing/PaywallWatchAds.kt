package com.qalsmartkeyboard.app.billing

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.monetization.MonetizationApi
import com.qalsmartkeyboard.app.monetization.RewardedAdController
import com.qalsmartkeyboard.app.monetization.RewardedCreditsState

/** The paywall's credit-reward placement. Theme rewards intentionally live only in the theme picker. */
@Composable
fun WatchAdsTab(modifier: Modifier = Modifier, onWalletRefresh: () -> Unit = {}) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val walletRefresh by rememberUpdatedState(onWalletRefresh)
    var controller by remember { mutableStateOf<RewardedAdController?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableStateOf(0) }

    LaunchedEffect(reloadTick) {
        controller = runCatching {
            RewardedAdController(context.applicationContext, scope, MonetizationApi(context.applicationContext)) { walletRefresh() }
        }.getOrNull()
        loadFailed = controller == null
        controller?.refresh()
    }

    Column(modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(stringResource(R.string.pw_earn_rewards_title), color = PaywallText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.pw_earn_rewards_body), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
        }
        val c = controller
        when {
            c == null && loadFailed -> RewardsError { loadFailed = false; reloadTick += 1 }
            c == null -> RewardsLoading()
            else -> CreditRewardCard(
                state = c.state,
                canShow = activity != null,
                onWatch = { activity?.let(c::show) },
                onRetry = c::refresh,
            )
        }
    }
}

@Composable
private fun RewardsLoading() {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PaywallCard).border(1.dp, PaywallBorder, RoundedCornerShape(18.dp)).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = PaywallLight)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.pw_ads_loading), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RewardsError(onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PaywallCard).border(1.dp, PaywallBorder, RoundedCornerShape(18.dp)).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.pw_ads_unavailable), color = PaywallText, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        TextButton(onClick = onRetry) { Text(stringResource(R.string.pay_retry), color = PaywallLight) }
    }
}

@Composable
private fun CreditRewardCard(state: RewardedCreditsState, canShow: Boolean, onWatch: () -> Unit, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(PaywallCardElevated).border(1.dp, PaywallBorder, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(PaywallPrimary.copy(alpha = 0.24f)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_pw_coins), contentDescription = null, tint = PaywallLight, modifier = Modifier.size(27.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.pw_watch_ad_earn_title), color = PaywallText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (state.credits > 0) Text(stringResource(R.string.pw_reward_credits_badge, state.credits), color = PaywallLight, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }
        when {
            state.loading -> RewardsLoading()
            state.error != null -> {
                Text(rewardStateText(state.error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.pay_retry), color = PaywallLight) }
            }
            else -> {
                if (state.enabled) {
                    Text(stringResource(R.string.pw_watch_ad_earn_body, state.credits), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
                    if (state.remainingToday > 0) Text(stringResource(R.string.pw_ads_remaining, state.remainingToday), color = PaywallTextSecondary, style = MaterialTheme.typography.bodySmall)
                    PaywallPrimaryButton(
                        label = stringResource(if (state.busy) R.string.rewarded_credits_busy else R.string.pw_watch_ad),
                        icon = R.drawable.ic_pw_play,
                        onClick = onWatch,
                        enabled = canShow && state.enabled && !state.busy,
                        loading = state.busy,
                        testTag = "watch_ad_credits",
                    )
                } else {
                    Text(unavailableText(state.unavailableReason), color = PaywallTextSecondary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        state.message?.takeIf { state.enabled || it != state.unavailableReason }?.let {
            Text(rewardStateText(it), color = PaywallLight, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun unavailableText(reason: String?): String = when (reason) {
    "DAILY_LIMIT_REACHED" -> stringResource(R.string.pw_ads_daily_limit)
    "COOLDOWN_ACTIVE" -> stringResource(R.string.pw_ads_cooldown)
    else -> stringResource(R.string.pw_ads_unavailable)
}

@Composable
private fun rewardStateText(code: String?): String = when (code) {
    "AD_LOADING" -> stringResource(R.string.rewarded_state_loading_ad)
    "VERIFYING" -> stringResource(R.string.rewarded_state_verifying)
    "VERIFICATION_PENDING" -> stringResource(R.string.rewarded_state_pending)
    "REWARDED" -> stringResource(R.string.rewarded_state_success)
    "CONSENT_REQUIRED" -> stringResource(R.string.rewarded_state_consent)
    "AD_UNAVAILABLE" -> stringResource(R.string.rewarded_state_unavailable)
    "AD_FAILED", "REWARD_FAILED" -> stringResource(R.string.rewarded_state_failed)
    "REWARD_EXPIRED" -> stringResource(R.string.rewarded_state_expired)
    "DAILY_LIMIT_REACHED" -> stringResource(R.string.pw_ads_daily_limit)
    "COOLDOWN_ACTIVE" -> stringResource(R.string.pw_ads_cooldown)
    else -> stringResource(R.string.pw_ads_unavailable)
}
