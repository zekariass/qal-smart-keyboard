package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.foundation.layout.Arrangement
import com.qalsmartkeyboard.app.ui.components.linesFor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import java.text.DateFormat
import java.util.Date
import java.util.UUID

// -----------------------------------------------------------------------------------------------
// Sync state, read-only banners, recently deleted
// -----------------------------------------------------------------------------------------------

/** One short line for the Security row: queue, refused rows, problem or last sync time. */
@Composable
internal fun syncSummary(state: VaultSyncState): String = when {
    state.running -> stringResource(R.string.pm_sync_running)
    state.readOnly -> stringResource(R.string.pm_sync_paused_read_only)
    state.rejected.isNotEmpty() -> stringResource(R.string.pm_sync_rejected_count, state.rejected.size)
    state.pendingCount > 0 -> stringResource(R.string.pm_sync_pending_count, state.pendingCount)
    state.lastError != null && state.lastError != VaultSyncError.OFFLINE -> stringResource(VaultMessages.forSyncError(state.lastError))
    state.lastSyncedAt != null -> stringResource(R.string.pm_sync_last, formatTime(state.lastSyncedAt))
    else -> stringResource(R.string.pm_sync_never)
}

private fun formatTime(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

/**
 * What the user needs to know above any unlocked vault screen, most urgent first: the server lost the vault, the account
 * has another one, the server's key settings differ, the server is unwell (calm, nothing is lost), a new recovery key is
 * waiting for confirmation, a new recovery key was dropped for a newer one made on another device.
 * [actionsEnabled] false (a call is running) disables the buttons.
 */
@Composable
internal fun VaultStatusBanners(
    state: VaultSyncState,
    recoveryUnconfirmed: Boolean,
    actionsEnabled: Boolean,
    onRestore: () -> Unit,
    onSwitch: () -> Unit,
    onReuploadKeys: () -> Unit,
    onConfirmRecovery: () -> Unit,
    onOpenSync: () -> Unit,
    onAcknowledgeRecoveryReplaced: () -> Unit = {},
) {
    when {
        state.serverVault == ServerVaultStatus.MISSING -> BannerCard(
            stringResource(R.string.pm_ro_missing_title), stringResource(R.string.pm_ro_missing_body),
            stringResource(R.string.pm_ro_restore), actionsEnabled, onRestore,
        )
        state.serverVault == ServerVaultStatus.OTHER_VAULT -> BannerCard(
            stringResource(R.string.pm_ro_other_title), stringResource(R.string.pm_ro_other_body),
            stringResource(R.string.pm_ro_switch), actionsEnabled, onSwitch,
        )
        state.serverKeyMaterialChanged -> BannerCard(
            stringResource(R.string.pm_key_changed_title), stringResource(R.string.pm_key_changed_body),
            stringResource(R.string.pm_key_changed_action), actionsEnabled, onReuploadKeys,
        )
        state.lastError == VaultSyncError.SERVER_UNAVAILABLE -> BannerCard(
            stringResource(R.string.pm_sync_unavailable_title), stringResource(R.string.pm_sync_unavailable_body),
            stringResource(R.string.pm_sync_details), true, onOpenSync, calm = true,
        )
        state.lastError == VaultSyncError.DEVICE_REVOKED -> BannerCard(
            stringResource(R.string.pm_sync_revoked_title), stringResource(R.string.pm_sync_err_device_revoked),
            stringResource(R.string.pm_sync_details), true, onOpenSync,
        )
        state.rejected.isNotEmpty() -> BannerCard(
            stringResource(R.string.pm_sync_rejected_title), stringResource(R.string.pm_sync_rejected_count, state.rejected.size),
            stringResource(R.string.pm_sync_see_which), true, onOpenSync,
        )
    }
    if (recoveryUnconfirmed) {
        BannerCard(
            stringResource(R.string.pm_recovery_banner), stringResource(R.string.pm_recovery_banner_body),
            stringResource(R.string.pm_recovery_banner_action), actionsEnabled, onConfirmRecovery,
        )
    }
    if (state.recoveryKeyReplaced) {
        BannerCard(
            stringResource(R.string.pm_recovery_replaced_title), stringResource(R.string.pm_recovery_replaced_body),
            stringResource(R.string.pm_recovery_replaced_ok), true, onAcknowledgeRecoveryReplaced,
        )
    }
}

@Composable
private fun BannerCard(title: String, body: String, action: String, enabled: Boolean, onAction: () -> Unit, calm: Boolean = false) {
    Surface(
        color = if (calm) VaultColors.PrimarySoft else VaultColors.ErrorSoft,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = if (calm) VaultColors.PrimaryText else VaultColors.Error, style = MaterialTheme.typography.bodyMedium)
            Text(body, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextPrimary)
            TextButton(onClick = onAction, enabled = enabled) {
                Text(action, color = if (enabled) VaultColors.PrimaryText else VaultColors.TextSecondary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** A password prompt for opening the account's other vault (read-only state OTHER_VAULT). */
@Composable
internal fun SwitchVaultScreen(busy: Boolean, onConfirm: (String) -> Unit, onBack: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_ro_switch), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_ro_switch_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultPasswordInput(stringResource(R.string.pm_master_password), password, { password = it }, visible) { visible = !visible }
            VaultPrimaryButton(stringResource(R.string.pm_unlock), enabled = !busy && password.isNotEmpty()) { onConfirm(password) }
        }
    }
}

/**
 * The sync status screen (R1-08): queued changes, the entries the server refused (named, with a reason), the last sync
 * time, the last problem, and "Sync now". [names] maps entry ids to the names the open vault shows.
 */
@Composable
internal fun SyncStatusScreen(
    state: VaultSyncState,
    names: Map<UUID, String>,
    busy: Boolean,
    onBack: () -> Unit,
    onSyncNow: () -> Unit,
    onRetryRejected: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_sync_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VaultSectionCard {
                StatusLine(stringResource(R.string.pm_sync_pending_label), if (state.pendingCount == 0) stringResource(R.string.pm_sync_all_uploaded) else state.pendingCount.toString())
                StatusLine(stringResource(R.string.pm_sync_last_label), state.lastSyncedAt?.let(::formatTime) ?: stringResource(R.string.pm_sync_never))
                StatusLine(
                    stringResource(R.string.pm_sync_problem_label),
                    state.lastError?.let { stringResource(VaultMessages.forSyncError(it)) } ?: stringResource(R.string.pm_sync_no_problem),
                )
            }
            VaultPrimaryButton(
                stringResource(if (state.running) R.string.pm_sync_running else R.string.pm_sync_now),
                enabled = !busy && !state.running,
                onClick = onSyncNow,
            )
            if (state.rejected.isNotEmpty()) {
                Text(stringResource(R.string.pm_sync_rejected_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                Text(stringResource(R.string.pm_sync_rejected_explain), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                VaultSectionCard {
                    state.rejected.forEach { r ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(names[r.entryId] ?: stringResource(R.string.pm_sync_unknown_entry), fontWeight = FontWeight.Medium, color = VaultColors.TextPrimary)
                            Text(stringResource(VaultMessages.forRejection(r.reason)), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
                        }
                    }
                }
                VaultSecondaryButton(stringResource(R.string.pm_sync_retry_rejected), enabled = !busy && !state.running, onClick = onRetryRejected)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary, modifier = Modifier.weight(1.4f))
    }
}

/** Entries deleted in the last 30 days, restorable here (decision 9). */
@Composable
internal fun RecentlyDeletedScreen(
    items: List<DeletedEntryView>,
    readOnly: Boolean,
    busy: Boolean,
    onBack: () -> Unit,
    onRestore: (UUID) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_recently_deleted_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.pm_recently_deleted_explain), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            if (readOnly) Text(stringResource(R.string.pm_ro_save_blocked), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
            if (items.isEmpty()) {
                Text(stringResource(R.string.pm_recently_deleted_empty), style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, modifier = Modifier.padding(top = 12.dp))
            }
            items.forEach { item ->
                VaultSectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        VaultLetterIcon(item.payload.websiteName)
                        Column(Modifier.weight(1f)) {
                            Text(item.payload.websiteName, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary, maxLines = linesFor(1))
                            Text(
                                item.payload.username.ifBlank { item.payload.email },
                                style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, maxLines = linesFor(1),
                            )
                            Text(stringResource(R.string.pm_deleted_on, formatTime(item.deletedAt)), style = MaterialTheme.typography.labelSmall, color = VaultColors.TextSecondary)
                        }
                        TextButton(onClick = { onRestore(item.id) }, enabled = !busy && !readOnly) {
                            Text(stringResource(R.string.pm_restore), color = if (!busy && !readOnly) VaultColors.PrimaryText else VaultColors.TextSecondary)
                        }
                    }
                }
            }
        }
    }
}
