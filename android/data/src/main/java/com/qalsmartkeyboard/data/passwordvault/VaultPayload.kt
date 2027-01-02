package com.qalsmartkeyboard.data.passwordvault

import kotlinx.serialization.Serializable

/**
 * Plaintext credential payload of QPM1. This model exists only in memory before encryption/after decryption; it is
 * never written to disk or sent to the backend. Future entry kinds extend [kind] without changing the AEAD envelope.
 */
@Serializable
data class VaultEntryPayload(
    val schemaVersion: Int = 1,
    val kind: Kind,
    val websiteCatalogId: String? = null,
    val websiteName: String = "",
    val websiteUrl: String = "",
    val domains: List<String> = emptyList(),
    val androidPackageNames: List<String> = emptyList(),
    val signingCertificates: List<String> = emptyList(),
    val username: String = "",
    val email: String = "",
    val password: String = "",
    val notes: String = "",
    val secureNote: String = "",
    val category: Category = Category.OTHER,
    val favourite: Boolean = false,
    val customWebsite: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    /**
     * Earlier passwords of this entry, newest first, at most [VaultLimits.MAX_PREVIOUS_PASSWORDS]. The repository keeps
     * it on every save; payloads written before it existed decode with an empty list, and older app versions ignore it.
     */
    val previousPasswords: List<PreviousPassword> = emptyList(),
) {
    @Serializable
    enum class Kind { LOGIN, SECURE_NOTE }

    @Serializable
    enum class Category { SOCIAL_MEDIA, EMAIL_AND_ACCOUNTS, SHOPPING, ENTERTAINMENT, WORK_AND_DEVELOPMENT, OTHER }
}

/** A password an entry had before it was changed (plaintext; only ever inside the encrypted payload). */
@Serializable
data class PreviousPassword(val password: String, val changedAt: Long)

/** Limits shared by the repository, the editor and the import. */
object VaultLimits {
    /**
     * Largest plaintext entry payload (UTF-8 JSON). The server refuses ciphertext over 64 KiB (65536 bytes); 48 KiB of
     * plaintext plus the 16-byte tag leaves room for format growth. An oversized entry would otherwise block the queue.
     */
    const val MAX_PLAINTEXT_BYTES = 48 * 1024
    const val MAX_PREVIOUS_PASSWORDS = 5
    /** Linked app packages, certificates and domains per entry. */
    const val MAX_LINKED_TARGETS = 20
    /** How long a deleted entry stays restorable on this device ("Recently deleted"). */
    const val RECENTLY_DELETED_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000
}

/**
 * The encrypted form persisted locally and synchronised. No plaintext credential fields are present.
 *
 * [baseNonce] is set on a queued local change: the nonce of the server version the change was made on (null for a new
 * entry, and in rows written before it existed). Every encryption uses a fresh random nonce, so it names that exact
 * version. After a server rollback revision numbers can be reused; only a server row with this nonce is known to be
 * the version the change replaces.
 */
@Serializable
data class EncryptedVaultEntry(
    val entryId: String,
    val nonce: String,
    val ciphertext: String,
    val cryptoVersion: Int = 1,
    val revision: Long = 0,
    val deleted: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val baseNonce: String? = null,
)

/**
 * The local encrypted snapshot of one vault. [vaultRevision] is the change-feed cursor: it only moves forward through
 * revisions actually received from the change feed (a server rollback resets it, see the repository). [ownerAccountId]
 * is the account (access-token subject) the snapshot belongs to; files written before it existed have null and are
 * adopted by the next account that unlocks the vault.
 *
 * [rejectedUploads] are rows the server refused permanently (400): they leave the upload queue so they cannot block it,
 * and their entry stays readable in [entries]. [recentlyDeleted] keeps the last ciphertext of entries deleted here or by
 * the server for [VaultLimits.RECENTLY_DELETED_RETENTION_MILLIS], so a deletion can be undone on this device.
 */
@Serializable
data class LocalVaultFile(
    val vaultId: String,
    val vaultRevision: Long = 0,
    val entries: List<EncryptedVaultEntry> = emptyList(),
    val pendingUploads: List<EncryptedVaultEntry> = emptyList(),
    val ownerAccountId: String? = null,
    val rejectedUploads: List<RejectedUpload> = emptyList(),
    val recentlyDeleted: List<DeletedEntry> = emptyList(),
    /**
     * The server vault's `createdAt` (epoch millis) when this snapshot last synchronised. A different value means the
     * vault was re-created with the same id (reactivated after a deletion): rows not uploaded again are gone from the
     * server without tombstones, so the client pulls from 0 and queues again what the server no longer has.
     */
    val serverCreatedAt: Long? = null,
    /**
     * The last synchronisation found that the server no longer holds this vault (404, or the account now has another
     * vault). Its entries then exist only on this device, so an explicit sign-out keeps the file.
     */
    val serverVaultLost: Boolean = false,
    /**
     * The most entries the account may hold, as the last synchronisation saw it: [UNLIMITED_ENTRIES] for an account
     * without a limit (Premium), null before the first answer.
     */
    val entryLimit: Int? = null,
) {
    companion object {
        const val UNLIMITED_ENTRIES: Int = Int.MAX_VALUE
    }
}

/** A queued row the server refused permanently; [reason] is the problem/field code only (never a value). */
@Serializable
data class RejectedUpload(val entry: EncryptedVaultEntry, val reason: String, val rejectedAt: Long)

/** The last ciphertext of a deleted entry (encrypted under the entry's own id, so it can be restored unchanged). */
@Serializable
data class DeletedEntry(val entryId: String, val nonce: String, val ciphertext: String, val deletedAt: Long)

/** An editor draft encrypted under the vault key, so it survives a lock (opened again after unlocking that vault). */
@Serializable
data class SealedDraft(val vaultId: String, val nonce: String, val ciphertext: String, val savedAt: Long)

/**
 * A new recovery wrap (not secret: the same kind of value the server stores) whose upload has not been acknowledged yet.
 * It stays until the server answers 200, so a lost response or a killed process cannot leave the server with a wrap
 * whose key the user never saw, or the user with a key the server never got.
 */
@Serializable
data class PendingRecoveryWrap(
    val vaultId: String,
    val nonce: String,
    val ciphertext: String,
    val createdAt: Long,
    /**
     * The server's recovery wrap this one replaces, as known when the user confirmed the new key. The upload goes ahead
     * only while the server still holds it, so a newer recovery key made on another device is never overwritten. Null
     * in files written before it existed.
     */
    val baseNonce: String? = null,
    val baseCiphertext: String? = null,
)

@Serializable
data class CachedCatalogue(
    val catalogVersion: Long,
    val websites: List<CachedWebsite>,
    val cachedAt: Long,
)

@Serializable
data class CachedWebsite(
    val id: String,
    val slug: String,
    val name: String,
    val canonicalUrl: String,
    val domains: List<String>,
    val category: String,
    val iconUrl: String? = null,
    val androidPackageNames: List<String> = emptyList(),
    val signingCertificates: List<String> = emptyList(),
    val description: String? = null,
    val isVerified: Boolean = false,
    val sortOrder: Int = 1000,
)

/** Locally cached vault crypto metadata needed for offline unlock. None of these values are secret in the
 * zero-knowledge model: they are the same values the backend stores. The plaintext DEK is never part of this cache. */
@Serializable
data class CachedVaultCrypto(
    val vaultId: String,
    val kdfSalt: String,
    val memoryKiB: Int,
    val iterations: Int,
    val parallelism: Int,
    val wrappedDekNonce: String,
    val wrappedDekCiphertext: String,
    val recoveryWrappedDekNonce: String,
    val recoveryWrappedDekCiphertext: String,
    /** The account the cache belongs to (null in caches written before account binding). */
    val ownerAccountId: String? = null,
)
