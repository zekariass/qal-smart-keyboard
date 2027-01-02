package com.qalsmartkeyboard.app.passwordmanager

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewModelScope
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.autofill.AutofillEnablement
import com.qalsmartkeyboard.app.autofill.RequesterVerifier
import com.qalsmartkeyboard.app.creative.activityViewModel
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.CredentialLinkPolicy
import com.qalsmartkeyboard.data.passwordvault.ImportException
import com.qalsmartkeyboard.data.passwordvault.ImportFormat
import com.qalsmartkeyboard.data.passwordvault.ImportPlan
import com.qalsmartkeyboard.data.passwordvault.PasswordImport
import com.qalsmartkeyboard.data.passwordvault.PlainCsvExport
import com.qalsmartkeyboard.data.passwordvault.ZekeyExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.qalsmartkeyboard.ime.R as ImeR

/** Screens that show decrypted vault data or act on the open vault: leaving them is forced when the vault locks. */
private val UNLOCKED_SCREENS = setOf(
    "dashboard", "add", "detail", "security", "devices", "changepw", "setnewpw", "recovery", "sync", "recentlydeleted", "importold",
    "import", "export", "exportplain", "quickaccess",
)

/** How long the vault stays open while a system file picker has the app in the background. */
private const val FILE_PICKER_GRACE_MS = 180_000L

/** How long the vault stays open while the person is in Android's settings switching on autofill, so setup does not end at the unlock screen. */
private const val SETTINGS_GRACE_MS = 180_000L

/** Where the list's contents stand (R3-10): the first read has not finished, it failed, or it did. */
private enum class LoadState { LOADING, LOADED, FAILED }

/** Screens that show the sync and read-only banners above their content. */
private val BANNER_SCREENS = setOf("dashboard", "add", "detail", "security", "sync", "recentlydeleted")

/**
 * The screen the host starts on. A vault that was prepared but not yet created (its recovery key is waiting to be
 * confirmed) resumes at the key, and an open vault with an unconfirmed new recovery key asks for it again (R3-01).
 */
private fun initialScreen(repository: PasswordVaultRepository): String = when {
    repository.isUnlocked() -> if (repository.recoveryKeyUnconfirmed) "recovery" else "dashboard"
    repository.preparedRecoveryKey() != null -> "createkey"
    repository.hasLocalVault() -> "unlock"
    else -> "start"
}

/**
 * Password Manager flow: account gate, setup/recovery/unlock, dashboard, catalogue-backed add flow, details,
 * generator and security settings. UI layer only — all cryptography, storage and sync live in the repository.
 * Navigation and busy/error state live in [VaultViewModel], so a rotation does not end a flow; no secret does.
 *
 * @param revealPrompt asks for the fingerprint or screen lock before a stored secret is shown once the vault has been open
 *   for more than five minutes (U5.2); null uses the system BiometricPrompt. Tests pass a fake.
 * @param onUpgrade opens the plans screen, for someone who reached the free limit on saved passwords.
 */
@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun PasswordManagerHost(
    repository: PasswordVaultRepository,
    account: AccountStatus,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
    revealPrompt: RevealPrompt? = null,
    onUpgrade: () -> Unit = {},
) {
    val vm = activityViewModel { VaultViewModel() }
    val scope = vm.viewModelScope
    val uiScope = rememberCoroutineScope()
    // Only the first composition picks the start screen; later ones (rotation) keep the one the ViewModel holds.
    remember(vm) { if (vm.screen.isEmpty()) vm.screen = initialScreen(repository); true }
    var entries by remember { mutableStateOf<List<PasswordVaultRepository.EntryView>>(emptyList()) }
    var entriesState by remember { mutableStateOf(LoadState.LOADING) }
    var refreshing by remember { mutableStateOf(false) }
    var websites by remember { mutableStateOf<List<CachedWebsite>>(emptyList()) }
    var websitesLoading by remember { mutableStateOf(false) }
    var websitesFailed by remember { mutableStateOf(false) }
    var vaultDevices by remember { mutableStateOf<List<PasswordVaultDevice>?>(null) }
    var devicesFailed by remember { mutableStateOf(false) }
    var devicesTick by remember { mutableIntStateOf(0) }
    var deletedItems by remember { mutableStateOf<List<DeletedEntryView>>(emptyList()) }
    var autoLockSeconds by remember { mutableIntStateOf(repository.autoLockSeconds) }
    var biometricUnlockOn by remember { mutableStateOf(repository.canUseBiometricUnlock()) }
    var showAutofillPrompt by remember { mutableStateOf(false) }
    var showBiometricOffer by remember { mutableStateOf(false) }
    var recoveryTick by remember { mutableIntStateOf(0) }
    var leaveDialog by remember { mutableStateOf(false) }
    var discardEditorDialog by remember { mutableStateOf(false) }
    var discardPrompt by remember { mutableStateOf<String?>(null) }
    var switchDialog by remember { mutableStateOf(false) }
    var reuploadDialog by remember { mutableStateOf(false) }
    var limitDialog by remember { mutableStateOf(false) }
    var orphanAvailable by remember { mutableStateOf(false) }
    var startStatus by remember { mutableStateOf(StartStatus.CHECKING) }
    var startTick by remember { mutableIntStateOf(0) }
    var unlockFocusTick by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    // Only a strong biometric can unlock a Keystore key per use; without one the toggle would have nothing to enrol.
    val biometricSupported = remember(context) {
        BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    }
    val registered = account == AccountStatus.Registered && !vm.needsSignIn
    val unlocked by repository.unlocked.collectAsState()
    val syncState by repository.syncState.collectAsState()
    val screen = vm.screen
    val editing = vm.editingId?.let { id -> entries.firstOrNull { it.id == id } }

    fun notice(message: String) {
        uiScope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }
    // The confirmation after a copy (R3-05): sensitive values also say when they leave the clipboard.
    val onCopied = remember(resources) {
        { kind: CopyNotice ->
            val seconds = (VaultClipboard.CLEAR_AFTER_MS / 1000).toInt()
            notice(if (kind == CopyNotice.SENSITIVE) resources.getString(R.string.pm_copied_sensitive, seconds) else resources.getString(R.string.pm_copied))
        }
    }

    // Showing a stored secret (U5.2): at once within five minutes of the unlock, else after the fingerprint or screen lock.
    // A phone with neither asks for the master password instead (U5.2b). A cancelled prompt says nothing; one that failed
    // says the value stays hidden.
    val passwordReveal = remember(repository) {
        MasterPasswordReveal(verify = repository::verifyMasterPassword, throttle = repository.revealPasswordThrottle)
    }
    val revealGate = remember(context, repository, revealPrompt, passwordReveal) {
        val prompt = revealPrompt
            ?: (context as? FragmentActivity)?.let(::biometricRevealPrompt)
            ?: RevealPrompt { _, onFailure -> onFailure(RevealPromptFailure.UNAVAILABLE) }
        FreshUnlockRevealGate(repository.unlockMoment, prompt.orWhenUnavailable(passwordReveal)) { failure ->
            if (failure != RevealPromptFailure.CANCELLED) notice(resources.getString(R.string.pm_reveal_failed))
        }
    }

    // Vault screens never appear in screenshots, screen recordings, casts or the Recents thumbnail.
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity?.setRecentsScreenshotEnabled(false)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity?.setRecentsScreenshotEnabled(true)
        }
    }
    // Leaving the password manager (not a rotation) forgets where the user was.
    DisposableEffect(vm, activity) {
        onDispose { if (activity?.isChangingConfigurations != true) vm.reset() }
    }

    fun run(creating: Boolean = false, action: suspend () -> Unit) {
        // Set before the coroutine starts: a second tap that arrives before it does is already refused (R3-07).
        vm.busy = true; vm.error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: VaultLimitReachedException) {
                limitDialog = true
            } catch (e: Exception) {
                if (VaultMessages.needsSignIn(e)) vm.needsSignIn = true else vm.error = VaultMessages.forException(e, creating)
            } finally {
                vm.busy = false
            }
        }
    }

    /** Reads the entries again: loading until the first read ends, failed (with a retry) when it throws. */
    suspend fun reloadEntries() {
        try {
            entries = repository.entries()
            entriesState = LoadState.LOADED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entriesState = LoadState.FAILED
        }
    }

    LaunchedEffect(account) { if (account == AccountStatus.Registered) vm.needsSignIn = false }
    // A lock from anywhere (auto-lock, sign-out, the lock button) drops every decrypted value held by this screen. The
    // form draft stays sealed in the repository; the next unlock offers it again (R3-04).
    LaunchedEffect(unlocked, screen) {
        // A lock ends the master-password step too: its answer would no longer count.
        if (!unlocked) passwordReveal.cancel()
        if (!unlocked && screen in UNLOCKED_SCREENS) {
            entries = emptyList(); entriesState = LoadState.LOADING; vaultDevices = null; deletedItems = emptyList()
            vm.onLocked()
            vm.go(if (repository.hasLocalVault()) "unlock" else "start", keepError = true)
        }
    }
    LaunchedEffect(screen) {
        if (screen in setOf("dashboard", "detail", "add", "sync") && repository.isUnlocked()) {
            if (screen == "dashboard" && entries.isEmpty()) entriesState = LoadState.LOADING
            reloadEntries()
            if (screen == "detail" && vm.editingId != null && entries.none { it.id == vm.editingId }) vm.go("dashboard")
        }
        if (screen == "add" && vm.editor?.isEditing != true) {
            // Show what this phone has at once, then refresh behind it (R3-10).
            websitesFailed = false
            websites = repository.cachedCatalogue()
            websitesLoading = true
            try {
                websites = repository.catalogue()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                websitesFailed = true
            }
            websitesLoading = false
        }
        if (screen == "recentlydeleted" && repository.isUnlocked()) deletedItems = runCatching { repository.recentlyDeleted() }.getOrDefault(emptyList())
        if (screen == "security") {
            autoLockSeconds = repository.autoLockSeconds
            biometricUnlockOn = repository.canUseBiometricUnlock()
        }
        if (screen == "unlock") biometricUnlockOn = repository.canUseBiometricUnlock()
    }
    LaunchedEffect(screen, devicesTick) {
        if (screen == "devices") {
            devicesFailed = false
            try {
                vaultDevices = repository.devices()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                devicesFailed = true
            }
        }
    }
    // The list syncs when it opens (a password saved on another phone shows up without locking) and says when it cannot.
    LaunchedEffect(screen, unlocked) {
        if (screen == "dashboard" && unlocked && !vm.needsSignIn) {
            orphanAvailable = withContext(Dispatchers.IO) { repository.hasOrphanedVault() }
            if (VaultHostPolicy.shouldSyncOnOpen(repository.syncState.value, System.currentTimeMillis())) {
                repository.syncNow()
                if (vm.screen == "dashboard") reloadEntries()
            }
        }
    }
    // The start screen asks the server whether this account already has a vault (R3-09).
    LaunchedEffect(screen, registered, startTick) {
        if (screen == "start" && registered) {
            startStatus = StartStatus.CHECKING
            startStatus = when (repository.accountVaultExists()) {
                true -> StartStatus.HAS_VAULT
                false -> StartStatus.NO_VAULT
                null -> StartStatus.UNKNOWN
            }
        }
    }

    // ------------------------------------------------------------------ the add/edit form's draft (R3-04)

    /** Seals what is typed. A form that is back to unchanged takes its own sealed copy away, never one it did not write. */
    suspend fun sealOrClear(editor: EditorDraftState) {
        try {
            if (editor.isDirty()) {
                editor.hasSealedCopy = true
                repository.sealDraft(ENTRY_DRAFT_NAME, editor.toJson())
            } else if (editor.hasSealedCopy) {
                repository.clearDraft(ENTRY_DRAFT_NAME)
                editor.hasSealedCopy = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort: the form stays open and the next change tries again.
        }
    }

    fun sealEditor(editor: EditorDraftState) {
        scope.launch { sealOrClear(editor) }
    }
    // While the form is open, what is typed is sealed with the vault key shortly after each change, so a lock, a Back swipe
    // away from the app or a process death does not take it. Plain text never reaches disk.
    val openEditor = vm.editor
    if (screen == "add" && unlocked && openEditor != null) {
        LaunchedEffect(openEditor) {
            snapshotFlow { openEditor.snapshot() }.debounce(400).collect { sealOrClear(openEditor) }
        }
    }
    // Leaving the app seals at once: the auto-lock may follow within seconds.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && vm.screen == "add" && repository.isUnlocked()) vm.editor?.let { sealEditor(it) }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun startEditor(existing: PasswordVaultRepository.EntryView?) {
        vm.editingId = existing?.id
        vm.editor = EditorDraftState(existing)
        vm.go("add")
    }

    /** Opens an empty form, or the way to Premium when the free plan has no room: nobody types a password in vain. */
    fun startAdding() {
        if (!vm.busy) run { if (repository.hasRoom()) startEditor(null) else limitDialog = true }
    }

    /** Closes the form for good (saved or discarded): the sealed copy goes too. Editing returns to the entry, adding to the list. */
    fun closeEditor() {
        val wasEditing = vm.editor?.isEditing == true
        vm.editor = null
        scope.launch { runCatching { repository.clearDraft(ENTRY_DRAFT_NAME) } }
        if (!wasEditing) vm.editingId = null
        vm.go(if (wasEditing) "detail" else "dashboard")
    }

    /** After an unlock: offer the form that was open when the vault locked, if it is still fresh (R3-04). */
    suspend fun restoreDraftIfAny() {
        val sealed = repository.openDraft(ENTRY_DRAFT_NAME) ?: return
        if (!VaultHostPolicy.draftIsFresh(sealed.savedAt, System.currentTimeMillis())) {
            repository.clearDraft(ENTRY_DRAFT_NAME)
            return
        }
        val cached = repository.cachedCatalogue()
        val restored = EditorDraftState.fromJson(sealed.text, { id -> entries.firstOrNull { it.id == id } }, { id -> cached.firstOrNull { it.id == id } })
        if (restored == null) {
            repository.clearDraft(ENTRY_DRAFT_NAME)
            return
        }
        fun openRestored() {
            // A grant that arrives after the person moved on (or the vault locked) does not pull them into the form.
            if (vm.screen != "dashboard" || vm.editor != null || !repository.isUnlocked()) return
            vm.editor = restored
            vm.editingId = restored.initial?.id
            vm.go("add")
            notice(resources.getString(R.string.pm_draft_restored))
        }
        // The form shows notes and a secure note as text: a draft of a saved entry with either goes through the reveal gate
        // (U5.2). Refused, the sealed draft stays and the next unlock offers it again.
        if (EditorReveal.draftShowsSecret(restored)) revealGate.request(::openRestored) else openRestored()
    }
    LaunchedEffect(screen, unlocked, entriesState) {
        if (screen == "dashboard" && unlocked && entriesState == LoadState.LOADED && !vm.draftChecked && vm.editor == null) {
            try {
                restoreDraftIfAny()
            } catch (e: CancellationException) {
                throw e // interrupted (another screen opened): not checked yet, the next visit to the list tries again
            } catch (_: Exception) {
                // An unreadable draft is not offered.
            }
            vm.draftChecked = true
        }
    }

    // Android never enables autofill silently — the user must confirm a system dialog. Prompt once after
    // unlock; afterwards the security-settings row is the visible path (it shows the live status).
    fun maybePromptAutofill() {
        if (!repository.autofillPromptShown && !AutofillEnablement.fullyEnabled(context)) {
            repository.autofillPromptShown = true
            showAutofillPrompt = true
        }
    }

    /** The setup screen after a vault was created (R2 P7); it ends on the list. */
    fun openQuickAccessAfterCreation() {
        // The setup screen replaces the one-time autofill dialog: it covers autofill and more, and stays reachable from Security.
        repository.autofillPromptShown = true
        vm.afterQuickAccess = "dashboard"
        vm.quickAccessFirst = true
        vm.go("quickaccess")
    }

    /**
     * The vault just opened (or was created): show the list, unless a new recovery key still waits for confirmation. A
     * vault that was just created offers fingerprint unlock first, then the quick-access setup screen (R3-05, R2 P7).
     */
    suspend fun finishUnlock(created: Boolean = false) {
        reloadEntries()
        vm.lockedByUser = false
        vm.afterRecovery = "dashboard"
        vm.go(if (repository.recoveryKeyUnconfirmed) "recovery" else "dashboard")
        if (!created) {
            maybePromptAutofill()
        } else if (VaultHostPolicy.shouldOfferBiometric(biometricSupported, repository.canUseBiometricUnlock())) {
            showBiometricOffer = true
        } else {
            openQuickAccessAfterCreation()
        }
    }

    /** One message per outcome (R1-02): a wrong password, a missing copy, a signed-out account and a server problem differ. */
    suspend fun handle(result: UnlockResult) {
        when (result) {
            UnlockResult.Success -> finishUnlock()
            UnlockResult.SignedOut -> vm.needsSignIn = true
            UnlockResult.NoVault -> { vm.error = R.string.pm_err_no_vault; vm.go("start", keepError = true) }
            UnlockResult.BiometricInvalidated -> {
                vm.error = R.string.pm_err_biometric_invalidated
                biometricUnlockOn = repository.canUseBiometricUnlock()
            }
            else -> vm.error = VaultMessages.forUnlock(result)
        }
    }

    suspend fun createVault(typedLastGroup: String, discardLocalEntries: Boolean) {
        try {
            repository.createPreparedVault(typedLastGroup, discardLocalEntries)
        } catch (e: LocalVaultNotEmptyException) {
            discardPrompt = typedLastGroup
            return
        }
        finishUnlock(created = true)
    }

    suspend fun wipeVault() {
        repository.resetVault()
        entries = emptyList(); entriesState = LoadState.LOADING; vm.onLocked(); vaultDevices = null
        vm.go("start")
    }

    // ------------------------------------------------------------------ import and export (R3 sections 2 and 3)

    fun closeImport() {
        vm.closeImport()
        vm.go(vm.afterImport)
    }

    fun openImport(from: String) {
        vm.closeImport()
        vm.import = ImportSession()
        vm.afterImport = from
        vm.go("import")
    }

    /** Reads the chosen file at once: a CSV becomes the preview, a Zekey export asks for its password first. The file is never copied or logged. */
    fun beginImport(uri: Uri) {
        val session = ImportSession().also { vm.closeImport(); vm.import = it }
        vm.go("import")
        run {
            val bytes = withContext(Dispatchers.IO) { VaultTransferFiles.read(context, uri) }
            if (ZekeyExport.looksLikeExport(bytes)) {
                session.encrypted = bytes
                session.stage = ImportSession.Stage.PASSWORD
            } else {
                val existing = repository.entries().map { it.payload }
                session.plan = withContext(Dispatchers.Default) {
                    try {
                        val parsed = PasswordImport.parseCsv(bytes)
                        ImportPlan.build(parsed, existing).also { parsed.wipe() }
                    } finally {
                        bytes.fill(0)
                    }
                }
                session.stage = ImportSession.Stage.PREVIEW
            }
        }
    }

    // The system file picker backgrounds the app: the vault is kept from locking while it is open (it may still lock if the
    // person takes long; the address then waits for the next unlock). No storage permission, only the address is kept.
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        repository.endGrace()
        if (uri != null) {
            if (repository.isUnlocked()) beginImport(uri) else vm.pendingImportUri = uri
        }
    }
    fun chooseImportFile() {
        vm.error = null
        repository.grantGrace(FILE_PICKER_GRACE_MS)
        try {
            importLauncher.launch(arrayOf("*/*"))
        } catch (e: ActivityNotFoundException) {
            repository.endGrace()
            vm.error = R.string.pm_import_err_unreadable
        }
    }
    LaunchedEffect(unlocked, screen) {
        val pending = vm.pendingImportUri
        if (pending != null && unlocked && screen == "dashboard") {
            vm.pendingImportUri = null
            vm.afterImport = "dashboard"
            beginImport(pending)
        }
    }

    suspend fun finishImport(session: ImportSession) {
        val plan = session.plan ?: return
        val format = plan.preview.format
        val result = repository.importEntries(plan.payloads(session.policy), keepTimestamps = format == ImportFormat.ZEKEY)
        plan.wipe()
        session.plan = null
        session.done = ImportDone(result.importedIds.size, plan.preview.tooLargeCount + result.tooLargeIndexes.size, format, result.overLimitCount)
        session.stage = ImportSession.Stage.DONE
        reloadEntries()
    }

    /** The picker answered: write what it was opened for to the chosen document. A cancelled picker writes nothing. */
    fun finishExport(uri: Uri?) {
        repository.endGrace()
        val pending = vm.pendingExport
        vm.pendingExport = null
        if (uri == null || pending == null) return
        scope.launch {
            val saved = try {
                val bytes = when (pending) {
                    is PendingExport.Encrypted -> pending.bytes
                    PendingExport.PlainCsv -> withContext(Dispatchers.Default) { PlainCsvExport.write(repository.entries().map { it.payload }) }
                }
                try {
                    withContext(Dispatchers.IO) { VaultTransferFiles.write(context, uri, bytes) }
                } finally {
                    if (pending == PendingExport.PlainCsv) bytes.fill(0)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            notice(
                resources.getString(
                    when {
                        !saved -> R.string.pm_export_failed
                        pending == PendingExport.PlainCsv -> R.string.pm_export_plain_saved
                        else -> R.string.pm_export_saved
                    },
                ),
            )
            if (saved && vm.screen in setOf("export", "exportplain")) vm.go("security")
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(VaultTransferFiles.ENCRYPTED_MIME)) { uri ->
        finishExport(uri)
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(VaultTransferFiles.CSV_MIME)) { uri ->
        finishExport(uri)
    }
    fun launchExportPicker(pending: PendingExport) {
        vm.pendingExport = pending
        repository.grantGrace(FILE_PICKER_GRACE_MS)
        val now = System.currentTimeMillis()
        try {
            if (pending is PendingExport.Encrypted) exportLauncher.launch(VaultTransferFiles.encryptedName(now)) else csvLauncher.launch(VaultTransferFiles.csvName(now))
        } catch (e: ActivityNotFoundException) {
            repository.endGrace()
            vm.pendingExport = null
            vm.error = R.string.pm_export_failed
        }
    }

    /**
     * Encrypts with [password] first (it is not needed again), then opens the picker; the file is written when it answers.
     * Only for a person who proved who they are just now (V2 M5): see [exportEncrypted] and the fingerprint path on the
     * export screen.
     */
    suspend fun encryptAndPick(password: String) {
        val chars = password.toCharArray()
        try {
            val payloads = repository.entries().map { it.payload }
            if (payloads.isEmpty()) {
                vm.error = R.string.pm_export_empty
                return
            }
            val bytes = withContext(Dispatchers.Default) { ZekeyExport.encrypt(payloads, chars, System.currentTimeMillis()) }
            launchExportPicker(PendingExport.Encrypted(bytes))
        } finally {
            chars.fill('\u0000')
        }
    }

    /**
     * The encrypted export after [masterPassword] was checked. With the master password as the file's password the two are
     * the same; an export password of the person's own needs the master password typed on a confirmation step too, as the
     * plain export does (V2 M5): whoever sets that password can open the file.
     */
    fun exportEncrypted(password: String, masterPassword: String) {
        if (vm.busy) return
        run {
            if (!repository.verifyMasterPassword(masterPassword.toCharArray())) {
                vm.error = R.string.pm_err_wrong_password
                return@run
            }
            encryptAndPick(password)
        }
    }


    /** The master password or fingerprint was confirmed: the picker opens, and the CSV is made when it answers. */
    fun confirmPlainExport() {
        launchExportPicker(PendingExport.PlainCsv)
    }

    fun goBack() {
        vm.error = null
        if (switchDialog) { switchDialog = false; return }
        when (screen) {
            "setup" -> vm.go("start")
            "createkey" -> leaveDialog = true
            "recovery" -> if (repository.pendingRecoveryKey() != null) leaveDialog = true else vm.go(vm.afterRecovery)
            "devices", "changepw", "sync", "recentlydeleted" -> vm.go("security")
            "quickaccess" -> { vm.quickAccessFirst = false; vm.go(vm.afterQuickAccess) }
            "setnewpw" -> vm.go("changepw")
            "importold" -> vm.go("dashboard")
            "import" -> {
                val session = vm.import
                when (session?.stage) {
                    ImportSession.Stage.PASSWORD, ImportSession.Stage.PREVIEW -> {
                        // Back from the preview or the password step drops what was read; the file is chosen again.
                        session.wipe(); session.stage = ImportSession.Stage.CHOOSE
                    }
                    else -> closeImport()
                }
            }
            "export" -> vm.go("security")
            "exportplain" -> vm.go("export")
            // Step 2 of a new entry returns to the website picker, an edit to the entry; anything typed asks first (R3-04).
            "add" -> {
                val editor = vm.editor
                when {
                    editor == null || editor.atPicker -> closeEditor()
                    editor.isDirty() -> discardEditorDialog = true
                    !editor.isEditing -> editor.backToPicker()
                    else -> closeEditor()
                }
            }
            "detail" -> { vm.editingId = null; vm.go("dashboard") }
            "security" -> vm.go("dashboard")
            // With no vault file on this phone, the unlock screen came from the start screen: back goes there.
            "unlock" -> if (repository.hasLocalVault()) onBack() else vm.go("start")
            else -> onBack()
        }
    }

    // System back mirrors the in-app navigation: sub-screens step back inside the vault, entry screens leave it.
    // A recovery key that was shown asks first: leaving keeps the pending key (the app asks again) but not silently.
    androidx.activity.compose.BackHandler { goBack() }

    fun biometricPrompt(onCipher: (javax.crypto.Cipher) -> Unit, encrypt: Boolean, onDismissed: () -> Unit = {}) {
        val host = context as? FragmentActivity
        if (host == null) { onDismissed(); return }
        val cipher = if (encrypt) repository.biometricEncryptCipher() else repository.biometricDecryptCipher()
        if (cipher == null) {
            vm.error = if (encrypt) R.string.pm_biometric_unavailable else R.string.pm_err_biometric_invalidated
            biometricUnlockOn = repository.canUseBiometricUnlock()
            onDismissed()
            return
        }
        val prompt = BiometricPrompt(host, ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    result.cryptoObject?.cipher?.let(onCipher)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onDismissed()
            })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(resources.getString(R.string.pm_biometric_title))
                .setSubtitle(resources.getString(R.string.pm_biometric_subtitle))
                .setNegativeButtonText(resources.getString(R.string.pm_cancel)).build(),
            BiometricPrompt.CryptoObject(cipher),
        )
    }

    fun unlockWithFingerprint() {
        biometricPrompt(
            onCipher = { cipher -> run { handle(repository.unlockWithBiometric(cipher)) } },
            encrypt = false,
            onDismissed = { unlockFocusTick++ },
        )
    }
    // The fingerprint prompt opens by itself when the unlock screen does (not after the person pressed Lock): a fingerprint
    // and one tap on a row is all it takes to get a password (R3-05).
    LaunchedEffect(screen, biometricUnlockOn) {
        if (VaultHostPolicy.shouldAutoPromptBiometric(screen, biometricUnlockOn, vm.lockedByUser, vm.biometricPromptShown, vm.needsSignIn)) {
            vm.biometricPromptShown = true
            unlockWithFingerprint()
        }
    }

    // "Save as file" for a recovery key: the system's create-document picker, no storage permission. The vault is kept from
    // locking while the picker is open (it backgrounds the app), and the key is read at the moment of writing.
    val saveKeyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(RecoveryKeyFile.MIME_TYPE)) { uri ->
        repository.endGrace()
        if (uri != null) {
            scope.launch {
                val key = repository.pendingRecoveryKey() ?: repository.preparedRecoveryKey()
                val saved = key != null && withContext(Dispatchers.IO) { RecoveryKeyFile.write(context, uri, key) }
                notice(resources.getString(if (saved) R.string.pm_key_file_saved else R.string.pm_key_file_failed))
            }
        }
    }
    fun saveKeyAsFile() {
        repository.grantGrace()
        try {
            saveKeyLauncher.launch(RecoveryKeyFile.SUGGESTED_NAME)
        } catch (e: ActivityNotFoundException) {
            repository.endGrace()
            vm.error = R.string.pm_key_file_failed
        }
    }

    // "Set up quick access" (R2 P7): each button opens the system screen that changes the item; the vault is kept from locking
    // meanwhile, and the screen reads its rows again when the app comes back to the front.
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { repository.endGrace() }
    fun openSystem(intent: Intent) {
        repository.grantGrace(SETTINGS_GRACE_MS)
        if (!AutofillEnablement.launch({ settingsLauncher.launch(it) }, intent)) repository.endGrace()
    }
    fun enableBiometricFromSetup() {
        biometricPrompt(onCipher = { cipher ->
            if (runCatching { repository.enableBiometricUnlock(cipher) }.isFailure) vm.error = R.string.pm_biometric_unavailable
            biometricUnlockOn = repository.canUseBiometricUnlock()
        }, encrypt = true)
    }
    fun quickAccessAction(row: QuickAccessRow) {
        when (row.item) {
            QuickAccessItem.AUTOFILL -> openSystem(AutofillEnablement.settingsIntent(context, AutofillEnablement.Surface.AUTOFILL))
            QuickAccessItem.CREDENTIAL_MANAGER -> openSystem(AutofillEnablement.settingsIntent(context, AutofillEnablement.Surface.CREDENTIAL_MANAGER))
            QuickAccessItem.CHROME -> openSystem(AutofillEnablement.chromeAutofillSettingsIntent())
            QuickAccessItem.BIOMETRIC ->
                if (row.state == QuickAccessState.OFF) enableBiometricFromSetup() else openSystem(Intent(Settings.ACTION_SECURITY_SETTINGS))
            QuickAccessItem.KEYBOARD ->
                if (row.keyboard == KeyboardFact.NOT_ENABLED) openSystem(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                else runCatching { context.getSystemService(InputMethodManager::class.java)?.showInputMethodPicker() }
        }
    }

    val recoveryUnconfirmed = remember(screen, recoveryTick, syncState) { repository.recoveryKeyUnconfirmed }
    // The vault follows the app's own light or dark choice (U5.1).
    val appDark = ZekeyTheme.colors.isDark

    CompositionLocalProvider(LocalCopyNotice provides onCopied) {
    VaultBackdrop(dark = appDark) {
    Scaffold(
        containerColor = Color.Transparent,
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            // A pill with the plus and "Add password". A plain FloatingActionButton with a Row (not the extended variant) so the text is
            // part of the button's own merged semantics and a screen reader announces it.
            if (screen == "dashboard" && !vm.needsSignIn && entries.isNotEmpty()) FloatingActionButton(
                onClick = ::startAdding,
                shape = CircleShape,
                containerColor = VaultColors.Primary,
                contentColor = Color.White,
            ) {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(ImeR.drawable.zk_ic_plus), null)
                    Text(stringResource(R.string.pm_add_password), style = MaterialTheme.typography.labelLarge)
                }
            }
        },
    ) { padding ->
        // The soft keyboard pushes the content up instead of covering the lower fields and the Save button (R3-16): the
        // Scaffold's own insets are marked as used, so the keyboard's inset is added once and not on top of the bars'.
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VaultColors.Primary, trackColor = VaultColors.PrimarySoft)
            // A wrong master password is shown in the unlock screen's own field, not in a banner above it.
            vm.error?.takeUnless { screen == "unlock" && it == R.string.pm_err_wrong_password }?.let { VaultErrorBanner(stringResource(it)) }
            if (unlocked && screen in BANNER_SCREENS && !vm.needsSignIn) {
                VaultStatusBanners(
                    state = syncState,
                    recoveryUnconfirmed = recoveryUnconfirmed && screen == "dashboard",
                    actionsEnabled = !vm.busy,
                    onRestore = { run(creating = true) { repository.restoreVaultToAccount() } },
                    onSwitch = { switchDialog = true },
                    onReuploadKeys = { reuploadDialog = true },
                    onConfirmRecovery = { vm.afterRecovery = "dashboard"; vm.go("recovery") },
                    onOpenSync = { vm.go("sync") },
                    onAcknowledgeRecoveryReplaced = { repository.acknowledgeRecoveryKeyReplaced() },
                )
                if (screen == "dashboard" && orphanAvailable && !syncState.readOnly) {
                    OrphanVaultBanner(enabled = !vm.busy) { vm.go("importold") }
                }
            }
            when {
                vm.needsSignIn || (!registered && (screen == "start" || screen == "setup")) -> SignInRequiredScreen(onSignIn)
                switchDialog -> SwitchVaultScreen(
                    busy = vm.busy,
                    onConfirm = { password -> switchDialog = false; run { handle(repository.switchToAccountVault(password.toCharArray())) } },
                    onBack = { switchDialog = false },
                )
                screen == "start" -> VaultStartScreen(
                    status = startStatus,
                    onCreate = { vm.go("setup") },
                    onUnlock = { vm.go("unlock") },
                    onCheckAgain = { startTick++ },
                )
                // Step 1 of creating: choose the password. Nothing is sent; the key is shown next (decision 4).
                screen == "setup" -> VaultSetupScreen(busy = vm.busy, onBack = ::goBack) { password ->
                    run(creating = true) {
                        repository.prepareVault(password.toCharArray())
                        vm.go("createkey")
                    }
                }
                // Step 2: the key, and the vault is created on the server only after its last group is typed back.
                screen == "createkey" -> {
                    val key = remember(screen) { repository.preparedRecoveryKey() }
                    if (key == null) {
                        LaunchedEffect(Unit) { vm.go("setup") }
                    } else {
                        RecoveryKeyConfirmScreen(
                            title = stringResource(R.string.pm_create_key_title),
                            explain = stringResource(R.string.pm_create_key_explain),
                            recoveryKey = key,
                            confirmLabel = stringResource(R.string.pm_create_key_confirm),
                            busy = vm.busy,
                            onConfirm = { typed -> run(creating = true) { createVault(typed, discardLocalEntries = false) } },
                            onBack = ::goBack,
                            onSaveFile = ::saveKeyAsFile,
                        )
                    }
                }
                screen == "recovery" -> {
                    val pending = remember(screen, recoveryTick) { repository.pendingRecoveryKey() }
                    if (pending == null) {
                        val unconfirmed = remember(screen, recoveryTick) { repository.recoveryKeyUnconfirmed }
                        RecoveryIntroScreen(
                            unconfirmed = unconfirmed,
                            busy = vm.busy,
                            onCreate = { run { repository.createRecoveryKey(); recoveryTick++ } },
                            onKeepCurrent = { repository.cancelRecoveryKey(); recoveryTick++; vm.go(vm.afterRecovery) },
                            onBack = ::goBack,
                        )
                    } else {
                        RecoveryKeyConfirmScreen(
                            title = stringResource(R.string.pm_new_key_title),
                            explain = stringResource(R.string.pm_new_key_explain),
                            recoveryKey = pending,
                            confirmLabel = stringResource(R.string.pm_new_key_confirm),
                            busy = vm.busy,
                            onConfirm = { typed ->
                                run {
                                    repository.commitRecoveryKey(typed)
                                    recoveryTick++
                                    vm.go(vm.afterRecovery)
                                }
                            },
                            onBack = ::goBack,
                            onSaveFile = ::saveKeyAsFile,
                        )
                    }
                }
                screen == "unlock" -> UnlockVaultScreen(
                    busy = vm.busy,
                    biometricAvailable = biometricUnlockOn,
                    focusPasswordAtStart = !VaultHostPolicy.shouldAutoPromptBiometric("unlock", biometricUnlockOn, vm.lockedByUser, vm.biometricPromptShown, vm.needsSignIn),
                    focusTick = unlockFocusTick,
                    onBack = ::goBack,
                    onBiometric = ::unlockWithFingerprint,
                    onUnlock = { password -> run { handle(repository.unlockVault(password.toCharArray())) } },
                    onRecover = { key, password -> run { handle(repository.recoverVault(key, password.toCharArray())) } },
                    onReset = { run { wipeVault() } },
                    passwordError = vm.error?.takeIf { it == R.string.pm_err_wrong_password }?.let { stringResource(it) },
                )
                screen == "add" -> {
                    val editor = vm.editor
                    if (editor == null) {
                        // Reached without a form (a restored screen name): start a fresh one for the entry in view.
                        LaunchedEffect(Unit) { vm.editor = EditorDraftState(editing) }
                    } else AddCredentialScreen(
                        state = editor,
                        websites = websites,
                        websitesLoading = websitesLoading,
                        websitesFailed = websitesFailed,
                        existing = entries,
                        busy = vm.busy,
                        onGenerate = { repository.generatePassword(it) },
                        generatorOptions = remember { repository.generatorOptions },
                        onGeneratorOptions = { repository.generatorOptions = it },
                        onBack = ::goBack,
                        onCancel = { if (editor.isDirty()) discardEditorDialog = true else closeEditor() },
                        onSave = { payload, id ->
                            if (!vm.busy) run {
                                // V2 M4: an edit is applied to the entry as stored now; fields changed elsewhere meanwhile
                                // (a password updated by an autofill save or another device) are not put back.
                                val current = if (editor.isEditing) repository.entries().firstOrNull { it.id == id }?.payload else null
                                val merged = editor.changedElsewhere(current)
                                val toSave = if (current != null) editor.payloadFor(current, System.currentTimeMillis()) else payload
                                repository.saveEntry(toSave, id)
                                reloadEntries()
                                closeEditor()
                                if (merged) notice(resources.getString(R.string.pm_edit_merged))
                            }
                        },
                        saveBlockedReason = if (syncState.readOnly) stringResource(R.string.pm_ro_save_blocked) else null,
                        revealGate = revealGate,
                    )
                }
                screen == "quickaccess" -> {
                    val probe = remember(context) { QuickAccessChecks.system(context) }
                    QuickAccessScreen(
                        read = { QuickAccessChecks.rows(probe, biometricSupported, biometricUnlockOn) },
                        afterCreation = vm.quickAccessFirst,
                        onAction = ::quickAccessAction,
                        onBack = ::goBack,
                        refreshKey = biometricUnlockOn,
                    )
                }
                screen == "security" -> SecurityScreen(
                    onBack = ::goBack,
                    onOpenQuickAccess = { vm.afterQuickAccess = "security"; vm.quickAccessFirst = false; vm.go("quickaccess") },
                    onExport = { vm.go("export") },
                    onImport = { openImport("security") },
                    autoLockSeconds = autoLockSeconds,
                    onAutoLockSeconds = { repository.autoLockSeconds = it; autoLockSeconds = it },
                    onOpenDevices = { vaultDevices = null; vm.go("devices") },
                    onOpenChangePassword = { vm.go("changepw") },
                    biometricEnabled = biometricUnlockOn,
                    biometricSupported = biometricSupported,
                    onEnableBiometric = {
                        biometricPrompt(onCipher = { cipher ->
                            if (runCatching { repository.enableBiometricUnlock(cipher) }.isFailure) vm.error = R.string.pm_biometric_unavailable
                            biometricUnlockOn = repository.canUseBiometricUnlock()
                        }, encrypt = true)
                    },
                    onDisableBiometric = { repository.disableBiometricUnlock(); biometricUnlockOn = repository.canUseBiometricUnlock() },
                    syncState = syncState,
                    onOpenSync = { vm.go("sync") },
                    onOpenNewRecoveryKey = { vm.afterRecovery = "security"; vm.go("recovery") },
                    onOpenRecentlyDeleted = { vm.go("recentlydeleted") },
                    onDeleteVaultWithPassword = { password ->
                        run {
                            if (repository.verifyMasterPassword(password.toCharArray())) wipeVault() else vm.error = R.string.pm_err_wrong_password
                        }
                    },
                    onDeleteVaultWithBiometric = {
                        biometricPrompt(onCipher = { cipher ->
                            run { if (repository.verifyBiometric(cipher)) wipeVault() else vm.error = R.string.pm_err_biometric_invalidated }
                        }, encrypt = false)
                    },
                )
                screen == "import" -> {
                    val session = vm.import
                    if (session == null) {
                        LaunchedEffect(Unit) { vm.import = ImportSession() }
                    } else when (session.stage) {
                        ImportSession.Stage.CHOOSE -> ImportChooseScreen(
                            blockedReason = if (syncState.readOnly) stringResource(R.string.pm_ro_save_blocked) else null,
                            busy = vm.busy,
                            onChoose = ::chooseImportFile,
                            onBack = ::goBack,
                        )
                        ImportSession.Stage.PASSWORD -> ImportPasswordScreen(
                            busy = vm.busy,
                            onBack = ::goBack,
                            onOpen = { password ->
                                run {
                                    val chars = password.toCharArray()
                                    try {
                                        val file = session.encrypted ?: return@run
                                        val existing = repository.entries().map { it.payload }
                                        session.plan = withContext(Dispatchers.Default) {
                                            val parsed = PasswordImport.fromZekeyExport(ZekeyExport.decrypt(file, chars))
                                            ImportPlan.build(parsed, existing).also { parsed.wipe() }
                                        }
                                        session.encrypted = null
                                        file.fill(0)
                                        session.stage = ImportSession.Stage.PREVIEW
                                    } finally {
                                        chars.fill('\u0000')
                                    }
                                }
                            },
                        )
                        ImportSession.Stage.PREVIEW -> session.plan?.let { plan ->
                            ImportPreviewScreen(
                                preview = plan.preview,
                                policy = session.policy,
                                busy = vm.busy,
                                onPolicy = { session.policy = it },
                                onImport = { if (!vm.busy) run { finishImport(session) } },
                                onBack = ::goBack,
                                room = syncState.entryLimit?.let { (it - entries.size).coerceAtLeast(0) },
                            )
                        }
                        ImportSession.Stage.DONE -> session.done?.let { done -> ImportDoneScreen(done, onDone = { closeImport() }, onUpgrade = onUpgrade) }
                    }
                }
                screen == "export" -> ExportScreen(
                    busy = vm.busy,
                    onSaveWithMaster = { master -> exportEncrypted(master, master) },
                    onSaveWithOwn = ::exportEncrypted,
                    // The export with the person's own password, confirmed with the fingerprint instead (V2 M5).
                    onSaveWithOwnBiometric = { exportPassword ->
                        if (!vm.busy) biometricPrompt(onCipher = { cipher ->
                            run { if (repository.verifyBiometric(cipher)) encryptAndPick(exportPassword) else vm.error = R.string.pm_err_biometric_invalidated }
                        }, encrypt = false)
                    },
                    biometricAvailable = biometricUnlockOn,
                    onPlain = { vm.go("exportplain") },
                    onBack = ::goBack,
                )
                screen == "exportplain" -> ReauthScreen(
                    title = stringResource(R.string.pm_export_plain_title),
                    body = stringResource(R.string.pm_export_plain_warning),
                    confirmLabel = stringResource(R.string.pm_export_plain_confirm),
                    biometricAvailable = biometricUnlockOn,
                    onPassword = { password ->
                        run {
                            if (repository.verifyMasterPassword(password.toCharArray())) confirmPlainExport() else vm.error = R.string.pm_err_wrong_password
                        }
                    },
                    onBiometric = {
                        biometricPrompt(onCipher = { cipher ->
                            run { if (repository.verifyBiometric(cipher)) confirmPlainExport() else vm.error = R.string.pm_err_biometric_invalidated }
                        }, encrypt = false)
                    },
                    onBack = ::goBack,
                )
                screen == "sync" -> SyncStatusScreen(
                    state = syncState,
                    names = entries.associate { it.id to it.payload.websiteName },
                    busy = vm.busy,
                    onBack = ::goBack,
                    onSyncNow = { run { repository.syncNow() } },
                    onRetryRejected = { run { repository.retryRejectedUploads() } },
                )
                screen == "recentlydeleted" -> RecentlyDeletedScreen(
                    items = deletedItems,
                    readOnly = syncState.readOnly,
                    busy = vm.busy,
                    onBack = ::goBack,
                    onRestore = { id ->
                        run {
                            repository.restoreDeleted(id)
                            deletedItems = repository.recentlyDeleted()
                            reloadEntries()
                        }
                    },
                )
                screen == "devices" -> DevicesScreen(
                    devices = vaultDevices,
                    loadFailed = devicesFailed,
                    currentDeviceId = remember { repository.currentDeviceId() },
                    onBack = ::goBack,
                    onRetry = { devicesTick++ },
                    onRevokeDevice = { deviceId -> if (!vm.busy) run { repository.revokeDevice(deviceId); vaultDevices = repository.devices() } },
                )
                screen == "changepw" -> ChangePasswordScreen(
                    busy = vm.busy,
                    biometricEnabled = biometricUnlockOn,
                    onBack = ::goBack,
                    onForgotCurrent = { vm.go("setnewpw") },
                    // The recovery key is not rotated any more (decision 4): it keeps working after the change.
                    onChangePassword = { old, new -> run { repository.changeMasterPassword(old.toCharArray(), new.toCharArray()); vm.go("security") } },
                )
                screen == "setnewpw" -> SetNewPasswordScreen(
                    busy = vm.busy,
                    onBack = ::goBack,
                    onSet = { new ->
                        biometricPrompt(onCipher = { cipher ->
                            run { repository.setMasterPasswordFromSession(cipher, new.toCharArray()); vm.go("security") }
                        }, encrypt = false)
                    },
                )
                screen == "importold" -> ImportOldVaultScreen(
                    busy = vm.busy,
                    onImport = { password ->
                        run {
                            val result = repository.importOrphanedVault(password.toCharArray())
                            reloadEntries()
                            // What the free plan had no room for stays on this phone and is offered again.
                            orphanAvailable = result.overLimitCount > 0
                            vm.go("dashboard")
                            notice(
                                when {
                                    result.overLimitCount > 0 -> resources.getString(R.string.pm_limit_left_out, result.overLimitCount)
                                    result.importedIds.isNotEmpty() -> resources.getQuantityString(R.plurals.pm_orphan_imported, result.importedIds.size, result.importedIds.size)
                                    result.tooLargeIndexes.isNotEmpty() -> resources.getQuantityString(R.plurals.pm_orphan_too_large, result.tooLargeIndexes.size, result.tooLargeIndexes.size)
                                    else -> resources.getString(R.string.pm_orphan_nothing_new)
                                },
                            )
                        }
                    },
                    onDiscard = {
                        run {
                            withContext(Dispatchers.IO) { repository.discardOrphanedVault() }
                            orphanAvailable = false
                            vm.go("dashboard")
                            notice(resources.getString(R.string.pm_orphan_discarded))
                        }
                    },
                    onBack = ::goBack,
                )
                screen == "detail" && editing != null -> CredentialDetailScreen(
                    entry = editing,
                    onBack = ::goBack,
                    onEdit = { startEditor(editing) },
                    onDelete = {
                        if (!vm.busy) run { repository.deleteEntry(editing.id); vm.editingId = null; reloadEntries(); vm.go("dashboard") }
                    },
                    onToggleFavourite = {
                        if (!vm.busy) run {
                            repository.saveEntry(editing.payload.copy(favourite = !editing.payload.favourite, updatedAt = System.currentTimeMillis()), editing.id)
                            reloadEntries()
                        }
                    },
                    readOnly = syncState.readOnly,
                    onUnlinkApp = { pkg ->
                        if (!vm.busy) run {
                            val certificateOf = { p: String -> RequesterVerifier.signingCertificateSha256(context.packageManager, p) }
                            val updated = withContext(Dispatchers.Default) { CredentialLinkPolicy.withoutApp(editing.payload, pkg, certificateOf) }
                            repository.saveEntry(updated.copy(updatedAt = System.currentTimeMillis()), editing.id)
                            reloadEntries()
                        }
                    },
                    onUnlinkHost = { host ->
                        if (!vm.busy) run {
                            repository.saveEntry(LinkedHosts.without(editing.payload, host).copy(updatedAt = System.currentTimeMillis()), editing.id)
                            reloadEntries()
                        }
                    },
                    revealGate = revealGate,
                )
                screen == "detail" -> Unit
                else -> VaultDashboard(
                    entries = entries,
                    state = vm.list,
                    loading = entriesState == LoadState.LOADING,
                    loadFailed = entriesState == LoadState.FAILED,
                    pendingIds = syncState.pendingIds,
                    refreshing = refreshing,
                    onRetry = { entriesState = LoadState.LOADING; scope.launch { reloadEntries() } },
                    onRefresh = {
                        if (!refreshing) {
                            refreshing = true
                            scope.launch {
                                try {
                                    repository.syncNow()
                                    reloadEntries()
                                } finally {
                                    refreshing = false
                                }
                            }
                        }
                    },
                    onOpen = { vm.editingId = it.id; vm.go("detail") },
                    onAdd = ::startAdding,
                    entryLimit = syncState.entryLimit,
                    onUpgrade = onUpgrade,
                    onImport = { openImport("dashboard") },
                    onBack = ::goBack,
                    onLock = { vm.lockedByUser = true; repository.lock(); vm.go("unlock") },
                    onOpenSecurity = { vm.go("security") },
                )
            }
            if (showAutofillPrompt) {
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_autofill_prompt_title),
                    body = stringResource(R.string.pm_autofill_prompt_body),
                    confirmLabel = stringResource(R.string.pm_autofill_prompt_enable),
                    onConfirm = {
                        showAutofillPrompt = false
                        AutofillEnablement.enableIntent(context)?.let { runCatching { context.startActivity(it) } }
                    },
                    onDismiss = { showAutofillPrompt = false },
                )
            }
            if (showBiometricOffer) {
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_biometric_offer_title),
                    body = stringResource(R.string.pm_biometric_offer_body),
                    confirmLabel = stringResource(R.string.pm_biometric_offer_confirm),
                    onConfirm = {
                        showBiometricOffer = false
                        biometricPrompt(onCipher = { cipher ->
                            if (runCatching { repository.enableBiometricUnlock(cipher) }.isFailure) vm.error = R.string.pm_biometric_unavailable
                            biometricUnlockOn = repository.canUseBiometricUnlock()
                            openQuickAccessAfterCreation()
                        }, encrypt = true, onDismissed = { openQuickAccessAfterCreation() })
                    },
                    onDismiss = { showBiometricOffer = false; openQuickAccessAfterCreation() },
                )
            }
            if (discardEditorDialog) {
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_discard_changes_title),
                    body = stringResource(R.string.pm_discard_changes_body),
                    confirmLabel = stringResource(R.string.pm_discard),
                    destructive = true,
                    onConfirm = { discardEditorDialog = false; closeEditor() },
                    onDismiss = { discardEditorDialog = false },
                )
            }
            if (leaveDialog) {
                val creating = screen == "createkey"
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_recovery_leave_title),
                    body = stringResource(if (creating) R.string.pm_recovery_leave_create_body else R.string.pm_recovery_leave_rotate_body),
                    confirmLabel = stringResource(R.string.pm_leave),
                    onConfirm = {
                        leaveDialog = false
                        if (creating) { repository.discardPreparedVault(); vm.go("setup") } else vm.go(vm.afterRecovery)
                    },
                    onDismiss = { leaveDialog = false },
                )
            }
            discardPrompt?.let { typed ->
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_discard_local_title),
                    body = stringResource(R.string.pm_discard_local_body),
                    confirmLabel = stringResource(R.string.pm_discard_local_confirm),
                    destructive = true,
                    onConfirm = { discardPrompt = null; run(creating = true) { createVault(typed, discardLocalEntries = true) } },
                    onDismiss = { discardPrompt = null },
                )
            }
            MasterPasswordRevealDialog(passwordReveal, onSubmit = { uiScope.launch { passwordReveal.submit() } })
            if (limitDialog) {
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_limit_title),
                    body = stringResource(R.string.pm_limit_body, syncState.entryLimit ?: 0),
                    confirmLabel = stringResource(R.string.pm_limit_action),
                    onConfirm = { limitDialog = false; onUpgrade() },
                    onDismiss = { limitDialog = false },
                )
            }
            if (reuploadDialog) {
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_key_changed_title),
                    body = stringResource(R.string.pm_key_changed_confirm_body),
                    confirmLabel = stringResource(R.string.pm_key_changed_action),
                    destructive = true,
                    onConfirm = { reuploadDialog = false; run { repository.reuploadCachedKeyMaterial() } },
                    onDismiss = { reuploadDialog = false },
                )
            }
        }
    }
    }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
