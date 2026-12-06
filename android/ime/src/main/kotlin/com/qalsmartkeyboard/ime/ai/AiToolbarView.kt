package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.Motion

/**
 * The quick actions' panel in place of the keys (ADR 0041, ADR 0052: exactly the key area): shown only while there is
 * something in it and it was not left ([AiToolbarController.showing]). CleverType's
 * layout language: a fixed header (back, the action's title), then the state — the working line, an error with its
 * action, or the review (original and result, alternatives) — and the buttons centred at the bottom. The idle keyboard
 * shows no panel. The actions themselves are tiles of the AI tools grid ([AiToolsPanelView]).
 *
 * The look is the [AiUi] kit's, the same the AI Assist, Write Email and chat panels draw with, so every AI panel of the
 * keyboard reads as one design. Plain Views like the rest of the keyboard (ADR 0003). It renders [AiToolbarController]
 * state only when that changes (taps, results), never per key, and holds user text only in its TextViews while the panel
 * is open. Nothing here logs.
 */
class AiToolbarView(context: Context) : LinearLayout(context) {
    var controller: AiToolbarController? = null

    /** Open the companion app at [AiLink] (sign-in, AI settings, upgrade, update). */
    var onLink: (AiLink) -> Unit = {}

    /** The back arrow: the service parks the panel (its request is kept) and shows the AI tools (ADR 0052). */
    var onBack: () -> Unit = { controller?.park() }

    /** The keyboard button: the service parks the panel and shows the keys. */
    var onKeys: () -> Unit = { controller?.park() }

    private val d = resources.displayMetrics.density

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
    private val footerBox = WrapRow(context).apply {
        centered = true
        tag = BUTTONS_TAG
    }

    /** The height to take while it has content: the key area's (ADR 0052). */
    var heightProvider: () -> Int = { 0 }

    /** Called after every [render] (the bar re-reads [AiToolbarController.visible] and the plan state). */
    var onRendered: () -> Unit = {}

    init {
        orientation = VERTICAL
        setBackgroundColor(theme.stripBg)
        footerBox.setPadding((6f * d).toInt(), 0, (6f * d).toInt(), (6f * d).toInt())
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, (52f * d).toInt()))
        addView(bodyBox, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(footerBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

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
            header.removeAllViews()
            bodyBox.removeAllViews()
            footerBox.removeAllViews()
            visibility = GONE
            onRendered()
            return
        }
        renderPanel(c)
        val was = visibility == VISIBLE
        visibility = if (bodyBox.childCount > 0) VISIBLE else GONE
        if (!was && visibility == VISIBLE) Motion.reveal(this, fromYPx = 8f * d) // instant with "Remove animations"
        onRendered()
    }

    private fun renderPanel(c: AiToolbarController) {
        header.removeAllViews()
        bodyBox.removeAllViews()
        footerBox.removeAllViews()
        val p = c.panel
        if (p is AiPanel.Closed) return
        val ui = AiUi(context, theme)
        header(ui, titleFor(taskOf(p)))
        when (p) {
            is AiPanel.Working -> workingPanel(ui, c)
            is AiPanel.Review -> reviewPanel(ui, c, p)
            is AiPanel.Failed -> failedPanel(ui, c, p)
            else -> Unit
        }
    }

    private fun taskOf(p: AiPanel): AiTask? = when (p) {
        is AiPanel.Working -> p.task
        is AiPanel.Review -> p.task
        is AiPanel.Failed -> p.task
        else -> null
    }

    // ------------------------------------------------------------------ header

    /** Back, then the action's title — the header of the AI Assist and chat panels, minus their full-editor button. */
    private fun header(ui: AiUi, title: String) {
        header.addView(ui.iconButton(AiIcons.BACK, context.getString(R.string.ai_panel_back)) { onBack() })
        header.addView(
            ui.label(title, 16f, bold = true).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                ViewCompat.setAccessibilityHeading(this, true)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
        )
        header.addView(ui.iconButton(AiIcons.KEYBOARD, context.getString(R.string.ai_panel_close)) { onKeys() })
    }

    /** The action's name as the grid's tiles speak it ("Fix grammar", "Friendly", "Shorter"). */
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
        else -> ""
    }

    // ------------------------------------------------------------------ states

    /** The working and failure states' content column, centred in the body both ways. */
    private fun centered(content: View): View = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(content)
    }

    private fun workingPanel(ui: AiUi, c: AiToolbarController) {
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                ProgressBar(context).apply {
                    isIndeterminate = true
                    contentDescription = context.getString(R.string.ai_working)
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LayoutParams((32f * d).toInt(), (32f * d).toInt()).apply { bottomMargin = (10f * d).toInt() },
            )
            addView(
                ui.label(context.getString(R.string.ai_working), 15f, secondary = true).apply {
                    ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, (18f * d).toInt())
                },
            )
            // The text that left the keyboard when the user did not select it: the first words and the way out (Cancel
            // releases the request on the server, nothing is charged).
            c.sourceCue?.let { cue ->
                addView(
                    ui.label(context.getString(R.string.ai_using_cue, cue), 13f, secondary = true).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding((20f * d).toInt(), 0, (20f * d).toInt(), (12f * d).toInt())
                    },
                )
            }
            addView(ui.button(context.getString(R.string.ai_cancel)) { c.cancel() })
        }
        bodyBox.addView(centered(content))
    }

    private fun failedPanel(ui: AiUi, c: AiToolbarController, p: AiPanel.Failed) {
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((28f * d).toInt(), 0, (28f * d).toInt(), 0)
            // The red caution disc: the failure is the one thing the panel is about.
            addView(
                TextView(context).apply {
                    text = "!"
                    textSize = 20f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(0xFFFFFFFF.toInt())
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFFE53935.toInt())
                    }
                    layoutParams = LayoutParams((30f * d).toInt(), (30f * d).toInt())
                },
            )
            addView(
                ui.label(failureMessage(p.failure), 15f).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, (14f * d).toInt(), 0, (20f * d).toInt())
                },
            )
            // The way forward is the one filled button (the failure's link when there is one). Retry and close share
            // one row side by side; any second link is a quiet pill under them.
            val link = p.failure.link
            val retry = canRetry(p.failure)
            if (link != null) addView(ui.button(linkLabel(link), primary = true) { onLink(link) })
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, (8f * d).toInt(), 0, 0)
            }
            if (retry) {
                row.addView(
                    ui.button(context.getString(R.string.ai_retry), primary = link == null) { c.retry() }.apply {
                        layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = (5f * d).toInt()
                        }
                    },
                )
            }
            row.addView(
                ui.button(context.getString(R.string.ai_close), primary = false) { c.close() }.apply {
                    layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (retry) marginStart = (5f * d).toInt()
                    }
                },
            )
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val quiet = ArrayList<View>()
            p.failure.extraLink?.let { l -> quiet += ui.chip(linkLabel(l)) { onLink(l) } }
            if (quiet.isNotEmpty()) {
                addView(
                    WrapRow(context).apply {
                        centered = true
                        quiet.forEach { addView(it) }
                        setPadding(0, (8f * d).toInt(), 0, 0)
                    },
                )
            }
        }
        bodyBox.addView(centered(content))
    }

    private fun canRetry(f: AiFailure) = when (f) {
        is AiFailure.QuotaExceeded, AiFailure.NotEntitled, AiFailure.OnDeviceOnly, is AiFailure.ConsentRequired,
        AiFailure.SignInRequired, AiFailure.AccountBlocked, AiFailure.UpdateRequired, AiFailure.LanguageUnsupported,
        AiFailure.ContentRejected, is AiFailure.InputTooLong, is AiFailure.Invalid, AiFailure.SameLanguage, AiFailure.DestinationGone,
        -> false
        else -> true
    }

    private fun reviewPanel(ui: AiUi, c: AiToolbarController, p: AiPanel.Review) {
        val reading = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding((14f * d).toInt(), 0, (14f * d).toInt(), 0)
            addView(ui.label(context.getString(R.string.ai_original), 12f, secondary = true, bold = true))
            addView(
                ui.label(p.original, 14f, secondary = true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, (2f * d).toInt(), 0, (8f * d).toInt())
                },
            )
            addView(ui.label(context.getString(R.string.ai_result), 12f, secondary = true, bold = true))
            addView(
                ui.label(p.shownText, 16f).apply { setPadding(0, (2f * d).toInt(), 0, (4f * d).toInt()) },
            )
        }
        // The text reads in the body's scroll; the alternatives and notes sit under it before the buttons.
        val scrollContent = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(reading)
            if (p.result.alternatives.isNotEmpty()) {
                val alts = LinearLayout(context).apply { orientation = HORIZONTAL }
                alts.addView(ui.chip(context.getString(R.string.ai_main_result), selected = p.selected < 0) { c.selectAlternative(-1) })
                p.result.alternatives.forEachIndexed { i, a ->
                    alts.addView(ui.chip(a.label ?: context.getString(R.string.ai_alternative, i + 1), selected = p.selected == i) { c.selectAlternative(i) })
                }
                addView(
                    HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(alts)
                        setPadding((10f * d).toInt(), 0, (10f * d).toInt(), 0)
                    },
                )
            }
            p.result.notes.take(2).forEach {
                addView(ui.label(it, 12f, secondary = true).apply { setPadding((14f * d).toInt(), (2f * d).toInt(), (14f * d).toInt(), 0) })
            }
        }
        bodyBox.addView(
            ScrollView(context).apply {
                addView(scrollContent)
                isFillViewport = false
            },
        )
        footerBox.addView(ui.button(context.getString(R.string.ai_replace), primary = true) { feedback(c.replace()) })
        footerBox.addView(ui.chip(context.getString(R.string.ai_insert)) { feedback(c.insert()) })
        footerBox.addView(
            ui.chip(context.getString(R.string.ai_copy)) {
                c.copy()
                Toast.makeText(context, R.string.ai_copied, Toast.LENGTH_SHORT).show()
            },
        )
        footerBox.addView(ui.chip(context.getString(R.string.ai_retry)) { c.retry() })
        footerBox.addView(ui.chip(context.getString(R.string.ai_cancel)) { c.close() })
    }

    private fun feedback(a: AiApplied) {
        val msg = when (a) {
            AiApplied.ORIGINAL_CHANGED -> R.string.ai_replace_refused
            AiApplied.FAILED -> R.string.ai_apply_failed
            else -> return
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------- messages

    private fun failureMessage(f: AiFailure): String = AiMessages.failure(context, f)

    private fun linkLabel(l: AiLink): String = AiMessages.link(context, l)

    /** The button row of the panel shown now (tests: every button fits), or null. */
    internal fun buttonRow(): WrapRow? = footerBox.takeIf { it.childCount > 0 }

    companion object {
        private const val BUTTONS_TAG = "ai-quick-buttons"
    }
}
