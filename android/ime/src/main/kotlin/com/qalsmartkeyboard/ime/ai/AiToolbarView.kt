package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import com.qalsmartkeyboard.ime.KeyboardMetrics
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.Motion
import com.qalsmartkeyboard.ime.toolbar.ToolIcon

/**
 * The quick actions' panel in place of the keys (ADR 0041, ADR 0052: exactly the key area; U2.1, Figma 05 B and C): shown
 * only while there is something in it and it was not left ([AiToolbarController.showing]). The idle keyboard shows no
 * panel; the actions themselves are chips of the Write with AI panel ([AiToolsPanelView]).
 *
 * Every state is a fixed header (back, the AI mark and the state's title, the keyboard button), a scrolling body and a
 * fixed footer with the state's actions (ADR 0052 decision 2), so a short landscape key area scrolls the body and never
 * squeezes Cancel, Retry or Close out of sight:
 * - **Working** ("Making it clearer…"): the original quoted, a soft shimmer in the AI gradient (still with "Remove
 *   animations"), and Cancel with the note that a cancelled request is not counted while its answer is not ready (the
 *   client asks the server to release it, ADR 0052 amendment);
 * - **Result**: the result, or with "Show changes" (remembered on the device) the word-level changes; the usage pill and
 *   ↻ (another version) in the header; Replace text, Insert at cursor and Copy as labelled buttons;
 * - **Failed**: the daily limit, signed out, offline and update needed as plain full-panel states with their one way on
 *   ([AiStates]); any other failure as its message with Retry and Close.
 *
 * The look is the [AiUi] kit's, so every AI panel reads as one design. Plain Views (ADR 0003), rendered on state changes
 * only, never per key; user text lives only in its TextViews while the panel is open. Nothing here logs.
 */
class AiToolbarView(context: Context) : LinearLayout(context) {
    var controller: AiToolbarController? = null

    /** Open the companion app at [AiLink] (sign-in, AI settings, upgrade, update, rewarded credits). */
    var onLink: (AiLink) -> Unit = {}

    /** The back arrow: the service parks the panel (its request is kept) and shows the AI actions (ADR 0052). */
    var onBack: () -> Unit = { controller?.park() }

    /** The keyboard button: the service parks the panel and shows the keys. */
    var onKeys: () -> Unit = { controller?.park() }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    /** The colours to draw with. Set by the service when the chosen theme changes; the panel is rebuilt with them. */
    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            setBackgroundColor(theme.stripBg)
            render()
        }

    private val header = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val bodyBox = LinearLayout(context).apply { orientation = VERTICAL }
    private val bodyScroll = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = true
        addView(bodyBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** The fixed footer: the state's actions (ADR 0052), always on screen. */
    private val footer = LinearLayout(context).apply { orientation = VERTICAL }
    private val buttons = WrapRow(context).apply {
        centered = true
        tag = BUTTONS_TAG
    }

    /** The height to take while it has content: the key area's (ADR 0052). */
    var heightProvider: () -> Int = { 0 }

    /** Called after every [render] (the bar re-reads [AiToolbarController.visible] and the plan state). */
    var onRendered: () -> Unit = {}

    /** The step of the last render, for the announcement of a new step. */
    private var lastStep: String? = null

    /** The shimmer of the working state shown now (tests: still with "Remove animations"), or null. */
    internal var shimmer: AiShimmerView? = null
        private set

    /** The working state's Cancel (tests), or null. */
    internal var cancelButton: View? = null
        private set

    /** The result text shown now (tests), or null. */
    internal var resultText: TextView? = null
        private set

    init {
        orientation = VERTICAL
        setBackgroundColor(theme.stripBg)
        footer.setPadding(dp(6f), 0, dp(6f), dp(4f))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(HEADER_DP)))
        addView(bodyScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(footer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

    /** A phone held sideways: the key area is short, so the header, paddings and the quote shrink (finding #6). */
    private val shortLandscape: Boolean
        get() = resources.configuration.let { KeyboardMetrics.isShortLandscape(it.screenWidthDp, it.screenHeightDp) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider()
        if (h > 0 && visibility != GONE) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /** Re-reads the controller and rebuilds the panel. Call on the main thread when the controller reports a change. */
    fun render() {
        val c = controller
        if (c == null || !c.showing) {
            clear()
            visibility = GONE
            lastStep = null
            onRendered()
            return
        }
        renderPanel(c)
        val was = visibility == VISIBLE
        visibility = if (bodyBox.childCount > 0) VISIBLE else GONE
        if (!was && visibility == VISIBLE) Motion.reveal(this, fromYPx = 8f * d) // instant with "Remove animations"
        onRendered()
    }

    private fun clear() {
        header.removeAllViews()
        bodyBox.removeAllViews()
        bodyBox.gravity = Gravity.NO_GRAVITY
        buttons.removeAllViews()
        footer.removeAllViews()
        shimmer = null
        cancelButton = null
        resultText = null
    }

    private fun renderPanel(c: AiToolbarController) {
        clear()
        val p = c.panel
        if (p is AiPanel.Closed) return
        val ui = AiUi(context, theme)
        header.layoutParams.height = dp(if (shortLandscape) HEADER_SHORT_DP else HEADER_DP)
        bodyBox.setPadding(dp(12f), dp(if (shortLandscape) 2f else 4f), dp(12f), dp(if (shortLandscape) 4f else 10f))
        val step: String
        when (p) {
            is AiPanel.Working -> {
                step = "working"
                workingPanel(ui, c, p)
            }
            is AiPanel.Review -> {
                step = "review"
                reviewPanel(ui, c, p)
            }
            is AiPanel.Failed -> {
                step = "failed"
                failedPanel(ui, c, p)
            }
            else -> return
        }
        if (buttons.childCount > 0) footer.addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        footer.visibility = if (footer.childCount > 0) VISIBLE else GONE
        if (step != lastStep && step == "review") announceForAccessibility(context.getString(R.string.ai_result_ready))
        lastStep = step
    }

    // ------------------------------------------------------------------ header

    /**
     * Back, the AI mark and [title] (a live region while working, so the step is heard), [extra] (the usage pill and ↻ of a
     * result), then the keyboard button.
     */
    private fun header(ui: AiUi, title: String, live: Boolean, vararg extra: View) {
        // Back closes an open report sheet first, as the system's Back does.
        header.addView(ui.iconButton(AiIcons.BACK, context.getString(R.string.ai_panel_back)) { if (controller?.report?.dismiss() != true) onBack() })
        header.addView(ui.sparkle(if (shortLandscape) 22f else 26f))
        header.addView(
            ui.label(title, 16f, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                ViewCompat.setAccessibilityHeading(this, true)
                if (live) ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
        )
        extra.forEach { header.addView(it) }
        header.addView(ui.iconButton(AiIcons.KEYBOARD, context.getString(R.string.ai_panel_close)) { onKeys() })
    }

    /** The action's name as the panel's chips speak it ("Fix grammar", "Friendly", "Shorter"). */
    private fun titleFor(task: AiTask?): String = when (task) {
        is AiTask.Grammar -> AiMessages.action(context, AiAssistAction.GRAMMAR)
        is AiTask.Simplify -> AiMessages.action(context, AiAssistAction.SIMPLIFY)
        is AiTask.Rewrite -> when {
            task.tone != null -> AiMessages.tone(context, task.tone)
            task.mode == AiRewriteMode.SHORTEN -> context.getString(R.string.ai_tool_shorten)
            task.mode == AiRewriteMode.EXPAND -> context.getString(R.string.ai_tool_expand)
            task.mode == AiRewriteMode.CLARIFY -> context.getString(R.string.ai_tool_clarify)
            else -> AiMessages.action(context, AiAssistAction.REWRITE)
        }
        else -> context.getString(R.string.top_bar_write_with_ai)
    }

    // ------------------------------------------------------------------ B · working

    private fun workingPanel(ui: AiUi, c: AiToolbarController, p: AiPanel.Working) {
        header(ui, AiMessages.workingQuick(context, p.task), live = true)
        // The text that left the keyboard, quoted: the user sees exactly what is being worked on (AI-16).
        c.originalText?.let { bodyBox.addView(ui.quote(it, if (shortLandscape) 1 else 2), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
        val card = ui.card().apply { setPadding(dp(14f), dp(if (shortLandscape) 8f else 14f), dp(14f), dp(if (shortLandscape) 8f else 14f)) }
        card.addView(AiShimmerView(context, theme).also { shimmer = it }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        card.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        bodyBox.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(if (shortLandscape) 4f else 10f) })
        // Footer: the note and Cancel, side by side, always on screen.
        val row = ui.row().apply { setPadding(dp(6f), dp(2f), 0, 0) }
        row.addView(
            ui.label(context.getString(R.string.ai_cancel_not_counted), 12f, secondary = true).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
        )
        row.addView(ui.button(context.getString(R.string.ai_cancel), AiIcons.CLOSE) { c.cancel() }.also { cancelButton = it })
        footer.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    // ------------------------------------------------------------------ C · result

    private fun reviewPanel(ui: AiUi, c: AiToolbarController, p: AiPanel.Review) {
        val sheet = c.report.sheet
        if (sheet != null) {
            header(ui, titleFor(p.task), live = false)
            val card = ui.card().apply { addView(ui.reportSheet(sheet, { c.report.send(it) }, { c.report.dismiss() }, shortLandscape)) }
            bodyBox.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return
        }
        val usage = AiMessages.usage(context, c.availability)?.let { ui.pill(it) }
        val again = ui.iconButton(AiIcons.REFRESH, context.getString(R.string.ai_regenerate)) { c.retry() }
        header(ui, titleFor(p.task), live = false, *listOfNotNull(usage, again).toTypedArray())
        val showChanges = AiResultPrefs.showChanges(context)
        val card = ui.card().apply { setPadding(dp(12f), dp(6f), dp(12f), dp(10f)) }
        card.addView(
            ui.segmented(listOf(context.getString(R.string.ai_result), context.getString(R.string.ai_show_changes)), if (showChanges) 1 else 0) { i ->
                AiResultPrefs.setShowChanges(context, i == 1)
                render()
            },
        )
        val text = ui.onCard(AiResultText.build(theme, p.original, p.shownText, showChanges), 16f).apply {
            setPadding(0, dp(6f), 0, 0)
            contentDescription = if (showChanges) AiResultText.description(context, p.original, p.shownText) else p.shownText
        }
        resultText = text
        card.addView(text)
        bodyBox.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (p.result.alternatives.isNotEmpty()) {
            val alts = ArrayList<View>()
            alts += ui.chip(context.getString(R.string.ai_main_result), selected = p.selected < 0) { c.selectAlternative(-1) }
            p.result.alternatives.forEachIndexed { i, a ->
                alts += ui.chip(a.label ?: context.getString(R.string.ai_alternative, i + 1), selected = p.selected == i) { c.selectAlternative(i) }
            }
            bodyBox.addView(ui.scrollRow(*alts.toTypedArray()).apply { setPadding(0, dp(4f), 0, 0) })
        }
        p.result.notes.take(2).forEach {
            bodyBox.addView(ui.label(it, 12f, secondary = true).apply { setPadding(dp(2f), dp(2f), dp(2f), 0) })
        }
        p.result.requestId?.let { id ->
            val row = ui.row(Gravity.END)
            row.addView(ui.reportButton(c.report.isReported(id)) { c.report.open(id) })
            bodyBox.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        buttons.addView(ui.button(context.getString(R.string.ai_replace_text), AiIcons.CHECK, primary = true) { feedback(c.replace()) })
        buttons.addView(ui.button(context.getString(R.string.ai_insert_at_cursor), ToolIcon.PLUS) { feedback(c.insert()) })
        buttons.addView(
            ui.button(context.getString(R.string.ai_copy), AiIcons.COPY) {
                c.copy()
                Toast.makeText(context, R.string.ai_copied, Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun feedback(a: AiApplied) {
        val msg = when (a) {
            AiApplied.ORIGINAL_CHANGED -> R.string.ai_replace_refused
            AiApplied.FAILED -> R.string.ai_apply_failed
            else -> return
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------ failures and E

    private fun failedPanel(ui: AiUi, c: AiToolbarController, p: AiPanel.Failed) {
        header(ui, titleFor(p.task), live = false)
        bodyBox.gravity = Gravity.CENTER_VERTICAL
        val state = AiStates.forFailure(context, p.failure, c.availability)
        if (state != null) {
            // The daily limit, signed out, offline, update: plain words and the one way on (U2.1 E).
            if (state.emptyStyle) {
                // U5.3: signed out and offline are the keyboard's empty states; their buttons are part of the view, and
                // Try again re-runs the same request (the controller keeps it).
                bodyBox.addView(
                    ui.emptyState(state, compact = shortLandscape) { act ->
                        when {
                            act.retry -> c.retry()
                            act.dismiss -> c.close()
                            act.link != null -> onLink(act.link)
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
                )
                return
            }
            bodyBox.addView(ui.stateMessage(state.title, state.body, compact = shortLandscape), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            state.actions.forEach { act ->
                buttons.addView(
                    ui.button(act.label, primary = act.primary) {
                        when {
                            act.retry -> c.retry()
                            act.dismiss -> c.close()
                            act.link != null -> onLink(act.link)
                        }
                    },
                )
            }
            return
        }
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16f), 0, dp(16f), 0)
            // The caution disc: the failure is the one thing the panel is about (left out when the key area is short).
            if (!shortLandscape) {
                addView(
                    TextView(context).apply {
                        text = "!"
                        textSize = 18f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(theme.onAccent)
                        gravity = Gravity.CENTER
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(theme.accent)
                        }
                        layoutParams = LayoutParams(dp(28f), dp(28f)).apply { bottomMargin = dp(8f) }
                    },
                )
            }
            addView(
                ui.label(AiMessages.failure(context, p.failure), 15f).apply {
                    gravity = Gravity.CENTER
                    ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
                },
            )
        }
        bodyBox.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // Footer: the way forward is the one filled button (the failure's link when there is one), then Retry and Close.
        val link = p.failure.link
        if (link != null) buttons.addView(ui.button(AiMessages.link(context, link), primary = true) { onLink(link) })
        if (canRetry(p.failure)) buttons.addView(ui.button(context.getString(R.string.ai_retry), AiIcons.REFRESH, primary = link == null) { c.retry() })
        buttons.addView(ui.button(context.getString(R.string.ai_close), AiIcons.CLOSE) { c.close() })
        p.failure.extraLink?.let { l -> buttons.addView(ui.button(AiMessages.link(context, l)) { onLink(l) }) }
    }

    /** A local failure (nothing to process, too long) may be retried: the field is read again. */
    private fun canRetry(f: AiFailure) = when (f) {
        AiFailure.NothingToProcess, AiFailure.TooLong -> true
        else -> AiGate.canRetry(f)
    }

    /** The button row of the panel shown now (tests: every button fits), or null. */
    internal fun buttonRow(): WrapRow? = buttons.takeIf { it.childCount > 0 && it.parent != null }

    /** The fixed footer (tests), or null when the state has no actions. */
    internal val footerView: View? get() = footer.takeIf { it.childCount > 0 }

    internal val bodyView: View get() = bodyBox

    companion object {
        private const val BUTTONS_TAG = "ai-quick-buttons"
        private const val HEADER_DP = 52f
        private const val HEADER_SHORT_DP = 48f
    }
}
