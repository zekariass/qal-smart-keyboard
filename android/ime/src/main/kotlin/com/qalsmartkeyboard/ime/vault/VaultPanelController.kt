package com.qalsmartkeyboard.ime.vault

import android.view.inputmethod.EditorInfo
import com.qalsmartkeyboard.ime.EnterAction
import com.qalsmartkeyboard.ime.FieldKind
import com.qalsmartkeyboard.ime.FieldTyping
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.TextSink
import com.qalsmartkeyboard.ime.ai.AiTextField
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The field the vault panel was opened for (ADR 0051). A tap fills only while this same field still has focus: the
 * package the system reported for the editor, the field's id and its input type. The system checks that
 * `EditorInfo.packageName` belongs to the app that owns the field, so another app cannot claim a bank's logins.
 */
data class VaultEditor(val packageName: String, val fieldId: Int, val inputType: Int, val profile: InputProfile)

/** What the vault panel shows. */
sealed interface VaultPanelState {
    data object Closed : VaultPanelState

    /** Reading the vault (labels are being decrypted off the main thread). */
    data object Loading : VaultPanelState

    /** The app registered no vault port: only "Open vault" is offered. */
    data object Unavailable : VaultPanelState

    data object NoVault : VaultPanelState

    data object Locked : VaultPanelState

    /** The phone is locked: nothing is listed or filled until the person unlocks it (V2 L2). */
    data object DeviceLocked : VaultPanelState

    /** Zekey's own screens: never filled from the vault. */
    data object OwnApp : VaultPanelState

    /** A raw key-event field (or an address field): there is nothing a login could be committed into. */
    data object NoTextField : VaultPanelState

    /**
     * Logins to tap. [mode] says where they come from; [browser] that the keyboard cannot see the site, so the panel warns
     * to check the address bar (R2 D10); [next] is the login whose username was just filled (its password comes next).
     *
     * V2 H1: [requester] names the app the field belongs to (shown in the header, with a warning when Play did not install
     * it); [linked] are the ids of the logins linked to that app. A password of any other login needs a second tap on
     * [confirm], a line that names the app. [ambiguous]: a visible-password or number-password field without a password
     * hint, which gets the login, not the password (V2 M1).
     */
    data class Ready(
        val items: List<VaultLabel>,
        val mode: ListMode,
        val browser: Boolean,
        val query: String,
        val role: FieldRole,
        val next: String? = null,
        val requester: RequesterIdentity? = null,
        val linked: Set<String> = emptySet(),
        val ambiguous: Boolean = false,
        val confirm: VaultLabel? = null,
    ) : VaultPanelState

    /** The vault could not be read. */
    data object Failed : VaultPanelState
}

/**
 * True where the panel has no login to list (locked, no vault, loading, ...): it is then a strip above the keys, not a
 * replacement of them, so a password can still be typed by hand.
 */
val VaultPanelState.keepsKeys: Boolean get() = this !is VaultPanelState.Ready

enum class ListMode {
    /** Logins linked to this app (package and signing certificate). */
    MATCHES,

    /**
     * No login is linked to this app, or a browser (the keyboard cannot see the site): nothing is listed until the person
     * searches or chooses "Show all logins" (V2 H1). Only the login whose password comes next may be shown.
     */
    UNLINKED,

    /** The person chose "Show all logins": every login, by name, with a warning to check the app or the site. */
    ALL,

    /** The results of the person's search, with the same warning. */
    SEARCH,
}

/** A short line the panel shows after a tap that did not fill. */
enum class VaultNotice { FIELD_CHANGED, LOCKED_AGAIN, NOTHING_TO_FILL, FAILED, UNLOCK_FAILED }

/** What the panel needs from the keyboard service (faked in tests). */
interface VaultFillHost {
    /** The field that has focus now, or null when none does. */
    fun currentEditor(): VaultEditor?

    /**
     * Commits [text] straight into the focused field: never through the composer, the word learner, the candidate strip,
     * the clipboard or any history ([com.qalsmartkeyboard.ime.SecretCommitter]). True when the editor took it.
     */
    fun commitSecret(text: CharArray): Boolean

    /** Moves to the next field (IME_ACTION_NEXT). Called only right after the person's tap, and only for a NEXT field. */
    fun nextField()

    /** Back to the keys (the panel closes). */
    fun closePanel()
}

/**
 * The keyboard's vault panel, free of Views (JVM-tested; ADR 0051). It names the app the field belongs to, lists the logins
 * linked to it, offers a search and "Show all logins", and fills the one the person taps:
 *
 * - **Unlinked logins** (V2 H1): a browser or an app with no linked login sees no list until the person searches or asks
 *   for all logins, and a password of a login not linked to the app goes in only after a second tap on a line that names
 *   the app (or, in a browser, asks to check the address bar).
 * - **Password fields** (`FieldKind.PASSWORD`) get the password and nothing else; every other text field gets the login.
 *   A visible-password or number-password field without a password hint gets the login (V2 M1), unless it is the field
 *   that follows a login the panel just filled (the autofill classifier's "follows a username" signal).
 *   The keyboard normally turns its features off in password fields (no learning, candidates, clipboard, AI); this panel
 *   is the deliberate exception, because that is where a password is needed. It shows labels only, never reads the field,
 *   and the value goes in through [VaultFillHost.commitSecret], which bypasses everything that could keep or learn it.
 * - The value is asked for ([VaultFillPort.release]) only on the tap, off the main thread, and committed only if the field
 *   the panel was opened for still has focus when it arrives; the array is overwritten right after the commit, whatever
 *   happened. Nothing here keeps a value: the state holds labels (title, masked login) and entry ids only.
 * - After a login was filled into a field whose Enter is "Next", the panel moves to the next field and, when a password
 *   field of the same app takes focus within [CONTINUE_MS], opens again with that login first. The password of a login
 *   linked to the app then goes in by itself when the field is hidden and asks for nothing else
 *   ([InputProfile.takesSavedPassword]); a PIN, code or visible field, and any other login, waits for a second tap.
 *   Nothing is ever submitted.
 * - Unlock opens Zekey's unlock screen (the keyboard hides); when the same field takes focus again within [UNLOCK_MS] the
 *   panel opens again by itself.
 */
class VaultPanelController(
    private val port: () -> VaultFillPort?,
    private val host: VaultFillHost,
    /** Runs vault work off the main thread. */
    private val background: (Runnable) -> Unit,
    /** Back to the main thread. */
    private val post: (Runnable) -> Unit,
    private val clock: () -> Long,
    private val onChanged: () -> Unit = {},
) {
    var state: VaultPanelState = VaultPanelState.Closed
        private set
    var notice: VaultNotice? = null
        private set

    /** A value is being released or the unlock screen is opening: taps wait. */
    var busy: Boolean = false
        private set

    /** The field the panel was opened for, or null while closed. */
    var editor: VaultEditor? = null
        private set

    val isOpen: Boolean get() = editor != null

    /** The search text; the keys type into it while [typing]. Labels only are searched, in the app. */
    val searchField = AiTextField(MAX_QUERY_CHARS, capacity = MAX_QUERY_CHARS) { onQueryChanged() }

    /** True while the keys type the search (the panel gives way to the search strip above the keys). */
    var typing: Boolean = false
        private set

    /** How many logins the search finds, refreshed while it is typed; null before the first answer. */
    var searchCount: Int? = null
        private set

    private class Resume(val packageName: String, val editor: VaultEditor?, val next: String?, val deadline: Long)

    private var resume: Resume? = null
    private var next: String? = null

    /** The password field that follows a login this panel filled has just taken focus: its password goes in by itself (once). */
    private var autoNext = false
    /** The person chose "Show all logins" for this opening of the panel. */
    private var showAll = false
    private var seq = 0
    private var countSeq = 0
    private val listening = AtomicBoolean(false)
    private var listenerHandle: AutoCloseable? = null

    /**
     * The role a tap releases in a field of [profile]: the password only in password fields; null where nothing goes. A
     * visible-password or number-password field without a password hint is a password field only when [continued]: it
     * follows the login the panel just filled (V2 M1).
     */
    fun roleFor(profile: InputProfile, continued: Boolean = false): FieldRole? = when {
        profile.noTextModel -> null
        profile.kind == FieldKind.PASSWORD ->
            if (!profile.ambiguousPassword || continued) FieldRole.PASSWORD else FieldRole.USERNAME
        profile.kind == FieldKind.URI -> null
        else -> FieldRole.USERNAME
    }

    private fun roleOf(field: VaultEditor): FieldRole? = roleFor(field.profile, continued = next != null)

    /** The panel opens for [field] (the Passwords tile, or a resumed unlock or continuation). */
    fun open(field: VaultEditor) {
        editor = field
        notice = null
        busy = false
        typing = false
        showAll = false
        state = VaultPanelState.Loading
        onChanged()
        load()
    }

    /** The panel left the screen (back to the keys, another panel, a new field, the keyboard hidden). */
    fun close() {
        if (editor == null) return
        editor = null
        state = VaultPanelState.Closed
        notice = null
        busy = false
        typing = false
        next = null
        autoNext = false
        showAll = false
        searchCount = null
        seq++
        searchField.clear()
        // A pending continuation or unlock keeps the keyboard's grace window for the field that comes next.
        if (resume == null) finishedInBackground()
    }

    /**
     * A field started. True when the panel should open again for it: the same field after an unlock, or a password field of
     * the same app after a login was filled. The wait ends when it is too late; a field of another app (Zekey's own unlock
     * screen takes the keyboard in between) neither ends it nor opens the panel.
     */
    fun onFieldStarted(field: VaultEditor?): Boolean {
        val r = resume ?: return false
        if (clock() > r.deadline) {
            resume = null
            finishedInBackground()
            return false
        }
        if (field == null || field.packageName != r.packageName) return false
        val reopen = if (r.editor != null) r.editor == field else field.profile.kind == FieldKind.PASSWORD
        if (!reopen) return false
        resume = null
        next = r.next
        autoNext = r.next != null
        return true
    }

    /** The vault locked or unlocked while the panel is open: read it again (a lock drops the list at once). */
    private fun onVaultChanged() {
        if (!isOpen || typing) return
        load()
    }

    private fun load() {
        val field = editor ?: return
        val query = searchField.text.trim()
        val wanted = next
        val all = showAll
        val my = ++seq
        background(
            Runnable {
                val result = try {
                    compute(field, query, wanted, all)
                } catch (e: Exception) {
                    VaultPanelState.Failed
                }
                post(
                    Runnable {
                        if (my == seq && editor == field) {
                            state = result
                            onChanged()
                            fillContinuedPassword()
                        }
                    },
                )
            },
        )
    }

    /**
     * The person tapped a login in the username field and the keyboard moved on: when the password field of the same app
     * opens the panel and the login is one linked to that app, its password goes in without a second tap, so one tap fills
     * both fields. Never in a browser, never for a login not linked to the app (those keep the confirmation), and not when
     * the vault is locked (the panel then asks to unlock). Never in a field that shows what is typed or that asks for a
     * PIN, a code or a new password: there the panel lists the login first and waits for the tap.
     */
    private fun fillContinuedPassword() {
        if (!autoNext) return
        val ready = state as? VaultPanelState.Ready ?: return
        autoNext = false
        val id = ready.next ?: return
        if (ready.role != FieldRole.PASSWORD || ready.browser || id !in ready.linked) return
        if (editor?.profile?.takesSavedPassword != true) return
        ready.items.firstOrNull { it.id == id }?.let { choose(it) }
    }

    private fun compute(field: VaultEditor, query: String, wanted: String?, all: Boolean): VaultPanelState {
        val p = port() ?: return VaultPanelState.Unavailable
        listenOnce(p)
        val requester = p.requester(field.packageName)
        if (requester == VaultRequester.OWN_APP) return VaultPanelState.OwnApp
        val role = roleFor(field.profile, continued = wanted != null) ?: return VaultPanelState.NoTextField
        return when (p.state()) {
            VaultState.NO_VAULT -> VaultPanelState.NoVault
            VaultState.LOCKED -> VaultPanelState.Locked
            VaultState.DEVICE_LOCKED -> VaultPanelState.DeviceLocked
            VaultState.UNLOCKED -> {
                val browser = requester == VaultRequester.BROWSER
                val matches = if (browser) emptyList() else p.matches(field.packageName)
                // An unlinked app or a browser is never shown the whole vault by default (V2 H1).
                val (items, mode) = when {
                    query.isNotEmpty() -> p.search(query) to ListMode.SEARCH
                    all -> p.search("") to ListMode.ALL
                    matches.isNotEmpty() -> matches to ListMode.MATCHES
                    else -> emptyList<VaultLabel>() to ListMode.UNLINKED
                }
                // The login whose username was just filled comes first, so its password is one tap away.
                val ordered = if (wanted == null) items else {
                    val hit = items.firstOrNull { it.id == wanted } ?: p.search("").firstOrNull { it.id == wanted }
                    if (hit == null) items else listOf(hit) + items.filter { it.id != wanted }
                }
                VaultPanelState.Ready(
                    ordered.take(MAX_ITEMS), mode, browser, query, role, wanted,
                    requester = p.identity(field.packageName),
                    linked = matches.map { it.id }.toSet(),
                    ambiguous = field.profile.kind == FieldKind.PASSWORD && role == FieldRole.USERNAME,
                )
            }
        }
    }

    private fun listenOnce(p: VaultFillPort) {
        if (!listening.compareAndSet(false, true)) return
        val handle = p.addListener { post(Runnable { onVaultChanged() }) }
        post(Runnable { listenerHandle = handle })
    }

    /**
     * The person tapped [label]: its value for the field goes in, if that field still has focus. A password of a login
     * that is not linked to the app (every login, in a browser) waits for [confirmFill] on a line that names the app.
     */
    fun choose(label: VaultLabel) {
        val ready = state as? VaultPanelState.Ready ?: return
        val field = editor ?: return
        if (busy) return
        val role = roleOf(field) ?: return
        if (host.currentEditor() != field) {
            show(VaultNotice.FIELD_CHANGED)
            return
        }
        if ((role == FieldRole.PASSWORD && !label.hasPassword) || (role == FieldRole.USERNAME && !label.hasLogin)) {
            show(VaultNotice.NOTHING_TO_FILL)
            return
        }
        if (role == FieldRole.PASSWORD && label.id !in ready.linked) {
            notice = null
            state = ready.copy(confirm = label)
            onChanged()
            return
        }
        fill(field, label, role, ready.browser, unlinkedConfirmed = false)
    }

    /** "Fill password" on the confirmation line: the unlinked login's password goes into the app it named. */
    fun confirmFill() {
        val ready = state as? VaultPanelState.Ready ?: return
        val label = ready.confirm ?: return
        val field = editor ?: return
        if (busy) return
        val role = roleOf(field) ?: return
        state = ready.copy(confirm = null)
        if (host.currentEditor() != field) {
            show(VaultNotice.FIELD_CHANGED)
            return
        }
        fill(field, label, role, ready.browser, unlinkedConfirmed = true)
    }

    /** "Cancel" on the confirmation line: back to the list, nothing filled. */
    fun cancelConfirm() {
        val ready = state as? VaultPanelState.Ready ?: return
        if (ready.confirm == null) return
        state = ready.copy(confirm = null)
        onChanged()
    }

    /** "Show all logins": every login is listed (the person asked for it; a password still needs the confirmation). */
    fun showAll() {
        if (!isOpen || showAll) return
        showAll = true
        state = VaultPanelState.Loading
        onChanged()
        load()
    }

    private fun fill(field: VaultEditor, label: VaultLabel, role: FieldRole, browser: Boolean, unlinkedConfirmed: Boolean) {
        busy = true
        notice = null
        onChanged()
        background(
            Runnable {
                val p = port()
                val chars = try {
                    p?.release(label.id, field.packageName, role, unlinkedConfirmed)
                } catch (e: Exception) {
                    null
                }
                val unlocked = chars != null || try {
                    p?.state() == VaultState.UNLOCKED
                } catch (e: Exception) {
                    false
                }
                post(Runnable { deliver(field, label, role, chars, unlocked, browser) })
            },
        )
    }

    private fun deliver(field: VaultEditor, label: VaultLabel, role: FieldRole, chars: CharArray?, unlocked: Boolean, browser: Boolean) {
        busy = false
        if (chars == null) {
            if (editor == field) {
                notice = if (unlocked) VaultNotice.FAILED else VaultNotice.LOCKED_AGAIN
                if (!unlocked) load()
                onChanged()
            }
            return
        }
        try {
            if (editor != field || host.currentEditor() != field) {
                if (editor == field) show(VaultNotice.FIELD_CHANGED)
                return
            }
            if (!host.commitSecret(chars)) {
                show(VaultNotice.FAILED)
                return
            }
        } finally {
            chars.fill('\u0000')
        }
        if (role == FieldRole.USERNAME && label.hasPassword) {
            // The password field that comes next opens the panel on this login again (a tap still fills it). Not in a
            // browser (V2 L3): every web field has the same id there, and the next one may belong to another site.
            resume = if (browser) null else Resume(field.packageName, null, label.id, clock() + CONTINUE_MS)
            host.closePanel()
            if (field.profile.enterAction == EnterAction.Editor(EditorInfo.IME_ACTION_NEXT)) host.nextField()
        } else {
            resume = null
            host.closePanel()
        }
    }

    /** "Unlock": Zekey's unlock screen opens; the panel comes back for this field when it closes. */
    fun unlock() {
        val field = editor ?: return
        if (busy) return
        busy = true
        resume = Resume(field.packageName, field, null, clock() + UNLOCK_MS)
        onChanged()
        background(
            Runnable {
                val p = port()
                post(
                    Runnable {
                        if (p == null) {
                            unlockDone(false)
                        } else {
                            try {
                                p.requestUnlock { ok -> unlockDone(ok) }
                            } catch (e: Exception) {
                                unlockDone(false)
                            }
                        }
                    },
                )
            },
        )
    }

    private fun unlockDone(ok: Boolean) {
        busy = false
        if (!ok) {
            resume = null
            notice = VaultNotice.UNLOCK_FAILED
        }
        if (isOpen) load()
        onChanged()
    }

    private fun show(n: VaultNotice) {
        notice = n
        onChanged()
    }

    // ------------------------------------------------------------------ search

    /** "Search": the keys type the search text (the panel gives way to the search strip above them). */
    fun beginTyping() {
        if (!isOpen) return
        typing = true
        searchCount = null
        onChanged()
        onQueryChanged()
    }

    /** Typing ended (Done, Enter, Back): the panel is back with the results. The caller commits the composition first. */
    fun endTyping() {
        if (!typing) return
        typing = false
        state = VaultPanelState.Loading
        onChanged()
        load()
    }

    /** "Clear search": back to the logins linked to the app (or all of them). */
    fun clearSearch() {
        if (!isOpen) return
        searchField.clear()
        state = VaultPanelState.Loading
        onChanged()
        load()
    }

    private fun onQueryChanged() {
        if (!typing) return
        val query = searchField.text.trim()
        val my = ++countSeq
        background(
            Runnable {
                val n = try {
                    port()?.takeIf { it.state() == VaultState.UNLOCKED }?.search(query)?.size
                } catch (e: Exception) {
                    null
                }
                post(
                    Runnable {
                        if (my == countSeq && typing) {
                            searchCount = n
                            onChanged()
                        }
                    },
                )
            },
        )
    }

    private val typingAdapter = object : FieldTyping {
        override val sink: TextSink get() = searchField.sink
        override val newlineOnEnter: Boolean get() = false
        override fun done() = endTyping()
    }

    /** For `KeyboardController.fieldTyping`: non-null while the keys type the search. */
    fun fieldTyping(): FieldTyping? = if (typing) typingAdapter else null

    private fun finishedInBackground() {
        background(
            Runnable {
                try {
                    port()?.finished()
                } catch (e: Exception) {
                    // The grace window ends by itself.
                }
            },
        )
    }

    /** The keyboard service is going away. */
    fun release() {
        close()
        try {
            listenerHandle?.close()
        } catch (e: Exception) {
            // The listener goes with the app's process.
        }
        listenerHandle = null
        resume = null
        seq++
    }

    companion object {
        const val MAX_QUERY_CHARS = 64

        /** The panel lists at most this many logins (the search narrows them down). */
        const val MAX_ITEMS = 100

        /** How long after a login was filled the next password field opens the panel on it again. */
        const val CONTINUE_MS = 120_000L

        /** How long after Unlock the same field opens the panel again. */
        const val UNLOCK_MS = 300_000L
    }
}
