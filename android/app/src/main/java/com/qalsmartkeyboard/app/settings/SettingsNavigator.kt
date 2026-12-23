package com.qalsmartkeyboard.app.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/** The settings pages below the home page (ADR 0036). */
enum class SettingsPage {
    LANGUAGES,

    /** One typing language; [SettingsDestination.arg] is its code. */
    LANGUAGE,
    ALL_LANGUAGES,
    /** Typing & autocorrect (U3.5). */
    TYPING,

    /** Keys & layout (U3.5). */
    KEYS_LAYOUT,
    VOICE,
    VOICE_INSERT_LANGUAGE,
    TRANSLATION,
    DICTIONARY,
    ACCOUNT,
    APP_LANGUAGE,
    ADVANCED,
    ABOUT,

    /** The settings search (U3.7). */
    SEARCH,
}

data class SettingsDestination(val page: SettingsPage, val arg: String? = null) {
    internal val key: String get() = if (arg == null) page.name else "${page.name}:$arg"

    companion object {
        internal fun parse(key: String): SettingsDestination? {
            val page = SettingsPage.entries.firstOrNull { it.name == key.substringBefore(':') } ?: return null
            return SettingsDestination(page, key.substringAfter(':', "").ifEmpty { null })
        }
    }
}

/**
 * How the settings screen moves between its pages. In the app each page is a route of the activity's back stack (U3.1,
 * `AppNavigator.settings`); [SettingsNavigator] is the stand-alone stack the screen falls back to (previews, tests).
 */
interface SettingsNavigation {
    /** The page shown, or null for the home page. */
    val current: SettingsDestination?

    val isHome: Boolean

    fun open(page: SettingsPage, arg: String? = null)

    /** Pops one page; false when already on the home page. */
    fun back(): Boolean

    /** Opens [page] in place of the page shown (the search): Back from it returns to what was below. */
    fun replace(page: SettingsPage, arg: String? = null) {
        back()
        open(page, arg)
    }
}

/**
 * The settings back stack, without a navigation library: an empty stack is the home page. It survives rotation and
 * process death (the keys are saved), and the host's `BackHandler` pops it.
 */
class SettingsNavigator internal constructor(initial: List<String>) : SettingsNavigation {
    private val stack = mutableStateListOf<String>().apply { addAll(initial.filter { SettingsDestination.parse(it) != null }) }

    override val current: SettingsDestination? get() = stack.lastOrNull()?.let(SettingsDestination::parse)

    override val isHome: Boolean get() = stack.isEmpty()

    override fun open(page: SettingsPage, arg: String?) {
        stack += SettingsDestination(page, arg).key
    }

    override fun back(): Boolean = stack.removeLastOrNull() != null

    /** Back to the home page (deep links). */
    fun reset() = stack.clear()

    internal fun keys(): List<String> = stack.toList()

    companion object {
        val Saver = listSaver<SettingsNavigator, String>(save = { it.keys() }, restore = { SettingsNavigator(it) })
    }
}

@Composable
fun rememberSettingsNavigator(): SettingsNavigator = rememberSaveable(saver = SettingsNavigator.Saver) { SettingsNavigator(emptyList()) }
