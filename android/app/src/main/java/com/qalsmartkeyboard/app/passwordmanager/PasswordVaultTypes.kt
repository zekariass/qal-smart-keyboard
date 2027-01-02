package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.util.UUID

/**
 * Outcome of an unlock attempt ([PasswordVaultRepository.unlockVault], [PasswordVaultRepository.unlockWithBiometric],
 * [PasswordVaultRepository.recoverVault]). Only [Success] opens the vault; every other value says why not, so a screen
 * never has to call a server outage or a signed-out account a wrong password.
 */
sealed interface UnlockResult {
    data object Success : UnlockResult

    /** The master password does not open this vault (neither the local crypto cache nor the server's wrap). */
    data object WrongPassword : UnlockResult

    /** The recovery key is malformed or does not open the server's recovery wrap. */
    data object WrongRecoveryKey : UnlockResult

    /** No crypto cache on this device (new phone, reinstall) and the server cannot be reached. */
    data object OfflineWithoutCache : UnlockResult

    /** Nobody is signed in (or the session was refused) and nothing on this device can be opened without the server. */
    data object SignedOut : UnlockResult

    /** The account has no vault on the server and this device holds none either: offer to create one. */
    data object NoVault : UnlockResult

    /** The KDF parameters are outside what this client can safely run (see VaultCrypto.KdfParameters bounds). */
    data object UnsupportedParameters : UnlockResult

    /** The biometric wrap can no longer be used (enrolment changed, corrupt, or for another vault); it was removed. */
    data object BiometricInvalidated : UnlockResult

    /** The server answered with an error (5xx, 503 maintenance or product switch, 429, a captive portal page). */
    data class ServerTrouble(val status: Int?, val code: String?) : UnlockResult
}

/** Where the account's server vault stands relative to the local snapshot, as of the last synchronisation. */
enum class ServerVaultStatus {
    /** Not checked yet in this process. */
    UNKNOWN,

    /** The server holds the same vault as this device. */
    OK,

    /** The server answered 404: the vault was deleted (or never uploaded). The local copy is read-only; offer
     *  [PasswordVaultRepository.restoreVaultToAccount]. */
    MISSING,

    /** The account now has a different vault than the one on this device. The local copy is read-only; offer
     *  [PasswordVaultRepository.switchToAccountVault]. */
    OTHER_VAULT,
}

/** Why the last synchronisation did not finish. Codes only; never a value or a host. */
enum class VaultSyncError {
    /** No connection or a timeout. Retried automatically when the network is back. */
    OFFLINE,

    /** 5xx, 503 (maintenance or the product switch), 429 or a non-API answer (captive portal). Retried with backoff. */
    SERVER_UNAVAILABLE,

    /** Not signed in, or the session was refused (401). */
    SIGNED_OUT,

    /** The server refused this device (403): it was revoked. A master-password unlock enrols it again. */
    DEVICE_REVOKED,

    /** See [ServerVaultStatus.MISSING]. */
    VAULT_MISSING,

    /** See [ServerVaultStatus.OTHER_VAULT]. */
    OTHER_VAULT,

    /** Anything else (a bug or an unexpected answer). */
    UNKNOWN,
}

/** A row the server refused permanently; [reason] is the problem or field code, e.g. `ciphertext:INVALID`. */
data class RejectedEntry(val entryId: UUID, val reason: String, val rejectedAt: Long)

/**
 * Synchronisation state for the vault screens (R1-08): queued changes, refused rows, the last successful sync (wall-clock
 * millis) and the last error. Published by [PasswordVaultRepository.syncState] after every local write and every sync.
 */
data class VaultSyncState(
    val pendingCount: Int = 0,
    val rejected: List<RejectedEntry> = emptyList(),
    val lastSyncedAt: Long? = null,
    val lastError: VaultSyncError? = null,
    val running: Boolean = false,
    val serverVault: ServerVaultStatus = ServerVaultStatus.UNKNOWN,
    /**
     * The master-password wrap on the server differs from the one this device last proved: the master password was
     * changed on another device, or the server's copy was damaged or replaced. This device keeps opening with the
     * password it knows until it is unlocked once with the server's (that unlock clears this flag);
     * [PasswordVaultRepository.reuploadCachedKeyMaterial] puts this device's master wrap back. A recovery key made on
     * another device does not raise it: it is taken over silently.
     */
    val serverKeyMaterialChanged: Boolean = false,
    /** The entries whose latest change is not on the server yet (the list says "Not yet backed up" for them, R3-08). */
    val pendingIds: Set<UUID> = emptySet(),
    /**
     * A new recovery key confirmed on this device was not uploaded because another device made a newer one first; that
     * newer key is the one that works (V1 H2). Shown until [PasswordVaultRepository.acknowledgeRecoveryKeyReplaced].
     */
    val recoveryKeyReplaced: Boolean = false,
    /** The most entries this account may hold without Premium; null for no limit, or when the server has not said yet. */
    val entryLimit: Int? = null,
) {
    /** Saving, deleting, importing and linking are refused while the server does not hold this vault. */
    val readOnly: Boolean get() = serverVault == ServerVaultStatus.MISSING || serverVault == ServerVaultStatus.OTHER_VAULT
}

/** Something a login can be linked to for autofill (R2 P1). */
sealed interface LinkTarget {
    /** A native app: its package and the SHA-256 of its current signing certificate (hex, colons optional). */
    data class App(val packageName: String, val certificateSha256: String) : LinkTarget

    /** An exact host reported by a verified browser over https (stored as given, not as its registrable domain). */
    data class Host(val host: String) : LinkTarget
}

/** An entry deleted here or by another device that can still be restored on this device. */
data class DeletedEntryView(val id: UUID, val payload: VaultEntryPayload, val deletedAt: Long)

/**
 * Result of [PasswordVaultRepository.importEntries]: new entry ids, the input positions refused as too large, and how many
 * were left out because the account's [VaultSyncState.entryLimit] was reached.
 */
data class ImportResult(val importedIds: List<UUID>, val tooLargeIndexes: List<Int>, val overLimitCount: Int = 0)

/** An editor draft opened with the vault key ([PasswordVaultRepository.openDraft]). */
data class VaultDraft(val text: String, val savedAt: Long)

/** The entry payload is larger than [com.qalsmartkeyboard.data.passwordvault.VaultLimits.MAX_PLAINTEXT_BYTES]. */
class VaultEntryTooLargeException(val bytes: Int) : IllegalArgumentException("vault entry payload is too large")

/** The server does not hold this vault ([VaultSyncState.readOnly]); nothing was changed. */
class VaultReadOnlyException : IllegalStateException("the vault is read-only until it is restored to the account")

/**
 * The account holds as many entries as it may without Premium ([VaultSyncState.entryLimit]); nothing was added. Entries
 * already in the vault can still be read, changed and deleted.
 */
class VaultLimitReachedException(val limit: Int) : IllegalStateException("the free limit on saved passwords is reached")

/** Creating a vault would discard a local snapshot that still holds entries; pass `discardLocalEntries = true`. */
class LocalVaultNotEmptyException : IllegalStateException("this device still holds entries of a vault")

/** The typed last group does not match the recovery key that was shown. */
class RecoveryKeyMismatchException : IllegalArgumentException("the recovery key confirmation does not match")

/** A link would exceed [com.qalsmartkeyboard.data.passwordvault.VaultLimits.MAX_LINKED_TARGETS]. */
class LinkLimitException : IllegalStateException("too many linked apps or sites on this entry")

/**
 * The server's key material changed between this device's read and its write (another device changed the master password
 * or recovery key; decision 10). Nothing was written. [VaultSyncState.serverKeyMaterialChanged] is refreshed; the screen
 * asks the user to try again. [currentCryptoRevision] is the server's counter when it said so (older servers do not).
 */
open class CryptoRevisionConflictException(val currentCryptoRevision: Long?) :
    IllegalStateException("the vault's key material changed on the server; try again")

/**
 * The recovery key being committed was dropped: another device made a newer one first, and that one is kept (V1 H2).
 * [VaultSyncState.recoveryKeyReplaced] is set.
 */
class RecoveryKeyReplacedException : CryptoRevisionConflictException(null)

/**
 * Who opened a grace window ([PasswordVaultRepository.grantGrace], V2 L4). Each ends only its own, so one screen closing
 * does not lock the vault under another that is still using it.
 */
enum class GraceOwner {
    /** The autofill and Credential Manager unlock, for the selection, search, generator or save screen that follows. */
    AUTOFILL,

    /** The keyboard's unlock, for the vault panel ([KeyboardVaultPort]). */
    KEYBOARD,

    /** The password manager's own screens (the system file picker, the settings pages). */
    APP,
}
