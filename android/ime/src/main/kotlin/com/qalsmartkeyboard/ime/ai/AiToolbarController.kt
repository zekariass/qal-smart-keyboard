package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.EditorOps
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import java.util.UUID

/** What the toolbar's panel shows. Held in memory only; closed on field change and keyboard hide. */
sealed interface AiPanel {
    data object Closed : AiPanel

    /** A request is in flight. The keyboard keeps typing; Cancel aborts the call. */
    class Working(val task: AiTask) : AiPanel

    /** The result, for review. [selected] is -1 for the main result, else the index of an alternative. */
    class Review(val task: AiTask, val original: String, val result: AiResult, val selected: Int = -1) : AiPanel {
        val shownText: String get() = if (selected in result.alternatives.indices) result.alternatives[selected].text else result.text
    }

    class Failed(val task: AiTask?, val failure: AiFailure) : AiPanel
}

/**
 * What a Replace or Insert did, for the user's feedback. [ORIGINAL_CHANGED]: Replace found the original no longer reading
 * the same (or could not be proven) and changed nothing: the result is never inserted next to the original on its own
 * (AI-02); the panel stays open for Insert or Copy.
 */
enum class AiApplied { REPLACED, INSERTED, ORIGINAL_CHANGED, FAILED }

/** The editor operations of the toolbar. Implemented over the adapter by [EditorAiAccess]; faked in tests. */
interface AiEditor {
    /** Commits the open composition as typed so the editor holds final text. */
    fun commitComposition()

    fun selectedText(): String?
    fun textBeforeCursor(n: Int): String?

    /** Replaces the selection if it still reads [expected]. */
    fun replaceSelection(expected: String, replacement: String): Boolean

    /** Replaces [expected] (the sentence and the whitespace after it) just before the cursor if it still reads so. */
    fun replaceBeforeCursor(expected: String, replacement: String): Boolean

    /** Inserts at the cursor (after a selection, if any), with a leading space when the text before is not whitespace. */
    fun insertAtCursor(text: String): Boolean

    /**
     * The whole text of the field (up to [max] characters), read only on an explicit tap ("Use text from this field");
     * null unless the editor provably reports all of it (never "what is before the cursor": that would be labelled and
     * replaced as the whole field, AI-02).
     */
    fun allText(max: Int): String? = null

    /** Replaces the whole field text with [replacement] if it still reads [expected]; false otherwise. */
    fun replaceAll(expected: String, replacement: String): Boolean = false

    /** Up to [n] characters after the cursor (after the selection's end), or null when the editor does not answer. */
    fun textAfterCursor(n: Int): String? = null

    /** The selection's (or the cursor's) absolute start as the editor last reported it; -1 when unknown. */
    val selectionStart: Int get() = -1

    /**
     * Replaces the field's text from [start] to [end] (absolute offsets) with [replacement] as one batch edit, only when
     * that range still reads [expected]; false (the field unchanged, the cursor where it was) otherwise (U2.2 Replace).
     */
    fun replaceRange(start: Int, end: Int, expected: String, replacement: String): Boolean = false
}

/**
 * The quick actions' state machine (A2.5), free of Views so it runs on the JVM: the AI tools grid's quick actions
 * ([AiQuickAction]: fix grammar, rewrite, simplify, the tones; ADR 0041) on the sentence or selection, and their review
 * panel above the bar. Translation has its own panel and state ([TranslateController], ADR 0037). Rules:
 *
 * - **Explicit action only:** the only code that calls [AiActions.submit] is [run] (a tap on a tile) and
 *   [retry] (a tap). Typing, selection changes and focus never send text.
 * - **Targets:** see [AiTextTarget]. Read at tap time, never earlier.
 * - **Non-blocking:** [AiActions.submit] returns at once; results arrive through [post] on the main
 *   thread. Keys keep working during a request; the panel stays open.
 * - **One at a time:** a tap on an action while a request is in flight is ignored (Cancel aborts
 *   it). A tap after a result or an error starts a new request with a fresh `Idempotency-Key`.
 * - **Retry:** after a network error, timeout, 503 or `REQUEST_IN_PROGRESS` the same key and the same
 *   original text are sent again (the server replays instead of charging twice); after anything
 *   else, and when asking for another result, a new key.
 * - **Never auto-insert or auto-send:** the result only enters the editor through [replace] or
 *   [insert], and nothing presses the host's Send.
 * - A request that is still running when the field changes or the keyboard hides is cancelled and
 *   its answer dropped, so it can never land in another field.
 */
class AiToolbarController(
    private val actions: AiActions,
    private val editor: AiEditor,
    /** Runs a block on the UI thread (the main handler); tests pass a direct executor. */
    private val post: (() -> Unit) -> Unit,
    private val copyToClipboard: (String) -> Unit,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
    private val onChanged: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var hold = RetryHold(clock)

    /** "Report" on the answer under review. */
    val report = AiReporter(actions, post, { onChanged() }) { id -> (panel as? AiPanel.Review)?.result?.requestId == id }

    var visible: Boolean = false
        private set
    var panel: AiPanel = AiPanel.Closed
        private set

    /**
     * ADR 0052: the panel was left for the keys or another AI task but its request (running or answered) is kept; the
     * grid marks the tile and a tap resumes it ([unpark]).
     */
    var parked: Boolean = false
        private set

    /** The panel is shown in the key area now: there is something in it and it was not left. */
    val showing: Boolean get() = visible && panel !is AiPanel.Closed && !parked

    /**
     * The first words of the text a request works on when the user did not select it (the whole field or the sentence
     * before the cursor), for the one-line "Using: ..." cue while it runs (AI-16); null for a selection.
     */
    val sourceCue: String? get() = source?.takeIf { it !is AiSource.Selection }?.let { AiTextTarget.cue(it.text) }

    /** The text the shown request works on (quoted while it runs, U2.1 B), or null. User text: never log it. */
    val originalText: String? get() = lastRequest?.text?.takeIf { panel !is AiPanel.Closed }

    /** The action of the request kept (running, answered or failed), or null. */
    val activeAction: AiQuickAction? get() = lastAction.takeIf { panel !is AiPanel.Closed }

    /**
     * Every action with a request kept: the shown or parked one ([activeAction]) and the answered or failed ones put aside
     * when another tile ran. Their grid tiles carry the "in progress" dot; a tap brings each back.
     */
    val liveActions: Set<AiQuickAction> get() = kept.keys + listOfNotNull(activeAction)

    /** A request put aside, with everything needed to show it again (its review or failure, its text, its retry). */
    private class Kept(val panel: AiPanel, val request: AiRequest, val source: AiSource?, val hold: RetryHold, val retrySameKey: Boolean)

    /**
     * ADR 0052 decisions 4 and 6: an answered (charged) or failed request of one action is kept when another tile runs, and
     * that tile's tap shows it again. One request runs at a time, so a running one is never put aside.
     */
    private val kept = LinkedHashMap<AiQuickAction, Kept>()
    val availability: AiAvailability get() = actions.availability

    private class Flight(val id: Long, val request: AiRequest, var call: AiCall? = null)

    private var flight: Flight? = null
    private var generation = 0L

    /** The text of the last request and its key, for [retry]; kept only while the panel is open. */
    private var lastRequest: AiRequest? = null
    private var lastAction: AiQuickAction? = null

    /**
     * [lastRequest] was sent and its failure allows the same `Idempotency-Key` again (no final answer arrived). False for a
     * request that never went out, and kept when a Retry is blocked, so the key follows the request actually sent.
     */
    private var retrySameKey = false
    private var source: AiSource? = null
    private var listener: AutoCloseable? = null
    private var lastRefreshMs = 0L
    private var refreshed = false

    init {
        listener = actions.addAvailabilityListener { post { onChanged() } }
    }

    /** A field was focused: show the toolbar where AI is allowed, drop everything of the last field. */
    fun onFieldStarted(profile: InputProfile, packageName: String?) {
        val hadPanel = panel !is AiPanel.Closed
        discard()
        val was = visible
        visible = profile.allowsAi
        if (was != visible || hadPanel) onChanged() // the dropped panel of the last field is cleared from the screen
    }

    /**
     * The user opened the AI tools or tapped an action: refresh plan state and the
     * offline token in the background, at most once per [REFRESH_WINDOW_MS] (the implementation
     * throttles its calls further). Showing the keyboard never refreshes (ADR 0007 D40): the toolbar
     * renders cached state until the user acts. Sends no text.
     */
    fun onToolbarOpened() {
        val now = clock()
        if (refreshed && now - lastRefreshMs < REFRESH_WINDOW_MS) return
        refreshed = true
        lastRefreshMs = now
        actions.refresh()
    }

    /**
     * The keyboard was hidden: a running request is cancelled and forgotten (its answer would arrive after the user left,
     * ADR 0007); an answer or an error stays parked for a quick return. [close] ends it for good.
     */
    fun onKeyboardHidden() {
        if (flight != null) {
            dropShown() // answered requests put aside stay for the grace period, like a shown answer
            onChanged()
        } else if (panel !is AiPanel.Closed) {
            parked = true
        }
    }

    /** Leaves the panel without losing the request (ADR 0052). */
    fun park() {
        if (panel is AiPanel.Closed || parked) return
        parked = true
        onChanged()
    }

    /** Shows the kept request again. */
    fun unpark() {
        if (!parked) return
        parked = false
        onChanged()
    }

    fun release() {
        discard()
        listener?.close()
        listener = null
    }

    // ---------------------------------------------------------------- actions (explicit taps)

    /** A tap on a quick action's tile. */
    fun run(action: AiQuickAction) {
        if (!visible) return
        onToolbarOpened()
        if (flight != null) {
            unpark() // one request at a time; Cancel aborts it: the running one is shown, never hidden behind a silent tap
            return
        }
        parked = false
        // Another tile: the request shown (answered or failed) is put aside, not dropped; this tile's own one comes back.
        val shownAction = lastAction
        val shownRequest = lastRequest
        if (shownAction != null && shownAction != action && panel !is AiPanel.Closed && shownRequest != null) {
            kept[shownAction] = Kept(panel, shownRequest, source, hold, retrySameKey)
        }
        kept.remove(action)?.let { k ->
            panel = k.panel
            lastAction = action
            lastRequest = k.request
            source = k.source
            hold = k.hold
            retrySameKey = k.retrySameKey
            onChanged()
            return
        }
        hold = RetryHold(clock)
        val task = action.task
        lastAction = action
        lastRequest = null
        source = null
        val block = blockFailure()
        if (block != null) {
            panel = AiPanel.Failed(null, block)
            onChanged()
            return
        }
        if (actions.availability.locks(task.kind)) {
            // The cached plan state says the plan does not include it: the upgrade link, and nothing is sent.
            panel = AiPanel.Failed(task, AiFailure.NotEntitled)
            onChanged()
            return
        }
        editor.commitComposition()
        val src = capture()
        when {
            src == null -> fail(null, AiFailure.NothingToProcess)
            src.text.length > AiTextTarget.MAX_CHARS -> fail(null, AiFailure.TooLong)
            else -> {
                source = src
                start(AiRequest(newKey(), task, src.text))
            }
        }
    }

    private fun capture(): AiSource? {
        val selected = editor.selectedText()
        if (!selected.isNullOrEmpty()) return AiSource.Selection(selected)
        // The field's text is the input, read automatically at tap time: the draft in the box is what the action
        // works on. One character more than the limit is asked for so an overflowing field is refused, not cut.
        val all = editor.allText(AiTextTarget.MAX_CHARS + 1)
        if (!all.isNullOrBlank()) return AiSource.Field(all)
        // An editor that reports nothing (or an empty one where the composition just committed): the sentence falls back.
        val before = editor.textBeforeCursor(AiTextTarget.LOOKBACK) ?: return null
        return AiTextTarget.sentenceBeforeCursor(before)
    }

    private fun blockFailure(): AiFailure? = when (actions.availability.block) {
        AiBlock.NONE -> null
        AiBlock.OFFLINE -> AiFailure.Offline
        AiBlock.SIGNED_OUT -> AiFailure.SignInRequired
        AiBlock.UPDATE_REQUIRED -> AiFailure.UpdateRequired
    }

    private fun start(request: AiRequest) {
        lastRequest = request
        retrySameKey = false
        val id = ++generation
        val f = Flight(id, request)
        flight = f
        hold.clear()
        panel = AiPanel.Working(request.task)
        onChanged()
        val call = actions.submit(request) { outcome -> post { onOutcome(id, outcome) } }
        if (flight === f) f.call = call else call.cancel()
    }

    private fun onOutcome(id: Long, outcome: AiOutcome) {
        val f = flight ?: return
        if (f.id != id) return // cancelled or superseded
        flight = null
        when (outcome) {
            is AiOutcome.Success -> {
                panel = AiPanel.Review(f.request.task, f.request.text, outcome.result)
                onChanged()
            }
            is AiOutcome.Failure -> {
                hold.note(outcome.failure)
                retrySameKey = outcome.failure.retrySameKey
                fail(f.request.task, outcome.failure)
            }
        }
    }

    private fun fail(task: AiTask?, failure: AiFailure) {
        panel = AiPanel.Failed(task, failure)
        onChanged()
    }

    /**
     * Retry after a failure (same key when the first attempt may have arrived, and the field still reads the same) or
     * "another result" from a review: a new key and the next `variation`, so the model does not answer the same prompt
     * again for another unit of quota (AI-06). The same key is used only when the request was sent; a Retry blocked again
     * (still offline) keeps that decision.
     */
    fun retry() {
        if (flight != null) return
        val prev = lastRequest
        val p = panel
        if (prev == null || source == null) {
            // A local failure (nothing to process, too long) or a block: read the editor again.
            lastAction?.let(::run)
            return
        }
        if (p is AiPanel.Review) {
            // Another result: the new request (a new key, the next variation) is made first. When it cannot go out now, it
            // is what a later Retry sends, never the answered request again (the server would replay the same answer).
            val next = AiRequest(newKey(), prev.task.withNextVariation(), prev.text)
            lastRequest = next
            retrySameKey = false
            blockFailure()?.let { return fail(next.task, it) }
            start(next)
            return
        }
        val block = blockFailure()
        if (block != null) {
            fail(prev.task, block)
            return
        }
        if (p is AiPanel.Failed) hold.early(p.failure)?.let { return fail(prev.task, it) } // Retry-After not over yet
        val sameKey = p is AiPanel.Failed && retrySameKey
        if (sameKey) {
            // The same key replays the first request, so it must still be that request: a field edited meanwhile starts over.
            editor.commitComposition()
            val now = capture()
            if (now == null || now.text != prev.text) {
                lastAction?.let(::run)
                return
            }
            source = now
        }
        start(AiRequest(if (sameKey) prev.requestId else newKey(), prev.task, prev.text))
    }

    /** Cancel: aborts the call and closes the panel. Requests of other actions put aside stay. */
    fun cancel() {
        dropShown()
        onChanged()
    }

    fun selectAlternative(index: Int) {
        val p = panel as? AiPanel.Review ?: return
        panel = AiPanel.Review(p.task, p.original, p.result, if (index in p.result.alternatives.indices) index else -1)
        onChanged()
    }

    fun copy() {
        val p = panel as? AiPanel.Review ?: return
        copyToClipboard(p.shownText)
    }

    /**
     * Replace the original with the shown text. When the original no longer reads the same (or cannot be proven) nothing
     * is changed and [AiApplied.ORIGINAL_CHANGED] is returned: the result is never inserted next to the original on its
     * own (AI-02); Insert and Copy stay available.
     */
    fun replace(): AiApplied {
        val p = panel as? AiPanel.Review ?: return AiApplied.FAILED
        val src = source ?: return AiApplied.FAILED
        editor.commitComposition()
        val text = p.shownText
        val replaced = when (src) {
            is AiSource.Selection -> editor.replaceSelection(src.text, text)
            is AiSource.Field -> editor.replaceAll(src.text, text)
            is AiSource.Sentence -> editor.replaceBeforeCursor(src.text + src.trailing, text + src.trailing)
        }
        if (!replaced) return AiApplied.ORIGINAL_CHANGED
        close()
        return AiApplied.REPLACED
    }

    /** Insert the shown text at the cursor, keeping the original. */
    fun insert(): AiApplied {
        val p = panel as? AiPanel.Review ?: return AiApplied.FAILED
        editor.commitComposition()
        val ok = editor.insertAtCursor(p.shownText)
        if (ok) close()
        return if (ok) AiApplied.INSERTED else AiApplied.FAILED
    }

    /** Close the panel (Done, or the result was applied). Requests of other actions put aside stay. */
    fun close() {
        dropShown()
        onChanged()
    }

    /** Drops every request, the ones put aside included (the field changed, the keyboard stayed hidden). */
    fun discardAll() {
        discard()
        onChanged()
    }

    /** Ends the shown request: a running call is cancelled. */
    private fun dropShown() {
        flight?.call?.cancel()
        flight = null
        generation++
        panel = AiPanel.Closed
        parked = false
        lastRequest = null
        lastAction = null
        retrySameKey = false
        source = null
    }

    private fun discard() {
        dropShown()
        kept.clear()
    }

    val inFlight: Boolean get() = flight != null

    companion object {
        /** Matches the plan-state cache of `:ai-client` (5 minutes). */
        const val REFRESH_WINDOW_MS = 5L * 60_000
    }
}

/** [AiEditor] over the keyboard's adapter. [commit] commits the open composition through the composer. */
class EditorAiAccess(private val adapter: InputConnectionAdapter, private val commit: () -> Unit) : AiEditor {
    private val ed: EditorOps? get() = adapter.editorOps()

    override fun commitComposition() = commit()

    override fun selectedText(): String? = ed?.getSelectedText()?.toString()

    override fun textBeforeCursor(n: Int): String? = ed?.getTextBeforeCursor(n)?.toString()

    override fun replaceSelection(expected: String, replacement: String): Boolean {
        val e = ed ?: return false
        if (e.getSelectedText()?.toString() != expected) return false
        return edit(e) { e.commitText(replacement) }
    }

    override fun replaceBeforeCursor(expected: String, replacement: String): Boolean {
        val e = ed ?: return false
        if (!e.getSelectedText().isNullOrEmpty()) return false
        if (e.getTextBeforeCursor(expected.length)?.toString() != expected) return false
        // Nothing is committed when the delete failed: the result never lands next to the original.
        return edit(e) { e.deleteSurroundingText(expected.length) && e.commitText(replacement) }
    }

    override fun insertAtCursor(text: String): Boolean {
        val e = ed ?: return false
        val selected = e.getSelectedText()
        if (!selected.isNullOrEmpty()) {
            val end = adapter.selectionEnd
            if (end >= 0) e.setSelection(end, end) else e.sendKey(collapseToEndKey(selected))
        }
        val before = e.getTextBeforeCursor(1)
        val space = if (!before.isNullOrEmpty() && !before.last().isWhitespace()) " " else ""
        return edit(e) { e.commitText(space + text) }
    }

    /** Only text the editor provably reports in full ([EditorOps.getAllText]); null otherwise, so callers fall back to the sentence. */
    override fun allText(max: Int): String? = ed?.getAllText(max)?.toString()

    override fun replaceAll(expected: String, replacement: String): Boolean {
        val e = ed ?: return false
        if (e.getAllText(expected.length + 1)?.toString() != expected) return false
        // Select by offsets and read the selection back. The "select all" menu action is no use here: Jetpack Compose
        // fields do select the text and then answer false, so the replace was refused with the whole draft selected and
        // the next key wiped it.
        val start = adapter.selectionStart
        val end = adapter.selectionEnd
        // Refused: the cursor goes back where it was (to the end when it is unknown), so nothing stays selected.
        fun putBack() { if (start >= 0 && end >= 0) e.setSelection(start, end) else e.setSelection(expected.length, expected.length) }
        e.setSelection(0, expected.length)
        if (e.getSelectedText()?.toString() != expected) {
            putBack()
            return false
        }
        if (edit(e) { e.commitText(replacement) }) return true
        putBack()
        return false
    }

    override fun textAfterCursor(n: Int): String? = ed?.getTextAfterCursor(n)?.toString()

    override val selectionStart: Int get() = minOf(adapter.selectionStart, adapter.selectionEnd)

    override fun replaceRange(start: Int, end: Int, expected: String, replacement: String): Boolean {
        val e = ed ?: return false
        if (start < 0 || end < start) return false
        val oldStart = adapter.selectionStart
        val oldEnd = adapter.selectionEnd
        // One batch edit: selecting the range, reading it back and committing over it are one change for the editor (and
        // one step of its undo). A range that no longer reads as expected is never written: the cursor goes back.
        e.beginBatchEdit()
        val ok = try {
            if (oldStart != start || oldEnd != end) e.setSelection(start, end)
            if (e.getSelectedText()?.toString() == expected) {
                e.commitText(replacement)
            } else {
                if (oldStart >= 0 && oldEnd >= 0) e.setSelection(oldStart, oldEnd)
                false
            }
        } finally {
            e.endBatchEdit()
        }
        adapter.editedExternally()
        return ok
    }

    /**
     * Runs [block] as one batch edit; its answer is whether the editor took the edit (false: the connection is gone,
     * nothing was applied, so the caller keeps the result on screen instead of reporting it applied).
     */
    private inline fun edit(e: EditorOps, block: () -> Boolean): Boolean {
        e.beginBatchEdit()
        val ok = try {
            block()
        } finally {
            e.endBatchEdit()
        }
        adapter.editedExternally()
        return ok
    }

    internal companion object {
        const val KEYCODE_DPAD_LEFT = 21
        const val KEYCODE_DPAD_RIGHT = 22

        /**
         * The arrow key that collapses a selection to its logical end. Arrow keys move visually: in right-to-left text
         * (Arabic, ADR 0034) the end is on the left. The selection's first strong character decides.
         */
        fun collapseToEndKey(selected: CharSequence): Int {
            for (c in selected) {
                when (Character.getDirectionality(c)) {
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return KEYCODE_DPAD_LEFT
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return KEYCODE_DPAD_RIGHT
                }
            }
            return KEYCODE_DPAD_RIGHT
        }
    }
}
