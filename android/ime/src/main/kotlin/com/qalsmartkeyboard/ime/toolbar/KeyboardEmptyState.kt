package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.theme.KeyboardTheme

/** One button of a [KeyboardEmptyState]: its [label], an optional glyph before it, a [tag] for tests and what it does. */
class EmptyStateAction(val label: CharSequence, val icon: ToolIcon? = null, val tag: String? = null, val onClick: () -> Unit)

/**
 * The keyboard's empty and error state (U5.3, Figma `35:605`): every state says what happened ([title]), what still works
 * ([body]) and offers one next step ([primary], with at most one quiet [secondary] beside it). An icon sits in a tinted
 * circle above the words. It draws on the keyboard's own surface: the circle is the key fill, the glyph and the quiet button
 * the accent text, the title the strip text, the body the hint text, the filled button the accent with its on-accent text,
 * so every theme keeps the contrast `ThemeContrastTest` checks for those pairs.
 *
 * The same view serves the AI panels (signed out, offline, daily limit, update), the clipboard, the voice panel without the
 * microphone permission and the locked passwords strip. [compact] lays it out as a strip (circle, words and the button side
 * by side) for the places that must stay short: the passwords strip above the keys and a landscape key area.
 *
 * It never sees user text and logs nothing. Buttons are at least 48 dp high and carry the Button role for TalkBack.
 */
class KeyboardEmptyState(context: Context) : LinearLayout(context) {
    /** Whether a tap gives haptic feedback (the keys' setting). */
    var haptics: () -> Boolean = { false }

    /** The circle with the glyph, the title, the body and the two buttons of the last [bind] (tests); null when absent. */
    var circleView: View? = null
        private set
    var titleView: TextView? = null
        private set
    var bodyView: TextView? = null
        private set
    var primaryButton: TextView? = null
        private set
    var secondaryButton: TextView? = null
        private set

    /** The glyph of the last [bind] (tests). */
    var icon: ToolIcon? = null
        private set

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    fun bind(
        theme: KeyboardTheme,
        icon: ToolIcon,
        title: CharSequence?,
        body: CharSequence?,
        primary: EmptyStateAction? = null,
        secondary: EmptyStateAction? = null,
        compact: Boolean = false,
    ) {
        removeAllViews()
        this.icon = icon
        titleView = null
        bodyView = null
        primaryButton = null
        secondaryButton = null
        val circle = circle(theme, icon, if (compact) 40f else 52f).also { circleView = it }
        val titleText = title?.let { title(theme, it, compact) }?.also { titleView = it }
        val bodyText = body?.let { body(theme, it, compact) }?.also { bodyView = it }
        val main = primary?.let { button(theme, it, filled = true, compact = compact) }?.also { primaryButton = it }
        val quiet = secondary?.let { button(theme, it, filled = false, compact = compact) }?.also { secondaryButton = it }
        if (compact) {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            addView(circle, LayoutParams(dp(40f), dp(40f)))
            val words = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(12f), 0, dp(10f), 0)
            }
            titleText?.let { words.addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            bodyText?.let { words.addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            quiet?.let { words.addView(it, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            addView(words, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            main?.let { addView(it, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            background = GradientDrawable().apply {
                cornerRadius = 16f * d
                setColor(theme.key)
                if (theme.hasBorder) setStroke(dp(theme.borderWidthDp).coerceAtLeast(1), theme.border)
            }
        } else {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = null
            addView(circle, LayoutParams(dp(52f), dp(52f)).apply { bottomMargin = dp(10f) })
            titleText?.let { addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            bodyText?.let { addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) }) }
            if (main != null || quiet != null) {
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER
                }
                main?.let { row.addView(it, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
                quiet?.let { row.addView(it, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4f) }) }
                addView(row, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) })
            }
        }
    }

    /** The glyph in a circle on the key fill (decorative: the title says it all). */
    private fun circle(theme: KeyboardTheme, glyph: ToolIcon, sizeDp: Float): View = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(theme.key)
            if (theme.hasBorder) setStroke(dp(theme.borderWidthDp).coerceAtLeast(1), theme.border)
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(
            object : View(context) {
                private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(canvas: Canvas) {
                    ToolIcons.draw(context, canvas, glyph, width / 2f, height / 2f, sizeDp * 0.46f * d, theme.accentText, paint)
                }
            }.apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
    }

    private fun title(theme: KeyboardTheme, text: CharSequence, compact: Boolean) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 15f else 16f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(theme.stripText)
        gravity = if (compact) Gravity.START else Gravity.CENTER
        ViewCompat.setAccessibilityHeading(this, true)
        ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
    }

    private fun body(theme: KeyboardTheme, text: CharSequence, compact: Boolean) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(theme.hintText)
        gravity = if (compact) Gravity.START else Gravity.CENTER
        if (!compact) setPadding(dp(8f), 0, dp(8f), 0)
    }

    /** A 48 dp button: filled in the accent, or a quiet accent-text one (no fill). */
    private fun button(theme: KeyboardTheme, action: EmptyStateAction, filled: Boolean, compact: Boolean): TextView = TextView(context).apply {
        text = action.label
        action.tag?.let { tag = it }
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        val fg = if (filled) theme.onAccent else theme.accentText
        setTextColor(fg)
        gravity = Gravity.CENTER
        maxLines = 1
        // The quiet link in a strip is 40 dp (it shares the strip's height with the words); every other button is 48 dp.
        val high = if (compact && !filled) 40f else 48f
        minHeight = dp(high)
        minimumHeight = dp(high)
        minWidth = dp(48f)
        setPadding(dp(if (action.icon != null) 14f else if (compact && !filled) 4f else 18f), 0, dp(if (compact && !filled) 4f else 18f), 0)
        compoundDrawablePadding = dp(7f)
        setCompoundDrawables(
            action.icon?.let { glyph -> ToolIconDrawable(context, glyph, fg, dp(17f)).also { it.setBounds(0, 0, dp(17f), dp(17f)) } },
            null, null, null,
        )
        background = if (filled) {
            ripple(theme, GradientDrawable().apply { setColor(theme.accent); cornerRadius = 21f * d })
        } else {
            ripple(theme, GradientDrawable().apply { setColor(android.graphics.Color.TRANSPARENT); cornerRadius = 21f * d })
        }
        contentDescription = action.label
        isClickable = true
        isFocusable = true
        setOnClickListener {
            if (haptics()) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            action.onClick()
        }
        ViewCompat.setAccessibilityDelegate(
            this,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            },
        )
    }

    private fun ripple(theme: KeyboardTheme, content: GradientDrawable): RippleDrawable {
        val mask = GradientDrawable().apply {
            cornerRadius = 21f * d
            setColor(android.graphics.Color.WHITE)
        }
        val a = (android.graphics.Color.alpha(theme.pressed) * 0.55f).toInt()
        val c = android.graphics.Color.argb(a, android.graphics.Color.red(theme.pressed), android.graphics.Color.green(theme.pressed), android.graphics.Color.blue(theme.pressed))
        return RippleDrawable(ColorStateList.valueOf(c), content, mask)
    }
}
