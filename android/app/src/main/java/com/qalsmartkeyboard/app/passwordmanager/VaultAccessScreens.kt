package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.ime.R as ImeR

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
internal fun SignInRequiredScreen(onSignIn: () -> Unit) {
    CenteredScreen {
        Spacer(Modifier.height(24.dp))
        VaultShieldBadge()
        Text(stringResource(R.string.pm_signin_required_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary, textAlign = TextAlign.Center)
        Text(stringResource(R.string.pm_signin_required_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, textAlign = TextAlign.Center)
        VaultSectionCard {
            listOf(R.string.pm_signin_step1, R.string.pm_signin_step2, R.string.pm_signin_step3).forEachIndexed { i, label ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    // The badge grows with the font size, so its number is never clipped at 200%.
                    Surface(shape = CircleShape, color = VaultColors.PrimarySoft, modifier = Modifier.size(28.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))) {
                        Box(contentAlignment = Alignment.Center) { Text("${i + 1}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = VaultColors.PrimaryText) }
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

/** What the account's server side says about a vault, as far as the start screen knows (R3-09). */
internal enum class StartStatus { CHECKING, HAS_VAULT, NO_VAULT, UNKNOWN }

/**
 * The first screen when this phone has no vault file. It asks the server whether the account already has a vault and shows
 * only the action that fits: unlock the existing one, or create the first. When that cannot be told (offline), both are
 * offered with a note, and "Check again".
 */
@Composable
internal fun VaultStartScreen(status: StartStatus, onCreate: () -> Unit, onUnlock: () -> Unit, onCheckAgain: () -> Unit) {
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
            val body = when (status) {
                StartStatus.HAS_VAULT -> R.string.pm_start_has_vault_body
                StartStatus.UNKNOWN -> R.string.pm_start_unknown_body
                else -> R.string.pm_welcome_body_v2
            }
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            when (status) {
                StartStatus.CHECKING -> {
                    CircularProgressIndicator(color = VaultColors.Primary)
                    Text(stringResource(R.string.pm_start_checking), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                }
                StartStatus.HAS_VAULT -> VaultPrimaryButton(stringResource(R.string.pm_unlock_existing), onClick = onUnlock)
                StartStatus.NO_VAULT -> VaultPrimaryButton(stringResource(R.string.pm_create_vault), onClick = onCreate)
                StartStatus.UNKNOWN -> {
                    VaultPrimaryButton(stringResource(R.string.pm_unlock_existing), onClick = onUnlock)
                    VaultSecondaryButton(stringResource(R.string.pm_create_vault), onClick = onCreate)
                    TextButton(onClick = onCheckAgain) { Text(stringResource(R.string.pm_check_again), color = VaultColors.PrimaryText) }
                }
            }
            Text(stringResource(R.string.pm_e2e_badge), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
        }
    }
}

@Composable
internal fun VaultSetupScreen(busy: Boolean, onBack: () -> Unit, onCreate: (String) -> Unit) {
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
                        Icon(painterResource(ImeR.drawable.zk_ic_check), null, tint = VaultColors.Success, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.pm_passwords_match), style = MaterialTheme.typography.bodySmall, color = VaultColors.Success)
                    } else {
                        Text(stringResource(R.string.pm_passwords_differ), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
                    }
                }
            }
            if (password.isNotEmpty()) MasterPasswordVerdictText(verdict)
            VaultStrengthMeter(password, minLength = MasterPasswordPolicy.MIN_LENGTH)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VaultChecklistItem(stringResource(R.string.pm_check_length), password.length >= MasterPasswordPolicy.MIN_LENGTH)
                // Only the length is a requirement; the two below are advice (R3-19).
                Text(stringResource(R.string.pm_check_tips_title), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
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
internal fun MasterPasswordVerdictText(verdict: MasterPasswordPolicy.Verdict) {
    val message = when (verdict) {
        MasterPasswordPolicy.Verdict.TOO_SHORT -> R.string.pm_passwords_too_short
        MasterPasswordPolicy.Verdict.TOO_WEAK -> R.string.pm_password_too_weak
        MasterPasswordPolicy.Verdict.OK -> return
    }
    Text(stringResource(message), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
}

/** A confirmation field's match state, shown once something was typed into it. */
@Composable
internal fun ConfirmMatchText(password: String, confirm: String) {
    if (confirm.isEmpty()) return
    if (password == confirm) {
        Text(stringResource(R.string.pm_passwords_match), style = MaterialTheme.typography.bodySmall, color = VaultColors.Success)
    } else {
        Text(stringResource(R.string.pm_passwords_differ), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
    }
}

/**
 * Shows a recovery key and asks the user to type back its last group before anything is committed (decision 4): when a
 * vault is created the server is not called until it matches, and a new key replaces the old one only then. Nothing here
 * is saved or restored by the system: the typed text and the key are plain memory.
 */
@Composable
internal fun RecoveryKeyConfirmScreen(
    title: String,
    explain: String,
    recoveryKey: String,
    confirmLabel: String,
    busy: Boolean,
    onConfirm: (String) -> Unit,
    onBack: () -> Unit,
    /** Opens the system's "save as" picker; null hides the button. The screen warns first (the file IS the key). */
    onSaveFile: (() -> Unit)? = null,
) {
    var typed by remember { mutableStateOf("") }
    var warnFile by remember { mutableStateOf(false) }
    val copy = rememberVaultCopier()
    val matches = RecoveryKeys.matchesLastGroup(recoveryKey, typed)
    val tooLong = typed.filter { it != '-' && !it.isWhitespace() }.length >= RecoveryKeys.lastGroup(recoveryKey).length
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        VaultHeader(title, onBack)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(explain, style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            Surface(shape = RoundedCornerShape(14.dp), color = VaultColors.PrimarySoft, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        recoveryKey,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = VaultColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { copy("recovery-key", recoveryKey, true) }) {
                        Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.Primary)
                    }
                }
            }
            if (onSaveFile != null) {
                VaultSecondaryButton(stringResource(R.string.pm_save_key_file), enabled = !busy) { warnFile = true }
            }
            InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_recovery_safe_place))
            InfoRow(icon = R.drawable.ic_vault_warning, tint = VaultColors.Error, text = stringResource(R.string.pm_recovery_loss_warning))
            Text(stringResource(R.string.pm_recovery_type_prompt), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary)
            // The recovery key is a secret: no autocorrect, suggestions or keyboard learning.
            VaultInput(typed, { typed = it }, stringResource(R.string.pm_recovery_last_group), isError = tooLong && !matches, keyboardOptions = SecretKeyboardOptions)
            if (tooLong && !matches) {
                Text(stringResource(R.string.pm_err_recovery_mismatch), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
            }
            VaultPrimaryButton(confirmLabel, enabled = !busy && matches) { onConfirm(typed) }
        }
    }
    if (warnFile && onSaveFile != null) {
        VaultConfirmDialog(
            title = stringResource(R.string.pm_save_key_file_title),
            body = stringResource(R.string.pm_save_key_file_body),
            confirmLabel = stringResource(R.string.pm_save_key_file_confirm),
            onConfirm = { warnFile = false; onSaveFile() },
            onDismiss = { warnFile = false },
        )
    }
}

/** Entry of "Create a new recovery key", and what the app shows after an unlock while a new key was never confirmed. */
@Composable
internal fun RecoveryIntroScreen(unconfirmed: Boolean, busy: Boolean, onCreate: () -> Unit, onKeepCurrent: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        VaultHeader(stringResource(if (unconfirmed) R.string.pm_recovery_unconfirmed_title else R.string.pm_recovery_intro_title), onBack)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                stringResource(if (unconfirmed) R.string.pm_recovery_unconfirmed_body else R.string.pm_recovery_intro_body),
                style = MaterialTheme.typography.bodyMedium,
                color = VaultColors.TextSecondary,
            )
            InfoRow(icon = R.drawable.ic_vault_warning, tint = VaultColors.Error, text = stringResource(R.string.pm_recovery_loss_warning))
            VaultPrimaryButton(stringResource(R.string.pm_recovery_intro_create), enabled = !busy, onClick = onCreate)
            if (unconfirmed) {
                VaultSecondaryButton(stringResource(R.string.pm_recovery_keep_current), enabled = !busy, onClick = onKeepCurrent)
                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.pm_not_now), color = VaultColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
internal fun InfoRow(icon: Int, tint: Color, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(18.dp).padding(top = 1.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
    }
}

/**
 * Unlocking (frame 33:330). The fingerprint is the big, obvious action and the master password the fallback under it; the
 * promise ("encrypted on this phone, only you can open them") replaces a long explanation. A wrong password shows the field in
 * its Error state with [passwordError] under it. The recovery key lives behind "Forgot your master password?" (with "Reset
 * vault" under it). The password field is focused when the screen opens (unless the fingerprint prompt is about to show) and
 * the keyboard's Done key unlocks (R3-05); [focusTick] counts the times the prompt was dismissed, which brings the keyboard up.
 * Everything typed is plain memory: it is not saved across a rotation.
 */
@Composable
internal fun UnlockVaultScreen(
    busy: Boolean,
    biometricAvailable: Boolean,
    focusPasswordAtStart: Boolean,
    focusTick: Int,
    onBack: () -> Unit,
    onBiometric: () -> Unit,
    onUnlock: (String) -> Unit,
    onRecover: (String, String) -> Unit,
    onReset: () -> Unit,
    passwordError: String? = null,
) {
    var showReset by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var newVisible by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val startFocused = remember { focusPasswordAtStart }

    if (showReset) {
        androidx.activity.compose.BackHandler { showReset = false }
        ResetVaultScreen(busy = busy, onConfirm = { showReset = false; onReset() }, onBack = { showReset = false })
        return
    }
    if (forgot) {
        androidx.activity.compose.BackHandler { forgot = false }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            VaultHeader(stringResource(R.string.pm_tab_recovery_key), { forgot = false })
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
                // Forgot the password and has no recovery key: the only way on is to start over (decision 5).
                TextButton(onClick = { showReset = true }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.pm_reset_vault), color = VaultColors.Error)
                }
            }
        }
        return
    }
    LaunchedEffect(focusTick) {
        if (startFocused || focusTick > 0) runCatching { focus.requestFocus() }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pmu_title), onBack)
        Column(
            Modifier.padding(horizontal = 24.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)).background(VaultColors.PrimarySoft), contentAlignment = Alignment.Center) {
                Icon(painterResource(ImeR.drawable.zk_ic_lock), null, tint = VaultColors.Primary, modifier = Modifier.size(32.dp))
            }
            Text(
                stringResource(R.string.pm_unlock_title), style = MaterialTheme.typography.headlineSmall, color = VaultColors.TextPrimary,
                textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.pmu_unlock_promise), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, textAlign = TextAlign.Center)
            if (biometricAvailable) {
                FingerprintButton(enabled = !busy, onClick = onBiometric)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(Modifier.weight(1f), color = VaultColors.Border)
                    Text(stringResource(R.string.pmu_or), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                    HorizontalDivider(Modifier.weight(1f), color = VaultColors.Border)
                }
            }
            VaultPasswordInput(
                stringResource(R.string.pm_master_password), password, { password = it }, visible,
                onImeDone = { if (!busy && password.isNotEmpty()) onUnlock(password) },
                focusRequester = focus,
                errorText = passwordError,
            ) { visible = !visible }
            VaultPrimaryButton(stringResource(R.string.pm_unlock), enabled = !busy && password.isNotEmpty()) { onUnlock(password) }
            TextButton(onClick = { forgot = true }, enabled = !busy) {
                Text(stringResource(R.string.pm_forgot_password), color = VaultColors.PrimaryText, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** The big round fingerprint action of the unlock screen: one button, named by its label. */
@Composable
private fun FingerprintButton(enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(20.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(88.dp).border(2.dp, VaultColors.Primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(ImeR.drawable.zk_ic_fingerprint), null, tint = VaultColors.Primary, modifier = Modifier.size(44.dp))
        }
        Text(stringResource(R.string.pm_unlock_biometric), style = MaterialTheme.typography.labelLarge, color = VaultColors.PrimaryText)
    }
}

/**
 * "Reset vault": deleting every saved password is asked for by typing a phrase, not by one more tap. A screen rather than
 * a dialog, so the explanation and the field have room and the system keyboard never hides the button.
 */
@Composable
internal fun ResetVaultScreen(busy: Boolean, onConfirm: () -> Unit, onBack: () -> Unit) {
    val phrase = stringResource(R.string.pm_reset_phrase)
    var typed by remember { mutableStateOf("") }
    val matches = typed.trim().equals(phrase, ignoreCase = true)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_reset_vault_title), onBack)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            InfoRow(icon = R.drawable.ic_vault_warning, tint = VaultColors.Error, text = stringResource(R.string.pm_reset_vault_body))
            Text(stringResource(R.string.pm_reset_phrase_prompt, phrase), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary)
            VaultInput(typed, { typed = it }, stringResource(R.string.pm_reset_phrase_label), keyboardOptions = NoLearningKeyboardOptions)
            VaultPrimaryButton(stringResource(R.string.pm_reset_vault_confirm), enabled = !busy && matches, onClick = onConfirm)
            TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary)
            }
        }
    }
}
