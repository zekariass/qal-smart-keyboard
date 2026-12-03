package com.qalsmartkeyboard.data.passwordvault

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Atomic file storage for the local encrypted vault and catalogue cache. Vault rows are already client-encrypted;
 * no plaintext credential or plaintext DEK is ever passed to this store. Files live in noBackupFilesDir so Android
 * backup/device-transfer cannot copy synchronisation state to another installation.
 */
class LocalVaultStore(context: Context) {
    private val dir = File(context.noBackupFilesDir, "password-vault")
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
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    } catch (_: Exception) { null }

    private fun write(file: File, content: String) {
        dir.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (file.exists() && !file.delete()) {
            tmp.delete()
            throw java.io.IOException("unable to replace ${file.name}")
        }
        if (!tmp.renameTo(file)) {
            file.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
