package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.apiCall
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.api.generated.models.PasswordKdfParameters
import com.qalsmartkeyboard.api.generated.models.PasswordVaultCreate
import com.qalsmartkeyboard.api.generated.models.PasswordVaultCryptoUpdate
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDeviceRegister
import com.qalsmartkeyboard.api.generated.models.PasswordVaultEntryBatch
import com.qalsmartkeyboard.api.generated.models.PasswordVaultEntryMutation
import com.qalsmartkeyboard.api.generated.models.PasswordWebsite
import com.qalsmartkeyboard.data.passwordvault.CachedCatalogue
import com.qalsmartkeyboard.data.passwordvault.CachedVaultCrypto
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.EncryptedVaultEntry
import com.qalsmartkeyboard.data.passwordvault.LocalVaultFile
import com.qalsmartkeyboard.data.passwordvault.LocalVaultStore
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import com.qalsmartkeyboard.data.passwordvault.VaultKeystore
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.io.File
import java.util.UUID

/**
 * Production vault repository: zero-knowledge encryption locally, opaque ciphertext synchronisation through the
 * generated API, offline encrypted reads and a pending-upload queue. No plaintext credential is passed to an API model.
 */
class PasswordVaultRepository(
    context: Context,
    private val vaultApi: PasswordVaultApi,
    private val catalogueApi: PasswordWebsiteCatalogApi,
    private val deviceName: String,
) {
    private val store = LocalVaultStore(context)
    private val prefs = context.getSharedPreferences("password-vault-settings", Context.MODE_PRIVATE)
    private val deviceIdFile = File(context.noBackupFilesDir, "password-vault/device.id")
    private val mutex = Mutex()

    var session: VaultSession? = null
        private set

    data class VaultSetup(val recoveryKey: String)
    data class EntryView(val id: UUID, val payload: VaultEntryPayload, val revision: Long)

    /** Auto-lock timeout in seconds: 0 = lock immediately when the app leaves the foreground. Default 60s. */
    var autoLockSeconds: Int
        get() = prefs.getInt("autoLockSeconds", 60)
        set(value) = prefs.edit().putInt("autoLockSeconds", value.coerceIn(0, 3600)).apply()

    var backgroundedAt: Long
        get() = prefs.getLong("backgroundedAt", 0L)
        set(value) = prefs.edit().putLong("backgroundedAt", value).apply()

    /** Once the post-unlock autofill-enablement prompt has been shown it is never auto-shown again —
     *  the security-settings row remains the visible path to enable it later. */
    var autofillPromptShown: Boolean
        get() = prefs.getBoolean("autofillPromptShown", false)
        set(value) = prefs.edit().putBoolean("autofillPromptShown", value).apply()

    /** Called when the app leaves the foreground. Immediate mode locks at once; timed modes arm the deadline. */
    fun onBackground() {
        if (autoLockSeconds == 0) lock()
        backgroundedAt = System.currentTimeMillis()
    }

    /** Called when the app returns to the foreground: enforces the armed timeout. */
    fun onForeground() {
        val timeout = autoLockSeconds
        val since = backgroundedAt
        if (timeout > 0 && since > 0 && System.currentTimeMillis() - since >= timeout * 1000L) lock()
        backgroundedAt = 0L
    }

    fun hasLocalVault(): Boolean = store.readVault() != null
    fun isUnlocked(): Boolean = session?.isUnlocked == true
    fun lock() = session?.lock()

    suspend fun createVault(masterPassword: CharArray): VaultSetup = mutex.withLock {
        val created = withContext(Dispatchers.Default) { VaultCrypto.createVault(masterPassword) }
        val vaultId = UUID.randomUUID()
        val body = PasswordVaultCreate(
            vaultId = vaultId,
            kdfAlgorithm = PasswordVaultCreate.KdfAlgorithm.ARGON2ID,
            kdfVersion = PasswordVaultCreate.KdfVersion._1,
            kdfSalt = created.salt.b64(),
            kdfParameters = created.kdfParameters.toApi(),
            wrappedDekNonce = created.wrappedDek.nonce.b64(),
            wrappedDekCiphertext = created.wrappedDek.ciphertext.b64(),
            recoveryWrappedDekNonce = created.recoveryWrappedDek.nonce.b64(),
            recoveryWrappedDekCiphertext = created.recoveryWrappedDek.ciphertext.b64(),
            cryptoVersion = PasswordVaultCreate.CryptoVersion._1,
        )
        apiCall { vaultApi.createPasswordVault(body) }
        registerDevice()
        store.writeVaultCrypto(CachedVaultCrypto(vaultId.toString(), created.salt.b64(),
            created.kdfParameters.memoryKiB, created.kdfParameters.iterations, created.kdfParameters.parallelism,
            created.wrappedDek.nonce.b64(), created.wrappedDek.ciphertext.b64(),
            created.recoveryWrappedDek.nonce.b64(), created.recoveryWrappedDek.ciphertext.b64()))
        store.writeVault(LocalVaultFile(vaultId.toString()))
        session = VaultSession(vaultId, created.dek)
        return VaultSetup(VaultCrypto.encodeRecoveryKey(created.recoverySecret))
    }

    suspend fun unlock(masterPassword: CharArray): Boolean = mutex.withLock {
        val metadata = try {
            apiCall { vaultApi.getPasswordVault() }.also { cacheCrypto(it.vaultId.toString(), it.kdfSalt, it.kdfParameters,
                it.wrappedDekNonce, it.wrappedDekCiphertext, it.recoveryWrappedDekNonce, it.recoveryWrappedDekCiphertext) }
        } catch (e: ApiError.Http) {
            if (e.status == 404) return false else throw e
        } catch (e: ApiError.Network) {
            null // offline: use the cached crypto metadata below
        }
        val cached = store.readVaultCrypto()
        if (metadata == null && cached == null) throw ApiError.Network(java.io.IOException("vault metadata unavailable offline"))
        val vaultId = metadata?.vaultId ?: UUID.fromString(cached!!.vaultId)
        val salt = (metadata?.kdfSalt ?: cached!!.kdfSalt).unb64()
        val params = metadata?.kdfParameters?.toLocal()
            ?: VaultCrypto.KdfParameters(cached!!.memoryKiB, cached.iterations, cached.parallelism)
        val wrapped = VaultCrypto.SealedBytes(
            (metadata?.wrappedDekNonce ?: cached!!.wrappedDekNonce).unb64(),
            (metadata?.wrappedDekCiphertext ?: cached!!.wrappedDekCiphertext).unb64())
        val dek = withContext(Dispatchers.Default) { VaultCrypto.unwrapDek(masterPassword, salt, params, wrapped) }
        session = VaultSession(vaultId, dek)
        try {
            registerDevice()
            synchroniseInternal()
        } catch (e: ApiError.Network) {
            // Offline unlock is legitimate: the encrypted local snapshot remains readable and sync retries later.
        }
        return true
    }

    suspend fun recover(recoveryKey: String, newMasterPassword: CharArray): Boolean = mutex.withLock {
        val metadata = try { apiCall { vaultApi.getPasswordVault() } } catch (e: ApiError.Http) {
            if (e.status == 404) return false else throw e
        }
        val secret = VaultCrypto.decodeRecoveryKey(recoveryKey)
        val (dek, rewrapped) = withContext(Dispatchers.Default) {
            val d = VaultCrypto.unwrapDekWithRecovery(secret,
                VaultCrypto.SealedBytes(metadata.recoveryWrappedDekNonce.unb64(), metadata.recoveryWrappedDekCiphertext.unb64()))
            d to VaultCrypto.rewrapDek(d, newMasterPassword)
        }
        updateCrypto(metadata.revision, rewrapped)
        session = VaultSession(metadata.vaultId, rewrapped.dek)
        try {
            registerDevice()
            synchroniseInternal()
        } catch (e: ApiError.Network) {
        }
        return true
    }

    suspend fun changeMasterPassword(oldPassword: CharArray, newPassword: CharArray): String = mutex.withLock {
        val metadata = apiCall { vaultApi.getPasswordVault() }
        val (dek, rewrapped) = withContext(Dispatchers.Default) {
            val d = VaultCrypto.unwrapDek(oldPassword, metadata.kdfSalt.unb64(), metadata.kdfParameters.toLocal(),
                VaultCrypto.SealedBytes(metadata.wrappedDekNonce.unb64(), metadata.wrappedDekCiphertext.unb64()))
            d to VaultCrypto.rewrapDek(d, newPassword)
        }
        updateCrypto(metadata.revision, rewrapped)
        session?.replaceDek(rewrapped.dek)
        return VaultCrypto.encodeRecoveryKey(rewrapped.recoverySecret)
    }

    private fun cacheCrypto(vaultId: String, salt: String, params: PasswordKdfParameters, nonce: String, cipher: String, rNonce: String, rCipher: String) {
        store.writeVaultCrypto(CachedVaultCrypto(vaultId, salt, params.memoryKiB, params.iterations, params.parallelism, nonce, cipher, rNonce, rCipher))
    }

    private suspend fun updateCrypto(expectedRevision: Long, wrapped: VaultCrypto.VaultSecrets) {
        apiCall {
            vaultApi.updatePasswordVaultCrypto(PasswordVaultCryptoUpdate(
                kdfAlgorithm = PasswordVaultCryptoUpdate.KdfAlgorithm.ARGON2ID,
                kdfVersion = PasswordVaultCryptoUpdate.KdfVersion._1,
                kdfSalt = wrapped.salt.b64(),
                kdfParameters = wrapped.kdfParameters.toApi(),
                wrappedDekNonce = wrapped.wrappedDek.nonce.b64(),
                wrappedDekCiphertext = wrapped.wrappedDek.ciphertext.b64(),
                recoveryWrappedDekNonce = wrapped.recoveryWrappedDek.nonce.b64(),
                recoveryWrappedDekCiphertext = wrapped.recoveryWrappedDek.ciphertext.b64(),
                cryptoVersion = PasswordVaultCryptoUpdate.CryptoVersion._1,
                expectedRevision = expectedRevision,
            ))
        }
        val active = session ?: return
        cacheCrypto(active.vaultId.toString(), wrapped.salt.b64(), wrapped.kdfParameters.toApi(),
            wrapped.wrappedDek.nonce.b64(), wrapped.wrappedDek.ciphertext.b64(),
            wrapped.recoveryWrappedDek.nonce.b64(), wrapped.recoveryWrappedDek.ciphertext.b64())
    }

    /** Enables optional biometric unlock by wrapping the current DEK with this device's biometric-bound Keystore key. */
    fun enableBiometricUnlock(cipher: javax.crypto.Cipher) {
        val active = session ?: throw VaultSession.VaultLockedException()
        // VaultSession intentionally does not expose the DEK; encryption is performed through a callback so the plaintext key
        // remains confined to the session implementation.
        val sealed = active.withDek { VaultKeystore.encryptWithAuthenticatedCipher(cipher, it) }
        store.writeBiometricWrappedDek(active.vaultId.toString(), sealed.nonce.b64(), sealed.ciphertext.b64())
    }

    fun canUseBiometricUnlock(): Boolean =
        store.readBiometricWrappedDek()?.let { it.entryId.isNotBlank() && VaultKeystore.keyExists() } == true

    fun biometricDecryptCipher(): javax.crypto.Cipher? {
        val wrapped = store.readBiometricWrappedDek() ?: return null
        return runCatching { VaultKeystore.decryptCipher(wrapped.nonce.unb64()) }.getOrNull()
    }

    suspend fun unlockWithBiometricCipher(cipher: javax.crypto.Cipher): Boolean = mutex.withLock {
        val wrapped = store.readBiometricWrappedDek() ?: return false
        val dek = VaultKeystore.decryptWithAuthenticatedCipher(cipher, VaultCrypto.SealedBytes(wrapped.nonce.unb64(), wrapped.ciphertext.unb64()))
        session = VaultSession(UUID.fromString(wrapped.entryId), dek)
        try {
            synchroniseInternal()
        } catch (e: ApiError.Network) {
        }
        return true
    }

    fun disableBiometricUnlock() {
        store.clearBiometricWrappedDek()
    }

    suspend fun entries(): List<EntryView> {
        val active = session ?: throw VaultSession.VaultLockedException()
        val local = store.readVault() ?: return emptyList()
        return local.entries.filter { !it.deleted }.mapNotNull { row ->
            runCatching {
                active.decryptPayload(UUID.fromString(row.entryId), VaultCrypto.SealedBytes(row.nonce.unb64(), row.ciphertext.unb64()))
                    .let { EntryView(UUID.fromString(row.entryId), it, row.revision) }
            }.getOrNull()
        }.sortedByDescending { it.payload.updatedAt }
    }

    suspend fun saveEntry(payload: VaultEntryPayload, existingId: UUID? = null): UUID = mutex.withLock {
        val active = session ?: throw VaultSession.VaultLockedException()
        val id = existingId ?: UUID.randomUUID()
        val now = System.currentTimeMillis()
        val local = requireLocal()
        val old = local.entries.firstOrNull { it.entryId == id.toString() }
        val sealed = active.encryptPayload(id, payload.copy(updatedAt = now, createdAt = old?.createdAt ?: payload.createdAt))
        val encrypted = EncryptedVaultEntry(id.toString(), sealed.nonce.b64(), sealed.ciphertext.b64(), 1,
            old?.revision ?: 0, false, old?.createdAt ?: now, now)
        val merged = upsert(local, encrypted)
        store.writeVault(merged.copy(pendingUploads = merged.pendingUploads.filter { it.entryId != encrypted.entryId } + encrypted))
        try {
            uploadPending()
        } catch (e: ApiError.Network) {
            // The encrypted row is queued locally; the next synchronise uploads it. Offline edits remain available.
        }
        return id
    }

    suspend fun deleteEntry(id: UUID) = mutex.withLock {
        val local = requireLocal()
        val old = local.entries.firstOrNull { it.entryId == id.toString() } ?: return@withLock
        val tombstone = old.copy(nonce = "", ciphertext = "", deleted = true, updatedAt = System.currentTimeMillis())
        val merged = upsert(local, tombstone)
        store.writeVault(merged.copy(pendingUploads = merged.pendingUploads.filter { it.entryId != tombstone.entryId } + tombstone))
        try { uploadPending() } catch (_: ApiError.Network) { }
    }

    suspend fun synchronise() = mutex.withLock { synchroniseInternal() }

    private suspend fun synchroniseInternal() {
        registerDevice()
        uploadPending()
        var local = requireLocal()
        var since = local.vaultRevision
        var hasMore: Boolean
        do {
            val page = apiCall { vaultApi.getPasswordVaultChanges(deviceId(), since, 200) }
            for (change in page.propertyEntries) {
                val row = EncryptedVaultEntry(change.entryId.toString(), change.nonce.orEmpty(), change.ciphertext.orEmpty(),
                    change.cryptoVersion, change.revision, change.deleted,
                    change.createdAt.toInstant().toEpochMilli(), change.updatedAt.toInstant().toEpochMilli())
                local = upsert(local, row)
            }
            since = page.propertyEntries.maxOfOrNull { it.revision } ?: since
            local = local.copy(vaultRevision = maxOf(local.vaultRevision, since))
            store.writeVault(local)
            hasMore = page.hasMore
            local = local.copy(vaultRevision = maxOf(local.vaultRevision, page.vaultRevision))
        } while (hasMore)
        store.writeVault(local)
    }

    private suspend fun uploadPending() {
        var local = requireLocal()
        while (local.pendingUploads.isNotEmpty()) {
            val batch = local.pendingUploads.take(50).map { row ->
                PasswordVaultEntryMutation(UUID.fromString(row.entryId), row.revision,
                    row.nonce.ifEmpty { null }, row.ciphertext.ifEmpty { null },
                    if (row.deleted) null else row.cryptoVersion, row.deleted)
            }
            val result = apiCall { vaultApi.mutatePasswordVaultEntries(PasswordVaultEntryBatch(deviceId(), batch)) }
            val uploaded = batch.map { it.entryId.toString() }.toSet()
            local = store.readVault() ?: local
            val updatedRows = local.entries.map { row ->
                val applied = result.results.firstOrNull { it.entryId.toString() == row.entryId }
                if (applied != null) row.copy(revision = applied.revision) else row
            }
            local = local.copy(entries = updatedRows, vaultRevision = maxOf(local.vaultRevision, result.vaultRevision),
                pendingUploads = local.pendingUploads.filter { it.entryId !in uploaded })
            store.writeVault(local)
        }
    }

    suspend fun catalogue(query: String? = null, category: String? = null, forceRefresh: Boolean = false): List<CachedWebsite> {
        val cached = store.readCatalogue()
        try {
            val version = apiCall { catalogueApi.getPasswordManagerWebsiteCatalogVersion() }
            if (!forceRefresh && cached != null && cached.catalogVersion == version.catalogVersion && query == null && category == null) {
                return cached.websites
            }
            val all = ArrayList<PasswordWebsite>()
            var cursor: String? = null
            do {
                val page = apiCall { catalogueApi.listPasswordManagerWebsites(query, category, cursor, 100) }
                all += page.websites
                cursor = page.nextCursor
            } while (cursor != null)
            val mapped = all.map(::cache)
            if (query == null && category == null) {
                store.writeCatalogue(CachedCatalogue(catalogVersion = version.catalogVersion, websites = mapped, cachedAt = System.currentTimeMillis()))
            }
            return mapped
        } catch (e: ApiError.Network) {
            if (cached != null) {
                return cached.websites.filter {
                    (query.isNullOrBlank() || it.name.contains(query, true) || it.domains.any { d -> d.contains(query, true) }) &&
                        (category == null || it.category == category)
                }
            }
            throw e
        }
    }

    suspend fun exportEncrypted() = apiCall { vaultApi.exportPasswordVault() }
    suspend fun devices() = apiCall { vaultApi.listPasswordVaultDevices() }.devices
    suspend fun revokeDevice(id: UUID) = apiCall { vaultApi.revokePasswordVaultDevice(id) }
    suspend fun deleteVault() {
        apiCall { vaultApi.deletePasswordVault() }
        lock(); session = null; store.clearVault()
    }

    fun generatePassword(options: PasswordGenerator.Options = PasswordGenerator.Options()) = PasswordGenerator.generate(options)

    private suspend fun registerDevice() {
        apiCall { vaultApi.registerPasswordVaultDevice(PasswordVaultDeviceRegister(deviceId(), deviceName, PasswordVaultDeviceRegister.Platform.ANDROID)) }
    }

    private fun requireLocal() = store.readVault() ?: throw VaultSession.VaultLockedException()

    private fun upsert(local: LocalVaultFile, row: EncryptedVaultEntry): LocalVaultFile {
        val rest = local.entries.filter { it.entryId != row.entryId }
        return local.copy(entries = rest + row)
    }

    private fun deviceId(): UUID {
        deviceIdFile.parentFile?.mkdirs()
        if (!deviceIdFile.isFile) deviceIdFile.writeText(UUID.randomUUID().toString())
        return UUID.fromString(deviceIdFile.readText().trim())
    }

    private fun cache(w: PasswordWebsite) = CachedWebsite(w.id.toString(), w.slug, w.name, w.canonicalUrl.toString(), w.domains,
        w.category.value, w.iconUrl?.toString(), w.androidPackageNames, w.signingCertificates, w.description, w.isVerified, w.sortOrder)

    private fun ByteArray.b64() = toByteString().base64()
    private fun String.unb64() = decodeBase64()?.toByteArray() ?: throw IllegalArgumentException("invalid base64")
    private fun VaultCrypto.KdfParameters.toApi() = PasswordKdfParameters(memoryKiB, iterations, parallelism)
    private fun PasswordKdfParameters.toLocal() = VaultCrypto.KdfParameters(memoryKiB, iterations, parallelism)
}
