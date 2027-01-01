package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.method.ScrollingMovementMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.Motion
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIconDrawable
import com.qalsmartkeyboard.ime.toolbar.ToolIcons
import java.text.NumberFormat

/**
 * Translate mode above the keys (U2.2 "tap to translate", Figma `19:541`; amends ADR 0037 / ADR 0052). The keys stay
 * below and keep typing into the app's field; this view only shows:
 *
 * - **The language row:** `[✕]  [Detected · አማርኛ ▾]  ⇄  [English ▾]`. ✕ leaves translate mode (what was read and the
 *   result are dropped), each chip opens its language list (in place of the keys, [TranslateLanguagesView]), ⇄ swaps with
 *   a short turn of the icon (none with "Remove animations").
 * - **The result card** (accent outline): idle — a one-line hint (or "Paste copied message" while the clipboard holds
 *   text) and **Translate**; working — a spinner, "Translating to English…" and Cancel; the result — the destination's
 *   name ("ENGLISH"), the translation (right to left for Arabic), alternatives and notes, and **Replace** (**Copy** for a
 *   copied message); out of date — the same, dimmed, with **Translate again**; an error with its link or Retry.
 *
 * On a wide window (600 dp and more: landscape, tablets) the row and the card sit side by side, so the keyboard grows by
 * one row only. Plain Views on the theme's contrast-checked pairs (ADR 0031 §5) and the keyboard's icon family (ADR 0035).
 * The working line, the translation, "Copied", "out of date" and errors are announced once each. Holds the translation
 * only in its TextViews while translate mode is open.
 */
class TranslatePanelView(context: Context) : LinearLayout(context) {
    var controller: TranslateController? = null

    /** Open the companion app at [AiLink] (sign-in, plans, update). */
    var onLink: (AiLink) -> Unit = {}

    /** ✕: leave translate mode (the service closes it: the result and what was read are dropped). */
    var onClose: () -> Unit = {}

    /** What Replace did (the service may react; the card itself shows a refused Replace as out of date). */
    var onApplied: (AiApplied) -> Unit = {}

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

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    // ---------------------------------------------------------------- the language row
    private val sourceCaption = text(10f).apply { setTypeface(typeface, Typeface.BOLD); letterSpacing = 0.06f }
    private val sourceName = text(15f).apply { setTypeface(typeface, Typeface.BOLD) }
    private val destName = text(15f).apply { setTypeface(typeface, Typeface.BOLD) }
    private val sourceCaret = IconView(context, ToolIcon.EXPAND, 18f)
    private val destCaret = IconView(context, ToolIcon.EXPAND, 18f)
    private val sourceChip = languageChip(sourceCaption, sourceName, sourceCaret) { tap { controller?.openPicker(TranslatePicker.SOURCE) } }
    private val destChip = languageChip(null, destName, destCaret) { tap { controller?.openPicker(TranslatePicker.DESTINATION) } }
    private val swapButton = IconView(context, ToolIcon.SWAP, 22f).also { button(it, R.string.ai_direction_swap) { swap() } }
    private val closeButton = IconView(context, ToolIcon.CLOSE, 20f).also { button(it, R.string.translate_close) { tap { onClose() } } }

    private val languageRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2f), dp(4f), dp(6f), dp(2f))
        addView(closeButton, LayoutParams(dp(44f), dp(48f)))
        addView(sourceChip, LayoutParams(0, dp(44f), 1f))
        addView(swapButton, LayoutParams(dp(48f), dp(48f)))
        addView(destChip, LayoutParams(0, dp(44f), 1f))
    }

    // ---------------------------------------------------------------- the card (rebuilt per state)
    private val card = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(14f), dp(6f), dp(8f), dp(6f))
        minimumHeight = dp(56f)
    }
    private val cardHolder = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(8f), dp(2f), dp(8f), dp(6f))
        addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** The translation of the last [render] for tests, or null. */
    internal var resultView: TextView? = null
        private set

    /** The shown translation is laid out right to left (tests: a detached view does not resolve its text direction). */
    internal var resultRtl: Boolean = false
        private set

    /** The card's buttons of the last [render], by role (tests). */
    internal var translateButtonView: TextView? = null
        private set
    internal var replaceButtonView: TextView? = null
        private set
    internal var copyButtonView: TextView? = null
        private set
    internal var pasteChip: View? = null
        private set
    internal var cardLabelView: TextView? = null
        private set

    private var lastAnnounced: String? = null
    private var wide = false

    init {
        orientation = VERTICAL
        addView(languageRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(cardHolder, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setWide(MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && w >= dp(WIDE_DP))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Side by side from [WIDE_DP]: the row takes 42 % and the card the rest (the keyboard grows by one row only). */
    private fun setWide(on: Boolean) {
        if (wide == on) return
        wide = on
        orientation = if (on) HORIZONTAL else VERTICAL
        (languageRow.layoutParams as LayoutParams).apply {
            width = if (on) 0 else ViewGroup.LayoutParams.MATCH_PARENT
            weight = if (on) 0.42f else 0f
            gravity = Gravity.CENTER_VERTICAL
        }
        (cardHolder.layoutParams as LayoutParams).apply {
            width = if (on) 0 else ViewGroup.LayoutParams.MATCH_PARENT
            weight = if (on) 0.58f else 0f
            gravity = Gravity.CENTER_VERTICAL
        }
        cardHolder.setPadding(dp(if (on) 4f else 8f), dp(if (on) 4f else 2f), dp(8f), dp(if (on) 4f else 6f))
    }

    /** Fades the view in rising a little (ADR 0035 motion); appears at once with "Remove animations". */
    fun reveal() = Motion.reveal(this, fromYPx = 8f * d)

    /**
     * Translate mode closed for good (✕, a new field, or the keyboard stayed hidden): the views that showed the
     * translation go too, so nothing of it stays in the hidden view. A parked session keeps them: not called.
     */
    fun clear() {
        card.removeAllViews()
        resultView = null
        translateButtonView = null
        replaceButtonView = null
        copyButtonView = null
        pasteChip = null
        cardLabelView = null
        lastAnnounced = null
    }

    /** Re-reads the controller: the row and the card. Call on state changes (taps, answers, the field going out of date). */
    fun render() {
        val c = controller
        setBackgroundColor(theme.stripBg)
        if (c == null || !c.isOpen) {
            clear()
            return
        }
        renderRow(c)
        renderCard(c)
    }

    private fun renderRow(c: TranslateController) {
        val dest = c.destination // also brings the Detect source up to date with the keyboard language
        val auto = c.direction.isAuto
        val likely = c.direction.likelySource(c.detected)
        sourceCaption.visibility = if (auto) VISIBLE else GONE
        sourceCaption.text = context.getString(if (c.detected != null) R.string.translate_detected else R.string.translate_detect).uppercase(locale())
        sourceCaption.setTextColor(theme.hintText)
        // The chips name the languages in their own script ("አማርኛ", "English"), as the frame shows; TalkBack hears the UI names.
        sourceName.text = AiLanguages.selfName(likely)
        destName.text = if (dest.isProfile) dest.label else AiLanguages.selfName(dest.language)
        val picking = c.picker
        styleChip(sourceChip, picking == TranslatePicker.SOURCE, listOf(sourceName), sourceCaret)
        styleChip(destChip, picking == TranslatePicker.DESTINATION, listOf(destName), destCaret)
        sourceChip.contentDescription = context.getString(R.string.ai_direction_source, c.sourceLabel(context.getString(R.string.translate_detect)))
        destChip.contentDescription = context.getString(R.string.ai_direction_destination, dest.label)
        closeButton.color = theme.stripText
        closeButton.background = pressable(22f)
        swapButton.color = theme.accentText
        swapButton.background = pressable(24f)
    }

    private fun renderCard(c: TranslateController) {
        card.removeAllViews()
        resultView = null
        translateButtonView = null
        replaceButtonView = null
        copyButtonView = null
        pasteChip = null
        cardLabelView = null
        val focused = c.step is TranslateStep.Result && !c.outOfDate
        card.background = GradientDrawable().apply {
            cornerRadius = 16f * d
            setColor(theme.key)
            setStroke(dp(if (focused) 2f else 1.5f), if (c.outOfDate) theme.border.takeIf { theme.hasBorder } ?: theme.hintText else theme.accentText)
        }
        var announce: String? = null
        when (val s = c.step) {
            TranslateStep.Idle -> renderIdle(c)
            is TranslateStep.Working -> {
                val working = context.getString(R.string.ai_working_translate, s.task.destination.label)
                card.addView(
                    row().apply {
                        addView(
                            ProgressBar(context).apply {
                                isIndeterminate = true
                                indeterminateTintList = ColorStateList.valueOf(theme.accentText)
                                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                            },
                            LayoutParams(dp(20f), dp(20f)),
                        )
                        addView(line(working, theme.keyText).apply { setPadding(dp(10f), 0, dp(8f), 0) }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(action(context.getString(R.string.ai_cancel), primary = false) { c.cancel() })
                    },
                )
                announce = working
            }
            is TranslateStep.Result -> announce = renderResult(c, s)
            is TranslateStep.Failed -> announce = renderFailure(c, s)
        }
        if (announce != null && announce != lastAnnounced) announceForAccessibility(announce)
        lastAnnounced = announce
    }

    /** Idle: the hint (or the paste chip, or the reason nothing can be sent) and Translate. */
    private fun renderIdle(c: TranslateController) {
        val r = row()
        val block = c.blocker
        when {
            block != null && block != AiFailure.Offline -> {
                // Signed out, update needed, a plan without translation: the reason and its link, before anything is sent.
                r.addView(line(statusText(block), theme.warn).apply { maxLines = 2 }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                block.link?.let { l -> r.addView(action(AiMessages.link(context, l), primary = true) { onLink(l) }) }
                card.addView(r)
                return
            }
            c.clip == ClipAvailability.TEXT -> {
                val chip = AiUi(context, theme).chip(
                    context.getString(R.string.translate_paste_message),
                    AiIcons.PASTE,
                    enabled = !c.busy,
                    description = context.getString(R.string.translate_paste_message_desc),
                ) { tap { controller?.pasteCopiedMessage() } }
                chip.minHeight = dp(48f)
                chip.minimumHeight = dp(48f)
                chip.maxLines = 1
                chip.ellipsize = TextUtils.TruncateAt.END
                pasteChip = chip
                r.addView(LinearLayout(context).apply { addView(chip) }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            else -> {
                val hint = if (block == AiFailure.Offline) context.getString(R.string.ai_status_offline) else context.getString(R.string.translate_idle_hint)
                r.addView(line(hint, if (block == AiFailure.Offline) theme.warn else theme.hintText).apply { maxLines = 2 }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        val t = action(context.getString(R.string.ai_translate), primary = true, enabled = c.canTranslate, icon = ToolIcon.TRANSLATE, brand = true) { onTranslate() }
        t.contentDescription = context.getString(R.string.ai_translate_to, c.destination.label)
        translateButtonView = t
        r.addView(t)
        card.addView(r)
        if (c.clip == ClipAvailability.SENSITIVE) card.addView(line(context.getString(R.string.ai_clipboard_sensitive), theme.hintText).apply { textSize = 12f })
    }

    private fun onTranslate() {
        controller?.translate()
    }

    /** The translation: the label ("ENGLISH", "· OUT OF DATE"), the text, Replace / Copy / Translate again; then alternatives and notes. */
    private fun renderResult(c: TranslateController, r: TranslateStep.Result): String? {
        val sheet = c.report.sheet
        if (sheet != null) {
            // The report sheet in place of the translation; closing it brings the card back as it was.
            card.addView(AiUi(context, theme).reportSheet(sheet, { c.report.send(it) }, { c.report.dismiss() }, compact = wide))
            return lastAnnounced
        }
        val fromClip = r.target is TranslateTarget.Clipboard
        val stale = c.outOfDate
        val langName = AiLanguages.name(r.language)
        val parts = ArrayList<String>()
        parts += if (r.task.destination.isProfile) "${r.task.destination.label} · $langName" else langName
        if (fromClip) parts += context.getString(R.string.translate_label_copied_message)
        if (stale) parts += context.getString(R.string.translate_out_of_date)
        val labelText = parts.joinToString(" · ").uppercase(locale())
        val label = TextView(context).apply {
            text = labelText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
            setTextColor(if (stale) theme.warn else theme.accentText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        cardLabelView = label
        val rtl = AiLanguages.isRtl(r.language)
        resultRtl = rtl
        val result = TextView(context).apply {
            text = r.shownText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(if (stale) theme.hintText else theme.keyText)
            textDirection = if (rtl) TEXT_DIRECTION_RTL else TEXT_DIRECTION_LTR
            textAlignment = TEXT_ALIGNMENT_VIEW_START
            gravity = Gravity.START
            maxLines = if (wide) 2 else 4
            // A long translation scrolls inside the card instead of growing the keyboard.
            isVerticalScrollBarEnabled = true
            movementMethod = ScrollingMovementMethod()
            setPadding(0, dp(1f), dp(8f), dp(1f))
            contentDescription = context.getString(R.string.translate_result_spoken, langName, r.shownText)
        }
        resultView = result
        val textCol = LinearLayout(context).apply {
            orientation = VERTICAL
            val head = row().apply {
                addView(label, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (fromClip) {
                    // A copied message's translation does not go out of date by typing: × sets it aside for the idle card.
                    addView(
                        IconView(context, ToolIcon.CLOSE, 16f).also {
                            it.color = theme.hintText
                            it.background = pressable(16f)
                            button(it, R.string.translate_dismiss) { tap { c.dismissResult() } }
                        },
                        LayoutParams(dp(36f), dp(28f)),
                    )
                }
            }
            addView(head, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(result, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val main = row()
        main.addView(textCol, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val button = when {
            stale -> action(context.getString(R.string.translate_again), primary = true, icon = ToolIcon.TRANSLATE, brand = true) { onTranslate() }.also { translateButtonView = it }
            fromClip -> {
                val copied = c.notice == AiNotice.COPIED
                action(context.getString(if (copied) R.string.ai_copied else R.string.ai_copy), primary = true, icon = if (copied) ToolIcon.CHECK else ToolIcon.COPY) { c.copy() }
                    .also { copyButtonView = it }
            }
            else -> action(context.getString(R.string.ai_replace), primary = true, icon = ToolIcon.CHECK) { onApplied(c.replace()) }.also { replaceButtonView = it }
        }
        r.result.requestId?.let { id ->
            val flag = AiUi(context, theme).reportButton(c.report.isReported(id), iconOnly = true) { tap { c.report.open(id) } }
            main.addView(flag, LayoutParams(dp(40f), dp(48f)))
        }
        main.addView(button)
        card.addView(main, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (r.result.alternatives.isNotEmpty() && !stale) {
            val alts = row()
            alts.addView(pill(context.getString(R.string.ai_main_result), selected = r.selected < 0) { c.selectAlternative(-1) })
            r.result.alternatives.forEachIndexed { i, a ->
                alts.addView(pill(a.label ?: context.getString(R.string.ai_alternative, i + 1), selected = r.selected == i) { c.selectAlternative(i) })
            }
            card.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(alts) })
        }
        if (!stale) {
            r.result.notes.take(2).forEach { n -> card.addView(line(n, theme.hintText).apply { textSize = 12f }) }
            if (r.target.capped) card.addView(line(cappedText(), theme.hintText).apply { textSize = 12f })
        }
        return when {
            stale -> context.getString(R.string.translate_out_of_date_spoken)
            c.notice == AiNotice.COPIED -> context.getString(R.string.ai_copied)
            else -> r.shownText
        }
    }

    private fun renderFailure(c: TranslateController, s: TranslateStep.Failed): String {
        val msg = when (s.failure) {
            AiFailure.NothingToProcess -> context.getString(R.string.translate_err_empty)
            else -> AiMessages.failure(context, s.failure)
        }
        card.addView(line(msg, theme.warn).apply { maxLines = 4 })
        val buttons = row().apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        s.failure.link?.let { l -> buttons.addView(action(AiMessages.link(context, l), primary = !AiGate.canRetry(s.failure) || s.task == null) { onLink(l) }) }
        s.failure.extraLink?.let { l -> buttons.addView(action(AiMessages.link(context, l), primary = false) { onLink(l) }) }
        when {
            s.failure == AiFailure.DestinationGone ->
                // The profile was deleted or switched off elsewhere: the way forward is another destination (AI-09).
                buttons.addView(action(context.getString(R.string.ai_link_pick_destination), primary = true) { c.openPicker(TranslatePicker.DESTINATION) })
            AiGate.canRetry(s.failure) && s.task != null ->
                buttons.addView(action(context.getString(R.string.ai_retry), primary = s.failure.link == null) { c.retry() })
            s.failure.link == null ->
                // A local failure (an empty field): type the message, then Translate again.
                buttons.addView(action(context.getString(R.string.ai_translate), primary = true, enabled = c.canTranslate, icon = ToolIcon.TRANSLATE, brand = true) { onTranslate() }.also { translateButtonView = it })
        }
        card.addView(buttons, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return msg
    }

    private fun cappedText() = context.getString(R.string.translate_capped, NumberFormat.getIntegerInstance(locale()).format(TranslateController.MAX_TEXT))

    private fun statusText(f: AiFailure) = when (f) {
        AiFailure.Offline -> context.getString(R.string.ai_status_offline)
        AiFailure.SignInRequired -> context.getString(R.string.ai_status_signed_out)
        AiFailure.UpdateRequired -> context.getString(R.string.ai_status_update)
        else -> context.getString(R.string.ai_err_not_entitled)
    }

    // ---------------------------------------------------------------- swap

    private fun swap() {
        val c = controller ?: return
        tap { c.swap() }
        if (Motion.enabled(context)) {
            swapButton.animate().cancel()
            swapButton.rotation = 0f
            swapButton.animate().rotation(180f).setDuration(Motion.DURATION_MS).withEndAction { swapButton.rotation = 0f }.start()
        }
        val from = AiLanguages.name(c.direction.likelySource(c.detected))
        announceForAccessibility(context.getString(R.string.translate_direction_spoken, from, c.destination.label))
    }

    // ---------------------------------------------------------------- view helpers

    private fun locale() = resources.configuration.locales[0]

    private fun tap(block: () -> Unit) {
        if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        block()
    }

    private fun text(sizeSp: Float) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        includeFontPadding = false
    }

    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun line(text: String, color: Int) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(color)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

    /**
     * The card's button: a 40 dp pill in a 48 dp target; [primary] on the accent, else on the strip fill. [brand]: the AI
     * gradient with white text, like the bar's Write and Translate pills (the Translate action, owner 2026-12-25).
     */
    private fun action(label: String, primary: Boolean, enabled: Boolean = true, icon: ToolIcon? = null, brand: Boolean = false, click: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            val fg = when {
                !enabled -> theme.hintText
                brand -> AiBrand.ON_GRADIENT
                primary -> theme.onAccent
                else -> theme.keyText
            }
            setTextColor(fg)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = dp(48f)
            minimumHeight = dp(48f)
            setPadding(dp(if (icon != null) 12f else 16f), 0, dp(16f), 0)
            if (icon != null) {
                val px = dp(16f)
                setCompoundDrawables(ToolIconDrawable(context, icon, fg, px).also { it.setBounds(0, 0, px, px) }, null, null, null)
                compoundDrawablePadding = dp(6f)
            }
            // The pill is drawn 40 dp tall inside the 48 dp touch target. DrawnInset: a plain inset drawable's insets
            // would replace the side padding above, and the label would touch the pill's ends.
            background = com.qalsmartkeyboard.ime.toolbar.DrawnInset(
                (if (brand && enabled) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(AiBrand.START, AiBrand.END)) else GradientDrawable()).apply {
                    cornerRadius = 20f * d
                    if (!(brand && enabled)) setColor(if (primary && enabled) theme.accent else theme.pressed)
                },
                0, dp(4f), 0, dp(4f),
            )
            isEnabled = enabled
            isClickable = enabled
            isFocusable = enabled
            contentDescription = label
            if (enabled) setOnClickListener { tap(click) }
            asButton(this)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6f) }
        }

    /** An alternative's chip (checkable for TalkBack). */
    private fun pill(label: String, selected: Boolean, click: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(theme.keyText)
        gravity = Gravity.CENTER
        maxLines = 1
        minHeight = dp(36f)
        setPadding(dp(14f), 0, dp(14f), 0)
        background = GradientDrawable().apply {
            cornerRadius = 18f * d
            setColor(theme.pressed)
            if (selected) setStroke(dp(2f), theme.accentText)
        }
        isSelected = selected
        isClickable = true
        isFocusable = true
        contentDescription = label
        setOnClickListener { tap(click) }
        asButton(this, selected)
        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(4f), dp(6f), dp(2f))
        }
    }

    private fun languageChip(caption: TextView?, name: TextView, caret: IconView, click: () -> Unit) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14f), 0, dp(8f), 0)
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            if (caption != null) addView(caption.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            addView(name.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        addView(col, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(caret.apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }, LayoutParams(dp(24f), dp(24f)))
        isClickable = true
        isFocusable = true
        setOnClickListener { click() }
        asButton(this)
    }

    private fun styleChip(chip: View, selected: Boolean, texts: List<TextView>, caret: IconView) {
        chip.background = GradientDrawable().apply {
            cornerRadius = 22f * d
            setColor(if (selected) theme.pressed else theme.key)
            if (selected) setStroke(dp(2f), theme.accentText) else if (theme.hasBorder) setStroke(dp(1f), theme.border)
        }
        chip.isSelected = selected
        texts.forEach { it.setTextColor(theme.keyText) }
        caret.color = theme.hintText
    }

    private fun button(v: View, desc: Int, click: () -> Unit) {
        v.contentDescription = context.getString(desc)
        v.isClickable = true
        v.isFocusable = true
        v.setOnClickListener { click() }
        asButton(v)
    }

    /** A pressed-state background: transparent, the pressed fill while touched (round for icon buttons). */
    private fun pressable(radiusDp: Float) = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = radiusDp * d; setColor(theme.stripDivider) })
        addState(intArrayOf(), GradientDrawable().apply { cornerRadius = radiusDp * d; setColor(0) })
    }

    private fun asButton(v: View, checked: Boolean? = null) {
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

    /** One icon of the keyboard's family ([ToolIcons]) centred in the view, in [color]. */
    internal class IconView(context: Context, val icon: ToolIcon, private val sizeDp: Float) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var color: Int = 0xFF000000.toInt()
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            val size = sizeDp * resources.displayMetrics.density
            ToolIcons.draw(context, canvas, icon, width / 2f, height / 2f, size, color, paint, rtl = layoutDirection == LAYOUT_DIRECTION_RTL)
        }
    }

    internal val sourceChipView: View get() = sourceChip
    internal val destinationChipView: View get() = destChip
    internal val swapButtonView: View get() = swapButton
    internal val closeButtonView: View get() = closeButton
    internal val sourceCaptionView: TextView get() = sourceCaption
    internal val sourceNameView: TextView get() = sourceName
    internal val destinationNameView: TextView get() = destName
    internal val cardView: LinearLayout get() = card
    internal val isWide: Boolean get() = wide

    internal companion object {
        /** From this width the language row and the card share one line. */
        const val WIDE_DP = 600f
    }
}
