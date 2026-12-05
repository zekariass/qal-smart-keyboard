package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyPermanentlyInvalidatedException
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
import com.qalsmartkeyboard.api.generated.models.PasswordVaultMetadata
import com.qalsmartkeyboard.api.generated.models.PasswordWebsite
import com.qalsmartkeyboard.data.passwordvault.CachedCatalogue
import com.qalsmartkeyboard.data.passwordvault.CachedVaultCrypto
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.EncryptedVaultEntry
import com.qalsmartkeyboard.data.passwordvault.LocalVaultFile
import com.qalsmartkeyboard.data.passwordvault.LocalVaultStore
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.VaultKeystore
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.io.File
import java.util.Arrays
import java.util.UUID

/**
 * Production vault repository: zero-knowledge encryption locally, opaque ciphertext synchronisation through the
 * generated API, offline encrypted reads and a pending-upload queue. No plaintext credential is passed to an API model.
 *
 * Local state is bound to one vault and one account: [accountId] returns the signed-in account (the access-token
 * subject), and the local snapshot, the crypto cache and the biometric wrap are only used for the account and vault they
 * were written for. The unlocked session ends when the account signs out or changes ([onAccountChanged]) and when the
 * auto-lock timeout passes while no activity of the app is visible ([onBackground]), even though the keyboard keeps the
 * process alive.
 */
class PasswordVaultRepository(
    context: Context,
    private val vaultApi: PasswordVaultApi,
    private val catalogueApi: PasswordWebsiteCatalogApi,
    private val deviceName: String,
    private val accountId: () -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val store = LocalVaultStore(context)
    private val prefs = context.getSharedPreferences("password-vault-settings", Context.MODE_PRIVATE)
    private val deviceIdFile = File(context.noBackupFilesDir, "password-vault/device.id")
    private val mutex = Mutex()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoLockTask = Runnable { enforceAutoLock() }

    @Volatile
    private var session: VaultSession? = null

    /** The account that unlocked [session]. */
    @Volatile
    private var sessionOwner: String? = null

    /** When the app last left the foreground (no visible activity); 0 while an activity is visible. */
    @Volatile
    private var backgroundedAt = 0L

    private val unlockedState = MutableStateFlow(false)

    /** True while the vault is unlocked. Turns false on every lock (manual, auto-lock, sign-out) so the UI can drop
     *  decrypted entries; auto-lock deadlines that passed are applied lazily by [isUnlocked]. */
    val unlocked: StateFlow<Boolean> = unlockedState.asStateFlow()

    data class VaultSetup(val recoveryKey: String)
    data class EntryView(val id: UUID, val payload: VaultEntryPayload, val revision: Long)

    /** The server sent KDF parameters outside the client's safe bounds; the vault is not opened with them. */
    class UnsupportedVaultParametersException : IllegalStateException("vault KDF parameters are outside the supported bounds")

    /** Auto-lock timeout in seconds: 0 = lock immediately when the app leaves the foreground. Default 60s. */
    var autoLockSeconds: Int
        get() = prefs.getInt("autoLockSeconds", 60)
        set(value) = prefs.edit().putInt("autoLockSeconds", value.coerceIn(0, 3600)).apply()

    /** Once the post-unlock autofill-enablement prompt has been shown it is never auto-shown again —
     *  the security-settings row remains the visible path to enable it later. */
    var autofillPromptShown: Boolean
        get() = prefs.getBoolean("autofillPromptShown", false)
        set(value) = prefs.edit().putBoolean("autofillPromptShown", value).apply()

    // ------------------------------------------------------------------------------------------ lock lifecycle

    /**
     * Called when no activity of the app is visible any more (the keyboard and autofill services may keep the process
     * running for hours). Immediate mode locks at once; timed modes start the deadline, which a main-thread timer and
     * every [isUnlocked]/[entries] call enforce.
     */
    fun onBackground() {
        if (backgroundedAt == 0L) backgroundedAt = clock()
        mainHandler.removeCallbacks(autoLockTask)
        val timeout = autoLockSeconds
        if (timeout == 0) lock() else mainHandler.postDelayed(autoLockTask, timeout * 1000L)
    }

    /** Called when an activity of the app becomes visible: enforces a deadline that passed, then disarms it. */
    fun onForeground() {
        enforceAutoLock()
        backgroundedAt = 0L
        mainHandler.removeCallbacks(autoLockTask)
    }

    private fun enforceAutoLock() {
        val since = backgroundedAt
        if (since > 0L && session != null && clock() - since >= autoLockSeconds * 1000L) lock()
    }

    fun hasLocalVault(): Boolean = store.readVault()?.let { ownedBy(it.ownerAccountId, accountId()) } == true

    fun isUnlocked(): Boolean {
        enforceAutoLock()
        return session?.isUnlocked == true
    }

    fun lock() {
        session?.lock()
        unlockedState.value = false
    }

    private fun open(vaultId: UUID, dek: ByteArray) {
        session?.lock()
        session = VaultSession(vaultId, dek)
        sessionOwner = accountId()
        // An unlock while no activity is visible (none today) restarts the timeout instead of inheriting an old one.
        if (backgroundedAt > 0L) backgroundedAt = clock()
        unlockedState.value = true
    }

    private fun activeSession(): VaultSession {
        enforceAutoLock()
        return session?.takeIf { it.isUnlocked } ?: throw VaultSession.VaultLockedException()
    }

    /**
     * The signed-in account ended or changed (sign-out, expired session, account deletion, account switch). Locks at once
     * when the session belongs to another account (or none), then forgets that account's biometric wrap and, unless it
     * still holds unsynchronised edits, its local ciphertext. Safe to call from any thread; the file work runs in the
     * background under the repository lock. Returns that background job.
     */
    fun onAccountChanged(): Job {
        val owner = accountId()
        if (session != null && (owner == null || owner != sessionOwner)) {
            lock()
            session = null
            sessionOwner = null
        }
        return background.launch { mutex.withLock { forgetOtherAccountState(owner) } }
    }

    private fun forgetOtherAccountState(owner: String?) {
        val local = store.readVault()
        val localOwner = local?.ownerAccountId
        if (owner != null && (localOwner == null || localOwner == owner)) return
        // The biometric wrap opens a vault without the master password: it never survives its account.
        store.clearBiometricWrappedDek()
        // Ciphertext with queued offline edits is kept (owner-tagged, unusable by another account) so the owner's next
        // unlock can still upload it; everything else is dropped.
        if (local == null || local.pendingUploads.isEmpty()) store.clearVault()
    }

    // ------------------------------------------------------------------------------------------ create / unlock

    suspend fun createVault(masterPassword: CharArray): VaultSetup = mutex.withLock {
        val owner = accountId()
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
        // A new vault never inherits another vault's rows, queue, crypto cache or biometric wrap.
        store.clearVault()
        store.writeVaultCrypto(CachedVaultCrypto(vaultId.toString(), created.salt.b64(),
            created.kdfParameters.memoryKiB, created.kdfParameters.iterations, created.kdfParameters.parallelism,
            created.wrappedDek.nonce.b64(), created.wrappedDek.ciphertext.b64(),
            created.recoveryWrappedDek.nonce.b64(), created.recoveryWrappedDek.ciphertext.b64(), owner))
        store.writeVault(LocalVaultFile(vaultId.toString(), ownerAccountId = owner))
        open(vaultId, created.dek)
        try {
            registerDevice(allowReEnrol = true)
        } catch (e: ApiError) {
            // The vault exists and is open; registration is retried by the next synchronisation.
        }
        return VaultSetup(VaultCrypto.encodeRecoveryKey(created.recoverySecret))
    }

    suspend fun unlock(masterPassword: CharArray): Boolean = mutex.withLock {
        val owner = accountId()
        val metadata = try {
            apiCall { vaultApi.getPasswordVault() }
        } catch (e: ApiError.Http) {
            if (e.status == 404) return false else throw e
        } catch (e: ApiError) {
            if (!e.isOffline()) throw e
            null // offline: use the cached crypto metadata below
        }
        val local = store.readVault()
        val cached = store.readVaultCrypto()?.takeIf {
            ownedBy(it.ownerAccountId, owner) && (local == null || local.vaultId == it.vaultId)
        }
        if (metadata == null && cached == null) throw ApiError.Network(java.io.IOException("vault metadata unavailable offline"))
        val vaultId = metadata?.vaultId ?: UUID.fromString(cached!!.vaultId)
        val salt = (metadata?.kdfSalt ?: cached!!.kdfSalt).unb64()
        val params = metadata?.kdfParameters?.toLocal()
            ?: VaultCrypto.KdfParameters(cached!!.memoryKiB, cached.iterations, cached.parallelism)
        if (!params.isWithinClientBounds()) throw UnsupportedVaultParametersException()
        val wrapped = VaultCrypto.SealedBytes(
            (metadata?.wrappedDekNonce ?: cached!!.wrappedDekNonce).unb64(),
            (metadata?.wrappedDekCiphertext ?: cached!!.wrappedDekCiphertext).unb64())
        val dek = withContext(Dispatchers.Default) { VaultCrypto.unwrapDek(masterPassword, salt, params, wrapped) }
        // The server metadata replaces the known-good cache only once the password has proven it (A1-18).
        if (metadata != null) cacheCrypto(metadata, owner)
        adoptLocalVault(vaultId, owner)
        open(vaultId, dek)
        synchroniseAfterUnlock(allowReEnrol = true)
        return true
    }

    /**
     * Opens the vault with the recovery key and sets a new master password. Only the master-password wrap changes: the
     * recovery wrap on the server stays as it is, so the recovery key the user keeps continues to work.
     */
    suspend fun recover(recoveryKey: String, newMasterPassword: CharArray): Boolean = mutex.withLock {
        val owner = accountId()
        val metadata = try { apiCall { vaultApi.getPasswordVault() } } catch (e: ApiError.Http) {
            if (e.status == 404) return false else throw e
        }
        val secret = VaultCrypto.decodeRecoveryKey(recoveryKey)
        val (dek, master) = withContext(Dispatchers.Default) {
            val d = VaultCrypto.unwrapDekWithRecovery(secret,
                VaultCrypto.SealedBytes(metadata.recoveryWrappedDekNonce.unb64(), metadata.recoveryWrappedDekCiphertext.unb64()))
            Arrays.fill(secret, 0)
            d to VaultCrypto.rewrapDekMasterOnly(d, newMasterPassword)
        }
        updateCrypto(metadata.revision, master.salt, master.kdfParameters, master.wrappedDek,
            metadata.recoveryWrappedDekNonce, metadata.recoveryWrappedDekCiphertext, metadata.vaultId, owner)
        adoptLocalVault(metadata.vaultId, owner)
        open(metadata.vaultId, dek)
        synchroniseAfterUnlock(allowReEnrol = true)
        return true
    }

    /** Re-wraps the DEK under [newPassword] and issues a new recovery key; the previous recovery key stops working. */
    suspend fun changeMasterPassword(oldPassword: CharArray, newPassword: CharArray): String = mutex.withLock {
        val active = activeSession()
        val metadata = apiCall { vaultApi.getPasswordVault() }
        val params = metadata.kdfParameters.toLocal()
        if (!params.isWithinClientBounds()) throw UnsupportedVaultParametersException()
        val rewrapped = withContext(Dispatchers.Default) {
            val d = VaultCrypto.unwrapDek(oldPassword, metadata.kdfSalt.unb64(), params,
                VaultCrypto.SealedBytes(metadata.wrappedDekNonce.unb64(), metadata.wrappedDekCiphertext.unb64()))
            try { VaultCrypto.rewrapDek(d, newPassword) } finally { Arrays.fill(d, 0) }
        }
        updateCrypto(metadata.revision, rewrapped.salt, rewrapped.kdfParameters, rewrapped.wrappedDek,
            rewrapped.recoveryWrappedDek.nonce.b64(), rewrapped.recoveryWrappedDek.ciphertext.b64(), active.vaultId, accountId())
        Arrays.fill(rewrapped.dek, 0)
        return VaultCrypto.encodeRecoveryKey(rewrapped.recoverySecret)
    }

    private fun cacheCrypto(m: PasswordVaultMetadata, owner: String?) {
        store.writeVaultCrypto(CachedVaultCrypto(m.vaultId.toString(), m.kdfSalt, m.kdfParameters.memoryKiB,
            m.kdfParameters.iterations, m.kdfParameters.parallelism, m.wrappedDekNonce, m.wrappedDekCiphertext,
            m.recoveryWrappedDekNonce, m.recoveryWrappedDekCiphertext, owner))
    }

    private suspend fun updateCrypto(
        expectedRevision: Long,
        salt: ByteArray,
        params: VaultCrypto.KdfParameters,
        wrappedDek: VaultCrypto.SealedBytes,
        recoveryNonce: String,
        recoveryCiphertext: String,
        vaultId: UUID,
        owner: String?,
    ) {
        apiCall {
            vaultApi.updatePasswordVaultCrypto(PasswordVaultCryptoUpdate(
                kdfAlgorithm = PasswordVaultCryptoUpdate.KdfAlgorithm.ARGON2ID,
                kdfVersion = PasswordVaultCryptoUpdate.KdfVersion._1,
                kdfSalt = salt.b64(),
                kdfParameters = params.toApi(),
                wrappedDekNonce = wrappedDek.nonce.b64(),
                wrappedDekCiphertext = wrappedDek.ciphertext.b64(),
                recoveryWrappedDekNonce = recoveryNonce,
                recoveryWrappedDekCiphertext = recoveryCiphertext,
                cryptoVersion = PasswordVaultCryptoUpdate.CryptoVersion._1,
                expectedRevision = expectedRevision,
            ))
        }
        store.writeVaultCrypto(CachedVaultCrypto(vaultId.toString(), salt.b64(), params.memoryKiB, params.iterations,
            params.parallelism, wrappedDek.nonce.b64(), wrappedDek.ciphertext.b64(), recoveryNonce, recoveryCiphertext, owner))
    }

    /**
     * Makes the local snapshot the one of [vaultId] for [owner]. A first unlock on a new device or after a reinstall has
     * no snapshot yet; a snapshot of another vault or account (its rows, cursor and queue) must never be synchronised
     * into this vault, so it is replaced.
     */
    private fun adoptLocalVault(vaultId: UUID, owner: String?) {
        val id = vaultId.toString()
        val local = store.readVault()
        when {
            local == null -> store.writeVault(LocalVaultFile(id, ownerAccountId = owner))
            local.vaultId != id || !ownedBy(local.ownerAccountId, owner) -> {
                store.writeVault(LocalVaultFile(id, ownerAccountId = owner))
                if (store.readBiometricWrappedDek()?.entryId != id) store.clearBiometricWrappedDek()
            }
            local.ownerAccountId == null && owner != null -> store.writeVault(local.copy(ownerAccountId = owner))
        }
    }

    /** The vault is open locally; a synchronisation failure (offline, conflict, revoked device) must not fail the unlock. */
    private suspend fun synchroniseAfterUnlock(allowReEnrol: Boolean) {
        try {
            synchroniseInternal(allowReEnrol)
        } catch (e: ApiError) {
            // The encrypted local snapshot remains readable; the next synchronisation retries.
        }
    }

    // ------------------------------------------------------------------------------------------ biometric unlock

    /** Enables optional biometric unlock by wrapping the current DEK with this device's biometric-bound Keystore key. */
    fun enableBiometricUnlock(cipher: javax.crypto.Cipher) {
        val active = activeSession()
        // VaultSession intentionally does not expose the DEK; encryption is performed through a callback so the plaintext key
        // remains confined to the session implementation.
        val sealed = active.withDek { VaultKeystore.encryptWithAuthenticatedCipher(cipher, it) }
        store.writeBiometricWrappedDek(active.vaultId.toString(), sealed.nonce.b64(), sealed.ciphertext.b64())
    }

    /**
     * The encryption cipher to enrol biometric unlock with, or null when this device cannot hold an
     * authentication-bound key (no secure lock screen, no enrolled biometric, Keystore unavailable).
     */
    fun biometricEncryptCipher(): javax.crypto.Cipher? =
        try {
            VaultKeystore.encryptCipher()
        } catch (e: java.security.GeneralSecurityException) {
            null
        } catch (e: IllegalStateException) {
            null
        } catch (e: java.security.ProviderException) {
            null
        }

    fun canUseBiometricUnlock(): Boolean {
        val wrapped = store.readBiometricWrappedDek() ?: return false
        val local = store.readVault() ?: return false
        return wrapped.entryId.isNotBlank() && wrapped.entryId == local.vaultId &&
            ownedBy(local.ownerAccountId, accountId()) && runCatching { VaultKeystore.keyExists() }.getOrDefault(false)
    }

    /** The decryption cipher for the biometric prompt, or null. An invalidated key (biometric enrolment changed) can
     *  never open the wrapped DEK again: the wrap and the key are discarded so biometric unlock is no longer offered. */
    fun biometricDecryptCipher(): javax.crypto.Cipher? {
        val wrapped = store.readBiometricWrappedDek() ?: return null
        return try {
            VaultKeystore.decryptCipher(wrapped.nonce.unb64())
        } catch (e: KeyPermanentlyInvalidatedException) {
            store.clearBiometricWrappedDek()
            runCatching { VaultKeystore.deleteKey() }
            null
        } catch (e: Exception) {
            null
        }
    }

    suspend fun unlockWithBiometricCipher(cipher: javax.crypto.Cipher): Boolean = mutex.withLock {
        val wrapped = store.readBiometricWrappedDek() ?: return false
        val local = store.readVault()
        if (local == null || local.vaultId != wrapped.entryId || !ownedBy(local.ownerAccountId, accountId())) {
            store.clearBiometricWrappedDek()
            return false
        }
        // When the server is reachable, the vault must still be the one the wrap belongs to (not deleted or recreated
        // on another device): a session with a stale DEK would encrypt new entries no other device can read.
        val serverVaultId = try {
            apiCall { vaultApi.getPasswordVault() }.vaultId.toString()
        } catch (e: ApiError.Http) {
            if (e.status == 404) {
                store.clearBiometricWrappedDek()
                return false
            }
            null
        } catch (e: ApiError) {
            null
        }
        if (serverVaultId != null && serverVaultId != wrapped.entryId) {
            store.clearBiometricWrappedDek()
            return false
        }
        val dek = VaultKeystore.decryptWithAuthenticatedCipher(cipher, VaultCrypto.SealedBytes(wrapped.nonce.unb64(), wrapped.ciphertext.unb64()))
        open(UUID.fromString(wrapped.entryId), dek)
        synchroniseAfterUnlock(allowReEnrol = false)
        return true
    }

    fun disableBiometricUnlock() {
        store.clearBiometricWrappedDek()
    }

    // ------------------------------------------------------------------------------------------ entries and sync

    /**
     * Decrypted entries of the open vault. Reads the snapshot without the repository lock (the autofill service calls
     * this): files are replaced atomically, so a concurrent synchronisation never exposes a partial or empty vault.
     */
    suspend fun entries(): List<EntryView> {
        val active = activeSession()
        val local = store.readVault()?.takeIf { it.vaultId == active.vaultId.toString() } ?: return emptyList()
        return local.entries.filter { !it.deleted }.mapNotNull { row ->
            runCatching {
                active.decryptPayload(UUID.fromString(row.entryId), VaultCrypto.SealedBytes(row.nonce.unb64(), row.ciphertext.unb64()))
                    .let { EntryView(UUID.fromString(row.entryId), it, row.revision) }
            }.getOrNull()
        }.sortedByDescending { it.payload.updatedAt }
    }

    suspend fun saveEntry(payload: VaultEntryPayload, existingId: UUID? = null): UUID = mutex.withLock {
        val active = activeSession()
        val id = existingId ?: UUID.randomUUID()
        val now = clock()
        val local = requireLocal(active)
        val old = local.entries.firstOrNull { it.entryId == id.toString() }
        val sealed = active.encryptPayload(id, payload.copy(updatedAt = now, createdAt = old?.createdAt ?: payload.createdAt))
        val encrypted = EncryptedVaultEntry(id.toString(), sealed.nonce.b64(), sealed.ciphertext.b64(), 1,
            old?.revision ?: 0, false, old?.createdAt ?: now, now)
        val merged = upsert(local, encrypted)
        store.writeVault(merged.copy(pendingUploads = merged.pendingUploads.filter { it.entryId != encrypted.entryId } + encrypted))
        try {
            uploadPendingResolvingConflicts(active)
        } catch (e: ApiError) {
            // The encrypted row is queued locally; the next synchronise uploads it. Offline edits remain available.
        }
        return id
    }

    suspend fun deleteEntry(id: UUID) = mutex.withLock {
        val active = activeSession()
        val local = requireLocal(active)
        val old = local.entries.firstOrNull { it.entryId == id.toString() } ?: return@withLock
        val tombstone = old.copy(nonce = "", ciphertext = "", deleted = true, updatedAt = clock())
        val merged = upsert(local, tombstone)
        store.writeVault(merged.copy(pendingUploads = merged.pendingUploads.filter { it.entryId != tombstone.entryId } + tombstone))
        try { uploadPendingResolvingConflicts(active) } catch (_: ApiError) { }
    }

    suspend fun synchronise() = mutex.withLock { synchroniseInternal(allowReEnrol = false) }

    private suspend fun synchroniseInternal(allowReEnrol: Boolean) {
        val active = activeSession()
        requireLocal(active)
        registerDevice(allowReEnrol)
        uploadPendingResolvingConflicts(active)
        pullChanges(active)
    }

    /**
     * Uploads the queue. A revision conflict (another device changed an entry this device edited offline) rejects the
     * whole batch: the other device's changes are pulled, each conflicting local edit is kept as a separate copy (a stale
     * local delete yields to the newer edit), and the queue is uploaded once more. Nothing is silently overwritten.
     */
    private suspend fun uploadPendingResolvingConflicts(active: VaultSession) {
        try {
            uploadPending(active)
        } catch (e: ApiError.Http) {
            if (e.status != 409) throw e
            pullChanges(active)
            resolveConflicts(active)
            uploadPending(active)
        }
    }

    /** Applies the change feed. Only revisions actually received move the cursor ([LocalVaultFile.vaultRevision]). */
    private suspend fun pullChanges(active: VaultSession) {
        var local = requireLocal(active)
        var hasMore: Boolean
        do {
            val since = local.vaultRevision
            val page = apiCall { vaultApi.getPasswordVaultChanges(deviceId(), since, 200) }
            for (change in page.propertyEntries) {
                val row = EncryptedVaultEntry(change.entryId.toString(), change.nonce.orEmpty(), change.ciphertext.orEmpty(),
                    change.cryptoVersion, change.revision, change.deleted,
                    change.createdAt.toInstant().toEpochMilli(), change.updatedAt.toInstant().toEpochMilli())
                local = upsertRemote(local, row)
            }
            val seen = page.propertyEntries.maxOfOrNull { it.revision } ?: since
            local = local.copy(vaultRevision = maxOf(local.vaultRevision, seen))
            store.writeVault(local)
            hasMore = page.hasMore && page.propertyEntries.isNotEmpty()
        } while (hasMore)
    }

    /** A server row replaces the local one, except where a queued local edit was made on exactly that revision: the
     *  edit is newer and stays visible until it is uploaded. */
    private fun upsertRemote(local: LocalVaultFile, row: EncryptedVaultEntry): LocalVaultFile {
        val pending = local.pendingUploads.firstOrNull { it.entryId == row.entryId }
        if (pending != null && pending.revision == row.revision) return local
        return upsert(local, row)
    }

    private fun resolveConflicts(active: VaultSession) {
        var local = requireLocal(active)
        val server = local.entries.associateBy { it.entryId }
        val now = clock()
        for (p in local.pendingUploads) {
            val current = server[p.entryId] ?: continue
            if (current.revision == p.revision) continue
            local = local.copy(pendingUploads = local.pendingUploads.filter { it.entryId != p.entryId })
            if (p.deleted) continue // the other device's newer change wins over a stale delete
            val payload = runCatching {
                active.decryptPayload(UUID.fromString(p.entryId), VaultCrypto.SealedBytes(p.nonce.unb64(), p.ciphertext.unb64()))
            }.getOrNull() ?: continue
            val copyId = UUID.randomUUID()
            val sealed = active.encryptPayload(copyId, payload.copy(updatedAt = now))
            val copy = EncryptedVaultEntry(copyId.toString(), sealed.nonce.b64(), sealed.ciphertext.b64(), 1, 0, false, now, now)
            local = upsert(local, copy).let { it.copy(pendingUploads = it.pendingUploads + copy) }
        }
        store.writeVault(local)
    }

    private suspend fun uploadPending(active: VaultSession) {
        var local = requireLocal(active)
        while (local.pendingUploads.isNotEmpty()) {
            val rows = local.pendingUploads.take(50)
            val batch = rows.map { row ->
                PasswordVaultEntryMutation(UUID.fromString(row.entryId), row.revision,
                    row.nonce.ifEmpty { null }, row.ciphertext.ifEmpty { null },
                    if (row.deleted) null else row.cryptoVersion, row.deleted)
            }
            val result = apiCall { vaultApi.mutatePasswordVaultEntries(PasswordVaultEntryBatch(deviceId(), batch)) }
            val applied = result.results.associateBy { it.entryId.toString() }
            val uploaded = rows.map { it.entryId }.toSet()
            var entries = local.entries
            for (row in rows) {
                val r = applied[row.entryId] ?: continue
                entries = entries.filter { it.entryId != row.entryId } + row.copy(revision = r.revision)
            }
            // The batch result's vault revision is NOT a change-feed cursor: it includes other devices' revisions that
            // this device has not downloaded yet. The cursor moves only in pullChanges.
            local = local.copy(entries = entries, pendingUploads = local.pendingUploads.filter { it.entryId !in uploaded })
            store.writeVault(local)
        }
    }

    // ------------------------------------------------------------------------------------------ catalogue, devices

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
                store.writeCatalogue(CachedCatalogue(catalogVersion = version.catalogVersion, websites = mapped, cachedAt = clock()))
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

    /** This installation's vault device id (the client-generated `deviceId`, not the server row id). */
    fun currentDeviceId(): UUID = deviceId()

    /** Revokes a device by its client-generated `deviceId` ([com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice.deviceId]). */
    suspend fun revokeDevice(deviceId: UUID) = apiCall { vaultApi.revokePasswordVaultDevice(deviceId) }

    suspend fun deleteVault() {
        apiCall { vaultApi.deletePasswordVault() }
        mutex.withLock {
            lock(); session = null; sessionOwner = null
            store.clearVault()
        }
    }

    fun generatePassword(options: PasswordGenerator.Options = PasswordGenerator.Options()) = PasswordGenerator.generate(options)

    /**
     * Registers this installation for synchronisation. The server refuses a revoked device (403); after an unlock that
     * proved the master password or recovery key ([allowReEnrol]) the installation enrols again under a new device id,
     * otherwise (biometric unlock, background sync) the refusal stands.
     */
    private suspend fun registerDevice(allowReEnrol: Boolean) {
        try {
            apiCall { vaultApi.registerPasswordVaultDevice(PasswordVaultDeviceRegister(deviceId(), deviceName, PasswordVaultDeviceRegister.Platform.ANDROID)) }
        } catch (e: ApiError.Http) {
            if (e.status != 403 || !allowReEnrol) throw e
            deviceIdFile.parentFile?.mkdirs()
            deviceIdFile.writeText(UUID.randomUUID().toString())
            apiCall { vaultApi.registerPasswordVaultDevice(PasswordVaultDeviceRegister(deviceId(), deviceName, PasswordVaultDeviceRegister.Platform.ANDROID)) }
        }
    }

    private fun requireLocal(active: VaultSession): LocalVaultFile {
        val id = active.vaultId.toString()
        return store.readVault()?.takeIf { it.vaultId == id }
            ?: LocalVaultFile(id, ownerAccountId = sessionOwner).also(store::writeVault)
    }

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

    private companion object {
        /** A file without an owner predates account binding; with no signed-in account there is nothing to compare. */
        fun ownedBy(fileOwner: String?, current: String?): Boolean = fileOwner == null || current == null || fileOwner == current

        fun ApiError.isOffline(): Boolean = this is ApiError.Network || this is ApiError.Timeout
    }
}
