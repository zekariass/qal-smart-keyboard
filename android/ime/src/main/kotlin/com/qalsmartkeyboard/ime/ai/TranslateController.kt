package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.FieldTyping
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.TextSink

/** The translate mode's two language lists (they take the key area while open). */
enum class TranslatePicker { NONE, SOURCE, DESTINATION }

/**
 * What one tap on Translate took (U2.2, tap to translate). [text] is what was sent; [capped] says the message was longer
 * than the request limit and only its first part was sent.
 */
sealed interface TranslateTarget {
    val text: String
    val capped: Boolean

    /**
     * The host field's message: the selection, else the field's text. [snapshot] is the field's text as it was read on the
     * tap (before the cursor + the selection + after it, each side at most [TranslateController.READ_WINDOW] plus one, so
     * a message longer than the limit is still cut from its start); [start] is where [text]
     * begins in it; [windowStart] is the absolute offset of the snapshot's first character in the field (-1: unknown).
     */
    class Field(
        override val text: String,
        val snapshot: String,
        val start: Int,
        val windowStart: Int,
        val selection: Boolean,
        override val capped: Boolean,
    ) : TranslateTarget {
        override fun toString() = "TranslateTarget.Field(${text.length} chars)"
    }

    /** The clipboard's text ("Paste copied message", T8.13): a message someone sent; the result is copied, never replaced. */
    class Clipboard(override val text: String, override val capped: Boolean) : TranslateTarget {
        override fun toString() = "TranslateTarget.Clipboard(${text.length} chars)"
    }
}

/** The result card of translate mode. */
sealed interface TranslateStep {
    /** Nothing sent: the card offers Translate (and "Paste copied message" when the clipboard holds text). */
    data object Idle : TranslateStep

    /** A request is in flight; Cancel aborts it. */
    class Working(val task: AiTask.Translate, val target: TranslateTarget) : TranslateStep

    /** The translation. [selected] is -1 for the main result, else the index of an alternative. */
    class Result(val task: AiTask.Translate, val result: AiResult, val target: TranslateTarget, val selected: Int = -1) : TranslateStep {
        val shownText: String get() = if (selected in result.alternatives.indices) result.alternatives[selected].text else result.text

        /** The language of the shown text: as the server reported it (a catalogue language), else the destination's. */
        val language: String get() = result.language?.takeIf { it == task.destination.language || TranslationLanguages.current.isKnown(it) }
            ?: task.destination.language
    }

    /** [task] is null for a failure decided before a request was built (offline, signed out, nothing to translate). */
    class Failed(val task: AiTask.Translate?, val failure: AiFailure, val target: TranslateTarget? = null) : TranslateStep
}

/**
 * Translate mode's state (U2.2 "tap to translate", owner decision 2026-12-24; amends ADR 0037 and ADR 0052), free of Views
 * so it runs on the JVM. The language row and the result card sit above the keys, and **the keys keep typing into the app's
 * field**: there is no text box in the keyboard. It owns the [direction] (ADR 0031's [TranslationDirection]: one source of
 * truth, also read by AI Assist's Translate). Rules:
 *
 * - **Nothing is read or sent until the person taps Translate** ([translate]). Then the current message is read once
 *   through the input connection — the host selection if there is one, else the field's whole text (before + after the
 *   cursor, the open composition finished first) — capped at [MAX_TEXT], and sent as **one** translate request
 *   (metered as one TRANSLATE action, through [AiActions]). Opening translate mode, typing, a language change and a swap
 *   read and send nothing. "Paste copied message" ([pasteCopiedMessage]) is the only other send: the clip, on its tap.
 * - **Out of date:** while a field result is shown (or its request runs), the field is compared with what was read on
 *   the tap whenever the editor reports a change ([onFieldChanged]); an edit, a new language or a swap marks the result
 *   [outOfDate]. It never re-sends by itself: the card offers Translate again.
 * - **Replace** ([replace]) puts the shown translation over exactly the range that was sent, as one undoable batch edit,
 *   and only after reading that range back: if the field no longer holds what was sent, nothing is written and the result
 *   is marked out of date. It never presses the host's Send.
 * - **Retry:** after a network error, timeout, 503 or `REQUEST_IN_PROGRESS` the same `Idempotency-Key` and text (unless the
 *   field changed since, then it is a new tap: the field is read again, new key); after anything else a new key.
 * - **Blocked / locked:** offline, signed out or update needed ([AiGate.block]) and a plan without translation
 *   ([AiAvailability.locks]) show as [blocker] before anything is sent; Translate then shows that reason, sends nothing.
 *
 * What was read and the result live in memory only while translate mode is open or parked (ADR 0052); [close] drops them.
 * Nothing here logs or stores user text.
 */
class TranslateController(
    private val actions: AiActions,
    private val editor: AiEditor,
    private val post: (() -> Unit) -> Unit,
    /** The Copy button (the service puts a clip marked sensitive, as the toolbar's Copy always did). */
    private val copyToClipboard: (String) -> Unit,
    /** The keyboard language (the Detect source's likely language). */
    private val keyboardLanguage: () -> String,
    /**
     * The system clipboard for the "Paste copied message" chip (T8.13): its description is probed when translate mode
     * opens, its content is read only by [pasteCopiedMessage] (the user's tap). Default: nothing to paste.
     */
    private val clipboard: AiClipboard = NoClipboard,
    prefs: AiLanguagePrefs = AiLanguagePrefs.InMemory(),
    /** Refreshes the cached plan state (throttled; ADR 0007 D40). Called when translate mode opens. */
    private val refresh: () -> Unit = {},
    newKey: () -> String = AiRunner::uuid,
    /** A state change the card must render. */
    private val onChanged: () -> Unit = {},
) {
    private val runner = AiRunner(actions, post, newKey)

    /** "Report" on the shown translation. */
    val report = AiReporter(actions, post, { onChanged() }) { id -> isOpen && (step as? TranslateStep.Result)?.result?.requestId == id }
    private val hold = RetryHold()

    /** The translation language catalogue (ADR 0040): the server's when fetched, else the five keyboard languages. */
    val catalog: TranslationCatalog get() = actions.translationCatalog()

    /** The translation direction (ADR 0031): Detect or an explicit source, ⇄, the destination. */
    val direction = TranslationDirection(prefs, { actions.translationCatalog() }) { actions.destinations() }

    /**
     * The language lists' search (ADR 0040): while [searching], the keys type into it and the lists show only the
     * languages it matches. Kept while the list is open; cleared when it opens or closes.
     */
    val search = AiTextField(SEARCH_MAX) { onSearchTyped() }

    /** The keys type into [search] (a language list is open and its search field was tapped). */
    var searching: Boolean = false
        private set

    /** AI is allowed in the focused field ([InputProfile.allowsAi]); otherwise translate mode never opens. */
    var allowed: Boolean = false
        private set
    var isOpen: Boolean = false
        private set
    var picker: TranslatePicker = TranslatePicker.NONE
        private set
    var step: TranslateStep = TranslateStep.Idle
        private set
    var notice: AiNotice = AiNotice.NONE
        private set

    /**
     * The shown result (or the running request) no longer belongs to the field's text or the chosen languages: the field
     * was edited after the tap, or a language changed. Replace is then refused; the card offers Translate again.
     */
    var outOfDate: Boolean = false
        private set

    /** The server's detected source language from the last result while the source is Detect (cleared by a new direction). */
    var detected: String? = null
        private set

    /**
     * What the clipboard holds, from its description only ([AiClipboard.availability]); probed when translate mode opens
     * and when the card is idle again. [ClipAvailability.TEXT] offers "Paste copied message"; SENSITIVE shows a hint.
     */
    var clip: ClipAvailability = ClipAvailability.NONE
        private set

    /**
     * Translate mode was left for another panel or the keyboard was hidden, with a result or a request kept in memory
     * ([park]); [open] resumes. Cleared by [close], a new field and [discard].
     */
    var parked: Boolean = false
        private set

    /** A result, a request or an error stands (what resuming would bring back). */
    val hasSession: Boolean get() = allowed && step !is TranslateStep.Idle

    private var lastRequest: AiRequest? = null

    /**
     * [lastRequest] was sent and its failure allows the same `Idempotency-Key` again (no final answer arrived). Kept when a
     * Retry is blocked (still offline), so the key follows the request actually sent, never the block.
     */
    private var retrySameKey = false

    val busy: Boolean get() = runner.busy
    val availability: AiAvailability get() = actions.availability

    /** The destination, with the Detect source following the keyboard language. */
    val destination: AiDestination get() = sync().destination

    private fun sync(): TranslationDirection = direction.also { it.keyboardLanguage = keyboardLanguage() }

    /** The source chip: "Detect · Amharic" (the detected or likely language) or the explicit language. */
    fun sourceLabel(detect: String): String = sync().sourceLabel(detect, detected)

    /** The target the shown step belongs to (the field's message or the clip), or null. */
    val target: TranslateTarget?
        get() = when (val s = step) {
            is TranslateStep.Working -> s.target
            is TranslateStep.Result -> s.target
            is TranslateStep.Failed -> s.target
            TranslateStep.Idle -> null
        }

    // ------------------------------------------------------------------ lifecycle

    /** A field was focused: the direction starts again (Detect, the app's rule) and translate mode closes. */
    fun onFieldStarted(profile: InputProfile, packageName: String?) {
        val was = isOpen
        reset()
        isOpen = false
        parked = false
        allowed = profile.allowsAi
        if (allowed) direction.start(keyboardLanguage(), actions.appRuleDestination(packageName))
        if (was) onChanged()
    }

    /** The keyboard language changed: the Detect source follows it (and the default destination with it). */
    fun onKeyboardLanguageChanged() {
        direction.keyboardLanguage = keyboardLanguage()
        if (isOpen) onChanged()
    }

    /**
     * Opens translate mode (the Translate shortcut, tile or AI-row chip): the language row and the card above the keys.
     * Reads nothing from the field and sends nothing; only the clipboard's description is probed (for the paste chip).
     */
    fun open() {
        if (!allowed || isOpen) return
        if (parked) {
            // ADR 0052: back from another panel: the direction and the card are as they were. The field may have changed
            // meanwhile (the emoji panel, a paste): a kept field result is checked against it.
            parked = false
            refresh()
            isOpen = true
            checkField()
            if (step is TranslateStep.Idle) clip = clipboard.availability()
            onChanged()
            return
        }
        reset()
        refresh()
        sync()
        clip = clipboard.availability()
        isOpen = true
        onChanged()
    }

    /** ✕: leaves translate mode. A running call is cancelled; what was read and the result are dropped from memory. */
    fun close() {
        if (!isOpen && !parked) return
        val was = isOpen
        reset()
        isOpen = false
        if (was) onChanged()
    }

    /**
     * Leaves translate mode for another panel or task without losing a result or a running request (ADR 0052). With
     * nothing to keep it simply closes. The caller commits an open composition of the language search first.
     */
    fun park() {
        if (!isOpen) return
        picker = TranslatePicker.NONE
        endSearch()
        isOpen = false
        parked = hasSession
        if (!parked) reset()
        onChanged()
    }

    /**
     * The keyboard was hidden: a running call is cancelled (its answer would land after the user left); a result or an
     * error stays for a quick return ([discard] ends it after a while).
     */
    fun onKeyboardHidden() {
        if (!isOpen && !parked) return
        if (step is TranslateStep.Working) {
            runner.cancel()
            step = TranslateStep.Idle
            lastRequest = null
        }
        picker = TranslatePicker.NONE
        endSearch()
    }

    /** Forgets everything without a render (the field changed, or the keyboard stayed hidden). */
    fun discard() {
        reset()
        isOpen = false
    }

    private fun reset() {
        runner.cancel()
        picker = TranslatePicker.NONE
        endSearch()
        step = TranslateStep.Idle
        notice = AiNotice.NONE
        outOfDate = false
        detected = null
        clip = ClipAvailability.NONE
        lastRequest = null
        parked = false
    }

    /** Back to the idle card (Replace done, Cancel): nothing read is kept. */
    private fun toIdle() {
        step = TranslateStep.Idle
        lastRequest = null
        outOfDate = false
        clip = clipboard.availability()
    }

    // ------------------------------------------------------------------ the field

    /**
     * The editor reported a change (`onUpdateSelection`: a key, a paste, the app clearing the field after Send, a cursor
     * move). Only while a field result is shown or its request runs, and not yet out of date, the field is read back and
     * compared with what was read on the tap; a different text marks the result out of date. Otherwise nothing is read.
     */
    fun onFieldChanged() {
        if (checkField()) onChanged()
    }

    /** True when this call marked the result out of date. */
    private fun checkField(): Boolean {
        val t = target as? TranslateTarget.Field ?: return false
        if (outOfDate || step is TranslateStep.Failed) return false
        if (readSnapshot() == t.snapshot) return false
        outOfDate = true
        return true
    }

    /** The field as the snapshot of a tap reads it: before the cursor + the selection + after it (each side capped). */
    private fun readSnapshot(): String? {
        val before = editor.textBeforeCursor(READ_WINDOW + 1) ?: return null
        val sel = editor.selectedText().orEmpty()
        val after = editor.textAfterCursor(READ_WINDOW + 1).orEmpty()
        return before + sel + after
    }

    /**
     * Reads the message on the Translate tap: the selection, else the field's whole text with the whitespace around it
     * left out; at most [MAX_TEXT] characters (cut at a space near the end when there is one). Null: nothing to translate
     * (or the editor does not answer).
     */
    private fun readMessage(): TranslateTarget.Field? {
        editor.commitComposition() // the word being typed is part of the message
        val before = editor.textBeforeCursor(READ_WINDOW + 1) ?: return null
        val sel = editor.selectedText().orEmpty()
        val after = editor.textAfterCursor(READ_WINDOW + 1).orEmpty()
        val snapshot = before + sel + after
        // The text before the cursor reached the field's start unless it filled the whole window.
        val windowStart = if (before.length <= READ_WINDOW) 0 else editor.selectionStart.let { if (it >= 0) it - before.length else -1 }
        val selection = sel.isNotBlank()
        var start: Int
        var end: Int
        if (selection) {
            start = before.length
            end = start + sel.length
        } else {
            start = 0
            end = snapshot.length
            // The window began somewhere inside a long field: drop the cut word at its start.
            if (windowStart != 0) start = snapshot.indexOfFirst { it.isWhitespace() }.let { if (it < 0) 0 else it }
            while (start < end && snapshot[start].isWhitespace()) start++
            while (end > start && snapshot[end - 1].isWhitespace()) end--
            if (start >= end) return null
        }
        val capped = end - start > MAX_TEXT
        if (capped) end = capEnd(snapshot, start)
        return TranslateTarget.Field(snapshot.substring(start, end), snapshot, start, windowStart, selection, capped)
    }

    /** Where a too-long message is cut: the last space within the last tenth of the limit, else at the limit (never inside a pair). */
    private fun capEnd(s: String, start: Int): Int {
        var end = start + MAX_TEXT
        val space = s.lastIndexOf(' ', end - 1)
        if (space > start + MAX_TEXT * 9 / 10) return space
        if (Character.isLowSurrogate(s[end]) && Character.isHighSurrogate(s[end - 1])) end--
        return end
    }

    // ------------------------------------------------------------------ languages

    fun openPicker(p: TranslatePicker) {
        if (!isOpen) return
        refresh()
        // The keys give way to the list: the word being typed in the field is finished there first.
        editor.commitComposition()
        picker = if (picker == p) TranslatePicker.NONE else p
        endSearch()
        onChanged()
    }

    fun closePicker() {
        if (picker == TranslatePicker.NONE) return
        if (searching) editor.commitComposition()
        picker = TranslatePicker.NONE
        endSearch()
        onChanged()
    }

    /** The source list for the current search: null is Detect (shown only without a query). */
    fun sourceChoices(): List<String?> = sync().sourceChoices(search.text)

    /** The destination list for the current search. */
    fun destinationChoices(): List<AiDestination> = sync().destinationChoices(search.text)

    /** The source picker's RECENT chips (U2.3): the current choice (null: Detect) first, then the recent ones. */
    fun recentSourceChoices(): List<String?> = sync().recentSources()

    /** The destination picker's RECENT chips: the current destination first, then the recent languages. */
    fun recentDestinationChoices(): List<AiDestination> = sync().recentDestinations()

    /** The source picker's ALL LANGUAGES list for the current search (Detect first without a query). */
    fun allSourceChoices(): List<String?> = sync().allSources(search.text)

    /** The destination picker's ALL LANGUAGES list for the current search (profiles last). */
    fun allDestinationChoices(): List<AiDestination> = sync().allDestinations(search.text)

    /** The list's search field was tapped: the keys type into it (the service shows them under a compact strip). */
    fun startSearch() {
        if (picker == TranslatePicker.NONE || searching) return
        searching = true
        onChanged()
    }

    /** Enter or Done in the search: the keys give way to the (filtered) list again; the query stays. */
    fun stopSearchTyping() {
        if (!searching) return
        editor.commitComposition()
        searching = false
        onChanged()
    }

    /** The search field's ×: the query is emptied (typing goes on if it was on). */
    fun clearSearch() {
        if (search.text.isEmpty()) return
        search.clear()
    }

    private fun endSearch() {
        searching = false
        if (search.text.isNotEmpty()) search.set("")
    }

    private fun onSearchTyped() {
        if (picker != TranslatePicker.NONE) onChanged()
    }

    /** A language of the source list, or null for Detect. */
    fun chooseSource(language: String?) {
        if (searching) editor.commitComposition()
        sync().chooseSource(language)
        picker = TranslatePicker.NONE
        endSearch()
        detected = null
        directionChanged()
    }

    /** A destination of the list (remembered for the source language, device-local). */
    fun chooseDestination(d: AiDestination) {
        if (searching) editor.commitComposition()
        sync().chooseDestination(d)
        picker = TranslatePicker.NONE
        endSearch()
        directionChanged()
    }

    /** ⇄: the direction turns around (the detected source counts as the old source). */
    fun swap() {
        if (!isOpen) return
        sync().swap(detected)
        detected = null
        picker = TranslatePicker.NONE
        directionChanged()
    }

    /** A new direction: a result (or a running request) is out of date; an error or a refused Translate goes back to idle. */
    private fun directionChanged() {
        when (step) {
            is TranslateStep.Result, is TranslateStep.Working -> outOfDate = true
            is TranslateStep.Failed -> if (!busy) toIdle()
            TranslateStep.Idle -> Unit
        }
        notice = AiNotice.NONE
        onChanged()
    }

    // ------------------------------------------------------------------ sending (explicit taps)

    /** Why nothing can be sent right now (shown as one line with its link), or null. Reads cached state only. */
    val blocker: AiFailure?
        get() {
            val a = availability
            return AiGate.block(a) ?: if (a.locks(AiTaskKind.TRANSLATE)) AiFailure.NotEntitled else null
        }

    /** The Translate button is enabled: nothing running, not blocked (offline may retry). */
    val canTranslate: Boolean
        get() = isOpen && !busy && blocker.let { it == null || it == AiFailure.Offline }

    /**
     * The card's Translate (and Translate again): reads the message from the field now — once — and sends it as one
     * translate request. Nothing else ever reads the field for translation.
     */
    fun translate() {
        if (!isOpen || busy) return
        refresh()
        picker = TranslatePicker.NONE
        endSearch()
        notice = AiNotice.NONE
        outOfDate = false
        blocker?.let {
            fail(it)
            return
        }
        val t = readMessage() ?: return fail(AiFailure.NothingToProcess)
        send(AiRequest(runner.key(), AiTask.Translate(destination, direction.manualSource), t.text), t)
    }

    private fun fail(f: AiFailure) {
        lastRequest = null
        step = TranslateStep.Failed(null, f)
        onChanged()
    }

    private fun send(request: AiRequest, target: TranslateTarget) {
        val task = request.task as AiTask.Translate
        lastRequest = request
        retrySameKey = false
        hold.clear()
        step = TranslateStep.Working(task, target)
        onChanged()
        runner.start(request) { outcome ->
            step = when (outcome) {
                is AiOutcome.Success -> {
                    if (direction.isAuto && !outOfDate) detected = outcome.result.sourceLanguage?.takeIf { catalog.isKnown(it) }
                    TranslateStep.Result(task, outcome.result, target)
                }
                is AiOutcome.Failure -> {
                    hold.note(outcome.failure)
                    retrySameKey = outcome.failure.retrySameKey
                    TranslateStep.Failed(task, outcome.failure, target)
                }
            }
            onChanged()
        }
    }

    /**
     * Retry after a failure: the same key and text when the request was sent and may have reached the server without a
     * final answer (and the field still holds what was sent), else a new tap. A Retry blocked again keeps that decision.
     */
    fun retry() {
        val f = step as? TranslateStep.Failed ?: return
        if (busy) return
        val prev = lastRequest
        val target = f.target
        if (prev == null || f.task == null || target == null) {
            translate()
            return
        }
        if (target is TranslateTarget.Field && readSnapshot() != target.snapshot) {
            translate() // the field changed since the tap: what it holds now is read again (a new key)
            return
        }
        blocker?.let {
            step = TranslateStep.Failed(prev.task as AiTask.Translate, it, target)
            onChanged()
            return
        }
        hold.early(f.failure)?.let { // Retry-After is not over yet
            step = TranslateStep.Failed(prev.task as AiTask.Translate, it, target)
            onChanged()
            return
        }
        send(AiRequest(if (retrySameKey) prev.requestId else runner.key(), prev.task, prev.text), target)
    }

    /** Cancel while working: the call is aborted; the card is idle again. */
    fun cancel() {
        if (!busy && step !is TranslateStep.Working) return
        runner.cancel()
        toIdle()
        onChanged()
    }

    /** The card's ×: the shown result or error is set aside and the card is idle again (nothing is read or sent). */
    fun dismissResult() {
        if (step is TranslateStep.Idle || step is TranslateStep.Working) return
        toIdle()
        notice = AiNotice.NONE
        onChanged()
    }

    fun selectAlternative(index: Int) {
        val r = step as? TranslateStep.Result ?: return
        step = TranslateStep.Result(r.task, r.result, r.target, if (index in r.result.alternatives.indices) index else -1)
        notice = AiNotice.NONE
        onChanged()
    }

    // ------------------------------------------------------------------ the clipboard (T8.13)

    /**
     * "Paste copied message" (one tap): the only place the clip's content is read. It is translated at once through the
     * same path as Translate (blocked, offline and over-limit handling included); its result is copied, not replaced. A
     * clip that turned empty or sensitive reads nothing and re-probes.
     */
    fun pasteCopiedMessage() {
        if (!isOpen || busy || clip != ClipAvailability.TEXT) return
        refresh()
        notice = AiNotice.NONE
        outOfDate = false
        blocker?.let {
            fail(it)
            return
        }
        val text = clipboard.readText()?.trim()
        if (text.isNullOrEmpty()) {
            clip = clipboard.availability()
            onChanged()
            return
        }
        val capped = text.length > MAX_TEXT
        val sent = if (capped) text.substring(0, capEnd(text, 0)) else text
        send(AiRequest(runner.key(), AiTask.Translate(destination, direction.manualSource), sent), TranslateTarget.Clipboard(sent, capped))
    }

    // ------------------------------------------------------------------ applying

    /** Copies the shown translation (the clipboard result's button; marked sensitive by the service). */
    fun copy() {
        val r = step as? TranslateStep.Result ?: return
        copyToClipboard(r.shownText)
        notice = AiNotice.COPIED
        onChanged()
    }

    /** Replace is offered: a field result that is not out of date. */
    val canReplace: Boolean
        get() = (step as? TranslateStep.Result)?.target is TranslateTarget.Field && !outOfDate

    /**
     * Replaces exactly the range that was sent with the shown translation, as one undoable edit, after reading it back.
     * When the field no longer holds what was sent there (an edit after the tap, the app cleared it), nothing is written
     * and the result is marked out of date ([AiApplied.ORIGINAL_CHANGED]). Translate mode stays open, the card goes idle.
     */
    fun replace(): AiApplied {
        val r = step as? TranslateStep.Result ?: return AiApplied.FAILED
        val t = r.target as? TranslateTarget.Field ?: return AiApplied.FAILED
        if (outOfDate) return AiApplied.ORIGINAL_CHANGED
        editor.commitComposition() // a word typed since is final text, and then the field differs: refused below
        if (readSnapshot() != t.snapshot || t.windowStart < 0) return refused()
        val start = t.windowStart + t.start
        if (!editor.replaceRange(start, start + t.text.length, t.text, r.shownText)) return refused()
        toIdle()
        notice = AiNotice.NONE
        onChanged()
        return AiApplied.REPLACED
    }

    private fun refused(): AiApplied {
        outOfDate = true
        notice = AiNotice.NONE
        onChanged()
        return AiApplied.ORIGINAL_CHANGED
    }

    // ------------------------------------------------------------------ the language search's typing

    private val searchAdapter = object : FieldTyping {
        override val sink: TextSink get() = search.sink
        override val newlineOnEnter: Boolean get() = false
        override fun submit() = stopSearchTyping()
        override fun done() = stopSearchTyping()
    }

    /**
     * For `KeyboardController.fieldTyping`: the list's search while it is being typed (ADR 0040); nothing otherwise — in
     * translate mode the keys type into the app's field.
     */
    fun fieldTyping(): FieldTyping? = if (isOpen && picker != TranslatePicker.NONE && searching) searchAdapter else null

    /**
     * The system Back: the search typing ends, a language list closes; true when one of those happened. In translate mode
     * itself it returns false and the service moves on (parks it).
     */
    fun back(): Boolean {
        if (!isOpen) return false
        when {
            searching -> stopSearchTyping()
            picker != TranslatePicker.NONE -> closePicker()
            report.dismiss() -> Unit
            else -> return false
        }
        return true
    }

    companion object {
        /** `TranslateRequest.text` (characters). */
        const val MAX_TEXT = AiTextTarget.MAX_CHARS

        /** The language search's length (a language name is short). */
        const val SEARCH_MAX = 40

        /**
         * How far the field is read on each side of the cursor (or selection): enough that a message over [MAX_TEXT] is
         * still cut from its own start, not from somewhere before the cursor.
         */
        const val READ_WINDOW = MAX_TEXT * 4
    }
}

/** No clipboard (the default): nothing is offered and nothing is read. */
private object NoClipboard : AiClipboard {
    override fun availability() = ClipAvailability.NONE
    override fun readText(): String? = null
    override fun copy(text: String) = false
}
