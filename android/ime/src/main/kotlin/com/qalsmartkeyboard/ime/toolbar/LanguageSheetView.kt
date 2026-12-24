package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.qalsmartkeyboard.ime.FidelVariant
import com.qalsmartkeyboard.ime.InputModeChoice
import com.qalsmartkeyboard.ime.KeyLayoutChoice
import com.qalsmartkeyboard.ime.LanguageCatalog
import com.qalsmartkeyboard.ime.LanguageRow
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.LayoutKind
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog

/**
 * The chip's name of an input mode (U1.2): Phonetic, the Fidel grid's way of typing, Qubee, English's key arrangement
 * ([latin]: QWERTY, Dvorak, ...), or ABC. Layout names are proper names and stay untranslated.
 */
fun inputModeName(c: Context, m: InputModeChoice, latin: LatinLayout = LatinLayout.DEFAULT): String = when (m.kind) {
    LayoutKind.PHONETIC -> c.getString(R.string.lang_mode_phonetic)
    LayoutKind.FIDEL -> m.variant?.let { layoutName(c, KeyLayoutChoice.Fidel(it)) } ?: c.getString(R.string.kb_spoken_fidel)
    LayoutKind.ENGLISH -> latin.label
    LayoutKind.ABC -> "ABC"
    else -> LanguageCatalog.kindLabel(m.kind)
}

/** The spoken name of an input mode: as [inputModeName], ABC said as "ABC Latin". */
fun spokenInputMode(c: Context, m: InputModeChoice, latin: LatinLayout = LatinLayout.DEFAULT): String =
    if (m.kind == LayoutKind.ABC) c.getString(R.string.kb_spoken_abc_latin) else inputModeName(c, m, latin)

/** A short example of how an input mode types (the same in every UI language: it shows the scripts themselves). */
fun inputModeExample(m: InputModeChoice): String = when (m.kind) {
    LayoutKind.PHONETIC -> "selam → ሰላም"
    LayoutKind.FIDEL -> layoutPreview(KeyLayoutChoice.Fidel(m.variant ?: FidelVariant.DEFAULT))
    else -> ""
}

/**
 * The line under a language's name saying how it types (Figma page 04, frame 5): am/ti "Phonetic · selam → ሰላም", the Fidel
 * grid's way with its example, ABC (any language) "ABC · Latin letters as typed"; Latin languages their key arrangement and whether
 * autocorrection is on ("QWERTY · autocorrect on", the user's setting); Arabic its letters.
 */
fun languageDescription(c: Context, row: LanguageRow): String {
    val m = row.mode
    return when {
        m.kind == LayoutKind.ABC -> "ABC · " + c.getString(R.string.lang_desc_abc)
        m.kind == LayoutKind.PHONETIC || m.kind == LayoutKind.FIDEL -> inputModeName(c, m) + " · " + inputModeExample(m)
        m.kind == LayoutKind.ARABIC -> c.getString(R.string.kb_spoken_arabic_keys)
        else -> c.getString(if (row.autocorrect) R.string.lang_desc_autocorrect_on else R.string.lang_desc_autocorrect_off, row.latin.label)
    }
}

/**
 * The language & typing sheet (ADR 0053 §3, step U1.2; Figma page 04, frame 5), opened by the globe's long press and the
 * Tools hub's Writing mode tile. It takes the key area at the keyboard's height like the other tool panels; the bar shows
 * the back arrow, the title and "Manage" (the companion app's Languages page).
 *
 * One row per active language: a round badge with its first letter in its own script, the native name with the English
 * name beside it, and a line saying how it types ([languageDescription]). The current language is selected (an accent
 * outline and a check). A tap on a row switches to that language and closes the sheet ([onChoose]). Rows with more than
 * one input mode carry a mode chip naming it (am/ti: Phonetic, Fidel, ABC; om: Qubee ⇄ ABC; en: QWERTY ⇄ ABC); a tap on
 * it moves to the next one ([onCycleMode]), the sheet stays open and shows it.
 *
 * Plain Views. TalkBack: each row is one radio-button node ("አማርኛ, Amharic, Phonetic · selam → ሰላም", checked when it is
 * the current language); the chip is its own button ("Writing mode: Phonetic", action "Change writing mode"). Text is in
 * sp and wraps, so it scales to 200%; rows and the chip are at least 48 dp tall. Colours: theme tokens only.
 */
class LanguageSheetView(context: Context) : FrameLayout(context) {
    /** The height to take: the key area's, so the keyboard does not change size. */
    var heightProvider: () -> Int = { 0 }

    /** The rows to show (read on every [render]). */
    var rows: () -> List<LanguageRow> = { emptyList() }

    /** A language row was tapped. */
    var onChoose: (String) -> Unit = {}

    /** The mode chip of a language's row was tapped. */
    var onCycleMode: (String) -> Unit = {}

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

    /** The rows shown by the last [render], in order (tests). */
    var shown: List<LanguageRow> = emptyList()
        private set

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8f), dp(4f), dp(8f), dp(6f))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(24f))
        addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    init {
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    /** The row of [language] in the current list, or null. */
    fun rowFor(language: String): View? = content.findViewWithTag(ROW_TAG + language)

    /** The mode chip of [language]'s row, or null (no chip: om, en, ar). */
    fun chipFor(language: String): TextView? = content.findViewWithTag(CHIP_TAG + language)

    /**
     * Rebuilds the list from [rows] and the theme. Called when the sheet opens, when the theme changes and after the chip
     * changed a mode. Keeps the scroll position, so a chip tap low in a long list does not jump.
     */
    fun render() {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        content.removeAllViews()
        shown = rows()
        for (r in shown) {
            content.addView(row(r), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4f) })
        }
    }

    /** Back to the top (a fresh open). */
    fun resetScroll() = scroll.scrollTo(0, 0)

    /** The accent at about 15% over the board, the soft fill of the selected row, its badge and the chip. */
    private val accentSoft: Int get() = (theme.accent and 0x00FFFFFF) or SOFT_ALPHA

    private fun rounded(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radiusDp * d
        setColor(color)
        if (stroke != null) setStroke(dp(1.5f).coerceAtLeast(1), stroke)
    }

    private fun row(r: LanguageRow): View {
        val description = languageDescription(context, r)
        val radius = theme.cornerRadiusDp.coerceAtLeast(8f) + 4f
        val v = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            tag = ROW_TAG + r.language
            isClickable = true
            isFocusable = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), rounded(theme.pressed, radius))
                addState(intArrayOf(), if (r.current) rounded(accentSoft, radius, theme.accent) else rounded(0, radius))
            }
            contentDescription = context.getString(
                R.string.lang_row_spoken,
                context.getString(R.string.lang_row_spoken, LanguageCatalog.displayName(r.language), LanguageCatalog.englishName(r.language)),
                description,
            )
            setOnClickListener {
                if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onChoose(r.language)
            }
        }
        // The badge: the language's first letter on a circle (accent-soft for the current language).
        v.addView(
            TextView(context).apply {
                text = LanguageCatalog.badge(r.language)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (r.current) theme.accentText else theme.keyText)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (r.current) accentSoft else theme.key)
                }
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(12f) },
        )
        // The native name first, the English name beside it (wrapping under it when the text is large), then how it types.
        val names = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        names.addView(label(LanguageCatalog.displayName(r.language), 16f, theme.keyText, bold = true))
        names.addView(
            label(LanguageCatalog.englishName(r.language), 13f, theme.hintText),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6f) },
        )
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(names, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        texts.addView(label(description, 13f, theme.hintText, lines = 2))
        v.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (r.modes.isNotEmpty()) v.addView(chip(r), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
        v.addView(Check(context, r.current), LinearLayout.LayoutParams(dp(24f), dp(24f)).apply { marginStart = dp(8f) })
        ViewCompat.setAccessibilityDelegate(
            v,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = r.current
                }
            },
        )
        return v
    }

    /**
     * The mode chip: the input mode's name and a chevron on an accent-soft pill 28 dp tall, inside a 48 dp touch target.
     * TalkBack: "Writing mode: Phonetic", action "Change writing mode".
     */
    private fun chip(r: LanguageRow): TextView = TextView(context).apply {
        val name = inputModeName(context, r.mode, r.latin)
        text = name
        tag = CHIP_TAG + r.language
        gravity = Gravity.CENTER
        maxLines = 1
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(theme.accentText)
        minHeight = dp(48f)
        minimumHeight = dp(48f)
        setPadding(dp(10f), 0, dp(8f), 0)
        val vInset = dp(10f)
        background = StateListDrawable().apply {
            // DrawnInset: a plain inset drawable's insets would replace the side padding above.
            addState(intArrayOf(android.R.attr.state_pressed), DrawnInset(rounded(theme.pressed, 14f), 0, vInset, 0, vInset))
            addState(intArrayOf(), DrawnInset(rounded(accentSoft, 14f), 0, vInset, 0, vInset))
        }
        setCompoundDrawablesRelative(null, null, Chevron(theme.accentText, dp(14f)), null)
        compoundDrawablePadding = dp(2f)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.top_bar_mode, spokenInputMode(context, r.mode, r.latin))
        setOnClickListener {
            if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onCycleMode(r.language)
            // The rows are rebuilt with the new mode; TalkBack hears it and stays on the (new) chip.
            render()
            chipFor(r.language)?.let { c ->
                c.announceForAccessibility(c.contentDescription)
                c.performAccessibilityAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS, null)
            }
        }
        ViewCompat.setAccessibilityDelegate(
            this,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    info.addAction(AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_CLICK, context.getString(R.string.top_bar_mode_change)))
                }
            },
        )
    }

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false, lines: Int = 1) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The current row's check mark in the accent colour; nothing on the other rows. */
    private inner class Check(context: Context, private val on: Boolean) : View(context) {
        private val icon = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            if (!on) return
            ToolIcons.draw(context, canvas, ToolIcon.CHECK, width / 2f, height / 2f, width * 0.85f, theme.accentText, icon, strokeScale = 1.2f)
        }
    }

    /** A small chevron pointing down (the chip opens a choice), drawn as two strokes; the path is built once per size. */
    private class Chevron(color: Int, private val size: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = size / 8f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path().apply {
            moveTo(size * 0.25f, size * 0.38f)
            lineTo(size * 0.5f, size * 0.63f)
            lineTo(size * 0.75f, size * 0.38f)
        }

        init {
            setBounds(0, 0, size, size)
        }

        override fun getIntrinsicWidth() = size
        override fun getIntrinsicHeight() = size
        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.drawPath(path, paint)
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private companion object {
        const val DEFAULT_HEIGHT_DP = 260f
        const val ROW_TAG = "language:"
        const val CHIP_TAG = "mode:"
        const val SOFT_ALPHA: Int = 0x26000000
    }
}
