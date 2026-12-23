package com.qalsmartkeyboard.app.passwordmanager

/**
 * The one place that decides whether a stored secret may be shown on screen (a password, notes or a secure note on the
 * detail screen). [request] calls [onGranted] when showing is allowed and never calls it when it is not.
 *
 * Today every request is granted at once: the vault is open, so the secret may be shown, as before U5.1. Step U5.2 swaps
 * [Always] for a gate that asks for the fingerprint again when the vault was unlocked more than five minutes ago, and
 * keeps the value hidden after a failed or cancelled prompt. Hiding a value again never goes through the gate.
 */
internal fun interface VaultRevealGate {
    fun request(onGranted: () -> Unit)

    companion object {
        val Always = VaultRevealGate { onGranted -> onGranted() }
    }
}
