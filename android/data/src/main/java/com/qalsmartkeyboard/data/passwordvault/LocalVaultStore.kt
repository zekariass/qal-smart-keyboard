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
    private val legacyOrphanVaultFile = File(dir, "orphan-vault.json")
    private val legacyOrphanCryptoFile = File(dir, "orphan-vault-crypto.json")

    /**
     * The current snapshot, or null when there is none. A file that exists but cannot be read is renamed to
     * `vault.json.corrupt-<time>` instead of being treated as absent, so the next write cannot destroy rows a repair
     * might still recover.
     */
    fun readVault(): LocalVaultFile? {
        val text = read(vaultFile) ?: return null
        return runCatching { json.decodeFromString<LocalVaultFile>(text) }.getOrElse {
            vaultFile.renameTo(File(dir, "vault.json.corrupt-${System.currentTimeMillis()}"))
            null
        }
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

    // ------------------------------------------------------------------ set-aside snapshots

    /**
     * Copies the current snapshot, with its crypto cache and pending recovery wrap when they belong to the same vault,
     * into `set-aside/<vault id>/` before another vault or another account's vault replaces it on this device. One slot
     * per vault id, so a second replacement never overwrites the first. Nothing in a slot is synchronised; the owner's
     * next unlock of that vault brings it back ([restoreSetAside]), or its entries are imported into another vault.
     */
    fun setAside() {
        migrateLegacyOrphan()
        val vaultText = read(vaultFile) ?: return
        val vault = runCatching { json.decodeFromString<LocalVaultFile>(vaultText) }.getOrNull() ?: return
        val slot = slotDir(vault.vaultId)
        read(cryptoFile)?.takeIf { readVaultCrypto()?.vaultId == vault.vaultId }?.let { write(File(slot, CRYPTO), it) }
            ?: delete(File(slot, CRYPTO))
        read(pendingRecoveryFile)?.takeIf { readPendingRecoveryWrap()?.vaultId == vault.vaultId }?.let {
            write(File(slot, PENDING_RECOVERY), it)
            delete(pendingRecoveryFile)
        }
        write(File(slot, VAULT), vaultText)
    }

    /** Every set-aside snapshot, most recently set aside first. */
    fun setAsideVaults(): List<SetAsideVault> {
        migrateLegacyOrphan()
        val slots = File(dir, SET_ASIDE).listFiles { f -> f.isDirectory }.orEmpty()
        return slots.mapNotNull { slot ->
            val vault = read(File(slot, VAULT))?.let { runCatching { json.decodeFromString<LocalVaultFile>(it) }.getOrNull() }
                ?: return@mapNotNull null
            val crypto = read(File(slot, CRYPTO))?.let { runCatching { json.decodeFromString<CachedVaultCrypto>(it) }.getOrNull() }
            SetAsideVault(vault, crypto?.takeIf { it.vaultId == vault.vaultId }, File(slot, VAULT).lastModified())
        }.sortedWith(compareByDescending<SetAsideVault> { it.setAsideAt }.thenBy { it.vault.vaultId })
    }

    /**
     * Makes the set-aside snapshot of [vaultId] the current one again, with its crypto cache and pending recovery wrap,
     * and removes the slot. The caller has set aside or dropped the current snapshot first. Returns the snapshot, or
     * null when there is no such slot. Files are written before the slot is removed, so an interruption leaves a
     * duplicate, never a loss.
     */
    fun restoreSetAside(vaultId: String): LocalVaultFile? {
        val slot = slotDir(vaultId)
        val text = read(File(slot, VAULT)) ?: return null
        val vault = runCatching { json.decodeFromString<LocalVaultFile>(text) }.getOrNull() ?: return null
        write(vaultFile, text)
        read(File(slot, CRYPTO))?.let { write(cryptoFile, it) }
        read(File(slot, PENDING_RECOVERY))?.let { write(pendingRecoveryFile, it) }
        clearSetAside(vaultId)
        return vault
    }

    fun clearSetAside(vaultId: String) {
        val slot = slotDir(vaultId)
        listOf(VAULT, CRYPTO, PENDING_RECOVERY).forEach { delete(File(slot, it)) }
        slot.delete()
    }

    /** Builds before 2026-12-06 kept one copy in `orphan-vault.json`; it becomes a slot like any other. */
    private fun migrateLegacyOrphan() {
        val vaultText = read(legacyOrphanVaultFile) ?: return
        val vault = runCatching { json.decodeFromString<LocalVaultFile>(vaultText) }.getOrNull()
        if (vault != null) {
            val slot = slotDir(vault.vaultId)
            read(legacyOrphanCryptoFile)?.let { write(File(slot, CRYPTO), it) }
            write(File(slot, VAULT), vaultText)
        }
        delete(legacyOrphanVaultFile)
        delete(legacyOrphanCryptoFile)
    }

    /** Vault ids are UUIDs from the server; anything else is hashed so it can never name a path outside the slot. */
    private fun slotDir(vaultId: String): File {
        val name = if (SAFE_SLOT.matches(vaultId)) vaultId
        else java.security.MessageDigest.getInstance("SHA-256").digest(vaultId.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(dir, SET_ASIDE), name)
    }

    // ------------------------------------------------------------------ clearing

    /**
     * Deletes the current snapshot, the crypto cache, the biometric wrap, drafts and a pending recovery wrap. Set-aside
     * snapshots stay: they hold another vault's or another account's data that exists only on this device.
     */
    fun clearVault() {
        delete(vaultFile)
        delete(cryptoFile)
        clearBiometricWrappedDek()
        clearDrafts()
        clearPendingRecoveryWrap()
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
        file.parentFile?.mkdirs()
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
        const val SET_ASIDE = "set-aside"
        const val VAULT = "vault.json"
        const val CRYPTO = "vault-crypto.json"
        const val PENDING_RECOVERY = "pending-recovery-wrap.json"
        val SAFE_SLOT = Regex("[A-Za-z0-9-]{1,64}")
    }
}

/** A snapshot kept by [LocalVaultStore.setAside], with its crypto cache when it had one; [setAsideAt] is file time. */
data class SetAsideVault(val vault: LocalVaultFile, val crypto: CachedVaultCrypto?, val setAsideAt: Long)
