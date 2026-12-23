package com.qalsmartkeyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import com.qalsmartkeyboard.ime.theme.KeyboardTheme

/**
 * The input view's vertical column (headroom, AI panel, the monetisation strip, the one bar, keys). Its padding holds the
 * navigation-bar and cutout insets ([KeyboardInsets]); it paints the keyboard background ([fill],
 * the key surface's background colour) everywhere below the transparent popup [headroom], so the
 * keyboard looks continuous under a transparent navigation bar and beside a landscape cutout.
 *
 * The headroom is [headroomPx] tall at most and shrinks ([KeyboardInsets.headroomPx]) when the
 * window is too short for it plus the keyboard (landscape phones), so the key rows are never cut off.
 *
 * U2.10 [floating]: the column is the floating card. No headroom (the popup overlay spans the whole window then), no inset
 * padding (the card is kept inside the bars instead), rounded corners ([FloatingGeometry.CORNER_DP]) that clip every child,
 * a soft shadow (elevation) and the theme's border when it has one.
 */
class KeyboardColumn(
    context: Context,
    private val headroom: View,
    private val headroomPx: Int,
    private val fill: () -> Int,
) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val box = RectF()

    /** The theme, for the floating card's border. */
    var theme: KeyboardTheme? = null
        set(value) {
            field = value
            invalidate()
        }

    /** U2.10: the column is the floating card (see the class comment). */
    var floating: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            clipToOutline = value
            elevation = if (value) FloatingGeometry.ELEVATION_DP * d else 0f
            outlineProvider = if (value) cardOutline else ViewOutlineProvider.BACKGROUND
            requestLayout()
            invalidate()
        }

    private val cardOutline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, FloatingGeometry.CORNER_DP * d)
        }
    }

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val lp = headroom.layoutParams
        if (lp != null && floating) {
            lp.height = 0
        } else if (lp != null && MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            // Measure the keyboard without the headroom, then give the headroom what is left.
            lp.height = 0
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            lp.height = KeyboardInsets.headroomPx(headroomPx, MeasureSpec.getSize(heightMeasureSpec), measuredHeight)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val top = if (floating) 0f else headroom.bottom.toFloat()
        if (top < height) {
            paint.color = fill()
            canvas.drawRect(0f, top, width.toFloat(), height.toFloat(), paint)
        }
        super.dispatchDraw(canvas)
        val t = theme
        if (floating && t != null && t.hasBorder) {
            stroke.color = t.border
            stroke.strokeWidth = t.borderWidthDp * d
            val half = stroke.strokeWidth / 2f
            box.set(half, half, width - half, height - half)
            val r = FloatingGeometry.CORNER_DP * d - half
            canvas.drawRoundRect(box, r, r, stroke)
        }
    }
}
