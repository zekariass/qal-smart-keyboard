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

    /** A vertical scroll view whose content fills the width. */
    fun scroll(content: View): ScrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        isFillViewport = false
        addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
}
