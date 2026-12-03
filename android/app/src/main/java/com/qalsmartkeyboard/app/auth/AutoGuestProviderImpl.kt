package com.qalsmartkeyboard.app.auth

import com.qalsmartkeyboard.ime.ai.AutoGuestProvider

/**
 * Production implementation of [AutoGuestProvider]: fetches an attestation nonce, calls the Play
 * Integrity API, and exchanges the token for a guest session at `/auth/guest`. The session is
 * shared between the companion app and the keyboard (ADR 0035), so a successful call immediately
 * unblocks the keyboard's AI tools without the user opening the app.
 */
class AutoGuestProviderImpl(private val repository: AuthRepository) : AutoGuestProvider {
    override val isAvailable: Boolean get() = repository.guestSupported

    override suspend fun tryStart(): Boolean = try {
        repository.continueAsGuest()
        true
    } catch (_: Exception) {
        false
    }
}
