package com.qalsmartkeyboard.app.navigation

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.ime.R as ImeR

/** The label and icon of a tab in the bottom bar. */
private val AppTab.label: Int
    @StringRes get() = when (this) {
        AppTab.HOME -> R.string.nav_home
        AppTab.THEMES -> R.string.nav_themes
        AppTab.CREATE -> R.string.nav_create
        AppTab.SETTINGS -> R.string.nav_settings
    }

private val AppTab.icon: Int
    @DrawableRes get() = when (this) {
        AppTab.HOME -> ImeR.drawable.zk_ic_home
        AppTab.THEMES -> ImeR.drawable.zk_ic_palette
        AppTab.CREATE -> ImeR.drawable.zk_ic_sparkles
        AppTab.SETTINGS -> ImeR.drawable.zk_ic_settings
    }

const val BOTTOM_BAR_TAG = "zk_bottom_bar"

/**
 * The companion app's navigation shell (U3.1, ADR 0053 §8): one [NavHost] holding every [AppDestination], and the
 * four-tab bottom bar (Home · Themes · Create · Settings) on the tab roots. The gates in front of it (update required,
 * setup) stay with the activity ([AppGates]); this shell is composed only when they are not showing.
 *
 * Create the [navigator] with [rememberAppNavigator] above the gates, so the back stack outlives them.
 *
 * [pendingLink] is a keyboard link waiting to be opened; it is opened once the graph is set and then reported through
 * [onLinkHandled], so a link that arrived behind a gate opens when the gate goes. [screen] draws a destination: it gets
 * the [AppNavigator] for its callbacks and the scaffold's padding: the system bars on full-screen destinations; on tab
 * roots only the top, because the bottom bar's height is already applied (and consumed as an inset) around them.
 */
@Composable
fun AppNavShell(
    navigator: AppNavigator,
    modifier: Modifier = Modifier,
    pendingLink: DeepLinkAction? = null,
    onLinkHandled: () -> Unit = {},
    screen: @Composable (destination: AppDestination, navigator: AppNavigator, padding: PaddingValues) -> Unit,
) {
    val navController = navigator.controller
    val top by navController.currentBackStackEntryAsState()
    val shown = top?.appDestination()
    val selectedTab = shown?.tab.takeIf { shown?.showsBottomBar == true }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        bottomBar = {
            if (selectedTab != null) {
                NavigationBar(modifier = Modifier.testTag(BOTTOM_BAR_TAG)) {
                    AppTab.entries.forEach { tab ->
                        val label = stringResource(tab.label)
                        NavigationBarItem(
                            selected = tab == selectedTab,
                            onClick = { navigator.selectTab(tab) },
                            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = AppRoutes.HOME,
            // Screens switch at once, as before the tabs; motion is a later step's decision.
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None },
        ) {
            AppRoutes.patterns.forEach { (pattern, args) ->
                composable(
                    route = pattern,
                    arguments = args.map { name ->
                        navArgument(name) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    },
                ) { entry ->
                    val destination = entry.appDestination() ?: return@composable
                    // A keyboard screen or a linked root leaves the app on Back; screens with their own Back handling
                    // call the same navigator.leave and take precedence (composed later).
                    BackHandler(enabled = destination.exitsOnBack) { navigator.leave(destination) }
                    if (destination.showsBottomBar) {
                        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
                        Box(Modifier.fillMaxSize().padding(bottom).consumeWindowInsets(bottom)) {
                            screen(destination, navigator, PaddingValues(top = padding.calculateTopPadding()))
                        }
                    } else {
                        screen(destination, navigator, padding)
                    }
                }
            }
        }
        // After the NavHost in the same composition, so the graph is set when the link opens.
        LaunchedEffect(pendingLink) {
            val link = pendingLink ?: return@LaunchedEffect
            navigator.openLink(link)
            onLinkHandled()
        }
    }
}

/**
 * The activity's [AppNavigator] over a saved [NavHostController] (the back stack and each tab's saved stack survive
 * recreation and process death). Keep it above the gates: the stack stays while setup or the update notice shows.
 */
@Composable
fun rememberAppNavigator(onExit: (returnToTyping: Boolean) -> Unit): AppNavigator {
    val controller: NavHostController = rememberNavController()
    val exit by rememberUpdatedState(onExit)
    return remember(controller) { AppNavigator(controller) { returnToTyping -> exit(returnToTyping) } }
}
