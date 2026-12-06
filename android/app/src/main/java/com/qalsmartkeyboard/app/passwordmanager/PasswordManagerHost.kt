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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.autofill.AutofillEnablement
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import kotlinx.coroutines.launch

/** Screens that show decrypted vault data or act on the open vault: leaving them is forced when the vault locks. */
private val UNLOCKED_SCREENS = setOf("dashboard", "add", "detail", "security", "devices", "changepw", "recovery")

/**
 * Password Manager flow: account gate, setup/recovery/unlock, dashboard, catalogue-backed add flow, details,
 * generator and security settings. UI layer only — all cryptography, storage and sync live in the repository.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordManagerHost(
    repository: PasswordVaultRepository,
    account: AccountStatus,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var screen by remember {
        mutableStateOf(
            when {
                repository.isUnlocked() -> "dashboard"
                repository.hasLocalVault() -> "unlock"
                else -> "start"
            }
        )
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var needsSignIn by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<PasswordVaultRepository.EntryView>>(emptyList()) }
    var websites by remember { mutableStateOf<List<CachedWebsite>>(emptyList()) }
    var recoveryKey by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<PasswordVaultRepository.EntryView?>(null) }
    var vaultDevices by remember { mutableStateOf<List<PasswordVaultDevice>>(emptyList()) }
    var autoLockSeconds by remember { mutableIntStateOf(repository.autoLockSeconds) }
    var biometricUnlockOn by remember { mutableStateOf(repository.canUseBiometricUnlock()) }
    var showAutofillPrompt by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val resources = LocalResources.current
    // Only a strong biometric can unlock a Keystore key per use; without one the toggle would have nothing to enrol.
    val biometricSupported = remember(context) {
        BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    }
    val registered = account == AccountStatus.Registered && !needsSignIn
    val networkMsg = stringResource(R.string.pm_err_network)
    val genericMsg = stringResource(R.string.pm_err_generic)
    val wrongPasswordMsg = stringResource(R.string.pm_err_wrong_password)
    val wrongRecoveryKeyMsg = stringResource(R.string.pm_err_wrong_recovery_key)
    val biometricUnavailableMsg = stringResource(R.string.pm_biometric_unavailable)
    val unlocked by repository.unlocked.collectAsState()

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

    fun run(action: suspend () -> Unit) {
        // Set before the coroutine starts: a second tap that arrives before it does is already refused (R3-07).
        busy = true; error = null
        scope.launch {
            try { action() } catch (e: Exception) {
                when {
                    e is ApiError && (e.code == "GUEST_NOT_ALLOWED" || e.status == 401) -> needsSignIn = true
                    e is ApiError.Network -> error = networkMsg
                    e is javax.crypto.AEADBadTagException -> error = wrongPasswordMsg
                    else -> error = genericMsg
                }
            }
            busy = false
        }
    }
    fun refreshEntries() = run { entries = repository.entries() }

    LaunchedEffect(account) { if (account == AccountStatus.Registered) needsSignIn = false }
    // A lock from anywhere (auto-lock, sign-out, the lock button) drops every decrypted value held by this screen.
    LaunchedEffect(unlocked, screen) {
        if (!unlocked && screen in UNLOCKED_SCREENS) {
            entries = emptyList(); editing = null; recoveryKey = null; vaultDevices = emptyList()
            screen = if (repository.hasLocalVault()) "unlock" else "start"
        }
    }
    LaunchedEffect(screen) {
        if (screen == "dashboard" && repository.isUnlocked()) entries = runCatching { repository.entries() }.getOrDefault(emptyList())
        if (screen == "add") websites = runCatching { repository.catalogue() }.getOrDefault(emptyList())
        if (screen == "security" || screen == "devices") vaultDevices = runCatching { repository.devices() }.getOrDefault(emptyList())
        if (screen == "security") {
            autoLockSeconds = repository.autoLockSeconds
            biometricUnlockOn = repository.canUseBiometricUnlock()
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

    fun navigateBack() {
        error = null
        when (screen) {
            "setup" -> screen = "start"
            "dashboard", "start", "unlock" -> onBack()
            "devices", "changepw" -> screen = "security"
            else -> screen = "dashboard"
        }
    }

    // System back mirrors the in-app navigation: sub-screens step back inside the vault, entry screens leave it.
    // The recovery-key screen leaves the vault rather than skipping the confirmation into the unlocked dashboard.
    androidx.activity.compose.BackHandler {
        error = null
        when (screen) {
            "setup" -> screen = "start"
            "devices", "changepw" -> screen = "security"
            "add", "detail", "security" -> { editing = null; screen = "dashboard" }
            else -> onBack()
        }
    }

    fun biometricPrompt(onCipher: (javax.crypto.Cipher) -> Unit, encrypt: Boolean) {
        val activity = context as? FragmentActivity ?: return
        val cipher = if (encrypt) repository.biometricEncryptCipher() else repository.biometricDecryptCipher()
        if (cipher == null) {
            error = if (encrypt) biometricUnavailableMsg else genericMsg
            biometricUnlockOn = repository.canUseBiometricUnlock()
            return
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context),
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

    VaultBackdrop {
    Scaffold(
        containerColor = Color.Transparent,
        modifier = Modifier.fillMaxSize(),
        floatingActionButton = {
            if (screen == "dashboard" && !needsSignIn && entries.isNotEmpty()) FloatingActionButton(
                onClick = { editing = null; screen = "add" },
                shape = CircleShape,
                containerColor = VaultColors.Primary,
                contentColor = Color.White,
            ) { Icon(painterResource(R.drawable.ic_settings_add), stringResource(R.string.pm_add_password)) }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VaultColors.Primary, trackColor = VaultColors.PrimarySoft)
            error?.let { VaultErrorBanner(it) }
            when {
                needsSignIn || (!registered && (screen == "start" || screen == "setup")) -> SignInRequiredScreen(onSignIn)
                screen == "start" -> VaultStartScreen(onCreate = { screen = "setup" }, onUnlock = { screen = "unlock" })
                screen == "setup" -> VaultSetupScreen(busy = busy, onBack = ::navigateBack) { password ->
                    run {
                        recoveryKey = repository.createVault(password.toCharArray()).recoveryKey
                        screen = "recovery"
                    }
                }
                screen == "recovery" -> RecoveryKeyScreen(recoveryKey.orEmpty()) { screen = "dashboard" }
                screen == "unlock" -> UnlockVaultScreen(
                    busy = busy,
                    biometricAvailable = repository.canUseBiometricUnlock(),
                    onBack = ::navigateBack,
                    onBiometric = {
                        biometricPrompt(onCipher = { cipher ->
                            run {
                                if (repository.unlockWithBiometricCipher(cipher)) {
                                    refreshEntries(); screen = "dashboard"
                                    maybePromptAutofill()
                                } else {
                                    error = genericMsg
                                    biometricUnlockOn = repository.canUseBiometricUnlock()
                                }
                            }
                        }, encrypt = false)
                    },
                    onUnlock = { password ->
                        run {
                            if (repository.unlock(password.toCharArray())) {
                                refreshEntries(); screen = "dashboard"
                                maybePromptAutofill()
                            } else screen = "start"
                        }
                    },
                    onRecover = { key, password ->
                        run {
                            recoveryKey = null
                            val recovered = try {
                                repository.recover(key, password.toCharArray())
                            } catch (e: javax.crypto.AEADBadTagException) {
                                error = wrongRecoveryKeyMsg; return@run
                            } catch (e: IllegalArgumentException) {
                                error = wrongRecoveryKeyMsg; return@run
                            }
                            // The recovery key keeps working (only the master-password wrap changed): no new key to show.
                            if (recovered) {
                                refreshEntries(); screen = "dashboard"
                                maybePromptAutofill()
                            } else screen = "start"
                        }
                    },
                )
                screen == "add" -> AddCredentialScreen(
                    websites = websites,
                    initial = editing,
                    existing = entries,
                    busy = busy,
                    onGenerate = { repository.generatePassword(it) },
                    onBack = ::navigateBack,
                    onCancel = { editing = null; screen = "dashboard" },
                    onSave = { payload, id ->
                        if (!busy) run {
                            repository.saveEntry(payload, id)
                            editing = null; entries = repository.entries(); screen = "dashboard"
                        }
                    },
                )
                screen == "security" -> SecurityScreen(
                    onBack = ::navigateBack,
                    onExport = {
                        if (!busy) run {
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
                    onOpenDevices = { screen = "devices" },
                    onOpenChangePassword = { screen = "changepw" },
                    biometricEnabled = biometricUnlockOn,
                    biometricSupported = biometricSupported,
                    onEnableBiometric = {
                        biometricPrompt(onCipher = { cipher ->
                            if (runCatching { repository.enableBiometricUnlock(cipher) }.isFailure) error = biometricUnavailableMsg
                            biometricUnlockOn = repository.canUseBiometricUnlock()
                        }, encrypt = true)
                    },
                    onDisableBiometric = { repository.disableBiometricUnlock(); biometricUnlockOn = repository.canUseBiometricUnlock() },
                    onDeleteVault = { run { repository.deleteVault(); screen = "start" } },
                )
                screen == "devices" -> DevicesScreen(
                    devices = vaultDevices,
                    currentDeviceId = remember { repository.currentDeviceId() },
                    onBack = ::navigateBack,
                    onRevokeDevice = { deviceId -> if (!busy) run { repository.revokeDevice(deviceId); vaultDevices = repository.devices() } },
                )
                screen == "changepw" -> ChangePasswordScreen(
                    busy = busy,
                    onBack = ::navigateBack,
                    // The recovery key is not rotated any more (decision 4): it keeps working after the change.
                    onChangePassword = { old, new -> run { repository.changeMasterPassword(old.toCharArray(), new.toCharArray()); screen = "security" } },
                )
                screen == "detail" && editing != null -> CredentialDetailScreen(
                    entry = editing!!,
                    onBack = ::navigateBack,
                    onEdit = { screen = "add" },
                    onDelete = { if (!busy) run { repository.deleteEntry(editing!!.id); editing = null; entries = repository.entries(); screen = "dashboard" } },
                )
                else -> VaultDashboard(
                    entries = entries,
                    onOpen = { editing = it; screen = "detail" },
                    onAdd = { editing = null; screen = "add" },
                    onBack = ::navigateBack,
                    onLock = { repository.lock(); screen = "unlock" },
                    onOpenSecurity = { screen = "security" },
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
        }
    }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
