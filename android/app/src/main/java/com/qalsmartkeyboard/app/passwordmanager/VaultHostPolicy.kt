package com.qalsmartkeyboard.app.passwordmanager

/** Small decisions of the vault host as pure functions, so they are tested without a screen. */
internal object VaultHostPolicy {
    /** The list syncs when it opens, but not again within this time of the last success (R3-08). */
    const val SYNC_ON_OPEN_MIN_AGE_MS = 30_000L

    /** Sync when the list opens: not while one runs, not while the vault is read-only, not right after a good one. */
    fun shouldSyncOnOpen(state: VaultSyncState, nowMillis: Long): Boolean =
        !state.running && !state.readOnly && (state.lastSyncedAt == null || nowMillis - state.lastSyncedAt > SYNC_ON_OPEN_MIN_AGE_MS)

    /**
     * Show the fingerprint prompt by itself when the unlock screen opens (R3-05): fingerprint unlock is on, the person did
     * not just press Lock, it was not shown yet for this lock, and no sign-in screen is in the way.
     */
    fun shouldAutoPromptBiometric(screen: String, biometricOn: Boolean, lockedByUser: Boolean, alreadyShown: Boolean, needsSignIn: Boolean): Boolean =
        screen == "unlock" && biometricOn && !lockedByUser && !alreadyShown && !needsSignIn

    /** A sealed form draft is offered again only while it is fresh. */
    fun draftIsFresh(savedAtMillis: Long, nowMillis: Long): Boolean = nowMillis - savedAtMillis in 0..ENTRY_DRAFT_MAX_AGE_MS

    /** Offer fingerprint unlock right after the vault was created and its key confirmed: the device can, and it is off. */
    fun shouldOfferBiometric(supported: Boolean, alreadyOn: Boolean): Boolean = supported && !alreadyOn
}
