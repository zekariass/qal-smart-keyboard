package com.qalsmartkeyboard.app.passwordmanager

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload

// -----------------------------------------------------------------------------------------------
// Dashboard
// -----------------------------------------------------------------------------------------------

@Composable
internal fun VaultDashboard(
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
// Credential detail
// -----------------------------------------------------------------------------------------------

@Composable
internal fun CredentialDetailScreen(
    entry: PasswordVaultRepository.EntryView,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    readOnly: Boolean = false,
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
            TextButton(onClick = { confirmDelete = true }, enabled = !readOnly, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_vault_delete), null, tint = if (readOnly) VaultColors.TextSecondary else VaultColors.Error, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.pm_delete), color = if (readOnly) VaultColors.TextSecondary else VaultColors.Error)
                }
            }
            if (readOnly) {
                Text(stringResource(R.string.pm_ro_save_blocked), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error, modifier = Modifier.align(Alignment.CenterHorizontally))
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
