package com.qalsmartkeyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import kotlin.math.roundToInt

/**
 * U2.10: where the floating keyboard sits, as fractions (0..1) of the free space inside the usable screen: [x] of the room left
 * and right of the card (0 = against the left edge, 1 = against the right edge), [y] of the room above and below it (0 = at the
 * top, 1 = at the bottom). Resolution independent: another screen size, a rotation or a key-height change still lands inside.
 * Positions are physical (an Arabic layout floats where the person put it).
 */
data class FloatingPosition(val x: Float = KeyboardSettings.FLOATING_X_DEFAULT, val y: Float = KeyboardSettings.FLOATING_Y_DEFAULT) {
    companion object {
        /** Centred left to right, at the bottom (just above the navigation bar). */
        val DEFAULT = FloatingPosition()

        /** Kept to 0..1; not a number is the default. */
        fun of(x: Float, y: Float): FloatingPosition = FloatingPosition(
            KeyboardSettings.floatingFraction(x, KeyboardSettings.FLOATING_X_DEFAULT),
            KeyboardSettings.floatingFraction(y, KeyboardSettings.FLOATING_Y_DEFAULT),
        )
    }
}

/**
 * The floating keyboard's geometry (U2.10, no Figma frame: the decisions recorded in the plan's Notes). Pure arithmetic on
 * pixels so the tests run it at any screen size.
 *
 *  - **Card width**: [WIDTH_SHARE] of the screen width, at least [MIN_WIDTH_DP], at most [MAX_WIDTH_DP], never wider than the
 *    screen minus [SCREEN_MARGIN_DP], nor than the usable area (inside the system bars and cutouts) minus an [EDGE_DP] gap on
 *    each side.
 *  - **Bounds**: the card stays inside the window's usable area: below the status bar and cutout, above the navigation bar
 *    (and the IME's own back/switcher strip), inside the side bars, [EDGE_DP] clear of each.
 *  - **Place**: a [FloatingPosition] of the free space; a card taller than the bounds keeps its bottom on the bounds' bottom.
 *  - **Handle row** ([HANDLE_ROW_DP] tall, below the keys): a centred [PILL_W_DP] x [PILL_H_DP] pill, the drag handle, and a
 *    round [BUTTON_DP] Full width button at the end with a [BUTTON_TOUCH_DP] wide target the whole row tall.
 */
object FloatingGeometry {
    const val WIDTH_SHARE = 0.8f
    const val MIN_WIDTH_DP = 300f
    const val MAX_WIDTH_DP = 420f
    const val SCREEN_MARGIN_DP = 16f

    /** The gap kept between the card and the usable area's edges (so the shadow shows on every side). */
    const val EDGE_DP = 4f

    /** Key rows in the card are this share of their full-width height (the key-height setting still applies). */
    const val ROW_FACTOR = 0.85f

    const val CORNER_DP = 16f
    const val ELEVATION_DP = 8f

    const val HANDLE_ROW_DP = 36f
    const val PILL_W_DP = 36f
    const val PILL_H_DP = 4f
    const val BUTTON_DP = 32f
    const val BUTTON_TOUCH_DP = 48f

    /** One TalkBack move (Move up / down / left / right). */
    const val NUDGE_DP = 48f

    /** The card's width in a [screenWidthPx] wide window whose usable area (inside bars and cutouts) is [usableWidthPx] wide. */
    fun cardWidthPx(screenWidthPx: Int, usableWidthPx: Int, density: Float): Int {
        if (screenWidthPx <= 0) return 0
        val wanted = (screenWidthPx * WIDTH_SHARE).coerceIn(MIN_WIDTH_DP * density, MAX_WIDTH_DP * density)
        val cap = minOf(screenWidthPx - SCREEN_MARGIN_DP * density, usableWidthPx - 2 * EDGE_DP * density)
        return minOf(wanted, cap).roundToInt().coerceAtLeast(0)
    }

    /**
     * Where the card may go in a [width] x [height] window: inside the [safe] insets (left, top, right, bottom px: the system
     * bars, cutouts and the IME's own navigation strip), [EDGE_DP] clear of them.
     */
    fun bounds(width: Int, height: Int, safe: Rect, density: Float): Rect {
        val e = (EDGE_DP * density).roundToInt()
        return Rect(safe.left + e, safe.top + e, maxOf(safe.left + e, width - safe.right - e), maxOf(safe.top + e, height - safe.bottom - e))
    }

    /** The card's rectangle for a [cardW] x [cardH] card at [position] in [bounds]. */
    fun place(bounds: Rect, cardW: Int, cardH: Int, position: FloatingPosition): Rect {
        val freeX = bounds.width() - cardW
        val freeY = bounds.height() - cardH
        val left = if (freeX > 0) bounds.left + (position.x * freeX).roundToInt() else bounds.left + freeX / 2
        val top = if (freeY > 0) bounds.top + (position.y * freeY).roundToInt() else maxOf(0, bounds.bottom - cardH)
        return Rect(left, top, left + cardW, top + cardH)
    }

    /** [left], [top] moved into [bounds] for a [cardW] x [cardH] card (a drag past an edge stops at it). */
    fun clamp(bounds: Rect, cardW: Int, cardH: Int, left: Int, top: Int): Point {
        val freeX = bounds.width() - cardW
        val freeY = bounds.height() - cardH
        val x = if (freeX > 0) left.coerceIn(bounds.left, bounds.left + freeX) else bounds.left + freeX / 2
        val y = if (freeY > 0) top.coerceIn(bounds.top, bounds.top + freeY) else maxOf(0, bounds.bottom - cardH)
        return Point(x, y)
    }

    /** The [FloatingPosition] of a card whose top-left corner is at [left], [top] in [bounds] (the inverse of [place]). */
    fun positionOf(bounds: Rect, cardW: Int, cardH: Int, left: Int, top: Int): FloatingPosition {
        val freeX = bounds.width() - cardW
        val freeY = bounds.height() - cardH
        return FloatingPosition.of(
            if (freeX > 0) (left - bounds.left) / freeX.toFloat() else FloatingPosition.DEFAULT.x,
            if (freeY > 0) (top - bounds.top) / freeY.toFloat() else FloatingPosition.DEFAULT.y,
        )
    }

    /** The parts of a [width] x [height] handle row: the pill, the button's drawn circle and its touch target. */
    class Handle(val pill: Rect, val button: Rect, val buttonTouch: Rect)

    /** The handle row's parts; the button sits at the end ([rtl]: the left). */
    fun handle(width: Int, height: Int, density: Float, rtl: Boolean = false): Handle {
        val pw = (PILL_W_DP * density).roundToInt()
        val ph = (PILL_H_DP * density).roundToInt().coerceAtLeast(1)
        val pl = (width - pw) / 2
        val pt = (height - ph) / 2
        val touch = minOf((BUTTON_TOUCH_DP * density).roundToInt(), width)
        val b = minOf((BUTTON_DP * density).roundToInt(), height)
        val tl = if (rtl) 0 else width - touch
        val bl = tl + (touch - b) / 2
        val bt = (height - b) / 2
        return Handle(Rect(pl, pt, pl + pw, pt + ph), Rect(bl, bt, bl + b, bt + b), Rect(tl, 0, tl + touch, height))
    }
}

/**
 * The floating keyboard's handle row (U2.10), the last child of the card: a pill in the middle, the drag handle (the whole row
 * but the button takes the drag), and a round Full width button at the end. Drags are reported in screen pixels from where the
 * finger went down ([onDragStart], [onDrag], [onDragEnd]); the card moves under the finger, so the raw coordinates are used.
 *
 * TalkBack cannot drag: the row is one focusable node "Move keyboard" with four custom actions (Move up, down, left, right),
 * each a [FloatingGeometry.NUDGE_DP] step through [onNudge], which answers whether the card moved; the result is announced.
 * The Full width button is a named Button after it.
 */
class FloatingHandleRow(context: Context) : ViewGroup(context) {
    private val d = resources.displayMetrics.density

    val expandButton = KeyAreaView.RailButton(context, ToolIcon.MAXIMIZE, FloatingGeometry.BUTTON_DP).apply {
        contentDescription = context.getString(R.string.one_handed_full_width)
    }

    var onExpand: () -> Unit = {}
    var onDragStart: () -> Unit = {}

    /** The finger is [dx], [dy] px from where the drag started. */
    var onDrag: (dx: Int, dy: Int) -> Unit = { _, _ -> }
    var onDragEnd: () -> Unit = {}

    /** A TalkBack move by [dx], [dy] px; true when the card moved (false: it was already at that edge). */
    var onNudge: (dx: Int, dy: Int) -> Boolean = { _, _ -> false }

    var haptics: () -> Boolean = { true }

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            expandButton.theme = value
            invalidate()
        }

    /** Where the parts are now, in this view's coordinates. */
    var geometry: FloatingGeometry.Handle = FloatingGeometry.handle(0, 0, d)
        private set

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillRect = RectF()
    private var dragging = false
    private var downX = 0f
    private var downY = 0f

    init {
        setWillNotDraw(false)
        addView(expandButton)
        expandButton.theme = theme
        expandButton.setOnClickListener {
            if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onExpand()
        }
        contentDescription = context.getString(R.string.floating_move_keyboard)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
        val step = (FloatingGeometry.NUDGE_DP * d).roundToInt()
        for ((label, done, delta) in listOf(
            Triple(R.string.floating_move_up, R.string.floating_moved_up, 0 to -step),
            Triple(R.string.floating_move_down, R.string.floating_moved_down, 0 to step),
            Triple(R.string.floating_move_left, R.string.floating_moved_left, -step to 0),
            Triple(R.string.floating_move_right, R.string.floating_moved_right, step to 0),
        )) {
            ViewCompat.addAccessibilityAction(this, context.getString(label)) { _, _ ->
                val moved = onNudge(delta.first, delta.second)
                announceForAccessibility(context.getString(if (moved) done else R.string.floating_at_edge))
                true
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (FloatingGeometry.HANDLE_ROW_DP * d).roundToInt()
        geometry = FloatingGeometry.handle(w, h, d, layoutDirection == LAYOUT_DIRECTION_RTL)
        val t = geometry.buttonTouch
        expandButton.measure(MeasureSpec.makeMeasureSpec(t.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(t.height(), MeasureSpec.EXACTLY))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        geometry = FloatingGeometry.handle(r - l, b - t, d, layoutDirection == LAYOUT_DIRECTION_RTL)
        val touch = geometry.buttonTouch
        expandButton.layout(touch.left, touch.top, touch.right, touch.bottom)
    }

    /** The keyboard's background (the bottom stop of a gradient, continuing the keys above) and the pill. */
    override fun onDraw(canvas: Canvas) {
        paint.color = theme.bgBottom
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.color = theme.hintText
        pillRect.set(geometry.pill)
        val r = pillRect.height() / 2f
        canvas.drawRoundRect(pillRect, r, r, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                downX = event.rawX
                downY = event.rawY
                parent?.requestDisallowInterceptTouchEvent(true)
                onDragStart()
            }
            MotionEvent.ACTION_MOVE -> if (dragging) onDrag((event.rawX - downX).roundToInt(), (event.rawY - downY).roundToInt())
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                if (event.actionMasked == MotionEvent.ACTION_UP) onDrag((event.rawX - downX).roundToInt(), (event.rawY - downY).roundToInt())
                onDragEnd()
            }
        }
        return true
    }
}
