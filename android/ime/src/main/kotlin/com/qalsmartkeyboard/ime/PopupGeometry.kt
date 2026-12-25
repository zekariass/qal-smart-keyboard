package com.qalsmartkeyboard.ime

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Where the long-press popup goes and how big its cells are (U1.4, Figma "3 · Long-press — fidel family"): a raised panel
 * (radius 16, [PAD_DP] inside) of variant cells (38 x 46 dp, radius 10) above the pressed key. A single row of cells is
 * 58 dp tall. Pure functions (no View code), so the geometry is unit tested at the screen's left and right edge and in the
 * middle: the panel shifts to stay on screen and never loses cells, and it always stays over the key it came from.
 *
 * Plain lists of one column (the language picker on the space bar) keep a wide cell and a 44 dp row.
 */
object PopupGeometry {
    const val CELL_W_DP = 38f
    const val CELL_H_DP = 46f
    const val CELL_RADIUS_DP = 10f
    const val PANEL_RADIUS_DP = 16f
    const val PAD_DP = 6f

    /** A one-column list: the narrowest cell and the row height. */
    const val LIST_W_DP = 120f
    const val LIST_H_DP = 44f

    /** The gap between the panel and the key under it. */
    const val GAP_DP = 4f

    /** The panel keeps this much clear of the screen's left and right edges (when the width allows). */
    const val EDGE_DP = 4f

    /** A fidel family of up to this many forms is one row; more wrap into balanced rows. */
    const val FIDEL_ROW_MAX = 8

    /**
     * The panel: [left], [top], [width], [height] outside; cells are [cellW] x [cellH], [cols] by [rows] (row-major, as the
     * selection index counts), starting [pad] inside the panel.
     */
    class Panel(
        val left: Float, val top: Float, val width: Float, val height: Float,
        val cols: Int, val rows: Int, val cellW: Float, val cellH: Float, val pad: Float,
    ) {
        val right: Float get() = left + width
        val bottom: Float get() = top + height

        /** The same panel with its top at least [minTop] (U2.10: a card near the screen's top keeps its popups on screen). */
        fun keptBelow(minTop: Float): Panel = if (top >= minTop) this else Panel(left, minTop, width, height, cols, rows, cellW, cellH, pad)

        /** The index of the cell under ([x], [y]) in the same coordinates as [left], or -1 (outside the panel or in an empty slot). */
        fun indexAt(x: Float, y: Float, count: Int): Int {
            if (x < left || x >= right || y < top || y >= bottom) return -1
            val col = ((x - left - pad) / cellW).toInt().coerceIn(0, cols - 1)
            val row = ((y - top - pad) / cellH).toInt().coerceIn(0, rows - 1)
            val i = row * cols + col
            return if (i in 0 until count) i else -1
        }
    }

    /**
     * The balanced column count of a fidel family of [count] forms: one row up to [FIDEL_ROW_MAX], else rows of about equal
     * length (9 forms: 5 + 4).
     */
    fun fidelColumns(count: Int): Int = if (count <= 0) 1 else ceil(count / ceil(count / FIDEL_ROW_MAX.toDouble())).toInt()

    /**
     * The panel for [count] items. [requestedCols] is the key's `popupColumns`; [widestLabel] the widest label's width in px;
     * the key spans [keyLeft]..[keyRight] and its top is [keyTop]; the panel is centred over the key, shifted to stay inside
     * 0..[areaWidth], and fewer columns are used (more rows) when [requestedCols] cells do not fit the width.
     */
    fun panel(
        count: Int, requestedCols: Int, widestLabel: Float,
        keyLeft: Float, keyRight: Float, keyTop: Float, areaWidth: Float, density: Float,
    ): Panel {
        val d = density
        val pad = PAD_DP * d
        var cols = min(requestedCols, count).coerceAtLeast(1)
        val single = cols == 1
        val cellW = if (single) max(widestLabel + 40f * d, LIST_W_DP * d) else max(CELL_W_DP * d, widestLabel + 12f * d)
        val cellH = if (single) LIST_H_DP * d else CELL_H_DP * d
        val edge = min(EDGE_DP * d, max(0f, (areaWidth - cellW - 2 * pad) / 2f))
        val room = areaWidth - 2 * edge - 2 * pad
        val fit = (room / cellW).toInt().coerceAtLeast(1)
        if (cols > fit) cols = fit
        val rows = ceil(count / cols.toFloat()).toInt().coerceAtLeast(1)
        val w = cellW * cols + 2 * pad
        val h = cellH * rows + 2 * pad
        val centre = (keyLeft + keyRight) / 2f
        val left = (centre - w / 2f).coerceIn(edge, max(edge, areaWidth - w - edge))
        return Panel(left, keyTop - h - GAP_DP * d, w, h, cols, rows, cellW, cellH, pad)
    }
}
