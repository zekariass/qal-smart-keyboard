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

    /** AES-GCM under the DEK with a caller-chosen [aad] (editor drafts: [VaultCrypto.draftAad]). */
    @Synchronized
    fun sealBytes(aad: ByteArray, plaintext: ByteArray): VaultCrypto.SealedBytes {
        val key = dek ?: throw VaultLockedException()
        return VaultCrypto.encryptAesGcm(key, plaintext, aad)
    }

    @Synchronized
    fun openBytes(aad: ByteArray, sealed: VaultCrypto.SealedBytes): ByteArray {
        val key = dek ?: throw VaultLockedException()
        return VaultCrypto.decryptAesGcm(key, sealed, aad)
    }

    class VaultLockedException : IllegalStateException("password vault is locked")

    companion object {
        private val sizing = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** The UTF-8 size of [payload] as [encryptPayload] encrypts it (checked against [VaultLimits.MAX_PLAINTEXT_BYTES]). */
        fun encodedPayloadBytes(payload: VaultEntryPayload): Int {
            val bytes = sizing.encodeToString(payload).toByteArray(Charsets.UTF_8)
            return bytes.size.also { Arrays.fill(bytes, 0) }
        }
    }
}
