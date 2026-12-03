package com.qalsmartkeyboard.data.passwordvault

import kotlinx.serialization.json.Json
import java.util.Arrays
import java.util.UUID

/**
 * In-memory unlocked vault state. Locking drops the DEK reference and overwrites the copy owned by this object. Android
 * cannot guarantee erasure of copies already made by the runtime/UI; callers must keep plaintext lifetimes short.
 */
class VaultSession(val vaultId: UUID, private var dek: ByteArray?) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val isUnlocked: Boolean get() = dek != null

    @Synchronized
    fun lock() {
        dek?.let { Arrays.fill(it, 0) }
        dek = null
    }

    @Synchronized
    fun replaceDek(newDek: ByteArray) {
        lock()
        dek = newDek.copyOf()
    }

    @Synchronized
    fun <T> withDek(block: (ByteArray) -> T): T {
        val key = dek ?: throw VaultLockedException()
        return block(key)
    }

    @Synchronized
    fun encryptPayload(entryId: UUID, payload: VaultEntryPayload): VaultCrypto.SealedBytes {
        val key = dek ?: throw VaultLockedException()
        val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        try {
            return VaultCrypto.encryptEntry(key, VaultCrypto.EntryKeys(vaultId, entryId), plaintext)
        } finally {
            Arrays.fill(plaintext, 0)
        }
    }

    @Synchronized
    fun decryptPayload(entryId: UUID, sealed: VaultCrypto.SealedBytes): VaultEntryPayload {
        val key = dek ?: throw VaultLockedException()
        val plaintext = VaultCrypto.decryptEntry(key, VaultCrypto.EntryKeys(vaultId, entryId), sealed)
        try {
            return json.decodeFromString(plaintext.toString(Charsets.UTF_8))
        } finally {
            Arrays.fill(plaintext, 0)
        }
    }

    class VaultLockedException : IllegalStateException("password vault is locked")
}
