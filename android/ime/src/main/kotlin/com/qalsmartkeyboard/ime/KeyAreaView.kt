package com.qalsmartkeyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIcons
import kotlin.math.min

/**
 * The key area of the keyboard column (U2.9): the [keys] and, in one-handed mode (Figma `20:1484`), the rail beside them with
 * its two round buttons, switch side and Full width. Full width: the keys fill it and the rail is gone. One-handed: the keys
 * are narrowed and docked to the chosen side ([OneHandedGeometry]); the keys lay themselves out in the width they get (same
 * row heights) and resolve their own touches in their own coordinates, so hit-testing, long-press popups and preview bubbles
 * (which convert through the window location) follow the shifted keys with no other change.
 *
 * The keyboard window and its insets do not change: the bar above stays full width and the rail fills the gap, so the app
 * keeps the same space and the touchable region still covers bar, keys and rail ([KeyboardImeService.onComputeInsets]).
 *
 * U5.5 split (a tablet held sideways): no rail; the keys take the whole width and draw two halves at the sides themselves
 * ([KeyboardSurface.split], [SplitKeyboard]), the middle being keyboard background that takes touches and types nothing.
 *
 * The panels that replace the keys (emoji, clipboard, AI, voice, tools, layout, passwords, translate, ...) are siblings of this
 * view in the column and take the full width: the service hides this whole view (keys and rail) while one shows.
 *
 * Children are placed by physical position: the side never flips with the layout direction (an Arabic layout docks where the
 * person put it). TalkBack goes through them in reading order, which is the child order kept here: bar, keys, rail with the
 * rail on the right; bar, rail, keys with it on the left. Each rail button is a Button node with a spoken name.
 */
class KeyAreaView(context: Context, val keys: KeyboardSurface) : ViewGroup(context) {
    private val d = resources.displayMetrics.density

    /** The rail's switch button ("Move keyboard to the left/right side") and its Full width button. */
    val switchButton = RailButton(context, ToolIcon.MOVE_X)
    val expandButton = RailButton(context, ToolIcon.MAXIMIZE).apply {
        contentDescription = context.getString(R.string.one_handed_full_width)
    }

    /** The switch button was tapped (the service moves the keys to the other side). */
    var onSwitchSide: () -> Unit = {}

    /** The Full width button was tapped. */
    var onExpand: () -> Unit = {}

    /** Whether a tap gives haptic feedback (the keys' setting). */
    var haptics: () -> Boolean = { true }

    /** The shape shown; a change lays the area out again. */
    var shape: KeyboardShape = KeyboardShape.DEFAULT
        set(value) {
            if (field == value) return
            val before = field
            field = value
            apply()
            if (before.oneHanded && value.oneHanded && before.side != value.side) {
                announceForAccessibility(context.getString(if (value.side == OneHandedSide.LEFT) R.string.one_handed_on_left else R.string.one_handed_on_right))
            }
        }

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            bgShader = null
            switchButton.theme = value
            expandButton.theme = value
            invalidate()
        }

    /** Where the parts are now, in this view's coordinates (tests and layout). */
    var geometry: OneHandedGeometry.Layout = OneHandedGeometry.layout(0, 0, shape, d)
        private set

    private val bgPaint = Paint()
    private var bgShader: LinearGradient? = null

    init {
        setWillNotDraw(false)
        switchButton.setOnClickListener {
            haptic()
            onSwitchSide()
        }
        expandButton.setOnClickListener {
            haptic()
            onExpand()
        }
        switchButton.theme = theme
        expandButton.theme = theme
        apply()
    }

    private fun haptic() {
        if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** Puts the children in reading order for the side, shows or hides the rail, and names the switch button. */
    private fun apply() {
        // The keys docked right leave the rail on the left: it comes first.
        val railFirst = shape.oneHanded && shape.side == OneHandedSide.RIGHT
        if (keys.parent == null) addView(keys)
        val order = if (railFirst) listOf(switchButton, expandButton, keys) else listOf(keys, switchButton, expandButton)
        if ((0 until childCount).map { getChildAt(it) } != order) {
            // Only the rail buttons move: the keys stay attached (a detach would drop their touch and popup state).
            removeView(switchButton)
            removeView(expandButton)
            val at = if (railFirst) 0 else 1
            addView(switchButton, at)
            addView(expandButton, at + 1)
        }
        // U5.5: split halves (a tablet held sideways; the shape is already resolved) and the tablet's side margins at full
        // width and split, where the keys span the screen.
        keys.split = shape.isSplit
        keys.tabletMargins = shape.mode == KeyboardMode.FULL || shape.isSplit
        val rail = if (shape.oneHanded) View.VISIBLE else View.GONE
        switchButton.visibility = rail
        expandButton.visibility = rail
        switchButton.contentDescription = context.getString(
            if (shape.side == OneHandedSide.RIGHT) R.string.one_handed_move_left else R.string.one_handed_move_right,
        )
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // The keys' own height first (row heights do not depend on the width), then the parts.
        val probe = OneHandedGeometry.layout(w, 0, shape, d)
        keys.measure(MeasureSpec.makeMeasureSpec(probe.keys.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = keys.measuredHeight
        geometry = OneHandedGeometry.layout(w, h, shape, d)
        if (shape.oneHanded) {
            for ((b, r) in listOf(switchButton to geometry.switchButton, expandButton to geometry.expandButton)) {
                val t = touchRect(r)
                b.measure(MeasureSpec.makeMeasureSpec(t.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(t.height(), MeasureSpec.EXACTLY))
            }
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        geometry = OneHandedGeometry.layout(w, h, shape, d)
        val k = geometry.keys
        if (keys.measuredWidth != k.width()) {
            keys.measure(MeasureSpec.makeMeasureSpec(k.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
        keys.layout(k.left, k.top, k.right, k.bottom)
        if (shape.oneHanded) {
            touchRect(geometry.switchButton).let { switchButton.layout(it.left, it.top, it.right, it.bottom) }
            touchRect(geometry.expandButton).let { expandButton.layout(it.left, it.top, it.right, it.bottom) }
        }
    }

    /** A button's touch target: its drawn circle grown to at least 48 dp, kept inside the rail. */
    private fun touchRect(circle: Rect): Rect {
        val grow = ((MIN_TOUCH_DP - OneHandedGeometry.BUTTON_DP) * d / 2f).toInt().coerceAtLeast(0)
        val rail = geometry.rail
        return Rect(
            maxOf(circle.left - grow, rail.left), circle.top - grow,
            min(circle.right + grow, rail.right), circle.bottom + grow,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bgShader = null
    }

    /** The rail's background: the keyboard's own (the keys draw theirs under themselves the same way). */
    override fun onDraw(canvas: Canvas) {
        if (!shape.oneHanded) return
        val rail = geometry.rail
        if (!theme.isGradient) {
            bgPaint.shader = null
            bgPaint.color = theme.bgTop
        } else {
            val s = bgShader ?: LinearGradient(0f, 0f, 0f, height.toFloat(), theme.bgTop, theme.bgBottom, Shader.TileMode.CLAMP).also { bgShader = it }
            bgPaint.shader = s
        }
        canvas.drawRect(rail.left.toFloat(), 0f, rail.right.toFloat(), height.toFloat(), bgPaint)
    }

    /**
     * One round rail button: a [circleDp] circle ([OneHandedGeometry.BUTTON_DP] on the rail; the floating handle row's is
     * smaller) in the key colour (the pressed colour while held), the icon in the key text colour, centred in its (larger)
     * touch target. A Button for TalkBack.
     */
    class RailButton(context: Context, val icon: ToolIcon, private val circleDp: Float = OneHandedGeometry.BUTTON_DP) : View(context) {
        private val d = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        var theme: KeyboardTheme? = null
            set(value) {
                field = value
                invalidate()
            }

        init {
            isClickable = true
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val t = theme ?: return
            val cx = width / 2f
            val cy = height / 2f
            val r = min(circleDp * d, min(width, height).toFloat()) / 2f
            fill.style = Paint.Style.FILL
            fill.color = if (isPressed) t.pressed else t.key
            canvas.drawCircle(cx, cy, r, fill)
            if (t.hasBorder) {
                fill.style = Paint.Style.STROKE
                fill.strokeWidth = t.borderWidthDp * d
                fill.color = t.border
                canvas.drawCircle(cx, cy, r - fill.strokeWidth / 2f, fill)
            }
            ToolIcons.draw(context, canvas, icon, cx, cy, min(ICON_DP, circleDp * ICON_SHARE) * d, t.keyText, iconPaint)
        }

        private companion object {
            const val ICON_DP = 20f

            /** A smaller circle draws the icon at half its diameter at most (16 dp in the floating handle row's 32 dp). */
            const val ICON_SHARE = 0.5f
        }
    }

    private companion object {
        const val MIN_TOUCH_DP = 48f
    }
}
