package com.qalsmartkeyboard.ime.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIcons

/**
 * The strip shown in the bar's place while the keys type into one of the keyboard's own fields (ADR 0038): the AI
 * panels' fields ("Type it", ADR 0031 §4) and Word Art's text (ADR 0030). The keys stay below it, so the field is never
 * hidden behind them. It holds a [KeyboardTextField] (the field's name and count, or the action row; two lines of
 * editable text with a caret), a microphone that dictates into the field at the cursor ([onMic], shown while [micShown]),
 * and Done. A fixed [HEIGHT_DP], so typing, selecting or dictating never resizes the keyboard.
 */
open class EditorStrip(context: Context, private val compact: Boolean = false) : LinearLayout(context) {
    val field = KeyboardTextField(context).apply {
        fixedSlot = !compact
        fillHeight = true
        editor.maxLines = if (compact) 1 else 4
        editor.minLines = 1
        if (compact) {
            // ADR 0052: one line in the bar's own height; the field's name is its hint, there is no label or action row.
            actionsEnabled = false
            editor.textSizeSp = 15f
            editor.setPadding((4f * resources.displayMetrics.density).toInt(), (2f * resources.displayMetrics.density).toInt(), (4f * resources.displayMetrics.density).toInt(), (2f * resources.displayMetrics.density).toInt())
        }
    }

    /** Done: the service commits the open composition into the field, then ends typing. */
    var onDone: () -> Unit = {}

    /** The microphone: dictation into this field starts (or stops). */
    var onMic: () -> Unit = {}

    var micShown: Boolean = false
        set(value) {
            field = value
            mic.visibility = if (value) VISIBLE else GONE
        }

    /** The microphone shows the listening state (dictation into this field is running). */
    var micActive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            mic.active = value
            mic.contentDescription = context.getString(if (value) R.string.editor_dictate_stop else R.string.editor_dictate)
            ViewCompat.setStateDescription(mic, if (value) context.getString(R.string.voice_listening_short) else null)
        }

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            restyle()
        }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val count = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        gravity = Gravity.CENTER
        setPadding(dp(4f), 0, dp(4f), 0)
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val box = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(10f), 0, dp(6f), 0)
        if (compact) setPadding(dp(8f), 0, dp(2f), 0)
        addView(field, LayoutParams(if (compact) 0 else LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, if (compact) 1f else 0f))
        if (compact) {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(count, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
    }

    private val mic = MicButton(context).apply {
        contentDescription = context.getString(R.string.editor_dictate)
        isClickable = true
        isFocusable = true
        visibility = GONE
        setOnClickListener { onMic() }
        asButton(this)
    }

    /** The button's label ("Done"; the translate strip says "Translate" while there is text to send). */
    var doneText: CharSequence
        get() = done.text
        set(value) {
            if (done.text.toString() == value.toString()) return
            done.text = value
            done.contentDescription = value
        }

    /** A small count after the text (compact strips: shown near the limit); null hides it. */
    var countText: CharSequence? = null
        set(value) {
            if (field?.toString() == value?.toString()) return
            field = value
            count.text = value
            count.visibility = if (value.isNullOrEmpty()) GONE else VISIBLE
        }

    /** The count is past the limit: caution colour. */
    var countWarn: Boolean = false
        set(value) {
            field = value
            count.setTextColor(if (value) theme.warn else theme.hintText)
        }

    private val done = TextView(context).apply {
        text = context.getString(R.string.wordart_done)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        minWidth = dp(64f)
        setPadding(dp(14f), 0, dp(14f), 0)
        contentDescription = context.getString(R.string.ai_typing_done)
        isClickable = true
        isFocusable = true
        setOnClickListener { onDone() }
        asButton(this)
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (compact) {
            // One row in the bar's height: the field, the microphone and the button side by side.
            setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
            addView(box, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4f) })
            addView(mic, LayoutParams(dp(44f), LayoutParams.MATCH_PARENT))
            addView(done, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        } else {
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            addView(box, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(6f) })
            val side = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(mic, LayoutParams(dp(48f), dp(44f)).apply { bottomMargin = dp(4f) })
                addView(done, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44f)))
            }
            addView(side, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        restyle()
    }

    private fun restyle() {
        val t = theme
        setBackgroundColor(t.stripBg)
        box.background = GradientDrawable().apply {
            setColor(t.key)
            cornerRadius = 14f * d
            if (t.hasBorder) setStroke(dp(1f), t.border)
        }
        field.theme = t
        done.background = GradientDrawable().apply { setColor(t.accent); cornerRadius = 22f * d }
        done.setTextColor(t.onAccent)
        count.setTextColor(if (countWarn) t.warn else t.hintText)
        mic.iconColor = t.stripText
        mic.activeFill = t.accent
        mic.activeColor = t.onAccent
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(if (compact) compactHeightPx() else dp(HEIGHT_DP), MeasureSpec.EXACTLY))
    }

    /** The compact strip is exactly the bar's height ([KeyboardMetrics.barHeightDp]), so a field never adds height. */
    private fun compactHeightPx(): Int {
        val c = resources.configuration
        return Math.round(com.qalsmartkeyboard.ime.KeyboardMetrics.barHeightDp(c.screenWidthDp, c.screenHeightDp) * d)
    }

    private fun asButton(v: View) = ViewCompat.setAccessibilityDelegate(
        v,
        object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        },
    )

    /** The keyboard's microphone icon; an accent disc behind it while listening. */
    internal class MicButton(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var iconColor = 0xFF000000.toInt()
        var activeFill = 0xFF1A73E8.toInt()
        var activeColor = 0xFFFFFFFF.toInt()
        var active = false
            set(value) {
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            val dd = resources.displayMetrics.density
            if (active) {
                paint.style = Paint.Style.FILL
                paint.color = activeFill
                canvas.drawCircle(width / 2f, height / 2f, 20f * dd, paint)
            }
            ToolIcons.draw(context, canvas, ToolIcon.MIC, width / 2f, height / 2f, 24f * dd, if (active) activeColor else iconColor, paint)
        }
    }

    internal val doneView: View get() = done
    internal val countView: TextView get() = count
    internal val micView: View get() = mic
    val editorView: EditorView get() = this.field.editor

    companion object {
        /** The strip's fixed height (dp): the name line or action row, then about two lines of text. */
        const val HEIGHT_DP = 104f
    }
}
