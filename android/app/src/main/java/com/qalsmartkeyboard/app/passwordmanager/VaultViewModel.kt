package com.qalsmartkeyboard.app.passwordmanager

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

    /** Where a finished or abandoned recovery-key flow returns to. */
    var afterRecovery by mutableStateOf("security")

    /** Forgets everything when the user leaves the password manager, so the next visit starts clean. */
    fun reset() {
        screen = ""
        busy = false
        error = null
        needsSignIn = false
        editingId = null
        afterRecovery = "security"
    }
}
