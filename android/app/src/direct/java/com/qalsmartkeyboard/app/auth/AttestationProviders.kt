package com.qalsmartkeyboard.app.auth

import android.content.Context
import com.qalsmartkeyboard.app.BuildConfig

/**
 * Flavour `direct` (sideloaded, no Play Store): Play Integrity is not available, so guests are
 * created without an attestation and get the BASIC trial tier (ADR 0008 amendment 2026-12-30),
 * unless a debug build asks for the mock. Typing, phone and Google sign-in work as everywhere.
 */
object AttestationProviders {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context): AttestationProvider =
        if (BuildConfig.MOCK_ATTESTATION) MockAttestationProvider else UnavailableAttestationProvider
}
