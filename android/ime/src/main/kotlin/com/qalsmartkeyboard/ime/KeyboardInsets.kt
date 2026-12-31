package com.qalsmartkeyboard.ime

import kotlin.math.max
import kotlin.math.min

/** Padding in px that keeps every key clear of the navigation bar and display cutouts. */
data class InsetPadding(val left: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    companion object {
        val NONE = InsetPadding()
    }
}

/**
 * Pure inset and size rules of the input view (JVM-tested).
 *
 * Since Android 15 an IME targeting SDK 35+ is laid out edge to edge: its window reaches the bottom
 * of the screen, under the (transparent) navigation bar, and nothing pads the input view. The
 * keyboard therefore applies the navigation-bar insets itself (bottom with gesture or 3-button
 * navigation in portrait, a side with 3-button navigation in landscape) and the display-cutout sides
 * (landscape notches) as padding, while its background keeps running under those areas. On older
 * releases, or where the system already fits the window, the dispatched insets are zero (consumed by
 * the decor), so the same rule never pads twice. A small fixed gap ([BOTTOM_GAP_DP]) is added under
 * the bottom row in every case.
 */
object KeyboardInsets {
    /**
     * [nav] and [cutout] are the navigation-bar and display-cutout insets as (left, top, right,
     * bottom) px. The top is ignored: the keyboard's top edge never meets a system bar.
     * [imeNavBarPx] is the height of the navigation-bar strip the system draws inside the IME window
     * itself (Android 13+: the IME back / switcher buttons). The window provides that strip's insets
     * to other windows, so it never receives them; on a landscape phone with 3-button navigation the
     * strip is at the bottom while the system bar is on the side and the bottom inset is 0.
     */
    fun padding(nav: IntArray, cutout: IntArray, imeNavBarPx: Int = 0, density: Float = 1f): InsetPadding {
        require(nav.size == 4 && cutout.size == 4)
        return InsetPadding(
            left = max(nav[0], cutout[0]).coerceAtLeast(0),
            right = max(nav[2], cutout[2]).coerceAtLeast(0),
            bottom = maxOf(nav[3], cutout[3], imeNavBarPx).coerceAtLeast(0) + bottomGapPx(density),
        )
    }

    /**
     * Breathing room (dp) between the bottom key row and whatever is below the keyboard: the
     * navigation bar, the IME back / switcher strip, or the screen edge. Without it the Enter key
     * nearly touches the system's switcher icon. Always added, so the gap is the same with gesture,
     * 3-button and fitted (older) navigation.
     */
    const val BOTTOM_GAP_DP = 8f

    /** [BOTTOM_GAP_DP] in px at [density], rounded, at least 1 px. */
    fun bottomGapPx(density: Float): Int = maxOf(1, Math.round(BOTTOM_GAP_DP * density.coerceAtLeast(0.5f)))

    /**
     * Height of the transparent popup headroom: [maxPx] when the window has room, else what is
     * left of [availablePx] once the keyboard ([keyboardPx]) fits, never negative. The keyboard
     * itself always gets its full height (landscape phones are too short for both).
     */
    fun headroomPx(maxPx: Int, availablePx: Int, keyboardPx: Int): Int =
        (availablePx - keyboardPx).coerceIn(0, maxOf(0, maxPx))

    /**
     * The window-relative top of the area the app must keep clear (content/visible insets): the
     * bottom of the transparent popup headroom. Null while the view is not laid out (keep the
     * system's values).
     */
    fun contentTop(rootHeight: Int, headroomTopInWindow: Int, headroomHeight: Int): Int? =
        if (rootHeight <= 0) null else headroomTopInWindow + headroomHeight
}

/** Key-row height rules: responsive to orientation and screen size, honouring the key-height setting. */
object KeyboardMetrics {
    /** Default height (dp) of a key (Dimensions: kb/key-height 48). The user's key-height scale multiplies the row height built from it. */
    const val KEY_HEIGHT_DP = 48f

    /** Gap (dp) between two keys in a row (the design had 6; 4 gives wider keys) and between two rows (kb/row-gap 8). */
    const val KEY_GAP_DP = 4f
    const val ROW_GAP_DP = 8f

    /** Default row height (dp): a key plus the row gap, the pitch the surface divides the key area by. */
    const val ROW_DP = KEY_HEIGHT_DP + ROW_GAP_DP

    /** Smallest row height (dp) a key may shrink to: still a usable touch target. */
    const val MIN_ROW_DP = 30f

    /** Landscape rows are shorter (wide, short screens). */
    const val LANDSCAPE_FACTOR = 0.75f

    /** At most this share of the screen height goes to the key rows (the app must stay usable). */
    const val PORTRAIT_SHARE = 0.48f
    const val LANDSCAPE_SHARE = 0.42f

    /** A landscape screen shorter than this (dp) is a phone held sideways, so the keyboard goes compact. Tablets are taller. */
    const val SHORT_LANDSCAPE_MAX_DP = 500

    /**
     * U5.4 (Figma `35:792`): on a phone held sideways the keys are 38 dp tall (the 100 % value; the key-height setting scales it)
     * and the bar 40 dp ([CandidateStripView.COMPACT_HEIGHT_DP]), so the message being answered and the text field stay visible
     * above the keyboard. The row pitch is the key plus the same [ROW_GAP_DP] portrait uses.
     */
    const val SHORT_LANDSCAPE_KEY_DP = 38f
    const val SHORT_LANDSCAPE_ROW_DP = SHORT_LANDSCAPE_KEY_DP + ROW_GAP_DP

    /** At most this share of a phone's landscape height goes to the key rows (a layout with a number row or more rows shrinks to fit). */
    const val SHORT_LANDSCAPE_SHARE = 0.55f

    fun isShortLandscape(screenWidthDp: Int, screenHeightDp: Int): Boolean =
        screenWidthDp > screenHeightDp && screenHeightDp in 1 until SHORT_LANDSCAPE_MAX_DP

    /**
     * U5.5 (Figma `38:331`, TB1): on a tablet held upright the keys are 60 dp tall (the 100 % value) with the 8 dp row gap, and
     * the keyboard (bar and keys) stays under [TABLET_PORTRAIT_SHARE] of the screen height so the conversation keeps most of
     * it. Held sideways (`38:657`, TB2) the keys are at most 52 dp, the same in split and full width, and the keyboard (bar and
     * keys) is held to [TABLET_LANDSCAPE_SHARE] of the window height (U5.5b: the design keeps it near 40 %, the first cut took
     * about half with the number row), never below [TABLET_LANDSCAPE_MIN_ROW_DP].
     */
    const val TABLET_PORTRAIT_KEY_DP = 60f
    const val TABLET_LANDSCAPE_KEY_DP = 52f
    const val TABLET_PORTRAIT_ROW_DP = TABLET_PORTRAIT_KEY_DP + ROW_GAP_DP
    const val TABLET_LANDSCAPE_ROW_DP = TABLET_LANDSCAPE_KEY_DP + ROW_GAP_DP
    const val TABLET_PORTRAIT_SHARE = 0.40f
    const val TABLET_LANDSCAPE_SHARE = 0.40f

    /**
     * U5.5b: the smallest row pitch (dp) a tablet held sideways is fitted down to: a 40 dp key plus the 8 dp row gap, so a touch
     * target stays 48 dp. A window too short for the share keeps this pitch (the cap yields, the touch target does not).
     */
    const val TABLET_LANDSCAPE_MIN_KEY_DP = 40f
    const val TABLET_LANDSCAPE_MIN_ROW_DP = TABLET_LANDSCAPE_MIN_KEY_DP + ROW_GAP_DP

    /** Room (dp) the tablet caps leave for the key area's outer margins and rounding, so the keyboard stays strictly under them. */
    private const val TABLET_SLACK_DP = 8f

    /**
     * U5.5: side margins (dp, screen edge to the outer keys' edge) of a tablet keyboard at full width or split, so the outer
     * keys are not under the bezel: 24 dp upright (TB1), 20 dp sideways (TB2).
     */
    const val TABLET_PORTRAIT_SIDE_DP = 24f
    const val TABLET_LANDSCAPE_SIDE_DP = 20f

    /**
     * Whether the screen is a tablet's: [smallestWidthDp] (the configuration's `smallestScreenWidthDp`) at least 600 dp; when it
     * is unknown (0) the smaller of the current width and height stands in.
     */
    fun isTablet(smallestWidthDp: Int, screenWidthDp: Int, screenHeightDp: Int): Boolean =
        KeyboardShapes.isTablet(if (smallestWidthDp > 0) smallestWidthDp else minOf(screenWidthDp, screenHeightDp))

    /** Height (dp) of the bar above the keys. */
    fun barHeightDp(screenWidthDp: Int, screenHeightDp: Int): Float =
        if (isShortLandscape(screenWidthDp, screenHeightDp)) CandidateStripView.COMPACT_HEIGHT_DP else CandidateStripView.HEIGHT_DP

    /**
     * Height (dp) of one key row. [rowDp] is the layout's row height already multiplied by the
     * user's key-height [scale]; the fit to the screen is computed on the unscaled height and the
     * scale applied after it, so the setting changes the keyboard in every orientation.
     */
    fun rowHeightDp(rowDp: Float, scale: Float, rows: Int, screenWidthDp: Int, screenHeightDp: Int, smallestWidthDp: Int = 0): Float {
        val s = if (scale > 0f) scale else 1f
        val landscape = screenWidthDp > screenHeightDp
        var base = rowDp / s
        if (isShortLandscape(screenWidthDp, screenHeightDp)) {
            // A phone held sideways: the default row becomes 38 dp keys; a layout with its own row height keeps its ratio to it.
            base *= SHORT_LANDSCAPE_ROW_DP / ROW_DP
            if (rows > 0) base = min(base, screenHeightDp * SHORT_LANDSCAPE_SHARE / rows)
            return max(base * s, MIN_ROW_DP)
        }
        if (isTablet(smallestWidthDp, screenWidthDp, screenHeightDp)) {
            // U5.5: 60 dp keys upright, 52 dp sideways (U5.5b: fitted down to the share of the window); a layout with its own row height keeps its ratio to the default.
            base *= (if (landscape) TABLET_LANDSCAPE_ROW_DP else TABLET_PORTRAIT_ROW_DP) / ROW_DP
            if (rows > 0 && screenHeightDp > 0) {
                // The bar and the keys together stay within the share of the window; sideways the fit never goes below the
                // 40 dp-key pitch (and never above the layout's own height).
                val share = if (landscape) TABLET_LANDSCAPE_SHARE else TABLET_PORTRAIT_SHARE
                val budget = (screenHeightDp * share - barHeightDp(screenWidthDp, screenHeightDp) - TABLET_SLACK_DP) / rows
                base = min(base, if (landscape) max(budget, TABLET_LANDSCAPE_MIN_ROW_DP) else budget)
            }
            return max(base * s, MIN_ROW_DP)
        }
        if (landscape) base *= LANDSCAPE_FACTOR
        if (rows > 0 && screenHeightDp > 0) {
            val budget = screenHeightDp * (if (landscape) LANDSCAPE_SHARE else PORTRAIT_SHARE)
            base = min(base, budget / rows)
        }
        return max(base * s, MIN_ROW_DP)
    }

    /** ADR 0044: the AI panels add this share of the key area (portrait), kept between [AI_EXTRA_MIN_DP] and [AI_EXTRA_MAX_DP]. */
    const val AI_EXTRA_SHARE = 0.18f
    const val AI_EXTRA_MIN_DP = 56f
    const val AI_EXTRA_MAX_DP = 72f

    /** Landscape: a smaller share, at most [AI_LANDSCAPE_EXTRA_MAX_DP] (the screen is short). */
    const val AI_LANDSCAPE_EXTRA_SHARE = 0.10f
    const val AI_LANDSCAPE_EXTRA_MAX_DP = 32f

    /** The whole keyboard with an AI panel (bar, panel, insets) stays within this share of the window height. */
    const val AI_PORTRAIT_WINDOW_SHARE = 0.60f
    const val AI_LANDSCAPE_WINDOW_SHARE = 0.50f

    /**
     * ADR 0044: the height (px) of an AI panel shown in place of the keys (the AI tools grid, AI Assist and Write Email): the
     * key area [keyAreaPx] plus a little more ([AI_EXTRA_SHARE] of it, 56–72 dp; less in landscape), capped so the keyboard
     * ([chromePx] = the bar and the inset padding, plus the panel) stays within [AI_PORTRAIT_WINDOW_SHARE] /
     * [AI_LANDSCAPE_WINDOW_SHARE] of [windowHeightPx]. Never shorter than the key area (switching to AI never shrinks the
     * keyboard). A pure function of stable inputs, so a mode switch changes the height once and never loops.
     */
    fun aiPanelHeightPx(keyAreaPx: Int, density: Float, windowHeightPx: Int, landscape: Boolean, chromePx: Int = 0): Int {
        if (keyAreaPx <= 0) return keyAreaPx
        val dens = if (density > 0f) density else 1f
        val keyDp = keyAreaPx / dens
        val extraDp = if (landscape) min(keyDp * AI_LANDSCAPE_EXTRA_SHARE, AI_LANDSCAPE_EXTRA_MAX_DP)
        else (keyDp * AI_EXTRA_SHARE).coerceIn(AI_EXTRA_MIN_DP, AI_EXTRA_MAX_DP)
        val wanted = keyAreaPx + Math.round(extraDp * dens)
        if (windowHeightPx <= 0) return wanted
        val cap = (windowHeightPx * (if (landscape) AI_LANDSCAPE_WINDOW_SHARE else AI_PORTRAIT_WINDOW_SHARE)).toInt() - chromePx.coerceAtLeast(0)
        return max(keyAreaPx, min(wanted, cap))
    }

    /**
     * [aiPanelHeightPx] for the input view in a [windowWidthPx] x [windowHeightPx] window: landscape when wider than tall,
     * the chrome being the bar ([KeyboardMetrics.barHeightDp]), the column's inset padding [insetPaddingPx] (navigation
     * bar, cutout and the bottom gap, [KeyboardInsets.padding]) and the visible strip above the bar [stripPx] (the
     * monetisation row, 0 when hidden), so the panel never pushes the keyboard past the cap.
     */
    fun aiPanelHeightInWindowPx(
        keyAreaPx: Int, density: Float, windowWidthPx: Int, windowHeightPx: Int, insetPaddingPx: Int, stripPx: Int = 0,
    ): Int = aiPanelHeightPx(
        keyAreaPx, density, windowHeightPx, landscape = windowWidthPx > windowHeightPx,
        chromePx = chromePx(density, windowWidthPx, windowHeightPx, insetPaddingPx, stripPx),
    )

    private fun chromePx(density: Float, windowWidthPx: Int, windowHeightPx: Int, insetPaddingPx: Int, stripPx: Int): Int {
        val dens = if (density > 0f) density else 1f
        val bar = KeyboardMetrics.barHeightDp((windowWidthPx / dens).toInt(), (windowHeightPx / dens).toInt())
        return Math.round(bar * dens) + insetPaddingPx.coerceAtLeast(0) + stripPx.coerceAtLeast(0)
    }

    /** The draw canvas grows by this share of what the AI-panel height would hold (1.875 = half again plus a quarter more). */
    const val DRAW_CANVAS_BOOST = 0.875f

    /** The Draw window may stretch a little further than the AI panels': drawing needs the room. */
    const val DRAW_PORTRAIT_WINDOW_SHARE = 0.82f
    const val DRAW_LANDSCAPE_WINDOW_SHARE = 0.72f

    /**
     * The Draw panel's height: the AI panels' [aiPanelPx] plus [DRAW_CANVAS_BOOST] of the canvas that height would hold
     * ([aiPanelPx] minus the panel's three control rows, [canvasChromePx]), so the drawing surface is nearly twice what it
     * was while the controls keep their size. The window may stretch further than the AI panels'
     * ([DRAW_PORTRAIT_WINDOW_SHARE] / [DRAW_LANDSCAPE_WINDOW_SHARE] of [windowHeightPx], minus [chromePx]); on a window too
     * short for it the panel keeps [aiPanelPx], never less. Pure like [aiPanelHeightPx]: one height change per switch.
     */
    fun drawPanelHeightPx(aiPanelPx: Int, canvasChromePx: Int, windowHeightPx: Int, landscape: Boolean, chromePx: Int = 0): Int {
        if (aiPanelPx <= 0) return aiPanelPx
        val wanted = aiPanelPx + Math.round((aiPanelPx - canvasChromePx).coerceAtLeast(0) * DRAW_CANVAS_BOOST)
        if (windowHeightPx <= 0) return wanted
        val cap = (windowHeightPx * (if (landscape) DRAW_LANDSCAPE_WINDOW_SHARE else DRAW_PORTRAIT_WINDOW_SHARE)).toInt() - chromePx.coerceAtLeast(0)
        return max(aiPanelPx, min(wanted, cap))
    }

    /**
     * [drawPanelHeightPx] for the input view in a [windowWidthPx] x [windowHeightPx] window; the chrome is the same bar,
     * inset padding and strip the AI panels account for ([aiPanelHeightInWindowPx]).
     */
    fun drawPanelHeightInWindowPx(
        aiPanelPx: Int, canvasChromeDp: Float, density: Float, windowWidthPx: Int, windowHeightPx: Int, insetPaddingPx: Int,
        stripPx: Int = 0,
    ): Int = drawPanelHeightPx(
        aiPanelPx, Math.round(canvasChromeDp * density), windowHeightPx, landscape = windowWidthPx > windowHeightPx,
        chromePx = chromePx(density, windowWidthPx, windowHeightPx, insetPaddingPx, stripPx),
    )
}
