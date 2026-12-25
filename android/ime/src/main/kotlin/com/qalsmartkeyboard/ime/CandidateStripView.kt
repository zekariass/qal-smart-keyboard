package com.qalsmartkeyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.ToolEntry
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIcons
import com.qalsmartkeyboard.ime.toolbar.toolLabel
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The keyboard's one bar above the keys (SD 6.2 `KeyboardSurface`; custom View per ADR 0003), hosted by [KeyboardBar].
 * The smart bar of the Figma redesign (ADR 0053, step U1.1), [HEIGHT_DP] tall in the theme's board colour. Three states,
 * in this order of priority:
 *
 * - **a tool panel is open** ([panelTitle]): a back arrow and the panel's title, and at the right end the panel's text
 *   action when it has one ([panelAction], the language sheet's "Manage");
 * - **suggestions** (composing a word; [show]): the Tools button stays at the left and the microphone at the right, so
 *   nothing jumps around; between them (after the am/ti **writing-mode pill** when there is one) three slots with dividers. The **middle slot** is the candidate Space will
 *   commit (the composition, or the correction Space will apply) in semibold; the slots at its sides are the other
 *   candidates in the core's order. An autocorrection (Latin) is tinted with the theme's accent and the left slot shows
 *   exactly what was typed, in quotes; a tap on it keeps it. More than three candidates (or a word wider than its slot)
 *   scroll sideways on a drag: nothing is dropped or cut. A tap reports the candidate's core index, a long press adds it
 *   to the personal dictionary;
 * - **tools** (idle): the Tools button (a grid, opens the tools hub), the **writing-mode pill** (am/ti only), the
 *   **Write pill** (the AI entry, the brand gradient in every theme), Translate, Clipboard, Emoji (not below
 *   [EMOJI_MIN_WIDTH_DP]), Settings and the microphone at the right end, spread evenly across the bar. When they do not
 *   all fit the middle scrolls sideways on a drag so nothing drops off the bar. Theme is a tile of the Tools hub.
 *
 * The **writing-mode pill** ([setModes], am/ti only, never in password fields: the controller offers no modes there)
 * sits right after the Tools button in the tools state and while suggestions show, so the mode is always reachable. It
 * is an outlined capsule (the accent, like the active tools) whose label names the mode by its script (A→አ for
 * Phonetic, ሀለመ for Fidel, abc for English); a tap cycles Phonetic → Fidel → English ([cycleMode], [onModeSelected]).
 * The language sheet's mode chip stays as the second way in. The Fidel letter forms are not on the bar: the keyboard's
 * bottom variant row shows them, the bar keeps the word suggestions.
 *
 * The inline autofill chips (ADR 0051) cover the middle of the tools state ([inlineShown]); the Tools button and the
 * microphone stay (with the writing-mode pill, which they start after).
 *
 * Icons are one outline family ([ToolIcons]); an active tool (its panel is open, voice typing listens) is drawn on an
 * accent circle, a locked one carries a small lock. The bar is shown in every field and always [HEIGHT_DP] tall, so the
 * keyboard keeps one height.
 *
 * Accessibility: every element is a virtual view ([BarNodes], `ExploreByTouchHelper`) with a label and a role; an
 * accessibility click does what a tap does. Typed text is drawn only here, never logged (N2). Colours: only the
 * theme's strip tokens (plus accent / on-accent for the active state); the Write pill's gradient is the one brand colour.
 */
class CandidateStripView(context: Context) : View(context) {
    /** Tap on the candidate at this index. */
    var onSelect: (Int) -> Unit = {}

    /** Long press on the candidate at this index (A1.8: add it to the personal dictionary). */
    var onLongSelect: (Int) -> Unit = {}

    /** The open panel's text action at the bar's right end was tapped ([panelAction]). */
    var onPanelAction: () -> Unit = {}

    /** The microphone was tapped (voice typing). */
    var onMic: () -> Unit = {}

    /** The tools button (or, while a tool panel is open, the back arrow) was tapped. */
    var onTools: () -> Unit = {}

    /** A pinned shortcut was tapped. */
    var onShortcut: (Tool) -> Unit = {}

    /** The writing-mode pill chose the next mode ([cycleMode]); the controller applies and remembers it. */
    var onModeSelected: (LayoutKind) -> Unit = {}

    /** Whether a tap gives haptic feedback (the keys' setting; set by the service). */
    var haptics: () -> Boolean = { true }

    /** The strip's left and right suggestion slots are mirrored (Arabic is written right to left, ADR 0039). */
    var rtl: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            changed()
        }

    /** The microphone is offered here (setting on, a speech service installed, not a password field). */
    var micShown: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            changed()
        }

    /** Voice typing is open: the microphone is drawn active and its tap stops. */
    var micActive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
            nodes.invalidateRoot()
            // U5.7: opening is announced by the voice panel's own status ("Listening. Speak now."); closing says "Stopped".
            if (!value && micShown) announceForAccessibility(context.getString(R.string.u57_voice_stopped))
        }

    /** While a tool panel replaces the keys: its title (the bar shows a back arrow and the title only). */
    var panelTitle: String? = null
        set(value) {
            if (field == value) return
            field = value
            changed()
        }

    /**
     * The open panel's text action, drawn in the accent colour at the bar's right end after the title (U1.2: the language
     * sheet's "Manage"); null: none. A tap calls [onPanelAction].
     */
    var panelAction: String? = null
        set(value) {
            if (field == value) return
            field = value
            changed()
        }

    /**
     * T8.3 polish: a live line shown in place of [panelTitle] (right-aligned in the space after the back arrow, one line,
     * shrinking to fit): the calculator's expression and result, so its pad can take the whole key area. [panelDetailWarn]
     * draws it as an error; [panelDetailDescription] is what TalkBack reads.
     */
    var panelDetail: String? = null
        set(value) {
            if (field == value) return
            field = value
            changed()
        }
    var panelDetailWarn: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var panelDetailDescription: String? = null

    /**
     * Inline autofill chips take the middle ([InlineSuggestionRow] over this view, ADR 0051): no shortcuts are laid out
     * under them (nor offered to accessibility); the writing-mode pill stays. Word candidates and a panel title still take
     * precedence (the service hides the chips then).
     */
    var inlineShown: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            changed()
        }

    private var items: List<Suggestion> = emptyList()
    private var autocorrect = -1
    private var modes: List<LayoutKind> = emptyList()
    private var activeMode: LayoutKind = LayoutKind.ABC
    private var shortcuts: List<ToolEntry> = emptyList()
    private var activeTools: Set<Tool> = emptySet()

    /** Candidates are shown (composing in a phonetic mode). */
    val hasCandidates: Boolean get() = items.isNotEmpty()

    /** What a touch (or an accessibility action) can land on. */
    sealed interface Target {
        data class Candidate(val index: Int) : Target

        /** The grid button at the left end: opens the tools hub (in every state; a back arrow while a panel is open). */
        data object Tools : Target

        /** The open panel's text action at the right end ([panelAction]). */
        data object Action : Target
        data object Mic : Target
        data object Title : Target
        data class Shortcut(val tool: Tool) : Target

        /** The am/ti writing-mode pill right after the Tools button: a tap cycles the mode ([cycleMode]). */
        data object Mode : Target
    }

    /** One placed element: [hit] is its touch target (full bar height), [shape] what is drawn. */
    class Slot(
        val target: Target,
        val hit: RectF,
        val shape: RectF,
        val label: String = "",
        val locked: Boolean = false,
        /** What Space commits (the composition, or the correction it applies): the middle slot, drawn semibold. */
        val primary: Boolean = false,
        /** The correction Space will apply: its text is tinted with the theme's accent. */
        val autocorrect: Boolean = false,
        /** The word as typed, shown in quotes beside an autocorrection: a tap keeps it. */
        val typed: Boolean = false,
    )

    private class Geometry(val width: Int, val slots: List<Slot>, val middleStart: Float, val middleEnd: Float, val dividers: List<Float>)

    private var geo: Geometry? = null

    private val d = resources.displayMetrics.density
    private val barHeight
        get() = with(resources.configuration) { KeyboardMetrics.barHeightDp(screenWidthDp, screenHeightDp) } * d

    /** The colours to draw with. Set by the service when the chosen theme changes; the next draw uses it. */
    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }

    private val bg get() = theme.stripBg
    private val textColor get() = theme.stripText
    private val divider get() = theme.stripDivider

    private val semibold: Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.DEFAULT_BOLD
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 17f * d; textAlign = Paint.Align.CENTER }
    private val bold = Paint(text).apply { typeface = semibold }
    private val modeText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f * d; textAlign = Paint.Align.CENTER; typeface = semibold }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 16f * d
        typeface = Typeface.DEFAULT_BOLD
    }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private val line = Paint().apply { strokeWidth = 1f * d }
    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val actionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f * d; textAlign = Paint.Align.CENTER; typeface = semibold }
    private val writeLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f * d; typeface = semibold; color = WRITE_TEXT }

    /** The Write pill's gradient in the pill's own coordinates (0..width); built when the geometry is. */
    private var writeShader: Shader? = null

    /** The Translate pill's gradient (U-R2, owner 2026-12-25: Translate stands out like Write); built with the geometry. */
    private var translateShader: Shader? = null

    /**
     * The candidates to show (empty: the bar goes back to the tools). [autocorrect] is the index of the correction
     * Space will apply (-1: none).
     */
    fun show(candidates: List<Suggestion>, autocorrect: Int = -1) {
        if (candidates == items && autocorrect == this.autocorrect) return
        items = candidates
        this.autocorrect = autocorrect
        changed()
    }

    /**
     * The writing-mode pill: [options] in cycle order (am/ti: Phonetic, Fidel, English; empty = no pill), [active] the
     * current one.
     */
    fun setModes(options: List<LayoutKind>, active: LayoutKind) {
        if (options == modes && active == activeMode) return
        modes = options
        activeMode = active
        changed()
    }

    /**
     * The pill's tap: moves to the next mode of [options][setModes] and reports it through [onModeSelected]; the
     * controller applies it and remembers it for the language.
     */
    fun cycleMode() {
        if (modes.size < 2) return
        val next = modes[(modes.indexOf(activeMode) + 1) % modes.size]
        if (next != activeMode) onModeSelected(next)
    }

    /** The shortcuts this field offers, in priority order; all of them, the overflow a drag away. */
    fun setShortcuts(entries: List<ToolEntry>) {
        if (entries == shortcuts) return
        shortcuts = entries
        changed()
    }

    /** Tools whose panel or row is open: their shortcut is drawn active. */
    fun setActiveTools(tools: Set<Tool>) {
        if (tools == activeTools) return
        activeTools = tools
        invalidate()
        nodes.invalidateRoot()
    }

    private var keptTools: Set<Tool> = emptySet()

    /** Tools that hold a kept session while their panel is closed (ADR 0052: the AI entry): a small dot marks the shortcut. */
    fun setKeptTools(tools: Set<Tool>) {
        if (tools == keptTools) return
        keptTools = tools
        invalidate()
        nodes.invalidateRoot()
    }

    /** State changed: drop the geometry, restart the scroll, redraw, refresh the accessibility tree. */
    private fun changed() {
        scrollX = 0f
        recenter = true
        geo = null
        invalidate()
        nodes.invalidateRoot()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(suggestedMinimumWidth, widthMeasureSpec), barHeight.toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        geo = null
        recenter = true
        nodes.invalidateRoot()
    }

    /** The middle (px from the left) for a bar [width] px wide: where the shortcuts, candidates or the chooser go. */
    fun middleRange(width: Int = this.width): Pair<Float, Float> = geometry(width).let { it.middleStart to it.middleEnd }

    /** The placed elements for the current width, left to right (the microphone last). */
    fun slots(): List<Slot> = geometry(width).slots

    /** The colour a [Slot]'s text is drawn in: the theme's accent for the correction Space applies, else the strip text. */
    internal fun labelColor(s: Slot): Int = if (s.autocorrect) theme.accentText else textColor

    private fun geometry(w: Int): Geometry {
        geo?.let { if (it.width == w) return it }
        return compute(w).also { geo = it }
    }

    /** One element of the tools state before it is placed. */
    private class Item(val target: Target, val width: Float, val height: Float, val label: String, val locked: Boolean = false)

    private fun compute(w: Int): Geometry {
        val h = barHeight
        val cy = h / 2
        val out = ArrayList<Slot>()
        val dividers = ArrayList<Float>()
        val edge = EDGE_DP * d
        val lead = LEAD_DP * d
        val button = TARGET_DP * d
        scrollable = false
        maxScrollX = 0f
        // The Tools button (or the back arrow) always takes the left end.
        val gridHit = RectF(0f, 0f, lead, h)
        val gridShape = RectF(edge, 0f, lead, h)
        val title = panelTitle
        if (title != null) {
            out += Slot(Target.Tools, gridHit, gridShape, context.getString(R.string.emoji_back_to_keys))
            val x = lead + 4f * d
            val action = panelAction?.takeIf { panelDetail == null }
            var titleEnd = w - 8f * d
            if (action != null) {
                // The action's text plus 12 dp on each side, at least a 48 dp target, the full bar height to touch.
                val aw = max(ACTION_MIN_DP * d, actionPaint.measureText(action) + 2 * ACTION_PAD_DP * d)
                val shapeRect = RectF(w - EDGE_DP * d - aw, cy - ACTION_H_DP * d / 2, w - EDGE_DP * d, cy + ACTION_H_DP * d / 2)
                titleEnd = shapeRect.left - 4f * d
                out += Slot(Target.Title, RectF(x, 0f, titleEnd, h), RectF(x, 0f, titleEnd, h), panelDetail ?: title)
                out += Slot(Target.Action, RectF(shapeRect.left - 4f * d, 0f, w.toFloat(), h), shapeRect, action)
                return Geometry(w, out, x, w.toFloat(), dividers)
            }
            val r = RectF(x, 0f, titleEnd, h)
            out += Slot(Target.Title, r, r, panelDetail ?: title)
            return Geometry(w, out, x, w.toFloat(), dividers)
        }
        val toolsLabel = context.getString(R.string.tools_title)
        // The writing-mode pill (am/ti): a capsule sized by its label, at least [MODE_MIN_W_DP] wide (a 48 dp target).
        val modeLabel = if (modes.isNotEmpty()) LanguageCatalog.writingModeLabel(activeMode) else ""
        val modeW = max(MODE_MIN_W_DP * d, modeText.measureText(modeLabel) + 2 * MODE_PAD_DP * d)
        val modeH = min(MODE_H_DP * d, h - 4f * d)
        fun modeSlotAt(x: Float): Slot {
            val shapeRect = RectF(x + 2f * d, cy - modeH / 2, x + 2f * d + modeW, cy + modeH / 2)
            return Slot(Target.Mode, RectF(x, 0f, shapeRect.right + 4f * d, h), shapeRect, modeLabel)
        }
        val micHit = RectF(w - lead, 0f, w.toFloat(), h)
        val micShape = RectF(w - lead, 0f, w - edge, h)
        // Suggestions: the grid and the microphone stay where they are, three slots between them.
        if (items.isNotEmpty()) {
            out += Slot(Target.Tools, gridHit, gridShape, toolsLabel)
            var start = lead
            if (modes.isNotEmpty()) {
                // The pill keeps its place after the grid; the candidates (scrolling sideways when crowded) take the rest.
                out += modeSlotAt(lead).also { start = it.shape.right + 6f * d }
            }
            val end = if (micShown) w - lead else w - edge
            val room = end - start
            // What Space commits is the middle slot: the correction it applies, else the composition (the core's first
            // candidate). The slots at its sides are the other candidates in the core's order; with an autocorrection
            // the first of them is the word as typed (index 0), quoted. Beyond three they follow, scrolling.
            val primary = if (autocorrect in items.indices) autocorrect else 0
            val others = items.indices.filter { it != primary }
            val first = others.getOrNull(0)
            val second = others.getOrNull(1)
            val order = ArrayList<Int>(items.size + 1)
            order += if (rtl) (second ?: -1) else (first ?: -1)
            order += primary
            order += if (rtl) (first ?: -1) else (second ?: -1)
            for (i in 2 until others.size) order += others[i]
            val corrected = autocorrect in items.indices && primary != 0
            val pad = SLOT_PAD_DP * d
            val slotW = room / 3
            val cellH = min(SLOT_H_DP * d, h - 4f * d)
            val widths = FloatArray(order.size) { k ->
                val idx = order[k]
                if (idx < 0) slotW else max(slotW, (if (idx == primary) bold else text).measureText(slotLabel(idx, corrected)) + pad * 2)
            }
            val total = widths.sum()
            scrollable = total > room + 0.5f
            maxScrollX = (total - room).coerceAtLeast(0f)
            if (scrollable && recenter) {
                // Bring the middle slot (Space's word) into view first.
                scrollX = (widths[0] - (room - widths[1]) / 2).coerceIn(0f, maxScrollX)
            }
            recenter = false
            scrollX = scrollX.coerceIn(0f, maxScrollX)
            var sx = start - scrollX
            for (k in order.indices) {
                val cw = widths[k]
                val idx = order[k]
                if (idx >= 0) {
                    val shape = RectF(sx + 2f * d, cy - cellH / 2, sx + cw - 2f * d, cy + cellH / 2)
                    val hit = RectF(max(sx, start), 0f, max(min(sx + cw, end), max(sx, start)), h)
                    out += Slot(
                        Target.Candidate(idx), hit, shape, slotLabel(idx, corrected),
                        primary = idx == primary, autocorrect = corrected && idx == primary, typed = corrected && idx == 0,
                    )
                }
                if (k > 0 && idx >= 0 && order[k - 1] >= 0) dividers += sx
                sx += cw
            }
            if (micShown) out += Slot(Target.Mic, micHit, micShape, context.getString(R.string.voice_mic))
            return Geometry(w, out, start, end, dividers)
        }
        // The tools state: grid, Write pill, the shortcuts, mic; spread evenly over the bar.
        val widthDp = w / d
        val entries = shortcuts.filter { it.tool != Tool.EMOJI || widthDp >= EMOJI_MIN_WIDTH_DP }
        val writeText = context.getString(R.string.top_bar_write)
        val writeWidth = max(WRITE_W_DP * d, writeLabel.measureText(writeText) + (WRITE_PAD_DP * 2 + WRITE_ICON_DP + WRITE_GAP_DP) * d)
        val translateText = toolLabel(context, Tool.TRANSLATE)
        val translateFull = max(WRITE_W_DP * d, writeLabel.measureText(translateText) + (WRITE_PAD_DP * 2 + WRITE_ICON_DP + WRITE_GAP_DP) * d)
        // The Translate pill keeps its label while every button still fits whole with room to spare (each icon's touch
        // target stays 48 dp wide); on a narrower bar it is a gradient icon button (the 44 dp of the other icons), so
        // nothing has to scroll.
        val withMode = modes.isNotEmpty() && !inlineShown
        val fixed = button * (1 + (if (micShown) 1 else 0) + entries.count { it.tool != Tool.AI && it.tool != Tool.TRANSLATE }) +
            (if (entries.any { it.tool == Tool.AI }) writeWidth else 0f) + (if (withMode) modeW else 0f)
        val count = 1 + (if (micShown) 1 else 0) + (if (withMode) 1 else 0) + entries.size
        val roomyGap = count < 2 || (w - 2 * edge - fixed - translateFull) / (count - 1) >= TRANSLATE_PILL_MIN_GAP_DP * d
        val translateWidth = if (inlineShown || roomyGap) translateFull else button
        fun shortcutItem(e: ToolEntry): Item =
            if (e.tool == Tool.AI) Item(Target.Shortcut(e.tool), writeWidth, WRITE_H_DP * d, context.getString(R.string.top_bar_write_with_ai), e.locked)
            else if (e.tool == Tool.TRANSLATE) Item(Target.Shortcut(e.tool), translateWidth, WRITE_H_DP * d, translateText, e.locked)
            // U5.7 (Figma 36:948): the gear is "Keyboard settings" (the Tools hub's tile keeps its short "Settings").
            else Item(Target.Shortcut(e.tool), button, h, if (e.tool == Tool.SETTINGS) context.getString(R.string.top_bar_settings) else toolLabel(context, e.tool), e.locked)
        val gridItem = Item(Target.Tools, button, h, toolsLabel)
        val micItem = if (micShown) Item(Target.Mic, button, h, context.getString(R.string.voice_mic)) else null
        val modeItem = if (modes.isNotEmpty()) Item(Target.Mode, modeW, modeH, modeLabel) else null
        val row = buildList {
            add(gridItem)
            if (!inlineShown) {
                if (modeItem != null) add(modeItem)
                entries.forEach { add(shortcutItem(it)) }
            }
            if (micItem != null) add(micItem)
        }
        val gap = if (row.size < 2) 0f else (w - 2 * edge - row.sumOf { it.width.toDouble() }.toFloat()) / (row.size - 1)
        // Under the inline autofill chips the pill stays beside the grid (they start after it), so it is not spread out.
        if ((gap >= 0f || row.size < 2) && !(inlineShown && modeItem != null)) {
            var x = edge
            // A touch target reaches half the gap to each neighbour (at most 12 dp), the end buttons the bar's edge.
            val reach = min(gap / 2, 12f * d)
            row.forEachIndexed { i, m ->
                val shapeRect = RectF(x, cy - min(m.height, h) / 2, x + m.width, cy + min(m.height, h) / 2)
                val hit = when {
                    row.size == 1 -> RectF(0f, 0f, lead, h)
                    else -> RectF(if (i == 0) 0f else x - reach, 0f, if (i == row.size - 1) w.toFloat() else x + m.width + reach, h)
                }
                out += Slot(m.target, hit, shapeRect, m.label, m.locked)
                if (m.target == Target.Shortcut(Tool.AI)) writeShader = LinearGradient(0f, 0f, m.width, 0f, WRITE_START, WRITE_END, Shader.TileMode.CLAMP)
            if (m.target == Target.Shortcut(Tool.TRANSLATE)) translateShader = LinearGradient(0f, 0f, m.width, 0f, WRITE_START, WRITE_END, Shader.TileMode.CLAMP)
                if (m.target == Target.Shortcut(Tool.TRANSLATE)) translateShader = LinearGradient(0f, 0f, m.width, 0f, WRITE_START, WRITE_END, Shader.TileMode.CLAMP)
                x += m.width + gap
            }
            return Geometry(w, out, lead, if (micShown) out.last().hit.left else w - edge, dividers)
        }
        // Too many for the width (or inline chips): the grid, the mode pill and the microphone keep their places, the
        // shortcuts scroll between them (nothing drops).
        var start = lead
        val end = if (micShown) w - lead else w - edge
        val middle = row.filter { it.target is Target.Shortcut }
        val total = middle.sumOf { it.width.toDouble() }.toFloat()
        recenter = false
        out += Slot(Target.Tools, gridHit, gridShape, toolsLabel)
        if (modeItem != null) out += modeSlotAt(lead).also { start = it.shape.right + 6f * d }
        scrollable = total > end - start
        maxScrollX = (total - (end - start)).coerceAtLeast(0f)
        scrollX = scrollX.coerceIn(0f, maxScrollX)
        var sx = start - scrollX
        for (m in middle) {
            val shapeRect = RectF(sx, cy - min(m.height, h) / 2, sx + m.width, cy + min(m.height, h) / 2)
            val hit = RectF(max(sx, start), 0f, max(min(sx + m.width, end), max(sx, start)), h)
            out += Slot(m.target, hit, shapeRect, m.label, m.locked)
            if (m.target == Target.Shortcut(Tool.AI)) writeShader = LinearGradient(0f, 0f, m.width, 0f, WRITE_START, WRITE_END, Shader.TileMode.CLAMP)
            sx += m.width
        }
        if (micShown) out += Slot(Target.Mic, micHit, micShape, context.getString(R.string.voice_mic))
        return Geometry(w, out, start, end, dividers)
    }

    /** What slot [index] shows: the word, or — beside an autocorrection — the word as typed, in quotes. */
    private fun slotLabel(index: Int, corrected: Boolean): String =
        if (corrected && index == 0) "\u201C${items[index].text}\u201D" else items[index].text

    /** Scroll to the middle slot at the next layout (a new list of candidates). */
    private var recenter = true

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(bg)
        line.color = divider
        val g = geometry(width)
        val cy = height / 2f
        for (s in g.slots) {
            val down = s.target == pressed
            when (val t = s.target) {
                Target.Tools -> drawIcon(canvas, s, if (panelTitle != null) ToolIcon.BACK else ToolIcon.TOOLS, active = false, down)
                Target.Title -> {
                    if (panelDetail != null) {
                        drawDetail(canvas, s.label, s.shape, cy)
                    } else {
                        titlePaint.color = textColor
                        canvas.drawText(fit(s.label, titlePaint, s.shape.width()), s.shape.left, cy - (titlePaint.descent() + titlePaint.ascent()) / 2, titlePaint)
                    }
                }
                is Target.Shortcut -> {
                    // The scrolled middle is clipped: a half-visible icon is not drawn over the pill or the mic.
                    val save = if (scrollable) canvas.save().also { canvas.clipRect(g.middleStart, 0f, g.middleEnd, height.toFloat()) } else -1
                    if (t.tool == Tool.AI || t.tool == Tool.TRANSLATE) {
                        drawWrite(canvas, s, down, active = t.tool in activeTools, tool = t.tool)
                    } else {
                        drawIcon(canvas, s, t.tool.icon, active = t.tool in activeTools, down)
                        if (t.tool in keptTools && t.tool !in activeTools) drawKeptDot(canvas, s.shape.centerX() + ICON_DP * d / 2 - 2f * d, s.shape.centerY() - ICON_DP * d / 2 + 2f * d)
                    }
                    if (save >= 0) canvas.restoreToCount(save)
                }
                Target.Mic -> drawIcon(canvas, s, ToolIcon.MIC, active = micActive, down)
                Target.Action -> {
                    if (down) {
                        shape.style = Paint.Style.FILL
                        shape.color = divider
                        canvas.drawRoundRect(s.shape, s.shape.height() / 2, s.shape.height() / 2, shape)
                    }
                    actionPaint.color = theme.accentText
                    canvas.drawText(s.label, s.shape.centerX(), cy - (actionPaint.descent() + actionPaint.ascent()) / 2, actionPaint)
                }
                is Target.Candidate -> {
                    // The scrolled middle is clipped: a half-visible word is not drawn over the grid or the mic.
                    val save = if (scrollable) canvas.save().also { canvas.clipRect(g.middleStart, 0f, g.middleEnd, height.toFloat()) } else -1
                    val p = if (s.primary) bold else text
                    p.color = labelColor(s)
                    if (down) {
                        shape.style = Paint.Style.FILL
                        shape.color = divider
                        canvas.drawRoundRect(s.shape, SLOT_RADIUS_DP * d, SLOT_RADIUS_DP * d, shape)
                    }
                    canvas.drawText(s.label, s.shape.centerX(), cy - (p.descent() + p.ascent()) / 2, p)
                    if (save >= 0) canvas.restoreToCount(save)
                }
                Target.Mode -> drawMode(canvas, s, down)
            }
        }
        for (x in g.dividers) if (x in g.middleStart..g.middleEnd) canvas.drawLine(x, cy - DIVIDER_DP * d / 2, x, cy + DIVIDER_DP * d / 2, line)
    }

    /** The live line: right-aligned, as large as fits between 22 and 13 sp, then its start is cut ("…" first). */
    private fun drawDetail(canvas: Canvas, label: String, r: RectF, cy: Float) {
        val p = detailPaint
        p.color = if (panelDetailWarn) theme.warn else textColor
        var sp = 22f
        p.textSize = sp * d
        while (sp > 13f && p.measureText(label) > r.width()) {
            sp -= 1f
            p.textSize = sp * d
        }
        var shown = label
        if (p.measureText(shown) > r.width()) {
            var from = 0
            while (from < label.length - 1 && p.measureText(label, from, label.length) + p.measureText("…") > r.width()) from++
            shown = "…" + label.substring(from)
        }
        canvas.drawText(shown, r.right, cy - (p.descent() + p.ascent()) / 2, p)
    }

    /** Shortens [label] with an ellipsis until it fits [max] px. */
    private fun fit(label: String, p: Paint, max: Float): String {
        if (p.measureText(label) <= max) return label
        var n = label.length
        while (n > 1 && p.measureText(label, 0, n) + p.measureText("…") > max) n--
        return label.substring(0, n) + "…"
    }

    /**
     * One icon button: [ToolIcons] in the strip text colour; active = on an accent circle in the on-accent colour (the
     * treatment the microphone already had while voice typing listens); pressed = a subtle circle behind it
     * ([CIRCLE_DP], radius 20); locked = a small lock at the lower right.
     */
    private fun drawIcon(canvas: Canvas, s: Slot, icon: ToolIcon, active: Boolean, down: Boolean, tint: Int? = null) {
        // The icon is centred in its (unclipped) cell: a scrolled-off shortcut keeps the icon at the slot's centre.
        val cx = s.shape.centerX()
        val cy = s.shape.centerY()
        val r = min(CIRCLE_DP * d, barHeight - 4f * d) / 2
        shape.style = Paint.Style.FILL
        if (active) {
            shape.color = theme.accent
            canvas.drawCircle(cx, cy, r, shape)
        } else if (down) {
            shape.color = divider
            canvas.drawCircle(cx, cy, r, shape)
        }
        val size = ICON_DP * d
        ToolIcons.draw(context, canvas, icon, cx, cy, size, if (active) theme.onAccent else (tint ?: textColor), iconPaint)
        if (s.locked && !active) drawLock(canvas, cx + size / 2 - LOCK_DP * d / 4, cy + size / 2 - LOCK_DP * d / 4)
    }

    /**
     * The writing-mode pill: an outlined capsule in the accent (the outline family of [ToolIcons]) with the mode's script
     * label in the accent text colour; pressed = a subtle fill behind it.
     */
    private fun drawMode(canvas: Canvas, s: Slot, down: Boolean) {
        val r = s.shape
        val radius = r.height() / 2
        if (down) {
            shape.style = Paint.Style.FILL
            shape.color = divider
            canvas.drawRoundRect(r, radius, radius, shape)
        }
        shape.style = Paint.Style.STROKE
        shape.strokeWidth = MODE_STROKE_DP * d
        shape.color = theme.accent
        val half = shape.strokeWidth / 2
        canvas.drawRoundRect(r.left + half, r.top + half, r.right - half, r.bottom - half, radius - half, radius - half, shape)
        shape.style = Paint.Style.FILL
        modeText.color = theme.accentText
        canvas.drawText(s.label, r.centerX(), r.centerY() - (modeText.descent() + modeText.ascent()) / 2, modeText)
    }

    private fun drawLock(canvas: Canvas, bx: Float, by: Float) {
        val b = LOCK_DP * d
        shape.style = Paint.Style.FILL
        shape.color = bg
        canvas.drawCircle(bx, by, b * 0.75f, shape)
        ToolIcons.draw(context, canvas, ToolIcon.LOCK, bx, by, b, theme.hintText, iconPaint, strokeScale = 1.4f)
    }

    /** The dot of a kept session: accent with a ring in the bar colour. */
    private fun drawKeptDot(canvas: Canvas, cx: Float, cy: Float) {
        val rad = 4f * d
        shape.style = Paint.Style.FILL
        shape.color = bg
        canvas.drawCircle(cx, cy, rad + 1.5f * d, shape)
        shape.color = theme.accent
        canvas.drawCircle(cx, cy, rad, shape)
    }

    /**
     * The Write pill (the AI entry): the brand gradient with a white sparkles mark and the "Write" label, the same in
     * every theme. Pressed = darkened; open (the AI panel or a kept session's result) = a ring in the strip text colour.
     */
    private fun drawWrite(canvas: Canvas, s: Slot, down: Boolean, active: Boolean, tool: Tool = Tool.AI) {
        val r = s.shape
        val radius = r.height() / 2
        canvas.save()
        canvas.translate(r.left, r.top)
        shape.style = Paint.Style.FILL
        shape.shader = if (tool == Tool.TRANSLATE) translateShader else writeShader
        shape.color = WRITE_TEXT
        canvas.drawRoundRect(0f, 0f, r.width(), r.height(), radius, radius, shape)
        shape.shader = null
        if (down) {
            shape.color = PRESS_SHADE
            canvas.drawRoundRect(0f, 0f, r.width(), r.height(), radius, radius, shape)
        }
        if (active) {
            shape.style = Paint.Style.STROKE
            shape.strokeWidth = 2f * d
            shape.color = textColor
            canvas.drawRoundRect(d, d, r.width() - d, r.height() - d, radius - d, radius - d, shape)
            shape.style = Paint.Style.FILL
        }
        val iconSize = WRITE_ICON_DP * d
        val label = if (tool == Tool.TRANSLATE) toolLabel(context, Tool.TRANSLATE) else context.getString(R.string.top_bar_write)
        val icon = if (tool == Tool.TRANSLATE) ToolIcon.TRANSLATE else ToolIcon.SPARKLES
        val cy = r.height() / 2
        if (r.width() < WRITE_W_DP * d - 0.5f) {
            // The compact Translate button of a narrow bar: the gradient with the icon only.
            ToolIcons.draw(context, canvas, icon, r.width() / 2, cy, iconSize, WRITE_TEXT, iconPaint)
        } else {
            val content = iconSize + WRITE_GAP_DP * d + writeLabel.measureText(label)
            val x0 = (r.width() - content) / 2
            ToolIcons.draw(context, canvas, icon, x0 + iconSize / 2, cy, iconSize, WRITE_TEXT, iconPaint)
            canvas.drawText(label, x0 + iconSize + WRITE_GAP_DP * d, cy - (writeLabel.descent() + writeLabel.ascent()) / 2, writeLabel)
        }
        canvas.restore()
        if (s.locked) drawLock(canvas, r.right - 6f * d, r.bottom - 5f * d)
        if (tool in keptTools && !active) drawKeptDot(canvas, r.right - 3f * d, r.top + 3f * d)
    }

    // ------------------------------------------------------------------ touch and actions

    private var pressed: Target? = null
    private var longFired = false

    /** The middle's sideways scroll: content offset, whether it overflows, and the drag in progress. */
    private var scrollX = 0f
    private var scrollable = false
    private var maxScrollX = 0f
    private var scrolling = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var downInMiddle = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPress = Runnable {
        val p = pressed
        if (p is Target.Candidate) {
            longFired = true
            if (haptics()) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongSelect(p.index)
        }
    }

    private fun targetAt(x: Float, y: Float): Target? =
        geometry(width).slots.firstOrNull { it.target != Target.Title && it.hit.contains(x, y) }?.target

    /** What a tap on [t] does (touch and accessibility click alike). */
    fun activate(t: Target) {
        when (t) {
            is Target.Candidate -> onSelect(t.index)
            Target.Tools -> onTools()
            Target.Mic -> onMic()
            Target.Action -> onPanelAction()
            is Target.Shortcut -> onShortcut(t.tool)
            Target.Mode -> cycleMode()
            Target.Title -> Unit
        }
    }

    private fun setPressed(t: Target?) {
        if (pressed == t) return
        pressed = t
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                setPressed(targetAt(e.x, e.y))
                longFired = false
                scrolling = false
                downX = e.x
                downY = e.y
                lastX = e.x
                downInMiddle = geometry(width).let { e.x in it.middleStart..it.middleEnd }
                if (pressed is Target.Candidate) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (scrolling) {
                    scrolling = false
                    setPressed(null)
                    nodes.invalidateRoot()
                } else {
                    val hit = targetAt(e.x, e.y)
                    val p = pressed
                    setPressed(null)
                    if (!longFired && hit != null && hit == p) {
                        if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        activate(hit)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                scrolling = false
                setPressed(null)
            }
            MotionEvent.ACTION_MOVE ->
                if (scrolling) {
                    scrollMiddle(e.x - lastX)
                    lastX = e.x
                } else if (scrollable && downInMiddle && abs(e.x - downX) > touchSlop && abs(e.x - downX) > abs(e.y - downY)) {
                    // A sideways drag on the shortcut area scrolls it (cancelling the pressed icon).
                    scrolling = true
                    removeCallbacks(longPress)
                    setPressed(null)
                    lastX = e.x
                } else if (pressed != null && targetAt(e.x, e.y) != pressed) {
                    removeCallbacks(longPress)
                    setPressed(null)
                }
        }
        return true
    }

    /** Move the shortcut strip by a finger delta [dx] (negative drags the icons left, revealing later ones). */
    private fun scrollMiddle(dx: Float) {
        val next = (scrollX - dx).coerceIn(0f, maxScrollX)
        if (next == scrollX) return
        scrollX = next
        geo = null
        invalidate()
    }

    // ------------------------------------------------------------------ accessibility

    private val nodes = BarNodes()

    init {
        ViewCompat.setAccessibilityDelegate(this, nodes)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        nodes.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        nodes.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        nodes.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    /** Stable virtual-view id of a target. */
    internal fun idOf(t: Target): Int = when (t) {
        Target.Tools -> 1
        Target.Title -> 4
        Target.Mic -> 5
        Target.Action -> 6
        is Target.Candidate -> 100 + t.index
        Target.Mode -> 7
        is Target.Shortcut -> 300 + t.tool.ordinal
    }

    private fun slotOf(id: Int): Slot? = geometry(width).slots.firstOrNull { idOf(it.target) == id }

    /** One virtual accessibility node per element of the bar. */
    private inner class BarNodes : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int =
            geometry(width).slots.firstOrNull { it.hit.contains(x, y) }?.let { idOf(it.target) } ?: INVALID_ID

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            if (width <= 0) return
            // A shortcut scrolled fully out of the middle has no touch target and gets no node either.
            for (s in geometry(width).slots) if (!s.hit.isEmpty) virtualViewIds += idOf(s.target)
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val s = slotOf(virtualViewId)
            if (s == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect(0, 0, 1, 1))
                return
            }
            node.setBoundsInParent(Rect(s.hit.left.toInt(), s.hit.top.toInt(), ceil(s.hit.right).toInt(), ceil(s.hit.bottom).toInt()))
            val click = AccessibilityActionCompat.ACTION_CLICK
            when (val t = s.target) {
                Target.Action -> {
                    node.className = Button::class.java.name
                    node.contentDescription = s.label
                    node.addAction(click)
                }
                Target.Tools -> {
                    node.className = Button::class.java.name
                    node.contentDescription = s.label
                    node.addAction(click)
                }
                Target.Title -> {
                    node.className = TextView::class.java.name
                    node.text = if (panelDetail != null) panelDetailDescription ?: s.label else s.label
                    node.isHeading = panelDetail == null
                }
                is Target.Shortcut -> {
                    node.className = Button::class.java.name
                    node.contentDescription = when {
                        s.locked -> context.getString(R.string.tool_locked, s.label)
                        t.tool in keptTools && t.tool !in activeTools -> context.getString(R.string.ai_tile_in_progress, s.label)
                        else -> s.label
                    }
                    node.isSelected = t.tool in activeTools
                    node.addAction(click)
                }
                Target.Mic -> {
                    node.className = Button::class.java.name
                    node.contentDescription = context.getString(if (micActive) R.string.voice_mic_stop else R.string.voice_mic)
                    node.addAction(click)
                }
                is Target.Candidate -> {
                    node.className = Button::class.java.name
                    node.text = s.label
                    val word = items.getOrNull(t.index)?.text ?: s.label
                    // The word; the correction says so; the middle slot adds what a Space does with it.
                    val said = when {
                        s.typed -> context.getString(R.string.top_bar_candidate_keep_typed, word)
                        s.autocorrect -> context.getString(R.string.top_bar_candidate_autocorrect, word)
                        else -> word
                    }
                    val spoken = if (s.primary) context.getString(R.string.top_bar_candidate_insert, said) else said
                    // U5.7: "Suggestion 2 of 3, <word>" (its place among the shown slots, left to right).
                    val shown = geometry(width).slots.filter { it.target is Target.Candidate }
                    val place = shown.indexOfFirst { it.target == t } + 1
                    node.contentDescription = if (place > 0) context.getString(R.string.u57_suggestion, place, shown.size, spoken) else spoken
                    node.addAction(click)
                    node.isLongClickable = true
                    node.addAction(AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK, context.getString(R.string.top_bar_candidate_add)))
                }
                Target.Mode -> {
                    node.className = Button::class.java.name
                    node.contentDescription = context.getString(R.string.top_bar_mode, LanguageCatalog.spokenWritingMode(activeMode))
                    node.addAction(AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_CLICK, context.getString(R.string.top_bar_mode_change)))
                }
            }
            if (s.target != Target.Title) node.isClickable = true
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            val t = slotOf(virtualViewId)?.target ?: return false
            when (action) {
                AccessibilityNodeInfoCompat.ACTION_CLICK -> {
                    if (t == Target.Title) return false
                    sendEventForVirtualView(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                    activate(t)
                }
                AccessibilityNodeInfoCompat.ACTION_LONG_CLICK -> {
                    if (t !is Target.Candidate) return false
                    onLongSelect(t.index)
                }
                else -> return false
            }
            return true
        }
    }

    companion object {
        /** The bar's height (ADR 0053 / Dimensions kb/bar-height: 48 dp; it was 44 under ADR 0035). */
        const val HEIGHT_DP = 48f

        /** The bar's height on a phone held sideways ([KeyboardMetrics.isShortLandscape]). */
        const val COMPACT_HEIGHT_DP = 40f

        /** The width of every icon button (grid, shortcuts, mic); its touch target is the bar's full height. */
        const val TARGET_DP = 44f

        /** The space between the bar's end and its first or last button. */
        const val EDGE_DP = 4f

        /** What the grid button (or the microphone) takes at its end of the bar: [EDGE_DP] + [TARGET_DP]. The middle starts after it. */
        const val LEAD_DP = EDGE_DP + TARGET_DP

        /** Below this bar width (dp) Emoji leaves the bar; it stays a tile of the Tools hub and the comma's long press. */
        const val EMOJI_MIN_WIDTH_DP = 380f

        /** The icon size (dp) of the bar's buttons. */
        const val ICON_DP = 22f

        /** The writing-mode pill: 30 dp tall, 6 dp padding at each side, at least 48 dp wide (the touch target), 1.5 dp outline. */
        const val MODE_H_DP = 30f
        private const val MODE_PAD_DP = 6f
        const val MODE_MIN_W_DP = 48f
        private const val MODE_STROKE_DP = 1.5f

        private const val SLOT_H_DP = 40f
        private const val SLOT_RADIUS_DP = 10f
        private const val SLOT_PAD_DP = 10f
        private const val DIVIDER_DP = 20f
        private const val CIRCLE_DP = 40f
        private const val LOCK_DP = 10f

        /** The panel's text action ([panelAction]): 36 dp tall, 12 dp padding at each side, a 48 dp touch target at least. */
        private const val ACTION_H_DP = 36f
        private const val ACTION_PAD_DP = 12f
        private const val ACTION_MIN_DP = 48f

        /** The Write pill: 89 x 36 dp (wider when its label needs it), a sparkles mark of 18 dp and its label. */
        const val WRITE_W_DP = 89f
        const val WRITE_H_DP = 36f
        /** The smallest gap between bar buttons that still lets the Translate pill show its label (48 dp icon targets). */
        private const val TRANSLATE_PILL_MIN_GAP_DP = 4f
        private const val WRITE_ICON_DP = 18f
        private const val WRITE_GAP_DP = 4f
        private const val WRITE_PAD_DP = 12f

        /** The brand AI gradient (ai/start to ai/end of the Light theme): the same in every keyboard theme. */
        const val WRITE_START: Int = 0xFF7F56F5.toInt()
        const val WRITE_END: Int = 0xFFE255C4.toInt()
        private const val WRITE_TEXT: Int = 0xFFFFFFFF.toInt()
        private const val PRESS_SHADE: Int = 0x26000000
    }
}
