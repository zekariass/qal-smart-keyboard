package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.FidelVariant
import com.qalsmartkeyboard.ime.KeyLayoutChoice
import com.qalsmartkeyboard.ime.KeyboardShapes
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.LayoutOption
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.ai.AiUi
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog

/** The name of a layout choice: the Latin arrangements' own names (never translated), the Fidel variants in the UI language. */
fun layoutName(c: Context, choice: KeyLayoutChoice): String = when (choice) {
    is KeyLayoutChoice.Latin -> choice.layout.label
    is KeyLayoutChoice.Fidel -> c.getString(
        when (choice.variant) {
            FidelVariant.TWO_KEY -> R.string.layout_fidel_two_key
            FidelVariant.LONG_PRESS -> R.string.layout_fidel_long_press
        },
    )
}

/** The one-line description of a layout choice, in the UI language (ADR 0032). */
fun layoutDescription(c: Context, choice: KeyLayoutChoice): String = c.getString(
    when (choice) {
        is KeyLayoutChoice.Latin -> when (choice.layout) {
            LatinLayout.QWERTY -> R.string.layout_desc_qwerty
            LatinLayout.AZERTY -> R.string.layout_desc_azerty
            LatinLayout.QWERTZ -> R.string.layout_desc_qwertz
            LatinLayout.DVORAK -> R.string.layout_desc_dvorak
            LatinLayout.COLEMAK -> R.string.layout_desc_colemak
        }
        is KeyLayoutChoice.Fidel -> when (choice.variant) {
            FidelVariant.TWO_KEY -> R.string.layout_desc_fidel_two_key
            FidelVariant.LONG_PRESS -> R.string.layout_desc_fidel_long_press
        }
    },
)

/** A small preview of a layout: the Latin arrangement's top letter row, the Fidel variant's way to type ሱ. */
fun layoutPreview(choice: KeyLayoutChoice): String = when (choice) {
    is KeyLayoutChoice.Latin -> choice.layout.rows.first().toList().joinToString(" ")
    is KeyLayoutChoice.Fidel -> when (choice.variant) {
        FidelVariant.TWO_KEY -> "ሰ + ሁ → ሱ"
        FidelVariant.LONG_PRESS -> "ስ · ሰ ሱ ሲ ሳ ሴ ሶ"
    }
}

/** The keyboard's shape (U2.8, Figma `20:1224`). [FULL], [ONE_HANDED] (U2.9) and [FLOATING] (U2.10) are built; Split arrives with U5.5. */
enum class KeyboardMode { FULL, ONE_HANDED, FLOATING, SPLIT }

/**
 * The Layout & size panel (ADR 0043, redesigned in U2.8 after the Figma frame `20:1224`), opened by the Tools grid's "Layout"
 * tile: in place of the keys, at the keyboard's height like the other tool panels (ADR 0035); the bar shows a back arrow and
 * the title. From the top:
 *  - **Mode**: cards for Full width, One-handed and Floating (and Split on tablets, smallest width 600 dp). [modeAvailable] says
 *    which can be chosen: Full width, One-handed (U2.9) and Floating (U2.10), the new ones marked "New"; Split (tablets) is
 *    shown dimmed and inert, marked "Soon", with the note "Split is coming soon" (phones have no note). A tap on an available
 *    card selects it and reports it ([onMode]); the service applies it. [modeInForce] says which card is selected when the
 *    panel opens.
 *  - **Arrangement**: the current language's key layouts as chips (the old rows' names and descriptions; the chosen one's
 *    description is written under the chips). A tap applies the layout and returns to the keys ([onChoose]).
 *  - **Key height** (a slider, 80 to 130 percent, saved when the finger lifts) and **Number row** (a switch): both saved through
 *    the settings store, the same values the app's Keys & layout page writes ([onKeyHeight], [onNumberRow]); the keys change
 *    at once and the panel stays open. The arrow or the system Back returns with nothing changed.
 *
 * Plain Views from the AI panels' kit ([AiUi]); each mode card and arrangement chip is one focusable radio-button node for
 * TalkBack ("Dvorak, …, checked"), the slider and the switch are the platform's own. Targets are at least 48 dp (the chips are
 * drawn 36 dp high inside their 48 dp). Colours: theme tokens only.
 */
class LayoutPanelView(context: Context) : FrameLayout(context) {
    /** The height to take: the key area's, so the keyboard does not change size. */
    var heightProvider: () -> Int = { 0 }

    /** The layouts to show (read on every [render]). */
    var options: () -> List<LayoutOption> = { emptyList() }

    /** A layout was tapped. */
    var onChoose: (KeyLayoutChoice) -> Unit = {}

    /** Whether a tap gives haptic feedback (the keys' setting). */
    var haptics: () -> Boolean = { true }

    /** The number row setting (read on every [render]) and the switch being flipped. */
    var numberRow: () -> Boolean = { true }
    var onNumberRow: (Boolean) -> Unit = {}

    /** The key height setting in percent (read on every [render]) and the slider being released at a new value. */
    var keyHeightPercent: () -> Int = { KeyboardSettings.KEY_HEIGHT_DEFAULT }
    var onKeyHeight: (Int) -> Unit = {}

    /**
     * Which mode cards can be chosen (U2.8's flag, per mode since U2.9): Full width, One-handed and Floating (U2.10). Split is
     * dimmed, disabled and marked "Soon" until U5.5 builds it and adds it here.
     */
    var modeAvailable: (KeyboardMode) -> Boolean = { it in KeyboardShapes.BUILT }

    /** The mode in force when the panel renders (the keyboard's shape in this orientation). */
    var modeInForce: () -> KeyboardMode = { KeyboardMode.FULL }

    /** Whether the Split card is listed: tablets only (smallest width 600 dp). A test supplies its own. */
    var showSplit: () -> Boolean = { resources.configuration.smallestScreenWidthDp >= TABLET_DP }

    /** The selected card: [modeInForce] at the last [render], then the last card tapped. */
    var mode: KeyboardMode = KeyboardMode.FULL
        private set

    /** An available mode card other than the selected one was tapped. */
    var onMode: (KeyboardMode) -> Unit = {}

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            render()
        }

    /** The options shown by the last [render], in order (tests). */
    var shown: List<LayoutOption> = emptyList()
        private set

    /** The mode cards shown by the last [render], in order (tests). */
    var shownModes: List<KeyboardMode> = emptyList()
        private set

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8f), dp(2f), dp(8f), dp(8f))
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

    /** The chip of [choice] in the current list, or null. */
    fun rowFor(choice: KeyLayoutChoice): View? = content.findViewWithTag(choice)

    /** The card of [m], or null while it is not listed. */
    fun modeCard(m: KeyboardMode): View? = content.findViewWithTag(m)

    /** The key-height slider and the number-row switch of the last [render] (tests). */
    val keyHeightSlider: SeekBar? get() = content.findViewWithTag(TAG_KEY_HEIGHT)
    val numberRowSwitch: Switch? get() = content.findViewWithTag(TAG_NUMBER_ROW)

    /** Rebuilds the panel from the settings and the theme. Called when the panel opens and when the theme changes. */
    fun render() {
        mode = modeInForce()
        rebuild(resetScroll = true)
    }

    private fun rebuild(resetScroll: Boolean) {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        val ui = AiUi(context, theme)
        content.removeAllViews()
        shown = options()
        // Mode.
        content.addView(ui.rowLabel(context.getString(R.string.layout_section_mode)))
        val modes = listOfNotNull(KeyboardMode.FULL, KeyboardMode.ONE_HANDED, KeyboardMode.FLOATING, KeyboardMode.SPLIT.takeIf { showSplit() })
        shownModes = modes
        val cards = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for (m in modes) {
            cards.addView(
                modeCard(ui, m, available = m == KeyboardMode.FULL || modeAvailable(m)),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3f), dp(4f), dp(3f), dp(2f)) },
            )
        }
        content.addView(cards, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Only Split can still be "Soon" (tablets); phones list no unbuilt mode and have no note.
        val soon = modes.filter { it != KeyboardMode.FULL && !modeAvailable(it) }
        if (KeyboardMode.SPLIT in soon) {
            content.addView(
                ui.label(
                    context.getString(R.string.layout_modes_soon_split),
                    12f,
                    secondary = true,
                ).apply { setPadding(dp(4f), dp(2f), dp(4f), 0) },
            )
        }
        // Arrangement.
        if (shown.isNotEmpty()) {
            content.addView(ui.rowLabel(context.getString(R.string.layout_section_arrangement)))
            val chips = ui.scrollRow(*shown.map { arrangementChip(ui, it) }.toTypedArray())
            content.addView(chips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            shown.firstOrNull { it.selected }?.let { sel ->
                content.addView(ui.label(layoutDescription(context, sel.choice), 12f, secondary = true).apply { setPadding(dp(4f), 0, dp(4f), 0) })
            }
        }
        // Key height and number row.
        content.addView(buildKeyHeight(ui))
        content.addView(buildNumberRow())
        if (resetScroll) scroll.scrollTo(0, 0)
    }

    private fun haptic() {
        if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun radio(v: View, checked: Boolean) {
        ViewCompat.setAccessibilityDelegate(
            v,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = checked
                }
            },
        )
    }

    private val chipStroke get() = if (theme.hasBorder) theme.border else theme.special

    /** One layout as a chip: 36 dp drawn in a 48 dp touch area; the chosen one on the accent fill; one radio node ("Dvorak, …, checked"). */
    private fun arrangementChip(ui: AiUi, o: LayoutOption): View {
        val name = layoutName(context, o.choice)
        val chip = ui.chip(name, selected = false, description = "$name, ${layoutDescription(context, o.choice)}") {
            haptic()
            onChoose(o.choice)
        }
        chip.tag = o.choice
        chip.minHeight = dp(MIN_TOUCH_DP)
        chip.minimumHeight = dp(MIN_TOUCH_DP)
        chip.minWidth = dp(MIN_TOUCH_DP)
        chip.setTextColor(if (o.selected) theme.onAccent else theme.keyText)
        if (o.selected) chip.typeface = Typeface.DEFAULT_BOLD
        val pill = GradientDrawable().apply {
            cornerRadius = 18f * d
            setColor(if (o.selected) theme.accent else theme.key)
            if (!o.selected) setStroke(dp(1f), chipStroke)
        }
        chip.background = DrawnInset(pill, 0, dp(6f), 0, dp(6f))
        radio(chip, o.selected)
        return chip
    }

    /** A mode card: a small drawing of the mode, its name and, below Full width, "New" (built) or "Soon" (not yet). */
    private fun modeCard(ui: AiUi, m: KeyboardMode, available: Boolean): View {
        val selected = m == mode
        val name = context.getString(
            when (m) {
                KeyboardMode.FULL -> R.string.layout_mode_full
                KeyboardMode.ONE_HANDED -> R.string.layout_mode_one_handed
                KeyboardMode.FLOATING -> R.string.layout_mode_floating
                KeyboardMode.SPLIT -> R.string.layout_mode_split
            },
        )
        val card = ui.card(selected).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4f), dp(8f), dp(4f), dp(6f))
            minimumHeight = dp(MODE_CARD_DP)
            tag = m
            isEnabled = available
            isClickable = available
            isFocusable = true
            contentDescription = if (available) name else context.getString(R.string.layout_mode_soon_desc, name)
            if (available) {
                setOnClickListener {
                    if (m != mode) {
                        haptic()
                        mode = m
                        onMode(m)
                        rebuild(resetScroll = false)
                    }
                }
            }
        }
        radio(card, selected)
        card.addView(MiniView(context, m, selected && available, available), LinearLayout.LayoutParams(dp(72f), dp(28f)))
        card.addView(
            ui.onCard(name, 12f, secondary = !available, bold = true, maxLines = 2).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(6f), 0, 0)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
        )
        if (m != KeyboardMode.FULL) {
            card.addView(
                TextView(context).apply {
                    text = context.getString(if (available) R.string.layout_badge_new else R.string.layout_badge_soon)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.DEFAULT_BOLD
                    isAllCaps = true
                    gravity = Gravity.CENTER
                    setTextColor(if (available) theme.accentText else theme.hintText)
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                },
            )
        }
        return card
    }

    /** "Key height   100%" over a slider, 80 to 130; saved when the finger lifts (or at once for an accessibility action). */
    private fun buildKeyHeight(ui: AiUi): View {
        val min = KeyboardSettings.KEY_HEIGHT_MIN
        val max = KeyboardSettings.KEY_HEIGHT_MAX
        val start = keyHeightPercent().coerceIn(min, max)
        val name = context.getString(R.string.layout_key_height)
        val value = ui.label(context.getString(R.string.layout_key_height_value, start), 14f, secondary = true)
        val seek = SeekBar(context).apply {
            tag = TAG_KEY_HEIGHT
            this.max = max - min
            progress = start - min
            minimumHeight = dp(MIN_TOUCH_DP)
            contentDescription = name
            ViewCompat.setStateDescription(this, context.getString(R.string.layout_key_height_value, start))
            progressTintList = ColorStateList.valueOf(theme.accent)
            thumbTintList = ColorStateList.valueOf(theme.accent)
            progressBackgroundTintList = ColorStateList.valueOf(theme.hintText)
        }
        var tracking = false
        var committed = start
        fun commit(percent: Int) {
            if (percent == committed) return
            committed = percent
            onKeyHeight(percent)
        }
        seek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    val percent = min + progress
                    val text = context.getString(R.string.layout_key_height_value, percent)
                    value.text = text
                    ViewCompat.setStateDescription(bar, text)
                    // A finger saves when it lifts (the keys would resize under it); an accessibility action has no finger.
                    if (fromUser && !tracking) commit(percent)
                }

                override fun onStartTrackingTouch(bar: SeekBar) {
                    tracking = true
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    tracking = false
                    commit(min + bar.progress)
                }
            },
        )
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), 0)
            addView(
                ui.row().apply {
                    addView(ui.label(name, 15f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(value)
                },
            )
            addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(MIN_TOUCH_DP))) // the slider's own height ignores a minimum
        }
    }

    /** The "Number row" switch: the label at the start, the switch at the end, the whole row one 48 dp target. */
    private fun buildNumberRow(): View = Switch(context).apply {
        tag = TAG_NUMBER_ROW
        text = context.getString(R.string.layout_number_row)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(theme.stripText)
        minHeight = dp(MIN_TOUCH_DP)
        minimumHeight = dp(MIN_TOUCH_DP)
        setPadding(dp(4f), 0, dp(4f), 0)
        isChecked = numberRow()
        val checked = intArrayOf(android.R.attr.state_checked)
        thumbTintList = ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(theme.onAccent, theme.hintText))
        trackTintList = ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(theme.accent, theme.pressed))
        setOnCheckedChangeListener { _, on ->
            haptic()
            onNumberRow(on)
        }
    }

    /** The small drawing on a mode card (decorative): the screen, and the keyboard's footprint in it. */
    private inner class MiniView(context: Context, private val m: KeyboardMode, private val on: Boolean, private val available: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val keys = RectF()

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            paint.style = Paint.Style.FILL
            paint.color = theme.special
            r.set(0f, 0f, w, h)
            canvas.drawRoundRect(r, 6f * d, 6f * d, paint)
            paint.color = if (on) theme.accent else theme.hintText
            paint.alpha = if (available) 255 else 130
            val pad = 4f * d
            when (m) {
                KeyboardMode.FULL -> keys.set(pad, h * 0.4f, w - pad, h - pad)
                KeyboardMode.ONE_HANDED -> keys.set(w * 0.35f, h * 0.35f, w - pad, h - pad)
                KeyboardMode.FLOATING -> keys.set(w * 0.25f, h * 0.3f, w * 0.75f, h * 0.8f)
                KeyboardMode.SPLIT -> {
                    keys.set(pad, h * 0.4f, w * 0.42f, h - pad)
                    canvas.drawRoundRect(keys, 3f * d, 3f * d, paint)
                    keys.set(w * 0.58f, h * 0.4f, w - pad, h - pad)
                }
            }
            canvas.drawRoundRect(keys, 3f * d, 3f * d, paint)
            if (m == KeyboardMode.FLOATING) { // the drag handle
                r.set(w * 0.4f, h * 0.16f, w * 0.6f, h * 0.16f + 3f * d)
                canvas.drawRoundRect(r, 2f * d, 2f * d, paint)
            }
        }
    }

    private companion object {
        const val DEFAULT_HEIGHT_DP = 260f
        const val MIN_TOUCH_DP = 48f
        const val MODE_CARD_DP = 72f
        const val TABLET_DP = 600
        const val TAG_KEY_HEIGHT = "layout_key_height"
        const val TAG_NUMBER_ROW = "layout_number_row"
    }
}
