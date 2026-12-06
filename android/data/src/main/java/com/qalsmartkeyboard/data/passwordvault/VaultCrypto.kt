package com.qalsmartkeyboard.data.passwordvault

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.HKDFParameters
import java.security.SecureRandom
import java.util.Arrays
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Zekey Password Manager encryption format `QPM1` (version 1).
 *
 * - Argon2id(master password, random 16-byte salt) -> 32-byte KEK.
 * - random 32-byte DEK encrypts every entry payload with AES-256-GCM (96-bit random nonce).
 * - DEK is wrapped with AES-256-GCM/KEK and AAD `QPM1-DEK`.
 * - The random 128-bit recovery secret (256-bit in vaults created before the shortening) is shown as grouped RFC 4648 base32; HKDF-SHA256
 *   (salt `zekey-password-manager-recovery-v1`, info `recovery-wrapping-key`) derives its wrapping key.
 * - Entry AAD is ASCII `QPM1|<vaultUuid>|<entryUuid>`, binding ciphertext to vault, entry and format.
 *
 * The master password, plaintext KEK/DEK and plaintext recovery secret never leave the client.
 */
object VaultCrypto {
    const val CRYPTO_VERSION = 1
    const val KDF_ALGORITHM = "ARGON2ID"
    const val KDF_VERSION = 1
    const val SALT_BYTES = 16
    const val NONCE_BYTES = 12
    const val DEK_BYTES = 32
    /** New vaults use a 128-bit recovery secret (26 base32 characters, grouped): the industry-standard
     *  entropy for a random vault key (1Password's Secret Key is 128 bits too). Vaults created before the
     *  shortening keep their 256-bit secret: [decodeRecoveryKey] accepts both lengths. */
    const val RECOVERY_SECRET_BYTES = 16
    const val RECOVERY_SECRET_BYTES_LEGACY = 32
    const val MIN_KDF_MEMORY_KIB = 8192
    const val MAX_KDF_MEMORY_KIB = 262144
    const val MAX_KDF_ITERATIONS = 20
    const val MAX_KDF_PARALLELISM = 8
    private const val GCM_TAG_BITS = 128
    private val DEK_AAD = "QPM1-DEK".toByteArray(Charsets.US_ASCII)
    private val RECOVERY_HKDF_SALT = "zekey-password-manager-recovery-v1".toByteArray(Charsets.US_ASCII)
    private val RECOVERY_HKDF_INFO = "recovery-wrapping-key".toByteArray(Charsets.US_ASCII)

    private val random = SecureRandom()

    data class KdfParameters(val memoryKiB: Int = 32768, val iterations: Int = 3, val parallelism: Int = 1) {
        /**
         * Parameters arrive from the server (or its cache) before anything authenticates them. Bounds keep a hostile or
         * broken server from making Argon2 allocate more memory than a phone has (an out-of-memory crash on unlock).
         */
        fun isWithinClientBounds(): Boolean =
            memoryKiB in MIN_KDF_MEMORY_KIB..MAX_KDF_MEMORY_KIB && iterations in 1..MAX_KDF_ITERATIONS &&
                parallelism in 1..MAX_KDF_PARALLELISM
    }
    /** A DEK wrapped under a master-password KEK only (the recovery wrap is kept unchanged). */
    data class MasterWrap(val kdfParameters: KdfParameters, val salt: ByteArray, val wrappedDek: SealedBytes)
    data class VaultSecrets(
        val kdfParameters: KdfParameters,
        val salt: ByteArray,
        val wrappedDek: SealedBytes,
        val recoveryWrappedDek: SealedBytes,
        val recoverySecret: ByteArray,
        val dek: ByteArray,
    )
    data class SealedBytes(val nonce: ByteArray, val ciphertext: ByteArray)
    data class EntryKeys(val vaultId: UUID, val entryId: UUID)

    fun randomBytes(length: Int): ByteArray = ByteArray(length).also(random::nextBytes)

    fun deriveKek(masterPassword: CharArray, salt: ByteArray, parameters: KdfParameters): ByteArray {
        require(salt.size == SALT_BYTES) { "QPM1 salt must be 16 bytes" }
        val encoded = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(masterPassword))
        val passwordBytes = ByteArray(encoded.remaining())
        encoded.get(passwordBytes)
        try {
            val argon = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(parameters.memoryKiB)
                .withIterations(parameters.iterations)
                .withParallelism(parameters.parallelism)
                .build()
            val out = ByteArray(32)
            Argon2BytesGenerator().apply { init(argon) }.generateBytes(passwordBytes, out)
            return out
        } finally {
            Arrays.fill(passwordBytes, 0)
        }
    }

    fun createVault(masterPassword: CharArray, parameters: KdfParameters = KdfParameters()): VaultSecrets {
        val salt = randomBytes(SALT_BYTES)
        val kek = deriveKek(masterPassword, salt, parameters)
        val dek = randomBytes(DEK_BYTES)
        val recoverySecret = randomBytes(RECOVERY_SECRET_BYTES)
        val recoveryKey = deriveRecoveryWrappingKey(recoverySecret)
        try {
            return VaultSecrets(parameters, salt, encryptAesGcm(kek, dek, DEK_AAD),
                encryptAesGcm(recoveryKey, dek, DEK_AAD), recoverySecret, dek.copyOf())
        } finally {
            Arrays.fill(kek, 0)
            Arrays.fill(recoveryKey, 0)
            Arrays.fill(dek, 0) // the caller owns the copy in VaultSecrets.dek
        }
    }

    fun unwrapDek(masterPassword: CharArray, salt: ByteArray, parameters: KdfParameters, wrapped: SealedBytes): ByteArray {
        val kek = deriveKek(masterPassword, salt, parameters)
        try {
            return decryptAesGcm(kek, wrapped, DEK_AAD)
        } finally {
            Arrays.fill(kek, 0)
        }
    }

    fun rewrapDek(dek: ByteArray, newMasterPassword: CharArray, parameters: KdfParameters = KdfParameters()): VaultSecrets {
        val salt = randomBytes(SALT_BYTES)
        val kek = deriveKek(newMasterPassword, salt, parameters)
        val recoverySecret = randomBytes(RECOVERY_SECRET_BYTES)
        val recoveryKey = deriveRecoveryWrappingKey(recoverySecret)
        try {
            return VaultSecrets(parameters, salt, encryptAesGcm(kek, dek, DEK_AAD),
                encryptAesGcm(recoveryKey, dek, DEK_AAD), recoverySecret, dek.copyOf())
        } finally {
            Arrays.fill(kek, 0)
            Arrays.fill(recoveryKey, 0)
        }
    }

    /** A new recovery secret and the wrap of [dek] under it; the master-password wrap is not touched. */
    data class RecoveryWrap(val recoverySecret: ByteArray, val recoveryWrappedDek: SealedBytes)

    /**
     * Wraps [dek] under a fresh random recovery secret ("Create a new recovery key"). The caller shows
     * [encodeRecoveryKey] of the secret, zeroes it, and uploads the wrap together with the unchanged master wrap.
     */
    fun newRecoveryWrap(dek: ByteArray): RecoveryWrap {
        val recoverySecret = randomBytes(RECOVERY_SECRET_BYTES)
        val recoveryKey = deriveRecoveryWrappingKey(recoverySecret)
        try {
            return RecoveryWrap(recoverySecret, encryptAesGcm(recoveryKey, dek, DEK_AAD))
        } finally {
            Arrays.fill(recoveryKey, 0)
        }
    }

    /** AAD of an editor draft sealed under the DEK: ASCII `QPM1-DRAFT|<vault uuid>|<draft name>`. */
    fun draftAad(vaultId: UUID, name: String): ByteArray = "QPM1-DRAFT|$vaultId|$name".toByteArray(Charsets.US_ASCII)

    /**
     * Re-wraps [dek] under a new master password and leaves the recovery wrap alone, so the recovery key the user already
     * keeps stays valid. Used by recovery: rotating the recovery secret there would silently invalidate the printed key.
     */
    fun rewrapDekMasterOnly(dek: ByteArray, newMasterPassword: CharArray, parameters: KdfParameters = KdfParameters()): MasterWrap {
        val salt = randomBytes(SALT_BYTES)
        val kek = deriveKek(newMasterPassword, salt, parameters)
        try {
            return MasterWrap(parameters, salt, encryptAesGcm(kek, dek, DEK_AAD))
        } finally {
            Arrays.fill(kek, 0)
        }
    }

    fun unwrapDekWithRecovery(recoverySecret: ByteArray, wrapped: SealedBytes): ByteArray {
        val key = deriveRecoveryWrappingKey(recoverySecret)
        try {
            return decryptAesGcm(key, wrapped, DEK_AAD)
        } finally {
            Arrays.fill(key, 0)
        }
    }

    fun deriveRecoveryWrappingKey(recoverySecret: ByteArray): ByteArray {
        require(recoverySecret.size == RECOVERY_SECRET_BYTES || recoverySecret.size == RECOVERY_SECRET_BYTES_LEGACY) { "recovery secret must be 16 or 32 bytes" }
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(recoverySecret, RECOVERY_HKDF_SALT, RECOVERY_HKDF_INFO))
        return ByteArray(32).also { hkdf.generateBytes(it, 0, it.size) }
    }

    fun encryptEntry(dek: ByteArray, keys: EntryKeys, plaintext: ByteArray): SealedBytes =
        encryptAesGcm(dek, plaintext, entryAad(keys))

    fun decryptEntry(dek: ByteArray, keys: EntryKeys, sealed: SealedBytes): ByteArray =
        decryptAesGcm(dek, sealed, entryAad(keys))

    fun encryptAesGcm(key: ByteArray, plaintext: ByteArray, aad: ByteArray): SealedBytes {
        require(key.size == 32) { "AES-256 key must be 32 bytes" }
        val nonce = randomBytes(NONCE_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return SealedBytes(nonce, cipher.doFinal(plaintext))
    }

    fun decryptAesGcm(key: ByteArray, sealed: SealedBytes, aad: ByteArray): ByteArray {
        require(key.size == 32) { "AES-256 key must be 32 bytes" }
        require(sealed.nonce.size == NONCE_BYTES) { "QPM1 nonce must be 12 bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, sealed.nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(sealed.ciphertext)
    }

    private fun entryAad(keys: EntryKeys): ByteArray =
        "QPM1|${keys.vaultId}|${keys.entryId}".toByteArray(Charsets.US_ASCII)

    fun encodeRecoveryKey(secret: ByteArray): String {
        require(secret.size == RECOVERY_SECRET_BYTES || secret.size == RECOVERY_SECRET_BYTES_LEGACY)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in secret) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                out.append(alphabet[(buffer ushr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) out.append(alphabet[(buffer shl (5 - bits)) and 31])
        return out.toString().chunked(4).joinToString("-")
    }

    fun decodeRecoveryKey(display: String): ByteArray {
        val clean = display.uppercase().filter { it != '-' && !it.isWhitespace() }
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0
        var bits = 0
        val bytes = ArrayList<Byte>()
        for (c in clean) {
            val v = alphabet.indexOf(c)
            require(v >= 0) { "recovery key contains an invalid character" }
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bytes.add(((buffer ushr (bits - 8)) and 0xff).toByte())
                bits -= 8
            }
        }
        require(bytes.size == RECOVERY_SECRET_BYTES || bytes.size == RECOVERY_SECRET_BYTES_LEGACY) { "recovery key must decode to 16 or 32 bytes" }
        return ByteArray(bytes.size) { bytes[it] }
    }
}
