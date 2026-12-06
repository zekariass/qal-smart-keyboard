package com.qalsmartkeyboard.app.passwordmanager

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import java.util.UUID

/**
 * Navigation and operation state of the vault screens that must outlive an activity re-creation (rotation, dark mode,
 * font size, language), so the user is not thrown out of a flow that cannot be repeated (R3-01). It holds no secret:
 * a recovery key, a password or a decrypted entry never lives here (only the repository holds them, in memory), and
 * nothing is saved to instance state. Operations run on [androidx.lifecycle.viewModelScope], which a rotation does not
 * cancel, so a request in flight when the screen turns still finishes and its result is shown.
 */
class VaultViewModel : ViewModel() {
    /** The screen name; empty until the host chose the first one. */
    var screen by mutableStateOf("")

    /** True while a repository call runs: buttons stay disabled, a progress bar shows. */
    var busy by mutableStateOf(false)

    /** The message shown above the screen, as a string resource id (never a value taken from vault data). */
    var error by mutableStateOf<Int?>(null)

    /** The account is signed out (or a guest): the sign-in screen replaces the vault. */
    var needsSignIn by mutableStateOf(false)

    /** The entry being viewed or edited; its decrypted content is looked up again after a re-creation. */
    var editingId by mutableStateOf<UUID?>(null)

    /** Where the "Set up quick access" screen returns to: the list after a vault was created, else the settings. */
    var afterQuickAccess by mutableStateOf("security")

    /** The setup screen was opened by the vault having just been created (it says so and has a "Done" button). */
    var quickAccessFirst by mutableStateOf(false)

    /** Where a finished or abandoned recovery-key flow returns to. */
    var afterRecovery by mutableStateOf("security")

    /**
     * The add/edit form's fields (R3-04). They are secrets while the form is open: plain memory only (never saved instance
     * state), dropped by [onLocked] with the sealed copy in the repository as the one that remains.
     */
    internal var editor by mutableStateOf<EditorDraftState?>(null)

    /** Search text, filter chip and scroll position of the list, kept while an entry is open (R3-12). */
    internal val list = VaultListState()

    /**
     * The open import (R3 section 2): the parsed entries live here only while the import screens are open. Dropped by
     * [onLocked], by leaving the screens and by [reset]. Plain memory only, never saved state.
     */
    internal var import by mutableStateOf<ImportSession?>(null)

    /** Where the import screens return to (the settings, or the empty list). */
    var afterImport by mutableStateOf("security")

    /**
     * A file the person chose while the vault was locked meanwhile (the picker backgrounded the app). Only the address is
     * kept; the import continues after the next unlock. The address is no secret.
     */
    var pendingImportUri by mutableStateOf<Uri?>(null)

    /** What the system file picker was opened for during an export; written when it answers, then dropped. */
    internal var pendingExport by mutableStateOf<PendingExport?>(null)

    /** What the account has on the server, asked when the start screen opens (R3-09); null while asking. */
    var accountHasVault by mutableStateOf<Boolean?>(null)

    /** The person pressed Lock: the unlock screen then does not pop up the fingerprint prompt by itself. */
    var lockedByUser by mutableStateOf(false)

    /** The unlock screen already showed the fingerprint prompt for this lock, so a rotation or recomposition does not repeat it. */
    var biometricPromptShown by mutableStateOf(false)

    /** The sealed form draft was looked at since the vault opened, so it is restored once, not after every visit to the list. */
    var draftChecked by mutableStateOf(false)

    /** Moves to [target]. A message shown for the screen the person leaves is not carried over (R3-10) unless [keepError]. */
    fun go(target: String, keepError: Boolean = false) {
        if (!keepError) error = null
        screen = target
    }

    /** The vault locked: nothing decrypted stays here. The sealed draft in the repository is what a later unlock restores. */
    internal fun onLocked() {
        editor?.wipe()
        editor = null
        closeImport()
        pendingExport = null
        editingId = null
        list.reset()
        biometricPromptShown = false
        draftChecked = false
    }

    /** Drops the import and the entries it holds. */
    internal fun closeImport() {
        import?.wipe()
        import = null
    }

    /** Forgets everything when the user leaves the password manager, so the next visit starts clean. */
    fun reset() {
        editor?.wipe()
        editor = null
        closeImport()
        pendingExport = null
        pendingImportUri = null
        afterImport = "security"
        list.reset()
        screen = ""
        busy = false
        error = null
        needsSignIn = false
        editingId = null
        afterRecovery = "security"
        afterQuickAccess = "security"
        quickAccessFirst = false
        accountHasVault = null
        lockedByUser = false
        biometricPromptShown = false
        draftChecked = false
    }
}
