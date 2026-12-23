package com.qalsmartkeyboard.ime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeBackgrounds
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIcons
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Custom-View key surface (ADR 0003): draws the keys on one Canvas and resolves touches itself.
 * Long-press popups (Fidel orders, Ethiopic numerals and punctuation, the language picker) are
 * drawn by a [PopupOverlay] that covers the whole input view, including a transparent headroom above
 * the strip (a PopupWindow would be clipped to the IME window); the surface keeps the pointer and does
 * the hit-testing, so a slide-and-release picks an item. Keys with a popup or a long-press action act on release; other
 * keys act on press. A pressed character key shows a preview bubble in the same overlay
 * ([KeyPreview]); it is off in password fields, so what is typed there is never echoed by us.
 *
 * Accessibility: every key is a virtual view ([KeyNodes], `ExploreByTouchHelper`) with its spoken
 * name and the Button role; an accessibility click types the key like a tap, and keys with a
 * long-press action (the globe, the comma) offer it as a long click. Long-press popups (Fidel forms, Ethiopic
 * punctuation and numerals) are touch-only.
 */
class KeyboardSurface(context: Context) : View(context) {
    var controller: KeyboardController? = null

    /** Draws the open popup above everything (set by the service). */
    var overlay: PopupOverlay? = null

    /** A placed key; [half] is its half of the split keyboard (null at full width). */
    private class Placed(val key: Key, val rect: RectF, val half: SplitHalf? = null)

    private var placed: List<Placed> = emptyList()
    private val pressed = HashMap<Int, Placed>() // pointer id -> key
    private val d = resources.displayMetrics.density

    /** Space between keys in a row, and between rows (mainstream proportions: rows breathe more). */
    private val gap = KeyboardMetrics.KEY_GAP_DP * d
    private val rowGap = KeyboardMetrics.ROW_GAP_DP * d

    /** Outer margin of the key area. */
    private val edge = 3f * d
    /** The colours and shapes to draw with. Set by the service when the chosen theme changes; the next draw uses it. */
    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            bgShader = null
            borderPaint.strokeWidth = value.borderWidthDp * d
            vowelFill = vowelTint(value)
            loadPhoto(value.backgroundImageId)
            invalidate()
        }

    /** The custom theme's photo (already cropped and dimmed by the editor), once decoded; until then the colors show. */
    private var photo: Bitmap? = null
    private val photoSrc = Rect()
    private val photoDst = RectF()

    private fun loadPhoto(id: Int) {
        photo = ThemeBackgrounds.cachedBitmap(id)
        if (id == 0 || photo != null) return
        ThemeBackgrounds.load(context, id) { bitmap ->
            if (theme.backgroundImageId == id) {
                photo = bitmap
                invalidate()
            }
        }
    }

    /** The Fidel vowel-order row's fill: a light accent tint on the plain key colour, so ሀ ሁ ሂ … read as their own row. */
    private var vowelFill = vowelTint(theme)

    private fun vowelTint(t: KeyboardTheme) = ColorUtils.blendARGB(t.key, t.accent, VOWEL_TINT)

    private val dark get() = !theme.isLight
    private val bg get() = theme.bgTop
    private val keyColor get() = theme.key
    private val specialColor get() = theme.special
    private val pressedColor get() = theme.pressed
    private val accent get() = theme.accent
    private val onAccent get() = theme.onAccent
    private val textColor get() = theme.keyText
    private val specialText get() = theme.specialText
    private val dimColor get() = theme.hintText

    private var bgShader: LinearGradient? = null
    private val bgPaint = Paint()
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** The keyboard background; the service also paints it under the navigation-bar and cutout padding. */
    val backgroundFill: Int get() = bg

    /** The keys use the dark palette: the service sets the navigation-bar icon appearance from it. */
    val isDark: Boolean get() = dark

    private val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2f

    private var repeating: Key? = null
    private var repeatPointer = -1
    private val repeat = object : Runnable {
        override fun run() {
            val k = repeating ?: return
            controller?.let { announceDeleted(it, k); it.onKey(k) }
            postDelayed(this, 50)
        }
    }

    // Long-press state of the (single) pointer that can open a popup.
    private var lpPointer = -1
    private var lpKey: Placed? = null
    private var lpDownX = 0f
    private var lpDownY = 0f
    private var lpFired = false
    private val longPress = Runnable { fireLongPress() }

    private var popupOpen = false
    private var popupRect = RectF()
    private var popupItems: List<PopupItem> = emptyList()
    private var popupCols = 1
    private var popupCellW = 0f
    private var popupCellH = 0f
    private var popupSel = -1
    private var popupPanel: PopupGeometry.Panel? = null

    private var announcedMode: String? = null

    /**
     * U2.10: the share of the usual row height the rows take (1 at full width and one-handed; the floating card's rows are
     * shorter, [FloatingGeometry.ROW_FACTOR]). Never below [KeyboardMetrics.MIN_ROW_DP]. A change lays the keys out again.
     */
    var heightFactor: Float = 1f
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            requestLayout()
            invalidate()
        }

    /**
     * U5.5: the letters split into two halves at the sides ([SplitKeyboard]); set from the shape in force (a tablet held
     * sideways). The dial pad of number fields stays whole. A change lays the keys out again.
     */
    var split: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            dismissPopup()
            placed = emptyList()
            keyNodes.invalidateRoot()
            requestLayout()
            invalidate()
        }

    /**
     * U5.5: whether the keys keep a tablet's side margins ([KeyboardMetrics.TABLET_PORTRAIT_SIDE_DP] / landscape) on a tablet:
     * at full width and split, where the keyboard spans the screen. One-handed and floating keep the narrow edge.
     */
    var tabletMargins: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            invalidate()
        }

    /** The split layout in force (null at full width or before the first placement); its bands decide which half a touch is in. */
    private var splitLayout: SplitKeyboard.Layout? = null

    /** Whether the current page is drawn split. */
    private val splitActive: Boolean get() = split && controller?.layout?.page != Page.NUMBER

    /** A tablet (smallest width at least 600 dp), from the current configuration. */
    private val tablet: Boolean
        get() = with(resources.configuration) { KeyboardMetrics.isTablet(smallestScreenWidthDp, screenWidthDp, screenHeightDp) }

    /** The horizontal outer margin of the key area: a key's slot starts here (its drawn edge half a key gap further in). */
    private val sideEdge: Float
        get() {
            if (!tablet || !tabletMargins) return edge
            val landscape = with(resources.configuration) { screenWidthDp > screenHeightDp }
            val side = if (landscape) KeyboardMetrics.TABLET_LANDSCAPE_SIDE_DP else KeyboardMetrics.TABLET_PORTRAIT_SIDE_DP
            return side * d - gap / 2
        }

    /** A phone held sideways ([KeyboardMetrics.isShortLandscape]), read from the current configuration (never cached: the view survives a rotation). */
    private val phoneLandscape: Boolean
        get() = with(resources.configuration) { KeyboardMetrics.isShortLandscape(screenWidthDp, screenHeightDp) }

    /** The keyboard's width in portrait on this phone, px. */
    private fun portraitWidthPx(): Float = with(resources.configuration) {
        KeyRowWidths.portraitWidthDp(smallestScreenWidthDp, screenWidthDp, screenHeightDp) * d
    }

    /** Label and hint sizes on 38 dp keys: a little smaller, so a Ge'ez glyph and its corner hint keep clear of the key's edges. */
    private val labelScale: Float
        get() = if (phoneLandscape) LANDSCAPE_LABEL_SCALE else 1f

    /** Row height in px: the layout's (key-height setting included), fitted to orientation and screen, times [heightFactor]. */
    private val rowHeight: Float
        get() {
            val c = controller
            val layout = c?.layout
            val cfg = resources.configuration
            val dp = KeyboardMetrics.rowHeightDp(
                layout?.rowHeightDp ?: KeyboardMetrics.ROW_DP, c?.prefs?.keyHeightScale ?: 1f, layout?.rows?.size ?: 5,
                cfg.screenWidthDp, cfg.screenHeightDp, cfg.smallestScreenWidthDp,
            )
            return (if (heightFactor == 1f) dp else maxOf(dp * heightFactor, KeyboardMetrics.MIN_ROW_DP)) * d
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val rows = controller?.layout?.rows?.size ?: 5
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            (rows * rowHeight + edge * 2).toInt(),
        )
    }

    /** The height this surface takes for the current layout: the emoji panel (which replaces it) takes the same. */
    fun preferredHeightPx(): Int = ((controller?.layout?.rows?.size ?: 5) * rowHeight + edge * 2).toInt()

    // What the last full layout pass saw; a change confined to the Fidel composition state takes the cheap path.
    private var seenLayout: KeyboardLayout? = null
    private var seenShift = ShiftState.OFF
    private var seenPage = Page.LETTERS
    private var seenEnter: EnterLabel? = null
    private var seenSpoken: String? = null
    private var seenSeries: String? = null
    private val dirty = Rect()

    /**
     * Called when the page, shift state, language/layout or field profile changed. When only the pending
     * Fidel consonant changed (the vowel-order row's family, the selected-consonant highlight) the key
     * placement and accessibility tree stay and only the affected keys are redrawn and re-announced.
     */
    fun onLayoutChanged() {
        val c = controller
        if (c != null && placed.isNotEmpty() && c.layout === seenLayout && c.shift == seenShift && c.page == seenPage &&
            c.profile.enterLabel == seenEnter && c.modeDescription == seenSpoken
        ) {
            if (c.pendingSeries != seenSeries) refreshFidelKeys(seenSeries, c.pendingSeries)
            seenSeries = c.pendingSeries
            return
        }
        if (c != null) {
            seenLayout = c.layout
            seenShift = c.shift
            seenPage = c.page
            seenEnter = c.profile.enterLabel
            seenSpoken = c.modeDescription
            seenSeries = c.pendingSeries
        }
        dismissPopup()
        placed = emptyList()
        keyNodes.invalidateRoot()
        controller?.let { c ->
            val spoken = c.modeDescription
            contentDescription = context.getString(R.string.kb_keyboard_description, spoken)
            if (announcedMode != null && announcedMode != spoken) announceForAccessibility(spoken)
            announcedMode = spoken
        }
        requestLayout()
        invalidate()
    }

    /** Redraws the vowel-order row and the old and new selected consonant keys only, and tells TalkBack their text changed. */
    private fun refreshFidelKeys(old: String?, new: String?) {
        var any = false
        placed.forEachIndexed { i, p ->
            val k = p.key
            val affected = k.kind == KeyKind.FIDEL_VOWEL ||
                (k.kind == KeyKind.FIDEL_CONSONANT && (k.text == old || k.text == new))
            if (!affected) return@forEachIndexed
            val r = p.rect
            if (!any) dirty.set(r.left.toInt(), r.top.toInt(), ceil(r.right).toInt(), ceil(r.bottom).toInt())
            else dirty.union(r.left.toInt(), r.top.toInt(), ceil(r.right).toInt(), ceil(r.bottom).toInt())
            any = true
            keyNodes.invalidateVirtualView(i, AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION)
        }
        if (any) invalidate(dirty.left, dirty.top, dirty.right + 1, dirty.bottom + (theme.shadowDyDp * d).toInt() + 1)
    }

    private fun place() {
        val layout = controller?.layout ?: return
        val out = ArrayList<Placed>()
        val rh = (height - edge * 2) / layout.rows.size
        val side = sideEdge
        if (splitActive) {
            // U5.5: two halves at the sides, one key unit for both, the middle empty.
            val margin = side + gap / 2
            val half = SplitKeyboard.halfWidthDp(width / d, margin / d) * d
            val split = SplitKeyboard.layout(layout.rows, width.toFloat(), margin, gap, half)
            for (slot in split.slots) {
                val top = edge + slot.row * rh
                out += Placed(slot.key, RectF(slot.left + gap / 2, top + rowGap / 2, slot.right - gap / 2, top + rh - rowGap / 2), slot.half)
            }
            splitLayout = split
            placed = out
            return
        }
        splitLayout = null
        val rowWidth = width - side * 2
        // U5.4: a phone held sideways keeps the function keys at their portrait width; the letters take the rest.
        val portraitRowWidth = if (phoneLandscape) portraitWidthPx() - edge * 2 else 0f
        layout.rows.forEachIndexed { r, row ->
            val widths = KeyRowWidths.widths(row, rowWidth, portraitRowWidth)
            var x = side
            val top = edge + r * rh
            row.forEachIndexed { i, k ->
                val w = widths[i]
                out += Placed(k, RectF(x + gap / 2, top + rowGap / 2, x + w - gap / 2, top + rh - rowGap / 2))
                x += w
            }
        }
        placed = out
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        placed = emptyList()
        splitLayout = null
        bgShader = null
        keyNodes.invalidateRoot()
    }

    private fun fitText(label: String, maxWidth: Float, size: Float) {
        text.textSize = size
        val w = text.measureText(label)
        if (w > maxWidth) text.textSize = size * maxWidth / w
    }

    private fun drawBackground(canvas: Canvas) {
        val picture = photo
        if (picture != null && theme.backgroundImageId != 0) {
            // Center-crop the picture to the surface: its aspect was chosen for a phone keyboard, other shapes trim the edges.
            val scale = maxOf(width.toFloat() / picture.width, height.toFloat() / picture.height)
            val sw = (width / scale).toInt().coerceAtMost(picture.width)
            val sh = (height / scale).toInt().coerceAtMost(picture.height)
            val sx = (picture.width - sw) / 2
            val sy = (picture.height - sh) / 2
            photoSrc.set(sx, sy, sx + sw, sy + sh)
            photoDst.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(picture, photoSrc, photoDst, null)
            return
        }
        if (!theme.isGradient) {
            canvas.drawColor(bg)
            return
        }
        // The gradient shader is built once per theme and size, never per frame.
        var shader = bgShader
        if (shader == null) {
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), theme.bgTop, theme.bgBottom, Shader.TileMode.CLAMP)
            bgShader = shader
            bgPaint.shader = shader
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
    }

    override fun onDraw(canvas: Canvas) {
        drawBackground(canvas)
        if (placed.isEmpty()) place()
        val c = controller ?: return
        val down = pressed.values.toSet()
        for (p in placed) {
            val key = p.key
            if (key.isSpacer) continue
            val face = if (key.kind == KeyKind.FIDEL_VOWEL) c.orderFace(key) else null
            val dead = face != null && !face.active
            val selected = c.isSelectedConsonant(key)
            fill.color = when {
                p in down -> pressedColor
                selected -> accent
                key.kind == KeyKind.ENTER -> accent
                key.kind == KeyKind.FIDEL_VOWEL -> vowelFill
                key.kind == KeyKind.CHAR || key.kind == KeyKind.SPACE || key.kind == KeyKind.FIDEL_CONSONANT -> keyColor
                key.kind == KeyKind.SHIFT && c.shift != ShiftState.OFF -> pressedColor
                key.kind == KeyKind.NUMERAL_TOGGLE && c.numeralsFlipped -> pressedColor
                else -> specialColor
            }
            val r = p.rect
            val radius = theme.cornerRadiusDp * d
            if (theme.hasShadow) {
                val keyFill = fill.color
                fill.color = theme.shadow
                val dy = theme.shadowDyDp * d
                canvas.drawRoundRect(r.left, r.top + dy, r.right, r.bottom + dy, radius, radius, fill)
                fill.color = keyFill
            }
            canvas.drawRoundRect(r, radius, radius, fill)
            if (theme.hasBorder) {
                val hw = borderPaint.strokeWidth / 2f
                borderPaint.color = theme.border
                canvas.drawRoundRect(r.left + hw, r.top + hw, r.right - hw, r.bottom - hw, radius, radius, borderPaint)
            }
            // Function keys draw icons of the keyboard's one outline family (ADR 0035), Gboard-like: globe, emoji, shift
            // (outline / filled / filled with a bar for caps lock), delete and the Enter action.
            val keyIcon = when (key.kind) {
                KeyKind.GLOBE -> ToolIcon.LANGUAGES
                KeyKind.EMOJI -> ToolIcon.EMOJI
                KeyKind.BACKSPACE -> ToolIcon.BACKSPACE
                KeyKind.SHIFT -> when (c.shift) {
                    ShiftState.OFF -> ToolIcon.SHIFT
                    ShiftState.ONCE -> ToolIcon.SHIFT_ON
                    ShiftState.LOCKED -> ToolIcon.SHIFT_LOCKED
                }
                KeyKind.ENTER -> enterIcon(c.profile.enterLabel)
                else -> null
            }
            if (keyIcon != null) {
                val size = min(min(p.rect.width(), p.rect.height()) * 0.5f, KEY_ICON_DP * d)
                val color = if (key.kind == KeyKind.ENTER) onAccent else specialText
                if (key.kind == KeyKind.GLOBE && key.label.isNotEmpty()) {
                    // The bare globe read as "internet": the language's tag under the icon says what it switches.
                    ToolIcons.draw(context, canvas, keyIcon, p.rect.centerX(), p.rect.centerY() - 4.5f * d, size * 0.85f, color, icon)
                    fitText(key.label, p.rect.width() - 4f * d, 10f * d)
                    text.color = color
                    canvas.drawText(key.label, p.rect.centerX(), p.rect.bottom - 4f * d, text)
                } else {
                    ToolIcons.draw(context, canvas, keyIcon, p.rect.centerX(), p.rect.centerY(), size, color, icon)
                }
                continue
            }
            val label = when (key.kind) {
                KeyKind.SPACE -> key.label.trim()
                KeyKind.CHAR -> if (key.isLetter && c.shift != ShiftState.OFF) key.label.uppercase() else key.label
                KeyKind.FIDEL_VOWEL -> face?.label ?: key.label
                else -> key.label
            }
            text.color = when {
                selected -> onAccent
                key.kind == KeyKind.ENTER -> onAccent
                key.kind == KeyKind.SPACE || dead -> dimColor
                key.kind == KeyKind.CHAR || key.kind == KeyKind.FIDEL_CONSONANT || key.kind == KeyKind.FIDEL_VOWEL -> textColor
                else -> specialText
            }
            val base = when {
                key.kind == KeyKind.SPACE -> 13f
                label.length > 2 -> 15f
                else -> 21f
            } * d * labelScale
            fitText(label, p.rect.width() - 4f * d, base)
            canvas.drawText(label, p.rect.centerX(), p.rect.centerY() - (text.descent() + text.ascent()) / 2, text)
            // Secondary label: the first alternative, or (phonetic letters) the native character
            // for the current shift state. Read from the layout model only: no engine call here.
            val hint = if (key.shiftHint != null && c.shift != ShiftState.OFF) key.shiftHint else key.hint
            if (hint.isNotEmpty()) {
                hintPaint.color = dimColor
                hintPaint.textSize = 11f * d * labelScale
                canvas.drawText(hint, p.rect.right - 4f * d, p.rect.top + 12f * d * labelScale, hintPaint)
            }
        }
    }

    private fun enterText(l: EnterLabel) = enterLabelText(context, l)

    /**
     * The key under the point; taps in the gaps land on the nearest key within one row height. Split (U5.5): the touch's
     * half ([SplitKeyboard.halfAt]) decides, and inside it the nearest key of that half, however far (no dead zones); the
     * central gap is no key.
     */
    private fun hit(x: Float, y: Float): Placed? {
        if (placed.isEmpty()) place()
        splitLayout?.let { layout ->
            val half = SplitKeyboard.halfAt(layout, x) ?: return null
            return placed.filter { it.half == half && !it.key.isSpacer }.minByOrNull { distanceSq(it.rect, x, y) }
        }
        placed.firstOrNull { !it.key.isSpacer && it.rect.contains(x, y) }?.let { return it }
        // The nearest key by centre, if the touch is within one row height of its edge (U5.5: of its edge, not its centre,
        // so the gap between two wide keys, such as a tablet's dial pad, is not a dead zone).
        val limit = rowHeight * rowHeight
        return placed.filter { !it.key.isSpacer }
            .minByOrNull { sq(x - it.rect.centerX()) + sq(y - it.rect.centerY()) }
            ?.takeIf { distanceSq(it.rect, x, y) < limit }
    }

    private fun sq(v: Float) = v * v

    /** The squared distance from the point to [r] (0 inside it). */
    private fun distanceSq(r: RectF, x: Float, y: Float): Float {
        val dx = if (x < r.left) r.left - x else if (x > r.right) x - r.right else 0f
        val dy = if (y < r.top) r.top - y else if (y > r.bottom) y - r.bottom else 0f
        return dx * dx + dy * dy
    }

    /** U5.5: the key a touch at ([x], [y]) would press, or null (the split keyboard's central gap), for hit tests. */
    internal fun keyAt(x: Float, y: Float): Key? = hit(x, y)?.key

    /** U5.5: every placed key with its half (null at full width), for split tests. */
    internal fun placedHalves(): List<Pair<Key, SplitHalf?>> {
        if (placed.isEmpty()) place()
        return placed.map { it.key to it.half }
    }

    /** Where the first key matching [which] is drawn (surface coordinates), for touch tests; null if none. */
    internal fun keyBounds(which: (Key) -> Boolean): RectF? {
        if (placed.isEmpty()) place()
        return placed.firstOrNull { which(it.key) }?.rect?.let(::RectF)
    }

    /** Every placed key with its rectangle (surface coordinates), for geometry tests. */
    internal fun placedKeys(): List<Pair<Key, RectF>> {
        if (placed.isEmpty()) place()
        return placed.map { it.key to RectF(it.rect) }
    }

    // ------------------------------------------------------------------ long-press popup

    private fun fireLongPress() {
        val p = lpKey ?: return
        val c = controller ?: return
        if (pressed[lpPointer] != p) return
        lpFired = true
        if (c.prefs.hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        hidePreview()
        if (p.key.popup.isNotEmpty()) showPopup(p) else if (p.key.longAction != null) c.onLongPress(p.key)
    }

    private fun showPopup(p: Placed) {
        val items = p.key.popup
        text.textSize = 20f * d
        val widest = items.maxOf { text.measureText(it.label) }
        // Kept below the overlay's top: the window's top edge when the floating card is near it (U2.10).
        val panel = PopupGeometry.panel(
            items.size, p.key.popupColumns, widest, p.rect.left, p.rect.right, p.rect.top, width.toFloat(), d,
        ).keptBelow(overlayTopInSurface())
        popupPanel = panel
        popupRect = RectF(panel.left, panel.top, panel.right, panel.bottom)
        popupItems = items
        popupCols = panel.cols
        popupCellW = panel.cellW
        popupCellH = panel.cellH
        popupSel = defaultSelection(p.key)
        popupOpen = true
        pushPopup()
    }

    /** The overlay's top edge in this surface's coordinates (no overlay: no limit). */
    private fun overlayTopInSurface(): Float {
        val o = overlay ?: return Float.NEGATIVE_INFINITY
        if (!isAttachedToWindow || !o.isAttachedToWindow) return Float.NEGATIVE_INFINITY
        val s = IntArray(2)
        val ov = IntArray(2)
        getLocationInWindow(s)
        o.getLocationInWindow(ov)
        return (ov[1] - s[1]).toFloat()
    }

    private fun defaultSelection(key: Key): Int = if (key.popupDefault in key.popup.indices) key.popupDefault else -1

    /** Hands the popup state to the overlay, converting from surface to overlay coordinates. */
    private fun pushPopup() {
        val o = overlay ?: return
        val sl = IntArray(2)
        val ol = IntArray(2)
        getLocationInWindow(sl)
        o.getLocationInWindow(ol)
        o.show(popupItems, popupCols, popupCellW, popupCellH, popupRect.left + sl[0] - ol[0], popupRect.top + sl[1] - ol[1], popupSel, popupPanel?.pad ?: 0f)
    }

    private fun popupIndexAt(x: Float, y: Float): Int = popupPanel?.indexAt(x, y, popupItems.size) ?: -1

    // ------------------------------------------------------------------ key press preview

    private var previewPointer = -1
    private val sl = IntArray(2)
    private val ol = IntArray(2)

    /**
     * Shows the preview bubble of [p] (its exact output) in the overlay, above the key, clamped into the
     * overlay's width; the overlay also covers the headroom above the bar, so the top row's bubble is not
     * clipped by the IME window. Must run before the key is handled (shift or the Fidel family may change).
     */
    private fun showPreview(id: Int, p: Placed, c: KeyboardController) {
        val o = overlay ?: return
        if (!c.keyPreviewsActive || o.width == 0) return
        val face = if (p.key.kind == KeyKind.FIDEL_VOWEL) c.orderFace(p.key) else null
        val label = KeyPreview.textFor(p.key, c.shift, c.page, face) ?: return
        getLocationInWindow(sl)
        o.getLocationInWindow(ol)
        val dx = (sl[0] - ol[0]).toFloat()
        val dy = (sl[1] - ol[1]).toFloat()
        val w = KeyPreview.width(p.rect.width(), PREVIEW_MIN_W_DP * d)
        val h = PREVIEW_H_DP * d
        val at = KeyPreview.place(p.rect.left + dx, p.rect.right + dx, p.rect.top + dy, w, h, PREVIEW_GAP_DP * d, o.width.toFloat(), 0f)
        previewPointer = id
        o.showPreview(label, at.left, at.top, w, h)
    }

    private fun hidePreview() {
        previewPointer = -1
        overlay?.hidePreview()
    }

    private fun dismissPopup() {
        popupOpen = false
        overlay?.hide()
        popupSel = -1
        popupItems = emptyList()
        popupPanel = null
    }

    // ------------------------------------------------------------------ touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = controller ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val p = hit(e.getX(i), e.getY(i)) ?: return true
                // Fast typing rolls over: the next key goes down before the previous one is released. A key that acts on
                // release and is still waiting (no popup yet) is typed now, before the new key, so that neither the
                // order nor the character is lost (the long-press state below holds a single pointer).
                typePendingTap(c)
                pressed[id] = p
                if (c.prefs.hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                showPreview(id, p, c)
                if (p.key.actsOnRelease) {
                    // A new press while a popup is open cancels it.
                    if (popupOpen) dismissPopup()
                    lpPointer = id
                    lpKey = p
                    lpDownX = e.getX(i)
                    lpDownY = e.getY(i)
                    lpFired = false
                    removeCallbacks(longPress)
                    postDelayed(longPress, longPressMs)
                } else {
                    announceDeleted(c, p.key)
                    c.onKey(p.key)
                    if (p.key.kind == KeyKind.BACKSPACE) {
                        repeating = p.key
                        repeatPointer = id
                        postDelayed(repeat, 400)
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(lpPointer)
                if (i >= 0) {
                    val x = e.getX(i)
                    val y = e.getY(i)
                    if (popupOpen) {
                        var sel = popupIndexAt(x, y)
                        // A finger still resting on the key keeps its preselected item.
                        val held = lpKey
                        if (sel < 0 && held != null && held.rect.contains(x, y)) sel = defaultSelection(held.key)
                        if (sel != popupSel) {
                            popupSel = sel
                            pushPopup()
                        }
                    } else if (!lpFired && (sq(x - lpDownX) + sq(y - lpDownY)) > slop * slop) {
                        // Slid away before the long-press: neither a tap nor a popup.
                        removeCallbacks(longPress)
                        lpKey = null
                        if (previewPointer == lpPointer) hidePreview() // no key will be typed
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                val key = pressed.remove(id)
                if (id == previewPointer) hidePreview()
                if (id == repeatPointer) stopRepeat()
                if (id == lpPointer) {
                    removeCallbacks(longPress)
                    val sel = popupSel
                    val items = popupItems
                    val hadPopup = popupOpen
                    val k = lpKey
                    val fired = lpFired
                    dismissPopup()
                    lpPointer = -1
                    lpKey = null
                    if (hadPopup) {
                        if (sel in items.indices) c.onPopupSelected(items[sel])
                    } else if (k != null && !fired) {
                        c.onKey(k.key) // a plain tap on a key that acts on release
                    }
                } else if (key == null) {
                    // pointer that never hit a key
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed.clear()
                hidePreview()
                stopRepeat()
                removeCallbacks(longPress)
                dismissPopup()
                lpPointer = -1
                lpKey = null
                invalidate()
            }
        }
        return true
    }

    /**
     * Types the act-on-release key whose finger is still down, if it has not opened its popup or fired its long-press:
     * a new press means the user has moved on, as on mainstream keyboards. Its later release then does nothing.
     */
    private fun typePendingTap(c: KeyboardController) {
        val k = lpKey ?: return
        if (lpPointer < 0 || lpFired || popupOpen) return
        removeCallbacks(longPress)
        lpPointer = -1
        lpKey = null
        c.onKey(k.key)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) hidePreview()
    }

    private fun stopRepeat() {
        removeCallbacks(repeat)
        repeating = null
        repeatPointer = -1
    }

    private companion object {
        /** Function-key icons (shift, delete, Enter, globe, emoji): half the key's short side, at most this (dp). */
        const val KEY_ICON_DP = 24f

        /** How much of the accent goes into the Fidel vowel-order row's tint on top of the key colour. */
        const val VOWEL_TINT = 0.25f

        /** U5.4: key labels and corner hints on a phone held sideways (38 dp keys) are drawn at this share of their portrait size. */
        const val LANDSCAPE_LABEL_SCALE = 0.9f

        /** Key press preview bubble: smallest width, height, and the gap above the key. */
        const val PREVIEW_MIN_W_DP = KeyPreview.WIDTH_DP
        const val PREVIEW_H_DP = KeyPreview.HEIGHT_DP
        const val PREVIEW_GAP_DP = KeyPreview.GAP_DP
    }

    // ------------------------------------------------------------------ accessibility

    private val keyNodes = KeyNodes()

    init {
        ViewCompat.setAccessibilityDelegate(this, keyNodes)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        keyNodes.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyNodes.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        keyNodes.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    /** What an accessibility service says for [key] in the current state (shift, Enter action, DRAFT). */
    internal fun spokenFor(key: Key): String {
        val c = controller
        return when (key.kind) {
            KeyKind.ENTER -> c?.profile?.enterLabel?.let { if (it == EnterLabel.RETURN) context.getString(R.string.kb_key_enter) else enterSpoken(context, it) } ?: context.getString(R.string.kb_key_enter)
            KeyKind.SHIFT -> when (c?.shift) {
                ShiftState.LOCKED -> context.getString(R.string.kb_key_shift_locked)
                ShiftState.ONCE -> context.getString(R.string.kb_key_shift_on)
                else -> key.spoken
            }
            KeyKind.CHAR -> {
                val shifted = key.isLetter && key.description.isEmpty() && c != null && c.shift != ShiftState.OFF
                val letter = if (shifted) key.label.uppercase() else key.spoken
                // U5.7 (Figma 36:948): a phonetic letter says the Ethiopic character it builds, "q, starts ቀ".
                val builds = if (shifted && key.shiftBuilds.isNotEmpty()) key.shiftBuilds else key.builds
                if (builds.isEmpty() || key.description.isNotEmpty()) letter else context.getString(R.string.u57_key_starts, letter, builds)
            }
            KeyKind.FIDEL_VOWEL -> c?.orderFace(key)?.let { f ->
                if (f.active) context.getString(R.string.kb_key_vowel_active, f.label, f.order) else context.getString(R.string.kb_key_vowel_unavailable, f.order)
            } ?: key.spoken
            KeyKind.FIDEL_CONSONANT -> if (c?.isSelectedConsonant(key) == true) context.getString(R.string.kb_key_selected, key.spoken) else key.spoken
            KeyKind.NUMERAL_TOGGLE -> if (c?.numeralsFlipped == true) context.getString(R.string.kb_key_selected, key.spoken) else key.spoken
            else -> key.spoken
        }
    }

    /**
     * U5.7: with TalkBack on, a Backspace says the character it removes ("Deleted ቀ"). Only asked while touch exploration is
     * on, so the editor's text is not read for everyone; never in password fields ([KeyboardController.charBeforeBackspace]).
     */
    private fun announceDeleted(c: KeyboardController, key: Key) {
        if (key.kind != KeyKind.BACKSPACE) return
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return
        if (!am.isEnabled || !am.isTouchExplorationEnabled) return
        val g = c.charBeforeBackspace() ?: return
        announceForAccessibility(context.getString(R.string.u57_key_deleted, if (g == " ") context.getString(R.string.kb_key_space) else g))
    }

    /** One virtual accessibility node per key (index into [placed]). */
    private inner class KeyNodes : ExploreByTouchHelper(this) {
        private fun ensurePlaced() {
            if (placed.isEmpty() && width > 0 && height > 0) place()
        }

        override fun getVirtualViewAt(x: Float, y: Float): Int {
            ensurePlaced()
            val p = hit(x, y) ?: return INVALID_ID
            return placed.indexOf(p).takeIf { it >= 0 } ?: INVALID_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            ensurePlaced()
            placed.forEachIndexed { i, p -> if (!p.key.isSpacer) virtualViewIds += i }
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            ensurePlaced()
            val p = placed.getOrNull(virtualViewId)
            if (p == null) {
                // Stale id (the layout changed): an empty node, as the helper requires bounds and a name.
                node.contentDescription = ""
                node.setBoundsInParent(Rect(0, 0, 1, 1))
                return
            }
            node.contentDescription = spokenFor(p.key)
            node.className = Button::class.java.name
            node.setBoundsInParent(Rect(p.rect.left.toInt(), p.rect.top.toInt(), ceil(p.rect.right).toInt(), ceil(p.rect.bottom).toInt()))
            node.isClickable = true
            node.addAction(AccessibilityActionCompat.ACTION_CLICK)
            if (p.key.longAction != null) {
                node.isLongClickable = true
                val label = if (p.key.longAction == LongAction.LANGUAGE_SHEET) R.string.key_globe_long_action else R.string.key_emoji_description
                node.addAction(AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK, context.getString(label)))
            }
            // U5.7: the long-press popup is touch-only, so TalkBack offers every choice as a named action ("reads each form").
            p.key.popup.take(KeyActions.MAX_POPUP).forEachIndexed { i, item ->
                val said = if (item.language != null) item.description else context.getString(R.string.u57_key_type_form, item.description)
                node.addAction(AccessibilityActionCompat(KeyActions.POPUP_BASE + i, said))
            }
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            ensurePlaced() // a key press may have reset the placement (shift, page) before the next draw
            val p = placed.getOrNull(virtualViewId) ?: return false
            val c = controller ?: return false
            when (action) {
                AccessibilityNodeInfoCompat.ACTION_CLICK -> { announceDeleted(c, p.key); c.onKey(p.key) }
                AccessibilityNodeInfoCompat.ACTION_LONG_CLICK -> if (p.key.longAction != null) c.onLongPress(p.key) else return false
                else -> {
                    // U5.7: each long-press choice (the forms of a Fidel family, the language picker) is an action of its own.
                    val item = p.key.popup.getOrNull(action - KeyActions.POPUP_BASE)?.takeIf { action >= KeyActions.POPUP_BASE } ?: return false
                    c.onPopupSelected(item)
                }
            }
            invalidate()
            sendEventForVirtualView(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
            return true
        }
    }

    override fun onDetachedFromWindow() {
        stopRepeat()
        removeCallbacks(longPress)
        dismissPopup()
        hidePreview()
        super.onDetachedFromWindow()
    }
}

/** U5.7: custom accessibility action ids of a key's long-press choices (the top byte must not be zero), and how many are offered. */
internal object KeyActions {
    const val POPUP_BASE = 0x0E000000
    const val MAX_POPUP = 24
}

/** The Enter key's icon for an editor action (ADR 0035; the key keeps its spoken name, [enterLabelText]). */
internal fun enterIcon(l: EnterLabel): ToolIcon = when (l) {
    EnterLabel.RETURN -> ToolIcon.ENTER
    EnterLabel.GO -> ToolIcon.GO
    EnterLabel.SEARCH -> ToolIcon.SEARCH
    EnterLabel.SEND -> ToolIcon.SEND
    EnterLabel.NEXT -> ToolIcon.NEXT
    EnterLabel.PREVIOUS -> ToolIcon.PREVIOUS
    EnterLabel.DONE -> ToolIcon.CHECK
}

/** What TalkBack says for the Enter key of an editor action: the action's name in full ("Previous", not the short "Prev"). */
internal fun enterSpoken(c: Context, l: EnterLabel): String =
    if (l == EnterLabel.PREVIOUS) c.getString(R.string.u57_enter_previous_spoken) else enterLabelText(c, l)

/** The Enter key's spoken / text label for an editor action (shared with the emoji panel), in the UI language (ADR 0032). */
internal fun enterLabelText(c: Context, l: EnterLabel): String = when (l) {
    EnterLabel.RETURN -> "⏎"
    EnterLabel.GO -> c.getString(R.string.kb_enter_go)
    EnterLabel.SEARCH -> c.getString(R.string.kb_enter_search)
    EnterLabel.SEND -> c.getString(R.string.kb_enter_send)
    EnterLabel.NEXT -> c.getString(R.string.kb_enter_next)
    EnterLabel.PREVIOUS -> c.getString(R.string.kb_enter_previous)
    EnterLabel.DONE -> c.getString(R.string.kb_enter_done)
}
