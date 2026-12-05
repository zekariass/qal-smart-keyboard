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
) {
    @Serializable
    enum class Kind { LOGIN, SECURE_NOTE }

    @Serializable
    enum class Category { SOCIAL_MEDIA, EMAIL_AND_ACCOUNTS, SHOPPING, ENTERTAINMENT, WORK_AND_DEVELOPMENT, OTHER }
}

/** The encrypted form persisted locally and synchronised. No plaintext credential fields are present. */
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
)

/**
 * The local encrypted snapshot of one vault. [vaultRevision] is the change-feed cursor: it only moves forward through
 * revisions actually received from the change feed. [ownerAccountId] is the account (access-token subject) the snapshot
 * belongs to; files written before it existed have null and are adopted by the next account that unlocks the vault.
 */
@Serializable
data class LocalVaultFile(
    val vaultId: String,
    val vaultRevision: Long = 0,
    val entries: List<EncryptedVaultEntry> = emptyList(),
    val pendingUploads: List<EncryptedVaultEntry> = emptyList(),
    val ownerAccountId: String? = null,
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
