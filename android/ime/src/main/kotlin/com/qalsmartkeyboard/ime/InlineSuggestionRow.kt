package com.qalsmartkeyboard.ime

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/**
 * The inline autofill chips in the bar's middle (ADR 0051, R2 P5): a sideways-scrolling row of the chips the autofill
 * service sent, its pinned chips (Zekey's "Search Zekey" and "Unlock Zekey", another service's own entry) fixed at the
 * end. Hosted by [KeyboardBar] over the [CandidateStripView]: it leaves the tools button at the left and the microphone
 * at the right uncovered, and the strip lays out no shortcuts under it while it shows ([CandidateStripView.inlineShown]).
 *
 * The chips are `InlineContentView`s the system draws for the service; this row only places them. It holds no other
 * reference to them: [clear] removes every one (which releases their surfaces).
 */
class InlineSuggestionRow(context: Context) : FrameLayout(context) {
    private val scrolling = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = false
        addView(scrolling, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    private val pinned = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    init {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(pinned, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        visibility = GONE
    }

    /** Chips shown, scrolling and pinned. */
    val chipCount: Int get() = scrolling.childCount + pinned.childCount

    /** The chips in display order (tests). */
    internal val chips: List<View>
        get() = (0 until scrolling.childCount).map { scrolling.getChildAt(it) } + (0 until pinned.childCount).map { pinned.getChildAt(it) }

    /**
     * Puts [chip] at [position] (its place in the service's response) in the scrolling part, or in the pinned part when
     * [isPinned]. Chips inflate in any order; each lands where its position says.
     */
    fun add(chip: View, position: Int, isPinned: Boolean) {
        (chip.parent as? ViewGroup)?.removeView(chip)
        chip.setTag(R.id.inline_chip_position, position)
        val target = if (isPinned) pinned else scrolling
        var at = target.childCount
        for (i in 0 until target.childCount) {
            val p = target.getChildAt(i).getTag(R.id.inline_chip_position) as? Int ?: continue
            if (p > position) {
                at = i
                break
            }
        }
        // A fixed chip height: a surface-backed chip measures as large as it may when asked to wrap.
        val chipHeight = (CHIP_DP * resources.displayMetrics.density).toInt()
        target.addView(chip, at, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, chipHeight).apply {
            gravity = Gravity.CENTER_VERTICAL
        })
    }

    /** Removes every chip (a new response, an empty one, a new field, the keyboard hidden). */
    fun clear() {
        scrolling.removeAllViews()
        pinned.removeAllViews()
        scroll.scrollTo(0, 0)
    }

    companion object {
        /** Chip height (dp): inside the bar in its compact landscape height too. */
        const val CHIP_DP = 32f
    }
}
