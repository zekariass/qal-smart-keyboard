package com.qalsmartkeyboard.app.monetization

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.OnUserEarnedRewardListener
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import com.qalsmartkeyboard.ime.ai.AiRewardedCredits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** UI state of the earn-credits card; the server remains authoritative for the grant. */
data class RewardedCreditsState(
    val loading: Boolean = true,
    val enabled: Boolean = false,
    val credits: Int = 0,
    val remainingToday: Int = 0,
    val dailyLimit: Int? = null,
    val cooldownSeconds: Int? = null,
    val cooldownUntil: String? = null,
    val unavailableReason: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

/**
 * Rewarded-ad orchestration. It never grants anything locally: the backend session is created first,
 * its opaque token is AdMob `custom_data`, and the UI only polls the backend session state after the ad closes.
 */
class RewardedAdController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val api: MonetizationApi = MonetizationApi(context),
    private val onRewarded: () -> Unit = {},
) {
    var state by mutableStateOf(RewardedCreditsState())
        private set

    private var ad: RewardedAd? = null
    private val consentChecked = AtomicBoolean(false)

    fun refresh() {
        scope.launch {
            state = state.copy(loading = true, error = null)
            try {
                val c = withContext(Dispatchers.IO) { api.creditConfig() }
                state = state.copy(
                    loading = false,
                    enabled = c.enabled,
                    credits = c.credits,
                    remainingToday = c.remainingToday,
                    dailyLimit = c.dailyLimit,
                    cooldownSeconds = c.cooldownSeconds,
                    cooldownUntil = c.cooldownUntil,
                    unavailableReason = c.unavailableReason,
                    message = if (!c.enabled) c.unavailableReason else state.message,
                )
                // U2.1 E: the keyboard's daily-limit state offers the ad only while the placement is on (a hint; the
                // server still decides every grant). Unknown or off: no ad button.
                val offer = if (c.enabled && c.remainingToday > 0 && c.credits > 0) AiRewardedCredits.Offer(c.credits) else null
                AiRewardedCredits.offer = { offer }
            } catch (_: Exception) {
                state = state.copy(loading = false, enabled = false, error = "ADS_UNAVAILABLE")
                AiRewardedCredits.offer = { null }
            }
        }
    }

    fun show(activity: Activity) {
        if (state.busy || !state.enabled) return
        state = state.copy(busy = true, error = null, message = null)
        prepareConsent(activity) { consentReady ->
            if (!consentReady) {
                state = state.copy(busy = false, error = "CONSENT_REQUIRED")
                return@prepareConsent
            }
            scope.launch {
                try {
                    val session = withContext(Dispatchers.IO) { api.createCreditSession() }
                    val token = session.token
                    val unit = session.adUnitId
                    if (token == null || unit == null) throw IllegalStateException("incomplete reward session")
                    loadAndShow(activity, unit, token, session.id)
                } catch (_: Exception) {
                    state = state.copy(busy = false, error = "REWARD_SESSION_UNAVAILABLE")
                }
            }
        }
    }

    private fun prepareConsent(activity: Activity, done: (Boolean) -> Unit) {
        val port = UmpConsentPort(activity)
        val ready = { allowed: Boolean ->
            consentChecked.set(true)
            if (allowed) MobileAds.initialize(context) {}
            done(allowed)
        }
        if (consentChecked.get()) ready(port.canRequestAds()) else AdConsent.gather(port, { AdConsentMarker.mark(context) }, ready)
    }

    private fun loadAndShow(activity: Activity, adUnit: String, token: String, sessionId: UUID) {
        state = state.copy(message = "AD_LOADING")
        RewardedAd.load(context, adUnit, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdFailedToLoad(error: LoadAdError) {
                state = state.copy(busy = false, error = "AD_UNAVAILABLE", message = null)
            }

            override fun onAdLoaded(loaded: RewardedAd) {
                ad = loaded
                loaded.setServerSideVerificationOptions(ServerSideVerificationOptions.Builder().setCustomData(token).build())
                loaded.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() {
                        ad = null
                        poll(sessionId)
                    }

                    override fun onAdFailedToShowFullScreenContent(error: AdError) {
                        ad = null
                        state = state.copy(busy = false, error = "AD_FAILED", message = null)
                    }
                }
                state = state.copy(message = null)
                loaded.show(activity, OnUserEarnedRewardListener {
                    // Deliberately empty: a client-side reward callback is UX progress only, never the grant.
                })
            }
        })
    }

    private fun poll(sessionId: UUID) {
        scope.launch {
            state = state.copy(message = "VERIFYING")
            repeat(12) { attempt ->
                try {
                    val s = withContext(Dispatchers.IO) { api.session(sessionId) }
                    when (s.status) {
                        "REWARDED" -> {
                            state = state.copy(busy = false, message = "REWARDED", error = null)
                            onRewarded()
                            refresh()
                            return@launch
                        }
                        "FAILED", "EXPIRED" -> {
                            state = state.copy(busy = false, error = "REWARD_" + s.status, message = null)
                            return@launch
                        }
                    }
                } catch (_: Exception) {
                    // Network/SSV delays are normal; keep polling briefly.
                }
                delay(if (attempt < 4) 1_000 else 2_000)
            }
            state = state.copy(busy = false, message = "VERIFICATION_PENDING")
            refresh()
        }
    }
}
