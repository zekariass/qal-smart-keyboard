package com.qalsmartkeyboard.ime.ai

/** How an Assist action picks its output language (ADR 0031). */
enum class AiOutputRule {
    /** Translate: the preferred destination; any language. */
    DESTINATION,

    /** Explain, Summarise, Reply: the keyboard language; any language. */
    KEYBOARD,

    /** Rewrite, Make professional, Simplify: the language of the text ("Same as text"); may be changed. */
    SAME_BY_DEFAULT,

    /** Fix grammar: always the language of the text (the server refuses another one). */
    FIXED_SAME,
}

/** The eight actions of the AI Assist panel, in chip order, with what they are metered as. */
enum class AiAssistAction(val kind: AiTaskKind, val output: AiOutputRule, val regenerable: Boolean) {
    TRANSLATE(AiTaskKind.TRANSLATE, AiOutputRule.DESTINATION, false),
    EXPLAIN(AiTaskKind.EXPLAIN, AiOutputRule.KEYBOARD, false),
    GRAMMAR(AiTaskKind.GRAMMAR, AiOutputRule.FIXED_SAME, false),
    REWRITE(AiTaskKind.REWRITE, AiOutputRule.SAME_BY_DEFAULT, true),
    PROFESSIONAL(AiTaskKind.TONE, AiOutputRule.SAME_BY_DEFAULT, true),
    SIMPLIFY(AiTaskKind.REWRITE, AiOutputRule.SAME_BY_DEFAULT, true),
    REPLY(AiTaskKind.REPLY, AiOutputRule.KEYBOARD, true),
    SUMMARIZE(AiTaskKind.SUMMARIZE, AiOutputRule.KEYBOARD, false),
    FORMAT(AiTaskKind.FORMAT, AiOutputRule.SAME_BY_DEFAULT, true),
    ;

    companion object {
        /**
         * The request of [action] on [text] with output language [output] (null: same as the text). Regenerate sends a
         * higher [variation] (the contract's `variation`) with a new `Idempotency-Key`, for transforms and replies.
         * [intent]: the reply stance (REPLY only); [format]: the shape FORMAT produces.
         */
        fun task(
            action: AiAssistAction,
            output: String?,
            note: String = "",
            variation: Int = 0,
            intent: AiReplyIntent? = null,
            format: AiFormat = AiFormat.BULLETS,
        ): AiTask = when (action) {
            TRANSLATE -> AiTask.Translate(AiLanguages.plain(output ?: "en"))
            EXPLAIN -> AiTask.Explain(output ?: "en", variation)
            GRAMMAR -> AiTask.Grammar
            REWRITE -> AiTask.Rewrite(null, output, variation)
            PROFESSIONAL -> AiTask.Rewrite(AiTone.PROFESSIONAL, output, variation)
            SIMPLIFY -> AiTask.Simplify(output, variation)
            REPLY -> AiTask.Reply(output ?: "en", note.trim(), REPLY_COUNT, variation, intent)
            SUMMARIZE -> AiTask.Summarize(output ?: "en", AiLength.MEDIUM, variation)
            FORMAT -> AiTask.Format(format, output, variation)
        }

        const val REPLY_COUNT = 3
    }
}

/** Where the Assist panel's text came from. */
enum class AiSourceKind {
    NONE, SELECTION, FIELD,

    /** The text before the cursor, taken when the editor does not provably report its whole text (never labelled "whole field"). */
    BEFORE_CURSOR,
    CLIPBOARD, TYPED,
}

/** The Assist panel's text fields that the keys can type into. */
enum class AiAssistField { SOURCE, NOTE }

/** Why Run cannot send yet (shown under the button). */
enum class AiAssistProblem { NO_TEXT, TEXT_TOO_LONG, NOTE_TOO_LONG }

/** A short confirmation shown in the panel after an action. */
enum class AiNotice { NONE, COPIED, COPY_FAILED, CLIPBOARD_EMPTY, INSERT_FAILED, FIELD_EMPTY, REPLACE_REFUSED }

/** The step of the Assist panel. */
sealed interface AiAssistStep {
    data object Compose : AiAssistStep

    class Working(val action: AiAssistAction, val output: String?) : AiAssistStep

    /** [selected]: the reply suggestion picked (replies only). */
    class Result(val action: AiAssistAction, val output: String?, val result: AiResult, val selected: Int = 0) : AiAssistStep {
        val shownText: String get() = result.suggestions.getOrNull(selected) ?: result.text
    }

    class Failed(val action: AiAssistAction?, val failure: AiFailure) : AiAssistStep
}

/**
 * The AI Assist panel's state machine (ADR 0031), free of Views. Rules:
 *
 * - **Source priority:** the host's selection when the panel opens, else the whole field text (both read on the user's
 *   tap that opened the panel — the tap is the explicit act); else the user pastes the clipboard ([pasteFromClipboard],
 *   offered only when the clip's description says it holds text and it is not marked sensitive, read only on that tap)
 *   or types into the panel's text box. Nothing reads the clipboard content before the tap. Reply is the exception:
 *   the field holds the user's own draft, not the message being answered, so Reply never captures it — the received
 *   message comes from the selection, a paste or typing.
 * - **Pinned actions** ([openPinned], the AI tools grid's Reply / Explain / Summarise / Format tiles): the action is
 *   chosen already, so the panel does not offer the action list again — the grid was that choice. When text was
 *   captured on open, the action runs at once: one tap from grid to result. A paste or typed text still sends only
 *   through [run] (the user may want to adjust it first — a send costs credits).
 * - **Explicit send only:** [run], [regenerate] and [retry] are the only calls that send, each on a tap. One request at
 *   a time; [cancel] aborts it (the HTTP call is cancelled) and returns to editing with everything kept.
 * - **Output language** per action ([AiOutputRule]); a choice the user makes is kept for that action while the panel
 *   is open. Grammar's cannot be changed.
 * - **Plan locks:** an action the cached plan state does not include (or that the server refused with
 *   `FEATURE_NOT_ENTITLED` in this session) shows the upgrade link instead of sending.
 * - **Never auto-insert:** the result enters the host field only through [insert].
 *
 * User text (the source, the note, results) lives only in memory while the panel is open; nothing is logged.
 */
class AiAssistController(
    private val actions: AiActions,
    private val editor: AiEditor,
    private val clipboard: AiClipboard,
    private val post: (() -> Unit) -> Unit,
    /** The keyboard language (the default output of Explain, Summarise and Reply). */
    private val keyboardLanguage: () -> String,
    /** The translation destination language (the direction control's destination). */
    private val translateDefault: () -> String,
    newKey: () -> String = AiRunner::uuid,
    private val onChanged: () -> Unit = {},
) {
    private val runner = AiRunner(actions, post, newKey)
    private val hold = RetryHold()

    /** "Report" on the shown result. */
    val report = AiReporter(actions, post, { onChanged() }) { id -> (step as? AiAssistStep.Result)?.result?.requestId == id }

    val source = AiTextField(MAX_TEXT) { onChanged() }
    val note = AiTextField(MAX_NOTE) { onChanged() }

    var sourceKind: AiSourceKind = AiSourceKind.NONE
        private set
    var clip: ClipAvailability = ClipAvailability.NONE
        private set
    var action: AiAssistAction = AiAssistAction.TRANSLATE
        private set

    /** The user picked an action in this panel session (a paste then keeps it instead of preselecting Reply). */
    private var actionChosen = false

    /** The action was chosen by the grid tile that opened the panel: the compose step does not list actions again. */
    var actionPinned = false
        private set
    var step: AiAssistStep = AiAssistStep.Compose
        private set
    var typing: AiAssistField? = null
        private set
    var previewExpanded: Boolean = false
        private set
    var outputPickerOpen: Boolean = false
        private set
    var notice: AiNotice = AiNotice.NONE
        private set
    /** The reply stance (REPLY): null = the replies vary. Defaults to AGREE — see [selectAction]. */
    var replyIntent: AiReplyIntent? = null
        private set
    var intentPickerOpen: Boolean = false
        private set

    /** The user picked a stance (or Varied) in this panel session; the default then stops applying. */
    private var intentChosen = false
    /** The shape FORMAT produces. */
    var format: AiFormat = AiFormat.BULLETS
        private set

    private val picked = HashMap<AiAssistAction, String?>()
    private val sessionLocks = HashSet<AiTaskKind>()

    /** The account [sessionLocks] were learned for ([AiAvailability.accountGeneration]); another account forgets them. */
    private var locksGeneration = 0L
    private var selection: String? = null

    /** The whole field text captured on open ([AiSourceKind.FIELD]). */
    private var fieldText: String? = null

    /** The text before the cursor captured on open ([AiSourceKind.BEFORE_CURSOR]). */
    private var beforeCursor: String? = null
    private var lastRequest: AiRequest? = null
    private var lastAction: AiAssistAction? = null
    private var lastOutput: String? = null

    /**
     * [lastRequest] was sent and its failure allows the same `Idempotency-Key` again (no final answer arrived). False for a
     * request that never went out (blocked before sending), and kept when a Retry is blocked, so the key follows the failure
     * of the request that was actually sent, never the block.
     */
    private var retrySameKey = false

    val availability: AiAvailability get() = actions.availability
    val busy: Boolean get() = runner.busy

    /**
     * The first words of the text that was taken from the field without the user selecting it (AI-16), for the one-line
     * "Using: ..." cue while the request runs; null for a selection, a paste or typed text.
     */
    val sourceCue: String?
        get() = if (sourceKind == AiSourceKind.FIELD || sourceKind == AiSourceKind.BEFORE_CURSOR) AiTextTarget.cue(source.text) else null

    /**
     * Something the user would lose by dropping the panel: a text, a note, a chosen action or a step past the inputs
     * (ADR 0052: such a session is kept while the user is on the keys or in another AI task).
     */
    val hasSession: Boolean get() = !source.isBlank || !note.isBlank || actionChosen || actionPinned || step !is AiAssistStep.Compose

    /**
     * Opens the panel: the host's selection (if any) becomes the text, else — unless [captureField] is false — the
     * field's whole text when it has one; the clipboard's description is checked. Field text longer than the send
     * limit is still captured — the compose step's over-limit warning says why Run will not send, and the text can
     * be cut down in place.
     */
    fun open(captureField: Boolean = true) {
        reset()
        editor.commitComposition()
        val sel = editor.selectedText()
        if (!sel.isNullOrBlank()) {
            selection = sel
            source.set(sel)
            sourceKind = AiSourceKind.SELECTION
        } else if (captureField) {
            val field = editor.allText(MAX_TEXT * 2)?.takeIf { it.isNotBlank() }
            if (field != null) {
                source.set(field)
                fieldText = field
                sourceKind = AiSourceKind.FIELD
            } else {
                // The editor does not provably report its whole text: what is before the cursor is used and labelled so,
                // and Replace verifies exactly that tail (AI-02).
                val before = editor.textBeforeCursor(MAX_TEXT * 2)?.takeIf { it.isNotBlank() }
                if (before != null) {
                    source.set(before)
                    beforeCursor = before
                    sourceKind = AiSourceKind.BEFORE_CURSOR
                }
            }
        }
        clip = clipboard.availability()
        onChanged()
    }

    /**
     * Opens the panel on an action the grid tile already chose (Reply, Explain, Summarise, Format): the action list is
     * not offered again, and when text was captured on open the action runs at once — the tile tap was the explicit
     * send. Without text the compose step waits for a paste or typed text; those still send through [run] only.
     *
     * Reply is the exception on capture: a reply answers a message someone else sent, while the host field holds the
     * user's own draft — capturing it would answer the user's own words. So Reply takes the selection only; the
     * received message arrives through the paste chip (the clipboard is never read before its tap) or typing.
     */
    fun openPinned(a: AiAssistAction) {
        open(captureField = a != AiAssistAction.REPLY)
        selectAction(a)
        actionPinned = true
        if (!source.isBlank) run()
        onChanged()
    }

    /** Closes the panel: a running call is cancelled and every text is dropped. */
    fun close() {
        reset()
    }

    private fun reset() {
        runner.cancel()
        source.set("")
        note.set("")
        sourceKind = AiSourceKind.NONE
        selection = null
        fieldText = null
        beforeCursor = null
        hold.clear()
        step = AiAssistStep.Compose
        typing = null
        previewExpanded = false
        outputPickerOpen = false
        intentPickerOpen = false
        notice = AiNotice.NONE
        picked.clear()
        replyIntent = null
        intentChosen = false
        actionChosen = false
        actionPinned = false
        format = AiFormat.BULLETS
        lastRequest = null
        lastAction = null
        retrySameKey = false
    }

    // ------------------------------------------------------------------ source

    /** The user tapped "Paste from clipboard": the only place the clip's content is read. */
    fun pasteFromClipboard() {
        if (clip != ClipAvailability.TEXT) return
        val text = clipboard.readText()
        if (text.isNullOrBlank()) {
            clip = clipboard.availability()
            notice = AiNotice.CLIPBOARD_EMPTY
        } else {
            source.set(text)
            sourceKind = AiSourceKind.CLIPBOARD
            selection = null
            beforeCursor = null
            notice = AiNotice.NONE
            // A pasted clip is usually a received message: Reply (with its intent chips) unless an action was chosen.
            if (!actionChosen && !isLocked(AiAssistAction.REPLY)) action = AiAssistAction.REPLY
        }
        onChanged()
    }

    /** Empties the text box (the paste and type options come back). */
    fun clearSource() {
        source.clear()
        sourceKind = AiSourceKind.NONE
        selection = null
        beforeCursor = null
        previewExpanded = false
        clip = clipboard.availability()
        notice = AiNotice.NONE
        onChanged()
    }

    fun togglePreview() {
        previewExpanded = !previewExpanded
        onChanged()
    }

    /** The keys now type into [field] (the panel gives way to the keys and a field bar). */
    fun startTyping(field: AiAssistField) {
        if (step !is AiAssistStep.Compose) return
        typing = field
        if (field == AiAssistField.SOURCE && sourceKind == AiSourceKind.NONE) sourceKind = AiSourceKind.TYPED
        notice = AiNotice.NONE
        onChanged()
    }

    /** Typing is done (Done, Enter on a one-line field, Back): the panel is back. */
    fun endTyping() {
        if (typing == null) return
        typing = null
        if (sourceKind == AiSourceKind.TYPED && source.isBlank) sourceKind = AiSourceKind.NONE
        clip = clipboard.availability()
        onChanged()
    }

    /** The field the keys type into, or null. */
    val typingField: AiTextField? get() = when (typing) {
        AiAssistField.SOURCE -> source
        AiAssistField.NOTE -> note
        null -> null
    }

    // ------------------------------------------------------------------ action and output language

    fun selectAction(a: AiAssistAction) {
        if (busy) return
        action = a
        actionChosen = true
        outputPickerOpen = false
        intentPickerOpen = false
        notice = AiNotice.NONE
        // Most replies agree with what was said: that is the starting stance until the user picks another one (or
        // Varied) — a stance the user chose in this panel session is kept across action switches.
        if (a == AiAssistAction.REPLY && !intentChosen) replyIntent = AiReplyIntent.AGREE
        if (step !is AiAssistStep.Compose) step = AiAssistStep.Compose
        onChanged()
    }

    /** The output language of [a]: the user's choice in this panel, else the action's default. Null: same as the text. */
    fun outputLanguage(a: AiAssistAction = action): String? = if (picked.containsKey(a)) picked[a] else defaultOutput(a)

    fun defaultOutput(a: AiAssistAction): String? = when (a.output) {
        AiOutputRule.DESTINATION -> translateDefault().takeIf { actions.translationCatalog().isDestination(it) } ?: "en"
        AiOutputRule.KEYBOARD -> keyboardLanguage().takeIf { it in AiLanguages.ALL } ?: "en"
        AiOutputRule.SAME_BY_DEFAULT, AiOutputRule.FIXED_SAME -> null
    }

    fun canChooseOutput(a: AiAssistAction = action): Boolean = a.output != AiOutputRule.FIXED_SAME

    /**
     * The choices of the output picker (null = "Same as text"). Translate (ADR 0040) offers the translation catalogue's
     * destinations: the current one, the keyboard languages and the recent ones first ([SHORT_LIST] of them until "More
     * languages" shows all, [moreOutputs]); the LLM actions write in the keyboard's languages.
     */
    fun outputChoices(a: AiAssistAction = action): List<String?> = when (a.output) {
        AiOutputRule.SAME_BY_DEFAULT -> listOf<String?>(null) + AiLanguages.ALL
        AiOutputRule.FIXED_SAME -> listOf(null)
        AiOutputRule.DESTINATION -> translationOutputs(a).let { if (showAllOutputs) it else it.take(SHORT_LIST) }
        else -> AiLanguages.ALL
    }

    /** More translation languages exist than the short list shows (the picker then ends with "More languages"). */
    fun hasMoreOutputs(a: AiAssistAction = action): Boolean =
        a.output == AiOutputRule.DESTINATION && !showAllOutputs && translationOutputs(a).size > SHORT_LIST

    /** "More languages": the picker lists every translation destination. */
    fun moreOutputs() {
        if (showAllOutputs) return
        showAllOutputs = true
        onChanged()
    }

    private var showAllOutputs = false

    private fun translationOutputs(a: AiAssistAction): List<String> {
        val chosen = outputLanguage(a)
        return TranslationLanguageSearch.order(actions.translationCatalog().destinations, listOfNotNull(chosen, translateDefault(), keyboardLanguage()))
            .map { it.code }
    }

    fun toggleOutputPicker() {
        if (!canChooseOutput()) return
        outputPickerOpen = !outputPickerOpen
        if (!outputPickerOpen) showAllOutputs = false
        if (outputPickerOpen) intentPickerOpen = false
        onChanged()
    }

    fun chooseOutput(language: String?) {
        val allowed = if (action.output == AiOutputRule.DESTINATION) language != null && actions.translationCatalog().isDestination(language)
        else language in outputChoices()
        if (!canChooseOutput() || !allowed) return
        picked[action] = language
        outputPickerOpen = false
        showAllOutputs = false
        onChanged()
    }

    /** The stance dropdown (REPLY): one quiet row in the compose step instead of a chip for every stance. */
    fun toggleIntentPicker() {
        if (busy || action != AiAssistAction.REPLY) return
        intentPickerOpen = !intentPickerOpen
        if (intentPickerOpen) outputPickerOpen = false
        onChanged()
    }

    /** A reply stance from the dropdown (REPLY); null is "Varied" — the three replies differ in stance. */
    fun chooseIntent(i: AiReplyIntent?) {
        if (busy || action != AiAssistAction.REPLY) return
        replyIntent = i
        intentChosen = true
        intentPickerOpen = false
        onChanged()
    }

    /** The shape FORMAT turns the text into. */
    fun chooseFormat(f: AiFormat) {
        if (busy || f == format) return
        format = f
        onChanged()
    }

    /** The cached plan state (or this session's refusal) says [a] is not part of the plan. */
    fun isLocked(a: AiAssistAction): Boolean {
        val now = availability
        return now.locks(a.kind) || (a.kind in sessionLocks && locksGeneration == now.accountGeneration)
    }

    /** Why [run] cannot send right now, or null. */
    val problem: AiAssistProblem?
        get() = when {
            source.isBlank -> AiAssistProblem.NO_TEXT
            source.overLimit -> AiAssistProblem.TEXT_TOO_LONG
            action == AiAssistAction.REPLY && note.overLimit -> AiAssistProblem.NOTE_TOO_LONG
            else -> null
        }

    // ------------------------------------------------------------------ sending (explicit taps)

    /** The Run button: sends the selected action on the text. */
    fun run() {
        if (busy || typing != null) return
        val a = action
        if (isLocked(a)) {
            step = AiAssistStep.Failed(a, AiFailure.NotEntitled)
            onChanged()
            return
        }
        AiGate.block(availability)?.let {
            // Nothing went out: Retry runs the inputs as they are then, not an older request.
            lastRequest = null
            lastAction = null
            retrySameKey = false
            step = AiAssistStep.Failed(a, it)
            onChanged()
            return
        }
        if (problem != null) {
            onChanged()
            return
        }
        val output = outputLanguage(a)
        send(a, output, AiRequest(runner.key(), AiAssistAction.task(a, output, note.text, 0, replyIntent, format), source.text))
    }

    /** [request] is the one a Retry repeats; it has not been sent (yet). */
    private fun remember(a: AiAssistAction, output: String?, request: AiRequest) {
        lastRequest = request
        lastAction = a
        lastOutput = output
        retrySameKey = false
    }

    private fun send(a: AiAssistAction, output: String?, request: AiRequest) {
        remember(a, output, request)
        notice = AiNotice.NONE
        outputPickerOpen = false
        intentPickerOpen = false
        hold.clear()
        step = AiAssistStep.Working(a, output)
        onChanged()
        runner.start(request) { outcome ->
            step = when (outcome) {
                is AiOutcome.Success -> AiAssistStep.Result(a, output, outcome.result)
                is AiOutcome.Failure -> {
                    hold.note(outcome.failure)
                    retrySameKey = outcome.failure.retrySameKey
                    if (outcome.failure == AiFailure.NotEntitled) {
                        val generation = availability.accountGeneration
                        if (generation != locksGeneration) sessionLocks.clear()
                        locksGeneration = generation
                        sessionLocks += a.kind
                    }
                    AiAssistStep.Failed(a, outcome.failure)
                }
            }
            onChanged()
        }
    }

    /** Another version (Rewrite, Make professional, Simplify, Summarise, Explain, Reply): a new key and the next `variation`. */
    fun regenerate() {
        val r = step as? AiAssistStep.Result ?: return
        val prev = lastRequest ?: return
        if (busy || !r.action.regenerable) return
        // The new request (a new key, the next variation) is made first: when it cannot go out now, it is what a later
        // Retry sends, never the answered request again (whose key the server would replay with the same answer).
        val next = AiRequest(runner.key(), prev.task.withNextVariation(), prev.text)
        AiGate.block(availability)?.let {
            remember(r.action, r.output, next)
            step = AiAssistStep.Failed(r.action, it)
            onChanged()
            return
        }
        send(r.action, r.output, next)
    }

    /**
     * Retry after a failure: the same key when the request was sent and may have reached the server without a final
     * answer, else a new one. A Retry blocked again (still offline) keeps that decision.
     */
    fun retry() {
        val f = step as? AiAssistStep.Failed ?: return
        val prev = lastRequest
        val a = lastAction
        if (busy) return
        if (prev == null || a == null || f.failure == AiFailure.NotEntitled) {
            step = AiAssistStep.Compose
            run()
            return
        }
        AiGate.block(availability)?.let {
            step = AiAssistStep.Failed(a, it)
            onChanged()
            return
        }
        hold.early(f.failure)?.let { // Retry-After is not over yet
            step = AiAssistStep.Failed(a, it)
            onChanged()
            return
        }
        send(a, lastOutput, AiRequest(if (retrySameKey) prev.requestId else runner.key(), prev.task, prev.text))
    }

    /** Cancel while working: the call is aborted; the inputs stay for another try. */
    fun cancel() {
        runner.cancel()
        step = AiAssistStep.Compose
        onChanged()
    }

    /** From a result or an error back to the inputs. */
    fun backToEdit() {
        if (busy) runner.cancel()
        step = AiAssistStep.Compose
        notice = AiNotice.NONE
        onChanged()
    }

    fun selectSuggestion(index: Int) {
        val r = step as? AiAssistStep.Result ?: return
        if (index !in r.result.suggestions.indices) return
        step = AiAssistStep.Result(r.action, r.output, r.result, index)
        onChanged()
    }

    // ------------------------------------------------------------------ applying

    /** The source is the host's selection, unchanged, so "Replace selection" is offered. */
    val canReplaceSelection: Boolean
        get() = sourceKind == AiSourceKind.SELECTION && selection != null && source.text == selection

    /** The source is the host's whole field text, unchanged in the box, so "Replace" is offered. */
    val canReplaceField: Boolean
        get() = sourceKind == AiSourceKind.FIELD && fieldText != null && source.text == fieldText

    /** The source is the text before the cursor, unchanged in the box: "Replace" verifies exactly that tail. */
    val canReplaceBeforeCursor: Boolean
        get() = sourceKind == AiSourceKind.BEFORE_CURSOR && beforeCursor != null && source.text == beforeCursor

    /**
     * Commits the shown result: with [replace] it replaces the selection, the field text or the text before the cursor
     * it came from, if it still reads the same; if not, nothing is changed and [AiApplied.ORIGINAL_CHANGED] says so (the
     * result is never inserted next to the original on its own, AI-02). Without [replace] it is inserted at the cursor
     * (after the selection, if any).
     */
    fun insert(replace: Boolean): AiApplied {
        val r = step as? AiAssistStep.Result ?: return AiApplied.FAILED
        val text = r.shownText
        editor.commitComposition()
        val applied = when {
            replace && canReplaceSelection -> {
                val sel = selection ?: return AiApplied.FAILED
                if (editor.replaceSelection(sel, text)) AiApplied.REPLACED else AiApplied.ORIGINAL_CHANGED
            }
            replace && canReplaceField -> {
                val whole = fieldText ?: return AiApplied.FAILED
                if (editor.replaceAll(whole, text)) AiApplied.REPLACED else AiApplied.ORIGINAL_CHANGED
            }
            replace && canReplaceBeforeCursor -> {
                val before = beforeCursor ?: return AiApplied.FAILED
                if (editor.replaceBeforeCursor(before, text)) AiApplied.REPLACED else AiApplied.ORIGINAL_CHANGED
            }
            else -> if (editor.insertAtCursor(text)) AiApplied.INSERTED else AiApplied.FAILED
        }
        if (applied == AiApplied.FAILED || applied == AiApplied.ORIGINAL_CHANGED) {
            notice = if (applied == AiApplied.FAILED) AiNotice.INSERT_FAILED else AiNotice.REPLACE_REFUSED
            onChanged()
        }
        return applied
    }

    /** Copies the shown result (a sensitive clip, like every AI result). */
    fun copy(): Boolean {
        val r = step as? AiAssistStep.Result ?: return false
        val ok = clipboard.copyResult(r.shownText)
        notice = if (ok) AiNotice.COPIED else AiNotice.COPY_FAILED
        onChanged()
        return ok
    }

    companion object {
        /** `TransformRequest.text`, `TranslateRequest.text` and `RepliesRequest.contextText` (characters). */
        const val MAX_TEXT = 5000

        /** `RepliesRequest.instructions`. */
        const val MAX_NOTE = 1000

        /** Translate's output picker shows this many languages before "More languages" (ADR 0040). */
        const val SHORT_LIST = 8
    }
}
