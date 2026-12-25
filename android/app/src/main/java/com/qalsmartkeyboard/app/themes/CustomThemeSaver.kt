package com.qalsmartkeyboard.app.themes

import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The custom theme's save rules, without UI (U-R1): what a save costs, when a reward lets it through, and the write itself
 * (the photo first, then the spec that points at it, so the keyboard never reads a spec whose picture is missing).
 */
class CustomThemeSaver(private val photos: CustomThemePhotoFiles, private val store: CustomThemeStore?) {
    /** Writes [encodedSpec]; false (nothing stored) when its photo exists nowhere, for example a draft the system cleared. */
    suspend fun save(encodedSpec: String): Boolean = withContext(Dispatchers.IO) {
        val photoId = CustomTheme.parse(encodedSpec)?.photoId ?: 0
        if (!photos.install(photoId)) return@withContext false
        store?.save(encodedSpec)
        true
    }

    companion object {
        /**
         * Whether saving [spec] costs an ad: any save that changes what the keyboard draws (a new design, or custom was
         * not the applied theme). Re-saving the identical applied design changes nothing, so it is free, and Premium
         * never watches an ad.
         */
        fun costsAd(access: PremiumThemeAccess, appliedId: String, storedSpec: String, spec: CustomThemeSpec): Boolean =
            access != PremiumThemeAccess.ALLOWED && (appliedId != CustomTheme.ID || storedSpec != spec.encode())

        /**
         * The design a reward lets through: [pending] only when the backend verified the reward for the custom theme
         * ([RewardedThemeState.unlockedThemeId] is set after the server confirmed it). Every other state (loading, no ad,
         * closed early, pending verification, a reward for another theme) returns null and stores nothing.
         */
        fun verifiedSpec(reward: RewardedThemeState, pending: String?): String? =
            if (reward.unlockedThemeId == CustomTheme.ID) pending else null
    }
}
