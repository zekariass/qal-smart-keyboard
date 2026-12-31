package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.utilities.CalcFailure
import com.qalsmartkeyboard.ime.utilities.CalcKey
import com.qalsmartkeyboard.ime.utilities.CalculatorController

/**
 * The calculator panel (T8.3, restyled in U2.7 after the Figma frame `20:1063`), opened by the Tools grid's "Calculator"
 * tile: at the top the expression over the live result (or the reason `=` failed) with the Insert pill at its end, under
 * it the pad in place of the keys. Digits are letter keys, operators function keys, `=` the accent key. Insert commits the
 * result to the field, Copy puts it on the clipboard. All arithmetic is keyboard-core's `calc_eval`; nothing is stored or sent.
 *
 * Pad: `7 8 9 ÷ C ⌫` / `4 5 6 × ( )` / `1 2 3 − % ^` / `0 . [Copy] + =`. Plain Views, theme tokens only, every button at
 * least 48dp with a spoken name. The design's five-column pad (`,` key, one `( )` key, no Clear, no power, no Copy) lacks
 * keys the calculator has, so the six columns stay; only the look and the display's place follow the frame.
 */
class CalculatorPanelView(context: Context) : UtilityPanelView(context) {
    var controller: CalculatorController = CalculatorController(onChanged = {})
        set(value) {
            field = value
            refresh()
        }

    /** Insert was tapped with this result. */
    var onInsert: (String) -> Unit = {}

    /** Copy was tapped with this result. */
    var onCopy: (String) -> Unit = {}

    private var expressionView: TextView? = null
    private var resultView: TextView? = null
    private var shownExpression: CharSequence = ""
    private var shownResult: CharSequence = ""

    /** The text of the expression line (tests). */
    val expressionText: CharSequence get() = shownExpression

    /** The text of the result / error line (tests). */
    val resultLine: CharSequence get() = shownResult

    /** The small line and the large line of the display as drawn (tests): the expression over the result, or "" over the expression. */
    internal val displayLines: Pair<CharSequence, CharSequence>
        get() = (expressionView?.text ?: "") to (resultView?.text ?: "")

    /** The large line's colour (tests): the caution colour while `=` failed. */
    internal val displayColor: Int get() = resultView?.currentTextColor ?: 0

    override fun build() {
        column.layoutDirection = View.LAYOUT_DIRECTION_LTR // the pad is a number pad: never mirrored (ADR 0032, Arabic)
        // The display: the expression small and right-aligned over the result (or, before there is one, the expression
        // itself in the large line), then the Insert pill. A number is read left to right even in an RTL UI language; the
        // calculator pad itself is not mirrored.
        val expr = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(theme.hintText)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            textDirection = View.TEXT_DIRECTION_LTR
        }
        val res = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(theme.stripText)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            textDirection = View.TEXT_DIRECTION_LTR
        }
        expressionView = expr
        resultView = res
        val lines = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(expr, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(res, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun s(id: Int) = context.getString(id)
        fun digit(n: Int) = button(n.toString(), n.toString(), sp = 22f) { controller.key(CalcKey.Digit(n)) }
        fun op(sym: Char, id: Int) = button(sym.toString(), s(id), PadStyle.SPECIAL, sp = 20f) { controller.key(CalcKey.Op(sym)) }

        val insert = insertPill()
        val display = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52f)
            setPadding(dp(8f), 0, 0, 0)
            addView(lines, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(insert, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginStart = dp(8f) })
        }
        column.addView(display, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4f) })

        val clear = button("C", s(R.string.calc_key_clear), PadStyle.SPECIAL, sp = 18f) { controller.key(CalcKey.Clear) }
        val open = button("(", s(R.string.calc_key_open), PadStyle.SPECIAL, sp = 20f) { controller.key(CalcKey.OpenParen) }
        val close = button(")", s(R.string.calc_key_close), PadStyle.SPECIAL, sp = 20f) { controller.key(CalcKey.CloseParen) }
        val pct = button("%", s(R.string.calc_key_percent), PadStyle.SPECIAL, sp = 18f) { controller.key(CalcKey.Percent) }
        val back = button("⌫", s(R.string.calc_key_backspace), PadStyle.SPECIAL, sp = 20f) { controller.key(CalcKey.Backspace) }
        val copy = button(s(R.string.util_copy), s(R.string.util_copy), PadStyle.SPECIAL, sp = 14f) { controller.resultText()?.let(onCopy) }
        val dot = button(".", s(R.string.calc_key_dot), sp = 22f) { controller.key(CalcKey.Dot) }
        val eq = button("=", s(R.string.calc_key_equals), PadStyle.ACCENT, sp = 22f) { controller.key(CalcKey.Equals) }
        // Four rows (device test 2026-11-24: the key area fits four 48dp pad rows with the display above them), the key gap
        // 6dp as on the keyboard; the rows share any spare height.
        fun cells(vararg v: View) = v.map { it to 1f }.toTypedArray()
        row(*cells(digit(7), digit(8), digit(9), op('÷', R.string.calc_key_divide), clear, back), gapDp = PAD_GAP_DP, bottomDp = PAD_GAP_DP)
        row(*cells(digit(4), digit(5), digit(6), op('×', R.string.calc_key_multiply), open, close), gapDp = PAD_GAP_DP, bottomDp = PAD_GAP_DP)
        row(*cells(digit(1), digit(2), digit(3), op('−', R.string.calc_key_minus), pct, op('^', R.string.calc_key_power)), gapDp = PAD_GAP_DP, bottomDp = PAD_GAP_DP)
        row(digit(0) to 1f, dot to 1f, copy to 2f, op('+', R.string.calc_key_plus) to 1f, eq to 1f, gapDp = PAD_GAP_DP, bottomDp = PAD_GAP_DP)
        refresh()
    }

    /** The Insert pill at the display's end: the accent fill, the enter glyph before the label, 48dp tall. */
    private fun insertPill(): TextView {
        val label = context.getString(R.string.util_insert)
        return button(label, label, PadStyle.ACCENT, sp = 14f) { controller.resultText()?.let(onInsert) }.apply {
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = 24f * d; setColor(theme.accentText) })
                addState(intArrayOf(), GradientDrawable().apply { cornerRadius = 24f * d; setColor(theme.accent) })
            }
            val icon = ToolIconDrawable(context, ToolIcon.ENTER, theme.onAccent, dp(16f)).also { it.setBounds(0, 0, dp(16f), dp(16f)) }
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(6f)
            setPadding(dp(16f), 0, dp(18f), 0)
        }
    }

    /** Updates the display from the controller without rebuilding the pad. */
    fun refresh() {
        val c = controller
        val exprText = c.expression.ifEmpty { "0" }
        val exprDescription = if (c.expression.isEmpty()) {
            context.getString(R.string.calc_empty_description)
        } else {
            context.getString(R.string.calc_expression_description, spoken(c.expression))
        }
        val err = c.error
        val resultText: String
        val resultDescription: String?
        if (err != null) {
            resultText = context.getString(errorText(err))
            resultDescription = resultText
        } else {
            val preview = c.preview()
            resultText = if (preview != null) "= ${preview.replace('-', '−')}" else ""
            resultDescription = if (preview != null) context.getString(R.string.calc_result_description, preview) else null
        }
        shownExpression = exprText
        shownResult = resultText
        // Before there is a result the expression is the large line; with one it moves above it, small.
        expressionView?.let {
            it.text = if (resultText.isEmpty()) "" else exprText
            it.contentDescription = exprDescription
            it.importantForAccessibility = if (resultText.isEmpty()) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        resultView?.let {
            it.text = resultText.ifEmpty { exprText }
            it.setTextColor(if (err != null) theme.warn else theme.stripText)
            it.contentDescription = if (resultText.isEmpty()) exprDescription else resultDescription
        }
    }

    private fun errorText(f: CalcFailure) = when (f) {
        CalcFailure.INCOMPLETE -> R.string.calc_error_incomplete
        CalcFailure.DIVISION_BY_ZERO -> R.string.calc_error_div0
        CalcFailure.TOO_LARGE -> R.string.calc_error_large
        CalcFailure.INVALID -> R.string.calc_error_invalid
        CalcFailure.TOO_LONG -> R.string.calc_error_long
    }

    /** TalkBack reads operators by name rather than as symbols it may skip. */
    private fun spoken(expr: String): String = expr
        .replace("×", " ${context.getString(R.string.calc_key_multiply)} ")
        .replace("÷", " ${context.getString(R.string.calc_key_divide)} ")
        .replace("−", " ${context.getString(R.string.calc_key_minus)} ")
        .replace("+", " ${context.getString(R.string.calc_key_plus)} ")
        .replace("%", " ${context.getString(R.string.calc_key_percent)}")
        .replace("^", " ${context.getString(R.string.calc_key_power)} ")
        .replace("  ", " ")
        .trim()

    private companion object {
        const val PAD_GAP_DP = 6f
    }
}
