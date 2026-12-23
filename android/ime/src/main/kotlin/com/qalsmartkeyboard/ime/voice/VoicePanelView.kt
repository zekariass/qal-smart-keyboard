package com.qalsmartkeyboard.ime.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.LanguageCatalog
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.ai.AiDestination
import com.qalsmartkeyboard.ime.ai.AiLanguages
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.DrawnInset
import com.qalsmartkeyboard.ime.toolbar.EmptyStateAction
import com.qalsmartkeyboard.ime.toolbar.KeyboardEmptyState
import com.qalsmartkeyboard.ime.toolbar.Motion
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIconDrawable

/**
 * The voice panel (ADR 0029, restyled in U2.6 after the Figma frame `20:759`): it replaces the key area at the same height
 * while voice typing is open, so the keyboard does not jump. Header: the keyboard button (back to the keys), the language chip
 * (a globe and the language's own name; it opens the picker) and, next to it, "Insert in: <language | As spoken>" (T8.12,
 * ADR 0049 D4), which appears only while the controller offers insert languages and opens a picker of the same kind; the
 * status line says "Translating…" while the final result is being translated. Body: the status line, the preview of what was
 * heard (not in the field until it is final; while listening the newest word is dimmed, it may still change), the big round
 * button (stop while listening, inside a ring that swells with the voice; a microphone to start or retry), Try again after an
 * error, and, on first use, the privacy note with a lock. The picker replaces the body: am, ti, om, en by name only (a
 * language the speech service cannot take is dimmed, not annotated), then "More languages" when the service lists its languages.
 *
 * Standard views, so TalkBack reads every control with its role and every target is at least 48 dp (the chips are drawn 36 dp
 * high inside their 48 dp touch area); the status line is a polite live region, so state changes (listening, processing,
 * errors) are announced. Colours: theme tokens only, in pairs the contrast test covers (chip label on the key fill, strip text,
 * hint and warn on the background, on-accent on the accent); the status takes the accent text colour only where it is
 * readable on the background, else the strip text. With "Remove animations" the ring stands still instead of following the
 * level. Recognised text is drawn here and nowhere else; it is never logged (N2).
 *
 * Without the microphone permission (U5.3, Figma `35:605`) the body is the keyboard's empty state instead: a microphone
 * glyph, "Allow the microphone", what the keyboard does with the voice, and an Allow button that opens the app's permission
 * screen ([VoiceController.allowMicrophone]). The language chips give way to the keyboard button alone.
 */
class VoicePanelView(context: Context) : LinearLayout(context) {
    var controller: VoiceController? = null
        set(value) {
            field = value
            value?.onLevel = { level -> button.setLevel(level) }
            render()
        }

    /** The height to take: the key area's. */
    var heightProvider: () -> Int = { 0 }

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            applyTheme()
        }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    /** The language chip: a globe and the language's own name (U2.6). */
    val chip: TextView = pill().apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setOnClickListener { controller?.let { c -> if (c.pickerOpen) c.closePicker() else c.openPicker() } }
    }
    /** "Insert in: Amharic" (T8.12): shown only while the controller offers insert languages. */
    val insertChip: TextView = pill().apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        visibility = GONE
        setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.pickerOpen) c.closePicker()
            insertPickerOpen = !insertPickerOpen
            render()
        }
    }

    /** The keyboard button: back to the keys. */
    val back: TextView = TextView(context).apply {
        gravity = Gravity.CENTER
        minWidth = dp(MIN_TOUCH_DP)
        minHeight = dp(MIN_TOUCH_DP)
        setPadding(dp(13f), 0, dp(13f), 0)
        contentDescription = context.getString(R.string.voice_back)
        isClickable = true
        isFocusable = true
        accessibilityDelegate = ButtonRole
        setOnClickListener { controller?.backToKeyboard() }
    }
    val notice: TextView = label(12f).apply {
        text = context.getString(R.string.voice_notice)
        compoundDrawablePadding = dp(8f)
    }
    val status: TextView = label(14f).apply {
        typeface = Typeface.DEFAULT_BOLD
        ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
    }
    val transcript: TextView = label(20f).apply {
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.START
    }
    val button = MainButton(context).apply { setOnClickListener { controller?.onMainButton() } }
    val retry: TextView = pill().apply {
        text = context.getString(R.string.voice_retry)
        setOnClickListener { controller?.retry() }
    }

    private var insertPickerOpen = false

    /** The status / button area, hidden while a picker covers it (tests). */
    internal val bodyView: View get() = bodyScroll

    /** What the "Insert in" chip reads and does; null reads the controller (a test supplies its own). */
    internal var insertSource: InsertLanguageSource? = null

    internal interface InsertLanguageSource {
        val choices: List<AiDestination>
        val current: String?
        val translating: Boolean
        fun choose(language: String?)
    }

    private class ControllerInsert(private val c: VoiceController) : InsertLanguageSource {
        override val choices get() = c.insertLanguageChoices()
        override val current get() = c.insertLanguage
        override val translating get() = c.insertTranslating
        override fun choose(language: String?) = c.chooseInsertLanguage(language)
    }

    private val body = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        val p = dp(16f)
        setPadding(p, 0, p, dp(6f))
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(transcript, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })
        addView(button, LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP)).apply { topMargin = dp(6f) })
        addView(retry, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) })
        addView(notice, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })
    }

    /** The body scrolls when a large font or a small key area leaves it no room; centred when it fits. */
    private val bodyScroll = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    /** The no-microphone state (U5.3): in the panel's middle, shown instead of the body while the permission is missing. */
    val permissionState = KeyboardEmptyState(context)
    private val permissionScroll = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        visibility = GONE
        addView(
            FrameLayout(context).apply {
                addView(permissionState, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
    }
    private var permissionBound: Pair<KeyboardTheme, Boolean>? = null

    /** The picker's rows (language options, "More languages", back). */
    val pickerList = LinearLayout(context).apply { orientation = VERTICAL }
    private val picker = ScrollView(context).apply {
        isFillViewport = true
        addView(pickerList, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    /** The header's flexible gap: it takes what the chips leave (the Figma spacer). */
    private val spacer = View(context)

    init {
        orientation = VERTICAL
        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(8f), 0)
            addView(back, LayoutParams(dp(MIN_TOUCH_DP), dp(MIN_TOUCH_DP)))
            addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4f) })
            addView(insertChip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4f) })
            addView(spacer, LayoutParams(0, 1, 1f))
        }
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, dp(MIN_TOUCH_DP)))
        val middle = FrameLayout(context).apply {
            addView(bodyScroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(picker, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(permissionScroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        addView(middle, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        applyTheme()
        render()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider()
        super.onMeasure(widthMeasureSpec, if (h > 0) MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY) else heightMeasureSpec)
    }

    private fun label(sp: Float) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        gravity = Gravity.CENTER_HORIZONTAL
    }

    /** A chip: 48 dp to touch, drawn as a 36 dp pill on the key fill (see [applyTheme]). */
    private fun pill() = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        minHeight = dp(MIN_TOUCH_DP)
        minWidth = dp(MIN_TOUCH_DP)
        val h = dp(14f)
        setPadding(h, 0, h, 0)
        compoundDrawablePadding = dp(6f)
        isClickable = true
        isFocusable = true
        accessibilityDelegate = ButtonRole
    }

    private fun icon(glyph: ToolIcon, color: Int, sizeDp: Float): ToolIconDrawable =
        ToolIconDrawable(context, glyph, color, dp(sizeDp)).also { it.setBounds(0, 0, dp(sizeDp), dp(sizeDp)) }

    /** The status colour: the accent text where the background shows it at 4.5:1 (every classic theme does), else the strip text. */
    private fun statusInk(t: KeyboardTheme): Int =
        if (t.backgroundStops.all { (it ushr 24) == 0xFF && ColorUtils.calculateContrast(t.accentText, it) >= STATUS_CONTRAST }) t.accentText else t.stripText

    private fun applyTheme() {
        val t = theme
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (t.isGradient) t.backgroundStops else intArrayOf(t.bgTop, t.bgTop))
        for (v in listOf(chip, insertChip, retry)) {
            val fill = GradientDrawable().apply {
                cornerRadius = 18f * d
                setColor(t.key)
                if (t.hasBorder) setStroke(dp(t.borderWidthDp).coerceAtLeast(1), t.border)
            }
            // The pill is 36 dp tall inside the 48 dp touch area.
            v.background = DrawnInset(fill, 0, dp(6f), 0, dp(6f))
            v.setTextColor(t.keyText)
        }
        chip.setCompoundDrawables(icon(ToolIcon.LANGUAGES, t.keyText, 18f), null, null, null)
        back.setCompoundDrawables(icon(ToolIcon.KEYBOARD, t.stripText, 22f), null, null, null)
        notice.setTextColor(t.hintText)
        notice.setCompoundDrawablesRelative(icon(ToolIcon.LOCK, t.hintText, 14f), null, null, null)
        transcript.setTextColor(t.stripText)
        button.theme = t
        render()
    }

    private var shownOptions: List<Any> = emptyList()

    /** Re-reads the controller's state. Cheap; the picker rows are rebuilt only when they changed. */
    fun render() {
        val c = controller ?: return
        val tag = c.currentTag
        val lang = VoiceLanguages.languageOf(tag)
        chip.text = if (lang in VoiceLanguages.KEYBOARD_LANGUAGES) LanguageCatalog.displayName(lang) else VoiceLanguages.languageName(tag)
        chip.contentDescription = context.getString(R.string.voice_language_chip, VoiceLanguages.displayName(tag))
        val ins = insertSource ?: ControllerInsert(c)
        val choices = ins.choices
        if (choices.isEmpty() || c.pickerOpen) insertPickerOpen = false
        insertChip.visibility = if (choices.isEmpty()) GONE else VISIBLE
        if (choices.isNotEmpty()) {
            val current = ins.current
            val target = current?.let { l -> choices.firstOrNull { it.language == l }?.label ?: AiLanguages.name(l) }
                ?: context.getString(R.string.voice_insert_as_spoken)
            insertChip.text = "${context.getString(R.string.voice_insert_chip, target)}  ▾"
            insertChip.contentDescription = context.getString(R.string.voice_insert_chip_desc, target)
        }
        // Two chips share the header (each with a share of the room); one chip keeps its own width and the spacer takes the rest.
        val both = choices.isNotEmpty()
        (chip.layoutParams as LayoutParams).apply { width = if (both) 0 else LayoutParams.WRAP_CONTENT; weight = if (both) 1f else 0f }
        (insertChip.layoutParams as LayoutParams).apply { width = if (both) 0 else LayoutParams.WRAP_CONTENT; weight = if (both) 1.5f else 0f }
        (spacer.layoutParams as LayoutParams).weight = if (both) 0f else 1f
        val noMic = c.needsPermission
        if (noMic) {
            chip.visibility = GONE
            insertChip.visibility = GONE
            (spacer.layoutParams as LayoutParams).weight = 1f
        } else {
            chip.visibility = VISIBLE
        }
        val pickerShown = !noMic && (c.pickerOpen || insertPickerOpen)
        notice.visibility = if (c.showNotice && !pickerShown) VISIBLE else GONE
        val s = c.state
        val failed = s is VoiceState.Failed
        status.setTextColor(if (failed) theme.warn else statusInk(theme))
        status.text = if (s is VoiceState.Processing && ins.translating) context.getString(R.string.voice_translating) else statusText(s)
        val partial = when (s) {
            is VoiceState.Listening -> s.partial
            is VoiceState.Processing -> s.partial
            else -> ""
        }
        transcript.text = if (s is VoiceState.Listening) dimNewestWord(partial) else partial
        transcript.visibility = if (partial.isEmpty()) GONE else VISIBLE
        button.mode = when (s) {
            VoiceState.Preparing, is VoiceState.Listening -> MainButton.Mode.STOP
            is VoiceState.Processing -> MainButton.Mode.BUSY
            else -> MainButton.Mode.MIC
        }
        button.contentDescription = context.getString(
            when (button.mode) {
                MainButton.Mode.STOP -> R.string.voice_stop
                MainButton.Mode.BUSY -> R.string.voice_processing
                MainButton.Mode.MIC -> if (failed) R.string.voice_retry else R.string.voice_start
            },
        )
        button.isEnabled = button.mode != MainButton.Mode.BUSY
        if (button.mode != MainButton.Mode.STOP) button.setLevel(0f)
        retry.visibility = if (failed && (s as VoiceState.Failed).kind != VoiceErrorKind.UNAVAILABLE) VISIBLE else GONE
        bodyScroll.visibility = if (pickerShown || noMic) INVISIBLE else VISIBLE
        picker.visibility = if (pickerShown) VISIBLE else GONE
        permissionScroll.visibility = if (noMic) VISIBLE else GONE
        if (noMic) bindPermissionState()
        when {
            insertPickerOpen -> renderInsertPicker(c, ins)
            c.pickerOpen -> renderPicker(c)
            else -> shownOptions = emptyList()
        }
    }

    /** The no-microphone empty state; rebuilt only when the theme or the compact layout changes (render runs often). */
    private fun bindPermissionState() {
        val compact = heightProvider().let { it in 1 until dp(COMPACT_BELOW_DP) }
        val key = theme to compact
        if (permissionBound == key) return
        permissionBound = key
        permissionState.bind(
            theme, ToolIcon.MIC,
            context.getString(R.string.empty_voice_title),
            context.getString(R.string.empty_voice_body),
            primary = EmptyStateAction(context.getString(R.string.empty_voice_allow), tag = "voice:allow") { controller?.allowMicrophone() },
            compact = compact,
        )
    }

    /** The preview with its newest word in the hint colour: the recogniser may still change it (Figma: "ትንሽ"). One word stays whole. */
    private fun dimNewestWord(text: String): CharSequence {
        val cut = text.trimEnd().lastIndexOf(' ') + 1
        if (cut <= 0 || cut >= text.length) return text
        return SpannableString(text).apply { setSpan(ForegroundColorSpan(theme.hintText), cut, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    private fun statusText(s: VoiceState): String = when (s) {
        VoiceState.Idle -> ""
        VoiceState.Preparing -> context.getString(R.string.voice_preparing)
        is VoiceState.Listening -> context.getString(if (s.partial.isEmpty()) R.string.voice_listening else R.string.voice_listening_short)
        is VoiceState.Processing -> context.getString(R.string.voice_processing)
        VoiceState.Ready -> context.getString(R.string.voice_ready)
        is VoiceState.Failed -> errorText(context, s.kind, s.tag)
        VoiceState.NeedsPermission -> ""
    }

    private fun renderPicker(c: VoiceController) {
        val more = c.moreOpen
        val options = if (more) c.moreOptions() else c.languageOptions()
        val hasMore = !more && !c.pickerLoading && c.moreOptions().isNotEmpty()
        val key: List<Any> = listOf(more, c.pickerLoading, hasMore) + options
        if (key == shownOptions) return
        shownOptions = key
        pickerList.removeAllViews()
        pickerList.addView(rowLabel(context.getString(R.string.voice_picker_title), bold = true))
        if (c.pickerLoading) pickerList.addView(rowLabel(context.getString(R.string.voice_picker_checking), bold = false))
        if (more) pickerList.addView(row(context.getString(R.string.voice_more_back)) { c.showMore(false) })
        for (o in options) {
            val title = if (o.selected) "✓ ${o.label}" else o.label
            pickerList.addView(
                row(title, selected = o.selected) { c.selectLanguage(o.tag) }
                    .apply { if (o.support == SupportLevel.UNSUPPORTED) alpha = UNSUPPORTED_ALPHA },
            )
        }
        if (hasMore) pickerList.addView(row(context.getString(R.string.voice_more_languages) + "  ›") { c.showMore(true) })
    }

    /** The "Insert in" picker: As spoken, then the translation languages; the current one is marked and selected = done. */
    private fun renderInsertPicker(c: VoiceController, ins: InsertLanguageSource) {
        val choices = ins.choices
        val current = ins.current
        val key: List<Any> = listOf("insert", current ?: "") + choices.map { it.language to it.label }
        if (key == shownOptions) return
        shownOptions = key
        pickerList.removeAllViews()
        pickerList.addView(rowLabel(context.getString(R.string.voice_insert_picker_title), bold = true))
        fun choose(language: String?) {
            ins.choose(language)
            insertPickerOpen = false
            render()
        }
        val spoken = context.getString(R.string.voice_insert_as_spoken)
        pickerList.addView(row(if (current == null) "✓ $spoken" else spoken, selected = current == null) { choose(null) })
        for (o in choices) {
            val on = o.language == current
            pickerList.addView(row(if (on) "✓ ${o.label}" else o.label, selected = on) { choose(o.language) })
        }
    }

    private fun rowLabel(text: String, bold: Boolean) = label(if (bold) 15f else 13f).apply {
        this.text = text
        gravity = Gravity.START
        setTextColor(theme.stripText)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        val p = dp(12f)
        setPadding(p, dp(6f), p, dp(6f))
    }

    private fun row(title: String, selected: Boolean = false, onClick: () -> Unit) =
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(theme.stripText)
            if (selected) typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(MIN_TOUCH_DP)
            gravity = Gravity.CENTER_VERTICAL
            val p = dp(12f)
            setPadding(p, dp(4f), p, dp(4f))
            isClickable = true
            isFocusable = true
            accessibilityDelegate = ButtonRole
            if (selected) stateDescriptionCompat(this, context.getString(R.string.voice_selected))
            setOnClickListener { onClick() }
        }

    private fun stateDescriptionCompat(v: View, s: String) = ViewCompat.setStateDescription(v, s)

    /** Gives a clickable TextView the Button role for TalkBack. */
    private object ButtonRole : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }

    /**
     * The big round button (Figma `20:722`): the accent disc with a stop square (listening), a microphone (start, retry) or
     * three dots (processing). While listening a ring sits around the disc and a soft halo outside it swells with the input
     * level ([setLevel], smoothed, one invalidate per level change); with "Remove animations" the halo stays at a steady
     * size and the level is not followed.
     */
    class MainButton(context: Context) : View(context) {
        enum class Mode { STOP, MIC, BUSY }

        var mode: Mode = Mode.MIC
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        var theme: KeyboardTheme = ThemeCatalog.classic(true)
            set(value) {
                field = value
                invalidate()
            }

        /** The smoothed level the halo draws (0..1). */
        var shownLevel: Float = 0f
            private set

        private val d = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        init {
            isClickable = true
            isFocusable = true
            ViewCompat.setAccessibilityDelegate(this, object : androidx.core.view.AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            })
        }

        fun setLevel(level: Float) {
            // Rise fast, fall slowly: a calm halo that still reacts to speech. Off with "Remove animations".
            if (level > 0f && !Motion.enabled(context)) return
            val next = if (level > shownLevel) level else shownLevel * 0.7f + level * 0.3f
            if (kotlin.math.abs(next - shownLevel) < 0.01f) return
            shownLevel = next
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val outer = minOf(width, height) / 2f
            val listening = mode == Mode.STOP
            val ringR = outer - HALO_DP * d
            val discR = if (listening) ringR - GAP_DP * d else outer - DISC_INSET_DP * d
            paint.style = Paint.Style.FILL
            if (listening) {
                // The halo: from the ring out to the edge, by the level (steady at half with Remove animations).
                val swell = if (Motion.enabled(context)) shownLevel else STEADY_SWELL
                paint.color = theme.accent
                paint.alpha = HALO_ALPHA
                canvas.drawCircle(cx, cy, ringR + (outer - ringR) * (0.35f + 0.65f * swell), paint)
                paint.alpha = 255
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f * d
                canvas.drawCircle(cx, cy, ringR - d, paint)
                paint.style = Paint.Style.FILL
            }
            paint.color = theme.accent
            paint.alpha = if (isEnabled) 255 else 160
            canvas.drawCircle(cx, cy, discR, paint)
            paint.alpha = 255
            paint.color = theme.onAccent
            when (mode) {
                Mode.STOP -> {
                    val s = discR * 0.4f
                    rect.set(cx - s, cy - s, cx + s, cy + s)
                    canvas.drawRoundRect(rect, s * 0.25f, s * 0.25f, paint)
                }
                Mode.BUSY -> for (i in -1..1) canvas.drawCircle(cx + i * discR * 0.36f, cy, discR * 0.1f, paint)
                Mode.MIC -> drawMic(canvas, cx, cy, discR * 0.5f, paint, d)
            }
        }

        companion object {
            /** From the view's edge in to the ring: the halo's room. */
            private const val HALO_DP = 6f

            /** Between the ring and the disc. */
            private const val GAP_DP = 8f

            /** The disc's inset from the edge while no ring is drawn (microphone, processing). */
            private const val DISC_INSET_DP = 10f
            private const val HALO_ALPHA = 48
            private const val STEADY_SWELL = 0.3f

            /** A microphone glyph of height about 2*[r] centred on ([cx], [cy]) in [paint]'s colour. */
            fun drawMic(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint, d: Float) {
                val w = r * 0.62f
                val top = cy - r
                val capsule = RectF(cx - w / 2, top, cx + w / 2, top + r * 1.25f)
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(capsule, w / 2, w / 2, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = maxOf(1.5f * d, r * 0.14f)
                paint.strokeCap = Paint.Cap.ROUND
                val arc = RectF(cx - w * 0.95f, top + r * 0.35f, cx + w * 0.95f, top + r * 1.55f)
                canvas.drawArc(arc, 0f, 180f, false, paint)
                canvas.drawLine(cx, arc.bottom, cx, cy + r, paint)
                canvas.drawLine(cx - w * 0.55f, cy + r, cx + w * 0.55f, cy + r, paint)
                paint.style = Paint.Style.FILL
            }
        }
    }

    companion object {
        /** The big button, with its halo (Figma: 100 dp). */
        private const val BUTTON_DP = 96f

        private const val MIN_TOUCH_DP = 48f

        /** A key area shorter than this (landscape) lays the no-microphone state out as a strip. */
        private const val COMPACT_BELOW_DP = 230f

        /** The status line in the accent colour needs this much contrast on the background. */
        private const val STATUS_CONTRAST = 4.5

        /** A language the speech service cannot take is listed dimmed rather than removed or explained. */
        private const val UNSUPPORTED_ALPHA = 0.45f

        /** The plain message for a failure ([tag]'s language is named where it matters). */
        fun errorText(context: Context, kind: VoiceErrorKind, tag: String): String {
            val lang = VoiceLanguages.languageName(tag)
            val english = VoiceText.isEnglish(tag)
            return when (kind) {
                VoiceErrorKind.LANGUAGE_NOT_SUPPORTED ->
                    context.getString(if (english) R.string.voice_err_language_other else R.string.voice_err_language, lang)
                VoiceErrorKind.LANGUAGE_MAYBE_UNSUPPORTED -> context.getString(R.string.voice_err_language_maybe, lang)
                VoiceErrorKind.LANGUAGE_UNAVAILABLE -> context.getString(R.string.voice_err_language_download, lang)
                VoiceErrorKind.NETWORK -> context.getString(R.string.voice_err_network)
                VoiceErrorKind.AUDIO -> context.getString(R.string.voice_err_audio)
                VoiceErrorKind.NO_MATCH -> context.getString(R.string.voice_err_no_match)
                VoiceErrorKind.NO_SPEECH -> context.getString(R.string.voice_err_no_speech)
                VoiceErrorKind.BUSY -> context.getString(R.string.voice_err_busy)
                VoiceErrorKind.SERVER -> context.getString(R.string.voice_err_server)
                VoiceErrorKind.CLIENT -> context.getString(R.string.voice_err_client)
                VoiceErrorKind.PERMISSION -> context.getString(R.string.voice_err_permission)
                VoiceErrorKind.UNAVAILABLE -> context.getString(R.string.voice_err_unavailable)
            }
        }
    }
}
