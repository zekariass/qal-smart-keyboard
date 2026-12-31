package com.qalsmartkeyboard.app.navigation

import android.annotation.SuppressLint
import androidx.annotation.VisibleForTesting
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.app.settings.SettingsDestination
import com.qalsmartkeyboard.app.settings.SettingsNavigation
import com.qalsmartkeyboard.app.settings.SettingsPage

/** The destination of a back-stack entry (null for the graph's own entry or an unknown route). */
fun NavBackStackEntry.appDestination(): AppDestination? =
    AppRoutes.destination(destination.route) { name -> arguments?.getString(name) }

/**
 * The one way the activity's screens move around (U3.1): a thin layer over the [NavHostController] that speaks
 * [AppDestination]s. [onExit] leaves the app: `returnToTyping` finishes the task so the person lands back in the app
 * they were typing in (a keyboard link), otherwise the activity just finishes.
 */
class AppNavigator(
    val controller: NavHostController,
    private val onExit: (returnToTyping: Boolean) -> Unit,
) {
    /** The screen shown (null before the graph is set). */
    val current: AppDestination? get() = controller.currentBackStackEntry?.appDestination()

    /**
     * The back stack, bottom first, without the graph's own entry. Tests only: `currentBackStack` is restricted to the
     * navigation library group, so the app itself never depends on it (it uses the public entry and pop APIs).
     */
    @VisibleForTesting
    val stack: List<AppDestination>
        @SuppressLint("RestrictedApi")
        get() = controller.currentBackStack.value.filter { it.destination !is NavGraph }.mapNotNull { it.appDestination() }

    /** Opens [destination] on top of the current stack. */
    fun open(destination: AppDestination) = controller.navigate(destination.route)

    /**
     * Back from [from] (the screen shown): leaves the app from a keyboard screen or a linked root, else pops one screen;
     * on the last screen it leaves the app.
     */
    fun leave(from: AppDestination? = current) {
        when {
            from?.exitsOnBack == true -> onExit(from.returnsToTyping)
            controller.previousBackStackEntry != null -> controller.popBackStack()
            else -> onExit(false)
        }
    }

    /** Closes the sign-in pane if it is the screen shown (sign-in finished, also from the setup flow's account step). */
    fun closeSignIn() {
        if (current is AppDestination.SignIn) controller.popBackStack()
    }

    /**
     * Shows [tab]. Each tab keeps its own stack (the standard save/restore pattern): leaving a tab saves the pages
     * opened in it, coming back restores them. The bar shows on tab roots only, so tapping the tab shown does nothing.
     */
    fun selectTab(tab: AppTab) {
        if (current?.tab == tab) return
        // Two-pane Settings (U5.6) keeps the rail beside a settings page: its own tab goes back to the list.
        if (tab == AppTab.SETTINGS && current is AppDestination.SettingsPageRoute &&
            controller.popBackStack(AppRoutes.rootPattern(tab), inclusive = false)
        ) {
            return
        }
        controller.navigate(tab.route) {
            popUpTo(controller.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            // Home is the start destination, and the pop above files the stack being left under Home's id too (Navigation
            // maps a non-inclusive popUpTo's saved state to that destination): restoring on Home would bring a settings
            // stack back in place of Home, as after the keyboard's gear. Home has no pages of its own to restore.
            restoreState = tab != AppTab.HOME
        }
    }

    /**
     * Opens the stack of a keyboard link ([AppLinkStacks]); false when the action navigates nowhere. Whatever was open
     * is dropped, and the link's tab starts from its root (pages it remembered are forgotten, as the settings' page
     * stack was reset by every settings link before the tabs).
     */
    fun openLink(action: DeepLinkAction): Boolean {
        val target = AppLinkStacks.of(action) ?: return false
        controller.popBackStack(AppRoutes.HOME, inclusive = false)
        val tab = target.firstOrNull { it.tab != null && it.tab != AppTab.HOME }?.tab
        if (tab != null) {
            // Restoring consumes the tab's saved stack; popping it drops it, so the link starts on a fresh root.
            controller.navigate(tab.route) { restoreState = true }
            controller.popBackStack(AppRoutes.rootPattern(tab), inclusive = true)
        }
        target.drop(1).forEach(::open)
        return true
    }

    /** The settings pages of [current] (null: the settings home) as a [SettingsNavigation] over this back stack. */
    fun settings(current: SettingsDestination?): SettingsNavigation = object : SettingsNavigation {
        override val current: SettingsDestination? = current
        override val isHome: Boolean get() = current == null

        override fun open(page: SettingsPage, arg: String?) = this@AppNavigator.open(AppDestination.SettingsPageRoute(page, arg))

        override fun back(): Boolean {
            this@AppNavigator.leave()
            return true
        }

        // The page opened from the Settings root is the first of the detail pane; pages opened from it are nested.
        override val isFirstPage: Boolean get() = controller.previousBackStackEntry?.appDestination() is AppDestination.Settings

        override fun select(page: SettingsPage, arg: String?) {
            if (current == SettingsDestination(page, arg)) return
            // Back to the Settings root (dropping the page and whatever it opened), then the chosen page on it.
            if (current != null) controller.popBackStack(AppRoutes.rootPattern(AppTab.SETTINGS), inclusive = false)
            open(page, arg)
        }
    }
}
