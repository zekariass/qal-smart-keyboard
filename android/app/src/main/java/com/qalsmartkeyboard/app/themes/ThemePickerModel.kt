package com.qalsmartkeyboard.app.themes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeTier

/** Where the chosen theme id is stored (the `theme` setting; synced as `keyboardTheme`). */
fun interface ThemeStore {
    suspend fun set(id: String)
}

fun SettingsRepository.themeStore() = ThemeStore { id -> update { it.copy(theme = id) } }

/**
 * Where the custom theme's colors are stored (the `customTheme` setting). Saving writes the spec and the
 * `custom` id in one update: the keyboard never sees the id without the design it was saved with.
 */
fun interface CustomThemeStore {
    suspend fun save(encodedSpec: String)
}

fun SettingsRepository.customThemeStore() = CustomThemeStore { spec -> update { it.copy(customTheme = spec, theme = CustomTheme.ID) } }

/**
 * The gallery's sections (ADR 0042), in display order; [SYSTEM] has no heading of its own (it leads the first
 * row of [LIGHT]). [CUSTOM] is the user's own design: one card, always last, whatever colors it currently holds.
 */
enum class ThemeGroup { LIGHT, DARK, GRADIENT, CUSTOM }

/** What [ThemePickerModel.apply] did. */
enum class ApplyResult {
    /** Stored: the keyboard draws it from the next draw. */
    APPLIED,

    /** A Premium-tier theme without a Premium account: nothing was stored, the screen offers the plans. */
    NEEDS_PREMIUM,

    /** A rewarded-ad theme change without a verified reward: the screen plays the rewarded ad first. */
    NEEDS_AD,

    /** Not a theme this build knows. */
    UNKNOWN,
}

/** What the custom editor's Apply does: the custom design is priced like any theme change (see [ThemePickerModel]). */
enum class CustomApply {
    /** Write the design now: free for this account, a Premium account, or nothing changes. */
    SAVE,

    /** The backend made the custom design Premium-tier and the account lacks Premium: open the plans. */
    UNLOCK,

    /** One rewarded ad first; the verified reward then writes the design. */
    WATCH_AD,

    /** The backend says the custom design's ad is off: say so, play nothing. */
    AD_UNAVAILABLE,
}

/**
 * The theme picker's logic, without UI: the theme being previewed and applying a theme. Previewing never touches
 * the store, so the keyboard keeps its theme until [apply] is called.
 *
 * What a change costs follows the theme's [ThemeTier] ([tierOf]): [ThemeTier.FREE] applies directly for anyone
 * (offline, signed out, as a guest), [ThemeTier.PREMIUM] only for a Premium account ([ApplyResult.NEEDS_PREMIUM]),
 * [ThemeTier.REWARDED_AD] costs one verified rewarded ad per change ([ApplyResult.NEEDS_AD]). A Premium account
 * ([PremiumThemeAccess.ALLOWED]) applies everything directly and never watches an ad. The price is for the change
 * only: the keyboard draws a stored choice as chosen and never re-checks it.
 */
class ThemePickerModel(private val store: ThemeStore, initialPreview: String? = null) {
    /** The id shown in the large preview, or null for the list. [ThemeCatalog.SYSTEM_ID] previews "System". */
    var previewId: String? by mutableStateOf(initialPreview?.takeIf(::isKnown))
        private set

    fun showPreview(id: String) {
        if (isKnown(id)) previewId = id
    }

    fun closePreview() {
        previewId = null
    }

    /** A theme can be applied directly, with no ad and no plan, when it is free or the account has Premium. */
    fun canApply(id: String, access: PremiumThemeAccess): Boolean = canApplyDirectly(id, access)

    /**
     * Stores [id] when the account may use it. A rewarded-ad theme needs the ad flow first: it calls this with
     * `rewarded = true` once the backend verified the reward, which pays for exactly this one change. A
     * Premium-tier theme is never paid with an ad.
     */
    suspend fun apply(id: String, access: PremiumThemeAccess, rewarded: Boolean = false): ApplyResult {
        if (!isKnown(id)) return ApplyResult.UNKNOWN
        if (isPremiumLocked(id, access)) return ApplyResult.NEEDS_PREMIUM
        if (!rewarded && isAdGated(id, access)) return ApplyResult.NEEDS_AD
        store.set(id)
        return ApplyResult.APPLIED
    }

    companion object {
        /** Themes group purely by their look now: gradients, else light or dark by their background. */
        fun groupOf(theme: KeyboardTheme): ThemeGroup = when {
            theme.isGradient -> ThemeGroup.GRADIENT
            theme.isLight -> ThemeGroup.LIGHT
            else -> ThemeGroup.DARK
        }

        /** The ids of one gallery section, in catalogue order; [ThemeGroup.LIGHT] starts with "System". */
        fun idsIn(group: ThemeGroup): List<String> {
            if (group == ThemeGroup.CUSTOM) return listOf(CustomTheme.ID)
            return (if (group == ThemeGroup.LIGHT) listOf(ThemeCatalog.SYSTEM_ID) else emptyList()) +
                themes().filter { groupOf(it) == group }.map { it.id }
        }

        /** Remote themes first, then bundled themes whose ids the backend does not publish. The custom id is reserved
         * for the user's own design: even a backend row keyed `custom` (needed for its reward sessions) never cards. */
        fun themes(): List<KeyboardTheme> {
            val remote = RemoteThemeCatalog.all.filter { it.id != CustomTheme.ID }
            val remoteIds = remote.map { it.id }.toSet()
            return remote + ThemeCatalog.all.filter { it.id !in remoteIds && it.id != CustomTheme.ID }
        }

        /** The catalogue theme for [id] (the backend's wins over the bundled one); never the custom design, which is the user's. */
        fun findTheme(id: String): KeyboardTheme? =
            if (id == CustomTheme.ID) null else RemoteThemeCatalog.find(id) ?: ThemeCatalog.find(id)

        fun isKnown(id: String) = id == ThemeCatalog.SYSTEM_ID || id == CustomTheme.ID || findTheme(id) != null

        /**
         * What a change to [id] costs a non-Premium account. The remote catalogue's tier wins over the bundled one
         * (the operator can change a theme's price without a release). "System" and the two classics are always
         * free: they are what everything falls back to. The custom design is [CustomTheme.DEFAULT_TIER] unless the
         * backend publishes a `custom` row with another tier. An id nobody knows is free (it cannot be applied anyway).
         */
        fun tierOf(id: String): ThemeTier = when (id) {
            ThemeCatalog.SYSTEM_ID, ThemeCatalog.CLASSIC_LIGHT_ID, ThemeCatalog.CLASSIC_DARK_ID -> ThemeTier.FREE
            CustomTheme.ID -> RemoteThemeCatalog.find(id)?.tier ?: CustomTheme.DEFAULT_TIER
            else -> findTheme(id)?.tier ?: ThemeTier.FREE
        }

        /**
         * What the custom editor's Apply does. Saving costs what a change to the custom theme costs ([tierOf]) when it
         * [changesLook] (a new design, or custom was not the applied theme); re-applying the identical design
         * changes nothing, so it stays free.
         */
        fun customApplyAction(access: PremiumThemeAccess, changesLook: Boolean): CustomApply = when {
            !changesLook || canApplyDirectly(CustomTheme.ID, access) -> CustomApply.SAVE
            isPremiumLocked(CustomTheme.ID, access) -> CustomApply.UNLOCK
            adKnownUnavailable(CustomTheme.ID) -> CustomApply.AD_UNAVAILABLE
            else -> CustomApply.WATCH_AD
        }

        /** [id] is known and this account may store it right now, with no ad and no plan to buy. */
        fun canApplyDirectly(id: String, access: PremiumThemeAccess): Boolean =
            isKnown(id) && !isAdGated(id, access) && !isPremiumLocked(id, access)

        /** The theme applies for everyone, with no ad and no plan. */
        fun isFree(id: String): Boolean = tierOf(id) == ThemeTier.FREE

        /**
         * A change to [id] costs one rewarded ad: its tier is [ThemeTier.REWARDED_AD] and the account is not
         * Premium (which never watches ads). The rewarded flow applies with `rewarded = true`.
         */
        fun isAdGated(id: String, access: PremiumThemeAccess): Boolean =
            isKnown(id) && access != PremiumThemeAccess.ALLOWED && tierOf(id) == ThemeTier.REWARDED_AD

        /** [id] is a Premium-tier theme and the account lacks Premium: the screen offers the plans, never an ad. */
        fun isPremiumLocked(id: String, access: PremiumThemeAccess): Boolean =
            isKnown(id) && access != PremiumThemeAccess.ALLOWED && tierOf(id) == ThemeTier.PREMIUM

        /**
         * The backend lists [id] as a rewarded theme and says its ad is off (the operator has not enabled it, or
         * gave it no ad unit): no ad can be played for it. Without a backend row (offline, signed out, not yet
         * synced) nothing is known and the ad is attempted; the server then answers.
         */
        fun adKnownUnavailable(id: String): Boolean =
            RemoteThemeCatalog.find(id)?.let { it.isRewardedAd && !it.rewardEnabled } == true

        /**
         * The theme drawn in a card or preview for [id]: "System" shows Classic Light or Dark by the device mode.
         * The custom theme needs the user's spec, which statics cannot see: pass the built theme as [customTheme]
         * (the default design when null or when nothing was customized yet).
         */
        fun previewTheme(id: String, systemDark: Boolean, customTheme: KeyboardTheme? = null): KeyboardTheme =
            if (id == CustomTheme.ID) customTheme ?: CustomTheme.build(CustomTheme.DEFAULT_SPEC)
            else findTheme(id) ?: ThemeCatalog.classic(!systemDark)
    }
}
