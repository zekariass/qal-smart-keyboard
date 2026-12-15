package com.qalsmartkeyboard.ime.theme

/**
 * Whether this device may use Premium right now, and if not, why (the app shows the reason). The picker reads it
 * when a theme is applied: [ALLOWED] applies every theme directly (no ad), the other values leave Premium-tier
 * themes locked and rewarded-ad themes behind one ad per change. It never changes how a stored choice is drawn.
 */
enum class PremiumThemeAccess {
    /** The cached, verified entitlement token grants `PREMIUM_THEMES` (valid, or offline inside its grace period). */
    ALLOWED,

    /** Nobody is signed in. */
    SIGNED_OUT,

    /** The account's plan does not include premium themes. */
    NOT_ON_PLAN,

    /** No usable token: none yet, or its offline grace ended. Connecting once refreshes it. */
    NEEDS_CHECK,
}

/**
 * The premium-theme port of the keyboard. `:ime` is network-free (`NoNetworkTest`), so it only knows this
 * interface; `:app` injects the implementation (over `:ai-client`'s verified entitlement token) through
 * [ThemeAccessHolder], the same way [com.qalsmartkeyboard.ime.ai.AiActionsHolder] injects the AI.
 *
 * [premium] answers from memory (the cached verified token, including its offline grace): it never blocks,
 * touches the disk or the network. It is read when a theme is applied, not per key.
 */
interface ThemeAccess {
    val premium: PremiumThemeAccess

    /**
     * Whether a backend rewarded-theme entitlement cached on this device currently covers [themeId]. Implementations
     * answer from memory; the companion app refreshes the cache from `/me/themes`. Offline cache is convenience only:
     * unlocking itself always requires a verified backend reward session.
     */
    fun rewardedThemeAllowed(themeId: String): Boolean = false

    /** [listener] runs on any thread when [premium] may have changed. Close the handle to remove it. */
    fun addListener(listener: () -> Unit): AutoCloseable
}

/**
 * Process-wide injection point. The system instantiates the IME service, so the app registers a factory in
 * `Application.onCreate`; the service calls [create] on a background thread (the app side may open
 * Keystore-backed files). Without a factory the picker treats the account as not entitled.
 */
object ThemeAccessHolder {
    @Volatile var factory: (() -> ThemeAccess?)? = null

    @Volatile private var instance: ThemeAccess? = null

    /** Builds (once) and returns the port, or null when the app registered none. Call off the main thread. */
    fun create(): ThemeAccess? = instance ?: synchronized(this) {
        instance ?: factory?.invoke()?.also { instance = it }
    }

    internal fun resetForTest() {
        factory = null
        instance = null
    }
}

/** What to draw for a stored choice: the theme, and whether it is not the one the user picked. */
class ResolvedTheme(
    val theme: KeyboardTheme,
    /** The stored id, as chosen. */
    val requestedId: String,
    /** Always false for a known id: a stored choice is drawn as chosen (the paid act was the change itself). */
    val lockedFallback: Boolean,
    /** What the port said when this was resolved; informational, it never changes what is drawn. */
    val access: PremiumThemeAccess,
)

object ThemeResolver {
    /**
     * @param storedId the `theme` setting: [ThemeCatalog.SYSTEM_ID], a catalogue id, or anything else (unknown ids
     *   behave like "system")
     * @param systemDark the device is in dark mode (used by "system")
     * @param access what the port says about premium themes
     */
    fun resolve(storedId: String?, systemDark: Boolean, access: PremiumThemeAccess): ResolvedTheme =
        resolve(storedId, systemDark, access, null)

    fun resolve(storedId: String?, systemDark: Boolean, access: PremiumThemeAccess, themeAccess: ThemeAccess?): ResolvedTheme =
        resolve(storedId, systemDark, access, themeAccess, null)

    /**
     * [customSpec] is the `customTheme` setting (the user's own colors). It only matters when [storedId] is
     * [CustomTheme.ID]: a valid spec resolves to the user's theme; a missing or malformed one (a device that
     * never customized, e.g. the id arrived through sync) resolves to the default design — what the gallery's
     * custom card shows — rather than the Classic fallback, so the choice always draws what the picker showed.
     */
    fun resolve(storedId: String?, systemDark: Boolean, access: PremiumThemeAccess, themeAccess: ThemeAccess?, customSpec: String?): ResolvedTheme {
        if (storedId == CustomTheme.ID) {
            val spec = CustomTheme.parse(customSpec) ?: CustomTheme.DEFAULT_SPEC
            return ResolvedTheme(CustomTheme.build(spec), CustomTheme.ID, false, access)
        }
        // A stored choice is drawn as chosen, whatever the account: the choice itself was the paid act
        // (one rewarded ad per change, or free with premium), so nothing is re-checked at draw time.
        val chosen = RemoteThemeCatalog.find(storedId) ?: ThemeCatalog.find(storedId)
            ?: return ResolvedTheme(ThemeCatalog.classic(!systemDark), storedId ?: ThemeCatalog.SYSTEM_ID, false, access)
        return ResolvedTheme(chosen, chosen.id, false, access)
    }
}
