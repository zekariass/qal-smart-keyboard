package com.qalsmartkeyboard.data.passwordvault

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Arrays
import javax.crypto.AEADBadTagException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Zekey's own export, format `zekey-vault-export` version 1 (documented in docs/Zekey_Password_Manager_Security.md).
 *
 * A UTF-8 JSON envelope in the clear (format name, version, creation time, key-derivation settings, salt, nonce) and one
 * AES-256-GCM ciphertext of `{"entries":[...]}`, the entries as [VaultEntryPayload] JSON. The key is Argon2id of the
 * password the person chose (their master password, or a separate export password) and a random 16-byte salt. The AAD is
 * ASCII `ZEKEY-EXPORT|<version>|ARGON2ID|<memoryKiB>|<iterations>|<parallelism>|<createdAt>`, so the settings and the
 * timestamp cannot be changed without failing the authentication tag. The file is independent of the vault key and of
 * the server: it opens with its password alone, in this or a later Zekey. Nothing but the envelope fields is readable
 * without the password (not even the number of entries).
 */
object ZekeyExport {
    const val FORMAT = "zekey-vault-export"
    const val VERSION = 1

    /** Imports of an encrypted export are bounded too (about 32 MB of JSON). */
    const val MAX_BYTES = 32 * 1024 * 1024
    const val MAX_ENTRIES = 20_000

    /** Stronger than the vault's own default: an export file leaves the app's protection, so offline guessing is the threat. */
    val EXPORT_KDF = VaultCrypto.KdfParameters(memoryKiB = 65536, iterations = 3, parallelism = 1)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class Kdf(val name: String, val memoryKiB: Int, val iterations: Int, val parallelism: Int, val salt: String)

    @Serializable
    private data class Cipher(val name: String, val nonce: String)

    @Serializable
    private data class Envelope(
        val format: String,
        val version: Int,
        val createdAt: Long,
        val kdf: Kdf,
        val cipher: Cipher,
        val ciphertext: String,
    )

    @Serializable
    private data class Body(val entries: List<VaultEntryPayload>)

    private const val KDF_NAME = "argon2id"
    private const val CIPHER_NAME = "aes-256-gcm"

    private fun aad(version: Int, kdf: Kdf, createdAt: Long): ByteArray =
        "ZEKEY-EXPORT|$version|ARGON2ID|${kdf.memoryKiB}|${kdf.iterations}|${kdf.parallelism}|$createdAt".toByteArray(Charsets.US_ASCII)

    /** Encrypts [entries] under [password] (not zeroed here: the caller owns it) and returns the file's bytes. */
    @OptIn(ExperimentalEncodingApi::class)
    fun encrypt(entries: List<VaultEntryPayload>, password: CharArray, createdAt: Long, parameters: VaultCrypto.KdfParameters = EXPORT_KDF): ByteArray {
        require(parameters.isWithinClientBounds()) { "export key-derivation settings are out of bounds" }
        val salt = VaultCrypto.randomBytes(VaultCrypto.SALT_BYTES)
        val kdf = Kdf(KDF_NAME, parameters.memoryKiB, parameters.iterations, parameters.parallelism, Base64.encode(salt))
        val key = VaultCrypto.deriveKek(password, salt, parameters)
        val plaintext = json.encodeToString(Body.serializer(), Body(entries)).toByteArray(Charsets.UTF_8)
        try {
            val sealed = VaultCrypto.encryptAesGcm(key, plaintext, aad(VERSION, kdf, createdAt))
            val envelope = Envelope(FORMAT, VERSION, createdAt, kdf, Cipher(CIPHER_NAME, Base64.encode(sealed.nonce)), Base64.encode(sealed.ciphertext))
            return json.encodeToString(Envelope.serializer(), envelope).toByteArray(Charsets.UTF_8)
        } finally {
            Arrays.fill(key, 0)
            Arrays.fill(plaintext, 0)
        }
    }

    /** True when [bytes] is a Zekey export envelope (whatever the password): used to ask for it before anything else. */
    fun looksLikeExport(bytes: ByteArray): Boolean = parseEnvelope(bytes) != null

    private fun parseEnvelope(bytes: ByteArray): Envelope? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val text = CsvCodec.decode(bytes)
        if (!text.trimStart().startsWith("{")) return null
        return try {
            json.decodeFromString(Envelope.serializer(), text).takeIf { it.format == FORMAT }
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * Opens an export. Throws [ImportException]: [ImportException.Reason.WRONG_PASSWORD] when the password does not open it,
     * [ImportException.Reason.DAMAGED] when it is not a valid export or was changed, [ImportException.Reason.NEWER_VERSION]
     * for a version this app does not know, [ImportException.Reason.UNSUPPORTED_PARAMETERS] for key-derivation settings
     * outside the bounds (a hostile file must not make the phone run out of memory). Key and plaintext are zeroed.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun decrypt(bytes: ByteArray, password: CharArray): List<VaultEntryPayload> {
        if (bytes.size > MAX_BYTES) throw ImportException(ImportException.Reason.TOO_LARGE)
        val envelope = parseEnvelope(bytes) ?: throw ImportException(ImportException.Reason.DAMAGED)
        if (envelope.version > VERSION) throw ImportException(ImportException.Reason.NEWER_VERSION)
        if (envelope.version < 1 || envelope.kdf.name != KDF_NAME || envelope.cipher.name != CIPHER_NAME) throw ImportException(ImportException.Reason.DAMAGED)
        val parameters = VaultCrypto.KdfParameters(envelope.kdf.memoryKiB, envelope.kdf.iterations, envelope.kdf.parallelism)
        if (!parameters.isWithinClientBounds()) throw ImportException(ImportException.Reason.UNSUPPORTED_PARAMETERS)
        val salt: ByteArray
        val nonce: ByteArray
        val ciphertext: ByteArray
        try {
            salt = Base64.decode(envelope.kdf.salt)
            nonce = Base64.decode(envelope.cipher.nonce)
            ciphertext = Base64.decode(envelope.ciphertext)
        } catch (e: IllegalArgumentException) {
            throw ImportException(ImportException.Reason.DAMAGED)
        }
        if (salt.size != VaultCrypto.SALT_BYTES || nonce.size != VaultCrypto.NONCE_BYTES || ciphertext.size < 16) throw ImportException(ImportException.Reason.DAMAGED)
        val key = VaultCrypto.deriveKek(password, salt, parameters)
        var plaintext: ByteArray? = null
        try {
            plaintext = try {
                VaultCrypto.decryptAesGcm(key, VaultCrypto.SealedBytes(nonce, ciphertext), aad(envelope.version, envelope.kdf, envelope.createdAt))
            } catch (e: AEADBadTagException) {
                throw ImportException(ImportException.Reason.WRONG_PASSWORD)
            }
            val body = try {
                json.decodeFromString(Body.serializer(), plaintext.toString(Charsets.UTF_8))
            } catch (e: SerializationException) {
                throw ImportException(ImportException.Reason.DAMAGED)
            } catch (e: IllegalArgumentException) {
                throw ImportException(ImportException.Reason.DAMAGED)
            }
            if (body.entries.size > MAX_ENTRIES) throw ImportException(ImportException.Reason.TOO_MANY_ROWS)
            return body.entries
        } finally {
            Arrays.fill(key, 0)
            plaintext?.let { Arrays.fill(it, 0) }
        }
    }
}

/** The plain CSV export: Chrome's columns (`name,url,username,password,note`), UTF-8, CRLF. Unencrypted by design. */
object PlainCsvExport {
    val HEADER = listOf("name", "url", "username", "password", "note")

    fun write(entries: List<VaultEntryPayload>): ByteArray {
        val rows = ArrayList<List<String>>(entries.size + 1)
        rows += HEADER
        for (e in entries) {
            rows += if (e.kind == VaultEntryPayload.Kind.SECURE_NOTE) {
                listOf(e.websiteName, "", "", "", listOf(e.secureNote, e.notes).filter { it.isNotEmpty() }.joinToString("\n"))
            } else {
                listOf(e.websiteName, e.websiteUrl.ifEmpty { e.domains.firstOrNull()?.let { "https://$it" }.orEmpty() }, e.username.ifBlank { e.email }, e.password, e.notes)
            }
        }
        return CsvCodec.write(rows)
    }
}
