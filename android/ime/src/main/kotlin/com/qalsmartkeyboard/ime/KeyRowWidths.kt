package com.qalsmartkeyboard.ime

/**
 * Key widths inside one row (pure, JVM-tested).
 *
 * Portrait, and every screen but a phone held sideways, divide the row by the keys' weights. U5.4 (Figma `35:792`, "letter keys
 * grow, function keys keep their size, so the thumbs reach the same keys as in portrait"): on a phone held sideways the
 * function keys keep the width they have in portrait (their weight of the portrait row, in dp) and the letter keys, the
 * layout's spacers and the space bar share what is left, by weight. A row that has a space bar counts its punctuation keys
 * (comma, period, `@`, `/`, `.com`) as function keys too, as the design does; a row of letters only has no function key
 * and simply stretches.
 */
object KeyRowWidths {
    /** Whether [key] keeps its portrait width in [row] when the screen is wider. */
    fun keepsPortraitWidth(key: Key, row: List<Key>): Boolean = when (key.kind) {
        KeyKind.SPACE, KeyKind.FIDEL_CONSONANT, KeyKind.FIDEL_VOWEL -> false
        KeyKind.CHAR -> !key.isSpacer && row.any { it.kind == KeyKind.SPACE }
        else -> true
    }

    /**
     * The width in px of every key of [row]. [rowWidthPx] is the width the row has now and [portraitRowWidthPx] the width the
     * same row has in portrait on this phone (both without the key area's outer margin). Unless the row is wider than in
     * portrait and has both function and flexible keys, the keys share the row by weight. The widths always add up to
     * [rowWidthPx].
     */
    fun widths(row: List<Key>, rowWidthPx: Float, portraitRowWidthPx: Float): FloatArray {
        val total = row.sumOf { it.weight.toDouble() }.toFloat()
        if (row.isEmpty() || total <= 0f) return FloatArray(row.size)
        val proportional = FloatArray(row.size) { rowWidthPx * row[it].weight / total }
        if (portraitRowWidthPx <= 0f || rowWidthPx <= portraitRowWidthPx) return proportional
        val fixed = BooleanArray(row.size) { keepsPortraitWidth(row[it], row) }
        var fixedPx = 0f
        var flexWeight = 0f
        for (i in row.indices) {
            if (fixed[i]) fixedPx += portraitRowWidthPx * row[i].weight / total else flexWeight += row[i].weight
        }
        val flexPx = rowWidthPx - fixedPx
        if (flexWeight <= 0f || fixedPx <= 0f || flexPx <= 0f) return proportional
        return FloatArray(row.size) {
            if (fixed[it]) portraitRowWidthPx * row[it].weight / total else flexPx * row[it].weight / flexWeight
        }
    }

    /**
     * The width (dp) of the keyboard in portrait on this phone: its smaller screen dimension. [smallestWidthDp] is the
     * configuration's `smallestScreenWidthDp` (0 when unknown), which does not lose the system bars' share the way the
     * current height does.
     */
    fun portraitWidthDp(smallestWidthDp: Int, screenWidthDp: Int, screenHeightDp: Int): Int =
        if (smallestWidthDp > 0) smallestWidthDp else minOf(screenWidthDp, screenHeightDp)
}
