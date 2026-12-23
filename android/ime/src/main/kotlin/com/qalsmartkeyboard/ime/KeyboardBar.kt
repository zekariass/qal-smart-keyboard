package com.qalsmartkeyboard.ime

import android.content.Context
import android.widget.FrameLayout
import com.qalsmartkeyboard.ime.ai.AiBlock
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import com.qalsmartkeyboard.ime.ai.AiToolbarView
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.ToolContext
import com.qalsmartkeyboard.ime.toolbar.ToolSet

/**
 * The one bar above the keys: the [strip] (tools button, mode pill, Write pill and shortcuts / suggestions / the Fidel row, mic). Always
 * [CandidateStripView.HEIGHT_DP] tall, so switching modes, languages, tools or fields never changes the keyboard's idle
 * height (ADR 0007 D45, ADR 0035). The quick actions' result panel (working, review, errors) is [ai], a separate view
 * above this bar that is shown only while it has content.
 *
 * States of the middle (the smart bar, U1.1; the strip's own doc has the layout):
 * - **idle**: the Tools grid button, the Write pill (the AI entry: opens the AI tools grid in place of the keys,
 *   ADR 0041), Translate (opens the translate panel above the bar, ADR 0037), Clipboard, Emoji, Settings and the
 *   microphone ([ToolSet.shortcutCandidates] for the field);
 * - **composing** (phonetic candidates, Latin autocorrect): the grid and the microphone stay, the middle is three
 *   suggestion slots, the middle slot being the word Space commits;
 * - **Fidel row** (am/ti two-key layout, right after a consonant): the grid and the consonant's forms;
 * - **tool panel open** ([CandidateStripView.panelTitle]: tools, clipboard, AI tools): a back arrow and the panel's title;
 * - **sensitive field** (password, email, ...; [com.qalsmartkeyboard.ime.ai.AiToolbarController.visible] false): no AI
 *   shortcuts, no candidates; clipboard and emoji only where the field allows them ([ToolContext]); Passwords first in a
 *   password field (ADR 0051);
 * - **inline autofill chips** ([inlineRow], ADR 0051): an autofill service's suggestions in the middle, in every field.
 *
 * Nothing here reads or sends text: only the AI tools' tiles do, on a tap.
 */
class KeyboardBar(context: Context, val strip: CandidateStripView, val ai: AiToolbarView) : FrameLayout(context) {
    /**
     * The field's tool context without the AI part (the service sets it from the field profile, the voice and
     * writing-mode state); the bar adds the AI client's state ([toolContext]).
     */
    var fieldContext: () -> ToolContext = { ToolContext(InputProfile.DEFAULT) }

    /** A shortcut was tapped. The service routes it through its tools controller. */
    var onTool: (Tool) -> Unit = {}

    /**
     * Inline autofill chips (ADR 0051): over the strip's middle while they show, between the tools button and the
     * microphone.
     */
    val inlineRow = InlineSuggestionRow(context)

    init {
        addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(inlineRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        strip.onShortcut = { t -> onTool(t) }
        ai.onRendered = { sync() } // the plan state (locks) or the field's AI permission may have changed
        sync()
    }

    /** The field's full tool context: [fieldContext] plus whether the AI client is attached, allowed and blocked or locked. */
    fun toolContext(): ToolContext {
        val c = ai.controller
        val allowed = c?.visible == true
        val a = if (allowed) c?.availability else null
        return fieldContext().copy(
            aiReady = allowed,
            aiBlocked = a != null && a.block != AiBlock.NONE,
            translateLocked = a?.locks(AiTaskKind.TRANSLATE) == true,
            // The AI tools offer every feature: the entry is locked only when the plan includes none of them.
            aiLocked = a != null && AiTaskKind.entries.all { a.locks(it) },
            chatLocked = a?.locks(AiTaskKind.CHAT) == true,
            emailLocked = a?.locks(AiTaskKind.EMAIL) == true,
        )
    }

    /**
     * The bar is as tall as its [strip], whatever the inline row holds: a chip is a system-drawn surface that measures as
     * large as it is allowed to, which stretched the whole keyboard window over the app (the keys pushed off the bottom).
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        strip.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec.let {
            if (MeasureSpec.getMode(it) == MeasureSpec.EXACTLY) MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(it), MeasureSpec.AT_MOST) else it
        })
        val height = strip.measuredHeight
        if (inlineRow.visibility != GONE) {
            val lp = inlineRow.layoutParams as LayoutParams
            inlineRow.measure(
                MeasureSpec.makeMeasureSpec((width - lp.leftMargin - lp.rightMargin).coerceAtLeast(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
        }
        setMeasuredDimension(width, height)
    }

    /**
     * Shows or hides the inline chips' row. [micShown]: the microphone keeps its place at the right end. The strip then
     * leaves its middle empty ([CandidateStripView.inlineShown]).
     */
    fun showInline(show: Boolean, micShown: Boolean) {
        val d = resources.displayMetrics.density
        val lp = inlineRow.layoutParams as LayoutParams
        val left = (CandidateStripView.LEAD_DP * d).toInt()
        val right = if (micShown) (CandidateStripView.LEAD_DP * d).toInt() else 0
        if (lp.leftMargin != left || lp.rightMargin != right) {
            lp.leftMargin = left
            lp.rightMargin = right
            inlineRow.layoutParams = lp
        }
        inlineRow.visibility = if (show) VISIBLE else GONE
        strip.inlineShown = show
    }

    private var synced: ToolContext? = null

    /** Re-derives the strip's shortcuts from the field and the AI client; called on every key, so only on a change. */
    fun sync() {
        val context = toolContext()
        if (context == synced) return
        synced = context
        strip.setShortcuts(ToolSet.shortcutCandidates(context))
    }
}
