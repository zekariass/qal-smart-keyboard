package com.qalsmartkeyboard.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration

/**
 * The window width classes of the Material guidance (U5.6): compact below 600 dp (phones), medium from 600 dp, expanded
 * from 840 dp. Computed from the window's own size in dp rather than through the window-size-class library, so the app
 * takes no new dependency; the breakpoints are the library's.
 */
enum class AppWidthClass { COMPACT, MEDIUM, EXPANDED }

/**
 * What the companion app lays itself out by (U5.6, Figma `38:925`). The tablet layouts (navigation rail, Settings as
 * list and detail, Home in two columns) need room in both directions: a phone held sideways is wide but only about 400 dp
 * tall, and its bottom bar and single column stay, so the phone UI never changes with rotation.
 */
@Immutable
data class AppWindowSize(val widthDp: Int, val heightDp: Int) {
    val widthClass: AppWidthClass
        get() = when {
            widthDp >= EXPANDED_MIN_DP -> AppWidthClass.EXPANDED
            widthDp >= MEDIUM_MIN_DP -> AppWidthClass.MEDIUM
            else -> AppWidthClass.COMPACT
        }

    /** The window is tall enough for the tablet layouts (a phone held sideways is not). */
    private val roomy: Boolean get() = heightDp >= TABLET_MIN_HEIGHT_DP

    /** A navigation rail replaces the bottom bar: medium and expanded widths with room in height. */
    val showsRail: Boolean get() = widthClass != AppWidthClass.COMPACT && roomy

    /** Settings shows its list and the open page side by side, and Home draws two columns: expanded widths only. */
    val isTwoPane: Boolean get() = widthClass == AppWidthClass.EXPANDED && roomy

    companion object {
        const val MEDIUM_MIN_DP = 600
        const val EXPANDED_MIN_DP = 840

        /** Below this height the window is a phone held sideways, not a tablet. */
        const val TABLET_MIN_HEIGHT_DP = 480
    }
}

/** The size of the window the composition is in; follows rotation, multi-window and fold changes. */
@Composable
fun rememberAppWindowSize(): AppWindowSize {
    val configuration = LocalConfiguration.current
    return remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        AppWindowSize(configuration.screenWidthDp, configuration.screenHeightDp)
    }
}
