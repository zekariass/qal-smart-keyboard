package com.qalsmartkeyboard.app.passwordmanager

/**
 * The one place that decides whether a stored secret may be shown on screen (a password, notes or a secure note). [request]
 * calls [onGranted] when showing is allowed and never calls it when it is not. Hiding a value again never goes through the
 * gate.
 *
 * [Always] grants every request at once (screens shown on their own, as before U5.2). The password manager uses
 * [FreshUnlockRevealGate] (U5.2): right after an unlock a secret shows at once; once the vault has been open for longer than
 * [REVEAL_FRESH_MILLIS] it asks for the fingerprint or the screen lock first, and a failed or cancelled prompt keeps the value
 * hidden.
 */
internal fun interface VaultRevealGate {
    fun request(onGranted: () -> Unit)

    companion object {
        val Always = VaultRevealGate { onGranted -> onGranted() }
    }
}

/** How long after an unlock (or a confirmed prompt) a stored secret shows without asking again: five minutes, inclusive. */
internal const val REVEAL_FRESH_MILLIS = 5 * 60_000L

/**
 * When the vault was last unlocked, or last confirmed by a reveal prompt, on [clock] (production: elapsedRealtime, which a
 * changed wall clock cannot move). Kept in memory only, never written anywhere; cleared on every lock, so an unset moment
 * means the vault is locked.
 */
internal class VaultUnlockMoment(private val clock: () -> Long) {
    @Volatile
    private var at: Long? = null

    /** The vault was unlocked, or the person just confirmed who they are. */
    fun mark() {
        at = clock()
    }

    /** The vault locked. */
    fun clear() {
        at = null
    }

    /** False once the vault locked. */
    val isSet: Boolean get() = at != null

    /** True when the last unlock or confirmation was at most [window] ago. A clock that went back does not count as fresh. */
    fun isFresh(window: Long = REVEAL_FRESH_MILLIS): Boolean {
        val since = at ?: return false
        return clock() - since in 0..window
    }
}

/** Why a reveal prompt ended without success. */
enum class RevealPromptFailure {
    /** The person cancelled it (back, the cancel button, a tap outside): nothing is said. */
    CANCELLED,

    /**
     * This phone has neither a usable biometric nor a screen lock, or no prompt could be shown. The password manager then
     * asks for the master password instead ([orWhenUnavailable], U5.2b).
     */
    UNAVAILABLE,

    /** Too many attempts, or another error of the system prompt. */
    ERROR,
}

/**
 * Asks the person to prove it is them before a stored secret is shown: a fingerprint (or another strong biometric) or the
 * phone's screen lock. Exactly one of the callbacks runs when the prompt ends. Production: [biometricRevealPrompt]; tests
 * pass a fake.
 */
fun interface RevealPrompt {
    fun show(onSuccess: () -> Unit, onFailure: (RevealPromptFailure) -> Unit)
}

/**
 * The reveal gate of the password manager (U5.2). Within [REVEAL_FRESH_MILLIS] of the last unlock the secret shows at once;
 * later [prompt] asks first, and only its success shows it and restarts the five minutes. A failed or cancelled prompt
 * shows nothing ([onRefused] can say why). A locked vault ([VaultUnlockMoment.isSet] false) never grants, also when it
 * locked while the prompt was open. A second request while a prompt is open is ignored.
 */
internal class FreshUnlockRevealGate(
    private val moment: VaultUnlockMoment,
    private val prompt: RevealPrompt,
    private val onRefused: (RevealPromptFailure) -> Unit = {},
) : VaultRevealGate {
    private var prompting = false

    override fun request(onGranted: () -> Unit) {
        if (!moment.isSet || prompting) return
        if (moment.isFresh()) {
            onGranted()
            return
        }
        prompting = true
        prompt.show(
            onSuccess = {
                prompting = false
                if (moment.isSet) {
                    moment.mark()
                    onGranted()
                }
            },
            onFailure = { failure ->
                prompting = false
                onRefused(failure)
            },
        )
    }
}

/** Where the add/edit form shows a stored secret, so that it goes through the same gate as the detail screen (U5.2). */
internal object EditorReveal {
    /**
     * The form shows notes and a secure note as text: opening it for [payload] would show one the detail screen still hides
     * ([notesShown], [secureNoteShown] say what the detail shows now). Both count, because the form can switch the kind.
     */
    fun showsHiddenSecret(payload: com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload, notesShown: Boolean, secureNoteShown: Boolean): Boolean =
        (payload.notes.isNotBlank() && !notesShown) || (payload.secureNote.isNotBlank() && !secureNoteShown)

    /** A form draft restored after an unlock that edits a saved entry and would show notes or a secure note as text. */
    fun draftShowsSecret(editor: EditorDraftState): Boolean =
        editor.isEditing && (editor.notes.isNotBlank() || editor.secureNote.isNotBlank())

    /**
     * The form's password field may still hold (part of) the entry's saved password: its eye asks the gate. [replaced] is
     * true once the field was emptied or filled by the generator since the form opened; a password typed after that, or a
     * generated one, is not a stored secret and shows at once. Editing the saved one in place (deleting a few characters)
     * still counts as the saved one.
     */
    fun holdsStoredPassword(editor: EditorDraftState, replaced: Boolean): Boolean =
        editor.isEditing && !replaced && editor.password.isNotEmpty() && editor.initial?.payload?.password?.isNotEmpty() == true
}
