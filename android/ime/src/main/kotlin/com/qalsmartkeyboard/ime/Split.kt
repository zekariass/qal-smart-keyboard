package com.qalsmartkeyboard.ime

import kotlin.math.max
import kotlin.math.min

/** U5.5: the physical half of a split keyboard a key sits in (never flips with the layout direction). */
enum class SplitHalf { LEFT, RIGHT }

/** One key row cut in two, each half in its physical left-to-right order. The space key is in both. */
data class SplitRow(val left: List<Key>, val right: List<Key>)

/**
 * The split keyboard of a tablet held sideways (U5.5, Figma `38:657`, TB2): the bar stays whole across the top; below it the
 * letters split into two halves docked to the screen's sides, so both thumbs reach every key, with the space key in both.
 * Pure functions on the layout model and on pixels (JVM-tested).
 *
 * **Which key goes where** ([assign]), for any layout, not only QWERTY: each row is cut at the middle of its keys' total
 * weight (spacers left out: they only centre a short row in full width, and the frame starts every half-row at the margin).
 * A key whose centre is left of the middle goes left, right of it goes right; a key centred exactly on the middle goes to the
 * side that has less weight without it (left when even: QWERTY's g and v, as drawn). The space key goes to both halves, each a
 * working space key; the left one keeps the language label, the right one is blank and named "Space". Keys keep the row's own
 * order, so function keys stay at the outer ends (shift, ?123 and the globe left; Delete and Enter right). A row laid out
 * right to left (Arabic) is still cut by position: the list order is the physical order the surface draws.
 *
 * **Sizes** ([layout]): both halves use one key unit, so a key has the same width in either half and in every row. The
 * widest half-row takes [halfWidthDp] (30 % of the keyboard width as in the frame, kept between [MIN_HALF_DP] and
 * [MAX_HALF_DP] and never leaving less than [MIN_GAP_DP] in the middle); every left half-row starts at the left margin, every
 * right half-row ends at the right margin. The space keys fill their half-row to that half's widest row (at least
 * [MIN_SPACE_UNITS] keys wide). The middle is empty keyboard background.
 *
 * **Touches** ([halfAt]): each half owns the band from the screen edge to its innermost key's slot edge (the key plus half the
 * key gap, as a full-width row's outer keys own their margin); inside it a touch goes to the nearest key of that half (no dead
 * zones, the short rows' inner ends included). The central gap belongs to no key: a touch there types nothing.
 */
object SplitKeyboard {
    /** The frame's half width over the keyboard width (385 of 1280 dp). */
    const val HALF_SHARE = 0.30f
    const val MIN_HALF_DP = 280f
    const val MAX_HALF_DP = 400f

    /** The empty middle is never narrower than this (dp): the halves never touch. */
    const val MIN_GAP_DP = 48f

    /** A space key in a half is never narrower than this many keys. */
    const val MIN_SPACE_UNITS = 2f

    /** Where a placed key's slot is (px, in the key area): [left] to [right] includes half the key gap on each side. */
    class Slot(val key: Key, val half: SplitHalf, val row: Int, val left: Float, val right: Float)

    class Layout(
        val slots: List<Slot>,
        /** The right edge of the left half's band (px): touches left of it belong to the left half. */
        val leftEnd: Float,
        /** The left edge of the right half's band (px): touches right of it belong to the right half. */
        val rightStart: Float,
    )

    /** The half a touch at [x] belongs to, or null in the central gap (no key). */
    fun halfAt(layout: Layout, x: Float): SplitHalf? = when {
        x < layout.leftEnd -> SplitHalf.LEFT
        x >= layout.rightStart -> SplitHalf.RIGHT
        else -> null
    }

    /** The drawn width (dp) of the widest half-row on a keyboard [keyboardWidthDp] wide with [marginDp] side margins. */
    fun halfWidthDp(keyboardWidthDp: Float, marginDp: Float): Float {
        val wanted = (keyboardWidthDp * HALF_SHARE).coerceIn(MIN_HALF_DP, MAX_HALF_DP)
        val room = (keyboardWidthDp - 2 * marginDp - MIN_GAP_DP) / 2
        return max(0f, min(wanted, room))
    }

    /** [row] cut in two (see the class comment). */
    fun assign(row: List<Key>): SplitRow {
        val keys = row.filter { !it.isSpacer }
        val total = keys.sumOf { it.weight.toDouble() }.toFloat()
        val mid = total / 2
        val left = ArrayList<Key>()
        val right = ArrayList<Key>()
        var x = 0f
        for (k in keys) {
            val centre = x + k.weight / 2
            when {
                k.kind == KeyKind.SPACE -> {
                    left += k
                    right += rightSpace(k)
                }
                centre < mid - EPS -> left += k
                centre > mid + EPS -> right += k
                // On the middle: the side lighter without it (what is before it against what comes after), left when even.
                x <= total - (x + k.weight) + EPS -> left += k
                else -> right += k
            }
            x += k.weight
        }
        return SplitRow(left, right)
    }

    /** The right half's space key: the same key, blank (the left one names the language), spoken "Space". */
    private fun rightSpace(k: Key): Key = k.copy(label = "", description = KeyboardLabels.current.keySpace)

    /**
     * Every row of [rows] cut in two, with the space keys widened to fill their half-row to that half's widest row (at least
     * [MIN_SPACE_UNITS]).
     */
    fun assign(rows: List<List<Key>>): List<SplitRow> {
        val cut = rows.map(::assign)
        val leftW = widest(cut.map { it.left })
        val rightW = widest(cut.map { it.right })
        return cut.map { SplitRow(fillSpace(it.left, leftW), fillSpace(it.right, rightW)) }
    }

    /** The weight of [half] without its space keys. */
    private fun fixedWeight(half: List<Key>): Float = half.filter { it.kind != KeyKind.SPACE }.sumOf { it.weight.toDouble() }.toFloat()

    private fun widest(halves: List<List<Key>>): Float = halves.maxOfOrNull { h ->
        val spaces = h.count { it.kind == KeyKind.SPACE }
        fixedWeight(h) + spaces * MIN_SPACE_UNITS
    } ?: 0f

    private fun fillSpace(half: List<Key>, width: Float): List<Key> {
        val spaces = half.count { it.kind == KeyKind.SPACE }
        if (spaces == 0) return half
        val each = max(MIN_SPACE_UNITS, (width - fixedWeight(half)) / spaces)
        return half.map { if (it.kind == KeyKind.SPACE) it.copy(weight = each) else it }
    }

    /**
     * The key slots of [rows] split over a key area [widthPx] wide: [marginPx] from each screen edge to the outer keys' drawn
     * edge, keys [gapPx] apart, the widest half-row [halfWidthPx] wide (drawn). The left half's rows come first, then the
     * right half's, each top to bottom: TalkBack reads the left half, then the right.
     */
    fun layout(rows: List<List<Key>>, widthPx: Float, marginPx: Float, gapPx: Float, halfWidthPx: Float): Layout {
        val split = assign(rows)
        val units = max(widest(split.map { it.left }), widest(split.map { it.right }))
        if (units <= 0f || widthPx <= 0f) return Layout(emptyList(), 0f, widthPx)
        val unit = (halfWidthPx + gapPx) / units
        val leftSlots = ArrayList<Slot>()
        val rightSlots = ArrayList<Slot>()
        split.forEachIndexed { r, row ->
            var x = marginPx - gapPx / 2
            for (k in row.left) {
                val w = k.weight * unit
                leftSlots += Slot(k, SplitHalf.LEFT, r, x, x + w)
                x += w
            }
            var end = widthPx - marginPx + gapPx / 2
            val placed = ArrayList<Slot>()
            for (k in row.right.asReversed()) {
                val w = k.weight * unit
                placed += Slot(k, SplitHalf.RIGHT, r, end - w, end)
                end -= w
            }
            rightSlots += placed.asReversed()
        }
        val leftEnd = leftSlots.maxOfOrNull { it.right } ?: 0f
        val rightStart = rightSlots.minOfOrNull { it.left } ?: widthPx
        return Layout(leftSlots + rightSlots, leftEnd, max(leftEnd, rightStart))
    }

    private const val EPS = 1e-3f
}
