package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.toolbar.ToolIcon

/**
 * A quick action of the AI tools grid (ADR 0041): it runs on the field's text (the selection, else the sentence before the
 * cursor) and its result opens in the review panel above the bar (Replace / Insert / Copy / Retry), as the AI row's
 * Grammar and Rewrite chips did. Each is one `/ai/transform` task the server serves (contract `TransformTask`, `Tone`).
 */
enum class AiQuickAction(val task: AiTask) {
    GRAMMAR(AiTask.Grammar),
    REWRITE(AiTask.Rewrite(null)),
    SIMPLIFY(AiTask.Simplify()),
    SHORTEN(AiTask.Rewrite(null, mode = AiRewriteMode.SHORTEN)),
    EXPAND(AiTask.Rewrite(null, mode = AiRewriteMode.EXPAND)),
    CLARIFY(AiTask.Rewrite(null, mode = AiRewriteMode.CLARIFY)),
    PROFESSIONAL(AiTask.Rewrite(AiTone.PROFESSIONAL)),
    FRIENDLY(AiTask.Rewrite(AiTone.FRIENDLY)),
    POLITE(AiTask.Rewrite(AiTone.POLITE)),
    CONCISE(AiTask.Rewrite(AiTone.CONCISE)),
    APOLOGETIC(AiTask.Rewrite(AiTone.APOLOGETIC)),
    HONORIFIC(AiTask.Rewrite(AiTone.HONORIFIC)),
    ROMANTIC(AiTask.Rewrite(AiTone.ROMANTIC)),
    CONFIDENT(AiTask.Rewrite(AiTone.CONFIDENT)),
    FUNNY(AiTask.Rewrite(AiTone.FUNNY)),
    PERSUASIVE(AiTask.Rewrite(AiTone.PERSUASIVE)),
}

/**
 * The chip rows of the Write with AI panel (U2.1, Figma 05 "A · Actions"), top to bottom: Improve (the quick fixes),
 * Tone (the rewrite tones), Understand & reply (Assist's actions, Translate, Write Email). The names are the grid's
 * section names of ADR 0041; Ask AI ([AiTool.CHAT]) is the prompt line under the rows, not a chip.
 */
enum class AiSection { FIX_TEXT, CHANGE_TONE, UNDERSTAND_REPLY }

/**
 * The actions of the Write with AI panel (ADR 0041, U2.1), each an AI feature that works today, in chip order: by row
 * ([section]) and, within a row, most used first:
 *
 * - the [quick] actions run on the field's text with the review panel (`/ai/transform`);
 * - [REPLY], [EXPLAIN], [SUMMARIZE] and [FORMAT] open AI Assist on that action (ADR 0031): they read a received or
 *   selected text (the selection, or a copied message pasted on a tap) and their result is inserted, not swapped in
 *   (`/ai/replies`, `/ai/transform`);
 * - [TRANSLATE] opens translate mode (ADR 0037, `/ai/translate`);
 * - [EMAIL] opens Write Email (`/ai/drafts`);
 * - [CHAT] ("Ask AI", T8.5) opens the in-keyboard writing-assistant chat (`/ai/chat`): the panel's prompt line.
 *
 * There is no bare "AI Assist" entry: its actions are the panel's own chips, so it duplicated them.
 */
enum class AiTool(val icon: ToolIcon, val quick: AiQuickAction? = null, val assist: AiAssistAction? = null) {
    GRAMMAR(ToolIcon.GRAMMAR, quick = AiQuickAction.GRAMMAR),
    SHORTEN(ToolIcon.SHORTEN, quick = AiQuickAction.SHORTEN),
    CLARIFY(ToolIcon.CLARIFY, quick = AiQuickAction.CLARIFY),
    SIMPLIFY(ToolIcon.SIMPLIFY, quick = AiQuickAction.SIMPLIFY),
    REWRITE(ToolIcon.REWRITE, quick = AiQuickAction.REWRITE),
    EXPAND(ToolIcon.EXPAND_TEXT, quick = AiQuickAction.EXPAND),
    PROFESSIONAL(ToolIcon.PROFESSIONAL, quick = AiQuickAction.PROFESSIONAL),
    FRIENDLY(ToolIcon.FRIENDLY, quick = AiQuickAction.FRIENDLY),
    POLITE(ToolIcon.POLITE, quick = AiQuickAction.POLITE),
    HONORIFIC(ToolIcon.HONORIFIC, quick = AiQuickAction.HONORIFIC),
    CONCISE(ToolIcon.CONCISE, quick = AiQuickAction.CONCISE),
    CONFIDENT(ToolIcon.CONFIDENT, quick = AiQuickAction.CONFIDENT),
    APOLOGETIC(ToolIcon.APOLOGETIC, quick = AiQuickAction.APOLOGETIC),
    PERSUASIVE(ToolIcon.PERSUASIVE, quick = AiQuickAction.PERSUASIVE),
    ROMANTIC(ToolIcon.ROMANTIC, quick = AiQuickAction.ROMANTIC),
    FUNNY(ToolIcon.FUNNY, quick = AiQuickAction.FUNNY),
    REPLY(ToolIcon.REPLY, assist = AiAssistAction.REPLY),
    SUMMARIZE(ToolIcon.SUMMARIZE, assist = AiAssistAction.SUMMARIZE),
    EXPLAIN(ToolIcon.EXPLAIN, assist = AiAssistAction.EXPLAIN),
    TRANSLATE(ToolIcon.TRANSLATE),
    FORMAT(ToolIcon.FORMAT, assist = AiAssistAction.FORMAT),
    EMAIL(ToolIcon.EMAIL),
    CHAT(ToolIcon.CHAT),
    ;

    /** The rewrite tone of a tone tile, or null. */
    val tone: AiTone? get() = (quick?.task as? AiTask.Rewrite)?.tone

    /** The chip row the action sits in. */
    val section: AiSection
        get() = when {
            tone != null -> AiSection.CHANGE_TONE
            quick != null -> AiSection.FIX_TEXT
            else -> AiSection.UNDERSTAND_REPLY
        }

    /** The cached plan state says the plan does not include this tool (unknown state never locks). */
    fun lockedBy(a: AiAvailability): Boolean = when (this) {
        TRANSLATE -> a.locks(AiTaskKind.TRANSLATE)
        EMAIL -> a.locks(AiTaskKind.EMAIL)
        CHAT -> a.locks(AiTaskKind.CHAT)
        else -> a.locks(quick?.task?.kind ?: assist!!.kind)
    }

    /** Runs the tool: the same flows as the AI row's chips and the Assist and Email panels. */
    fun runOn(host: AiToolHost) {
        val q = quick
        val action = assist
        when {
            this == TRANSLATE -> host.openTranslate()
            this == EMAIL -> host.openEmail()
            this == CHAT -> host.openChat()
            q != null -> host.runQuick(q)
            action != null -> host.openAssist(action)
        }
    }
}

/** One tile: [locked] = the cached plan state excludes it (it still opens and says why, ADR 0031). */
data class AiToolEntry(val tool: AiTool, val locked: Boolean = false, val live: Boolean = false)

/** What the AI tools do (implemented by the service; faked in tests). */
interface AiToolHost {
    fun openTranslate()

    /** Runs [action] on the field's text; its result opens in the review panel above the bar. */
    fun runQuick(action: AiQuickAction)

    /** Opens AI Assist in place of the keys, on [action] when set. */
    fun openAssist(action: AiAssistAction?)

    fun openEmail()

    /** Opens the Ask AI chat in place of the keys (T8.5). */
    fun openChat()
}

object AiToolSet {
    /**
     * The panel's actions in order (U2.1): the Improve row, the Tone row, then Understand & reply, each most used first,
     * and Ask AI last (the prompt line). [emailFirst]: the field looks like an e-mail body, so Write Email leads its row and
     * that row comes first. Only the cached plan state is read (no call); signed out, offline or an update needed are the
     * panel's state, not locks. [live]: the tools whose task holds a kept session (ADR 0052), marked so a tap is known to
     * resume it.
     */
    fun tiles(availability: AiAvailability, emailFirst: Boolean = false, live: Set<AiTool> = emptySet()): List<AiToolEntry> {
        val order = if (emailFirst) {
            val reply = AiTool.entries.filter { it.section == AiSection.UNDERSTAND_REPLY && it != AiTool.EMAIL }
            listOf(AiTool.EMAIL) + reply + AiTool.entries.filter { it.section != AiSection.UNDERSTAND_REPLY }
        } else {
            AiTool.entries
        }
        return order.map { AiToolEntry(it, it.lockedBy(availability), it in live) }
    }
}
