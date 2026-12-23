package com.qalsmartkeyboard.app.passwordmanager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.autofill.AutofillEnablement
import java.util.UUID
import kotlinx.coroutines.launch
import com.qalsmartkeyboard.ime.R as ImeR

// -----------------------------------------------------------------------------------------------
// Security settings, devices, change password
// -----------------------------------------------------------------------------------------------

@Composable
internal fun SecurityScreen(
    onBack: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit = {},
    onOpenQuickAccess: () -> Unit = {},
    autoLockSeconds: Int,
    onAutoLockSeconds: (Int) -> Unit,
    onOpenDevices: () -> Unit,
    onOpenChangePassword: () -> Unit,
    biometricEnabled: Boolean,
    biometricSupported: Boolean,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    syncState: VaultSyncState,
    onOpenSync: () -> Unit,
    onOpenNewRecoveryKey: () -> Unit,
    onOpenRecentlyDeleted: () -> Unit,
    onDeleteVaultWithPassword: (String) -> Unit,
    onDeleteVaultWithBiometric: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var reauthDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // One row per system switch, each with its own status (R2-07); re-read when the system screen returns.
    val surfaces = remember { AutofillEnablement.Surface.entries.filter { AutofillEnablement.supported(context, it) } }
    var surfaceOn by remember { mutableStateOf(surfaces.associateWith { AutofillEnablement.enabled(context, it) }) }
    val autofillLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        surfaceOn = surfaces.associateWith { AutofillEnablement.enabled(context, it) }
    }

    if (confirmDelete) {
        VaultConfirmDialog(
            title = stringResource(R.string.pm_delete_vault_dialog_title),
            body = stringResource(R.string.pm_delete_vault_dialog_body),
            confirmLabel = stringResource(R.string.pm_delete_vault),
            destructive = true,
            onConfirm = { confirmDelete = false; reauthDelete = true },
            onDismiss = { confirmDelete = false },
        )
    }
    // Deleting the vault is not one tap on an unlocked phone: the master password or the fingerprint is asked again (decision 12).
    if (reauthDelete) {
        androidx.activity.compose.BackHandler { reauthDelete = false }
        ReauthScreen(
            title = stringResource(R.string.pm_reauth_title),
            body = stringResource(R.string.pm_reauth_delete_body),
            confirmLabel = stringResource(R.string.pm_delete_vault),
            biometricAvailable = biometricEnabled,
            onPassword = { reauthDelete = false; onDeleteVaultWithPassword(it) },
            onBiometric = { reauthDelete = false; onDeleteVaultWithBiometric() },
            onBack = { reauthDelete = false },
        )
        return
    }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_security), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            VaultSectionCard {
                VaultNavRow(
                    title = stringResource(R.string.pm_qa_title),
                    subtitle = stringResource(R.string.pm_qa_row_subtitle),
                    icon = painterResource(ImeR.drawable.zk_ic_shield),
                    onClick = onOpenQuickAccess,
                )
            }

            VaultSectionCard {
                VaultNavRow(
                    title = stringResource(R.string.pm_sync_title),
                    subtitle = syncSummary(syncState),
                    icon = painterResource(R.drawable.ic_settings_tune),
                    onClick = onOpenSync,
                )
            }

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
                    VaultSegmentedControl(options.map { stringResource(it.second) }, selectedIndex, role = Role.RadioButton) { index ->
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
                    title = stringResource(R.string.pm_recovery_row_title),
                    subtitle = stringResource(R.string.pm_recovery_row_subtitle),
                    icon = painterResource(R.drawable.ic_vault_key),
                    onClick = onOpenNewRecoveryKey,
                )
                HorizontalDivider(color = VaultColors.Border)
                VaultNavRow(
                    title = stringResource(R.string.pm_device_access),
                    subtitle = stringResource(R.string.pm_device_access_subtitle),
                    icon = painterResource(ImeR.drawable.zk_ic_phone),
                    onClick = onOpenDevices,
                )
                HorizontalDivider(color = VaultColors.Border)
                VaultNavRow(
                    title = stringResource(R.string.pm_recently_deleted_title),
                    subtitle = stringResource(R.string.pm_recently_deleted_subtitle),
                    icon = painterResource(R.drawable.ic_vault_delete),
                    onClick = onOpenRecentlyDeleted,
                )
                HorizontalDivider(color = VaultColors.Border)
                VaultNavRow(
                    title = stringResource(R.string.pm_import_title),
                    subtitle = stringResource(R.string.pm_import_row_subtitle),
                    icon = painterResource(R.drawable.ic_vault_open_in_new),
                    onClick = onImport,
                )
                HorizontalDivider(color = VaultColors.Border)
                VaultNavRow(
                    title = stringResource(R.string.pm_export_vault),
                    subtitle = stringResource(R.string.pm_export_subtitle),
                    icon = painterResource(R.drawable.ic_vault_open_in_new),
                    onClick = onExport,
                )
                for (surface in surfaces) {
                    val on = surfaceOn[surface] == true
                    HorizontalDivider(color = VaultColors.Border)
                    VaultNavRow(
                        title = stringResource(
                            if (surface == AutofillEnablement.Surface.AUTOFILL) R.string.pm_af_row_autofill else R.string.pm_af_row_credential_manager,
                        ),
                        subtitle = stringResource(if (on) R.string.pm_af_status_on else R.string.pm_autofill_status_off),
                        icon = painterResource(R.drawable.ic_settings_tune),
                        onClick = {
                            AutofillEnablement.launch({ autofillLauncher.launch(it) }, AutofillEnablement.settingsIntent(context, surface))
                        },
                    )
                }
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

/** What the Devices screen shows: not loaded yet, could not be loaded (offline: never "0 devices"), or the list. */
@Composable
internal fun DevicesScreen(
    devices: List<PasswordVaultDevice>?,
    loadFailed: Boolean,
    currentDeviceId: UUID,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRevokeDevice: (UUID) -> Unit,
) {
    var revoking by remember { mutableStateOf<PasswordVaultDevice?>(null) }
    revoking?.let { device ->
        VaultConfirmDialog(
            title = stringResource(R.string.pm_revoke_title),
            body = stringResource(R.string.pm_revoke_body, device.deviceName),
            confirmLabel = stringResource(R.string.pm_revoke),
            destructive = true,
            onConfirm = { revoking = null; onRevokeDevice(device.deviceId) },
            onDismiss = { revoking = null },
        )
    }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_device_access), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.pm_devices_explain), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
            when {
                loadFailed -> {
                    Text(stringResource(R.string.pm_devices_load_failed), color = VaultColors.Error, style = MaterialTheme.typography.bodyMedium)
                    VaultSecondaryButton(stringResource(R.string.pm_try_again), onClick = onRetry)
                }
                devices == null -> Text(stringResource(R.string.pm_devices_loading), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                else -> {
                    val active = devices.filter { it.status == PasswordVaultDevice.Status.ACTIVE }
                    Text(pluralStringResource(R.plurals.pm_device_count, active.size, active.size), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
                    active.forEach { device ->
                        VaultSectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(device.deviceName, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                                    Text(platformLabel(device.platform), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                                    Text(
                                        device.lastSyncAt?.let { stringResource(R.string.pm_device_last_sync, formatDeviceTime(it.toInstant().toEpochMilli())) }
                                            ?: stringResource(R.string.pm_device_never_synced),
                                        style = MaterialTheme.typography.labelSmall, color = VaultColors.TextSecondary,
                                    )
                                }
                                // Revocation addresses the client-generated deviceId (not the server row id); this device is
                                // labelled instead of offering to revoke itself. Revoking asks first (decision 12).
                                if (device.deviceId == currentDeviceId) {
                                    Text(stringResource(R.string.pm_this_device), style = MaterialTheme.typography.labelMedium, color = VaultColors.PrimaryText)
                                } else {
                                    TextButton(onClick = { revoking = device }) {
                                        Text(stringResource(R.string.pm_revoke), color = VaultColors.Error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatDeviceTime(millis: Long): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(millis))

/** The platform the server reports (`ANDROID`) as a person would write it. */
internal fun platformLabel(platform: String): String = when (platform.uppercase()) {
    "ANDROID" -> "Android"
    "IOS" -> "iOS"
    "WEB" -> "Web"
    else -> platform.lowercase().replaceFirstChar { it.uppercase() }
}

@Composable
internal fun ChangePasswordScreen(
    busy: Boolean,
    biometricEnabled: Boolean,
    onBack: () -> Unit,
    onForgotCurrent: () -> Unit,
    onChangePassword: (String, String) -> Unit,
) {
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
            if (new.isNotEmpty()) VaultStrengthMeter(new, minLength = MasterPasswordPolicy.MIN_LENGTH)
            Text(stringResource(R.string.pm_strength_guidance), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
            InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_recovery_key_stays_valid))
            Spacer(Modifier.height(4.dp))
            VaultPrimaryButton(
                stringResource(R.string.pm_change_master_password),
                enabled = !busy && old.isNotEmpty() && MasterPasswordPolicy.accepts(new) && new == confirm,
            ) { onChangePassword(old, new) }
            // The vault is open by fingerprint but the current password is forgotten: a fresh fingerprint check replaces it.
            if (biometricEnabled) {
                TextButton(onClick = onForgotCurrent, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.pm_set_new_password_link), color = VaultColors.PrimaryText)
                }
            }
        }
    }
}

/** "Set a new master password" without the old one: the biometric prompt that follows is the fresh confirmation. */
@Composable
internal fun SetNewPasswordScreen(busy: Boolean, onBack: () -> Unit, onSet: (String) -> Unit) {
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_set_new_password_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_set_new_password_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultPasswordInput(stringResource(R.string.pm_new_master_password), new, { new = it }, visible) { visible = !visible }
            VaultPasswordInput(stringResource(R.string.pm_confirm_password), confirm, { confirm = it }, visible) { visible = !visible }
            if (new.isNotEmpty()) MasterPasswordVerdictText(MasterPasswordPolicy.check(new))
            ConfirmMatchText(new, confirm)
            if (new.isNotEmpty()) VaultStrengthMeter(new, minLength = MasterPasswordPolicy.MIN_LENGTH)
            InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_recovery_key_stays_valid))
            Spacer(Modifier.height(4.dp))
            VaultPrimaryButton(
                stringResource(R.string.pm_set_new_password_button),
                enabled = !busy && MasterPasswordPolicy.accepts(new) && new == confirm,
            ) { onSet(new) }
        }
    }
}

/**
 * Asks the person at the phone to prove it with the master password or, when enrolled, the fingerprint, before a
 * destructive action. [onPassword] gets the typed password; the caller checks it and never stores it.
 */
@Composable
internal fun ReauthScreen(
    title: String,
    body: String,
    confirmLabel: String,
    biometricAvailable: Boolean,
    onPassword: (String) -> Unit,
    onBiometric: () -> Unit,
    onBack: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(title, onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(body, style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultPasswordInput(stringResource(R.string.pm_master_password), password, { password = it }, visible) { visible = !visible }
            VaultPrimaryButton(confirmLabel, enabled = password.isNotEmpty()) { onPassword(password) }
            if (biometricAvailable) {
                VaultSecondaryButton(stringResource(R.string.pm_use_fingerprint), onClick = onBiometric)
            }
        }
    }
}
