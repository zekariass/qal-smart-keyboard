package com.qalsmartkeyboard.app.passwordmanager

import androidx.annotation.StringRes
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.ProblemCodes
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.ImportException
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import javax.crypto.AEADBadTagException

/**
 * Which sentence a vault screen shows for each way an operation can fail (R1-02, R3-10): a wrong password, being offline
 * without a local copy, a signed-out account, no vault, parameters this app cannot run and a server in trouble are
 * different problems and never share a message. Pure, so the mapping is unit-tested without a screen.
 */
internal object VaultMessages {
    /** The message for an unlock outcome, or null for [UnlockResult.Success]. */
    @StringRes
    fun forUnlock(result: UnlockResult): Int? = when (result) {
        UnlockResult.Success -> null
        UnlockResult.WrongPassword -> R.string.pm_err_wrong_password
        UnlockResult.WrongRecoveryKey -> R.string.pm_err_wrong_recovery_key
        UnlockResult.OfflineWithoutCache -> R.string.pm_err_offline_no_cache
        UnlockResult.SignedOut -> R.string.pm_err_signed_out
        UnlockResult.NoVault -> R.string.pm_err_no_vault
        UnlockResult.UnsupportedParameters -> R.string.pm_err_unsupported_params
        UnlockResult.BiometricInvalidated -> R.string.pm_err_biometric_invalidated
        is UnlockResult.ServerTrouble -> forServerTrouble(result.status, result.code)
    }

    /** The server answered with something other than success: maintenance and the product switch are calm, not errors. */
    @StringRes
    fun forServerTrouble(status: Int?, code: String?): Int = when {
        code == ProblemCodes.PASSWORD_MANAGER_DISABLED -> R.string.pm_err_disabled
        status == 409 -> R.string.pm_err_crypto_conflict
        status == 429 || code == ProblemCodes.RATE_LIMITED -> R.string.pm_err_rate_limited
        else -> R.string.pm_err_server
    }

    /**
     * The message for an exception from a repository call. [creating]: a 409 then means the account already has a vault
     * (create or restore), not a changed key.
     */
    @StringRes
    fun forException(e: Throwable, creating: Boolean = false): Int = when {
        e is CryptoRevisionConflictException -> R.string.pm_err_crypto_conflict
        e is RecoveryKeyMismatchException -> R.string.pm_err_recovery_mismatch
        e is VaultReadOnlyException -> R.string.pm_ro_save_blocked
        e is VaultLimitReachedException -> R.string.pm_err_limit
        e is VaultEntryTooLargeException -> R.string.pm_err_entry_too_large
        e is ImportException -> forImport(e.reason)
        e is PasswordVaultRepository.UnsupportedVaultParametersException -> R.string.pm_err_unsupported_params
        e is AEADBadTagException -> R.string.pm_err_wrong_password
        e is VaultSession.VaultLockedException -> R.string.pm_err_generic
        e is ApiError.Network || e is ApiError.Timeout -> R.string.pm_err_network
        e is ApiError.Http && e.status == 409 && creating -> R.string.pm_err_vault_exists
        e is ApiError.Http && (e.status >= 500 || e.status == 409 || e.status == 429 || e.code == ProblemCodes.PASSWORD_MANAGER_DISABLED) ->
            forServerTrouble(e.status, e.code)
        e is ApiError.Unexpected -> R.string.pm_err_server
        else -> R.string.pm_err_generic
    }

    /** Why a file could not be imported, in words that name no content of the file. */
    @StringRes
    fun forImport(reason: ImportException.Reason): Int = when (reason) {
        ImportException.Reason.EMPTY -> R.string.pm_import_err_empty
        ImportException.Reason.TOO_LARGE -> R.string.pm_import_err_too_large
        ImportException.Reason.TOO_MANY_ROWS -> R.string.pm_import_err_too_many
        ImportException.Reason.UNRECOGNISED -> R.string.pm_import_err_unrecognised
        ImportException.Reason.WRONG_PASSWORD -> R.string.pm_import_err_wrong_password
        ImportException.Reason.DAMAGED -> R.string.pm_import_err_damaged
        ImportException.Reason.NEWER_VERSION -> R.string.pm_import_err_newer
        ImportException.Reason.UNSUPPORTED_PARAMETERS -> R.string.pm_import_err_params
        ImportException.Reason.UNREADABLE -> R.string.pm_import_err_unreadable
    }

    /** The sign-in screen replaces the message when the account is signed out or a guest. */
    fun needsSignIn(e: Throwable): Boolean =
        e is ApiError.SignedOut || (e is ApiError && (e.code == ProblemCodes.GUEST_NOT_ALLOWED || e.status == 401))

    /** What a sync problem means for the user, for the status screen. */
    @StringRes
    fun forSyncError(error: VaultSyncError): Int = when (error) {
        VaultSyncError.OFFLINE -> R.string.pm_sync_err_offline
        VaultSyncError.SERVER_UNAVAILABLE -> R.string.pm_sync_err_server
        VaultSyncError.SIGNED_OUT -> R.string.pm_sync_err_signed_out
        VaultSyncError.DEVICE_REVOKED -> R.string.pm_sync_err_device_revoked
        VaultSyncError.VAULT_MISSING -> R.string.pm_sync_err_missing
        VaultSyncError.OTHER_VAULT -> R.string.pm_sync_err_other_vault
        VaultSyncError.UNKNOWN -> R.string.pm_sync_err_unknown
    }

    /** Why the server refused an entry; [reason] is the repository's `field:CODE` or problem code. */
    @StringRes
    fun forRejection(reason: String): Int = when {
        reason == ProblemCodes.PASSWORD_LIMIT_REACHED -> R.string.pm_sync_reason_limit
        reason.startsWith("ciphertext") || reason.contains("TOO_LARGE", ignoreCase = true) -> R.string.pm_sync_reason_too_large
        else -> R.string.pm_sync_reason_refused
    }
}
