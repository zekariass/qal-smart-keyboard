package com.qalsmartkeyboard.data.passwordvault

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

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
    private val cryptoFile = File(dir, "vault-crypto.json")
    private val catalogueFile = File(dir, "website-catalogue.json")
    private val deviceIdFile = File(dir, "device.id")
    private val pendingRecoveryFile = File(dir, "pending-recovery-wrap.json")
    private val orphanVaultFile = File(dir, "orphan-vault.json")
    private val orphanCryptoFile = File(dir, "orphan-vault-crypto.json")

    fun readVault(): LocalVaultFile? = read(vaultFile)?.let {
        runCatching { json.decodeFromString<LocalVaultFile>(it) }.getOrNull()
    }

    fun writeVault(vault: LocalVaultFile) = write(vaultFile, json.encodeToString(vault))

    fun readCatalogue(): CachedCatalogue? = read(catalogueFile)?.let {
        runCatching { json.decodeFromString<CachedCatalogue>(it) }.getOrNull()
    }

    fun writeCatalogue(catalogue: CachedCatalogue) = write(catalogueFile, json.encodeToString(catalogue))

    fun readVaultCrypto(): CachedVaultCrypto? = read(cryptoFile)?.let {
        runCatching { json.decodeFromString<CachedVaultCrypto>(it) }.getOrNull()
    }

    fun writeVaultCrypto(crypto: CachedVaultCrypto) = write(cryptoFile, json.encodeToString(crypto))

    fun readBiometricWrappedDek(): EncryptedVaultEntry? = read(File(dir, "biometric-dek.json"))?.let {
        runCatching { json.decodeFromString<EncryptedVaultEntry>(it) }.getOrNull()
    }

    fun writeBiometricWrappedDek(vaultId: String, sealedNonce: String, ciphertext: String) =
        write(File(dir, "biometric-dek.json"), json.encodeToString(EncryptedVaultEntry(vaultId, sealedNonce, ciphertext)))

    fun clearBiometricWrappedDek() = delete(File(dir, "biometric-dek.json"))

    /**
     * This installation's vault-sync device id. A missing, empty or unparseable file (a process killed while an older
     * version wrote it in place) yields a new id, written atomically like every other file here.
     */
    fun deviceId(): UUID {
        read(deviceIdFile)?.trim()?.let { text -> runCatching { UUID.fromString(text) }.getOrNull() }?.let { return it }
        return newDeviceId()
    }

    /** Replaces the device id (a revoked installation enrols again under a new one). */
    fun newDeviceId(): UUID = UUID.randomUUID().also { write(deviceIdFile, it.toString()) }

    // ------------------------------------------------------------------ drafts

    fun readDraft(name: String): SealedDraft? = read(draftFile(name))?.let {
        runCatching { json.decodeFromString<SealedDraft>(it) }.getOrNull()
    }

    fun writeDraft(name: String, draft: SealedDraft) = write(draftFile(name), json.encodeToString(draft))

    fun clearDraft(name: String) = delete(draftFile(name))

    private fun clearDrafts() {
        dir.listFiles { f -> f.name.startsWith(DRAFT_PREFIX) }?.forEach { it.delete() }
    }

    private fun draftFile(name: String): File {
        require(DRAFT_NAME.matches(name)) { "draft names are 1-40 characters of a-z, 0-9 and -" }
        return File(dir, "$DRAFT_PREFIX$name.json")
    }

    // ------------------------------------------------------------------ pending recovery wrap

    fun readPendingRecoveryWrap(): PendingRecoveryWrap? = read(pendingRecoveryFile)?.let {
        runCatching { json.decodeFromString<PendingRecoveryWrap>(it) }.getOrNull()
    }

    fun writePendingRecoveryWrap(wrap: PendingRecoveryWrap) = write(pendingRecoveryFile, json.encodeToString(wrap))

    fun clearPendingRecoveryWrap() = delete(pendingRecoveryFile)

    // ------------------------------------------------------------------ orphaned snapshot

    /**
     * Keeps a copy of the current snapshot and its crypto cache before they are replaced by another vault's, so entries
     * that were never uploaded can still be opened (with that vault's master password) and imported. One copy is kept.
     */
    fun preserveOrphan() {
        val vault = read(vaultFile) ?: return
        val crypto = read(cryptoFile) ?: return
        write(orphanCryptoFile, crypto)
        write(orphanVaultFile, vault)
    }

    fun readOrphanVault(): LocalVaultFile? = read(orphanVaultFile)?.let {
        runCatching { json.decodeFromString<LocalVaultFile>(it) }.getOrNull()
    }

    fun readOrphanCrypto(): CachedVaultCrypto? = read(orphanCryptoFile)?.let {
        runCatching { json.decodeFromString<CachedVaultCrypto>(it) }.getOrNull()
    }

    fun clearOrphan() {
        delete(orphanVaultFile)
        delete(orphanCryptoFile)
    }

    // ------------------------------------------------------------------ clearing

    /** Deletes the snapshot, the crypto cache, the biometric wrap, drafts, a pending recovery wrap and an orphan copy. */
    fun clearVault() {
        delete(vaultFile)
        delete(cryptoFile)
        clearBiometricWrappedDek()
        clearDrafts()
        clearPendingRecoveryWrap()
        clearOrphan()
    }

    fun clearAll() {
        clearVault()
        delete(catalogueFile)
    }

    private fun delete(file: File) {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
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
        if (!tmp.isFile || !file.name.endsWith(".json")) return null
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

    private companion object {
        const val DRAFT_PREFIX = "draft-"
        val DRAFT_NAME = Regex("[a-z0-9-]{1,40}")
    }
}
