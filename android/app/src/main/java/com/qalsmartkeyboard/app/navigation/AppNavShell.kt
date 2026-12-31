package com.qalsmartkeyboard.app.navigation

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import com.qalsmartkeyboard.app.ui.AppWindowSize
import com.qalsmartkeyboard.app.ui.rememberAppWindowSize
import com.qalsmartkeyboard.ime.R as ImeR
import kotlinx.coroutines.delay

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

/** The navigation rail that replaces the bottom bar on tablet widths (U5.6). */
const val NAV_RAIL_TAG = "zk_nav_rail"

/** The plain cover over the screens while a keyboard link is opening ([AppNavShell]). */
const val LINK_COVER_TAG = "zk_link_cover"

/** How long the cover waits for a link's screen at most, so a link that lands elsewhere never leaves it up. */
private const val LINK_COVER_MAX_MS = 3_000L

/**
 * The tab whose navigation (bottom bar, or rail on tablets) [destination] shows, or null when it is full screen. Tab roots
 * show it at every size. A settings page shows it only in the two-pane Settings (U5.6): there it is the detail pane of the
 * Settings tab, so the rail stays; on a phone and at medium widths it is a full-screen page as before.
 */
internal fun navigationTab(destination: AppDestination?, size: AppWindowSize): AppTab? = when {
    destination == null -> null
    destination.showsBottomBar -> destination.tab
    destination is AppDestination.SettingsPageRoute && size.isTwoPane -> AppTab.SETTINGS
    else -> null
}

/**
 * The companion app's navigation shell (U3.1, ADR 0053 §8): one [NavHost] holding every [AppDestination], and the
 * four-tab bottom bar (Home · Themes · Create · Settings) on the tab roots. The gates in front of it (update required,
 * setup) stay with the activity ([AppGates]); this shell is composed only when they are not showing.
 *
 * Create the [navigator] with [rememberAppNavigator] above the gates, so the back stack outlives them.
 *
 * U5.6: at medium and expanded widths (see [AppWindowSize]) a [NavigationRail] with the same four tabs stands at the start
 * edge instead of the bottom bar; compact widths are unchanged. [windowSize] is the window's size (it follows the
 * configuration; tests pass one).
 *
 * [pendingLink] is a keyboard link waiting to be opened; it is opened once the graph is set and then reported through
 * [onLinkHandled], so a link that arrived behind a gate opens when the gate goes. Until the link's screen shows, a plain
 * cover in the background colour hides the screens underneath, so Home does not flash by when the keyboard opens the
 * app; [linkResolving] keeps it up while the activity is still working out where a link goes (it reads the setup flag
 * and the account first). [screen] draws a destination: it gets
 * the [AppNavigator] for its callbacks and the scaffold's padding: the system bars on full-screen destinations; on tab
 * roots only the top, because the bottom bar's height is already applied (and consumed as an inset) around them.
 */
@Composable
fun AppNavShell(
    navigator: AppNavigator,
    modifier: Modifier = Modifier,
    pendingLink: DeepLinkAction? = null,
    onLinkHandled: () -> Unit = {},
    linkResolving: Boolean = false,
    windowSize: AppWindowSize = rememberAppWindowSize(),
    screen: @Composable (destination: AppDestination, navigator: AppNavigator, padding: PaddingValues) -> Unit,
) {
    val navController = navigator.controller
    val top by navController.currentBackStackEntryAsState()
    val shown = top?.appDestination()
    val selectedTab = navigationTab(shown, windowSize)
    val rail = windowSize.showsRail
    // The screen the last link opens; covered until that screen has composed. Not until the back stack shows it: the
    // NavHost swaps its content a frame or more later, and a first composition can take a while (a cold start), which
    // left Home on screen in between.
    var linkTarget by remember { mutableStateOf<AppDestination?>(null) }
    val covered = linkResolving || pendingLink?.let(AppLinkStacks::of) != null || linkTarget != null

    Box(modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            bottomBar = {
                if (selectedTab != null && !rail) {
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
            // One Row at every size so the NavHost keeps its place in the composition when the window changes class.
            Row(Modifier.fillMaxSize()) {
                if (selectedTab != null && rail) {
                    AppNavigationRail(selectedTab, navigator, Modifier.testTag(NAV_RAIL_TAG))
                }
                // The rail has taken the start inset; the screens beside it must not pad it again.
                val besideRail = if (selectedTab != null && rail) {
                    Modifier.consumeWindowInsets(WindowInsets.systemBars.only(WindowInsetsSides.Start))
                } else {
                    Modifier
                }
                Box(Modifier.weight(1f).fillMaxHeight().then(besideRail)) {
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
                            // The link's screen is composed: the cover goes on the next frame, with this screen under it.
                            if (destination == linkTarget) LaunchedEffect(Unit) { linkTarget = null }
                                if (navigationTab(destination, windowSize) != null) {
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
                }
            }
            // After the NavHost in the same composition, so the graph is set when the link opens.
            LaunchedEffect(pendingLink) {
                val link = pendingLink ?: return@LaunchedEffect
                linkTarget = AppLinkStacks.of(link)?.lastOrNull()
                navigator.openLink(link)
                onLinkHandled()
            }
        }
        LaunchedEffect(linkTarget) {
            if (linkTarget == null) return@LaunchedEffect
            delay(LINK_COVER_MAX_MS)
            linkTarget = null
        }
        if (covered) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(LINK_COVER_TAG))
        }
    }
}

/** The four tabs as a navigation rail (U5.6): top-aligned, label always shown, the same selection and taps as the bar. */
@Composable
private fun AppNavigationRail(selected: AppTab, navigator: AppNavigator, modifier: Modifier = Modifier) {
    NavigationRail(modifier = modifier) {
        AppTab.entries.forEach { tab ->
            val label = stringResource(tab.label)
            NavigationRailItem(
                selected = tab == selected,
                // On a settings page the Settings tab is already selected: tapping it goes back to the list.
                onClick = { navigator.selectTab(tab) },
                icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                label = { Text(label) },
                alwaysShowLabel = true,
            )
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
