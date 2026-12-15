package com.qalsmartkeyboard.app.themes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeAccessHolder
import com.qalsmartkeyboard.ime.theme.ThemeCatalog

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

    /** A rewarded-ad theme change without a verified reward: the screen plays the rewarded ad first. */
    NEEDS_AD,

    /** Not a theme this build knows. */
    UNKNOWN,
}

/**
 * The theme picker's logic, without UI: the theme being previewed and applying a theme. Previewing never touches
 * the store, so the keyboard keeps its theme until [apply] is called; [apply] refuses a premium theme unless the
 * entitlement allows it (the keyboard would draw the free fallback anyway).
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

    /**
     * A theme is free to apply when it is one of the classics (or System, which is the classics following the
     * phone). Every other theme change costs one rewarded ad; a premium account never watches ads, so for it
     * every theme applies directly. [isAdGated] is the price tag: when it is true the apply must go through
     * the rewarded-ad flow, which calls [apply] with `rewarded = true` once the session verifies.
     */
    /** A theme can be applied directly — no ad — when it is free or the account has premium. */
    fun canApply(id: String, access: PremiumThemeAccess): Boolean = isKnown(id) && !isAdGated(id, access)

    suspend fun apply(id: String, access: PremiumThemeAccess, rewarded: Boolean = false): ApplyResult {
        if (!isKnown(id)) return ApplyResult.UNKNOWN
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

        fun findTheme(id: String): KeyboardTheme? = RemoteThemeCatalog.find(id) ?: ThemeCatalog.find(id)

        fun isKnown(id: String) = id == ThemeCatalog.SYSTEM_ID || id == CustomTheme.ID || findTheme(id) != null

        /** The only themes that never cost an ad: System and the two classics everything else falls back to. */
        fun isFree(id: String): Boolean =
            id == ThemeCatalog.SYSTEM_ID || id == ThemeCatalog.CLASSIC_LIGHT_ID || id == ThemeCatalog.CLASSIC_DARK_ID

        /**
         * The price tag of a theme change: everything but the classics costs one rewarded ad per change,
         * and a premium account never watches ads. The rewarded flow applies with `rewarded = true`.
         */
        fun isAdGated(id: String, access: PremiumThemeAccess): Boolean =
            isKnown(id) && !isFree(id) && access != PremiumThemeAccess.ALLOWED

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
