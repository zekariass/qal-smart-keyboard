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

/** How many times the backend is asked (about 3 s) after an ad closed without the SDK's reward signal. */
private const val UNEARNED_CHECKS = 3

/**
 * What the state becomes when the backend has not confirmed the reward: null when the ad was watched to its reward (the
 * caller keeps waiting for the server), otherwise "closed early" with nothing unlocked. [earned] is the SDK's own signal that
 * the viewer reached the reward; it only shortens the wait and picks the message, never unlocks anything: the backend
 * session is asked either way, because the SDK's reward callback is not guaranteed to fire before the ad screen closes.
 */
internal fun RewardedThemeState.afterAdDismissed(earned: Boolean): RewardedThemeState? =
    if (earned) null else copy(busy = false, error = "AD_CLOSED_EARLY", message = null, unlockedThemeId = null)

/**
 * One rewarded-ad theme unlock as the themes screens drive it: [RewardedThemeController] in the app, a fake in tests. Only
 * the flow's verified-reward signal (the backend confirmed the session) may apply a theme; [state] is what the screen shows.
 */
interface RewardedThemeFlow {
    val state: RewardedThemeState

    /** Plays the ad for [themeId]; ignored while an attempt is in progress. */
    fun show(activity: Activity, themeId: String)

    /** Clears a finished attempt's message or error; an attempt in progress is left alone. */
    fun reset()
}

/**
 * Starts a backend theme session, attaches its token to AdMob SSV, polls verification and updates the encrypted cache.
 * [onVerified] is called once per session the backend verified, with its theme id, after [state] says so; it runs on
 * [scope], so a scope that outlives the screen (the app's) still applies the theme after the person left it.
 */
class RewardedThemeController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val api: MonetizationApi,
    private val rewardedThemes: RewardedThemeStore,
    private val onVerified: suspend (themeId: String) -> Unit = {},
) : RewardedThemeFlow {
    override var state by mutableStateOf(RewardedThemeState())
        private set

    private var owner: String? = null

    override fun reset() {
        if (!state.busy) state = RewardedThemeState()
    }

    override fun show(activity: Activity, themeId: String) {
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
        AdConsent.gather(UmpConsentPort(activity), { AdConsentMarker.mark(context) }) { allowed ->
            if (allowed) MobileAds.initialize(context) {}
            done(allowed)
        }
    }

    private fun loadAndShow(activity: Activity, adUnit: String, token: String, sessionId: UUID, themeId: String) {
        state = state.copy(message = "AD_LOADING")
        RewardedAd.load(context, adUnit, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdFailedToLoad(error: LoadAdError) {
                state = state.copy(busy = false, error = "AD_UNAVAILABLE", message = null)
            }

            override fun onAdLoaded(loaded: RewardedAd) {
                loaded.setServerSideVerificationOptions(ServerSideVerificationOptions.Builder().setCustomData(token).build())
                var earned = false
                loaded.fullScreenContentCallback = object : FullScreenContentCallback() {
                    // The backend is asked either way: a reward it verified unlocks the theme even if the SDK's callback came late.
                    override fun onAdDismissedFullScreenContent() = poll(sessionId, themeId, earned)
                    override fun onAdFailedToShowFullScreenContent(error: AdError) {
                        state = state.copy(busy = false, error = "AD_FAILED", message = null)
                    }
                }
                state = state.copy(message = null)
                loaded.show(activity) {
                    // The client-side reward only tells us the ad ran to its end (so the backend is worth asking);
                    // only the verified backend session unlocks the theme.
                    earned = true
                }
            }
        })
    }

    private fun poll(sessionId: UUID, themeId: String, earned: Boolean = true) {
        scope.launch {
            state = state.copy(message = "VERIFYING")
            // Without the SDK's reward signal a short check is enough: an unverified session then means the ad was closed early.
            repeat(if (earned) 12 else UNEARNED_CHECKS) { attempt ->
                try {
                    val session = withContext(Dispatchers.IO) { api.session(sessionId) }
                    when (session.status) {
                        "REWARDED" -> {
                            cacheVerifiedEntitlement(themeId, session)
                            refreshEntitlements(themeId)
                            state = state.copy(busy = false, message = "REWARDED", error = null, unlockedThemeId = themeId)
                            onVerified(themeId)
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
            state = state.afterAdDismissed(earned) ?: state.copy(busy = false, message = "VERIFICATION_PENDING")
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
