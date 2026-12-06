package com.qalsmartkeyboard.data.passwordvault

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * Atomic file storage for the local encrypted vault and catalogue cache. Vault rows are already client-encrypted;
 * no plaintext credential or plaintext DEK is ever passed to this store. Files live in noBackupFilesDir so Android
 * backup/device-transfer cannot copy synchronisation state to another installation.
 *
 * A write goes to `<name>.tmp`, is flushed to the disk and then renamed over the target. POSIX rename replaces the target
 * atomically, so a reader (the autofill service reads without the repository lock) always sees either the old or the new
 * complete file, and a process killed mid-write leaves the previous file intact.
 */
class LocalVaultStore internal constructor(private val dir: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "password-vault"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val vaultFile = File(dir, "vault.json")
    private val catalogueFile = File(dir, "website-catalogue.json")

    fun readVault(): LocalVaultFile? = read(vaultFile)?.let {
        runCatching { json.decodeFromString<LocalVaultFile>(it) }.getOrNull()
    }

    fun writeVault(vault: LocalVaultFile) = write(vaultFile, json.encodeToString(vault))

    fun readCatalogue(): CachedCatalogue? = read(catalogueFile)?.let {
        runCatching { json.decodeFromString<CachedCatalogue>(it) }.getOrNull()
    }

    fun writeCatalogue(catalogue: CachedCatalogue) = write(catalogueFile, json.encodeToString(catalogue))

    fun readVaultCrypto(): CachedVaultCrypto? = read(File(dir, "vault-crypto.json"))?.let {
        runCatching { json.decodeFromString<CachedVaultCrypto>(it) }.getOrNull()
    }

    fun writeVaultCrypto(crypto: CachedVaultCrypto) = write(File(dir, "vault-crypto.json"), json.encodeToString(crypto))

    fun readBiometricWrappedDek(): EncryptedVaultEntry? = read(File(dir, "biometric-dek.json"))?.let {
        runCatching { json.decodeFromString<EncryptedVaultEntry>(it) }.getOrNull()
    }

    fun writeBiometricWrappedDek(vaultId: String, sealedNonce: String, ciphertext: String) =
        write(File(dir, "biometric-dek.json"), json.encodeToString(EncryptedVaultEntry(vaultId, sealedNonce, ciphertext)))

    fun clearBiometricWrappedDek() {
        File(dir, "biometric-dek.json").delete()
        File(dir, "biometric-dek.json.tmp").delete()
    }

    fun clearVault() {
        vaultFile.delete()
        File(dir, "vault.json.tmp").delete()
        File(dir, "vault-crypto.json").delete()
        File(dir, "vault-crypto.json.tmp").delete()
        clearBiometricWrappedDek()
    }

    fun clearAll() {
        clearVault()
        catalogueFile.delete()
        File(dir, "website-catalogue.json.tmp").delete()
    }

    private fun read(file: File): String? = try {
        if (file.isFile) file.readText(Charsets.UTF_8) else recoverInterruptedWrite(file)
    } catch (_: Exception) { null }

    /**
     * Earlier versions deleted the target before renaming the temporary file, so a process killed in between left only
     * `<name>.tmp`. A complete, parseable temporary file is moved into place; a partial one is ignored.
     */
    private fun recoverInterruptedWrite(file: File): String? {
        val tmp = File(file.parentFile, file.name + ".tmp")
        if (!tmp.isFile) return null
        val content = tmp.readText(Charsets.UTF_8)
        if (runCatching { json.parseToJsonElement(content) }.isFailure) return null
        tmp.renameTo(file) // best effort: the recovered content is returned either way
        return content
    }

    private fun write(file: File, content: String) {
        dir.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            // Only file systems whose rename cannot replace an existing file (the JVM unit tests on Windows) get here;
            // Android's rename(2) replaces atomically. Overwrite in place rather than delete-then-rename.
            file.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
