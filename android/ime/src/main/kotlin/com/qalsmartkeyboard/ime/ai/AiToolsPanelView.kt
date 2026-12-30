package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.ToolIcon

/**
 * Write with AI (U2.1, Figma 05 "A · Actions"; ADR 0041, ADR 0052): opened by the bar's Write pill or the tools hub, it
 * takes exactly the key area ([heightProvider]) with the bar above it, so the message stays visible. Instead of a tile
 * grid it shows three short chip rows, Fix text (Improve) · Change tone · Understand & reply, each scrolling sideways with
 * the most used actions first, and under them the prompt line that opens Ask AI, the one AI feature that takes free
 * instructions. The usage pill ("18 left today") sits above the rows whenever the cached plan state knows it. An action
 * the plan does not include carries the gold Pro crown before the tap and still opens to say why (ADR 0031); one whose
 * task holds a kept session carries a dot and a tap resumes it.
 *
 * Signed out, offline, an update needed, and a used-up daily allowance (with no credits left) are a full-panel state with
 * plain words and one way on ([AiStates]); typing is never affected. Opening the panel reads only the cached plan state;
 * nothing here reads or sends text: an action runs its flow through [onTool].
 */
class AiToolsPanelView(context: Context) : FrameLayout(context) {
    /** The height to take: the key area's, so the keyboard does not change size. */
    var heightProvider: () -> Int = { 0 }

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

    /** The actions to show (refreshed on every open and plan-state change). */
    var tiles: () -> List<AiToolEntry> = { emptyList() }

    /** The cached plan state (usage pill, blocked and limit states); null before the AI client is attached. */
    var availability: () -> AiAvailability? = { null }

    /** An action was tapped. */
    var onTool: (AiTool) -> Unit = {}

    /** The prompt line was tapped (after [onTool] with [AiTool.CHAT]): the service starts typing into Ask AI's message. */
    var onPrompt: () -> Unit = {}

    /** Open the companion app (sign in, update, plans, rewarded credits). */
    var onLink: (AiLink) -> Unit = {}

    /** The offline state's Retry: the service refreshes the plan state and renders again. */
    var onRetry: () -> Unit = { render() }

    /** The signed-out state's "Not now" (U5.3): the panel closes and nothing else happens. */
    var onDismiss: () -> Unit = {}

    /**
     * True while an automatic guest session is being created in the background. The signed-out state then says "Starting
     * free AI session…" without the "Try now" action, so the user does not tap an already-running action.
     */
    var autoGuestPending: () -> Boolean = { false }

    /** The clock the daily-limit state compares the renewal time with (tests). */
    var clock: () -> Long = System::currentTimeMillis

    /** The actions shown as chips or the prompt line by the last [render], in order (empty in a full-panel state). */
    var shown: List<AiToolEntry> = emptyList()
        private set

    /** The usage row or the full-panel state of the last [render] (tests), or null. */
    internal var noticeView: View? = null
        private set

    /** The full-panel state of the last [render], or null when the actions are shown. */
    var state: AiStateCopy? = null
        private set

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8f), dp(4f), dp(8f), dp(10f))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(20f))
        addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val chips = HashMap<AiTool, View>()
    private val rows = HashMap<AiSection, HorizontalScrollView>()
    private val rowScroll = HashMap<AiSection, Int>()

    init {
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    /** The chip (or the prompt line, for [AiTool.CHAT]) of [tool] in the current panel, or null. */
    fun tileFor(tool: AiTool): View? = chips[tool]

    /** U5.7 (Figma 36:948): opening the panel from the Write pill is announced, "AI tools open". */
    fun announceOpened() = announceForAccessibility(context.getString(R.string.u57_ai_tools_open))

    /** Back to the top and to the start of every row: called when the panel opens, so a new visit never inherits the last one. */
    fun resetScroll() {
        scroll.scrollTo(0, 0)
        rowScroll.clear()
        rows.values.forEach { it.scrollTo(0, 0) }
    }

    /** Rebuilds the panel from [tiles], the plan state and the theme. Called on open, theme and plan-state changes. */
    fun render() {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        // Positions survive a re-render (a plan-state refresh): chips must never move under the user's finger.
        val keepY = scroll.scrollY
        rows.forEach { (k, v) -> rowScroll[k] = v.scrollX }
        rows.clear()
        chips.clear()
        content.removeAllViews()
        val ui = AiUi(context, theme)
        val a = availability()
        val s = AiStates.forPanel(context, a, autoGuestPending(), clock())
        state = s
        if (s != null) {
            shown = emptyList()
            noticeView = statePane(ui, s).also { content.addView(it, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
            return
        }
        val entries = tiles()
        shown = entries
        noticeView = usageRow(ui, a)?.also { content.addView(it, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
        val sections = entries.filter { it.tool != AiTool.CHAT }.map { it.tool.section }.distinct()
        for (section in sections) {
            content.addView(ui.rowLabel(context.getString(sectionLabel(section))))
            val row = ui.scrollRow(*entries.filter { it.tool != AiTool.CHAT && it.tool.section == section }.map { chip(ui, it) }.toTypedArray())
            rows[section] = row
            content.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        entries.firstOrNull { it.tool == AiTool.CHAT }?.let { content.addView(promptLine(ui, it)) }
        post {
            scroll.scrollTo(0, keepY)
            rows.forEach { (k, v) -> rowScroll[k]?.let { x -> v.scrollTo(x, 0) } }
        }
    }

    private fun sectionLabel(s: AiSection) = when (s) {
        AiSection.FIX_TEXT -> R.string.ai_grid_section_fix_text
        AiSection.CHANGE_TONE -> R.string.ai_grid_section_change_tone
        AiSection.UNDERSTAND_REPLY -> R.string.ai_grid_section_understand
    }

    private fun tap(tool: AiTool, v: View) {
        if (haptics()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        onTool(tool)
    }

    private fun chip(ui: AiUi, e: AiToolEntry): View {
        lateinit var view: TextView
        view = ui.actionChip(AiMessages.tool(context, e.tool), AiMessages.toolDescription(context, e.tool), pro = e.locked, live = e.live) { tap(e.tool, view) }
        view.tag = e.tool
        chips[e.tool] = view
        return view
    }

    /**
     * Ask AI as the prompt line ("Tell AI what to do…", Figma 05): the chat is the one AI feature that takes free
     * instructions. A tap opens it and the keys come up under its message; nothing is sent until Send.
     */
    private fun promptLine(ui: AiUi, e: AiToolEntry): View {
        val hint = context.getString(R.string.ai_prompt_hint)
        val line = ui.row().apply {
            minimumHeight = dp(48f)
            setPadding(dp(12f), 0, dp(6f), 0)
            background = GradientDrawable().apply {
                cornerRadius = 24f * d
                setColor(theme.key)
                setStroke(dp(1f), if (theme.hasBorder) theme.border else theme.special)
            }
            tag = e.tool
            isClickable = true
            isFocusable = true
            var name = context.getString(R.string.ai_prompt_desc, AiMessages.tool(context, AiTool.CHAT), hint)
            if (e.live) name = context.getString(R.string.ai_tile_in_progress, name)
            if (e.locked) name = context.getString(R.string.tool_pro, name)
            contentDescription = name
            setOnClickListener {
                tap(e.tool, this)
                onPrompt()
            }
            ui.asButton(this, null)
        }
        line.addView(View(context).apply { background = ui.icon(ToolIcon.CHAT, theme.hintText, 20f); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { marginEnd = dp(10f) })
        line.addView(
            TextView(context).apply {
                text = hint
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(theme.hintText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val size = when {
            e.locked -> dp(22f)
            e.live -> dp(10f)
            else -> dp(32f)
        }
        val mark = View(context).apply {
            background = when {
                e.locked -> ProCrownDrawable(context, theme.key, size)
                e.live -> DotDrawable(theme.accent, size)
                else -> SparkleBadgeDrawable(context, size)
            }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        line.addView(mark, LinearLayout.LayoutParams(size, size).apply { marginStart = dp(8f); marginEnd = dp(4f) })
        chips[e.tool] = line
        return FrameLayout(context).apply {
            setPadding(dp(3f), dp(8f), dp(3f), 0)
            addView(line, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    /** The usage pill and, on a known free plan, the plans link: one compact row above the chips. Null when nothing is known. */
    private fun usageRow(ui: AiUi, a: AiAvailability?): View? {
        val usage = a?.let { AiMessages.usage(context, it) }
        val link = a?.planRank?.let { if (it <= 0) AiLink.UPGRADE else null }
        if (usage == null && link == null) return null
        val row = ui.row().apply {
            minimumHeight = dp(40f)
            setPadding(dp(3f), 0, 0, 0)
        }
        if (usage != null) row.addView(ui.pill(usage))
        row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        if (link != null) row.addView(ui.plansChip(AiMessages.link(context, link)) { onLink(link) })
        return row
    }

    /** A full-panel state: the message, then its buttons under it (the panel scrolls when the screen is short). */
    private fun statePane(ui: AiUi, s: AiStateCopy): View {
        if (s.emptyStyle) {
            // U5.3: signed out and offline are the keyboard's empty states: a glyph, what happened, what still works, one step.
            return ui.emptyState(s, haptics = haptics) { act ->
                when {
                    act.retry -> onRetry()
                    act.dismiss -> onDismiss()
                    act.link != null -> onLink(act.link)
                }
            }
        }
        val pane = ui.column(4f, 4f).apply { gravity = Gravity.CENTER_HORIZONTAL }
        pane.addView(ui.stateMessage(s.title, s.body), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        s.actions.forEach { act ->
            pane.addView(
                ui.button(act.label, primary = act.primary) {
                    when {
                        act.retry -> onRetry()
                        act.dismiss -> onDismiss()
                        act.link != null -> onLink(act.link)
                    }
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(dp(12f), dp(4f), dp(12f), 0) },
            )
        }
        return pane
    }

    companion object {
        private const val DEFAULT_HEIGHT_DP = 260f
    }
}
