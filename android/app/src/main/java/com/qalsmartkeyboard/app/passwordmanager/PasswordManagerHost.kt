package com.qalsmartkeyboard.app.passwordmanager

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewModelScope
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.autofill.AutofillEnablement
import com.qalsmartkeyboard.app.creative.activityViewModel
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Screens that show decrypted vault data or act on the open vault: leaving them is forced when the vault locks. */
private val UNLOCKED_SCREENS = setOf(
    "dashboard", "add", "detail", "security", "devices", "changepw", "setnewpw", "recovery", "sync", "recentlydeleted",
)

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
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordManagerHost(
    repository: PasswordVaultRepository,
    account: AccountStatus,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
) {
    val vm = activityViewModel { VaultViewModel() }
    val scope = vm.viewModelScope
    // Only the first composition picks the start screen; later ones (rotation) keep the one the ViewModel holds.
    remember(vm) { if (vm.screen.isEmpty()) vm.screen = initialScreen(repository); true }
    var entries by remember { mutableStateOf<List<PasswordVaultRepository.EntryView>>(emptyList()) }
    var websites by remember { mutableStateOf<List<CachedWebsite>>(emptyList()) }
    var vaultDevices by remember { mutableStateOf<List<PasswordVaultDevice>>(emptyList()) }
    var deletedItems by remember { mutableStateOf<List<DeletedEntryView>>(emptyList()) }
    var autoLockSeconds by remember { mutableIntStateOf(repository.autoLockSeconds) }
    var biometricUnlockOn by remember { mutableStateOf(repository.canUseBiometricUnlock()) }
    var showAutofillPrompt by remember { mutableStateOf(false) }
    var recoveryTick by remember { mutableIntStateOf(0) }
    var leaveDialog by remember { mutableStateOf(false) }
    var discardPrompt by remember { mutableStateOf<String?>(null) }
    var switchDialog by remember { mutableStateOf(false) }
    var reuploadDialog by remember { mutableStateOf(false) }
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
            } catch (e: Exception) {
                if (VaultMessages.needsSignIn(e)) vm.needsSignIn = true else vm.error = VaultMessages.forException(e, creating)
            } finally {
                vm.busy = false
            }
        }
    }

    LaunchedEffect(account) { if (account == AccountStatus.Registered) vm.needsSignIn = false }
    // A lock from anywhere (auto-lock, sign-out, the lock button) drops every decrypted value held by this screen.
    LaunchedEffect(unlocked, screen) {
        if (!unlocked && screen in UNLOCKED_SCREENS) {
            entries = emptyList(); vm.editingId = null; vaultDevices = emptyList(); deletedItems = emptyList()
            vm.screen = if (repository.hasLocalVault()) "unlock" else "start"
        }
    }
    LaunchedEffect(screen) {
        if (screen in setOf("dashboard", "detail", "add", "sync") && repository.isUnlocked()) {
            entries = runCatching { repository.entries() }.getOrDefault(emptyList())
            if (screen == "detail" && vm.editingId != null && entries.none { it.id == vm.editingId }) vm.screen = "dashboard"
        }
        if (screen == "add") websites = runCatching { repository.catalogue() }.getOrDefault(emptyList())
        if (screen == "security" || screen == "devices") vaultDevices = runCatching { repository.devices() }.getOrDefault(emptyList())
        if (screen == "recentlydeleted" && repository.isUnlocked()) deletedItems = runCatching { repository.recentlyDeleted() }.getOrDefault(emptyList())
        if (screen == "security") {
            autoLockSeconds = repository.autoLockSeconds
            biometricUnlockOn = repository.canUseBiometricUnlock()
        }
        if (screen == "unlock") biometricUnlockOn = repository.canUseBiometricUnlock()
    }

    // Android never enables autofill silently — the user must confirm a system dialog. Prompt once after
    // unlock; afterwards the security-settings row is the visible path (it shows the live status).
    fun maybePromptAutofill() {
        if (!repository.autofillPromptShown && !AutofillEnablement.fullyEnabled(context)) {
            repository.autofillPromptShown = true
            showAutofillPrompt = true
        }
    }

    /** The vault just opened (or was created): show the list, unless a new recovery key still waits for confirmation. */
    suspend fun finishUnlock() {
        entries = repository.entries()
        vm.afterRecovery = "dashboard"
        vm.screen = if (repository.recoveryKeyUnconfirmed) "recovery" else "dashboard"
        maybePromptAutofill()
    }

    /** One message per outcome (R1-02): a wrong password, a missing copy, a signed-out account and a server problem differ. */
    suspend fun handle(result: UnlockResult) {
        when (result) {
            UnlockResult.Success -> finishUnlock()
            UnlockResult.SignedOut -> vm.needsSignIn = true
            UnlockResult.NoVault -> { vm.error = R.string.pm_err_no_vault; vm.screen = "start" }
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
        finishUnlock()
    }

    suspend fun wipeVault() {
        repository.resetVault()
        entries = emptyList(); vm.editingId = null; vaultDevices = emptyList()
        vm.screen = "start"
    }

    fun goBack() {
        vm.error = null
        if (switchDialog) { switchDialog = false; return }
        when (screen) {
            "setup" -> vm.screen = "start"
            "createkey" -> leaveDialog = true
            "recovery" -> if (repository.pendingRecoveryKey() != null) leaveDialog = true else vm.screen = vm.afterRecovery
            "devices", "changepw", "sync", "recentlydeleted" -> vm.screen = "security"
            "setnewpw" -> vm.screen = "changepw"
            "add", "detail", "security" -> { vm.editingId = null; vm.screen = "dashboard" }
            else -> onBack()
        }
    }

    // System back mirrors the in-app navigation: sub-screens step back inside the vault, entry screens leave it.
    // A recovery key that was shown asks first: leaving keeps the pending key (the app asks again) but not silently.
    androidx.activity.compose.BackHandler { goBack() }

    fun biometricPrompt(onCipher: (javax.crypto.Cipher) -> Unit, encrypt: Boolean) {
        val host = context as? FragmentActivity ?: return
        val cipher = if (encrypt) repository.biometricEncryptCipher() else repository.biometricDecryptCipher()
        if (cipher == null) {
            vm.error = if (encrypt) R.string.pm_biometric_unavailable else R.string.pm_err_biometric_invalidated
            biometricUnlockOn = repository.canUseBiometricUnlock()
            return
        }
        val prompt = BiometricPrompt(host, ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    result.cryptoObject?.cipher?.let(onCipher)
                }
            })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(resources.getString(R.string.pm_biometric_title))
                .setSubtitle(resources.getString(R.string.pm_biometric_subtitle))
                .setNegativeButtonText(resources.getString(R.string.pm_cancel)).build(),
            BiometricPrompt.CryptoObject(cipher),
        )
    }

    val recoveryUnconfirmed = remember(screen, recoveryTick, syncState) { repository.recoveryKeyUnconfirmed }

    VaultBackdrop {
    Scaffold(
        containerColor = Color.Transparent,
        modifier = Modifier.fillMaxSize(),
        floatingActionButton = {
            if (screen == "dashboard" && !vm.needsSignIn && entries.isNotEmpty()) FloatingActionButton(
                onClick = { vm.editingId = null; vm.screen = "add" },
                shape = CircleShape,
                containerColor = VaultColors.Primary,
                contentColor = Color.White,
            ) { Icon(painterResource(R.drawable.ic_settings_add), stringResource(R.string.pm_add_password)) }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VaultColors.Primary, trackColor = VaultColors.PrimarySoft)
            vm.error?.let { VaultErrorBanner(stringResource(it)) }
            if (unlocked && screen in BANNER_SCREENS && !vm.needsSignIn) {
                VaultStatusBanners(
                    state = syncState,
                    recoveryUnconfirmed = recoveryUnconfirmed && screen == "dashboard",
                    actionsEnabled = !vm.busy,
                    onRestore = { run(creating = true) { repository.restoreVaultToAccount() } },
                    onSwitch = { switchDialog = true },
                    onReuploadKeys = { reuploadDialog = true },
                    onConfirmRecovery = { vm.afterRecovery = "dashboard"; vm.screen = "recovery" },
                    onOpenSync = { vm.screen = "sync" },
                )
            }
            when {
                vm.needsSignIn || (!registered && (screen == "start" || screen == "setup")) -> SignInRequiredScreen(onSignIn)
                switchDialog -> SwitchVaultScreen(
                    busy = vm.busy,
                    onConfirm = { password -> switchDialog = false; run { handle(repository.switchToAccountVault(password.toCharArray())) } },
                    onBack = { switchDialog = false },
                )
                screen == "start" -> VaultStartScreen(onCreate = { vm.screen = "setup" }, onUnlock = { vm.screen = "unlock" })
                // Step 1 of creating: choose the password. Nothing is sent; the key is shown next (decision 4).
                screen == "setup" -> VaultSetupScreen(busy = vm.busy, onBack = ::goBack) { password ->
                    run(creating = true) {
                        repository.prepareVault(password.toCharArray())
                        vm.screen = "createkey"
                    }
                }
                // Step 2: the key, and the vault is created on the server only after its last group is typed back.
                screen == "createkey" -> {
                    val key = remember(screen) { repository.preparedRecoveryKey() }
                    if (key == null) {
                        LaunchedEffect(Unit) { vm.screen = "setup" }
                    } else {
                        RecoveryKeyConfirmScreen(
                            title = stringResource(R.string.pm_create_key_title),
                            explain = stringResource(R.string.pm_create_key_explain),
                            recoveryKey = key,
                            confirmLabel = stringResource(R.string.pm_create_key_confirm),
                            busy = vm.busy,
                            onConfirm = { typed -> run(creating = true) { createVault(typed, discardLocalEntries = false) } },
                            onBack = ::goBack,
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
                            onKeepCurrent = { repository.cancelRecoveryKey(); recoveryTick++; vm.screen = vm.afterRecovery },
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
                                    vm.screen = vm.afterRecovery
                                }
                            },
                            onBack = ::goBack,
                        )
                    }
                }
                screen == "unlock" -> UnlockVaultScreen(
                    busy = vm.busy,
                    biometricAvailable = biometricUnlockOn,
                    onBack = ::goBack,
                    onBiometric = {
                        biometricPrompt(onCipher = { cipher -> run { handle(repository.unlockWithBiometric(cipher)) } }, encrypt = false)
                    },
                    onUnlock = { password -> run { handle(repository.unlockVault(password.toCharArray())) } },
                    onRecover = { key, password -> run { handle(repository.recoverVault(key, password.toCharArray())) } },
                    onReset = { run { wipeVault() } },
                )
                screen == "add" -> AddCredentialScreen(
                    websites = websites,
                    initial = editing,
                    existing = entries,
                    busy = vm.busy,
                    onGenerate = { repository.generatePassword(it) },
                    onBack = ::goBack,
                    onCancel = { vm.editingId = null; vm.screen = "dashboard" },
                    onSave = { payload, id ->
                        if (!vm.busy) run {
                            repository.saveEntry(payload, id)
                            vm.editingId = null; entries = repository.entries(); vm.screen = "dashboard"
                        }
                    },
                    saveBlockedReason = if (syncState.readOnly) stringResource(R.string.pm_ro_save_blocked) else null,
                )
                screen == "security" -> SecurityScreen(
                    onBack = ::goBack,
                    onExport = {
                        if (!vm.busy) run {
                            val export = repository.exportEncrypted()
                            val json = kotlinx.serialization.json.Json {
                                serializersModule = com.qalsmartkeyboard.api.generated.infrastructure.Serializer.kotlinxSerializationAdapters
                            }.encodeToString(com.qalsmartkeyboard.api.generated.models.PasswordVaultExport.serializer(), export)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_SUBJECT, "zekey-vault-export.json")
                                putExtra(Intent.EXTRA_TEXT, json)
                            }
                            context.startActivity(Intent.createChooser(send, resources.getString(R.string.pm_export_title)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    autoLockSeconds = autoLockSeconds,
                    onAutoLockSeconds = { repository.autoLockSeconds = it; autoLockSeconds = it },
                    onOpenDevices = { vm.screen = "devices" },
                    onOpenChangePassword = { vm.screen = "changepw" },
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
                    onOpenSync = { vm.screen = "sync" },
                    onOpenNewRecoveryKey = { vm.afterRecovery = "security"; vm.screen = "recovery" },
                    onOpenRecentlyDeleted = { vm.screen = "recentlydeleted" },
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
                            entries = repository.entries()
                        }
                    },
                )
                screen == "devices" -> DevicesScreen(
                    devices = vaultDevices,
                    currentDeviceId = remember { repository.currentDeviceId() },
                    onBack = ::goBack,
                    onRevokeDevice = { deviceId -> if (!vm.busy) run { repository.revokeDevice(deviceId); vaultDevices = repository.devices() } },
                )
                screen == "changepw" -> ChangePasswordScreen(
                    busy = vm.busy,
                    biometricEnabled = biometricUnlockOn,
                    onBack = ::goBack,
                    onForgotCurrent = { vm.screen = "setnewpw" },
                    // The recovery key is not rotated any more (decision 4): it keeps working after the change.
                    onChangePassword = { old, new -> run { repository.changeMasterPassword(old.toCharArray(), new.toCharArray()); vm.screen = "security" } },
                )
                screen == "setnewpw" -> SetNewPasswordScreen(
                    busy = vm.busy,
                    onBack = ::goBack,
                    onSet = { new ->
                        biometricPrompt(onCipher = { cipher ->
                            run { repository.setMasterPasswordFromSession(cipher, new.toCharArray()); vm.screen = "security" }
                        }, encrypt = false)
                    },
                )
                screen == "detail" && editing != null -> CredentialDetailScreen(
                    entry = editing,
                    onBack = ::goBack,
                    onEdit = { vm.screen = "add" },
                    onDelete = {
                        if (!vm.busy) run { repository.deleteEntry(editing.id); vm.editingId = null; entries = repository.entries(); vm.screen = "dashboard" }
                    },
                    readOnly = syncState.readOnly,
                )
                screen == "detail" -> Unit
                else -> VaultDashboard(
                    entries = entries,
                    onOpen = { vm.editingId = it.id; vm.screen = "detail" },
                    onAdd = { vm.editingId = null; vm.screen = "add" },
                    onBack = ::goBack,
                    onLock = { repository.lock(); vm.screen = "unlock" },
                    onOpenSecurity = { vm.screen = "security" },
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
            if (leaveDialog) {
                val creating = screen == "createkey"
                VaultConfirmDialog(
                    title = stringResource(R.string.pm_recovery_leave_title),
                    body = stringResource(if (creating) R.string.pm_recovery_leave_create_body else R.string.pm_recovery_leave_rotate_body),
                    confirmLabel = stringResource(R.string.pm_leave),
                    onConfirm = {
                        leaveDialog = false
                        if (creating) { repository.discardPreparedVault(); vm.screen = "setup" } else vm.screen = vm.afterRecovery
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
