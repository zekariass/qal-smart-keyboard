package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.ProblemDetails
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import javax.crypto.AEADBadTagException

/** Which sentence each failure gets (R1-02, R1-03, R3-10): outcomes that mean different things never share a message. */
class VaultMessagesTest {
    private fun http(status: Int, code: String) = ApiError.Http(ProblemDetails(status, code, null, null, null, null, emptyList(), emptyMap()))

    @Test fun everyUnlockOutcomeHasItsOwnMessage() {
        val outcomes = listOf(
            UnlockResult.WrongPassword, UnlockResult.WrongRecoveryKey, UnlockResult.OfflineWithoutCache, UnlockResult.SignedOut,
            UnlockResult.NoVault, UnlockResult.UnsupportedParameters, UnlockResult.BiometricInvalidated,
            UnlockResult.ServerTrouble(500, "INTERNAL_ERROR"),
        )
        val messages = outcomes.map { VaultMessages.forUnlock(it) }
        assertTrue("every failure has a message", messages.none { it == null })
        assertEquals("no two failures share a message", messages.size, messages.toSet().size)
        assertNull(VaultMessages.forUnlock(UnlockResult.Success))
        assertEquals(R.string.pm_err_wrong_password, VaultMessages.forUnlock(UnlockResult.WrongPassword))
        assertEquals(R.string.pm_err_offline_no_cache, VaultMessages.forUnlock(UnlockResult.OfflineWithoutCache))
        assertEquals(R.string.pm_err_signed_out, VaultMessages.forUnlock(UnlockResult.SignedOut))
        assertEquals(R.string.pm_err_no_vault, VaultMessages.forUnlock(UnlockResult.NoVault))
        assertEquals(R.string.pm_err_unsupported_params, VaultMessages.forUnlock(UnlockResult.UnsupportedParameters))
    }

    @Test fun theProductSwitchIsCalmAndDifferentFromAServerError() {
        assertEquals(R.string.pm_err_disabled, VaultMessages.forUnlock(UnlockResult.ServerTrouble(503, "PASSWORD_MANAGER_DISABLED")))
        assertEquals(R.string.pm_err_server, VaultMessages.forUnlock(UnlockResult.ServerTrouble(503, "SERVICE_UNAVAILABLE")))
        assertEquals(R.string.pm_err_server, VaultMessages.forUnlock(UnlockResult.ServerTrouble(null, null)))
        assertEquals(R.string.pm_err_rate_limited, VaultMessages.forUnlock(UnlockResult.ServerTrouble(429, "RATE_LIMITED")))
        assertEquals(R.string.pm_err_crypto_conflict, VaultMessages.forUnlock(UnlockResult.ServerTrouble(409, "REVISION_CONFLICT")))
    }

    @Test fun exceptionsFromRepositoryCallsMapToTheRightMessage() {
        assertEquals(R.string.pm_err_crypto_conflict, VaultMessages.forException(CryptoRevisionConflictException(3)))
        assertEquals(R.string.pm_err_recovery_mismatch, VaultMessages.forException(RecoveryKeyMismatchException()))
        assertEquals(R.string.pm_ro_save_blocked, VaultMessages.forException(VaultReadOnlyException()))
        assertEquals(R.string.pm_err_entry_too_large, VaultMessages.forException(VaultEntryTooLargeException(70_000)))
        assertEquals(R.string.pm_err_wrong_password, VaultMessages.forException(AEADBadTagException()))
        assertEquals(R.string.pm_err_unsupported_params, VaultMessages.forException(PasswordVaultRepository.UnsupportedVaultParametersException()))
        assertEquals(R.string.pm_err_network, VaultMessages.forException(ApiError.Network(IOException())))
        assertEquals(R.string.pm_err_network, VaultMessages.forException(ApiError.Timeout(IOException())))
        assertEquals(R.string.pm_err_disabled, VaultMessages.forException(http(503, "PASSWORD_MANAGER_DISABLED")))
        assertEquals(R.string.pm_err_server, VaultMessages.forException(http(502, "BAD_GATEWAY")))
        assertEquals(R.string.pm_err_generic, VaultMessages.forException(VaultSession.VaultLockedException()))
        assertEquals(R.string.pm_err_generic, VaultMessages.forException(IllegalStateException("anything else")))
    }

    @Test fun aConflictOnCreateMeansTheAccountAlreadyHasAVault() {
        assertEquals(R.string.pm_err_vault_exists, VaultMessages.forException(http(409, "REVISION_CONFLICT"), creating = true))
        assertEquals(R.string.pm_err_crypto_conflict, VaultMessages.forException(http(409, "REVISION_CONFLICT"), creating = false))
    }

    @Test fun signedOutAndGuestAccountsGetTheSignInScreen() {
        assertTrue(VaultMessages.needsSignIn(http(401, "UNAUTHENTICATED")))
        assertTrue(VaultMessages.needsSignIn(http(403, "GUEST_NOT_ALLOWED")))
        assertFalse(VaultMessages.needsSignIn(http(403, "FORBIDDEN")))
        assertFalse(VaultMessages.needsSignIn(ApiError.Network(IOException())))
    }

    @Test fun syncProblemsAndRefusalsAreExplained() {
        val all = VaultSyncError.values().map { VaultMessages.forSyncError(it) }
        assertEquals(all.size, all.toSet().size)
        assertEquals(R.string.pm_sync_reason_too_large, VaultMessages.forRejection("ciphertext:INVALID"))
        assertEquals(R.string.pm_sync_reason_refused, VaultMessages.forRejection("VALIDATION_FAILED"))
        assertEquals(R.string.pm_sync_reason_limit, VaultMessages.forRejection("PASSWORD_LIMIT_REACHED"))
        assertEquals(R.string.pm_err_limit, VaultMessages.forException(VaultLimitReachedException(3)))
    }
}
