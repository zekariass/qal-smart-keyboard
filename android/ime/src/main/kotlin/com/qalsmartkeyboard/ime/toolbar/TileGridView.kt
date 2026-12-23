package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.CandidateStripView
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog

/**
 * One tile of a [TileGridView]: [key] identifies it (a [Tool], an AI tool), [label] is the short name under the icon,
 * [description] its TalkBack name; [locked] adds a small lock (and ", locked" for TalkBack).
 */
data class GridTile<K : Any>(
    val key: K,
    val icon: ToolIcon,
    val label: String,
    val locked: Boolean = false,
    val description: String = label,
    /** The tile's task holds a kept session (ADR 0052): a dot marks it and TalkBack says "in progress"; a tap resumes it. */
    val live: Boolean = false,
    /** U1.3: the plan does not include the tool: a gold crown on the tile, and "Pro" for TalkBack (the lock stays for other locks). */
    val pro: Boolean = false,
    /** U1.3: the tool is on the smart bar: a violet pin on the tile, and "on the bar" for TalkBack. */
    val pinned: Boolean = false,
    /** U1.3: the tile is drawn with the brand AI gradient and a white icon (the Write tile, as the bar's Write pill). */
    val gradient: Boolean = false,
)

/**
 * A grid panel in place of the key area (ADR 0035, ADR 0041): the tools panel and the AI tools grid. It takes the
 * keyboard's current height ([heightProvider], like the emoji panel) and shows labelled tiles, [COLUMNS] per row,
 * scrolling (with a fading edge) when they do not fit; an optional compact line above the tiles ([notice]) says why
 * something cannot run. Each tile is an icon of the keyboard's family ([ToolIcons]) on a rounded key-coloured square with a
 * short label under it (two lines at most). The bar above shows a back arrow and the title; the arrow and the system Back
 * return to the keys.
 *
 * Plain Views: every tile is one focusable Button for accessibility with its name. Colours: theme tokens only.
 */
open class TileGridView<K : Any>(context: Context) : FrameLayout(context) {
    /** The height to take: the key area's, so the keyboard does not change size. */
    var heightProvider: () -> Int = { 0 }

    /** The tiles to show (read on every [render]). */
    var gridTiles: () -> List<GridTile<K>> = { emptyList() }

    /** A tile was tapped. */
    var onGridTile: (K) -> Unit = {}

    /** Whether a tap gives haptic feedback (the keys' setting). */
    var haptics: () -> Boolean = { true }

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            render()
        }

    protected val d = resources.displayMetrics.density
    protected fun dp(v: Float) = (v * d).toInt()

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8f), dp(6f), dp(8f), dp(16f))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        // Tiles cut by the bottom edge fade out, so they read as "scroll for more".
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(24f))
        addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** The tiles shown by the last [render], in order (tests and accessibility checks). */
    var shownTiles: List<GridTile<K>> = emptyList()
        private set

    init {
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    /** A compact line above the tiles (a status and its action), or null. Rebuilt on every [render]. */
    protected open fun notice(): View? = null

    /**
     * An optional section header inserted above row [rowIndex] in the grid. [tiles] are the row's tiles.
     * Return null (the default) to insert nothing. Called on every [render].
     */
    protected open fun sectionBefore(rowIndex: Int, tiles: List<GridTile<K>>): View? = null

    /**
     * How the tiles pack into rows of at most [COLUMNS]. The default fills greedily; the AI grid overrides it to break
     * a row at every section boundary, so a section never shares another section's row.
     */
    protected open fun rowsOf(tiles: List<GridTile<K>>): List<List<GridTile<K>>> = tiles.chunked(columns)

    /** Tiles per row. */
    protected open val columns: Int get() = COLUMNS

    /** The icon square's size and a tile's minimum height, in dp. */
    protected open val tileSizeDp: Float get() = TILE_DP
    protected open val tileMinHeightDp: Float get() = 76f

    /** Rebuilds the grid from [gridTiles] and the theme. Called when the panel opens, the theme or the plan state changes. */
    open fun render() {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        // The scroll position survives a re-render (a late notice line, a plan-state refresh): tiles must never
        // move under the user's finger. Only the first render of a fresh panel starts at the top (see [resetScroll]).
        val keepY = scroll.scrollY
        content.removeAllViews()
        notice()?.let { content.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        shownTiles = gridTiles()
        rowsOf(shownTiles).forEachIndexed { i, rowTiles ->
            sectionBefore(i, rowTiles)?.let { content.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            rowTiles.forEach { row.addView(tile(it), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
            repeat(columns - rowTiles.size) { row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)) }
            content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        scroll.post { scroll.scrollTo(0, keepY) }
    }

    /** Back to the top: called when the panel opens, so a new visit never inherits the last one. */
    fun resetScroll() {
        scroll.scrollTo(0, 0)
    }

    /** The tile view of [key] in the current grid, or null. */
    fun tileView(key: K): View? = content.findViewWithTag(key)

    private fun tile(e: GridTile<K>): View {
        val t = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2f), dp(6f), dp(2f), dp(4f))
            minimumHeight = dp(tileMinHeightDp)
            tag = e.key
            isClickable = true
            isFocusable = true
            contentDescription = run {
                var text = when {
                    e.locked && !e.pro -> context.getString(R.string.tool_locked, e.description)
                    e.live -> context.getString(R.string.ai_tile_in_progress, e.description)
                    else -> e.description
                }
                if (e.pro) text = context.getString(R.string.tool_pro, text)
                if (e.pinned) text = context.getString(R.string.tool_on_bar, text)
                text
            }
            setOnClickListener {
                if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onGridTile(e.key)
            }
        }
        t.addView(IconTile(context, e.icon, e.locked && !e.pro, theme, e.live, e.pro, e.pinned, e.gradient), LinearLayout.LayoutParams(dp(tileSizeDp), dp(tileSizeDp)))
        t.addView(
            TextView(context).apply {
                text = e.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(theme.stripText) // on the keyboard background: the pair checked on every gradient stop
                gravity = Gravity.CENTER_HORIZONTAL
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(6f), 0, 0)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        asButton(t)
        return t
    }

    protected fun asButton(v: View) {
        ViewCompat.setAccessibilityDelegate(
            v,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            },
        )
    }

    /**
     * The tile's icon square: [icon] on the key fill (outlined in bordered themes), pressed = the pressed fill, a small
     * lock at the corner when [locked].
     */
    internal class IconTile(
        context: Context,
        private val icon: ToolIcon,
        private val locked: Boolean,
        private val theme: KeyboardTheme,
        private val live: Boolean = false,
        private val pro: Boolean = false,
        private val pinned: Boolean = false,
        private val gradient: Boolean = false,
    ) : View(context) {
        private val d = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private var down = false
        private var gradientShader: Shader? = null

        /** What the tile marks (tests). */
        internal val isGradient: Boolean get() = gradient
        internal val isPinned: Boolean get() = pinned
        internal val isPro: Boolean get() = pro

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            isDuplicateParentStateEnabled = true
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            val pressed = isPressed
            if (pressed != down) {
                down = pressed
                invalidate()
            }
        }

        override fun onTouchEvent(event: MotionEvent?): Boolean = false

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            // The Write tile's brand gradient (the bar's Write pill, diagonal): built here, never on the draw path.
            gradientShader = if (gradient) LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), CandidateStripView.WRITE_START, CandidateStripView.WRITE_END, Shader.TileMode.CLAMP) else null
        }

        override fun onDraw(canvas: Canvas) {
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            val radius = width * 0.3f
            if (gradient) {
                fill.shader = gradientShader
                fill.color = WHITE
                canvas.drawRoundRect(r, radius, radius, fill)
                fill.shader = null
                if (down) {
                    fill.color = PRESS_SHADE
                    canvas.drawRoundRect(r, radius, radius, fill)
                }
            } else {
                fill.color = if (down) theme.pressed else theme.key
                canvas.drawRoundRect(r, radius, radius, fill)
            }
            if (theme.hasBorder && !gradient) {
                stroke.color = theme.border
                stroke.strokeWidth = theme.borderWidthDp * d
                val hw = stroke.strokeWidth / 2
                canvas.drawRoundRect(hw, hw, width - hw, height - hw, radius, radius, stroke)
            }
            ToolIcons.draw(context, canvas, icon, width / 2f, height / 2f, ICON_DP * d, if (gradient) WHITE else theme.keyText, iconPaint)
            if (pinned) {
                // On the bar: a violet (accent) pin in a ring of the key fill, top right.
                val rad = 8f * d
                val cx = width - rad + 1f * d
                val cy = rad - 1f * d
                fill.color = theme.key
                canvas.drawCircle(cx, cy, rad + 1.5f * d, fill)
                fill.color = theme.accent
                canvas.drawCircle(cx, cy, rad, fill)
                ToolIcons.draw(context, canvas, ToolIcon.PIN, cx, cy, 10f * d, theme.onAccent, iconPaint, strokeScale = 1.3f)
            }
            if (pro) {
                // Pro: a gold disc with a dark crown, bottom right, where the lock sat.
                val rad = 8f * d
                val cx = width - rad + 1f * d
                val cy = height - rad + 1f * d
                fill.color = theme.key
                canvas.drawCircle(cx, cy, rad + 1.5f * d, fill)
                fill.color = GOLD
                canvas.drawCircle(cx, cy, rad, fill)
                ToolIcons.draw(context, canvas, ToolIcon.CROWN, cx, cy, 11f * d, GOLD_ON, iconPaint, strokeScale = 1.3f)
            }
            if (live) {
                // A kept session: an accent dot with a ring in the key fill, so it reads on any tile colour.
                val rad = 5f * d
                val cx = width - rad - 1f * d
                val cy = rad + 1f * d
                fill.color = theme.key
                canvas.drawCircle(cx, cy, rad + 2f * d, fill)
                fill.color = theme.accent
                canvas.drawCircle(cx, cy, rad, fill)
            }
            if (locked) {
                val b = 12f * d
                val bx = width - b * 0.9f
                val by = height - b * 0.9f
                fill.color = theme.special
                canvas.drawCircle(bx, by, b * 0.75f, fill)
                ToolIcons.draw(context, canvas, ToolIcon.LOCK, bx, by, b, theme.specialText, iconPaint, strokeScale = 1.4f)
            }
        }
    }

    companion object {
        const val COLUMNS = 4

        /** The gold of the Pro crown and the ink on it: a fixed brand marker, like the AI gradient, in every theme. */
        const val GOLD: Int = 0xFFF5B301.toInt()
        const val GOLD_ON: Int = 0xFF1A1A20.toInt()
        private const val WHITE: Int = 0xFFFFFFFF.toInt()
        private const val PRESS_SHADE: Int = 0x33000000
        const val TILE_DP = 48f
        const val ICON_DP = 24f
        private const val DEFAULT_HEIGHT_DP = 260f
    }
}
