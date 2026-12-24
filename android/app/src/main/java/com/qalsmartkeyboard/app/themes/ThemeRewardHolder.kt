package com.qalsmartkeyboard.app.themes

import android.app.Activity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qalsmartkeyboard.app.monetization.RewardedThemeFlow
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** What a verified reward applies when it arrives: the theme it was paid for and how to store it. */
sealed class ThemeRewardTarget {
    abstract val themeId: String

    /** A gallery theme, stored through [store]. */
    class Gallery(override val themeId: String, val store: ThemeStore) : ThemeRewardTarget()

    /** The custom design [encodedSpec]: its photo installed, then the spec stored, through [saver]. */
    class Custom(val encodedSpec: String, val saver: CustomThemeSaver) : ThemeRewardTarget() {
        override val themeId: String get() = CustomTheme.ID

        /** The draft picture this design needs (0: none); it must survive until the design is installed. */
        val photoId: Int get() = CustomTheme.parse(encodedSpec)?.photoId ?: 0
    }
}

/** What became of the last verified reward, for the Themes screen to act on once (close the sheet or editor, or say why). */
sealed class ThemeRewardOutcome {
    abstract val themeId: String

    data class Applied(override val themeId: String) : ThemeRewardOutcome()

    /** Storing failed (a custom design's photo was gone): the reward stays for one change of [themeId] without a new ad. */
    data class NotApplied(override val themeId: String) : ThemeRewardOutcome()
}

/**
 * The rewarded theme apply, outside the Themes screen (U-R1). The ad flow and the theme it pays for live here, on a scope of
 * their own, so a reward the backend verifies after the person left the Themes tab, rotated the phone or went back to the
 * keyboard is still applied, exactly once, and coming back shows it applied. Process-wide ([shared]); nothing is persisted:
 * if the process dies during verification that reward is lost, and nothing applies later without a fresh verification.
 *
 * The rule stays the flow's: only its verified signal ([onVerified], after its state says the backend confirmed the reward
 * for that theme) applies anything, and only the target started for that same theme. A reward that could not be stored is
 * kept for one later change of the same theme ([hasUnusedReward]); it never pays for another theme.
 */
class ThemeRewardHolder(private val scope: CoroutineScope) {
    /** The ad flow, once built (the app builds it off the main thread; tests attach a fake). */
    var flow: RewardedThemeFlow? by mutableStateOf(null)
        private set

    /** The target the running or last ad pays for. */
    var pending: ThemeRewardTarget? by mutableStateOf(null)
        private set

    var outcome: ThemeRewardOutcome? by mutableStateOf(null)
        private set

    private var unusedReward: String? by mutableStateOf(null)
    private var applying by mutableStateOf(false)

    val state: RewardedThemeState? get() = flow?.state

    /** An ad is loading, playing or verifying, or a verified reward is being stored: nothing else starts meanwhile. */
    val busy: Boolean get() = applying || flow?.state?.busy == true

    /** The draft picture of the custom design being paid for (0: none), which draft pruning must keep. */
    val pendingPhotoId: Int get() = (pending as? ThemeRewardTarget.Custom)?.photoId ?: 0

    /** A verified reward for [themeId] is waiting: the next change of that theme needs no new ad. */
    fun hasUnusedReward(themeId: String): Boolean = unusedReward == themeId

    /** Uses [flow] unless one is already attached. */
    fun attach(flow: RewardedThemeFlow) {
        if (this.flow == null) this.flow = flow
    }

    /** Builds the flow on first use with [create] (handed this holder's scope and verified signal); null leaves it unbuilt. */
    suspend fun ensureFlow(create: suspend (CoroutineScope, suspend (String) -> Unit) -> RewardedThemeFlow?) {
        if (flow != null) return
        create(scope, ::onVerified)?.let(::attach)
    }

    /**
     * Pays for [target]: with a waiting reward for the same theme it is stored at once, otherwise the ad plays and the
     * target waits for the verified signal. Ignored while [busy] (a running ad keeps paying for what it was started for).
     */
    fun start(activity: Activity?, target: ThemeRewardTarget) {
        if (busy) return
        outcome = null
        if (unusedReward == target.themeId) {
            unusedReward = null
            pending = null
            applying = true
            scope.launch { store(target) }
            return
        }
        val f = flow ?: return
        activity ?: return
        pending = target
        f.show(activity, target.themeId)
    }

    /**
     * The flow's verified signal for [themeId]: stores the target started for that theme, once. A signal for another theme,
     * one without a pending target, or one the flow's state does not confirm stores nothing.
     */
    suspend fun onVerified(themeId: String) {
        val target = pending ?: return
        if (target.themeId != themeId || flow?.state?.unlockedThemeId != themeId) return
        pending = null
        applying = true
        store(target)
    }

    /** The screen acted on [outcome]. */
    fun consumeOutcome() {
        outcome = null
    }

    /** Forgets a finished attempt's words; a running one is left alone. */
    fun resetMessage() {
        if (!busy) flow?.reset()
    }

    private suspend fun store(target: ThemeRewardTarget) {
        val stored = try {
            when (target) {
                // The reward is the verification: the gallery rule's access does not matter once it is verified.
                is ThemeRewardTarget.Gallery ->
                    ThemePickerModel(target.store).apply(target.themeId, PremiumThemeAccess.NOT_ON_PLAN, rewarded = true) == ApplyResult.APPLIED
                is ThemeRewardTarget.Custom -> target.saver.save(target.encodedSpec)
            }
        } catch (_: Exception) {
            false
        }
        unusedReward = if (stored) null else target.themeId
        outcome = if (stored) ThemeRewardOutcome.Applied(target.themeId) else ThemeRewardOutcome.NotApplied(target.themeId)
        applying = false
        flow?.reset()
    }

    companion object {
        /** The app's holder: lives as long as the process, on the main thread. */
        val shared: ThemeRewardHolder by lazy { ThemeRewardHolder(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }
    }
}
