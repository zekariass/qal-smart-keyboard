package com.qalsmartkeyboard.app.billing

import com.qalsmartkeyboard.app.monetization.rewardStateTextRes
import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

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

    val colors = ZekeyTheme.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pw_earn_rewards_title), color = colors.textPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.pw_earn_rewards_body), color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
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
    val colors = ZekeyTheme.colors
    PaywallCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.accent)
            Spacer(Modifier.width(ZekeySpacing.s12))
            Text(stringResource(R.string.pw_ads_loading), color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RewardsError(onRetry: () -> Unit) {
    val colors = ZekeyTheme.colors
    PaywallCard {
        Text(stringResource(R.string.pw_ads_unavailable), color = colors.textPrimary, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.pay_retry), color = colors.accent) }
    }
}

@Composable
private fun CreditRewardCard(state: RewardedCreditsState, canShow: Boolean, onWatch: () -> Unit, onRetry: () -> Unit) {
    val colors = ZekeyTheme.colors
    PaywallCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(colors.accentSoft), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_pw_play), contentDescription = null, tint = colors.accent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(ZekeySpacing.s12))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.pw_watch_ad_earn_title), color = colors.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (state.credits > 0) Text(stringResource(R.string.pw_reward_credits_badge, state.credits), color = colors.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
        }
        when {
            state.loading -> RewardsLoading()
            state.error != null -> {
                Text(rewardStateText(state.error), color = colors.danger, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.pay_retry), color = colors.accent) }
            }
            else -> {
                if (state.enabled) {
                    Text(stringResource(R.string.pw_watch_ad_earn_body, state.credits), color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                    if (state.remainingToday > 0) Text(stringResource(R.string.pw_ads_remaining, state.remainingToday), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    PaywallPrimaryButton(
                        label = stringResource(if (state.busy) R.string.rewarded_credits_busy else R.string.pw_watch_ad),
                        icon = R.drawable.ic_pw_play,
                        onClick = onWatch,
                        enabled = canShow && state.enabled && !state.busy,
                        loading = state.busy,
                        testTag = "watch_ad_credits",
                    )
                } else {
                    Text(unavailableText(state.unavailableReason), color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        state.message?.takeIf { state.enabled || it != state.unavailableReason }?.let {
            Text(rewardStateText(it), color = colors.accent, style = MaterialTheme.typography.bodySmall)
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
private fun rewardStateText(code: String?): String = stringResource(rewardStateTextRes(code))
