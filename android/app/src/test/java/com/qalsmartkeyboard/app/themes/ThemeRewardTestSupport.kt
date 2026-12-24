package com.qalsmartkeyboard.app.themes

import android.app.Activity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qalsmartkeyboard.app.monetization.RewardedThemeFlow
import com.qalsmartkeyboard.app.monetization.RewardedThemeState

/**
 * A rewarded-ad flow under the test's control: [show] records the theme and stays busy (the ad plays, then the backend is
 * asked) until the test says how the backend answered: [verify] is the only answer that unlocks, like the real controller.
 */
internal class FakeRewardFlow : RewardedThemeFlow {
    override var state by mutableStateOf(RewardedThemeState())
        private set

    val shown = ArrayList<String>()

    override fun show(activity: Activity, themeId: String) {
        if (state.busy) return
        shown += themeId
        state = RewardedThemeState(busy = true, message = "VERIFYING")
    }

    override fun reset() {
        if (!state.busy) state = RewardedThemeState()
    }

    /** The backend verified the session for [themeId]; the caller then gives the holder the verified signal. */
    fun verify(themeId: String) {
        state = RewardedThemeState(message = "REWARDED", unlockedThemeId = themeId)
    }

    /** The backend (or the ad) ended the attempt without a reward. */
    fun end(error: String) {
        state = RewardedThemeState(error = error)
    }
}

/** Records every theme id stored. */
internal class RecordingThemeStore : ThemeStore {
    val stored = ArrayList<String>()
    override suspend fun set(id: String) {
        stored += id
    }
}

/** Records every custom spec stored. */
internal class RecordingCustomStore : CustomThemeStore {
    val saved = ArrayList<String>()
    override suspend fun save(encodedSpec: String) {
        saved += encodedSpec
    }
}
