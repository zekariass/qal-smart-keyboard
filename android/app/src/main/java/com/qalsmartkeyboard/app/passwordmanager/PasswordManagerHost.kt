package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.ui.platform.LocalResources
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.autofill.AutofillEnablement
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.util.UUID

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
        scope.launch {
            busy = true; error = null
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
                    onGenerate = { repository.generatePassword(it) },
                    onBack = ::navigateBack,
                    onCancel = { editing = null; screen = "dashboard" },
                    onSave = { payload, id ->
                        run {
                            repository.saveEntry(payload, id)
                            editing = null; entries = repository.entries(); screen = "dashboard"
                        }
                    },
                )
                screen == "security" -> SecurityScreen(
                    onBack = ::navigateBack,
                    onExport = {
                        run {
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
                    onRevokeDevice = { deviceId -> run { repository.revokeDevice(deviceId); vaultDevices = repository.devices() } },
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
                    onDelete = { run { repository.deleteEntry(editing!!.id); editing = null; entries = repository.entries(); screen = "dashboard" } },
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

// -----------------------------------------------------------------------------------------------
// Sign-in gate, welcome, setup, recovery key, unlock
// -----------------------------------------------------------------------------------------------

@Composable
private fun CenteredScreen(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) { content() }
}

@Composable
private fun SignInRequiredScreen(onSignIn: () -> Unit) {
    CenteredScreen {
        Spacer(Modifier.height(24.dp))
        VaultShieldBadge()
        Text(stringResource(R.string.pm_signin_required_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary, textAlign = TextAlign.Center)
        Text(stringResource(R.string.pm_signin_required_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, textAlign = TextAlign.Center)
        VaultSectionCard {
            listOf(R.string.pm_signin_step1, R.string.pm_signin_step2, R.string.pm_signin_step3).forEachIndexed { i, label ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Surface(shape = CircleShape, color = VaultColors.PrimarySoft, modifier = Modifier.size(28.dp)) {
                        Box(contentAlignment = Alignment.Center) { Text("${i + 1}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = VaultColors.Primary) }
                    }
                    Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        VaultPrimaryButton(stringResource(R.string.pm_sign_in), onClick = onSignIn)
        VaultSecondaryButton(stringResource(R.string.pm_create_account), onClick = onSignIn)
        Text(stringResource(R.string.pm_e2e_badge), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
    }
}

@Composable
private fun VaultStartScreen(onCreate: () -> Unit, onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) { VaultBrandMark() }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(32.dp))
            VaultShieldBadge(110)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.pm_private_vault_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary, textAlign = TextAlign.Center)
            Text(stringResource(R.string.pm_welcome_body_v2), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            VaultPrimaryButton(stringResource(R.string.pm_create_vault), onClick = onCreate)
            VaultSecondaryButton(stringResource(R.string.pm_unlock_existing), onClick = onUnlock)
            Text(stringResource(R.string.pm_e2e_badge), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
        }
    }
}

@Composable
private fun VaultSetupScreen(busy: Boolean, onBack: () -> Unit, onCreate: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val verdict = MasterPasswordPolicy.check(password)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_setup_title), onBack)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.pm_setup_explain), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultPasswordInput(stringResource(R.string.pm_master_password), password, { password = it }, visible) { visible = !visible }
            VaultPasswordInput(stringResource(R.string.pm_confirm_password), confirm, { confirm = it }, visible) { visible = !visible }
            if (confirm.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (password == confirm) {
                        Icon(painterResource(R.drawable.ic_settings_check), null, tint = VaultColors.Success, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.pm_passwords_match), style = MaterialTheme.typography.bodySmall, color = VaultColors.Success)
                    } else {
                        Text(stringResource(R.string.pm_passwords_differ), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
                    }
                }
            }
            if (password.isNotEmpty()) MasterPasswordVerdictText(verdict)
            VaultStrengthMeter(password)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VaultChecklistItem(stringResource(R.string.pm_check_length), password.length >= MasterPasswordPolicy.MIN_LENGTH)
                VaultChecklistItem(stringResource(R.string.pm_check_case_mix), password.any { it.isLowerCase() } && password.any { it.isUpperCase() })
                VaultChecklistItem(stringResource(R.string.pm_check_numbers_symbols), password.any { it.isDigit() } || password.any { !it.isLetterOrDigit() })
            }
            Spacer(Modifier.height(4.dp))
            VaultPrimaryButton(
                stringResource(R.string.pm_continue),
                enabled = !busy && verdict == MasterPasswordPolicy.Verdict.OK && password == confirm,
            ) { onCreate(password) }
        }
    }
}

/** Explains why a new master password is not accepted yet (too short, or common/predictable). */
@Composable
private fun MasterPasswordVerdictText(verdict: MasterPasswordPolicy.Verdict) {
    val message = when (verdict) {
        MasterPasswordPolicy.Verdict.TOO_SHORT -> R.string.pm_passwords_too_short
        MasterPasswordPolicy.Verdict.TOO_WEAK -> R.string.pm_password_too_weak
        MasterPasswordPolicy.Verdict.OK -> return
    }
    Text(stringResource(message), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
}

/** A confirmation field's match state, shown once something was typed into it. */
@Composable
private fun ConfirmMatchText(password: String, confirm: String) {
    if (confirm.isEmpty()) return
    if (password == confirm) {
        Text(stringResource(R.string.pm_passwords_match), style = MaterialTheme.typography.bodySmall, color = VaultColors.Success)
    } else {
        Text(stringResource(R.string.pm_passwords_differ), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
    }
}

@Composable
private fun RecoveryKeyScreen(key: String, onDone: () -> Unit) {
    var confirmed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_recovery_title), null)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.pm_recovery_explain), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            Surface(shape = RoundedCornerShape(14.dp), color = VaultColors.PrimarySoft, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        key,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = VaultColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { copyToClipboard(context, "recovery-key", key, sensitive = true) }) {
                        Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.Primary)
                    }
                }
            }
            InfoRow(icon = R.drawable.ic_settings_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_recovery_safe_place))
            InfoRow(icon = R.drawable.ic_vault_warning, tint = VaultColors.Error, text = stringResource(R.string.pm_recovery_loss_warning))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    confirmed, { confirmed = it },
                    colors = CheckboxDefaults.colors(checkedColor = VaultColors.Primary, uncheckedColor = VaultColors.TextSecondary),
                )
                Text(stringResource(R.string.pm_recovery_confirmed), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary)
            }
            VaultPrimaryButton(stringResource(R.string.pm_continue), enabled = confirmed, onClick = onDone)
        }
    }
}

@Composable
private fun InfoRow(icon: Int, tint: Color, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(18.dp).padding(top = 1.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
    }
}

@Composable
private fun UnlockVaultScreen(
    busy: Boolean,
    biometricAvailable: Boolean,
    onBack: () -> Unit,
    onBiometric: () -> Unit,
    onUnlock: (String) -> Unit,
    onRecover: (String, String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var newVisible by remember { mutableStateOf(false) }
    val tabs = buildList {
        add(R.string.pm_tab_password)
        if (biometricAvailable) add(R.string.pm_tab_biometric)
        add(R.string.pm_tab_recovery_key)
    }
    var tab by remember { mutableStateOf(0) }
    val passwordTab = 0
    val biometricTab = if (biometricAvailable) 1 else -1
    val recoveryTab = tabs.size - 1

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_unlock_title), onBack)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            VaultSegmentedControl(tabs.map { stringResource(it) }, tab) { tab = it }
            when (tab) {
                passwordTab -> {
                    VaultPasswordInput(stringResource(R.string.pm_master_password), password, { password = it }, visible) { visible = !visible }
                    VaultPrimaryButton(stringResource(R.string.pm_unlock), enabled = !busy && password.isNotEmpty()) { onUnlock(password) }
                    TextButton(onClick = { tab = recoveryTab }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(stringResource(R.string.pm_forgot_password), color = VaultColors.Primary)
                    }
                }
                biometricTab -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.pm_biometric_unlock_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VaultColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    VaultPrimaryButton(stringResource(R.string.pm_unlock_biometric), enabled = !busy, onClick = onBiometric)
                }
                else -> {
                    // The recovery key is a secret: no autocorrect, suggestions or keyboard learning.
                    VaultInput(recovery, { recovery = it }, stringResource(R.string.pm_recovery_key), keyboardOptions = SecretKeyboardOptions)
                    VaultPasswordInput(stringResource(R.string.pm_new_master_password), newPassword, { newPassword = it }, newVisible) { newVisible = !newVisible }
                    VaultPasswordInput(stringResource(R.string.pm_confirm_password), confirmPassword, { confirmPassword = it }, newVisible) { newVisible = !newVisible }
                    if (newPassword.isNotEmpty()) MasterPasswordVerdictText(MasterPasswordPolicy.check(newPassword))
                    ConfirmMatchText(newPassword, confirmPassword)
                    Text(stringResource(R.string.pm_recovery_key_stays_valid), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                    VaultPrimaryButton(
                        stringResource(R.string.pm_recover_vault),
                        enabled = !busy && recovery.isNotBlank() && MasterPasswordPolicy.accepts(newPassword) && newPassword == confirmPassword,
                    ) { onRecover(recovery, newPassword) }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------------------------
// Dashboard
// -----------------------------------------------------------------------------------------------

@Composable
private fun VaultDashboard(
    entries: List<PasswordVaultRepository.EntryView>,
    onOpen: (PasswordVaultRepository.EntryView) -> Unit,
    onAdd: () -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onOpenSecurity: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var favouritesOnly by remember { mutableStateOf(false) }
    val favouritesCount = entries.count { it.payload.favourite }
    val notesCount = entries.count { it.payload.kind == VaultEntryPayload.Kind.SECURE_NOTE }
    val shown = entries.filter { e ->
        (!favouritesOnly || e.payload.favourite) &&
            (query.isBlank() || e.payload.websiteName.contains(query, true) || e.payload.username.contains(query, true) || e.payload.email.contains(query, true))
    }
    Column(Modifier.fillMaxSize()) {
        VaultHeader(stringResource(R.string.pm_vault_title), onBack) {
            IconButton(onClick = onLock) {
                Icon(painterResource(R.drawable.ic_vault_lock), stringResource(R.string.pm_lock), tint = VaultColors.TextPrimary)
            }
            IconButton(onClick = onOpenSecurity) {
                Icon(painterResource(R.drawable.ic_vault_gear), stringResource(R.string.pm_security), tint = VaultColors.TextPrimary)
            }
        }
        if (entries.isEmpty()) {
            VaultEmptyState(
                title = stringResource(R.string.pm_empty_title),
                body = stringResource(R.string.pm_empty_body),
                actionLabel = stringResource(R.string.pm_add_password),
                onAction = onAdd,
            )
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VaultSearchInput(query, { query = it }, stringResource(R.string.pm_search))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterPill(
                        selected = favouritesOnly,
                        label = stringResource(R.string.pm_favourites) + if (favouritesCount > 0) " ($favouritesCount)" else "",
                        icon = R.drawable.ic_vault_star,
                        iconTint = VaultColors.Amber,
                    ) { favouritesOnly = !favouritesOnly }
                    FilterPill(selected = false, label = stringResource(R.string.pm_notes_count, notesCount), icon = R.drawable.ic_vault_note, iconTint = VaultColors.Primary, enabled = false) {}
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.pm_saved_count, entries.size), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
                }
                Text(stringResource(R.string.pm_all_items), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(shown, key = { it.id }) { entry ->
                        CredentialCard(entry) { onOpen(entry) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterPill(selected: Boolean, label: String, icon: Int, iconTint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(
        onClick = { if (enabled) onClick() },
        shape = RoundedCornerShape(10.dp),
        color = if (selected) VaultColors.PrimarySoft else VaultColors.Surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) VaultColors.Primary else VaultColors.Border),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(painterResource(icon), null, tint = iconTint, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (selected) VaultColors.Primary else VaultColors.TextSecondary)
        }
    }
}

@Composable
private fun CredentialCard(entry: PasswordVaultRepository.EntryView, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = VaultColors.Surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            VaultLetterIcon(entry.payload.websiteName)
            Column(Modifier.weight(1f)) {
                Text(entry.payload.websiteName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, color = VaultColors.TextPrimary)
                Text(
                    entry.payload.username.ifBlank { entry.payload.email }.ifBlank { entry.payload.websiteUrl },
                    style = MaterialTheme.typography.bodySmall,
                    color = VaultColors.TextSecondary,
                    maxLines = 1,
                )
            }
            if (entry.payload.favourite) {
                Icon(painterResource(R.drawable.ic_vault_star), null, tint = VaultColors.Amber, modifier = Modifier.size(18.dp))
            }
            Icon(painterResource(R.drawable.ic_settings_arrow_forward), null, tint = VaultColors.TextSecondary.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
        }
    }
}

// -----------------------------------------------------------------------------------------------
// Add / edit credential
// -----------------------------------------------------------------------------------------------

/** Canonicalises a user-entered URL; adds https:// when the scheme is missing, then applies the HTTPS-only rules. */
private fun normalizeUserUrl(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
    return CredentialMatcher.normalizeHttpsUrl(withScheme)
}

private fun categoryLabel(category: VaultEntryPayload.Category): Int = when (category) {
    VaultEntryPayload.Category.SOCIAL_MEDIA -> R.string.pm_category_social
    VaultEntryPayload.Category.EMAIL_AND_ACCOUNTS -> R.string.pm_category_email_accounts
    VaultEntryPayload.Category.SHOPPING -> R.string.pm_category_shopping
    VaultEntryPayload.Category.ENTERTAINMENT -> R.string.pm_category_entertainment
    VaultEntryPayload.Category.WORK_AND_DEVELOPMENT -> R.string.pm_category_work_dev
    VaultEntryPayload.Category.OTHER -> R.string.pm_category_other
}

@Composable
private fun AddCredentialScreen(
    websites: List<CachedWebsite>,
    initial: PasswordVaultRepository.EntryView?,
    onGenerate: (PasswordGenerator.Options) -> String,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onSave: (VaultEntryPayload, UUID?) -> Unit,
) {
    var websiteQuery by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<CachedWebsite?>(null) }
    var custom by remember { mutableStateOf(initial?.payload?.customWebsite ?: false) }
    var name by remember { mutableStateOf(initial?.payload?.websiteName ?: "") }
    var url by remember { mutableStateOf(initial?.payload?.websiteUrl ?: "") }
    var username by remember { mutableStateOf(initial?.payload?.username ?: "") }
    var email by remember { mutableStateOf(initial?.payload?.email ?: "") }
    var password by remember { mutableStateOf(initial?.payload?.password ?: "") }
    var passwordVisible by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf(initial?.payload?.notes ?: "") }
    var secureNote by remember { mutableStateOf(initial?.payload?.secureNote ?: "") }
    var isNote by remember { mutableStateOf(initial?.payload?.kind == VaultEntryPayload.Kind.SECURE_NOTE) }
    var favourite by remember { mutableStateOf(initial?.payload?.favourite ?: false) }
    var category by remember { mutableStateOf(initial?.payload?.category ?: VaultEntryPayload.Category.OTHER) }
    var generatorOpen by remember { mutableStateOf(false) }
    var categoryPickerOpen by remember { mutableStateOf(false) }
    val validCustom = !custom || (name.isNotBlank() && normalizeUserUrl(url) != null)
    val urlInvalid = url.isNotBlank() && normalizeUserUrl(url) == null
    val isEditing = initial != null

    // Step 1: website picker (only for brand-new catalogue-backed logins).
    if (selected == null && !custom && !isEditing && !isNote) {
        Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
            VaultHeader(stringResource(R.string.pm_add_password), onBack)
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.pm_choose_website), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary)
                VaultSearchInput(websiteQuery, { websiteQuery = it }, stringResource(R.string.pm_search_websites))
                val filtered = websites.filter { websiteQuery.isBlank() || it.name.contains(websiteQuery, true) || it.domains.any { d -> d.contains(websiteQuery, true) } }
                if (filtered.isEmpty() && websiteQuery.isNotBlank()) {
                    Text(stringResource(R.string.pm_no_websites_found), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filtered, key = { it.id }) { site ->
                        WebsiteListItem(site) { selected = site; name = site.name; url = site.canonicalUrl }
                    }
                }
                VaultSecondaryButton("+  " + stringResource(R.string.pm_add_custom_website)) { custom = true }
                Text(
                    stringResource(R.string.pm_choose_type_later),
                    style = MaterialTheme.typography.bodySmall,
                    color = VaultColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        return
    }

    // Step 2: the credential form. Notes need a title; logins need a password and a valid website.
    val canSave = if (isNote) {
        name.isNotBlank()
    } else {
        password.isNotEmpty() && (selected != null || validCustom || isEditing)
    }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(if (isEditing) R.string.pm_edit_credential else R.string.pm_add_password), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VaultSegmentedControl(
                listOf(stringResource(R.string.pm_login_credential), stringResource(R.string.pm_secure_note)),
                if (isNote) 1 else 0,
            ) { isNote = it == 1 }

            if (!isNote) {
                if (custom || isEditing) {
                    VaultInput(name, { name = it }, stringResource(R.string.pm_website_name))
                    VaultInput(url, { url = it }, stringResource(R.string.pm_website_url), isError = urlInvalid)
                    if (urlInvalid) {
                        Text(stringResource(R.string.pm_url_https_required), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall)
                    }
                } else selected?.let { site ->
                    VaultSectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            WebsiteIcon(site)
                            Column {
                                Text(site.name, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                                Text(site.canonicalUrl, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                            }
                        }
                        // A1-19: the admin-managed catalogue decides where autofill offers this login; show it before saving.
                        Text(
                            stringResource(R.string.pm_catalogue_offered_on_sites, CatalogueAssociation.domains(site).joinToString(", ")),
                            style = MaterialTheme.typography.bodySmall,
                            color = VaultColors.TextSecondary,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        CatalogueAssociation.apps(site).takeIf { it.isNotEmpty() }?.let { apps ->
                            Text(
                                stringResource(R.string.pm_catalogue_offered_in_apps, apps.joinToString(", ")),
                                style = MaterialTheme.typography.bodySmall,
                                color = VaultColors.TextSecondary,
                            )
                        }
                    }
                }
                VaultInput(username, { username = it }, stringResource(R.string.pm_username), keyboardOptions = NoLearningKeyboardOptions)
                VaultInput(email, { email = it }, stringResource(R.string.pm_email), keyboardOptions = EmailKeyboardOptions)
                VaultPasswordInput(stringResource(R.string.pm_password), password, { password = it }, passwordVisible) { passwordVisible = !passwordVisible }
                if (password.isNotEmpty()) VaultStrengthMeter(password)
                VaultSecondaryButton(stringResource(R.string.pm_generate_password)) { generatorOpen = true }
                CategoryRow(category) { categoryPickerOpen = true }
                VaultInput(note, { note = it }, stringResource(R.string.pm_notes), singleLine = false, minLines = 2, keyboardOptions = SecretKeyboardOptions)
            } else {
                VaultInput(name, { name = it }, stringResource(R.string.pm_note_title))
                VaultInput(secureNote, { secureNote = it }, stringResource(R.string.pm_secure_note), singleLine = false, minLines = 4, keyboardOptions = SecretKeyboardOptions)
            }

            VaultSwitchRow(stringResource(R.string.pm_add_to_favourites), favourite, { favourite = it })
            Spacer(Modifier.height(2.dp))
            VaultPrimaryButton(stringResource(R.string.pm_save), enabled = canSave) {
                val normalized = if (custom || isEditing) normalizeUserUrl(url).orEmpty() else url
                val now = System.currentTimeMillis()
                onSave(VaultEntryPayload(
                    kind = if (isNote) VaultEntryPayload.Kind.SECURE_NOTE else VaultEntryPayload.Kind.LOGIN,
                    websiteCatalogId = if (isNote) null else selected?.id ?: initial?.payload?.websiteCatalogId,
                    websiteName = name,
                    websiteUrl = if (isNote) "" else normalized,
                    domains = if (isNote) emptyList() else selected?.let(CatalogueAssociation::domains) ?: listOfNotNull(CredentialMatcher.normalizeHost(normalized)),
                    androidPackageNames = if (isNote) emptyList() else selected?.let(CatalogueAssociation::apps) ?: initial?.payload?.androidPackageNames ?: emptyList(),
                    signingCertificates = if (isNote) emptyList() else selected?.signingCertificates ?: initial?.payload?.signingCertificates ?: emptyList(),
                    username = if (isNote) "" else username,
                    email = if (isNote) "" else email,
                    password = if (isNote) "" else password,
                    notes = note,
                    secureNote = secureNote,
                    category = category,
                    favourite = favourite,
                    customWebsite = custom || initial?.payload?.customWebsite == true,
                    createdAt = initial?.payload?.createdAt ?: now,
                    updatedAt = now,
                ), initial?.id)
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary)
            }
        }
    }

    if (generatorOpen) {
        PasswordGeneratorDialog(onGenerate, onUse = { password = it; generatorOpen = false }, onClose = { generatorOpen = false })
    }
    if (categoryPickerOpen) {
        CategoryPickerDialog(category, onSelect = { category = it; categoryPickerOpen = false }, onClose = { categoryPickerOpen = false })
    }
}

@Composable
private fun CategoryRow(category: VaultEntryPayload.Category, onClick: () -> Unit) {
    Column {
        Text(stringResource(R.string.pm_category), style = MaterialTheme.typography.labelLarge, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = VaultColors.SurfaceMuted,
            border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(categoryLabel(category)), color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
                Icon(painterResource(R.drawable.ic_settings_arrow_forward), null, tint = VaultColors.TextSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun CategoryPickerDialog(current: VaultEntryPayload.Category, onSelect: (VaultEntryPayload.Category) -> Unit, onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(20.dp),
        containerColor = VaultColors.Surface,
        title = { Text(stringResource(R.string.pm_category), fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary) },
        text = {
            Column {
                VaultEntryPayload.Category.entries.forEach { cat ->
                    Surface(onClick = { onSelect(cat) }, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            androidx.compose.material3.RadioButton(
                                selected = cat == current,
                                onClick = { onSelect(cat) },
                                colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = VaultColors.Primary),
                            )
                            Text(stringResource(categoryLabel(cat)), color = VaultColors.TextPrimary)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary) } },
    )
}

@Composable
private fun WebsiteListItem(site: CachedWebsite, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = VaultColors.Surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WebsiteIcon(site)
            Column(Modifier.weight(1f)) {
                Text(site.name, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary, style = MaterialTheme.typography.titleSmall)
                Text(site.canonicalUrl, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, maxLines = 1)
            }
            Icon(painterResource(R.drawable.ic_settings_arrow_forward), null, tint = VaultColors.TextSecondary.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun WebsiteIcon(site: CachedWebsite) {
    var bitmap by remember(site.iconUrl) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(site.iconUrl) {
        val icon = site.iconUrl ?: return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            runCatching { URL(icon).openStream().use { input -> BitmapFactory.decodeStream(input) } }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(bitmap!!.asImageBitmap(), contentDescription = null, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
    } else {
        VaultLetterIcon(site.name)
    }
}

// -----------------------------------------------------------------------------------------------
// Password generator dialog
// -----------------------------------------------------------------------------------------------

@Composable
private fun PasswordGeneratorDialog(generate: (PasswordGenerator.Options) -> String, onUse: (String) -> Unit, onClose: () -> Unit) {
    var length by remember { mutableFloatStateOf(20f) }
    var uppercase by remember { mutableStateOf(true) }
    var lowercase by remember { mutableStateOf(true) }
    var numbers by remember { mutableStateOf(true) }
    var symbols by remember { mutableStateOf(true) }
    var ambiguous by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    val context = LocalContext.current

    fun options() = PasswordGenerator.Options(length.toInt(), uppercase, lowercase, numbers, symbols, ambiguous)
    val anyClassSelected = uppercase || lowercase || numbers || symbols
    LaunchedEffect(length, uppercase, lowercase, numbers, symbols, ambiguous) {
        password = if (anyClassSelected) runCatching { generate(options()) }.getOrDefault("") else ""
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(20.dp),
        containerColor = VaultColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.pm_generator_title), fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.ic_settings_close), stringResource(R.string.pm_cancel), tint = VaultColors.TextSecondary)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(12.dp), color = VaultColors.PrimarySoft, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            password,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp,
                            color = VaultColors.TextPrimary,
                            maxLines = 2,
                            modifier = Modifier.weight(1f).padding(start = 14.dp, top = 14.dp, bottom = 14.dp),
                        )
                        IconButton(onClick = { copyToClipboard(context, "password", password, sensitive = true) }) {
                            Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.Primary)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pm_length, length.toInt()), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
                    StepperButton("-") { length = (length - 1).coerceAtLeast(12f) }
                    Spacer(Modifier.width(8.dp))
                    StepperButton("+") { length = (length + 1).coerceAtMost(64f) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("12", fontSize = 11.sp, color = VaultColors.TextSecondary)
                    Slider(
                        length, { length = it },
                        valueRange = 12f..64f,
                        colors = SliderDefaults.colors(thumbColor = VaultColors.Primary, activeTrackColor = VaultColors.Primary, inactiveTrackColor = VaultColors.PrimarySoft),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Text("64", fontSize = 11.sp, color = VaultColors.TextSecondary)
                }
                GeneratorToggle(stringResource(R.string.pm_include_uppercase), uppercase) { uppercase = it }
                GeneratorToggle(stringResource(R.string.pm_include_lowercase), lowercase) { lowercase = it }
                GeneratorToggle(stringResource(R.string.pm_include_numbers), numbers) { numbers = it }
                GeneratorToggle(stringResource(R.string.pm_include_symbols), symbols) { symbols = it }
                GeneratorToggle(stringResource(R.string.pm_avoid_ambiguous), ambiguous) { ambiguous = it }
            }
        },
        confirmButton = {
            VaultPrimaryButton(
                stringResource(R.string.pm_use_this_password),
                enabled = password.isNotEmpty(),
                onClick = { onUse(password) },
            )
        },
    )
}

@Composable
private fun StepperButton(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = VaultColors.SurfaceMuted,
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
    ) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = VaultColors.Primary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
    }
}

@Composable
private fun GeneratorToggle(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(
            checked, onChecked,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedTrackColor = VaultColors.Primary,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = VaultColors.SurfaceMuted,
                uncheckedBorderColor = VaultColors.Border,
            ),
        )
    }
}

// -----------------------------------------------------------------------------------------------
// Credential detail
// -----------------------------------------------------------------------------------------------

@Composable
private fun CredentialDetailScreen(
    entry: PasswordVaultRepository.EntryView,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    var reveal by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val isNote = entry.payload.kind == VaultEntryPayload.Kind.SECURE_NOTE

    if (confirmDelete) {
        VaultConfirmDialog(
            title = stringResource(R.string.pm_delete_credential_title),
            body = stringResource(R.string.pm_delete_credential_body, entry.payload.websiteName),
            confirmLabel = stringResource(R.string.pm_delete),
            destructive = true,
            onConfirm = { confirmDelete = false; onDelete() },
            onDismiss = { confirmDelete = false },
        )
    }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(entry.payload.websiteName, onBack) {
            IconButton(onClick = onEdit) {
                Icon(painterResource(R.drawable.ic_vault_edit), stringResource(R.string.pm_edit), tint = VaultColors.TextPrimary)
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                VaultLetterIcon(entry.payload.websiteName)
                Column {
                    Text(entry.payload.websiteName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VaultBadge(stringResource(categoryLabel(entry.payload.category)))
                        if (entry.payload.favourite) {
                            VaultBadge(stringResource(R.string.pm_favourite), icon = painterResource(R.drawable.ic_vault_star), tint = VaultColors.Amber)
                        }
                    }
                }
            }

            VaultSectionCard {
                if (!isNote && entry.payload.websiteUrl.isNotBlank()) {
                    DetailActionRow(
                        label = stringResource(R.string.pm_website),
                        value = entry.payload.websiteUrl,
                        actionIcon = R.drawable.ic_vault_open_in_new,
                        actionDescription = stringResource(R.string.pm_open_website),
                    ) {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(entry.payload.websiteUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                    HorizontalDivider(color = VaultColors.Border)
                }
                if (entry.payload.username.isNotBlank()) {
                    DetailActionRow(
                        label = stringResource(R.string.pm_username),
                        value = entry.payload.username,
                        actionIcon = R.drawable.ic_vault_copy,
                        actionDescription = stringResource(R.string.pm_copy),
                    ) { copyToClipboard(context, "username", entry.payload.username) }
                }
                if (entry.payload.email.isNotBlank()) {
                    DetailActionRow(
                        label = stringResource(R.string.pm_email),
                        value = entry.payload.email,
                        actionIcon = R.drawable.ic_vault_copy,
                        actionDescription = stringResource(R.string.pm_copy),
                    ) { copyToClipboard(context, "email", entry.payload.email) }
                }
                if (!isNote && entry.payload.password.isNotEmpty()) {
                    HorizontalDivider(color = VaultColors.Border)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.pm_password), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
                            Text(
                                if (reveal) entry.payload.password else "••••••••••••",
                                style = MaterialTheme.typography.bodyLarge,
                                color = VaultColors.TextPrimary,
                            )
                        }
                        IconButton(onClick = { reveal = !reveal }) {
                            Icon(
                                painterResource(if (reveal) R.drawable.ic_vault_eye_off else R.drawable.ic_vault_eye),
                                stringResource(if (reveal) R.string.pm_hide_password else R.string.pm_reveal_password),
                                tint = VaultColors.TextSecondary,
                            )
                        }
                        IconButton(onClick = { copyToClipboard(context, "password", entry.payload.password, sensitive = true) }) {
                            Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.TextSecondary)
                        }
                    }
                }
                if (entry.payload.notes.isNotBlank()) {
                    HorizontalDivider(color = VaultColors.Border)
                    Column {
                        Text(stringResource(R.string.pm_notes), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
                        Text(entry.payload.notes, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary)
                    }
                }
                if (entry.payload.secureNote.isNotBlank()) {
                    HorizontalDivider(color = VaultColors.Border)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.pm_secure_note), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
                            Text(entry.payload.secureNote, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary)
                        }
                        IconButton(onClick = { copyToClipboard(context, "secure-note", entry.payload.secureNote, sensitive = true) }) {
                            Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.TextSecondary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { confirmDelete = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_vault_delete), null, tint = VaultColors.Error, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.pm_delete), color = VaultColors.Error)
                }
            }
        }
    }
}

@Composable
private fun DetailActionRow(label: String, value: String, actionIcon: Int, actionDescription: String, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, maxLines = 1)
        }
        IconButton(onClick = onAction) {
            Icon(painterResource(actionIcon), actionDescription, tint = VaultColors.TextSecondary)
        }
    }
}

// -----------------------------------------------------------------------------------------------
// Security settings, devices, change password
// -----------------------------------------------------------------------------------------------

@Composable
private fun SecurityScreen(
    onBack: () -> Unit,
    onExport: () -> Unit,
    autoLockSeconds: Int,
    onAutoLockSeconds: (Int) -> Unit,
    onOpenDevices: () -> Unit,
    onOpenChangePassword: () -> Unit,
    biometricEnabled: Boolean,
    biometricSupported: Boolean,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    onDeleteVault: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var autofillOn by remember { mutableStateOf(AutofillEnablement.fullyEnabled(context)) }
    val autofillLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        autofillOn = AutofillEnablement.fullyEnabled(context)
    }

    if (confirmDelete) {
        VaultConfirmDialog(
            title = stringResource(R.string.pm_delete_vault_dialog_title),
            body = stringResource(R.string.pm_delete_vault_dialog_body),
            confirmLabel = stringResource(R.string.pm_delete_vault),
            destructive = true,
            onConfirm = { confirmDelete = false; onDeleteVault() },
            onDismiss = { confirmDelete = false },
        )
    }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_security), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            VaultSectionCard {
                // Without a strong biometric the toggle is hidden (it could never enrol); an existing enrolment can still be turned off.
                if (biometricSupported || biometricEnabled) {
                    VaultSwitchRow(
                        title = stringResource(R.string.pm_use_biometric_unlock),
                        subtitle = stringResource(R.string.pm_biometric_unlock_subtitle),
                        checked = biometricEnabled,
                        onChecked = { enabled -> if (enabled) onEnableBiometric() else onDisableBiometric() },
                    )
                    HorizontalDivider(color = VaultColors.Border)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pm_autolock), style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.pm_autolock_subtitle), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                    val options = listOf(0 to R.string.pm_autolock_immediately, 60 to R.string.pm_autolock_1m, 300 to R.string.pm_autolock_5m, 900 to R.string.pm_autolock_15m)
                    val selectedIndex = options.indexOfFirst { it.first == autoLockSeconds }.let { if (it >= 0) it else 1 }
                    VaultSegmentedControl(options.map { stringResource(it.second) }, selectedIndex) { index ->
                        onAutoLockSeconds(options[index].first)
                    }
                }
            }

            VaultSectionCard {
                VaultNavRow(
                    title = stringResource(R.string.pm_change_master_password),
                    icon = painterResource(R.drawable.ic_vault_key),
                    onClick = onOpenChangePassword,
                )
                HorizontalDivider(color = VaultColors.Border)
                VaultNavRow(
                    title = stringResource(R.string.pm_device_access),
                    subtitle = stringResource(R.string.pm_device_access_subtitle),
                    icon = painterResource(R.drawable.ic_settings_phone),
                    onClick = onOpenDevices,
                )
                HorizontalDivider(color = VaultColors.Border)
                VaultNavRow(
                    title = stringResource(R.string.pm_export_vault),
                    subtitle = stringResource(R.string.pm_export_subtitle),
                    icon = painterResource(R.drawable.ic_vault_open_in_new),
                    onClick = onExport,
                )
                HorizontalDivider(color = VaultColors.Border)
                VaultNavRow(
                    title = stringResource(R.string.pm_autofill_settings),
                    subtitle = stringResource(if (autofillOn) R.string.pm_autofill_status_on else R.string.pm_autofill_status_off),
                    icon = painterResource(R.drawable.ic_settings_tune),
                    onClick = {
                        AutofillEnablement.enableIntent(context)?.let { autofillLauncher.launch(it) }
                    },
                )
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = VaultColors.ErrorSoft),
                border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.ErrorBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    VaultNavRow(
                        title = stringResource(R.string.pm_delete_vault),
                        subtitle = stringResource(R.string.pm_delete_vault_subtitle),
                        icon = painterResource(R.drawable.ic_vault_delete),
                        iconTint = VaultColors.Error,
                        danger = true,
                        onClick = { confirmDelete = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun DevicesScreen(devices: List<PasswordVaultDevice>, currentDeviceId: UUID, onBack: () -> Unit, onRevokeDevice: (UUID) -> Unit) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_device_access), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val active = devices.filter { it.status == PasswordVaultDevice.Status.ACTIVE }
            Text(stringResource(R.string.pm_device_count, active.size), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            active.forEach { device ->
                VaultSectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(device.deviceName, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                            Text(device.platform, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                        }
                        // Revocation addresses the client-generated deviceId (not the server row id); this device is
                        // labelled instead of offering to revoke itself.
                        if (device.deviceId == currentDeviceId) {
                            Text(stringResource(R.string.pm_this_device), style = MaterialTheme.typography.labelMedium, color = VaultColors.Primary)
                        } else {
                            TextButton(onClick = { onRevokeDevice(device.deviceId) }) {
                                Text(stringResource(R.string.pm_revoke), color = VaultColors.Error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangePasswordScreen(busy: Boolean, onBack: () -> Unit, onChangePassword: (String, String) -> Unit) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_change_master_password), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VaultPasswordInput(stringResource(R.string.pm_current_password), old, { old = it }, visible) { visible = !visible }
            VaultPasswordInput(stringResource(R.string.pm_new_master_password), new, { new = it }, visible) { visible = !visible }
            VaultPasswordInput(stringResource(R.string.pm_confirm_password), confirm, { confirm = it }, visible) { visible = !visible }
            if (new.isNotEmpty()) MasterPasswordVerdictText(MasterPasswordPolicy.check(new))
            ConfirmMatchText(new, confirm)
            if (new.isNotEmpty()) VaultStrengthMeter(new)
            Text(stringResource(R.string.pm_strength_guidance), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
            InfoRow(icon = R.drawable.ic_settings_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_recovery_key_stays_valid))
            Spacer(Modifier.height(4.dp))
            VaultPrimaryButton(
                stringResource(R.string.pm_change_master_password),
                enabled = !busy && old.isNotEmpty() && MasterPasswordPolicy.accepts(new) && new == confirm,
            ) { onChangePassword(old, new) }
        }
    }
}

/** Secrets typed in clear (recovery key, notes, secure notes; no visual masking): keyboards treat a password field as private
 *  (no suggestions, autocorrect, personalised learning or cloud sync of typed words). */
private val SecretKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
private val NoLearningKeyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
private val EmailKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
