package com.qalsmartkeyboard.app.navigation

import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.app.settings.SettingsDestination
import com.qalsmartkeyboard.app.settings.SettingsPage

/**
 * The companion app's four tabs (ADR 0053 §8), in the order of the bottom bar. [route] is the tab root's route without
 * arguments; tapping a tab navigates there.
 */
enum class AppTab(val route: String) {
    HOME(AppRoutes.HOME),
    THEMES("themes"),
    CREATE(AppRoutes.CREATE),
    SETTINGS("settings"),
}

/**
 * One screen of the companion app with its arguments: the route model of the activity's single back stack (U3.1). Every
 * screen the activity owns is one of these; the update-required gate and first-run setup are not destinations but gates
 * in front of the whole stack ([AppGates]).
 *
 * `fromKeyboard` marks a screen the keyboard opened (a toolbar link): leaving it returns to the app the user was typing
 * in. A `linked` settings root was opened by a link too, so Back leaves the app from there instead of going to Home.
 */
sealed interface AppDestination {
    /** The route to navigate to, arguments filled in. */
    val route: String

    /** The tab whose root this is; null for every other screen. */
    val tab: AppTab? get() = null

    /** The bottom bar shows on the tab roots only (Figma: settings pages and full-screen flows have no bar). */
    val showsBottomBar: Boolean get() = tab != null

    /** Back here leaves the app instead of popping the stack. */
    val exitsOnBack: Boolean get() = false

    /** Leaving returns to the app the user was typing in (finishes the task) rather than just closing the app. */
    val returnsToTyping: Boolean get() = false

    /** Home: for now the settings home, as the app opened on it before the tabs (U3.3 builds the dashboard). */
    data object Home : AppDestination {
        override val route = AppRoutes.HOME
        override val tab = AppTab.HOME
    }

    /** The theme gallery (themes package), the Themes tab root. */
    data class Themes(val fromKeyboard: Boolean = false) : AppDestination {
        override val route = if (fromKeyboard) "themes?${AppRoutes.ARG_FROM_KEYBOARD}=true" else AppTab.THEMES.route
        override val tab = AppTab.THEMES
        override val exitsOnBack get() = fromKeyboard
        override val returnsToTyping get() = fromKeyboard
    }

    /** The Create tab root: the creative entries (U3.8 restyles it). */
    data object Create : AppDestination {
        override val route = AppRoutes.CREATE
        override val tab = AppTab.CREATE
    }

    /** The settings home, the Settings tab root. */
    data class Settings(val fromKeyboard: Boolean = false, val linked: Boolean = false) : AppDestination {
        override val route = buildString {
            append(AppTab.SETTINGS.route)
            val args = listOfNotNull(
                "${AppRoutes.ARG_FROM_KEYBOARD}=true".takeIf { fromKeyboard },
                "${AppRoutes.ARG_LINKED}=true".takeIf { linked },
            )
            if (args.isNotEmpty()) append('?').append(args.joinToString("&"))
        }
        override val tab = AppTab.SETTINGS
        override val exitsOnBack get() = fromKeyboard || linked
        override val returnsToTyping get() = fromKeyboard
    }

    /** A settings page below the home (ADR 0036), in the stack of the tab it was opened from. */
    data class SettingsPageRoute(val destination: SettingsDestination) : AppDestination {
        constructor(page: SettingsPage, arg: String? = null) : this(SettingsDestination(page, arg))

        override val route = "settings/page/${AppRoutes.encode(destination.key)}"
    }

    /** The theme gallery over the current tab, opened from the settings home's theme strip (optionally on one theme). */
    data class ThemePicker(val preview: String? = null) : AppDestination {
        override val route = if (preview == null) "themes/picker" else "themes/picker?${AppRoutes.ARG_PREVIEW}=${AppRoutes.encode(preview)}"
    }

    /** The sign-in pane; [guestFirst] when the keyboard's "Try AI free" opened it. */
    data class SignIn(val guestFirst: Boolean = false) : AppDestination {
        override val route = if (guestFirst) "sign_in?${AppRoutes.ARG_GUEST_FIRST}=true" else "sign_in"
    }

    /** The plans screen (paywall and checkout, ADR 0047); [focusCredits] scrolls to the AI credits once (T8.10). */
    data class Plans(val fromKeyboard: Boolean = false, val focusCredits: Boolean = false) : AppDestination {
        override val route = buildString {
            append("plans")
            val args = listOfNotNull(
                "${AppRoutes.ARG_FROM_KEYBOARD}=true".takeIf { fromKeyboard },
                "${AppRoutes.ARG_FOCUS_CREDITS}=true".takeIf { focusCredits },
            )
            if (args.isNotEmpty()) append('?').append(args.joinToString("&"))
        }
        override val exitsOnBack get() = fromKeyboard
        override val returnsToTyping get() = fromKeyboard
    }

    /** The privacy area (A2.6); its own pages (consents, history, ...) live inside this one destination. */
    data object Privacy : AppDestination {
        override val route = AppRoutes.PRIVACY
    }

    /** Zekey Password Manager. */
    data class PasswordManager(val fromKeyboard: Boolean = false) : AppDestination {
        override val route = if (fromKeyboard) "passwords?${AppRoutes.ARG_FROM_KEYBOARD}=true" else "passwords"
        override val exitsOnBack get() = fromKeyboard
        override val returnsToTyping get() = fromKeyboard
    }

    /** The Creative studio (T8.7); [tool] opens one of its tools ([com.qalsmartkeyboard.app.creative.CreativeTools]) first. */
    data class CreativeStudio(val tool: String? = null) : AppDestination {
        override val route = if (tool == null) "creative" else "creative?${AppRoutes.ARG_TOOL}=${AppRoutes.encode(tool)}"
    }

    /** Word Art (ADR 0030). */
    data object WordArt : AppDestination {
        override val route = AppRoutes.WORD_ART
    }

    /** Write Email with AI (ADR 0031). */
    data class EmailWriter(val fromKeyboard: Boolean = false) : AppDestination {
        override val route = if (fromKeyboard) "email?${AppRoutes.ARG_FROM_KEYBOARD}=true" else "email"
        override val exitsOnBack get() = fromKeyboard
        override val returnsToTyping get() = fromKeyboard
    }
}

/**
 * The route patterns of the navigation graph and the way back from a back-stack entry to its [AppDestination]. String
 * routes (the app does not apply the kotlinx-serialization plugin); every argument is an optional string.
 */
object AppRoutes {
    const val ARG_FROM_KEYBOARD = "fromKeyboard"
    const val ARG_LINKED = "linked"
    const val ARG_PAGE = "page"
    const val ARG_PREVIEW = "preview"
    const val ARG_GUEST_FIRST = "guestFirst"
    const val ARG_FOCUS_CREDITS = "focusCredits"
    const val ARG_TOOL = "tool"

    const val HOME = "home"
    const val CREATE = "create"
    const val PRIVACY = "privacy"
    const val WORD_ART = "word_art"
    const val THEMES = "themes?$ARG_FROM_KEYBOARD={$ARG_FROM_KEYBOARD}"
    const val SETTINGS = "settings?$ARG_FROM_KEYBOARD={$ARG_FROM_KEYBOARD}&$ARG_LINKED={$ARG_LINKED}"
    const val SETTINGS_PAGE = "settings/page/{$ARG_PAGE}"
    const val THEME_PICKER = "themes/picker?$ARG_PREVIEW={$ARG_PREVIEW}"
    const val SIGN_IN = "sign_in?$ARG_GUEST_FIRST={$ARG_GUEST_FIRST}"
    const val PLANS = "plans?$ARG_FROM_KEYBOARD={$ARG_FROM_KEYBOARD}&$ARG_FOCUS_CREDITS={$ARG_FOCUS_CREDITS}"
    const val PASSWORDS = "passwords?$ARG_FROM_KEYBOARD={$ARG_FROM_KEYBOARD}"
    const val CREATIVE = "creative?$ARG_TOOL={$ARG_TOOL}"
    const val EMAIL = "email?$ARG_FROM_KEYBOARD={$ARG_FROM_KEYBOARD}"

    /** Every route pattern of the graph with the names of its arguments. */
    val patterns: Map<String, List<String>> = linkedMapOf(
        HOME to emptyList(),
        THEMES to listOf(ARG_FROM_KEYBOARD),
        CREATE to emptyList(),
        SETTINGS to listOf(ARG_FROM_KEYBOARD, ARG_LINKED),
        SETTINGS_PAGE to listOf(ARG_PAGE),
        THEME_PICKER to listOf(ARG_PREVIEW),
        SIGN_IN to listOf(ARG_GUEST_FIRST),
        PLANS to listOf(ARG_FROM_KEYBOARD, ARG_FOCUS_CREDITS),
        PRIVACY to emptyList(),
        PASSWORDS to listOf(ARG_FROM_KEYBOARD),
        CREATIVE to listOf(ARG_TOOL),
        WORD_ART to emptyList(),
        EMAIL to listOf(ARG_FROM_KEYBOARD),
    )

    /** The pattern of the tab root of [tab]. */
    fun rootPattern(tab: AppTab): String = when (tab) {
        AppTab.HOME -> HOME
        AppTab.THEMES -> THEMES
        AppTab.CREATE -> CREATE
        AppTab.SETTINGS -> SETTINGS
    }

    /**
     * The destination of a back-stack entry whose route pattern is [pattern]; [arg] reads its (already decoded)
     * arguments. Null for an unknown pattern or an unreadable settings page.
     */
    fun destination(pattern: String?, arg: (String) -> String?): AppDestination? {
        fun flag(name: String) = arg(name) == "true"
        return when (pattern) {
            HOME -> AppDestination.Home
            THEMES -> AppDestination.Themes(flag(ARG_FROM_KEYBOARD))
            CREATE -> AppDestination.Create
            SETTINGS -> AppDestination.Settings(flag(ARG_FROM_KEYBOARD), flag(ARG_LINKED))
            SETTINGS_PAGE -> arg(ARG_PAGE)?.let(SettingsDestination::parse)?.let(AppDestination::SettingsPageRoute)
            THEME_PICKER -> AppDestination.ThemePicker(arg(ARG_PREVIEW))
            SIGN_IN -> AppDestination.SignIn(flag(ARG_GUEST_FIRST))
            PLANS -> AppDestination.Plans(flag(ARG_FROM_KEYBOARD), flag(ARG_FOCUS_CREDITS))
            PRIVACY -> AppDestination.Privacy
            PASSWORDS -> AppDestination.PasswordManager(flag(ARG_FROM_KEYBOARD))
            CREATIVE -> AppDestination.CreativeStudio(arg(ARG_TOOL))
            WORD_ART -> AppDestination.WordArt
            EMAIL -> AppDestination.EmailWriter(flag(ARG_FROM_KEYBOARD))
            else -> null
        }
    }

    /** Percent-encodes everything but the unreserved URI characters; navigation decodes arguments (`Uri.decode`). */
    fun encode(value: String): String = buildString {
        for (b in value.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
                append(ch)
            } else {
                append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"
}

/**
 * Where each keyboard link ([DeepLinkAction]) lands: the whole back stack it starts, bottom first, always on [Home]
 * underneath. A link replaces whatever was open (the earlier "nothing of an earlier one stays on top"). The last entry is
 * the screen shown; Back from a page goes to its tab root, and from a linked root or a keyboard screen leaves the app.
 * Null: the action navigates nowhere ([DeepLinkAction.NONE], [DeepLinkAction.OPEN_STORE]).
 */
object AppLinkStacks {
    fun of(action: DeepLinkAction): List<AppDestination>? = when (action) {
        DeepLinkAction.NONE, DeepLinkAction.OPEN_STORE -> null
        // A2.6: the privacy dashboard over the settings; Back: the settings, then out of the app.
        DeepLinkAction.SHOW_PRIVACY -> listOf(AppDestination.Home, AppDestination.Settings(linked = true), AppDestination.Privacy)
        // ADR 0035: the sign-in pane over the keyboard settings ("Back to typing"), the account forms after the guest option.
        DeepLinkAction.SHOW_SIGN_IN -> listOf(AppDestination.Home, AppDestination.Settings(fromKeyboard = true), AppDestination.SignIn(guestFirst = true))
        DeepLinkAction.SHOW_PLANS -> listOf(AppDestination.Home, AppDestination.Plans(fromKeyboard = true))
        DeepLinkAction.SHOW_CREDITS -> listOf(AppDestination.Home, AppDestination.Plans(fromKeyboard = true, focusCredits = true))
        DeepLinkAction.SHOW_KEYBOARD_SETTINGS -> listOf(AppDestination.Home, AppDestination.Settings(fromKeyboard = true))
        DeepLinkAction.SHOW_KEYBOARD_LANGUAGES ->
            listOf(AppDestination.Home, AppDestination.Settings(fromKeyboard = true), AppDestination.SettingsPageRoute(SettingsPage.LANGUAGES))
        DeepLinkAction.SHOW_KEYBOARD_TRANSLATION ->
            listOf(AppDestination.Home, AppDestination.Settings(fromKeyboard = true), AppDestination.SettingsPageRoute(SettingsPage.TRANSLATION))
        DeepLinkAction.SHOW_KEYBOARD_THEMES -> listOf(AppDestination.Home, AppDestination.Themes(fromKeyboard = true))
        DeepLinkAction.SHOW_PASSWORD_MANAGER -> listOf(AppDestination.Home, AppDestination.PasswordManager(fromKeyboard = true))
        DeepLinkAction.SHOW_EMAIL_WRITER -> listOf(AppDestination.Home, AppDestination.Create, AppDestination.EmailWriter(fromKeyboard = true))
    }
}

/** What the activity shows in front of the navigation stack, in priority order (unchanged by U3.1). */
enum class AppGate {
    /** The stored onboarding flag is still loading: nothing, so no screen flashes by mistake. */
    LOADING,

    /** The server refused this app version (426) and the person has not dismissed the notice: wins over everything. */
    UPDATE_REQUIRED,

    /** First-run setup, or a re-run from the settings: wins over every route, the sign-in pane included. */
    ONBOARDING,

    /** The navigation stack (tabs, sign-in, plans, ...). */
    APP,
}

object AppGates {
    fun of(onboardingCompleted: Boolean?, updateRequired: Boolean, updateDismissed: Boolean, showFlow: Boolean): AppGate = when {
        onboardingCompleted == null -> AppGate.LOADING
        updateRequired && !updateDismissed -> AppGate.UPDATE_REQUIRED
        showFlow -> AppGate.ONBOARDING
        else -> AppGate.APP
    }
}
