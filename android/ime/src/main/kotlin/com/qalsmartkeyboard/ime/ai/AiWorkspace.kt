package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.FieldTyping
import com.qalsmartkeyboard.ime.TextSink

/** Which AI panel replaces the key area (ADR 0031). */
enum class AiScreen { CLOSED, ASSIST, EMAIL, CHAT }

/**
 * The AI panels that replace the key area (ADR 0031): AI Assist, Write Email and the Ask AI chat (T8.5). Holds one of them open at a time,
 * creates each lazily on first use, and exposes the field the keys type into ([fieldTyping], used by the keyboard
 * controller's redirect). Free of Views; the service renders it.
 */
class AiWorkspace(
    actions: AiActions,
    editor: AiEditor,
    clipboard: AiClipboard,
    prefs: AiLanguagePrefs,
    post: (() -> Unit) -> Unit,
    keyboardLanguage: () -> String,
    translateDefault: () -> String,
    newKey: () -> String = AiRunner::uuid,
    /** The Ask AI chat's hooks: AI is allowed in the focused field; the user turn that asks for the rest of a cut-off reply. */
    chatFieldAllowed: () -> Boolean = { true },
    chatContinueText: () -> String = { "Continue" },
    private val onChanged: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var screen: AiScreen = AiScreen.CLOSED
        private set

    /** When the chat last asked for a refresh (-1: never): every Send and open would otherwise reload and re-render (AI-10). */
    private var chatRefreshedAtMs = -1L

    /** The chat's refresh of the plan state, throttled like the toolbar's and Translate's (at most once per window). */
    private fun refreshThrottled(actions: AiActions) {
        val now = clock()
        if (chatRefreshedAtMs >= 0 && now - chatRefreshedAtMs < AiToolbarController.REFRESH_WINDOW_MS) return
        chatRefreshedAtMs = now
        actions.refresh()
    }

    private val newAssist: () -> AiAssistController = {
        AiAssistController(actions, editor, clipboard, post, keyboardLanguage, translateDefault, newKey) { onChanged() }
    }

    /**
     * One AI Assist session per grid tile (Reply, Explain, Summarise, Format: the key is the pinned action), and one for
     * Assist opened without a tile (key null). Opening another tile never cancels or clears another tile's text, result or
     * running request (ADR 0052 decisions 4 and 6); each tile's dot follows its own session.
     */
    private val assists = LinkedHashMap<AiAssistAction?, AiAssistController>()

    /** The Assist session shown, or the one last shown (what [openAssist] without an action resumes). */
    private var assistKey: AiAssistAction? = null

    /** The Assist session shown (or last shown). */
    val assist: AiAssistController get() = assists.getOrPut(assistKey, newAssist)

    val email: AiEmailController by lazy {
        AiEmailController(actions, editor, clipboard, prefs, post, newKey) { onChanged() }
    }

    val chat: ChatController by lazy {
        ChatController(
            actions, editor, clipboard, post, keyboardLanguage, chatFieldAllowed, chatContinueText, newKey,
            refresh = { refreshThrottled(actions) },
        ) { onChanged() }
    }

    private var emailUsed = false
    private var chatUsed = false

    /** An AI panel is shown in place of the keys (parked tasks are not shown, see [park]). */
    val isOpen: Boolean get() = screen != AiScreen.CLOSED

    /** [screen]'s task holds something the user would lose by dropping it (a text, a result, a running call, ADR 0052). */
    fun hasSession(screen: AiScreen): Boolean = when (screen) {
        AiScreen.ASSIST -> assists.values.any { it.hasSession }
        AiScreen.EMAIL -> emailUsed && email.hasSession
        AiScreen.CHAT -> chatUsed && chat.hasSession
        AiScreen.CLOSED -> false
    }

    /** Some task other than the shown one is parked with a session: the user can come back to it. */
    val hasParkedSession: Boolean
        get() = listOf(AiScreen.EMAIL, AiScreen.CHAT).any { it != screen && hasSession(it) } ||
            assists.any { (key, c) -> (screen != AiScreen.ASSIST || key != assistKey) && c.hasSession }

    /**
     * The Assist actions whose session holds something to resume (a text, a result, a running request): the grid tiles
     * of these actions carry the "in progress" dot. A session opened without a tile counts under its chosen action.
     */
    val liveAssistActions: Set<AiAssistAction>
        get() = assists.filter { it.value.hasSession }.map { (key, c) -> key ?: c.action }.toSet()

    /**
     * Opens AI Assist; with [action] (an AI tools tile: Reply, Explain, Summarise, ADR 0041) pinned to it — the action
     * list is not offered again and captured text runs at once. Already open without an action, or on that action's
     * session: nothing changes.
     *
     * ADR 0052: each [action] has its own session; one parked with something in it is resumed as it was (nothing is read
     * or sent again), else the action starts fresh. Without [action] the Assist session last shown is resumed. Whatever
     * else was shown, another action's session included, is parked with its text, result and running request, not dropped.
     */
    fun openAssist(action: AiAssistAction? = null) {
        if (screen == AiScreen.ASSIST && (action == null || action == assistKey)) return
        parkShown()
        screen = AiScreen.ASSIST
        val key = action ?: assistKey?.takeIf { assists[it]?.hasSession == true }
        assistKey = key
        val kept = assists[key]
        val c = assist
        if (kept == null || !kept.hasSession) {
            if (action != null) c.openPinned(action) else c.open()
        }
        onChanged()
    }

    /** Opens Write Email; a parked session (any text, a result) is resumed unless [prefill] starts it again. */
    fun openEmail(prefill: AiEmailSpec? = null) {
        if (screen == AiScreen.EMAIL && prefill == null) return
        parkShown()
        screen = AiScreen.EMAIL
        val resume = emailUsed && email.hasSession && prefill == null
        emailUsed = true
        if (!resume) email.open(prefill)
        onChanged()
    }

    /** Opens the Ask AI chat (T8.5) in place of the keys; a parked chat is resumed. Nothing is read or sent by opening it. */
    fun openChat() {
        if (screen == AiScreen.CHAT) return
        if (!chat.allowed) return
        parkShown()
        screen = AiScreen.CHAT
        chatUsed = true
        chat.open() // already open (parked): nothing changes
        onChanged()
    }

    /**
     * Leaves the shown panel for the keys or another AI task and keeps its state in memory (ADR 0052): texts, the chosen
     * action, tone and language, a result, a running call. Typing ends first (the caller commits the composition). Opening
     * it again resumes ([openAssist], [openEmail], [openChat]).
     */
    fun park() {
        if (screen == AiScreen.CLOSED) return
        parkShown()
        onChanged()
    }

    private fun parkShown() {
        if (screen == AiScreen.CLOSED) return
        endTyping()
        screen = AiScreen.CLOSED
    }

    private fun closeController(s: AiScreen) {
        when (s) {
            AiScreen.ASSIST -> assists.remove(assistKey)?.close()
            AiScreen.EMAIL -> email.close()
            AiScreen.CHAT -> chat.close()
            AiScreen.CLOSED -> Unit
        }
    }

    /** Closes the shown panel for good: its call is cancelled and its texts are dropped (a result was applied). */
    fun close() {
        if (screen == AiScreen.CLOSED) return
        closeController(screen)
        screen = AiScreen.CLOSED
        onChanged()
    }

    /**
     * The keyboard was hidden: running calls are cancelled (their answers would arrive after the user left; ADR 0007) and
     * the panels' texts stay for a quick return ([discard] ends them). Returns the panel that was shown, for the service
     * to show again, or [AiScreen.CLOSED].
     */
    fun onKeyboardHidden(): AiScreen {
        val shown = screen
        parkShown()
        assists.values.forEach { if (it.busy) it.cancel() }
        if (emailUsed && email.busy) email.cancel()
        if (chatUsed && chat.busy) chat.cancel()
        return shown
    }

    /** Forgets everything without a render (the field changed, the keyboard stayed hidden, or the service ends). */
    fun discard() {
        assists.values.forEach { it.close() }
        assists.clear()
        assistKey = null
        if (emailUsed) email.close()
        if (chatUsed) chat.close()
        screen = AiScreen.CLOSED
    }

    /** The field the keys type into right now, or null (the panel is shown, or no panel is open). */
    val typingField: AiTextField?
        get() = when (screen) {
            AiScreen.ASSIST -> assist.typingField
            AiScreen.EMAIL -> email.typingField
            AiScreen.CHAT -> chat.typingField
            AiScreen.CLOSED -> null
        }

    val typing: Boolean get() = typingField != null

    /** True while a panel is shown in place of the keys (open and not typing). */
    val showsPanel: Boolean get() = isOpen && !typing

    /** The field being typed into takes line breaks (Enter adds one); one-line fields: names, the subject. */
    val typingMultiline: Boolean
        get() = when (screen) {
            AiScreen.ASSIST -> true
            AiScreen.EMAIL -> email.typing?.multiline ?: true
            AiScreen.CHAT, AiScreen.CLOSED -> false
        }

    /** Ends typing: the panel is back. The caller commits the open composition first (it goes into the field). */
    fun endTyping() {
        when (screen) {
            AiScreen.ASSIST -> assist.endTyping()
            AiScreen.EMAIL -> email.endTyping()
            AiScreen.CHAT -> chat.endTyping()
            AiScreen.CLOSED -> Unit
        }
    }

    private val typingAdapter = object : FieldTyping {
        override val sink: TextSink get() = typingField?.sink ?: NoSink
        override val newlineOnEnter: Boolean get() = typingMultiline
        override fun done() = endTyping()

        // Enter in the chat's message sends it (the panel shows the answer); the other fields just end the typing.
        override fun submit() = if (screen == AiScreen.CHAT) chat.onEnter() else done()
    }

    /** For `KeyboardController.fieldTyping`: non-null while the keys type into a panel field. */
    fun fieldTyping(): FieldTyping? = if (typing) typingAdapter else null

    /**
     * The system Back key and the panels' back arrow (ADR 0052): typing → the panel, an open language list closes. Anything
     * else is the panel's top level: false is returned and the service parks the panel with its state (inputs, result, a
     * running call) and goes on to the AI tools (or the keys). A result is never dropped by leaving; "Edit" is the
     * explicit way back to the inputs. False also when no panel is open.
     */
    fun back(): Boolean {
        when (screen) {
            AiScreen.CLOSED -> return false
            AiScreen.ASSIST -> if (assist.typing != null) assist.endTyping() else return assist.report.dismiss()
            AiScreen.EMAIL -> if (email.typing != null) email.endTyping() else return email.report.dismiss()
            AiScreen.CHAT -> when {
                chat.typing -> chat.endTyping()
                chat.report.dismiss() -> Unit
                chat.languagePickerOpen -> chat.toggleLanguagePicker()
                else -> return false
            }
        }
        return true
    }

    private object NoSink : TextSink {
        override fun apply(update: com.qalsmartkeyboard.ime.ComposerUpdate) {}
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }
}
