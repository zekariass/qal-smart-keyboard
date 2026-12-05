package com.qalsmartkeyboard.app.monetization

import androidx.annotation.StringRes
import com.qalsmartkeyboard.app.R

/** The words for a rewarded-ad controller or server status code; codes are never shown to people. */
@StringRes
fun rewardStateTextRes(code: String?): Int = when (code) {
    "AD_LOADING" -> R.string.rewarded_state_loading_ad
    "VERIFYING" -> R.string.rewarded_state_verifying
    "VERIFICATION_PENDING" -> R.string.rewarded_state_pending
    "REWARDED" -> R.string.rewarded_state_success
    "CONSENT_REQUIRED" -> R.string.rewarded_state_consent
    "AD_UNAVAILABLE" -> R.string.rewarded_state_unavailable
    "AD_FAILED", "REWARD_FAILED" -> R.string.rewarded_state_failed
    "REWARD_EXPIRED" -> R.string.rewarded_state_expired
    "DAILY_LIMIT_REACHED" -> R.string.pw_ads_daily_limit
    "COOLDOWN_ACTIVE" -> R.string.pw_ads_cooldown
    else -> R.string.pw_ads_unavailable
}
