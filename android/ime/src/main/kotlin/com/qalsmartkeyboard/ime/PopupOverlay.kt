package com.qalsmartkeyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.core.graphics.ColorUtils
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog

/**
 * Draws the long-press popup of [KeyboardSurface] (ADR 0003 follow-up). It covers the whole input
 * view, which has a transparent, non-touchable headroom above the strip (see
 * `KeyboardImeService.onComputeInsets`), so a popup can rise above the top key row. It never takes
 * touches: the surface keeps the pointer and reports the highlighted item.
 */
class PopupOverlay(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    /** The colours to draw with. Set by the service when the chosen theme changes; the next draw uses it. */
    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }

    private val dark get() = !theme.isLight
    private val panel get() = theme.popupBg
    private val edge get() = theme.popupBorder
    private val accent get() = theme.accent
    private val onAccent get() = theme.onAccent
    private val accentText get() = theme.accentText
    private val textColor get() = theme.popupText
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private var items: List<PopupItem> = emptyList()
    private var cols = 1
    private var cw = 0f
    private var chh = 0f
    private var left = 0f
    private var top = 0f
    private var sel = -1
    private var pad = 0f
    private val box = RectF()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * Shows the popup: [left], [top] is the panel's outer corner; the cells start [pad] inside it ([PopupGeometry]). The emoji
     * panel's variants pass no padding.
     */
    fun show(items: List<PopupItem>, cols: Int, cellW: Float, cellH: Float, left: Float, top: Float, selected: Int, pad: Float = 0f) {
        this.pad = pad
        this.items = items
        this.cols = cols
        cw = cellW
        chh = cellH
        this.left = left
        this.top = top
        sel = selected
        invalidate()
    }

    fun hide() {
        if (items.isEmpty()) return
        items = emptyList()
        invalidate()
    }

    // Key press preview bubble (one at a time). Plain fields, reused: nothing is allocated per frame.
    private var previewText: String? = null
    private var pvLeft = 0f
    private var pvTop = 0f
    private var pvW = 0f
    private var pvH = 0f

    /** Draws the key preview bubble of [text] at [left],[top] (overlay coordinates); redraws only the old and new bubble areas. */
    fun showPreview(text: String, left: Float, top: Float, w: Float, h: Float) {
        invalidatePreview()
        previewText = text
        pvLeft = left
        pvTop = top
        pvW = w
        pvH = h
        invalidatePreview()
    }

    fun hidePreview() {
        if (previewText == null) return
        invalidatePreview()
        previewText = null
    }

    val previewShown: Boolean get() = previewText != null

    private fun invalidatePreview() {
        if (previewText == null) return
        val m = (8f * d).toInt() + 1 // the shadow reaches 5 dp below
        invalidate(pvLeft.toInt() - m, pvTop.toInt() - m, (pvLeft + pvW).toInt() + m, (pvTop + pvH).toInt() + m)
    }

    /** The popup surface of the theme: a soft two-step shadow, the border, then the fill (radius [r]). No allocation. */
    private fun drawSurface(canvas: Canvas, l: Float, t: Float, rt: Float, b: Float, r: Float) {
        fill.color = SHADOW_FAR
        canvas.drawRoundRect(l - d, t + 2f * d, rt + d, b + 5f * d, r + d, r + d, fill)
        fill.color = SHADOW_NEAR
        canvas.drawRoundRect(l, t + d, rt, b + 2f * d, r, r, fill)
        fill.color = edge
        canvas.drawRoundRect(l - d, t - d, rt + d, b + d, r + d, r + d, fill)
        fill.color = panel
        canvas.drawRoundRect(l, t, rt, b, r, r, fill)
    }

    private fun drawPreview(canvas: Canvas, label: String) {
        drawSurface(canvas, pvLeft, pvTop, pvLeft + pvW, pvTop + pvH, KeyPreview.RADIUS_DP * d)
        text.color = textColor
        text.textSize = PREVIEW_TEXT_DP * d
        val w = text.measureText(label)
        if (w > pvW - 8f * d) text.textSize = PREVIEW_TEXT_DP * d * (pvW - 8f * d) / w
        canvas.drawText(label, pvLeft + pvW / 2f, pvTop + pvH / 2f - (text.descent() + text.ascent()) / 2f, text)
    }

    // Never intercept touches.
    override fun onTouchEvent(event: android.view.MotionEvent) = false

    override fun onDraw(canvas: Canvas) {
        previewText?.let { drawPreview(canvas, it) }
        if (items.isEmpty()) return
        val rows = (items.size + cols - 1) / cols
        val outerR = if (pad > 0f) PopupGeometry.PANEL_RADIUS_DP * d else 8f * d
        val cellR = if (pad > 0f) PopupGeometry.CELL_RADIUS_DP * d else 8f * d
        drawSurface(canvas, left, top, left + cw * cols + 2 * pad, top + chh * rows + 2 * pad, outerR)
        val inset = if (pad > 0f) 0f else 2f * d
        items.forEachIndexed { i, item ->
            box.set(left + pad + (i % cols) * cw, top + pad + (i / cols) * chh, left + pad + (i % cols + 1) * cw, top + pad + (i / cols + 1) * chh)
            if (i == sel) {
                // The highlighted cell: the accent softened into the panel, its glyph in the accent.
                fill.color = ColorUtils.blendARGB(panel, accent, SOFT_ACCENT)
                canvas.drawRoundRect(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset, cellR, cellR, fill)
            }
            text.color = when {
                i == sel -> accentText
                item.selected -> accentText
                else -> textColor
            }
            text.textSize = 20f * d
            val w = text.measureText(item.label)
            if (w > box.width() - 6f * d) text.textSize = 20f * d * (box.width() - 6f * d) / w
            text.isFakeBoldText = item.selected || i == sel
            canvas.drawText(item.label, box.centerX(), box.centerY() - (text.descent() + text.ascent()) / 2, text)
            text.isFakeBoldText = false
        }
    }
}

private const val PREVIEW_TEXT_DP = 30f

/** The popup surfaces' shadow steps (black at 10% and 16%) and how much accent the highlighted cell takes. */
private const val SHADOW_FAR = 0x1A000000
private const val SHADOW_NEAR = 0x29000000
private const val SOFT_ACCENT = 0.16f

/**
 * Stacks the keyboard column (child 0, sized by its content) and the popup overlay (child 1, given
 * exactly the column's size so it never makes the input view taller than the keyboard).
 *
 * U2.10 [floating]: the stack takes the whole height the window offers (the IME window then spans the screen, the app keeps
 * all of it: see `KeyboardImeService.onComputeInsets`), the column is the card, [FloatingGeometry.cardWidthPx] wide, placed at
 * [position] inside the [safe] insets ([FloatingGeometry.bounds]), and the overlay covers the whole stack so previews and
 * long-press popups can show around the card wherever it is. Outside the card nothing is drawn. A drag ([dragStart],
 * [dragBy], [dragEnd]) moves the card without a layout pass, always inside the bounds; the place is reported through
 * [onMoved] when the drag ends (and after each TalkBack [nudge]).
 */
class OverlayStack(context: Context) : android.view.ViewGroup(context) {
    private val d = resources.displayMetrics.density

    /** U2.10: the column is the floating card. */
    var floating: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** Where the card sits, as fractions of the free space (the shape in force; updated live while dragged). */
    var position: FloatingPosition = FloatingPosition.DEFAULT
        set(value) {
            if (field == value) return
            field = value
            if (floating && !dragging) requestLayout()
        }

    /** The system bars, cutouts and the IME's navigation strip, as (left, top, right, bottom) px insets of this view. */
    var safe: android.graphics.Rect = android.graphics.Rect()
        set(value) {
            if (field == value) return
            field = android.graphics.Rect(value)
            if (floating) requestLayout()
        }

    /** The card was moved to a new place (drag end, TalkBack move). */
    var onMoved: (FloatingPosition) -> Unit = {}

    private var dragging = false
    private var startLeft = 0
    private var startTop = 0

    /** The area the card may take now (in this view's coordinates). */
    fun bounds(): android.graphics.Rect = FloatingGeometry.bounds(width, height, safe, d)

    /** The card's rectangle in this view's coordinates (empty when not floating or not laid out). */
    fun cardRect(): android.graphics.Rect {
        val c = getChildAt(0) ?: return android.graphics.Rect()
        return if (floating) android.graphics.Rect(c.left, c.top, c.right, c.bottom) else android.graphics.Rect()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val column = getChildAt(0)
        val maxH = MeasureSpec.getSize(heightMeasureSpec)
        if (floating) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val usable = FloatingGeometry.bounds(w, maxH, safe, d)
            val cardW = FloatingGeometry.cardWidthPx(w, usable.width() + 2 * Math.round(FloatingGeometry.EDGE_DP * d), d)
            column.measure(MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
            val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || maxH <= 0) column.measuredHeight else maxH
            getChildAt(1).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            setMeasuredDimension(w, h)
            return
        }
        column.measure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST),
        )
        val w = column.measuredWidth
        val h = column.measuredHeight
        getChildAt(1).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (!floating) {
            for (i in 0 until childCount) getChildAt(i).layout(0, 0, r - l, b - t)
            return
        }
        val column = getChildAt(0)
        val card = FloatingGeometry.place(FloatingGeometry.bounds(r - l, b - t, safe, d), column.measuredWidth, column.measuredHeight, position)
        column.layout(card.left, card.top, card.right, card.bottom)
        getChildAt(1).layout(0, 0, r - l, b - t)
    }

    /** A drag of the handle starts: the card's place now is where it moves from. */
    fun dragStart() {
        val c = getChildAt(0) ?: return
        dragging = true
        startLeft = c.left
        startTop = c.top
    }

    /** The finger is [dx], [dy] px from where the drag started: the card follows, kept inside the bounds. */
    fun dragBy(dx: Int, dy: Int) {
        if (!floating || !dragging) return
        moveTo(startLeft + dx, startTop + dy)
    }

    /** The drag ended: the place is kept ([onMoved]). */
    fun dragEnd() {
        if (!dragging) return
        dragging = false
        onMoved(position)
        requestLayout()
    }

    /** TalkBack: the card moves by [dx], [dy] px, kept inside the bounds. True when it moved. */
    fun nudge(dx: Int, dy: Int): Boolean {
        val c = getChildAt(0) ?: return false
        if (!floating) return false
        val moved = moveTo(c.left + dx, c.top + dy)
        if (moved) {
            onMoved(position)
            requestLayout()
        }
        return moved
    }

    /** Puts the card's top-left corner at [left], [top] (clamped) without a layout pass; true when it moved. */
    private fun moveTo(left: Int, top: Int): Boolean {
        val c = getChildAt(0) ?: return false
        val b = bounds()
        val at = FloatingGeometry.clamp(b, c.width, c.height, left, top)
        if (at.x == c.left && at.y == c.top) return false
        c.offsetLeftAndRight(at.x - c.left)
        c.offsetTopAndBottom(at.y - c.top)
        position = FloatingGeometry.positionOf(b, c.width, c.height, at.x, at.y)
        invalidate()
        return true
    }
}
