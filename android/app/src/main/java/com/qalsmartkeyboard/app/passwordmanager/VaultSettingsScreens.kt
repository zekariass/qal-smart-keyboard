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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.autofill.AutofillEnablement
import java.util.UUID
import kotlinx.coroutines.launch

// -----------------------------------------------------------------------------------------------
// Security settings, devices, change password
// -----------------------------------------------------------------------------------------------

@Composable
internal fun SecurityScreen(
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
internal fun DevicesScreen(devices: List<PasswordVaultDevice>, currentDeviceId: UUID, onBack: () -> Unit, onRevokeDevice: (UUID) -> Unit) {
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
internal fun ChangePasswordScreen(busy: Boolean, onBack: () -> Unit, onChangePassword: (String, String) -> Unit) {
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
