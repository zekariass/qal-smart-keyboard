package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.toolbar.EmptyStateAction
import com.qalsmartkeyboard.ime.toolbar.KeyboardEmptyState
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIconDrawable

/**
 * The icons of the AI panels, as [ToolIcon]s of the keyboard's own family (ADR 0053), so a panel's icons match the bar and
 * the tools grid and take the theme's colours at draw time.
 */
object AiIcons {
    val TRANSLATE = ToolIcon.TRANSLATE
    val EXPLAIN = ToolIcon.EXPLAIN
    val GRAMMAR = ToolIcon.GRAMMAR
    val REWRITE = ToolIcon.REWRITE
    val PROFESSIONAL = ToolIcon.PROFESSIONAL
    val SIMPLIFY = ToolIcon.SIMPLIFY
    val REPLY = ToolIcon.REPLY
    val SUMMARIZE = ToolIcon.SUMMARIZE
    val FORMAT = ToolIcon.FORMAT
    val PASTE = ToolIcon.CLIPBOARD
    val COPY = ToolIcon.COPY
    val EMAIL = ToolIcon.EMAIL
    val REFRESH = ToolIcon.REFRESH
    val BACK = ToolIcon.BACK
    val SWAP = ToolIcon.SWAP
    val INSERT = ToolIcon.ENTER
    val CLOSE = ToolIcon.CLOSE
    val OPEN = ToolIcon.EXTERNAL
    val LOCK = ToolIcon.LOCK
    val ASSIST = ToolIcon.ASSIST
    val EDIT = ToolIcon.REWRITE
    val KEYBOARD = ToolIcon.KEYBOARD
    val CHECK = ToolIcon.CHECK

    fun of(action: AiAssistAction): ToolIcon = when (action) {
        AiAssistAction.TRANSLATE -> TRANSLATE
        AiAssistAction.EXPLAIN -> EXPLAIN
        AiAssistAction.GRAMMAR -> GRAMMAR
        AiAssistAction.REWRITE -> REWRITE
        AiAssistAction.PROFESSIONAL -> PROFESSIONAL
        AiAssistAction.SIMPLIFY -> SIMPLIFY
        AiAssistAction.REPLY -> REPLY
        AiAssistAction.SUMMARIZE -> SUMMARIZE
        AiAssistAction.FORMAT -> FORMAT
    }
}

/**
 * The AI panels' view kit (ADR 0031): chips, buttons, cards and labels drawn with [theme]'s tokens (the pairs
 * `ThemeContrastTest` checks: key text on key fill, strip text and warn on the panel background, on-accent on accent,
 * key text on the pressed fill). Touch targets: buttons 48 dp, chips 40 dp. Every clickable view has the Button role.
 */
class AiUi(val context: Context, val theme: KeyboardTheme) {
    val d = context.resources.displayMetrics.density
    fun dp(v: Float) = (v * d).toInt()

    private val chipStroke get() = if (theme.hasBorder) theme.border else theme.special

    fun icon(glyph: ToolIcon, color: Int, sizeDp: Float = 18f): Drawable =
        ToolIconDrawable(context, glyph, color, dp(sizeDp)).also { it.setBounds(0, 0, dp(sizeDp), dp(sizeDp)) }

    fun column(padH: Float = 0f, padV: Float = 0f) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
    }

    fun row(gravity: Int = Gravity.CENTER_VERTICAL) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
    }

    /** A sideways-scrolling row (chips never truncate; the cut edge fades). */
    fun scrollRow(vararg views: View): HorizontalScrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(20f))
        val inner = row()
        views.forEach { inner.addView(it) }
        addView(inner)
    }

    /** Text on the panel background. [secondary]: the hint colour (3:1); [warn]: the caution colour. */
    fun label(text: CharSequence, sizeSp: Float = 13f, secondary: Boolean = false, warn: Boolean = false, bold: Boolean = false) =
        TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(if (warn) theme.warn else if (secondary) theme.hintText else theme.stripText)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    /** A rounded card on the key fill (text inside uses [onCard]). */
    fun card(selected: Boolean = false): LinearLayout = column(12f, 8f).apply {
        background = GradientDrawable().apply {
            cornerRadius = 12f * d
            setColor(if (selected) theme.pressed else theme.key)
            if (selected) setStroke(dp(2f), theme.accentText) else if (theme.hasBorder) setStroke(dp(1f), theme.border)
        }
    }

    fun onCard(text: CharSequence, sizeSp: Float = 15f, secondary: Boolean = false, bold: Boolean = false, maxLines: Int = Int.MAX_VALUE) =
        TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(if (secondary) theme.hintText else theme.keyText)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            this.maxLines = maxLines
            if (maxLines != Int.MAX_VALUE) ellipsize = TextUtils.TruncateAt.END
        }

    /** A chip (40 dp): optional icon, selected state, a lock for plan-gated actions. */
    fun chip(
        text: CharSequence,
        glyph: ToolIcon? = null,
        selected: Boolean = false,
        enabled: Boolean = true,
        locked: Boolean = false,
        accented: Boolean = false,
        description: CharSequence? = null,
        click: () -> Unit,
    ): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        // [accented] marks a suggested action (not a toggle state): the accent colour on the text and the ring.
        val fg = when {
            !enabled -> theme.hintText
            accented -> theme.accentText
            else -> theme.keyText
        }
        setTextColor(fg)
        gravity = Gravity.CENTER
        maxLines = 1
        minHeight = dp(40f)
        minimumHeight = dp(40f)
        setPadding(dp(12f), 0, dp(14f), 0)
        compoundDrawablePadding = dp(6f)
        val start = glyph?.let { icon(it, fg, 18f) }
        val end = if (locked) icon(AiIcons.LOCK, theme.hintText, 14f) else null
        setCompoundDrawables(start, null, end, null)
        background = GradientDrawable().apply {
            cornerRadius = 20f * d
            setColor(if (selected) theme.pressed else theme.key)
            setStroke(
                dp(if (selected || accented) 2f else 1f),
                if (selected || (accented && enabled)) theme.accentText else chipStroke,
            )
        }
        isEnabled = enabled
        isClickable = enabled
        isSelected = selected
        contentDescription = description ?: text
        setOnClickListener { click() }
        asButton(this, selected)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(3f), dp(3f), dp(3f), dp(3f))
        }
    }

    /**
     * The plans link as a chip that stands out ("See plans" beside the usage pill): the accent fill, bold text in the
     * on-accent colour and a crown, so it reads as the way to more AI rather than one more option.
     */
    fun plansChip(text: CharSequence, click: () -> Unit): TextView = chip(text, glyph = ToolIcon.CROWN, click = click).apply {
        setTextColor(theme.onAccent)
        typeface = Typeface.DEFAULT_BOLD
        setCompoundDrawables(icon(ToolIcon.CROWN, theme.onAccent, 18f), null, null, null)
        background = GradientDrawable().apply {
            cornerRadius = 20f * d
            setColor(theme.accent)
        }
    }

    /** A 48 dp button: [primary] on the accent fill, else on the key fill. */
    fun button(
        text: CharSequence,
        glyph: ToolIcon? = null,
        primary: Boolean = false,
        enabled: Boolean = true,
        description: CharSequence? = null,
        click: () -> Unit,
    ): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        val fg = when {
            !enabled -> theme.hintText
            primary -> theme.onAccent
            else -> theme.keyText
        }
        setTextColor(fg)
        gravity = Gravity.CENTER
        maxLines = 1
        minHeight = dp(48f)
        minimumHeight = dp(48f)
        setPadding(dp(16f), 0, dp(16f), 0)
        compoundDrawablePadding = dp(8f)
        setCompoundDrawables(glyph?.let { icon(it, fg, 20f) }, null, null, null)
        background = GradientDrawable().apply {
            cornerRadius = 24f * d
            setColor(if (primary && enabled) theme.accent else theme.key)
            if (!primary || !enabled) setStroke(dp(1f), chipStroke)
        }
        isEnabled = enabled
        isClickable = enabled
        contentDescription = description ?: text
        setOnClickListener { click() }
        asButton(this, null)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(4f), dp(4f), dp(4f), dp(4f))
        }
    }

    /** A 48 dp round icon button on the panel background. [enabled] dims the icon and disables tapping. */
    fun iconButton(glyph: ToolIcon, description: CharSequence, enabled: Boolean = true, click: () -> Unit): View = TextView(context).apply {
        val size = dp(48f)
        minWidth = size
        minHeight = size
        gravity = Gravity.CENTER
        setCompoundDrawables(icon(glyph, if (enabled) theme.stripText else theme.hintText, 22f), null, null, null)
        setPadding(dp(13f), 0, dp(13f), 0)
        contentDescription = description
        isEnabled = enabled
        isClickable = enabled
        isFocusable = enabled
        if (enabled) setOnClickListener { click() }
        asButton(this, null)
        layoutParams = LinearLayout.LayoutParams(size, size)
    }

    /** A tappable text field (the keys type into it after the tap): a card with a label, the text or a hint, and a count. */
    fun field(
        label: CharSequence,
        text: String,
        hint: CharSequence,
        count: CharSequence?,
        over: Boolean,
        maxLines: Int,
        description: CharSequence,
        click: () -> Unit,
    ): LinearLayout = card().apply {
        val head = row()
        head.addView(onCard(label, 12f, secondary = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (count != null) {
            // Over the limit: the count turns bold in the full text colour (the reason is shown under the card in the caution colour).
            head.addView(onCard(count, 12f, secondary = !over, bold = over))
        }
        addView(head)
        addView(
            onCard(if (text.isEmpty()) hint else text, 15f, secondary = text.isEmpty(), maxLines = maxLines).apply {
                setPadding(0, dp(2f), 0, 0)
            },
        )
        isClickable = true
        isFocusable = true
        minimumHeight = dp(48f)
        contentDescription = description
        setOnClickListener { click() }
        asButton(this, null)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(4f), 0, dp(4f))
        }
    }

    fun spacer(hDp: Float) = View(context).apply { layoutParams = LinearLayout.LayoutParams(1, dp(hDp)) }

    /** Gives a clickable view the Button role (and a checked state for toggles) for accessibility services. */
    fun asButton(v: View, checked: Boolean?) {
        ViewCompat.setAccessibilityDelegate(
            v,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    if (checked != null) {
                        info.isCheckable = true
                        info.isChecked = checked
                    }
                }
            },
        )
    }

    /**
     * An action chip of the Write with AI panel (U2.1 A): the label, a gold crown after it when the plan does not include
     * the action ([pro], the tools hub's Pro marker) and an accent dot before it when its task holds a kept session
     * ([live], ADR 0052). TalkBack hears "…, Pro" and "…, in progress".
     */
    fun actionChip(text: CharSequence, description: CharSequence, pro: Boolean, live: Boolean, click: () -> Unit): TextView =
        chip(text, description = description, click = click).apply {
            val dot = if (live) DotDrawable(theme.accent, dp(8f)).also { it.setBounds(0, 0, dp(8f), dp(8f)) } else null
            val crown = if (pro) ProCrownDrawable(context, theme.key, dp(18f)).also { it.setBounds(0, 0, dp(18f), dp(18f)) } else null
            setCompoundDrawables(dot, null, crown, null)
            var name = description.toString()
            if (live) name = context.getString(com.qalsmartkeyboard.ime.R.string.ai_tile_in_progress, name)
            if (pro) name = context.getString(com.qalsmartkeyboard.ime.R.string.tool_pro, name)
            contentDescription = name
        }

    /** The usage pill ("18 left today"): accent text on the key fill, a rounded capsule; read as plain text. */
    fun pill(text: CharSequence, warn: Boolean = false): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (warn) theme.keyText else theme.accentText)
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        background = GradientDrawable().apply {
            cornerRadius = 12f * d
            setColor(theme.key)
            if (warn) setStroke(dp(1f), theme.keyText) else if (theme.hasBorder) setStroke(dp(1f), theme.border)
        }
        ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
    }

    /** The header's AI mark: the gradient disc with sparkles (decorative). */
    fun sparkle(sizeDp: Float = 28f): View = View(context).apply {
        background = SparkleBadgeDrawable(context, dp(sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply { marginEnd = dp(8f) }
    }

    /** A row label above a chip row ("FIX TEXT"): small caps in the hint colour, a heading for TalkBack. */
    fun rowLabel(text: CharSequence): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(theme.hintText)
        typeface = Typeface.DEFAULT_BOLD
        isAllCaps = true
        letterSpacing = 0.06f
        setPadding(dp(4f), dp(6f), dp(4f), 0)
        ViewCompat.setAccessibilityHeading(this, true)
    }

    /** The original, quoted (U2.1 B): a thin bar at the start and the text in the hint colour, at most [lines] lines. */
    fun quote(text: CharSequence, lines: Int = 2): LinearLayout = row(Gravity.TOP).apply {
        addView(View(context).apply { setBackgroundColor(theme.hintText) }, LinearLayout.LayoutParams(dp(2f), ViewGroup.LayoutParams.MATCH_PARENT))
        addView(
            label(text, 13f, secondary = true).apply {
                maxLines = lines
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(10f), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
    }

    /**
     * A two-way switch (Result | Show changes, U2.1 C): two chips side by side, the chosen one selected; each says its
     * state to TalkBack (checkable). [onSelect] gets the index tapped.
     */
    fun segmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout = row().apply {
        labels.forEachIndexed { i, l -> addView(chip(l, selected = i == selected) { if (i != selected) onSelect(i) }) }
    }

    /**
     * A full-panel state's message (U2.1 E): the AI mark, [title] in bold and [body] under it, centred. The buttons go in
     * the panel's fixed footer.
     */
    fun stateMessage(title: CharSequence, body: CharSequence?, compact: Boolean = false): LinearLayout = column(8f, if (compact) 4f else 10f).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        if (!compact) addView(sparkle(36f).apply { (layoutParams as LinearLayout.LayoutParams).apply { marginEnd = 0; bottomMargin = dp(8f) } })
        addView(
            label(title, 16f, bold = true).apply {
                gravity = Gravity.CENTER
                ViewCompat.setAccessibilityHeading(this, true)
                ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
            },
        )
        if (body != null) addView(label(body, 13f, secondary = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(4f), 0, 0) })
    }

    /**
     * An [AiStateCopy] with [AiStateCopy.emptyStyle] (signed out, offline) as the keyboard's empty state (U5.3): the glyph in
     * a circle, the title, the body and the state's buttons in the view itself. [onAction] gets the button tapped (the
     * panel opens the app, retries or closes). The first action is the filled one, a second one is the quiet "Not now".
     */
    fun emptyState(state: AiStateCopy, compact: Boolean = false, haptics: () -> Boolean = { false }, onAction: (AiStateAction) -> Unit): KeyboardEmptyState =
        KeyboardEmptyState(context).apply {
            this.haptics = haptics
            fun button(a: AiStateAction) = EmptyStateAction(a.label, tag = if (a.dismiss) "ai:dismiss" else if (a.retry) "ai:retry" else "ai:link") { onAction(a) }
            bind(
                theme, state.icon, state.title, state.body,
                primary = state.actions.firstOrNull()?.let(::button),
                secondary = state.actions.getOrNull(1)?.let(::button),
                compact = compact,
            )
        }

    /** A vertical scroll view whose content fills the width. */
    fun scroll(content: View): ScrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        isFillViewport = false
        addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
}
