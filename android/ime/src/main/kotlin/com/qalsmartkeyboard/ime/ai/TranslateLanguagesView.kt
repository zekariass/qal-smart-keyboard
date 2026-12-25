package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.Typeface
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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.ToolIcon

/**
 * Translate mode's language picker (U2.3, Figma `19:722`; ADR 0037, ADR 0040). It takes the bar's place and the key area
 * ([heightProvider]: both together, so the keyboard keeps its height):
 *
 * - **Header:** ← back (to translate mode, nothing changed) and the search field ("Translate to… search 190 languages",
 *   the count from the catalogue the server sent). A tap on the field lets the keys type into it: the keys come back
 *   under a compact strip in the bar's place ([TranslateFieldBar]) and this view shrinks to one row of matching languages
 *   above them ([TranslateController.searching]), so a language can be picked while typing; Enter or Done shows the
 *   filtered list again.
 * - **RECENT:** chips, the current choice first and checked, then the languages used recently (most recent first); the
 *   source picker starts with Detect.
 * - **ALL LANGUAGES:** every language of the catalogue by its name in the UI language, its own name in grey beside it
 *   (laid out right to left for RTL languages); the current one checked. The destination picker ends with the user's
 *   destination profiles. With a query only the matches (English name, own name, UI name or code; case and accents
 *   ignored), and "No language found" when there are none.
 *
 * A tap selects, records the language among the recent ones and returns to translate mode.
 */
class TranslateLanguagesView(context: Context) : FrameLayout(context) {
    var controller: TranslateController? = null

    /** The height to take: the bar's and the key area's together, so the keyboard does not change size. */
    var heightProvider: () -> Int = { 0 }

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

    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8f), 0, dp(8f), dp(8f))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private val backButton = TranslatePanelView.IconView(context, ToolIcon.BACK, 22f).apply {
        contentDescription = context.getString(R.string.ai_panel_back)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            tapFeedback()
            controller?.closePicker()
        }
        asButton(this, null)
    }
    private val searchIcon = TranslatePanelView.IconView(context, ToolIcon.SEARCH, 20f).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val searchText = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val searchClear = TranslatePanelView.IconView(context, ToolIcon.CLOSE, 18f).apply {
        contentDescription = context.getString(R.string.translate_search_clear)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            tapFeedback()
            controller?.clearSearch()
        }
        asButton(this, null)
    }

    /** The search field (tap: type into it with the keys). */
    private val searchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44f)
        setPadding(dp(14f), 0, dp(6f), 0)
        isClickable = true
        isFocusable = true
        addView(searchIcon, LinearLayout.LayoutParams(dp(22f), dp(22f)))
        addView(searchText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10f) })
        addView(searchClear, LinearLayout.LayoutParams(dp(40f), dp(40f)))
        setOnClickListener {
            tapFeedback()
            controller?.startSearch()
        }
    }

    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2f), dp(4f), dp(8f), dp(4f))
        addView(backButton, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        addView(searchRow, LinearLayout.LayoutParams(0, dp(44f), 1f))
    }

    /** While the keys type into the search: one row of matching languages above them. */
    private val matchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
    }
    private val matchScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(matchRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    /** The language rows of the last [render], in order: (label, selected) — for tests. In the search strip: its chips. */
    var rows: List<Pair<String, Boolean>> = emptyList()
        private set

    /** The RECENT chips of the last [render]: (label, selected) — for tests. */
    var recentChips: List<Pair<String, Boolean>> = emptyList()
        private set

    /** The codes of the language rows of the last [render] whose own name is laid out right to left — for tests. */
    var rtlRows: Set<String> = emptySet()
        private set

    /** The empty search state is shown (tests). */
    var showsNoMatch: Boolean = false
        private set

    /** The search row, its ×, the back arrow (tests). */
    internal val searchView: View get() = searchRow
    internal val searchClearView: View get() = searchClear
    internal val backView: View get() = backButton
    internal val searchLabel: String get() = searchText.text.toString()

    /** True while only the strip of matches is shown (the keys type into the search). */
    internal val compact: Boolean get() = controller?.searching == true

    init {
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(matchScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (compact) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            return
        }
        val h = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    /** Rebuilds the view for the open picker (called when it opens, on each search key and when the theme changes). */
    fun render() {
        val c = controller
        val strip = c?.searching == true
        background = if (strip) GradientDrawable().apply { setColor(theme.stripBg) } else
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        column.visibility = if (strip) GONE else VISIBLE
        matchScroll.visibility = if (strip) VISIBLE else GONE
        list.removeAllViews()
        matchRow.removeAllViews()
        rtlRows = emptySet()
        recentChips = emptyList()
        showsNoMatch = false
        if (c == null || c.picker == TranslatePicker.NONE) {
            rows = emptyList()
            return
        }
        renderSearch(c)
        val entries = entries(c)
        if (strip) renderStrip(entries) else renderList(c, entries)
        if (!strip) scroll.scrollTo(0, 0)
        requestLayout()
    }

    /** One choice of the open picker: a language (or Detect, [code] null) or a destination profile. */
    private class Entry(val code: String?, val destination: AiDestination?, val main: String, val sub: String?, val spoken: String, val rtl: Boolean, val selected: Boolean, val pick: () -> Unit)

    private fun entries(c: TranslateController): List<Entry> = when (c.picker) {
        TranslatePicker.SOURCE -> c.allSourceChoices().map { code -> sourceEntry(c, code) }
        TranslatePicker.DESTINATION -> c.allDestinationChoices().map { dest -> destinationEntry(c, dest) }
        TranslatePicker.NONE -> emptyList()
    }

    private fun sourceEntry(c: TranslateController, code: String?): Entry {
        val selected = code == c.direction.manualSource
        if (code == null) {
            val label = context.getString(R.string.translate_detect_language)
            return Entry(null, null, label, null, label, false, selected) { c.chooseSource(null) }
        }
        val ui = AiLanguages.name(code)
        val self = AiLanguages.selfName(code)
        return Entry(code, null, ui, self.takeIf { it != ui }, ui, AiLanguages.isRtl(code), selected) { c.chooseSource(code) }
    }

    private fun destinationEntry(c: TranslateController, dest: AiDestination): Entry {
        val selected = dest.id == c.destination.id
        if (dest.isProfile) {
            val lang = AiLanguages.name(dest.language)
            return Entry(dest.language, dest, dest.label, lang, "${dest.label}, $lang", false, selected) { c.chooseDestination(dest) }
        }
        val ui = AiLanguages.name(dest.language)
        val self = AiLanguages.selfName(dest.language)
        return Entry(dest.language, dest, ui, self.takeIf { it != ui }, ui, AiLanguages.isRtl(dest.language), selected) { c.chooseDestination(dest) }
    }

    private fun renderSearch(c: TranslateController) {
        val query = c.search.text
        val hint = searchHint(c)
        searchText.text = query.ifEmpty { hint }
        searchText.setTextColor(if (query.isEmpty()) theme.hintText else theme.keyText)
        searchIcon.color = theme.hintText
        searchClear.color = theme.hintText
        searchClear.visibility = if (query.isEmpty()) GONE else VISIBLE
        searchRow.contentDescription = if (query.isEmpty()) hint else "$hint. " + context.getString(R.string.emoji_search_field, query)
        searchRow.background = GradientDrawable().apply {
            cornerRadius = 22f * d
            setColor(theme.key)
            if (theme.hasBorder) setStroke(dp(1f), theme.border)
        }
        backButton.color = theme.stripText
        backButton.background = pressable(24f)
        asButton(searchRow, null)
    }

    /** "Translate to… search 190 languages": the count is the catalogue's, never a fixed number. */
    private fun searchHint(c: TranslateController): String {
        val into = c.picker == TranslatePicker.DESTINATION
        val n = if (into) c.catalog.destinations.size else c.catalog.sources.size
        return resources.getQuantityString(if (into) R.plurals.translate_search_into else R.plurals.translate_search_from, n, n)
    }

    private fun renderList(c: TranslateController, all: List<Entry>) {
        val query = c.search.text.trim()
        val out = ArrayList<Pair<String, Boolean>>()
        val rtl = HashSet<String>()
        if (query.isEmpty()) {
            val recent = when (c.picker) {
                TranslatePicker.SOURCE -> c.recentSourceChoices().map { sourceEntry(c, it) }
                else -> c.recentDestinationChoices().map { destinationEntry(c, it) }
            }
            if (recent.isNotEmpty()) {
                list.addView(sectionLabel(R.string.translate_section_recent))
                val chips = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                recent.forEach { chips.addView(chip(it)) }
                list.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
                recentChips = recent.map { it.main to it.selected }
            }
            list.addView(sectionLabel(R.string.translate_section_all))
        }
        for (e in all) {
            if (e.rtl && e.code != null) rtl += e.code
            list.addView(item(e))
            out += e.main to e.selected
        }
        if (out.isEmpty()) {
            showsNoMatch = true
            list.addView(
                TextView(context).apply {
                    text = context.getString(R.string.translate_no_languages)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(theme.keyText)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(20f), 0, dp(4f))
                },
            )
            list.addView(
                TextView(context).apply {
                    text = context.getString(R.string.translate_no_languages_hint)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(theme.hintText)
                    gravity = Gravity.CENTER
                    setPadding(dp(16f), 0, dp(16f), dp(16f))
                },
            )
        }
        rows = out
        rtlRows = rtl
    }

    /** The search strip above the keys: up to [STRIP_MAX] matching languages as chips, or "No language found". */
    private fun renderStrip(all: List<Entry>) {
        val shown = all.take(STRIP_MAX)
        if (shown.isEmpty()) {
            showsNoMatch = true
            matchRow.addView(
                TextView(context).apply {
                    text = context.getString(R.string.translate_no_languages)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(theme.hintText)
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(48f)
                    setPadding(dp(8f), 0, dp(8f), 0)
                },
            )
        }
        shown.forEach { matchRow.addView(chip(it)) }
        rows = shown.map { it.main to it.selected }
        rtlRows = shown.filter { it.rtl && it.code != null }.mapNotNull { it.code }.toSet()
        matchScroll.scrollTo(0, 0)
    }

    private fun sectionLabel(res: Int) = TextView(context).apply {
        text = context.getString(res).uppercase(resources.configuration.locales[0])
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.06f
        setTextColor(theme.hintText)
        setPadding(dp(8f), dp(8f), dp(8f), dp(4f))
        ViewCompat.setAccessibilityHeading(this, true)
    }

    /** A RECENT (or search strip) chip: 36 dp drawn, 48 dp target; the current one filled with the accent and checked. */
    private fun chip(e: Entry): View = TextView(context).apply {
        text = e.main
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        val fg = if (e.selected) theme.onAccent else theme.keyText
        setTextColor(fg)
        gravity = Gravity.CENTER
        maxLines = 1
        minHeight = dp(48f)
        minimumHeight = dp(48f)
        if (e.selected) {
            val px = dp(16f)
            setCompoundDrawables(com.qalsmartkeyboard.ime.toolbar.ToolIconDrawable(context, ToolIcon.CHECK, fg, px).also { it.setBounds(0, 0, px, px) }, null, null, null)
            compoundDrawablePadding = dp(6f)
        }
        if (e.rtl) textDirection = TEXT_DIRECTION_RTL
        background = android.graphics.drawable.InsetDrawable(
            GradientDrawable().apply {
                cornerRadius = 18f * d
                setColor(if (e.selected) theme.accent else theme.key)
                if (!e.selected && theme.hasBorder) setStroke(dp(1f), theme.border)
            },
            0, dp(6f), 0, dp(6f),
        )
        // After the background: an inset drawable's insets would otherwise become the padding.
        setPadding(dp(if (e.selected) 12f else 16f), 0, dp(16f), 0)
        isClickable = true
        isFocusable = true
        isSelected = e.selected
        contentDescription = e.spoken
        setOnClickListener {
            tapFeedback()
            e.pick()
        }
        asButton(this, e.selected)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) }
    }

    /** An ALL LANGUAGES row: the name in the UI language, its own name in grey beside it, a check on the current one. */
    private fun item(e: Entry): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48f)
            setPadding(dp(12f), dp(2f), dp(12f), dp(2f))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = 14f * d; setColor(theme.pressed) })
                addState(
                    intArrayOf(),
                    GradientDrawable().apply {
                        cornerRadius = 14f * d
                        setColor(if (e.selected) theme.key else 0)
                        if (e.selected && theme.hasBorder) setStroke(dp(1f), theme.border)
                    },
                )
            }
            isClickable = true
            isFocusable = true
            contentDescription = e.spoken
            setOnClickListener {
                tapFeedback()
                e.pick()
            }
        }
        val names = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(
                TextView(context).apply {
                    text = e.main
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setTextColor(theme.keyText)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { weight = 0f },
            )
            if (e.sub != null) {
                addView(
                    TextView(context).apply {
                        text = e.sub
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(theme.hintText)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        // An RTL own name is shaped and ordered right to left, still beside the name (ADR 0040).
                        if (e.rtl) {
                            textDirection = TEXT_DIRECTION_RTL
                            textAlignment = TEXT_ALIGNMENT_VIEW_START
                        }
                    },
                    // Its own width: it sits right after the name whatever its direction.
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10f) },
                )
            }
        }
        row.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (e.selected) {
            row.addView(
                TranslatePanelView.IconView(context, ToolIcon.CHECK, 22f).apply {
                    color = theme.accentText
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(28f), dp(28f)),
            )
        }
        asButton(row, e.selected)
        row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(1f), 0, dp(1f))
        }
        row.tag = e.main
        return row
    }

    private fun tapFeedback() {
        if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun pressable(radiusDp: Float) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = radiusDp * d; setColor(theme.stripDivider) })
        addState(intArrayOf(), GradientDrawable().apply { cornerRadius = radiusDp * d; setColor(0) })
    }

    private fun asButton(v: View, checked: Boolean?) {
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

    /** The row view labelled [label] (its main name), or null (tests). In the search strip: the chip. */
    internal fun rowView(label: String): View? {
        if (compact) return (0 until matchRow.childCount).map { matchRow.getChildAt(it) }.firstOrNull { (it as? TextView)?.text?.toString() == label }
        return (0 until list.childCount).map { list.getChildAt(it) }.firstOrNull { it.tag == label }
    }

    /** The RECENT chip labelled [label], or null (tests). */
    internal fun recentChipView(label: String): View? {
        for (i in 0 until list.childCount) {
            val hs = list.getChildAt(i) as? HorizontalScrollView ?: continue
            val row = hs.getChildAt(0) as? ViewGroup ?: continue
            return (0 until row.childCount).map { row.getChildAt(it) }.firstOrNull { (it as? TextView)?.text?.toString() == label }
        }
        return null
    }

    /** The own-name view of the row labelled [label] (tests: its text direction). */
    internal fun nameView(label: String): TextView? = ((rowView(label) as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.getChildAt(1) as? TextView

    internal companion object {
        const val DEFAULT_HEIGHT_DP = 300f

        /** The search strip's chips (the list behind Done shows every match). */
        const val STRIP_MAX = 12
    }
}
