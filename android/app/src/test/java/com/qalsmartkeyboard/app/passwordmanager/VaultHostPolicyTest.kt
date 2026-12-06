package com.qalsmartkeyboard.app.passwordmanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The host's small decisions: sync on open (R3-08), the automatic fingerprint prompt and the offer after creating (R3-05), draft age (R3-04). */
class VaultHostPolicyTest {
    private val now = 10_000_000L

    @Test fun theListSyncsWhenItOpensUnlessOneRanJustNowOrIsRunningOrTheVaultIsReadOnly() {
        assertTrue(VaultHostPolicy.shouldSyncOnOpen(VaultSyncState(), now))
        assertTrue(VaultHostPolicy.shouldSyncOnOpen(VaultSyncState(lastSyncedAt = now - 60_000), now))
        assertFalse(VaultHostPolicy.shouldSyncOnOpen(VaultSyncState(lastSyncedAt = now - 5_000), now))
        assertFalse(VaultHostPolicy.shouldSyncOnOpen(VaultSyncState(running = true), now))
        assertFalse(VaultHostPolicy.shouldSyncOnOpen(VaultSyncState(serverVault = ServerVaultStatus.MISSING), now))
        assertFalse(VaultHostPolicy.shouldSyncOnOpen(VaultSyncState(serverVault = ServerVaultStatus.OTHER_VAULT), now))
    }

    @Test fun theFingerprintPromptComesByItselfOnlyOnTheUnlockScreenWhenItIsOnAndWasNotJustLockedByHand() {
        assertTrue(VaultHostPolicy.shouldAutoPromptBiometric("unlock", biometricOn = true, lockedByUser = false, alreadyShown = false, needsSignIn = false))
        assertFalse("not on another screen", VaultHostPolicy.shouldAutoPromptBiometric("start", true, false, false, false))
        assertFalse("fingerprint unlock is off", VaultHostPolicy.shouldAutoPromptBiometric("unlock", false, false, false, false))
        assertFalse("the person pressed Lock", VaultHostPolicy.shouldAutoPromptBiometric("unlock", true, true, false, false))
        assertFalse("once per lock", VaultHostPolicy.shouldAutoPromptBiometric("unlock", true, false, true, false))
        assertFalse("the sign-in screen is in the way", VaultHostPolicy.shouldAutoPromptBiometric("unlock", true, false, false, true))
    }

    @Test fun theFingerprintIsOfferedAfterCreatingOnlyWhenTheDeviceCanAndItIsOff() {
        assertTrue(VaultHostPolicy.shouldOfferBiometric(supported = true, alreadyOn = false))
        assertFalse(VaultHostPolicy.shouldOfferBiometric(supported = false, alreadyOn = false))
        assertFalse(VaultHostPolicy.shouldOfferBiometric(supported = true, alreadyOn = true))
    }

    @Test fun aSealedDraftIsOfferedAgainOnlyWhileItIsFresh() {
        assertTrue(VaultHostPolicy.draftIsFresh(now - 60_000, now))
        assertTrue(VaultHostPolicy.draftIsFresh(now - ENTRY_DRAFT_MAX_AGE_MS, now))
        assertFalse(VaultHostPolicy.draftIsFresh(now - ENTRY_DRAFT_MAX_AGE_MS - 1, now))
        assertFalse("a draft from the future is not trusted", VaultHostPolicy.draftIsFresh(now + 1, now))
    }
}
