package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyPermanentlyInvalidatedException
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.ProblemCodes
import com.qalsmartkeyboard.api.ProblemDetails
import com.qalsmartkeyboard.api.SignedOutReason
import com.qalsmartkeyboard.api.apiCall
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.api.generated.models.PasswordKdfParameters
import com.qalsmartkeyboard.api.generated.models.PasswordVaultCreate
import com.qalsmartkeyboard.api.generated.models.PasswordVaultCryptoUpdate
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDeviceRegister
import com.qalsmartkeyboard.api.generated.models.PasswordVaultEntryBatch
import com.qalsmartkeyboard.api.generated.models.PasswordVaultEntryBatchResult
import com.qalsmartkeyboard.api.generated.models.PasswordVaultEntryMutation
import com.qalsmartkeyboard.api.generated.models.PasswordVaultMetadata
import com.qalsmartkeyboard.api.generated.models.PasswordWebsite
import com.qalsmartkeyboard.data.passwordvault.CachedCatalogue
import com.qalsmartkeyboard.data.passwordvault.CachedVaultCrypto
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.DeletedEntry
import com.qalsmartkeyboard.data.passwordvault.EncryptedVaultEntry
import com.qalsmartkeyboard.data.passwordvault.LocalVaultFile
import com.qalsmartkeyboard.data.passwordvault.LocalVaultStore
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.PendingRecoveryWrap
import com.qalsmartkeyboard.data.passwordvault.PreviousPassword
import com.qalsmartkeyboard.data.passwordvault.RejectedUpload
import com.qalsmartkeyboard.data.passwordvault.SealedDraft
import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.VaultKeystore
import com.qalsmartkeyboard.data.passwordvault.VaultLimits
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.util.Arrays
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.AEADBadTagException

/**
 * Production vault repository: zero-knowledge encryption locally, opaque ciphertext synchronisation through the
 * generated API, offline encrypted reads and a pending-upload queue. No plaintext credential is passed to an API model.
 *
 * Principles (2026-12 review): a saved password is never lost; reading saved passwords never waits for, or depends on,
 * the server; secrets stay out of logs, preferences and plaintext files.
 * - **Local-first unlock**: with a crypto cache this device proved earlier, unlock derives the key from the cache and
 *   opens at once; the server is consulted only when there is no cache or the cache does not open (the password was
 *   changed elsewhere). Synchronisation then runs in the background ([requestSync]).
 * - **Writes return after the local write**: [saveEntry], [deleteEntry], [importEntries] and [linkLogin] encrypt, write
 *   the snapshot and queue the row; the upload happens in a background sync ([syncState] shows its progress).
 * - **Sync never stalls**: a row the server refuses permanently (400) is set aside ([VaultSyncState.rejected]) instead of
 *   blocking the queue; downloads run even when uploads fail; a server rollback is detected and repaired.
 * - **A 404 never destroys anything**: the local copy stays readable (read-only) and can be restored to the account.
 *
 * Local state is bound to one vault and one account: [accountId] returns the signed-in account (the access-token
 * subject), and the local snapshot, the crypto cache and the biometric wrap are only used for the account and vault they
 * were written for. The unlocked session ends when the account signs out or changes ([onAccountChanged]) and when the
 * auto-lock timeout passes while no activity of the app is visible ([onBackground]), even though the keyboard keeps the
 * process alive.
 *
 * Threads: every suspend function may be called from the main thread; file and crypto work moves to IO/Default.
 */
class PasswordVaultRepository(
    context: Context,
    private val vaultApi: PasswordVaultApi,
    private val catalogueApi: PasswordWebsiteCatalogApi,
    private val deviceName: String,
    private val accountId: () -> String? = { null },
    /** Wall clock, for timestamps stored in entries and shown to the user. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** Monotonic clock counting deep sleep, for the auto-lock deadline (a wall clock can be moved back). */
    private val elapsedClock: () -> Long = SystemClock::elapsedRealtime,
    /**
     * Starts a background synchronisation; production enqueues [PasswordVaultSyncWorker]. Null runs [syncNow] in the
     * repository's own background scope.
     */
    private val syncRequester: ((PasswordVaultRepository) -> Unit)? = null,
) {
    private val store = LocalVaultStore(context)
    private val prefs = context.getSharedPreferences("password-vault-settings", Context.MODE_PRIVATE)

    /** Guards read-modify-write of the local files; never held across a network call. */
    private val mutex = Mutex()
    /** Serialises unlock, create, recovery and key changes (they may call the network). */
    private val opMutex = Mutex()
    /** Serialises synchronisation runs. */
    private val syncMutex = Mutex()
    /** Serialises key-material uploads from this process (PUT crypto). */
    private val cryptoMutex = Mutex()

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoLockTask = Runnable { onAutoLockTimer() }
    private val lockListeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var session: VaultSession? = null

    /** The account that unlocked [session]. */
    @Volatile
    private var sessionOwner: String? = null

    /** [elapsedClock] time when the app last left the foreground (no visible activity); 0 while an activity is visible. */
    @Volatile
    private var backgroundedAt = 0L

    /**
     * [elapsedClock] time until which the auto-lock waits (R2 D12), per owner (V2 L4): each screen ends only the window it
     * opened, and the latest live deadline counts.
     */
    private val graces = java.util.concurrent.ConcurrentHashMap<GraceOwner, Long>()

    /** The latest grace deadline; 0 when no grace is granted. */
    private val graceUntil: Long get() = graces.values.maxOrNull() ?: 0L

    /** Set by an unlock that proved the master password or recovery key: the next sync may re-enrol a revoked device. */
    @Volatile
    private var reEnrolAllowed = false

    /** In-memory copy of the snapshot; this repository is the only writer (one instance per process). */
    @Volatile
    private var localLoaded = false
    @Volatile
    private var localCache: LocalVaultFile? = null
    private val localLoadLock = Any()

    /** Decrypted entries of the open session for one snapshot version; dropped on every lock and write. */
    private class DecryptedEntries(val source: LocalVaultFile, val session: VaultSession, val entries: List<EntryView>)
    @Volatile
    private var decrypted: DecryptedEntries? = null

    private class PendingVault(val vaultId: UUID, val owner: String?, val secrets: VaultCrypto.VaultSecrets, val recoveryKey: String) {
        fun wipe() = Arrays.fill(secrets.dek, 0)
    }

    /** A vault prepared by [prepareVault] whose recovery key is being shown; nothing was sent yet. */
    @Volatile
    private var pendingVault: PendingVault? = null

    private class PendingRecovery(val vaultId: UUID, val recoveryKey: String, val wrap: VaultCrypto.SealedBytes)

    /** A new recovery key from [createRecoveryKey] that is shown but not yet committed. Survives a lock. */
    @Volatile
    private var pendingRecovery: PendingRecovery? = null

    private val unlockedState = MutableStateFlow(false)

    /** True while the vault is unlocked. Turns false on every lock (manual, auto-lock, sign-out) so the UI can drop
     *  decrypted entries; auto-lock deadlines that passed are applied lazily by [isUnlocked]. */
    val unlocked: StateFlow<Boolean> = unlockedState.asStateFlow()

    /**
     * When the open session was unlocked (or last confirmed by a reveal prompt), on [elapsedClock], for the password
     * manager's reveal re-auth (U5.2). Memory only; set by every unlock and create, cleared by every lock.
     */
    internal val unlockMoment = VaultUnlockMoment(elapsedClock)

    /**
     * Wrong master passwords typed to show a secret on a phone without a screen lock (U5.2b), on [elapsedClock]. Memory
     * only; kept here rather than in the screen, so closing and reopening the dialog or the password manager does not
     * reset it.
     */
    internal val revealPasswordThrottle = RevealPasswordThrottle(elapsedClock)

    private val syncStateFlow = MutableStateFlow(VaultSyncState(lastSyncedAt = prefs.getLong(KEY_LAST_SYNC, 0L).takeIf { it > 0 },
        recoveryKeyReplaced = prefs.contains(KEY_RECOVERY_REPLACED)))

    /** Queue size, refused rows, last sync and last error; updated on every local write and every sync (R1-08). */
    val syncState: StateFlow<VaultSyncState> = syncStateFlow.asStateFlow()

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

    /**
     * The password generator's last settings (length and character classes; nothing secret), so the dialog opens the way
     * the user left it (R3-19). Values outside the generator's bounds fall back to the defaults.
     */
    var generatorOptions: PasswordGenerator.Options
        get() {
            val d = PasswordGenerator.Options()
            return PasswordGenerator.Options(
                length = prefs.getInt("gen.length", d.length).coerceIn(12, 64),
                uppercase = prefs.getBoolean("gen.upper", d.uppercase),
                lowercase = prefs.getBoolean("gen.lower", d.lowercase),
                numbers = prefs.getBoolean("gen.numbers", d.numbers),
                symbols = prefs.getBoolean("gen.symbols", d.symbols),
                excludeAmbiguous = prefs.getBoolean("gen.noambiguous", d.excludeAmbiguous),
            )
        }
        set(value) = prefs.edit()
            .putInt("gen.length", value.length.coerceIn(12, 64))
            .putBoolean("gen.upper", value.uppercase)
            .putBoolean("gen.lower", value.lowercase)
            .putBoolean("gen.numbers", value.numbers)
            .putBoolean("gen.symbols", value.symbols)
            .putBoolean("gen.noambiguous", value.excludeAmbiguous)
            .apply()

    // ------------------------------------------------------------------------------------------ lock lifecycle

    /**
     * Called when no activity of the app is visible any more (the keyboard and autofill services may keep the process
     * running for hours). Immediate mode locks at once (unless a [grantGrace] window is open); timed modes start the
     * deadline, which a main-thread timer, the screen-off/on hook and every [isUnlocked]/[entries] call enforce.
     */
    fun onBackground() {
        if (backgroundedAt == 0L) backgroundedAt = elapsedClock()
        mainHandler.removeCallbacks(autoLockTask)
        if (autoLockSeconds == 0 && elapsedClock() >= graceUntil) lock() else armAutoLockTimer()
    }

    /** Called when an activity of the app becomes visible: enforces a deadline that passed, then disarms it. */
    fun onForeground() {
        enforceAutoLock()
        backgroundedAt = 0L
        mainHandler.removeCallbacks(autoLockTask)
    }

    /** Screen turned off or on. The main-thread timer does not run in deep sleep, so a passed deadline is applied here. */
    fun onScreenStateChanged() {
        enforceAutoLock()
    }

    /**
     * Keeps the vault open for [forMillis] (at most 5 minutes) even if the auto-lock deadline passes, once. Used by the
     * Credential Manager unlock-then-select step (R2 D12), whose unlock activity closes before the selection arrives.
     * Ended by [endGrace] of the same [owner] (call it after the selected credential was released) and by any [lock]. A
     * window of another owner is not touched (V2 L4): the keyboard's grace survives a Search Zekey screen closing.
     */
    fun grantGrace(forMillis: Long = DEFAULT_GRACE_MILLIS, owner: GraceOwner = GraceOwner.APP) {
        if (session?.isUnlocked != true) return
        graces[owner] = elapsedClock() + forMillis.coerceIn(0L, MAX_GRACE_MILLIS)
        if (backgroundedAt > 0L) armAutoLockTimer()
    }

    /** Closes the [grantGrace] window of [owner]; when no other window remains open, a deadline that has passed locks now. */
    fun endGrace(owner: GraceOwner = GraceOwner.APP) {
        graces.remove(owner)
        enforceAutoLock()
    }

    /**
     * [listener] runs on every [lock] (manual, auto-lock, sign-out, account change), synchronously on the locking thread.
     * Use it to wipe in-memory hand-offs of secrets. It must return quickly. Close the handle to remove it.
     */
    fun addLockListener(listener: () -> Unit): AutoCloseable {
        lockListeners += listener
        return AutoCloseable { lockListeners -= listener }
    }

    private fun armAutoLockTimer() {
        mainHandler.removeCallbacks(autoLockTask)
        if (backgroundedAt == 0L || session?.isUnlocked != true) return
        val at = maxOf(backgroundedAt + autoLockSeconds * 1000L, graceUntil)
        mainHandler.postDelayed(autoLockTask, (at - elapsedClock()).coerceAtLeast(0L))
    }

    /** The timer can fire early (it counts uptime, the deadline counts deep sleep too): re-arm instead of giving up. */
    private fun onAutoLockTimer() {
        if (!enforceAutoLock()) armAutoLockTimer()
    }

    private fun enforceAutoLock(): Boolean {
        val since = backgroundedAt
        if (since == 0L || session?.isUnlocked != true) return false
        val now = elapsedClock()
        if (now - since >= autoLockSeconds * 1000L && now >= graceUntil) {
            lock()
            return true
        }
        return false
    }

    fun hasLocalVault(): Boolean = readLocal()?.let { ownedBy(it.ownerAccountId, accountId()) } == true

    /**
     * Whether autofill and Credential Manager should offer "Unlock Zekey" at all (R2-06, D13): someone is signed in (a new
     * phone can adopt the account's vault while unlocking) or this phone holds a vault that opens locally. Signed out with
     * no local vault, the chip could only ever fail. Reads the local file: call it off the main thread.
     */
    fun canServeAutofill(): Boolean = accountId() != null || hasLocalVault()

    fun isUnlocked(): Boolean {
        enforceAutoLock()
        return session?.isUnlocked == true
    }

    fun lock() {
        graces.clear()
        session?.lock()
        decrypted = null
        unlockMoment.clear()
        unlockedState.value = false
        mainHandler.removeCallbacks(autoLockTask)
        for (listener in lockListeners) runCatching { listener() }
    }

    private fun open(vaultId: UUID, dek: ByteArray, owner: String?) {
        session?.lock()
        decrypted = null
        session = VaultSession(vaultId, dek)
        sessionOwner = owner
        // An unlock while no activity is visible (autofill, Credential Manager) restarts the timeout instead of
        // inheriting an old one.
        if (backgroundedAt > 0L) {
            backgroundedAt = elapsedClock()
            mainHandler.post { armAutoLockTimer() }
        }
        unlockMoment.mark()
        unlockedState.value = true
    }

    /**
     * Opens [dek] for [vaultId] unless the signed-in account changed while the unlock ran (R1-12): a session must never
     * belong to an account that already signed out or was replaced. Conflicts a locked sync pulled are settled at once
     * (local work, V1 M2), so the list shows the local edit as a copy instead of hiding it. Then synchronises in the
     * background.
     */
    private suspend fun openUnlocked(vaultId: UUID, dek: ByteArray, ownerAtStart: String?, provedSecret: Boolean): UnlockResult {
        if (accountId() != ownerAtStart) {
            Arrays.fill(dek, 0)
            return UnlockResult.SignedOut
        }
        open(vaultId, dek, ownerAtStart)
        session?.takeIf { it.isUnlocked && it.vaultId == vaultId }?.let { resolveConflicts(it, vaultId.toString()) }
        requestSync(allowReEnrol = provedSecret)
        return UnlockResult.Success
    }

    private fun activeSession(): VaultSession {
        enforceAutoLock()
        return session?.takeIf { it.isUnlocked } ?: throw VaultSession.VaultLockedException()
    }

    /**
     * The signed-in account ended or changed (sign-out, expired session, account deletion, account switch). Locks at once
     * when the session belongs to another account (or none).
     *
     * An involuntary end ([reason] REFRESH_REJECTED, ACCESS_TOKEN_REJECTED, REFRESH_TOKEN_REUSED: a server key rotation,
     * a password reset elsewhere, a revoked token family) only locks: the owner-tagged files and the biometric wrap stay,
     * so the same account keeps offline and biometric access (R1-10, decision 8). An explicit sign-out, a blocked
     * account or another account also forgets that account's biometric wrap and, unless it holds data that exists only
     * on this device (queued or refused rows, a vault the server no longer has), its local ciphertext. Set-aside
     * snapshots are never removed here. Safe to call from any thread; the file work runs in the background. Returns that
     * job.
     */
    fun onAccountChanged(reason: SignedOutReason? = null): Job {
        val owner = accountId()
        if (session != null && (owner == null || owner != sessionOwner)) {
            lock()
            session = null
            sessionOwner = null
            pendingRecovery = null
        }
        if (pendingVault != null && pendingVault?.owner != owner) {
            pendingVault?.wipe()
            pendingVault = null
        }
        if (owner == null && reason in INVOLUNTARY_ENDS) return Job().apply { complete() }
        return background.launch { mutex.withLock { forgetOtherAccountState(owner) } }
    }

    private fun forgetOtherAccountState(owner: String?) {
        val local = readLocal()
        val localOwner = local?.ownerAccountId
        if (owner != null && (localOwner == null || localOwner == owner)) return
        // The biometric wrap opens a vault without the master password: it never survives its account.
        store.clearBiometricWrappedDek()
        // Ciphertext that exists only here is kept (owner-tagged; another account's unlock sets it aside for its owner,
        // see adoptLocalVault) so the owner's next unlock can still upload or restore it; everything else is dropped.
        if (local == null || !local.holdsLocalOnlyData()) clearLocalFiles()
        syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.UNKNOWN, serverKeyMaterialChanged = false, lastError = null) }
        publish(readLocal())
    }

    // ------------------------------------------------------------------------------------------ create

    /**
     * Step 1 of creating a vault (decision 4): derives the keys and returns the recovery key to show. Nothing is sent to
     * the server yet; the prepared vault lives in memory until [createPreparedVault] or [discardPreparedVault] (it
     * survives a lock and an activity re-creation, not a process death). Zeroes [masterPassword].
     */
    suspend fun prepareVault(masterPassword: CharArray): VaultSetup = try {
        opMutex.withLock {
            val secrets = withContext(Dispatchers.Default) { VaultCrypto.createVault(masterPassword) }
            val key = VaultCrypto.encodeRecoveryKey(secrets.recoverySecret)
            Arrays.fill(secrets.recoverySecret, 0)
            pendingVault?.wipe()
            pendingVault = PendingVault(UUID.randomUUID(), accountId(), secrets, key)
            VaultSetup(key)
        }
    } finally {
        Arrays.fill(masterPassword, '\u0000')
    }

    /** The recovery key of the vault prepared by [prepareVault] (to show it again), or null. */
    fun preparedRecoveryKey(): String? = pendingVault?.takeIf { it.owner == accountId() }?.recoveryKey

    fun discardPreparedVault() {
        pendingVault?.wipe()
        pendingVault = null
    }

    /**
     * Step 2: the user typed back the last group of the recovery key ([typedLastGroup]; case, spaces and dashes are
     * ignored), so they have it. Creates the vault on the server and opens it. Retry-safe: when an earlier attempt
     * committed but its answer was lost, the 409 that follows is recognised as that same vault.
     *
     * @throws RecoveryKeyMismatchException the typed group is wrong (nothing sent)
     * @throws LocalVaultNotEmptyException this device holds entries of a vault; pass [discardLocalEntries] after the
     *   user confirmed losing them (decision 7)
     * @throws ApiError the server refused or could not be reached; the prepared vault is kept for a retry
     */
    suspend fun createPreparedVault(typedLastGroup: String, discardLocalEntries: Boolean = false) {
        opMutex.withLock {
            val pending = pendingVault?.takeIf { it.owner == accountId() } ?: throw IllegalStateException("no prepared vault")
            if (!RecoveryKeys.matchesLastGroup(pending.recoveryKey, typedLastGroup)) throw RecoveryKeyMismatchException()
            createOnServer(pending, discardLocalEntries)
            pendingVault = null // the session owns the DEK now
        }
    }

    /**
     * One-step creation kept for the current screens: creates the vault at once and returns the recovery key to show.
     * Prefer [prepareVault] + [createPreparedVault], which show the key before anything is created.
     */
    suspend fun createVault(masterPassword: CharArray): VaultSetup {
        val setup = prepareVault(masterPassword)
        opMutex.withLock {
            val pending = pendingVault ?: throw IllegalStateException("no prepared vault")
            createOnServer(pending, discardLocalEntries = false)
            pendingVault = null
        }
        return setup
    }

    private suspend fun createOnServer(pending: PendingVault, discardLocalEntries: Boolean) {
        val owner = pending.owner
        val local = readLocalIo()
        if (!discardLocalEntries && local != null && ownedBy(local.ownerAccountId, owner) && local.holdsData()) {
            throw LocalVaultNotEmptyException()
        }
        val s = pending.secrets
        val body = PasswordVaultCreate(
            vaultId = pending.vaultId,
            kdfAlgorithm = PasswordVaultCreate.KdfAlgorithm.ARGON2ID,
            kdfVersion = PasswordVaultCreate.KdfVersion._1,
            kdfSalt = s.salt.b64(),
            kdfParameters = s.kdfParameters.toApi(),
            wrappedDekNonce = s.wrappedDek.nonce.b64(),
            wrappedDekCiphertext = s.wrappedDek.ciphertext.b64(),
            recoveryWrappedDekNonce = s.recoveryWrappedDek.nonce.b64(),
            recoveryWrappedDekCiphertext = s.recoveryWrappedDek.ciphertext.b64(),
            cryptoVersion = PasswordVaultCreate.CryptoVersion._1,
        )
        val created = try {
            apiCall { vaultApi.createPasswordVault(body) }
        } catch (e: ApiError.Http) {
            if (e.status != 409) throw e
            // A retry after a lost answer finds its own vault; any other vault means the account already has one.
            val existing = apiCall { vaultApi.getPasswordVault() }
            if (existing.vaultId != pending.vaultId || existing.wrappedDekCiphertext != body.wrappedDekCiphertext) throw e
            existing
        }
        mutex.withLock {
            withContext(Dispatchers.IO) {
                // A new vault never inherits another vault's rows, queue, crypto cache, biometric wrap or drafts. Another
                // account's rows that never reached its server are set aside for that account, not deleted (V1 H3).
                clearLocalFilesKeepingOtherAccounts(owner)
                store.writeVaultCrypto(CachedVaultCrypto(pending.vaultId.toString(), body.kdfSalt, s.kdfParameters.memoryKiB,
                    s.kdfParameters.iterations, s.kdfParameters.parallelism, body.wrappedDekNonce, body.wrappedDekCiphertext,
                    body.recoveryWrappedDekNonce, body.recoveryWrappedDekCiphertext, owner))
                writeLocal(LocalVaultFile(pending.vaultId.toString(), ownerAccountId = owner,
                    serverCreatedAt = created.createdAt.toInstant().toEpochMilli()))
            }
        }
        clearRecoveryUnconfirmed()
        syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.OK, serverKeyMaterialChanged = false, lastError = null) }
        open(pending.vaultId, s.dek, owner)
        requestSync(allowReEnrol = true) // registers this device
    }

    // ------------------------------------------------------------------------------------------ unlock

    /**
     * Unlocks with the master password, local-first (R1-02, decision 3): with an owned crypto cache the key is derived
     * from the cache and the vault opens without any network call; the server is asked only when there is no cache, or
     * when the cache does not open (the password may have been changed on another device). Synchronisation follows in
     * the background. Zeroes [masterPassword].
     */
    suspend fun unlockVault(masterPassword: CharArray): UnlockResult = try {
        opMutex.withLock { unlockLocked(masterPassword) }
    } finally {
        Arrays.fill(masterPassword, '\u0000')
    }

    private suspend fun unlockLocked(masterPassword: CharArray): UnlockResult {
        val owner = accountId()
        val local = readLocalIo()
        val cached = ownedCrypto(owner, local)
        if (cached != null) {
            val params = VaultCrypto.KdfParameters(cached.memoryKiB, cached.iterations, cached.parallelism)
            if (!params.isWithinClientBounds()) return UnlockResult.UnsupportedParameters
            var damaged = false
            val dek = try {
                withContext(Dispatchers.Default) {
                    VaultCrypto.unwrapDek(masterPassword, cached.kdfSalt.unb64(), params,
                        VaultCrypto.SealedBytes(cached.wrappedDekNonce.unb64(), cached.wrappedDekCiphertext.unb64()))
                }
            } catch (e: AEADBadTagException) {
                null
            } catch (e: IllegalArgumentException) {
                damaged = true // broken base64 or a wrong salt size in the cache file (V1 L9): ask the server instead
                null
            }
            if (dek != null) {
                mutex.withLock { withContext(Dispatchers.IO) { adoptLocalVault(UUID.fromString(cached.vaultId), owner) } }
                return openUnlocked(UUID.fromString(cached.vaultId), dek, owner, provedSecret = true)
            }
            // The cache did not open. If the server holds other key material (a password changed on another device),
            // try that; otherwise the password is wrong. A server that cannot be asked leaves it at "wrong password"
            // (for a damaged cache, at the reason the server could not be asked).
            val metadata = try {
                apiCall { vaultApi.getPasswordVault() }
            } catch (e: ApiError) {
                return if (damaged) fetchFailure(e) else UnlockResult.WrongPassword
            }
            if (!damaged && metadata.vaultId.toString() == cached.vaultId && sameMasterWrap(metadata, cached)) return UnlockResult.WrongPassword
            return unlockWithMetadata(metadata, masterPassword, owner)
        }
        if (owner == null) return UnlockResult.SignedOut
        val metadata = try {
            apiCall { vaultApi.getPasswordVault() }
        } catch (e: ApiError) {
            return fetchFailure(e)
        }
        return unlockWithMetadata(metadata, masterPassword, owner)
    }

    private suspend fun unlockWithMetadata(metadata: PasswordVaultMetadata, masterPassword: CharArray, owner: String?): UnlockResult {
        val params = metadata.kdfParameters.toLocal()
        if (!params.isWithinClientBounds()) return UnlockResult.UnsupportedParameters
        val dek = try {
            withContext(Dispatchers.Default) {
                VaultCrypto.unwrapDek(masterPassword, metadata.kdfSalt.unb64(), params,
                    VaultCrypto.SealedBytes(metadata.wrappedDekNonce.unb64(), metadata.wrappedDekCiphertext.unb64()))
            }
        } catch (e: AEADBadTagException) {
            return UnlockResult.WrongPassword
        } catch (e: IllegalArgumentException) {
            return UnlockResult.ServerTrouble(null, "INVALID_METADATA") // wrong salt length or broken base64
        }
        mutex.withLock {
            withContext(Dispatchers.IO) {
                // Adopt first: a snapshot of another vault is preserved together with its own crypto cache.
                adoptLocalVault(metadata.vaultId, owner)
                // The server metadata replaces the known-good cache only once the password has proven it (A1-18).
                cacheCrypto(metadata, owner)
            }
        }
        syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.OK, serverKeyMaterialChanged = false) }
        return openUnlocked(metadata.vaultId, dek, owner, provedSecret = true)
    }

    /** Kept for the current screens: true when unlocked, false when the account has no vault; other outcomes throw. */
    suspend fun unlock(masterPassword: CharArray): Boolean = when (val result = unlockVault(masterPassword)) {
        UnlockResult.Success -> true
        UnlockResult.NoVault -> false
        else -> throw result.toLegacyException()
    }

    /**
     * Opens the vault with the recovery key and sets a new master password (needs the server: the new wrap is
     * uploaded). Only the master-password wrap changes, so the recovery key the user keeps continues to work. Zeroes
     * [newMasterPassword].
     */
    suspend fun recoverVault(recoveryKey: String, newMasterPassword: CharArray): UnlockResult = try {
        opMutex.withLock {
            val owner = accountId() ?: return@withLock UnlockResult.SignedOut
            val metadata = try {
                apiCall { vaultApi.getPasswordVault() }
            } catch (e: ApiError) {
                return@withLock fetchFailure(e)
            }
            val secret = try {
                VaultCrypto.decodeRecoveryKey(recoveryKey)
            } catch (e: IllegalArgumentException) {
                return@withLock UnlockResult.WrongRecoveryKey
            }
            val (dek, master) = try {
                withContext(Dispatchers.Default) {
                    val d = VaultCrypto.unwrapDekWithRecovery(secret,
                        VaultCrypto.SealedBytes(metadata.recoveryWrappedDekNonce.unb64(), metadata.recoveryWrappedDekCiphertext.unb64()))
                    d to VaultCrypto.rewrapDekMasterOnly(d, newMasterPassword)
                }
            } catch (e: AEADBadTagException) {
                return@withLock UnlockResult.WrongRecoveryKey
            } finally {
                Arrays.fill(secret, 0)
            }
            try {
                mutex.withLock { withContext(Dispatchers.IO) { adoptLocalVault(metadata.vaultId, owner) } }
                cryptoMutex.withLock {
                    updateCrypto(metadata, master.salt.b64(), master.kdfParameters, master.wrappedDek.nonce.b64(),
                        master.wrappedDek.ciphertext.b64(), metadata.recoveryWrappedDekNonce, metadata.recoveryWrappedDekCiphertext,
                        metadata.vaultId, owner, masterProven = true)
                }
            } catch (e: ApiError) {
                Arrays.fill(dek, 0)
                return@withLock fetchFailure(e)
            } catch (e: CryptoRevisionConflictException) {
                Arrays.fill(dek, 0)
                return@withLock UnlockResult.ServerTrouble(409, REVISION_CONFLICT)
            }
            syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.OK, serverKeyMaterialChanged = false) }
            openUnlocked(metadata.vaultId, dek, owner, provedSecret = true)
        }
    } finally {
        Arrays.fill(newMasterPassword, '\u0000')
    }

    /** Kept for the current screens: true when recovered, false when the account has no vault. */
    suspend fun recover(recoveryKey: String, newMasterPassword: CharArray): Boolean =
        when (val result = recoverVault(recoveryKey, newMasterPassword)) {
            UnlockResult.Success -> true
            UnlockResult.NoVault -> false
            else -> throw result.toLegacyException()
        }

    /**
     * Re-wraps the DEK under [newPassword] after checking [oldPassword] against the server's wrap. The recovery key is
     * NOT rotated (decision 4): it keeps working; rotating is [createRecoveryKey]. Needs the server. Zeroes both arrays.
     */
    suspend fun changeMasterPassword(oldPassword: CharArray, newPassword: CharArray) {
        try {
            opMutex.withLock {
                val active = activeSession()
                val metadata = apiCall { vaultApi.getPasswordVault() }
                if (metadata.vaultId != active.vaultId) throw IllegalStateException("the account holds another vault")
                val params = metadata.kdfParameters.toLocal()
                if (!params.isWithinClientBounds()) throw UnsupportedVaultParametersException()
                val master = withContext(Dispatchers.Default) {
                    val d = VaultCrypto.unwrapDek(oldPassword, metadata.kdfSalt.unb64(), params,
                        VaultCrypto.SealedBytes(metadata.wrappedDekNonce.unb64(), metadata.wrappedDekCiphertext.unb64()))
                    try { VaultCrypto.rewrapDekMasterOnly(d, newPassword) } finally { Arrays.fill(d, 0) }
                }
                cryptoMutex.withLock {
                    updateCrypto(metadata, master.salt.b64(), master.kdfParameters, master.wrappedDek.nonce.b64(),
                        master.wrappedDek.ciphertext.b64(), metadata.recoveryWrappedDekNonce, metadata.recoveryWrappedDekCiphertext,
                        active.vaultId, sessionOwner, masterProven = true)
                }
            }
        } finally {
            Arrays.fill(oldPassword, '\u0000')
            Arrays.fill(newPassword, '\u0000')
        }
    }

    /**
     * Sets a new master password without the old one (decision 5, forgotten password with biometric still working).
     * [biometricCipher] must come from a BiometricPrompt just completed for [biometricDecryptCipher]: decrypting the
     * biometric wrap with it is the fresh confirmation. The recovery wrap is kept. Needs the server. Zeroes [newPassword].
     */
    suspend fun setMasterPasswordFromSession(biometricCipher: javax.crypto.Cipher, newPassword: CharArray) {
        try {
            opMutex.withLock {
                val active = activeSession()
                val wrapped = store.readBiometricWrappedDek()?.takeIf { it.entryId == active.vaultId.toString() }
                    ?: throw IllegalStateException("biometric unlock is not enabled for this vault")
                val dek = VaultKeystore.decryptWithAuthenticatedCipher(biometricCipher,
                    VaultCrypto.SealedBytes(wrapped.nonce.unb64(), wrapped.ciphertext.unb64()))
                try {
                    if (!active.withDek { it.contentEquals(dek) }) throw IllegalStateException("the biometric wrap belongs to another key")
                    val metadata = apiCall { vaultApi.getPasswordVault() }
                    if (metadata.vaultId != active.vaultId) throw IllegalStateException("the account holds another vault")
                    val master = withContext(Dispatchers.Default) { VaultCrypto.rewrapDekMasterOnly(dek, newPassword) }
                    cryptoMutex.withLock {
                        updateCrypto(metadata, master.salt.b64(), master.kdfParameters, master.wrappedDek.nonce.b64(),
                            master.wrappedDek.ciphertext.b64(), metadata.recoveryWrappedDekNonce, metadata.recoveryWrappedDekCiphertext,
                            active.vaultId, sessionOwner, masterProven = true)
                    }
                } finally {
                    Arrays.fill(dek, 0)
                }
            }
        } finally {
            Arrays.fill(newPassword, '\u0000')
        }
    }

    /**
     * Checks [masterPassword] against the open vault and changes nothing (decision 12: deleting the vault needs the
     * master password or biometric). Opens the local crypto cache, so it works offline; when the cache does not open
     * (the password was changed on another device and this device unlocked by fingerprint) the server's wrap is tried.
     * Returns false for a wrong password. Zeroes [masterPassword].
     */
    suspend fun verifyMasterPassword(masterPassword: CharArray): Boolean = try {
        opMutex.withLock {
            val active = activeSession()
            val cached = withContext(Dispatchers.IO) { store.readVaultCrypto() }?.takeIf { it.vaultId == active.vaultId.toString() }
            val fromCache = cached?.let { c ->
                val params = VaultCrypto.KdfParameters(c.memoryKiB, c.iterations, c.parallelism)
                if (!params.isWithinClientBounds()) throw UnsupportedVaultParametersException()
                tryUnwrap(masterPassword, c.kdfSalt, params, c.wrappedDekNonce, c.wrappedDekCiphertext)
            }
            val dek = fromCache ?: run {
                val metadata = try {
                    apiCall { vaultApi.getPasswordVault() }
                } catch (e: ApiError) {
                    if (cached == null) throw e
                    return@withLock false
                }
                if (metadata.vaultId != active.vaultId) return@withLock false
                val params = metadata.kdfParameters.toLocal()
                if (!params.isWithinClientBounds()) throw UnsupportedVaultParametersException()
                tryUnwrap(masterPassword, metadata.kdfSalt, params, metadata.wrappedDekNonce, metadata.wrappedDekCiphertext)
            } ?: return@withLock false
            try {
                active.withDek { it.contentEquals(dek) }
            } finally {
                Arrays.fill(dek, 0)
            }
        }
    } finally {
        Arrays.fill(masterPassword, '\u0000')
    }

    private suspend fun tryUnwrap(password: CharArray, salt: String, params: VaultCrypto.KdfParameters, nonce: String, ciphertext: String): ByteArray? =
        try {
            withContext(Dispatchers.Default) {
                VaultCrypto.unwrapDek(password, salt.unb64(), params, VaultCrypto.SealedBytes(nonce.unb64(), ciphertext.unb64()))
            }
        } catch (e: AEADBadTagException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }

    /**
     * Confirms that the person at the phone just passed a biometric prompt for [biometricDecryptCipher]: the biometric
     * wrap opens with [biometricCipher] and holds the open vault's key. For destructive actions (decision 12). False when
     * there is no enrolment for this vault or the prompt's cipher does not open it.
     */
    suspend fun verifyBiometric(biometricCipher: javax.crypto.Cipher): Boolean = opMutex.withLock {
        val active = activeSession()
        val wrapped = store.readBiometricWrappedDek()?.takeIf { it.entryId == active.vaultId.toString() } ?: return@withLock false
        val dek = try {
            VaultKeystore.decryptWithAuthenticatedCipher(biometricCipher,
                VaultCrypto.SealedBytes(wrapped.nonce.unb64(), wrapped.ciphertext.unb64()))
        } catch (e: Exception) {
            return@withLock false
        }
        try {
            active.withDek { it.contentEquals(dek) }
        } finally {
            Arrays.fill(dek, 0)
        }
    }

    // ------------------------------------------------------------------------------------------ recovery key

    /**
     * Starts "Create a new recovery key" (decision 4): wraps the session DEK under a new recovery secret and returns the
     * key to show. Nothing is sent until [commitRecoveryKey]; [recoveryKeyUnconfirmed] is true from now until the server
     * has the new wrap. The key is kept in memory across locks ([pendingRecoveryKey] shows it again).
     */
    suspend fun createRecoveryKey(): String = opMutex.withLock {
        val active = activeSession()
        val wrap = active.withDek { VaultCrypto.newRecoveryWrap(it) }
        val key = VaultCrypto.encodeRecoveryKey(wrap.recoverySecret)
        Arrays.fill(wrap.recoverySecret, 0)
        pendingRecovery = PendingRecovery(active.vaultId, key, wrap.recoveryWrappedDek)
        prefs.edit().putString(KEY_RECOVERY_UNCONFIRMED, active.vaultId.toString()).apply()
        key
    }

    /** The key from [createRecoveryKey] that is not committed yet, while the vault is unlocked; else null. */
    fun pendingRecoveryKey(): String? {
        val active = session?.takeIf { it.isUnlocked } ?: return null
        return pendingRecovery?.takeIf { it.vaultId == active.vaultId }?.recoveryKey
    }

    /**
     * Commits the key from [createRecoveryKey] after the user typed back its last group. The new wrap is stored on this
     * device first, together with the server's recovery wrap it replaces, and kept until the server acknowledges it, so
     * the upload is retry-safe: a failure here can be retried by calling again (no typed group is needed then), and every
     * sync retries it too. From that point the key itself is no longer kept in memory (V1 L8). The previous recovery key
     * stops working once this succeeds. If another device makes a newer recovery key before the upload succeeds, that
     * key is kept and this one is dropped (V1 H2; [VaultSyncState.recoveryKeyReplaced]).
     *
     * @throws RecoveryKeyMismatchException the typed group is wrong (nothing changed)
     * @throws RecoveryKeyReplacedException another device made a newer recovery key first; this one was dropped
     * @throws ApiError the upload failed; the pending wrap stays and is retried
     */
    suspend fun commitRecoveryKey(typedLastGroup: String) {
        opMutex.withLock {
            val active = activeSession()
            val pending = pendingRecovery?.takeIf { it.vaultId == active.vaultId }
            if (pending == null) {
                // A commit that was confirmed earlier and could not be uploaded: retry it.
                if (withContext(Dispatchers.IO) { store.readPendingRecoveryWrap() }?.vaultId != active.vaultId.toString()) {
                    throw IllegalStateException("no new recovery key")
                }
                if (uploadPendingRecoveryWrap(active.vaultId) is RecoveryUpload.Replaced) throw RecoveryKeyReplacedException()
                return@withLock
            }
            if (!RecoveryKeys.matchesLastGroup(pending.recoveryKey, typedLastGroup)) throw RecoveryKeyMismatchException()
            // The wrap this one replaces: the server's as of now, or the copy the last sync saw when offline.
            val fresh = try {
                apiCall { vaultApi.getPasswordVault() }.takeIf { it.vaultId == active.vaultId }
            } catch (e: ApiError) {
                null
            }
            val cached = withContext(Dispatchers.IO) { store.readVaultCrypto() }?.takeIf { it.vaultId == active.vaultId.toString() }
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    store.writePendingRecoveryWrap(PendingRecoveryWrap(active.vaultId.toString(), pending.wrap.nonce.b64(),
                        pending.wrap.ciphertext.b64(), clock(),
                        baseNonce = fresh?.recoveryWrappedDekNonce ?: cached?.recoveryWrappedDekNonce,
                        baseCiphertext = fresh?.recoveryWrappedDekCiphertext ?: cached?.recoveryWrappedDekCiphertext))
                }
            }
            pendingRecovery = null
            if (uploadPendingRecoveryWrap(active.vaultId, fresh) is RecoveryUpload.Replaced) throw RecoveryKeyReplacedException()
        }
    }

    /**
     * Drops a key from [createRecoveryKey] that was never committed; the current recovery key stays valid. Returns false
     * (and changes nothing) once a commit was attempted: that upload may already have reached the server, so it is
     * completed instead.
     */
    fun cancelRecoveryKey(): Boolean {
        val vaultId = pendingRecovery?.vaultId?.toString() ?: readLocal()?.vaultId ?: return true
        if (store.readPendingRecoveryWrap()?.vaultId == vaultId) return false
        pendingRecovery = null
        clearRecoveryUnconfirmed()
        return true
    }

    /**
     * True while a new recovery key was shown but the server does not have it yet (decision 4: the app keeps asking
     * until it is confirmed and committed, or a new one is made). Not secret; persists across restarts.
     */
    val recoveryKeyUnconfirmed: Boolean
        get() {
            val vaultId = readLocal()?.vaultId ?: return false
            return prefs.getString(KEY_RECOVERY_UNCONFIRMED, null) == vaultId || store.readPendingRecoveryWrap()?.vaultId == vaultId
        }

    private fun clearRecoveryUnconfirmed() = prefs.edit().remove(KEY_RECOVERY_UNCONFIRMED).apply()

    /** What became of a stored pending recovery wrap; [metadata] is the server's latest known state, when read. */
    private sealed interface RecoveryUpload {
        val metadata: PasswordVaultMetadata?
        data class Nothing(override val metadata: PasswordVaultMetadata?) : RecoveryUpload
        data class Uploaded(override val metadata: PasswordVaultMetadata) : RecoveryUpload
        data class Replaced(override val metadata: PasswordVaultMetadata) : RecoveryUpload
    }

    /**
     * Uploads a stored pending recovery wrap with the server's current master wrap. Needs no unlocked session. The
     * upload goes ahead only while the server still holds the recovery wrap the pending one replaces (V1 H2): if
     * another device has made a newer recovery key since, the pending wrap is dropped, the newer key is kept, and the
     * user is told ([VaultSyncState.recoveryKeyReplaced]). [first] is metadata the caller has just read.
     */
    private suspend fun uploadPendingRecoveryWrap(vaultId: UUID, first: PasswordVaultMetadata? = null): RecoveryUpload = cryptoMutex.withLock {
        val pending = withContext(Dispatchers.IO) { store.readPendingRecoveryWrap() } ?: return@withLock RecoveryUpload.Nothing(first)
        if (pending.vaultId != vaultId.toString()) {
            withContext(Dispatchers.IO) { store.clearPendingRecoveryWrap() }
            return@withLock RecoveryUpload.Nothing(first)
        }
        var known = first
        var conflict: CryptoRevisionConflictException? = null
        repeat(2) {
            val metadata = known?.takeIf { it.vaultId == vaultId } ?: apiCall { vaultApi.getPasswordVault() }
            known = null
            if (metadata.vaultId != vaultId) throw IllegalStateException("the account holds another vault")
            if (metadata.recoveryWrappedDekNonce == pending.nonce && metadata.recoveryWrappedDekCiphertext == pending.ciphertext) {
                // An earlier attempt committed and its answer was lost.
                withContext(Dispatchers.IO) { updateCachedRecoveryWrap(vaultId, pending.nonce, pending.ciphertext) }
                finishPendingRecovery()
                return@withLock RecoveryUpload.Uploaded(metadata)
            }
            // Files from before the base was stored: the crypto cache then still held the wrap being replaced.
            val base = if (pending.baseNonce != null && pending.baseCiphertext != null) pending.baseNonce to pending.baseCiphertext
            else withContext(Dispatchers.IO) { store.readVaultCrypto() }?.takeIf { it.vaultId == vaultId.toString() }
                ?.let { it.recoveryWrappedDekNonce to it.recoveryWrappedDekCiphertext }
            if (base == null || metadata.recoveryWrappedDekNonce != base.first || metadata.recoveryWrappedDekCiphertext != base.second) {
                // Another device made a newer recovery key after this one was confirmed here: never overwrite it.
                withContext(Dispatchers.IO) {
                    updateCachedRecoveryWrap(vaultId, metadata.recoveryWrappedDekNonce, metadata.recoveryWrappedDekCiphertext)
                }
                finishPendingRecovery()
                prefs.edit().putString(KEY_RECOVERY_REPLACED, vaultId.toString()).apply()
                syncStateFlow.update { it.copy(recoveryKeyReplaced = true) }
                return@withLock RecoveryUpload.Replaced(metadata)
            }
            try {
                val updated = updateCrypto(metadata, metadata.kdfSalt, metadata.kdfParameters.toLocal(), metadata.wrappedDekNonce,
                    metadata.wrappedDekCiphertext, pending.nonce, pending.ciphertext, vaultId, sessionOwner ?: accountId(),
                    masterProven = false)
                finishPendingRecovery()
                return@withLock RecoveryUpload.Uploaded(updated)
            } catch (e: CryptoRevisionConflictException) {
                // Another write moved the compare-and-set revision between the read and the write: read again once.
                conflict = e
            }
        }
        throw conflict ?: IllegalStateException("recovery wrap upload did not finish")
    }

    private suspend fun finishPendingRecovery() {
        withContext(Dispatchers.IO) { store.clearPendingRecoveryWrap() }
        pendingRecovery = null
        clearRecoveryUnconfirmed()
    }

    /** Hides the "new recovery key was not saved" notice ([VaultSyncState.recoveryKeyReplaced]) after the user saw it. */
    fun acknowledgeRecoveryKeyReplaced() {
        prefs.edit().remove(KEY_RECOVERY_REPLACED).apply()
        syncStateFlow.update { it.copy(recoveryKeyReplaced = false) }
    }

    private fun cacheCrypto(m: PasswordVaultMetadata, owner: String?) {
        store.writeVaultCrypto(CachedVaultCrypto(m.vaultId.toString(), m.kdfSalt, m.kdfParameters.memoryKiB,
            m.kdfParameters.iterations, m.kdfParameters.parallelism, m.wrappedDekNonce, m.wrappedDekCiphertext,
            m.recoveryWrappedDekNonce, m.recoveryWrappedDekCiphertext, owner))
    }

    private fun updateCachedRecoveryWrap(vaultId: UUID, nonce: String, ciphertext: String) {
        val cached = store.readVaultCrypto()?.takeIf { it.vaultId == vaultId.toString() } ?: return
        store.writeVaultCrypto(cached.copy(recoveryWrappedDekNonce = nonce, recoveryWrappedDekCiphertext = ciphertext))
    }

    /**
     * PUT crypto. [masterProven]: the master wrap was produced or opened by this device with the password, so it may
     * replace the cached one; otherwise only the cached recovery wrap is updated (a server master wrap this device has
     * not proved never enters the known-good cache).
     */
    private suspend fun updateCrypto(
        base: PasswordVaultMetadata,
        salt: String,
        params: VaultCrypto.KdfParameters,
        wrappedNonce: String,
        wrappedCiphertext: String,
        recoveryNonce: String,
        recoveryCiphertext: String,
        vaultId: UUID,
        owner: String?,
        masterProven: Boolean,
    ): PasswordVaultMetadata {
        val updated = try {
            apiCall {
                vaultApi.updatePasswordVaultCrypto(PasswordVaultCryptoUpdate(
                    kdfAlgorithm = PasswordVaultCryptoUpdate.KdfAlgorithm.ARGON2ID,
                    kdfVersion = PasswordVaultCryptoUpdate.KdfVersion._1,
                    kdfSalt = salt,
                    kdfParameters = params.toApi(),
                    wrappedDekNonce = wrappedNonce,
                    wrappedDekCiphertext = wrappedCiphertext,
                    recoveryWrappedDekNonce = recoveryNonce,
                    recoveryWrappedDekCiphertext = recoveryCiphertext,
                    cryptoVersion = PasswordVaultCryptoUpdate.CryptoVersion._1,
                    // The key material has its own counter (decision 10). A server that has it compares only that one;
                    // an older server ignores it and compares the entry revision, so both are sent (R1-11).
                    expectedRevision = base.revision,
                    expectedCryptoRevision = base.cryptoRevision,
                ))
            }
        } catch (e: ApiError.Http) {
            if (e.status != 409) throw e
            // Someone else changed the key material between our read and this write. Nothing was written. Look again so
            // the screens can say so (serverKeyMaterialChanged), and let the caller ask the user to retry.
            refreshKeyMaterialFlag(vaultId)
            throw CryptoRevisionConflictException(currentCryptoRevisionOf(e))
        }
        withContext(Dispatchers.IO) {
            if (masterProven) {
                store.writeVaultCrypto(CachedVaultCrypto(vaultId.toString(), salt, params.memoryKiB, params.iterations,
                    params.parallelism, wrappedNonce, wrappedCiphertext, recoveryNonce, recoveryCiphertext, owner))
            } else {
                updateCachedRecoveryWrap(vaultId, recoveryNonce, recoveryCiphertext)
            }
        }
        syncStateFlow.update { it.copy(serverKeyMaterialChanged = false) }
        return updated
    }

    /** After a refused key-material write: re-reads the server's copy and reconciles it with ours. */
    private suspend fun refreshKeyMaterialFlag(vaultId: UUID) {
        val fresh = try {
            apiCall { vaultApi.getPasswordVault() }
        } catch (e: ApiError) {
            return
        }
        if (fresh.vaultId != vaultId) return
        reconcileKeyMaterial(fresh)
    }

    /**
     * Compares the server's key material with the crypto cache (V1 H1). The recovery wrap is never used to unlock, so
     * a recovery key made on another device is simply taken over into the cache (a later restore or re-upload then
     * keeps it). Only a different master-password wrap raises [VaultSyncState.serverKeyMaterialChanged]: the password
     * was changed on another device, or the server copy was damaged or replaced. This device's cache, which still opens
     * with the old password, is kept (V1 M6: a server wrap this device has not opened never replaces a cache that opens).
     */
    private suspend fun reconcileKeyMaterial(m: PasswordVaultMetadata) {
        val masterDiffers = withContext(Dispatchers.IO) {
            val cached = store.readVaultCrypto()?.takeIf { it.vaultId == m.vaultId.toString() } ?: return@withContext false
            if (!sameMasterWrap(m, cached)) return@withContext true
            if (m.recoveryWrappedDekNonce != cached.recoveryWrappedDekNonce || m.recoveryWrappedDekCiphertext != cached.recoveryWrappedDekCiphertext) {
                updateCachedRecoveryWrap(m.vaultId, m.recoveryWrappedDekNonce, m.recoveryWrappedDekCiphertext)
            }
            false
        }
        syncStateFlow.update { it.copy(serverKeyMaterialChanged = masterDiffers) }
    }

    /**
     * Puts this device's proven master-password wrap (from the crypto cache) back on the server, for when [VaultSyncState
     * .serverKeyMaterialChanged] is true and the user did not change the password elsewhere (R1-06 part 1). Needs the
     * vault unlocked. If the password was in fact changed on another device, this reverts that change. The server's
     * recovery wrap is kept as it is (V1 H1): a recovery key made on another device keeps working.
     */
    suspend fun reuploadCachedKeyMaterial() {
        opMutex.withLock {
            val active = activeSession()
            val cached = withContext(Dispatchers.IO) { store.readVaultCrypto() }?.takeIf { it.vaultId == active.vaultId.toString() }
                ?: throw IllegalStateException("no key material cached for this vault")
            val metadata = apiCall { vaultApi.getPasswordVault() }
            if (metadata.vaultId != active.vaultId) throw IllegalStateException("the account holds another vault")
            cryptoMutex.withLock {
                updateCrypto(metadata, cached.kdfSalt, VaultCrypto.KdfParameters(cached.memoryKiB, cached.iterations,
                    cached.parallelism), cached.wrappedDekNonce, cached.wrappedDekCiphertext, metadata.recoveryWrappedDekNonce,
                    metadata.recoveryWrappedDekCiphertext, active.vaultId, cached.ownerAccountId, masterProven = true)
            }
        }
    }

    // ------------------------------------------------------------------------------------------ vault adoption, restore

    /**
     * Makes the local snapshot the one of [vaultId] for [owner]. A first unlock on a new device or after a reinstall has
     * no snapshot yet; a snapshot of another vault or account (its rows, cursor and queue) must never be synchronised
     * into this vault, so it is replaced. What would be lost by that is set aside first ([LocalVaultStore.setAside]):
     * another vault of the same account that still holds entries ([hasOrphanedVault], [importOrphanedVault]), and
     * another account's data that exists only here (V1 H3). A copy of [vaultId] set aside earlier (another account used
     * the phone in between) becomes the snapshot again, so its queued rows upload now.
     */
    private fun adoptLocalVault(vaultId: UUID, owner: String?) {
        val id = vaultId.toString()
        val local = readLocal()
        if (local != null && local.vaultId == id && ownedBy(local.ownerAccountId, owner)) {
            if (local.ownerAccountId == null && owner != null) writeLocal(local.copy(ownerAccountId = owner))
            return
        }
        if (local != null) {
            val keep = if (ownedBy(local.ownerAccountId, owner)) local.holdsData() else local.holdsLocalOnlyData()
            if (keep) store.setAside()
        }
        val parked = store.setAsideVaults().firstOrNull { it.vault.vaultId == id && ownedBy(it.vault.ownerAccountId, owner) }
        val restored = parked?.let { store.restoreSetAside(id) }
        if (restored != null) {
            if (restored.ownerAccountId == null && owner != null) writeLocal(restored.copy(ownerAccountId = owner)) else adoptCache(restored)
        } else {
            writeLocal(LocalVaultFile(id, ownerAccountId = owner))
        }
        // A crypto cache of another vault never opens this one.
        store.readVaultCrypto()?.takeIf { it.vaultId != id }?.let { store.writeVaultCrypto(it.copy(vaultId = "")) }
        if (local != null) {
            if (store.readBiometricWrappedDek()?.entryId != id) store.clearBiometricWrappedDek()
            syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.UNKNOWN) }
        }
    }

    /**
     * Before the current snapshot is cleared (a new vault, a reset): another account's data that exists only here is set
     * aside for that account instead of being deleted. Then clears.
     */
    private fun clearLocalFilesKeepingOtherAccounts(owner: String?) {
        readLocal()?.let { if (!ownedBy(it.ownerAccountId, owner) && it.holdsLocalOnlyData()) store.setAside() }
        clearLocalFiles()
    }

    /**
     * Puts the open vault back on the account after the server lost it (404, decision 7): re-creates it with the cached
     * key material and the same vault id. The server reactivates a soft-deleted vault with the entry rows it held (V1 M4),
     * so the next sync pulls everything and compares: rows the server lacks go up again, a queued edit of the version the
     * server holds goes up, and any other difference is kept as a copy. Nothing is overwritten either way. The cached
     * recovery wrap is the server's latest the last sync saw, so a recovery key made on another device keeps working.
     * @throws ApiError 409 when the account meanwhile has another vault ([ServerVaultStatus.OTHER_VAULT])
     */
    suspend fun restoreVaultToAccount() {
        opMutex.withLock {
            val active = activeSession()
            val cached = withContext(Dispatchers.IO) { store.readVaultCrypto() }?.takeIf { it.vaultId == active.vaultId.toString() }
                ?: throw IllegalStateException("no key material cached for this vault")
            val body = PasswordVaultCreate(
                vaultId = active.vaultId,
                kdfAlgorithm = PasswordVaultCreate.KdfAlgorithm.ARGON2ID,
                kdfVersion = PasswordVaultCreate.KdfVersion._1,
                kdfSalt = cached.kdfSalt,
                kdfParameters = PasswordKdfParameters(cached.memoryKiB, cached.iterations, cached.parallelism),
                wrappedDekNonce = cached.wrappedDekNonce,
                wrappedDekCiphertext = cached.wrappedDekCiphertext,
                recoveryWrappedDekNonce = cached.recoveryWrappedDekNonce,
                recoveryWrappedDekCiphertext = cached.recoveryWrappedDekCiphertext,
                cryptoVersion = PasswordVaultCreate.CryptoVersion._1,
            )
            try {
                apiCall { vaultApi.createPasswordVault(body) }
            } catch (e: ApiError.Http) {
                if (e.status != 409) throw e
                // Another device may have restored this same vault a moment ago (V1 L3): then it is back, as wanted.
                val current = try {
                    apiCall { vaultApi.getPasswordVault() }
                } catch (_: ApiError) {
                    null
                }
                if (current?.vaultId != active.vaultId) {
                    syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.OTHER_VAULT) }
                    throw e
                }
            }
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    val local = requireLocal(active)
                    writeLocal(local.copy(serverCreatedAt = FORCE_FULL_PULL, serverVaultLost = false))
                }
            }
            syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.OK, lastError = null) }
            requestSync(allowReEnrol = true)
        }
    }

    /**
     * Switches this device to the vault the account now holds ([ServerVaultStatus.OTHER_VAULT]): opens it with its
     * [masterPassword], then imports the entries of the vault that was open here (identical entries are skipped), so
     * nothing written on this device is lost. If no vault is open, the old snapshot is kept for [importOrphanedVault].
     * Zeroes [masterPassword].
     */
    suspend fun switchToAccountVault(masterPassword: CharArray): UnlockResult = try {
        opMutex.withLock {
            val owner = accountId() ?: return@withLock UnlockResult.SignedOut
            val metadata = try {
                apiCall { vaultApi.getPasswordVault() }
            } catch (e: ApiError) {
                return@withLock fetchFailure(e)
            }
            val old = session?.takeIf { it.isUnlocked && it.vaultId != metadata.vaultId }
            val carried = old?.let { s -> readLocalIo()?.takeIf { it.vaultId == s.vaultId.toString() }?.let { decryptLive(s, it) } }.orEmpty()
            val result = unlockWithMetadata(metadata, masterPassword, owner)
            if (result == UnlockResult.Success && carried.isNotEmpty()) {
                syncOnce(rethrow = false) // pull the account vault first, so identical entries are recognised
                val imported = importInternal(carried, skipIdentical = true)
                // What did not fit in the free plan stays in the kept copy, for [importOrphanedVault] later.
                if (imported.overLimitCount == 0) old?.let { o -> withContext(Dispatchers.IO) { store.clearSetAside(o.vaultId.toString()) } }
            }
            result
        }
    } finally {
        Arrays.fill(masterPassword, '\u0000')
    }

    /** Set-aside snapshots of this account's other vaults that still hold entries (see [adoptLocalVault]). */
    private fun orphansOf(owner: String?): List<com.qalsmartkeyboard.data.passwordvault.SetAsideVault> {
        val current = readLocal()?.vaultId
        return store.setAsideVaults().filter { it.vault.vaultId != current && ownedBy(it.vault.ownerAccountId, owner) && it.vault.holdsData() }
    }

    /** True when a replaced snapshot of this account with entries is kept on this device (see [adoptLocalVault]). */
    fun hasOrphanedVault(): Boolean = orphansOf(accountId()).isNotEmpty()

    /**
     * Imports the entries of every preserved snapshot ([hasOrphanedVault]) that [oldMasterPassword] opens into the open
     * vault, skipping identical ones, then removes those snapshots; others (another password) stay for a later import,
     * and so do all of them when the free limit left entries out ([ImportResult.overLimitCount]).
     * Zeroes [oldMasterPassword].
     * @throws AEADBadTagException the password opens none of them
     */
    suspend fun importOrphanedVault(oldMasterPassword: CharArray): ImportResult = try {
        opMutex.withLock {
            activeSession()
            val orphans = withContext(Dispatchers.IO) { orphansOf(sessionOwner ?: accountId()) }
            if (orphans.isEmpty()) throw IllegalStateException("no preserved vault")
            val payloads = ArrayList<VaultEntryPayload>()
            val opened = ArrayList<String>()
            for (orphan in orphans) {
                val crypto = orphan.crypto ?: continue
                val params = VaultCrypto.KdfParameters(crypto.memoryKiB, crypto.iterations, crypto.parallelism)
                if (!params.isWithinClientBounds()) continue
                val dek = tryUnwrap(oldMasterPassword, crypto.kdfSalt, params, crypto.wrappedDekNonce, crypto.wrappedDekCiphertext) ?: continue
                val orphanSession = VaultSession(UUID.fromString(orphan.vault.vaultId), dek)
                try { payloads += decryptLive(orphanSession, orphan.vault) } finally { orphanSession.lock() }
                opened += orphan.vault.vaultId
            }
            if (opened.isEmpty()) throw AEADBadTagException("the password opens no preserved vault")
            val result = importInternal(payloads, skipIdentical = true)
            if (result.overLimitCount == 0) withContext(Dispatchers.IO) { opened.forEach(store::clearSetAside) }
            result
        }
    } finally {
        Arrays.fill(oldMasterPassword, '\u0000')
    }

    /** Removes the most recently preserved snapshot of this account ([hasOrphanedVault]); any older one stays. */
    fun discardOrphanedVault() {
        orphansOf(accountId()).firstOrNull()?.let { store.clearSetAside(it.vault.vaultId) }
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
        val local = readLocal() ?: return false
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

    /**
     * Unlocks with a cipher from a completed BiometricPrompt. Local only: no server call, so a server outage, a 404 or
     * no network never blocks it, and nothing about the server answer can remove the wrap (decision 7). The background
     * sync then checks that the server still holds this vault ([syncState]); until it does, the copy is read-only.
     */
    suspend fun unlockWithBiometric(cipher: javax.crypto.Cipher): UnlockResult = opMutex.withLock {
        val owner = accountId()
        val wrapped = withContext(Dispatchers.IO) { store.readBiometricWrappedDek() } ?: return@withLock UnlockResult.BiometricInvalidated
        val local = readLocalIo()
        if (local == null || local.vaultId != wrapped.entryId || !ownedBy(local.ownerAccountId, owner)) {
            store.clearBiometricWrappedDek()
            return@withLock UnlockResult.BiometricInvalidated
        }
        val dek = try {
            VaultKeystore.decryptWithAuthenticatedCipher(cipher, VaultCrypto.SealedBytes(wrapped.nonce.unb64(), wrapped.ciphertext.unb64()))
        } catch (e: java.security.GeneralSecurityException) {
            // A corrupt wrap (R1-18) never opens: remove it so the screen stops offering biometric unlock.
            store.clearBiometricWrappedDek()
            return@withLock UnlockResult.BiometricInvalidated
        } catch (e: IllegalArgumentException) {
            store.clearBiometricWrappedDek()
            return@withLock UnlockResult.BiometricInvalidated
        }
        openUnlocked(UUID.fromString(wrapped.entryId), dek, owner, provedSecret = false)
    }

    /** Kept for the current screens: true when unlocked. */
    suspend fun unlockWithBiometricCipher(cipher: javax.crypto.Cipher): Boolean = unlockWithBiometric(cipher) == UnlockResult.Success

    fun disableBiometricUnlock() {
        store.clearBiometricWrappedDek()
    }

    // ------------------------------------------------------------------------------------------ entries

    /**
     * Decrypted entries of the open vault, newest edit first. Reads the snapshot without the repository lock (the
     * autofill service calls this): files are replaced atomically, so a concurrent synchronisation never exposes a partial
     * or empty vault. Decrypted once per snapshot version while unlocked (R1-14); the copy is dropped on lock.
     */
    suspend fun entries(): List<EntryView> {
        val active = activeSession()
        val local = readLocalIo()?.takeIf { it.vaultId == active.vaultId.toString() } ?: return emptyList()
        decrypted?.let { if (it.source === local && it.session === active) return it.entries }
        val list = withContext(Dispatchers.Default) {
            local.entries.filter { !it.deleted }.mapNotNull { row ->
                runCatching {
                    active.decryptPayload(UUID.fromString(row.entryId), VaultCrypto.SealedBytes(row.nonce.unb64(), row.ciphertext.unb64()))
                        .let { EntryView(UUID.fromString(row.entryId), it, row.revision) }
                }.getOrNull()
            }.sortedByDescending { it.payload.updatedAt }
        }
        if (session === active && active.isUnlocked) {
            decrypted = DecryptedEntries(local, active, list)
            // A lock between the check and the write must not leave plaintext behind (V1 L2): lock() marks the session
            // locked before it clears this field, so one of the two clears always sees the other.
            if (!active.isUnlocked || session !== active) decrypted = null
        }
        return list
    }

    /**
     * Encrypts and stores an entry, then queues its upload and returns at once (the upload runs in a background sync).
     * When an existing entry's password changes, the old password is added to [VaultEntryPayload.previousPasswords]
     * (newest first, at most 5); the history of the stored entry wins over the caller's list.
     *
     * @throws VaultEntryTooLargeException the payload exceeds [VaultLimits.MAX_PLAINTEXT_BYTES] (nothing stored)
     * @throws VaultReadOnlyException the server does not hold this vault ([VaultSyncState.readOnly])
     * @throws VaultLimitReachedException a new entry, and the account may hold no more (changing an entry always works)
     */
    suspend fun saveEntry(payload: VaultEntryPayload, existingId: UUID? = null): UUID {
        val active = activeSession()
        requireWritable()
        if (existingId == null) requireRoom(active)
        val id = existingId ?: UUID.randomUUID()
        mutex.withLock { saveLocked(active, payload, id) }
        requestSync()
        return id
    }

    /** Whether one more entry may be added. Asks the server when this device believes the vault is full (Premium may be new). */
    suspend fun hasRoom(): Boolean = roomFor(activeSession(), 1) > 0

    private suspend fun requireRoom(active: VaultSession) {
        if (roomFor(active, 1) < 1) throw VaultLimitReachedException(readLocalIo()?.entryLimit ?: 0)
    }

    /**
     * How many entries may still be added, for someone who wants to add [wanted]. Uses the limit the last sync saw and asks
     * the server again only when that is not enough (or not known yet, for more than one entry). Without an answer the known
     * limit counts; a limit never heard of does not stop anyone, because the server has the last word at the upload.
     */
    private suspend fun roomFor(active: VaultSession, wanted: Int): Int {
        fun room(local: LocalVaultFile?): Int? {
            val limit = local?.takeIf { it.vaultId == active.vaultId.toString() }?.entryLimit ?: return null
            return if (limit == LocalVaultFile.UNLIMITED_ENTRIES) limit else (limit - local.entries.count { !it.deleted }).coerceAtLeast(0)
        }
        val known = room(readLocalIo())
        if (known != null && known >= wanted || known == null && wanted <= 1) return known ?: LocalVaultFile.UNLIMITED_ENTRIES
        try {
            val metadata = apiCall { vaultApi.getPasswordVault() }
            if (metadata.vaultId == active.vaultId) storeEntryLimit(active.vaultId.toString(), metadata)
        } catch (_: ApiError) {
            // Offline or a server in trouble: what this device knows decides.
        }
        return room(readLocalIo()) ?: LocalVaultFile.UNLIMITED_ENTRIES
    }

    /** Keeps the limit from [metadata]; when it leaves room, entries refused only for the limit go back into the queue. */
    private suspend fun storeEntryLimit(vaultId: String, metadata: PasswordVaultMetadata) {
        val limit = metadata.entryLimit ?: LocalVaultFile.UNLIMITED_ENTRIES
        val room = if (limit == LocalVaultFile.UNLIMITED_ENTRIES) limit else (limit - (metadata.entryCount ?: 0)).coerceAtLeast(0)
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val local = readLocal()?.takeIf { it.vaultId == vaultId } ?: return@withContext
                val back = local.rejectedUploads.filter { it.reason == ProblemCodes.PASSWORD_LIMIT_REACHED }.take(room)
                if (local.entryLimit == limit && back.isEmpty()) return@withContext
                writeLocal(local.copy(
                    entryLimit = limit,
                    pendingUploads = local.pendingUploads + back.map { it.entry },
                    rejectedUploads = local.rejectedUploads - back.toSet(),
                ))
            }
        }
    }

    private suspend fun saveLocked(active: VaultSession, payload: VaultEntryPayload, id: UUID) = withContext(Dispatchers.Default) {
        val now = clock()
        // A conflict pulled while locked is settled first, so the edit queued earlier survives as a copy (V1 M2).
        val local = withConflictsResolved(active, requireLocal(active), now)
        val old = local.entries.firstOrNull { it.entryId == id.toString() }
        val oldPayload = old?.takeIf { !it.deleted && it.ciphertext.isNotEmpty() }?.let { row ->
            runCatching { active.decryptPayload(id, VaultCrypto.SealedBytes(row.nonce.unb64(), row.ciphertext.unb64())) }.getOrNull()
        }
        val history = if (oldPayload == null) payload.previousPasswords else {
            val changed = oldPayload.password.isNotEmpty() && oldPayload.password != payload.password
            (if (changed) listOf(PreviousPassword(oldPayload.password, now)) + oldPayload.previousPasswords else oldPayload.previousPasswords)
        }.filter { it.password.isNotEmpty() && it.password != payload.password }.distinctBy { it.password }.take(VaultLimits.MAX_PREVIOUS_PASSWORDS)
        val final = payload.copy(updatedAt = now, createdAt = old?.createdAt?.takeIf { it > 0 } ?: payload.createdAt, previousPasswords = history)
        val size = VaultSession.encodedPayloadBytes(final)
        if (size > VaultLimits.MAX_PLAINTEXT_BYTES) throw VaultEntryTooLargeException(size)
        val sealed = active.encryptPayload(id, final)
        val encrypted = EncryptedVaultEntry(id.toString(), sealed.nonce.b64(), sealed.ciphertext.b64(), 1,
            old?.revision ?: 0, false, old?.createdAt ?: now, now, baseNonce = baseNonceFor(local, old))
        val merged = upsert(local, encrypted)
        writeLocal(merged.copy(
            pendingUploads = merged.pendingUploads.filter { it.entryId != encrypted.entryId } + encrypted,
            rejectedUploads = merged.rejectedUploads.filter { it.entry.entryId != encrypted.entryId },
            recentlyDeleted = merged.recentlyDeleted.filter { it.entryId != encrypted.entryId },
        ))
    }

    /** The server version a new local change of [old] is made on: that of a change already queued, else [old]'s own. */
    private fun baseNonceFor(local: LocalVaultFile, old: EncryptedVaultEntry?): String? {
        if (old == null) return null
        val queued = local.pendingUploads.firstOrNull { it.entryId == old.entryId }
        return if (queued != null) queued.baseNonce else old.nonce.ifEmpty { null }
    }

    /**
     * Deletes an entry locally and queues the deletion. Its last ciphertext stays in "Recently deleted" on this device
     * for 30 days ([recentlyDeleted], [restoreDeleted]).
     */
    suspend fun deleteEntry(id: UUID) {
        val active = activeSession()
        requireWritable()
        val changed = mutex.withLock {
            withContext(Dispatchers.Default) {
                val now = clock()
                val local = withConflictsResolved(active, requireLocal(active), now)
                val old = local.entries.firstOrNull { it.entryId == id.toString() }?.takeIf { !it.deleted } ?: return@withContext false
                val tombstone = old.copy(nonce = "", ciphertext = "", deleted = true, updatedAt = now, baseNonce = baseNonceFor(local, old))
                val merged = upsert(local, tombstone)
                writeLocal(merged.copy(
                    pendingUploads = merged.pendingUploads.filter { it.entryId != tombstone.entryId } + tombstone,
                    rejectedUploads = merged.rejectedUploads.filter { it.entry.entryId != tombstone.entryId },
                    recentlyDeleted = trash(merged.recentlyDeleted, old, now),
                ))
                true
            }
        }
        if (changed) requestSync()
    }

    /** Entries deleted on this device or by the server in the last 30 days, newest deletion first. */
    suspend fun recentlyDeleted(): List<DeletedEntryView> {
        val active = activeSession()
        val local = readLocalIo()?.takeIf { it.vaultId == active.vaultId.toString() } ?: return emptyList()
        return withContext(Dispatchers.Default) {
            local.recentlyDeleted.mapNotNull { d ->
                runCatching {
                    DeletedEntryView(UUID.fromString(d.entryId),
                        active.decryptPayload(UUID.fromString(d.entryId), VaultCrypto.SealedBytes(d.nonce.unb64(), d.ciphertext.unb64())), d.deletedAt)
                }.getOrNull()
            }.sortedByDescending { it.deletedAt }
        }
    }

    /**
     * Restores a recently deleted entry under its own id (or as a copy with a new id when a live entry with that id
     * exists again) and queues the upload. Returns the id it was restored under.
     * @throws VaultLimitReachedException the account may hold no more entries; it stays in "Recently deleted"
     */
    suspend fun restoreDeleted(id: UUID): UUID {
        val active = activeSession()
        requireWritable()
        requireRoom(active)
        val restored = mutex.withLock {
            val local = requireLocal(active)
            val deleted = local.recentlyDeleted.firstOrNull { it.entryId == id.toString() } ?: throw NoSuchElementException("not recently deleted")
            val payload = withContext(Dispatchers.Default) {
                active.decryptPayload(id, VaultCrypto.SealedBytes(deleted.nonce.unb64(), deleted.ciphertext.unb64()))
            }
            val current = local.entries.firstOrNull { it.entryId == id.toString() }
            val target = if (current == null || current.deleted) id else UUID.randomUUID()
            saveLocked(active, payload, target)
            if (target != id) {
                readLocal()?.let { writeLocal(it.copy(recentlyDeleted = it.recentlyDeleted.filter { d -> d.entryId != id.toString() })) }
            }
            target
        }
        requestSync()
        return restored
    }

    /**
     * Encrypts many entries with new ids in one snapshot write (R3 import) and queues them; the background sync uploads
     * them in chunks. Oversized payloads are skipped and reported by position; when the account may not hold them all
     * ([VaultSyncState.entryLimit]), the first ones that fit are stored and the rest are counted. [keepTimestamps] keeps each entry's own
     * `updatedAt` (restoring a Zekey export); otherwise it is the time of the import. `createdAt` is kept when set.
     */
    suspend fun importEntries(payloads: List<VaultEntryPayload>, keepTimestamps: Boolean = false): ImportResult {
        activeSession()
        requireWritable()
        return importInternal(payloads, skipIdentical = false, keepTimestamps = keepTimestamps)
    }

    private suspend fun importInternal(payloads: List<VaultEntryPayload>, skipIdentical: Boolean, keepTimestamps: Boolean = false): ImportResult {
        val active = activeSession()
        val existing = if (skipIdentical) entries().map { identityOf(it.payload) }.toHashSet() else HashSet()
        val room = roomFor(active, payloads.size)
        val tooLarge = ArrayList<Int>()
        var overLimit = 0
        val ids = ArrayList<UUID>()
        val rows = withContext(Dispatchers.Default) {
            val now = clock()
            payloads.mapIndexedNotNull { index, payload ->
                if (skipIdentical && !existing.add(identityOf(payload))) return@mapIndexedNotNull null
                val final = payload.copy(
                    updatedAt = if (keepTimestamps) payload.updatedAt.takeIf { it > 0 } ?: now else now,
                    createdAt = payload.createdAt.takeIf { it > 0 } ?: now,
                )
                if (VaultSession.encodedPayloadBytes(final) > VaultLimits.MAX_PLAINTEXT_BYTES) {
                    tooLarge += index
                    return@mapIndexedNotNull null
                }
                if (ids.size >= room) {
                    overLimit++
                    return@mapIndexedNotNull null
                }
                val id = UUID.randomUUID()
                ids += id
                val sealed = active.encryptPayload(id, final)
                EncryptedVaultEntry(id.toString(), sealed.nonce.b64(), sealed.ciphertext.b64(), 1, 0, false, now, now)
            }
        }
        if (rows.isNotEmpty()) {
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    val local = requireLocal(active)
                    writeLocal(local.copy(entries = local.entries + rows, pendingUploads = local.pendingUploads + rows))
                }
            }
            requestSync()
        }
        return ImportResult(ids, tooLarge, overLimit)
    }

    /**
     * Links a login to an app (package + signing-certificate SHA-256) or an exact host, so autofill and Credential
     * Manager offer it there (R2 P1). Deduplicated: returns false when the link already exists (nothing written). The
     * policy of what may be linked (no browsers, not Zekey itself, a readable certificate) is the caller's.
     *
     * @throws IllegalArgumentException malformed package, certificate or host
     * @throws LinkLimitException the entry already has [VaultLimits.MAX_LINKED_TARGETS] packages, certificates or domains
     */
    suspend fun linkLogin(entryId: UUID, target: LinkTarget): Boolean {
        val active = activeSession()
        requireWritable()
        val changed = mutex.withLock {
            val local = requireLocal(active)
            val row = local.entries.firstOrNull { it.entryId == entryId.toString() && !it.deleted } ?: throw NoSuchElementException("no such entry")
            val payload = withContext(Dispatchers.Default) {
                active.decryptPayload(entryId, VaultCrypto.SealedBytes(row.nonce.unb64(), row.ciphertext.unb64()))
            }
            val updated = linked(payload, target) ?: return@withLock false
            saveLocked(active, updated, entryId)
            true
        }
        if (changed) requestSync()
        return changed
    }

    private fun linked(payload: VaultEntryPayload, target: LinkTarget): VaultEntryPayload? = when (target) {
        is LinkTarget.App -> {
            require(PACKAGE_NAME.matches(target.packageName)) { "invalid package name" }
            val cert = target.certificateSha256.replace(":", "").uppercase(Locale.ROOT)
            require(CERT_SHA256.matches(cert)) { "a certificate digest is 64 hex characters" }
            val certs = payload.signingCertificates.map { it.replace(":", "").uppercase(Locale.ROOT) }
            val hasPackage = target.packageName in payload.androidPackageNames
            val hasCert = cert in certs
            if (hasPackage && hasCert) null else {
                if ((!hasPackage && payload.androidPackageNames.size >= VaultLimits.MAX_LINKED_TARGETS) ||
                    (!hasCert && payload.signingCertificates.size >= VaultLimits.MAX_LINKED_TARGETS)) throw LinkLimitException()
                payload.copy(
                    androidPackageNames = if (hasPackage) payload.androidPackageNames else payload.androidPackageNames + target.packageName,
                    signingCertificates = if (hasCert) payload.signingCertificates else payload.signingCertificates + cert,
                )
            }
        }
        is LinkTarget.Host -> {
            val host = CredentialMatcher.normalizeHost(target.host) ?: throw IllegalArgumentException("invalid host")
            if (payload.domains.any { CredentialMatcher.normalizeHost(it) == host }) null else {
                if (payload.domains.size >= VaultLimits.MAX_LINKED_TARGETS) throw LinkLimitException()
                payload.copy(domains = payload.domains + host)
            }
        }
    }

    // ------------------------------------------------------------------------------------------ drafts

    /**
     * Draft files are written, read and deleted one at a time, in the order asked for. On the shared pool a save still
     * being written when the person tapped Discard finished after the delete and brought the discarded form back.
     */
    private val draftIo = Dispatchers.IO.limitedParallelism(1)

    /**
     * Stores an editor draft (any text, e.g. the form as JSON) encrypted with the vault key under [name] (1-40 of a-z,
     * 0-9, -), so it survives a lock, a re-creation and a process death; [openDraft] returns it after unlocking the same
     * vault (R3-04). At most 64 KiB.
     */
    suspend fun sealDraft(name: String, text: String) {
        val active = activeSession()
        withContext(draftIo) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            try {
                require(bytes.size <= MAX_DRAFT_BYTES) { "draft too large" }
                val sealed = active.sealBytes(VaultCrypto.draftAad(active.vaultId, name), bytes)
                store.writeDraft(name, SealedDraft(active.vaultId.toString(), sealed.nonce.b64(), sealed.ciphertext.b64(), clock()))
            } finally {
                Arrays.fill(bytes, 0)
            }
        }
    }

    /** The draft stored under [name] for the open vault, or null (none, another vault, or unreadable). */
    suspend fun openDraft(name: String): VaultDraft? {
        val active = activeSession()
        return withContext(draftIo) {
            val draft = store.readDraft(name)?.takeIf { it.vaultId == active.vaultId.toString() } ?: return@withContext null
            val bytes = runCatching {
                active.openBytes(VaultCrypto.draftAad(active.vaultId, name), VaultCrypto.SealedBytes(draft.nonce.unb64(), draft.ciphertext.unb64()))
            }.getOrNull() ?: return@withContext null
            try { VaultDraft(String(bytes, Charsets.UTF_8), draft.savedAt) } finally { Arrays.fill(bytes, 0) }
        }
    }

    suspend fun clearDraft(name: String) = withContext(draftIo) { store.clearDraft(name) }

    // ------------------------------------------------------------------------------------------ synchronisation

    /**
     * Asks for a background synchronisation (production: a unique WorkManager job with a network constraint and
     * backoff, which also survives a process death). Called after every local write and every unlock; screens call it
     * when the list opens.
     */
    fun requestSync(allowReEnrol: Boolean = false) {
        if (allowReEnrol) reEnrolAllowed = true
        val requester = syncRequester
        if (requester != null) requester(this) else background.launch { syncNow() }
    }

    /**
     * Runs one synchronisation now and returns the resulting state; never throws (the error is in
     * [VaultSyncState.lastError]). Works while the vault is locked: rows are uploaded and downloaded as ciphertext; only
     * resolving an edit conflict (which re-encrypts a copy) waits for an unlocked session.
     */
    suspend fun syncNow(): VaultSyncState = syncOnce(rethrow = false)

    /** Like [syncNow] but throws the first failure. */
    suspend fun synchronise() {
        syncOnce(rethrow = true)
    }

    private suspend fun syncOnce(rethrow: Boolean): VaultSyncState = syncMutex.withLock {
        val owner = accountId()
        val local = readLocalIo()
        if (local == null || !ownedBy(local.ownerAccountId, owner)) return@withLock syncStateFlow.value
        if (owner == null) {
            syncStateFlow.update { it.copy(lastError = VaultSyncError.SIGNED_OUT) }
            if (rethrow) throw IllegalStateException("not signed in")
            return@withLock syncStateFlow.value
        }
        syncStateFlow.update { it.copy(running = true) }
        var failure: Exception? = null
        try {
            runSync(local.vaultId)
            val now = clock()
            prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
            syncStateFlow.update { it.copy(lastSyncedAt = now, lastError = null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
            syncStateFlow.update { it.copy(lastError = classify(e)) }
        } finally {
            syncStateFlow.update { it.copy(running = false) }
        }
        if (rethrow && failure != null) throw failure
        syncStateFlow.value
    }

    private suspend fun runSync(vaultId: String) {
        val first = try {
            apiCall { vaultApi.getPasswordVault() }
        } catch (e: ApiError.Http) {
            if (e.status == 404) {
                syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.MISSING) }
                markServerVaultLost(vaultId, true)
                throw ServerVaultProblem(VaultSyncError.VAULT_MISSING)
            }
            throw e
        }
        if (first.vaultId.toString() != vaultId) {
            syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.OTHER_VAULT) }
            markServerVaultLost(vaultId, true)
            throw ServerVaultProblem(VaultSyncError.OTHER_VAULT)
        }
        syncStateFlow.update { it.copy(serverVault = ServerVaultStatus.OK) }
        markServerVaultLost(vaultId, false)
        storeEntryLimit(vaultId, first)
        var deferred: Exception? = null
        // A recovery wrap confirmed here goes up first (or is dropped for a newer one); then the key material is compared.
        val metadata = try {
            uploadPendingRecoveryWrap(first.vaultId, first).metadata ?: first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            deferred = e // the entries still synchronise; the wrap is retried next time
            first
        }
        reconcileKeyMaterial(metadata)
        // A different createdAt for the same id: the vault was deleted and re-created (reactivated). Pull everything and
        // compare: rows the server lacks go up again, and differences are kept as copies (see upsertRemote).
        val createdAt = metadata.createdAt.toInstant().toEpochMilli()
        val known = readLocalIo()?.takeIf { it.vaultId == vaultId }?.serverCreatedAt
        val active = session?.takeIf { it.isUnlocked && it.vaultId == metadata.vaultId }
        registerDevice(allowReEnrol = active != null && reEnrolAllowed.also { reEnrolAllowed = false })
        if (known != createdAt) {
            // The change feed needs a registered device (a purged and re-created vault has no device rows), so the full
            // pull runs after registering; the new createdAt is stored only once that pull has succeeded.
            if (known != null) pullAll(vaultId, full = true)
            mutex.withLock {
                withContext(Dispatchers.IO) { readLocal()?.takeIf { it.vaultId == vaultId }?.let { writeLocal(it.copy(serverCreatedAt = createdAt)) } }
            }
        }
        try {
            uploadAll(active, vaultId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            deferred = deferred ?: e
        }
        // Downloads never depend on the upload succeeding (R1-01).
        val repaired = pullAll(vaultId)
        // A conflict pulled now is settled at once while unlocked, so the list never hides a local edit (V1 M2).
        if (active != null) resolveConflicts(active, vaultId)
        if (repaired && deferred == null) {
            // The pull found a rolled-back server and queued what it lost: upload that now rather than on the next sync.
            try {
                uploadAll(active, vaultId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                deferred = e
            }
        }
        deferred?.let { throw it }
    }

    /** Records whether the server still holds the vault of this snapshot (V1 M1: a lost vault's copy survives sign-out). */
    private suspend fun markServerVaultLost(vaultId: String, lost: Boolean) {
        if (readLocalIo()?.takeIf { it.vaultId == vaultId }?.serverVaultLost == lost) return
        mutex.withLock {
            withContext(Dispatchers.IO) { readLocal()?.takeIf { it.vaultId == vaultId }?.let { writeLocal(it.copy(serverVaultLost = lost)) } }
        }
    }

    /**
     * Uploads the queue in batches of [UPLOAD_BATCH]. A revision conflict (another device changed an entry this device
     * edited offline) rejects the whole batch: the other device's changes are pulled, each conflicting local edit is
     * kept as a separate copy (a stale local delete yields to the newer edit), and the queue is uploaded again. While
     * locked, conflicting rows wait for the next unlocked sync and the others go up; a conflicting row is never sent. A
     * batch refused as invalid (400) is re-sent row by row and every row the server refuses is set aside
     * ([LocalVaultFile.rejectedUploads]). So is a batch over the free limit: what fits goes up, the rest is set aside until
     * there is room ([storeEntryLimit]). Deletions go first, because they make room.
     */
    private suspend fun uploadAll(active: VaultSession?, vaultId: String) {
        if (active != null) resolveConflicts(active, vaultId)
        var resolved = false
        while (true) {
            val local = readLocalIo()?.takeIf { it.vaultId == vaultId } ?: return
            val blocked = conflictingIds(local)
            val rows = local.pendingUploads.filter { it.entryId !in blocked }.sortedByDescending { it.deleted }.take(UPLOAD_BATCH)
            if (rows.isEmpty()) return
            val result = try {
                sendBatch(rows)
            } catch (e: ApiError.Http) {
                when (e.status) {
                    409 -> {
                        if (resolved) {
                            // Still conflicting after a pull: rows the server no longer has at all (a re-created vault)
                            // are only found row by row ([sendOneByOne] sends them again as new).
                            if (!sendOneByOne(rows, vaultId)) throw e
                            continue
                        }
                        resolved = true
                        pullAll(vaultId)
                        if (active != null) resolveConflicts(active, vaultId)
                        continue
                    }
                    400 -> {
                        if (!sendOneByOne(rows, vaultId)) throw e
                        continue
                    }
                    403 -> {
                        if (e.code != ProblemCodes.PASSWORD_LIMIT_REACHED || !sendOneByOne(rows, vaultId)) throw e
                        continue
                    }
                    else -> throw e
                }
            }
            applyUploadResult(vaultId, rows, result)
        }
    }

    /**
     * Sends [rows] one at a time; returns whether anything changed (a row applied, set aside or rebased). A 409 with
     * `currentRevision` 0 means the server no longer has the row at all (a re-created vault drops rows without
     * tombstones): the row is rebased to revision 0 and sent again as new. Other conflicts stay queued.
     */
    private suspend fun sendOneByOne(rows: List<EncryptedVaultEntry>, vaultId: String): Boolean {
        var progress = false
        for (row in rows) {
            var current = row
            for (attempt in 0..1) {
                try {
                    applyUploadResult(vaultId, listOf(current), sendBatch(listOf(current)))
                    progress = true
                } catch (e: ApiError.Http) {
                    when (e.status) {
                        400 -> {
                            reject(vaultId, current, reasonOf(e))
                            progress = true
                        }
                        403 -> {
                            if (e.code != ProblemCodes.PASSWORD_LIMIT_REACHED) throw e
                            reject(vaultId, current, e.code)
                            progress = true
                        }
                        409 -> if (attempt == 0 && current.revision > 0 && currentRevisionOf(e) == 0L) {
                            val rebased = rebaseQueued(vaultId, current)
                            if (rebased != null) {
                                current = rebased
                                progress = true
                                continue
                            }
                        }
                        else -> throw e
                    }
                }
                break
            }
        }
        return progress
    }

    /** Moves a queued row (and its entry row) to base revision 0; returns the rebased row, or null if it changed meanwhile. */
    private suspend fun rebaseQueued(vaultId: String, row: EncryptedVaultEntry): EncryptedVaultEntry? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val local = readLocal()?.takeIf { it.vaultId == vaultId } ?: return@withContext null
            if (local.pendingUploads.none { it.entryId == row.entryId && it.sameContent(row) && it.revision == row.revision }) return@withContext null
            writeLocal(rebase(local, row.entryId, 0))
            row.copy(revision = 0)
        }
    }

    private suspend fun sendBatch(rows: List<EncryptedVaultEntry>): PasswordVaultEntryBatchResult {
        val batch = rows.map { row ->
            PasswordVaultEntryMutation(UUID.fromString(row.entryId), row.revision,
                row.nonce.ifEmpty { null }, row.ciphertext.ifEmpty { null },
                if (row.deleted) null else row.cryptoVersion, row.deleted)
        }
        val device = withContext(Dispatchers.IO) { store.deviceId() }
        return apiCall { vaultApi.mutatePasswordVaultEntries(PasswordVaultEntryBatch(device, batch)) }
    }

    /**
     * Applies an upload answer to the current snapshot (the user may have edited meanwhile): an unchanged queued row
     * leaves the queue; a newer edit of the same entry stays queued but moves its base revision to the one this upload
     * created, so it does not conflict with this device's own write.
     */
    private suspend fun applyUploadResult(vaultId: String, rows: List<EncryptedVaultEntry>, result: PasswordVaultEntryBatchResult) {
        val applied = result.results.associateBy { it.entryId.toString() }
        mutex.withLock {
            withContext(Dispatchers.IO) {
                var local = readLocal()?.takeIf { it.vaultId == vaultId } ?: return@withContext
                for (row in rows) {
                    val revision = applied[row.entryId]?.revision ?: continue
                    val pending = local.pendingUploads.map { p ->
                        if (p.entryId != row.entryId) p
                        else if (p.sameContent(row)) null
                        else if (p.revision == row.revision) p.copy(revision = revision, baseNonce = row.nonce.ifEmpty { null })
                        else p
                    }
                    val entries = local.entries.map { e ->
                        if (e.entryId == row.entryId && e.revision == row.revision) e.copy(revision = revision) else e
                    }
                    local = local.copy(entries = entries, pendingUploads = pending.filterNotNull())
                }
                // The batch result's vault revision is NOT a change-feed cursor: it includes other devices' revisions that
                // this device has not downloaded yet. The cursor moves only in pullAll.
                writeLocal(local)
            }
        }
    }

    private suspend fun reject(vaultId: String, row: EncryptedVaultEntry, reason: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val local = readLocal()?.takeIf { it.vaultId == vaultId } ?: return@withContext
            val queued = local.pendingUploads.firstOrNull { it.entryId == row.entryId && it.sameContent(row) } ?: return@withContext
            writeLocal(local.copy(
                pendingUploads = local.pendingUploads.filter { it !== queued },
                rejectedUploads = local.rejectedUploads.filter { it.entry.entryId != row.entryId } + RejectedUpload(queued, reason, clock()),
            ))
        }
    }

    /** Puts set-aside rows back into the queue (after a server change, or to try again); then syncs. */
    suspend fun retryRejectedUploads() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val local = readLocal() ?: return@withContext
                if (local.rejectedUploads.isEmpty()) return@withContext
                val back = local.rejectedUploads.map { it.entry }
                writeLocal(local.copy(
                    pendingUploads = local.pendingUploads.filter { p -> back.none { it.entryId == p.entryId } } + back,
                    rejectedUploads = emptyList(),
                ))
            }
        }
        requestSync()
    }

    /**
     * Applies the change feed in one snapshot write. Only revisions actually received move the cursor
     * ([LocalVaultFile.vaultRevision]). When the server's head is below the cursor, the server was rolled back (a
     * restore from backup, R1-07): everything is pulled again from 0, and local rows the server lost or holds in an
     * older version are queued again, so nothing synced from this device disappears. The same repair runs with [full]
     * (a re-created vault, see [LocalVaultFile.serverCreatedAt]). A purged and re-created vault restarts at revision 0,
     * which the head check also catches. Returns true when it ran that repair (rows may have been queued again).
     */
    private suspend fun pullAll(vaultId: String, full: Boolean = false): Boolean {
        val start = readLocalIo()?.takeIf { it.vaultId == vaultId } ?: return false
        val device = withContext(Dispatchers.IO) { store.deviceId() }
        var since = if (full) 0L else start.vaultRevision
        var rollback = full
        val rows = ArrayList<EncryptedVaultEntry>()
        while (true) {
            val page = apiCall { vaultApi.getPasswordVaultChanges(device, since, PAGE_SIZE) }
            if (!rollback && page.vaultRevision < start.vaultRevision) {
                rollback = true
                since = 0
                rows.clear()
                continue
            }
            for (change in page.propertyEntries) {
                rows += EncryptedVaultEntry(change.entryId.toString(), change.nonce.orEmpty(), change.ciphertext.orEmpty(),
                    change.cryptoVersion, change.revision, change.deleted,
                    change.createdAt.toInstant().toEpochMilli(), change.updatedAt.toInstant().toEpochMilli())
            }
            since = maxOf(since, page.propertyEntries.maxOfOrNull { it.revision } ?: since)
            if (!page.hasMore || page.propertyEntries.isEmpty()) break
        }
        if (rows.isEmpty() && !rollback) return false
        mutex.withLock {
            withContext(Dispatchers.IO) {
                var local = readLocal()?.takeIf { it.vaultId == vaultId } ?: return@withContext
                val now = clock()
                for (row in rows) local = upsertRemote(local, row, rollback, now)
                if (rollback) local = requeueMissing(local, rows.mapTo(HashSet()) { it.entryId })
                writeLocal(local.copy(vaultRevision = if (rollback) since else maxOf(local.vaultRevision, since)))
            }
        }
        return rollback
    }

    /**
     * A server row replaces the local one, except where a queued local edit was made on exactly that revision: the
     * edit is newer and stays visible until it is uploaded. A server deletion of a row this device can read keeps that
     * row's ciphertext in "Recently deleted" (R1-06 part 2).
     *
     * A queued edit made on another revision stays queued next to the stored server row; the differing revisions mark
     * the conflict, which [resolveConflicts] settles by keeping the edit as a copy (at once while unlocked, otherwise at
     * the next unlock, before any save: V1 M2).
     *
     * In [repair] (a rolled-back or re-created server vault) revision numbers may have been reused, so they prove
     * nothing (V1 M3). A queued edit goes up over the server row only when that row is exactly the version the edit was
     * made on ([EncryptedVaultEntry.baseNonce]); a synchronised local row that differs from the server's is not
     * re-uploaded over it unless the server row is clearly newer. Every other difference is kept as a copy.
     */
    private fun upsertRemote(local: LocalVaultFile, row: EncryptedVaultEntry, repair: Boolean, now: Long): LocalVaultFile {
        val pending = local.pendingUploads.firstOrNull { it.entryId == row.entryId }
        val current = local.entries.firstOrNull { it.entryId == row.entryId }
        if (pending != null) {
            // The server already holds exactly this change (an upload whose answer was lost): nothing is pending any more.
            if (pending.sameContent(row)) return upsert(local, row).let { it.copy(pendingUploads = it.pendingUploads.filter { p -> p.entryId != row.entryId }) }
            if (!repair) {
                if (pending.revision == row.revision) return local
            } else {
                if (pending.baseNonce != null && pending.baseNonce == row.nonce && !row.deleted) return rebase(local, row.entryId, row.revision)
                return markConflict(upsert(local, row), pending)
            }
        } else if (repair && current != null && !current.deleted && current.ciphertext.isNotEmpty() && !current.sameContent(row) &&
            current.revision >= row.revision
        ) {
            // The server lost this device's newer version, or another device wrote a newer one at a reused revision:
            // keep both (the local version becomes a copy) rather than overwrite either.
            return markConflict(upsert(local, row), current)
        }
        val withTrash = if (row.deleted && pending == null && current != null && !current.deleted && current.ciphertext.isNotEmpty()) {
            local.copy(recentlyDeleted = trash(local.recentlyDeleted, current, now))
        } else local
        return upsert(withTrash, row)
    }

    /** Queues [mine] as a conflict with the stored server row: it is never uploaded as is, only kept as a copy. */
    private fun markConflict(local: LocalVaultFile, mine: EncryptedVaultEntry): LocalVaultFile = local.copy(
        pendingUploads = local.pendingUploads.filter { it.entryId != mine.entryId } + mine.copy(revision = CONFLICT_REVISION),
    )

    private fun rebase(local: LocalVaultFile, entryId: String, revision: Long) = local.copy(
        entries = local.entries.map { if (it.entryId == entryId) it.copy(revision = revision) else it },
        pendingUploads = local.pendingUploads.map { if (it.entryId == entryId) it.copy(revision = revision) else it },
    )

    /** After a rollback: queue again every local row the server did not return (the server does not know it now). */
    private fun requeueMissing(local: LocalVaultFile, onServer: Set<String>): LocalVaultFile {
        val queued = local.pendingUploads.mapTo(HashSet()) { it.entryId }
        val lost = local.entries.filter { !it.deleted && it.entryId !in onServer && it.entryId !in queued }.map { it.copy(revision = 0) }
        val lostIds = lost.mapTo(HashSet()) { it.entryId }
        return local.copy(
            entries = local.entries.map { if (it.entryId in lostIds || (it.entryId in queued && it.entryId !in onServer)) it.copy(revision = 0) else it },
            pendingUploads = local.pendingUploads.map { if (it.entryId !in onServer) it.copy(revision = 0) else it } + lost,
        )
    }

    /** Queued rows whose entry the server changed since they were made (only known after a pull). */
    private fun conflictingIds(local: LocalVaultFile): Set<String> {
        val byId = local.entries.associateBy { it.entryId }
        return local.pendingUploads.filter { p -> byId[p.entryId]?.let { it.revision != p.revision } == true }.mapTo(HashSet()) { it.entryId }
    }

    /** Settles every conflict of the snapshot (see [withConflictsResolved]) and writes it when anything changed. */
    private suspend fun resolveConflicts(active: VaultSession, vaultId: String) = mutex.withLock {
        withContext(Dispatchers.Default) {
            val local = readLocal()?.takeIf { it.vaultId == vaultId } ?: return@withContext
            val resolved = withConflictsResolved(active, local, clock())
            if (resolved !== local) writeLocal(resolved)
        }
    }

    /**
     * Each queued change whose entry the server changed meanwhile (its revision differs from the stored server row's)
     * leaves the queue; an edit is kept as a separate entry with a new id, queued as new; a stale delete yields to the
     * newer change. Local only (no network); needs the open session to re-encrypt the copy. Returns [local] itself when
     * there is nothing to settle.
     */
    private fun withConflictsResolved(active: VaultSession, local: LocalVaultFile, now: Long): LocalVaultFile {
        val server = local.entries.associateBy { it.entryId }
        val conflicts = local.pendingUploads.filter { p -> server[p.entryId]?.let { it.revision != p.revision } == true }
        if (conflicts.isEmpty()) return local
        var result = local
        for (p in conflicts) {
            result = result.copy(pendingUploads = result.pendingUploads.filter { it.entryId != p.entryId })
            if (p.deleted) continue // the other device's newer change wins over a stale delete
            val payload = runCatching {
                active.decryptPayload(UUID.fromString(p.entryId), VaultCrypto.SealedBytes(p.nonce.unb64(), p.ciphertext.unb64()))
            }.getOrNull() ?: continue
            val copyId = UUID.randomUUID()
            val sealed = active.encryptPayload(copyId, payload.copy(updatedAt = now))
            val copy = EncryptedVaultEntry(copyId.toString(), sealed.nonce.b64(), sealed.ciphertext.b64(), 1, 0, false, now, now)
            result = upsert(result, copy).let { it.copy(pendingUploads = it.pendingUploads + copy) }
        }
        return result
    }

    // ------------------------------------------------------------------------------------------ catalogue, devices

    suspend fun catalogue(query: String? = null, category: String? = null, forceRefresh: Boolean = false): List<CachedWebsite> {
        val cached = withContext(Dispatchers.IO) { store.readCatalogue() }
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
                withContext(Dispatchers.IO) {
                    store.writeCatalogue(CachedCatalogue(catalogVersion = version.catalogVersion, websites = mapped, cachedAt = clock()))
                }
            }
            return mapped
        } catch (e: ApiError) {
            // Offline, a timeout or an unwell server: the cached catalogue is better than nothing.
            if (cached != null && (e.isOffline() || e.isServerTrouble())) {
                return cached.websites.filter {
                    (query.isNullOrBlank() || it.name.contains(query, true) || it.domains.any { d -> d.contains(query, true) }) &&
                        (category == null || it.category == category)
                }
            }
            throw e
        }
    }

    /** The catalogue kept on this device, without any network call, so a list can show at once and refresh behind it (R3-10). */
    suspend fun cachedCatalogue(): List<CachedWebsite> = withContext(Dispatchers.IO) { store.readCatalogue()?.websites.orEmpty() }

    /**
     * Whether the signed-in account already has a vault on the server: true, false (none, 404), or null when that cannot
     * be told (offline, server trouble, signed out), so the start screen shows only the action that fits (R3-09).
     */
    suspend fun accountVaultExists(): Boolean? = try {
        apiCall { vaultApi.getPasswordVault() }
        true
    } catch (e: ApiError.Http) {
        if (e.status == 404) false else null
    } catch (e: ApiError) {
        null
    }

    suspend fun devices() = apiCall { vaultApi.listPasswordVaultDevices() }.devices

    /** This installation's vault device id (the client-generated `deviceId`, not the server row id). */
    fun currentDeviceId(): UUID = store.deviceId()

    /** Revokes a device by its client-generated `deviceId` ([com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice.deviceId]). */
    suspend fun revokeDevice(deviceId: UUID) = apiCall { vaultApi.revokePasswordVaultDevice(deviceId) }

    /**
     * Deletes the vault on the server (a soft delete there) and everything on this device, then locks. Works while
     * locked: this is also "Reset vault" for a forgotten master password (decision 5; the screen asks for a typed
     * confirmation, and for deleting an open vault the master password or biometric, decision 12). A vault the server
     * no longer has (404) still wipes the local copy. Needs the server otherwise: nothing local is deleted when the
     * call fails, so the server vault and this copy never go separate ways.
     *
     * Only the vault this device holds is deleted on the server (V1 M5): when the account has meanwhile switched to
     * another vault (created on another device), that one stays and only this device's copy is removed. With no local
     * vault the account's vault is the one meant. Another account's data that exists only here is set aside, and
     * set-aside snapshots of other vaults stay.
     */
    suspend fun resetVault() {
        opMutex.withLock {
            val owner = accountId()
            val local = readLocalIo()?.takeIf { ownedBy(it.ownerAccountId, owner) }
            val onServer = try {
                apiCall { vaultApi.getPasswordVault() }.vaultId.toString()
            } catch (e: ApiError.Http) {
                if (e.status != 404) throw e
                null
            }
            if (onServer != null && (local == null || onServer == local.vaultId)) {
                try {
                    apiCall { vaultApi.deletePasswordVault() }
                } catch (e: ApiError.Http) {
                    if (e.status != 404) throw e
                }
            }
            lock()
            session = null
            sessionOwner = null
            pendingRecovery = null
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    clearLocalFilesKeepingOtherAccounts(owner)
                    local?.let { store.clearSetAside(it.vaultId) }
                }
            }
            clearRecoveryUnconfirmed()
            prefs.edit().remove(KEY_RECOVERY_REPLACED).apply()
            syncStateFlow.update { VaultSyncState() }
            prefs.edit().remove(KEY_LAST_SYNC).apply()
        }
    }

    /** Same as [resetVault]; kept for the current screens. */
    suspend fun deleteVault() = resetVault()

    fun generatePassword(options: PasswordGenerator.Options = PasswordGenerator.Options()) = PasswordGenerator.generate(options)

    /**
     * Registers this installation for synchronisation. The server refuses a revoked device (403); after an unlock that
     * proved the master password or recovery key ([allowReEnrol]) the installation enrols again under a new device id,
     * otherwise (biometric unlock, background sync) the refusal stands.
     */
    private suspend fun registerDevice(allowReEnrol: Boolean) {
        val device = withContext(Dispatchers.IO) { store.deviceId() }
        try {
            apiCall { vaultApi.registerPasswordVaultDevice(PasswordVaultDeviceRegister(device, deviceName, PasswordVaultDeviceRegister.Platform.ANDROID)) }
        } catch (e: ApiError.Http) {
            if (e.status != 403 || e.code == GUEST_NOT_ALLOWED || !allowReEnrol) throw e
            val fresh = withContext(Dispatchers.IO) { store.newDeviceId() }
            apiCall { vaultApi.registerPasswordVaultDevice(PasswordVaultDeviceRegister(fresh, deviceName, PasswordVaultDeviceRegister.Platform.ANDROID)) }
        }
    }

    // ------------------------------------------------------------------------------------------ local snapshot helpers

    private fun readLocal(): LocalVaultFile? {
        if (!localLoaded) synchronized(localLoadLock) {
            if (!localLoaded) {
                localCache = store.readVault()
                localLoaded = true
            }
        }
        return localCache
    }

    private suspend fun readLocalIo(): LocalVaultFile? = if (localLoaded) localCache else withContext(Dispatchers.IO) { readLocal() }

    /** Writes the snapshot (dropping "Recently deleted" rows past the retention) and publishes the sync state. */
    private fun writeLocal(file: LocalVaultFile) {
        val cutoff = clock() - VaultLimits.RECENTLY_DELETED_RETENTION_MILLIS
        val pruned = if (file.recentlyDeleted.any { it.deletedAt < cutoff }) file.copy(recentlyDeleted = file.recentlyDeleted.filter { it.deletedAt >= cutoff }) else file
        store.writeVault(pruned)
        synchronized(localLoadLock) {
            localCache = pruned
            localLoaded = true
        }
        publish(pruned)
    }

    /** Takes a snapshot the store has just written (a restored set-aside copy) as the in-memory copy. */
    private fun adoptCache(file: LocalVaultFile) {
        synchronized(localLoadLock) {
            localCache = file
            localLoaded = true
        }
        decrypted = null
        publish(file)
    }

    private fun clearLocalFiles() {
        store.clearVault()
        synchronized(localLoadLock) {
            localCache = null
            localLoaded = true
        }
        decrypted = null
        publish(null)
    }

    private fun publish(local: LocalVaultFile?) {
        syncStateFlow.update {
            it.copy(
                pendingCount = local?.pendingUploads?.size ?: 0,
                pendingIds = local?.pendingUploads.orEmpty().mapNotNull { r -> runCatching { UUID.fromString(r.entryId) }.getOrNull() }.toSet(),
                entryLimit = local?.entryLimit?.takeIf { l -> l != LocalVaultFile.UNLIMITED_ENTRIES },
                rejected = local?.rejectedUploads.orEmpty().map { r -> RejectedEntry(UUID.fromString(r.entry.entryId), r.reason, r.rejectedAt) },
            )
        }
    }

    private fun requireLocal(active: VaultSession): LocalVaultFile {
        val id = active.vaultId.toString()
        return readLocal()?.takeIf { it.vaultId == id }
            ?: LocalVaultFile(id, ownerAccountId = sessionOwner).also(::writeLocal)
    }

    private fun requireWritable() {
        if (syncStateFlow.value.readOnly) throw VaultReadOnlyException()
    }

    private fun ownedCrypto(owner: String?, local: LocalVaultFile?): CachedVaultCrypto? =
        store.readVaultCrypto()?.takeIf {
            it.vaultId.isNotEmpty() && ownedBy(it.ownerAccountId, owner) &&
                (local == null || (local.vaultId == it.vaultId && ownedBy(local.ownerAccountId, owner)))
        }

    private fun decryptLive(s: VaultSession, local: LocalVaultFile): List<VaultEntryPayload> =
        local.entries.filter { !it.deleted && it.ciphertext.isNotEmpty() }.mapNotNull { row ->
            runCatching { s.decryptPayload(UUID.fromString(row.entryId), VaultCrypto.SealedBytes(row.nonce.unb64(), row.ciphertext.unb64())) }.getOrNull()
        }

    private fun upsert(local: LocalVaultFile, row: EncryptedVaultEntry): LocalVaultFile {
        val rest = local.entries.filter { it.entryId != row.entryId }
        return local.copy(entries = rest + row)
    }

    private fun trash(list: List<DeletedEntry>, row: EncryptedVaultEntry, now: Long): List<DeletedEntry> =
        list.filter { it.entryId != row.entryId } + DeletedEntry(row.entryId, row.nonce, row.ciphertext, now)

    private fun cache(w: PasswordWebsite) = CachedWebsite(w.id.toString(), w.slug, w.name, w.canonicalUrl.toString(), w.domains,
        w.category.value, w.iconUrl?.toString(), w.androidPackageNames, w.signingCertificates, w.description, w.isVerified, w.sortOrder)

    private fun ByteArray.b64() = toByteString().base64()
    private fun String.unb64() = decodeBase64()?.toByteArray() ?: throw IllegalArgumentException("invalid base64")
    private fun VaultCrypto.KdfParameters.toApi() = PasswordKdfParameters(memoryKiB, iterations, parallelism)
    private fun PasswordKdfParameters.toLocal() = VaultCrypto.KdfParameters(memoryKiB, iterations, parallelism)

    /** A sync stopped because the server does not hold this vault. */
    private class ServerVaultProblem(val error: VaultSyncError) : IllegalStateException(error.name)

    private companion object {
        const val UPLOAD_BATCH = 50
        /** The base revision of a queued row that conflicts with the stored server row; such a row is never sent. */
        const val CONFLICT_REVISION = -1L
        /** A `serverCreatedAt` no server sends: the next sync pulls everything and compares (after a restore). */
        const val FORCE_FULL_PULL = 0L
        const val PAGE_SIZE = 200
        const val DEFAULT_GRACE_MILLIS = 60_000L
        const val MAX_GRACE_MILLIS = 5 * 60_000L
        const val MAX_DRAFT_BYTES = 64 * 1024
        const val KEY_LAST_SYNC = "lastSyncedAt"
        const val KEY_RECOVERY_UNCONFIRMED = "recoveryKeyUnconfirmedVault"
        const val KEY_RECOVERY_REPLACED = "recoveryKeyReplacedVault"
        const val GUEST_NOT_ALLOWED = "GUEST_NOT_ALLOWED"
        const val REVISION_CONFLICT = "REVISION_CONFLICT"
        val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+").let { r -> Regex("(?=.{1,255}$)${r.pattern}") }
        val CERT_SHA256 = Regex("[0-9A-F]{64}")

        /** Session ends the user did not ask for: they only lock (decision 8). */
        val INVOLUNTARY_ENDS = setOf(SignedOutReason.REFRESH_REJECTED, SignedOutReason.ACCESS_TOKEN_REJECTED, SignedOutReason.REFRESH_TOKEN_REUSED)

        /** A file without an owner predates account binding; with no signed-in account there is nothing to compare. */
        fun ownedBy(fileOwner: String?, current: String?): Boolean = fileOwner == null || current == null || fileOwner == current

        fun ApiError.isOffline(): Boolean = this is ApiError.Network || this is ApiError.Timeout

        fun ApiError.isServerTrouble(): Boolean =
            this is ApiError.RateLimited || this is ApiError.Unexpected || (status ?: 0) >= 500

        fun LocalVaultFile.holdsData(): Boolean = entries.any { !it.deleted } || pendingUploads.isNotEmpty()

        /** Data that exists only on this device: queued or refused uploads, or entries of a vault the server lost. */
        fun LocalVaultFile.holdsLocalOnlyData(): Boolean =
            pendingUploads.isNotEmpty() || rejectedUploads.isNotEmpty() || (serverVaultLost && entries.any { !it.deleted })

        fun EncryptedVaultEntry.sameContent(other: EncryptedVaultEntry): Boolean =
            nonce == other.nonce && ciphertext == other.ciphertext && deleted == other.deleted

        fun sameMasterWrap(m: PasswordVaultMetadata, c: CachedVaultCrypto): Boolean =
            m.kdfSalt == c.kdfSalt && m.wrappedDekNonce == c.wrappedDekNonce && m.wrappedDekCiphertext == c.wrappedDekCiphertext &&
                m.kdfParameters.memoryKiB == c.memoryKiB && m.kdfParameters.iterations == c.iterations &&
                m.kdfParameters.parallelism == c.parallelism

        /** Two payloads that would look like the same login or note to the user. */
        fun identityOf(p: VaultEntryPayload): List<Any> =
            listOf(p.kind, p.websiteName, p.websiteUrl, p.username, p.email, p.password, p.notes, p.secureNote)

        /** The `currentRevision` extension of a 409 REVISION_CONFLICT, if present. */
        fun currentRevisionOf(e: ApiError.Http): Long? =
            (e.extensions["currentRevision"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()

        /** The `currentCryptoRevision` extension of a 409 on the key-material update, if the server sent it. */
        fun currentCryptoRevisionOf(e: ApiError.Http): Long? =
            (e.extensions["currentCryptoRevision"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()

        fun reasonOf(e: ApiError.Http): String =
            e.fieldErrors.firstOrNull()?.let { "${it.field ?: "entry"}:${it.code}" } ?: e.code

        fun fetchFailure(e: ApiError): UnlockResult = when {
            e is ApiError.SignedOut || e.status == 401 -> UnlockResult.SignedOut
            e.status == 403 && e.code == GUEST_NOT_ALLOWED -> UnlockResult.SignedOut
            e.status == 404 -> UnlockResult.NoVault
            e.isOffline() -> UnlockResult.OfflineWithoutCache
            else -> UnlockResult.ServerTrouble(e.status, e.code)
        }

        fun classify(e: Exception): VaultSyncError = when {
            e is ServerVaultProblem -> e.error
            e is ApiError && (e is ApiError.SignedOut || e.status == 401) -> VaultSyncError.SIGNED_OUT
            e is ApiError && e.status == 403 && e.code == GUEST_NOT_ALLOWED -> VaultSyncError.SIGNED_OUT
            e is ApiError && e.status == 403 -> VaultSyncError.DEVICE_REVOKED
            e is ApiError && e.isOffline() -> VaultSyncError.OFFLINE
            e is ApiError && e.isServerTrouble() -> VaultSyncError.SERVER_UNAVAILABLE
            else -> VaultSyncError.UNKNOWN
        }

        fun UnlockResult.toLegacyException(): Exception = when (this) {
            UnlockResult.WrongPassword, UnlockResult.WrongRecoveryKey -> AEADBadTagException("wrong password or recovery key")
            UnlockResult.OfflineWithoutCache -> ApiError.Network(java.io.IOException("vault metadata unavailable offline"))
            UnlockResult.SignedOut -> ApiError.Http(ProblemDetails(401, "UNAUTHENTICATED", null, null, null, null, emptyList(), emptyMap()))
            UnlockResult.UnsupportedParameters -> UnsupportedVaultParametersException()
            is UnlockResult.ServerTrouble -> ApiError.Unexpected(status)
            else -> IllegalStateException("vault unlock failed: $this")
        }
    }
}

/** Checks a typed-back recovery key group (decision 4). */
object RecoveryKeys {
    /** The last dash-separated group of a displayed recovery key. */
    fun lastGroup(recoveryKey: String): String = recoveryKey.substringAfterLast('-')

    /** True when [typed] (case, spaces and dashes ignored) equals the last group of [recoveryKey]. */
    fun matchesLastGroup(recoveryKey: String, typed: String): Boolean {
        val expected = lastGroup(recoveryKey).uppercase(Locale.ROOT)
        val given = typed.uppercase(Locale.ROOT).filter { it != '-' && !it.isWhitespace() }
        return expected.isNotEmpty() && java.security.MessageDigest.isEqual(expected.toByteArray(), given.toByteArray())
    }
}
