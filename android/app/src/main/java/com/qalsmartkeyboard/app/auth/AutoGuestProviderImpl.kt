package com.qalsmartkeyboard.app.auth

import com.qalsmartkeyboard.ime.ai.AutoGuestProvider

/**
 * Production implementation of [AutoGuestProvider]: creates a guest session at `/auth/guest`,
 * with a Play Integrity token over a server nonce when the build and phone can produce one and
 * without it otherwise (see [AuthRepository.continueAsGuest]). The session is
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
