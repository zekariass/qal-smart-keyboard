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
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/** UI state of one rewarded-theme unlock attempt. The backend reward session remains authoritative. */
data class RewardedThemeState(
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val unlockedThemeId: String? = null,
)

/** Starts a backend theme session, attaches its token to AdMob SSV, polls verification and updates the encrypted cache. */
class RewardedThemeController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val api: MonetizationApi,
    private val rewardedThemes: RewardedThemeStore,
) {
    var state by mutableStateOf(RewardedThemeState())
        private set

    private var owner: String? = null

    fun show(activity: Activity, themeId: String) {
        if (state.busy) return
        state = RewardedThemeState(busy = true)
        prepareConsent(activity) { consentReady ->
            if (!consentReady) {
                state = state.copy(busy = false, error = "CONSENT_REQUIRED")
                return@prepareConsent
            }
            // The reward belongs to the account that asked for it, whatever happens to the session while the ad plays.
            owner = rewardedThemes.currentAccount()
            scope.launch {
                try {
                    val session = withContext(Dispatchers.IO) { api.createThemeSession(themeId) }
                    val token = session.token
                    val unit = session.adUnitId
                    if (token == null || unit == null) throw IllegalStateException("incomplete theme reward session")
                    loadAndShow(activity, unit, token, session.id, themeId)
                } catch (_: Exception) {
                    state = state.copy(busy = false, error = "REWARD_SESSION_UNAVAILABLE")
                }
            }
        }
    }

    private fun prepareConsent(activity: Activity, done: (Boolean) -> Unit) {
        val consent = UserMessagingPlatform.getConsentInformation(activity)
        consent.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                if (consent.canRequestAds()) MobileAds.initialize(context) {}
                done(consent.canRequestAds())
            }
        }, {
            done(false)
        })
    }

    private fun loadAndShow(activity: Activity, adUnit: String, token: String, sessionId: UUID, themeId: String) {
        state = state.copy(message = "AD_LOADING")
        RewardedAd.load(context, adUnit, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdFailedToLoad(error: LoadAdError) {
                state = state.copy(busy = false, error = "AD_UNAVAILABLE", message = null)
            }

            override fun onAdLoaded(loaded: RewardedAd) {
                loaded.setServerSideVerificationOptions(ServerSideVerificationOptions.Builder().setCustomData(token).build())
                loaded.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() = poll(sessionId, themeId)
                    override fun onAdFailedToShowFullScreenContent(error: AdError) {
                        state = state.copy(busy = false, error = "AD_FAILED", message = null)
                    }
                }
                state = state.copy(message = null)
                loaded.show(activity) {
                    // Client-side reward is intentionally ignored; only the verified backend session unlocks the theme.
                }
            }
        })
    }

    private fun poll(sessionId: UUID, themeId: String) {
        scope.launch {
            state = state.copy(message = "VERIFYING")
            repeat(12) { attempt ->
                try {
                    val session = withContext(Dispatchers.IO) { api.session(sessionId) }
                    when (session.status) {
                        "REWARDED" -> {
                            cacheVerifiedEntitlement(themeId, session)
                            refreshEntitlements(themeId)
                            state = state.copy(busy = false, message = "REWARDED", error = null, unlockedThemeId = themeId)
                            return@launch
                        }
                        "FAILED", "EXPIRED" -> {
                            state = state.copy(busy = false, error = "REWARD_" + session.status, message = null)
                            return@launch
                        }
                    }
                } catch (_: Exception) {
                    // SSV callbacks are asynchronous; temporary network failure is not a failed reward.
                }
                delay(if (attempt < 4) 1_000 else 2_000)
            }
            state = state.copy(busy = false, message = "VERIFICATION_PENDING")
        }
    }

    private fun cacheVerifiedEntitlement(themeId: String, session: RewardSession) {
        val rewardedAt = session.rewardedAt?.let { value -> runCatching { Instant.parse(value) }.getOrNull() } ?: Instant.now()
        val durationSeconds = session.rewardDurationSeconds
        val expiresAt = when {
            session.permanent == true -> null
            durationSeconds != null && durationSeconds > 0 -> rewardedAt.plusSeconds(durationSeconds.toLong()).toEpochMilli()
            else -> return
        }
        rewardedThemes.put(owner, themeId, expiresAt)
    }

    private suspend fun refreshEntitlements(unlockedThemeId: String) {
        try {
            val mine = withContext(Dispatchers.IO) { api.myThemes() }
            rewardedThemes.replace(owner, ThemeCatalogSync.rewardedRows(mine))
        } catch (_: Exception) {
            // The backend has already granted the entitlement. A later catalogue sync repairs the offline cache.
        }
    }
}
