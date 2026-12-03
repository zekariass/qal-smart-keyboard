package com.qalsmartkeyboard.app.monetization

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R

/** Rewarded-credit entry point of the credits tab. It is hidden when the backend placement is unavailable. */
@Composable
fun RewardedCreditsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val controller = remember { RewardedAdController(context.applicationContext, scope) }
    DisposableEffect(Unit) {
        controller.refresh()
        onDispose { }
    }
    val s = controller.state
    if (!s.loading && !s.enabled && s.error == null) return
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.rewarded_credits_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (s.loading) {
            Text(stringResource(R.string.rewarded_credits_loading), style = MaterialTheme.typography.bodyMedium)
        } else if (s.enabled) {
            Text(stringResource(R.string.rewarded_credits_disclosure, s.credits), style = MaterialTheme.typography.bodyMedium)
            if (s.remainingToday > 0) {
                Text(stringResource(R.string.rewarded_credits_remaining, s.remainingToday), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !s.busy && activity != null, onClick = { activity?.let(controller::show) }) {
                    Text(stringResource(if (s.busy) R.string.rewarded_credits_busy else R.string.rewarded_credits_watch))
                }
            }
        }
        s.message?.let { Text(messageText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        s.error?.let { Text(messageText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun messageText(code: String): String = when (code) {
    "AD_LOADING" -> stringResource(R.string.rewarded_state_loading_ad)
    "VERIFYING" -> stringResource(R.string.rewarded_state_verifying)
    "VERIFICATION_PENDING" -> stringResource(R.string.rewarded_state_pending)
    "REWARDED" -> stringResource(R.string.rewarded_state_success)
    "CONSENT_REQUIRED" -> stringResource(R.string.rewarded_state_consent)
    "AD_UNAVAILABLE" -> stringResource(R.string.rewarded_state_unavailable)
    "AD_FAILED" -> stringResource(R.string.rewarded_state_failed)
    "REWARD_FAILED" -> stringResource(R.string.rewarded_state_failed)
    "REWARD_EXPIRED" -> stringResource(R.string.rewarded_state_expired)
    else -> stringResource(R.string.rewarded_state_unavailable)
}
