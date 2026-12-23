package com.qalsmartkeyboard.app.passwordmanager

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.util.UUID
import com.qalsmartkeyboard.ime.R as ImeR

// -----------------------------------------------------------------------------------------------
// Dashboard
// -----------------------------------------------------------------------------------------------

/**
 * The list of saved items. States (R3-10): [loading] until the first read finished, [loadFailed] with a retry, empty with
 * an invitation, and the list with search, chips and pull-to-refresh (R3-08, R3-12). [pendingIds] marks entries whose
 * latest change is not on the server yet. Each row copies its password with one tap (R3-05).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VaultDashboard(
    entries: List<PasswordVaultRepository.EntryView>,
    state: VaultListState,
    loading: Boolean,
    loadFailed: Boolean,
    pendingIds: Set<UUID>,
    refreshing: Boolean,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (PasswordVaultRepository.EntryView) -> Unit,
    onAdd: () -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onOpenSecurity: () -> Unit,
    onImport: (() -> Unit)? = null,
) {
    val resources = LocalResources.current
    val categoryName = { c: VaultEntryPayload.Category -> resources.getString(categoryLabel(c)) }
    val shown = remember(entries, state.query, state.filter) { VaultListLogic.apply(entries, state.query, state.filter, categoryName) }
    Column(Modifier.fillMaxSize()) {
        VaultHeader(stringResource(R.string.pm_vault_title), onBack) {
            IconButton(onClick = onRefresh) {
                Icon(painterResource(R.drawable.ic_vault_refresh), stringResource(R.string.pm_sync_now), tint = VaultColors.TextPrimary)
            }
            IconButton(onClick = onLock) {
                Icon(painterResource(R.drawable.ic_vault_lock), stringResource(R.string.pm_lock), tint = VaultColors.TextPrimary)
            }
            IconButton(onClick = onOpenSecurity) {
                Icon(painterResource(R.drawable.ic_vault_gear), stringResource(R.string.pm_security), tint = VaultColors.TextPrimary)
            }
        }
        when {
            loadFailed -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.pm_list_load_failed), color = VaultColors.TextPrimary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                VaultPrimaryButton(stringResource(R.string.pm_try_again), onClick = onRetry, modifier = Modifier.fillMaxWidth(0.7f))
            }
            loading && entries.isEmpty() -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator(color = VaultColors.Primary)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.pm_list_loading), color = VaultColors.TextSecondary)
            }
            entries.isEmpty() -> VaultEmptyState(
                title = stringResource(R.string.pm_empty_title),
                body = stringResource(R.string.pm_empty_body),
                actionLabel = stringResource(R.string.pm_add_password),
                onAction = onAdd,
                secondaryLabel = onImport?.let { stringResource(R.string.pm_import_title) },
                onSecondary = onImport,
            )
            else -> Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VaultSearchInput(state.query, { state.query = it }, stringResource(R.string.pm_search))
                FilterChips(entries, state)
                Text(
                    pluralStringResource(R.plurals.pm_items_count, shown.size, shown.size),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary,
                )
                PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (shown.isEmpty()) {
                        Text(emptyResultText(state), color = VaultColors.TextSecondary, modifier = Modifier.padding(top = 24.dp).fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                    LazyColumn(
                        Modifier.fillMaxSize(), state = state.listState,
                        verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 96.dp),
                    ) {
                        items(shown, key = { it.id }) { entry ->
                            CredentialCard(entry, backedUp = entry.id !in pendingIds) { onOpen(entry) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun emptyResultText(state: VaultListState): String = when {
    state.query.isNotBlank() -> stringResource(R.string.pm_no_results, state.query.trim())
    state.filter == ListFilter.Favourites -> stringResource(R.string.pm_no_favourites)
    state.filter == ListFilter.Notes -> stringResource(R.string.pm_no_notes_yet)
    else -> stringResource(R.string.pm_no_items_in_category)
}

/** All, Favourites, Notes and one chip per category in use. Choosing the chip again does not clear it: All does. */
@Composable
private fun FilterChips(entries: List<PasswordVaultRepository.EntryView>, state: VaultListState) {
    val favourites = entries.count { it.payload.favourite }
    val notes = VaultListLogic.noteCount(entries)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterPill(state.filter == ListFilter.All, stringResource(R.string.pm_filter_all), null, VaultColors.Primary) { state.filter = ListFilter.All }
        FilterPill(
            state.filter == ListFilter.Favourites,
            stringResource(R.string.pm_favourites) + if (favourites > 0) " ($favourites)" else "",
            R.drawable.ic_vault_star, VaultColors.Amber,
        ) { state.filter = ListFilter.Favourites }
        if (notes > 0) {
            FilterPill(state.filter == ListFilter.Notes, stringResource(R.string.pm_filter_notes, notes), R.drawable.ic_vault_note, VaultColors.Primary) { state.filter = ListFilter.Notes }
        }
        VaultListLogic.usedCategories(entries).forEach { category ->
            FilterPill(state.filter == ListFilter.InCategory(category), stringResource(categoryLabel(category)), null, VaultColors.Primary) {
                state.filter = ListFilter.InCategory(category)
            }
        }
    }
}

@Composable
private fun FilterPill(selected: Boolean, label: String, icon: Int?, iconTint: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) VaultColors.PrimarySoft else VaultColors.Surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) VaultColors.Primary else VaultColors.Border),
        modifier = Modifier.heightIn(min = 48.dp).semantics { this.selected = selected },
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            // The chosen chip also shows a tick: its fill and border colour are not the only sign (R3-14).
            if (selected) Icon(painterResource(ImeR.drawable.zk_ic_check), null, tint = VaultColors.PrimaryText, modifier = Modifier.size(14.dp))
            else if (icon != null) Icon(painterResource(icon), null, tint = iconTint, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (selected) VaultColors.PrimaryText else VaultColors.TextSecondary, maxLines = 1)
        }
    }
}

/**
 * One saved item. The row opens the detail; the password has its own button on the row, the user name and email sit in the
 * overflow menu, so getting a password out is one tap (R3-05). Nothing is copied by itself.
 */
@Composable
private fun CredentialCard(entry: PasswordVaultRepository.EntryView, backedUp: Boolean, onClick: () -> Unit) {
    val copy = rememberVaultCopier()
    var menuOpen by remember { mutableStateOf(false) }
    val p = entry.payload
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = VaultColors.Surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.weight(1f)) {
                Row(
                    Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VaultLetterIcon(p.websiteName)
                    Column(Modifier.weight(1f)) {
                        Text(p.websiteName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, color = VaultColors.TextPrimary)
                        Text(
                            p.username.ifBlank { p.email }.ifBlank { p.websiteUrl },
                            style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, maxLines = 1,
                        )
                        if (!backedUp) {
                            Text(stringResource(R.string.pm_not_backed_up), style = MaterialTheme.typography.labelSmall, color = VaultColors.Amber)
                        }
                    }
                    // The star is part of the row's spoken text, not only a colour.
                    if (p.favourite) Icon(painterResource(R.drawable.ic_vault_star), stringResource(R.string.pm_favourite), tint = VaultColors.Amber, modifier = Modifier.size(18.dp))
                }
            }
            if (p.kind == VaultEntryPayload.Kind.LOGIN && p.password.isNotEmpty()) {
                IconButton(onClick = { copy("password", p.password, true) }) {
                    Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy_password_for, p.websiteName), tint = VaultColors.Primary)
                }
            }
            if (p.username.isNotBlank() || p.email.isNotBlank()) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(painterResource(R.drawable.ic_vault_more), stringResource(R.string.pm_more_actions_for, p.websiteName), tint = VaultColors.TextSecondary)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = VaultColors.Surface) {
                        if (p.username.isNotBlank()) DropdownMenuItem(
                            text = { Text(stringResource(R.string.pm_copy_username), color = VaultColors.TextPrimary) },
                            onClick = { menuOpen = false; copy("username", p.username, false) },
                        )
                        if (p.email.isNotBlank()) DropdownMenuItem(
                            text = { Text(stringResource(R.string.pm_copy_email), color = VaultColors.TextPrimary) },
                            onClick = { menuOpen = false; copy("email", p.email, false) },
                        )
                    }
                }
            } else Spacer(Modifier.width(4.dp))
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
    onToggleFavourite: () -> Unit,
    readOnly: Boolean = false,
    /** Removes the link to an app package (R2-01: linked apps are listed and removable here). */
    onUnlinkApp: (String) -> Unit = {},
    /** Removes a linked website (V2 M2: hosts linked by "Search Zekey" are listed and removable here too). */
    onUnlinkHost: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val copy = rememberVaultCopier()
    var reveal by remember { mutableStateOf(false) }
    var revealNotes by remember { mutableStateOf(false) }
    var revealSecureNote by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmUnlink by remember { mutableStateOf<String?>(null) }
    var confirmUnlinkHost by remember { mutableStateOf<String?>(null) }
    val isNote = entry.payload.kind == VaultEntryPayload.Kind.SECURE_NOTE
    val linkedApps = entry.payload.androidPackageNames
    val appLabels = remember(linkedApps) { linkedApps.associateWith { appLabel(context, it) } }
    val linkedHosts = remember(entry.payload) { LinkedHosts.of(entry.payload) }

    confirmUnlinkHost?.let { host ->
        VaultConfirmDialog(
            title = stringResource(R.string.pm_linked_site_remove_title),
            body = stringResource(R.string.pm_linked_site_remove_body, host),
            confirmLabel = stringResource(R.string.pm_linked_app_remove_confirm),
            destructive = true,
            onConfirm = { confirmUnlinkHost = null; onUnlinkHost(host) },
            onDismiss = { confirmUnlinkHost = null },
        )
    }

    confirmUnlink?.let { pkg ->
        VaultConfirmDialog(
            title = stringResource(R.string.pm_linked_app_remove_title),
            body = stringResource(R.string.pm_linked_app_remove_body, appLabels[pkg] ?: pkg),
            confirmLabel = stringResource(R.string.pm_linked_app_remove_confirm),
            destructive = true,
            onConfirm = { confirmUnlink = null; onUnlinkApp(pkg) },
            onDismiss = { confirmUnlink = null },
        )
    }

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
            // The star flips the favourite flag at once; the edit form is no longer needed for it (R3-20).
            IconButton(onClick = onToggleFavourite, enabled = !readOnly) {
                Icon(
                    painterResource(R.drawable.ic_vault_star),
                    stringResource(if (entry.payload.favourite) R.string.pm_remove_favourite else R.string.pm_add_favourite),
                    tint = if (entry.payload.favourite) VaultColors.Amber else VaultColors.TextSecondary,
                )
            }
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
                    val openable = CredentialMatcherUrl.isOpenable(entry.payload.websiteUrl)
                    DetailActionRow(
                        label = stringResource(R.string.pm_website),
                        value = entry.payload.websiteUrl,
                        actionIcon = if (openable) R.drawable.ic_vault_open_in_new else R.drawable.ic_vault_copy,
                        actionDescription = stringResource(if (openable) R.string.pm_open_website else R.string.pm_copy),
                    ) {
                        if (openable) runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(entry.payload.websiteUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } else copy("website", entry.payload.websiteUrl, false)
                    }
                    HorizontalDivider(color = VaultColors.Border)
                }
                if (entry.payload.username.isNotBlank()) {
                    DetailActionRow(
                        label = stringResource(R.string.pm_username),
                        value = entry.payload.username,
                        actionIcon = R.drawable.ic_vault_copy,
                        actionDescription = stringResource(R.string.pm_copy),
                    ) { copy("username", entry.payload.username, false) }
                }
                if (entry.payload.email.isNotBlank()) {
                    DetailActionRow(
                        label = stringResource(R.string.pm_email),
                        value = entry.payload.email,
                        actionIcon = R.drawable.ic_vault_copy,
                        actionDescription = stringResource(R.string.pm_copy),
                    ) { copy("email", entry.payload.email, false) }
                }
                if (!isNote && entry.payload.password.isNotEmpty()) {
                    HorizontalDivider(color = VaultColors.Border)
                    SecretRow(
                        label = stringResource(R.string.pm_password),
                        value = entry.payload.password,
                        revealed = reveal,
                        monospace = true,
                        revealDescription = stringResource(R.string.pm_reveal_password),
                        hideDescription = stringResource(R.string.pm_hide_password),
                        onToggle = { reveal = !reveal },
                        onCopy = { copy("password", entry.payload.password, true) },
                    )
                }
                if (entry.payload.notes.isNotBlank()) {
                    HorizontalDivider(color = VaultColors.Border)
                    SecretRow(
                        label = stringResource(R.string.pm_notes),
                        value = entry.payload.notes,
                        revealed = revealNotes,
                        revealDescription = stringResource(R.string.pm_reveal_notes),
                        hideDescription = stringResource(R.string.pm_hide_notes),
                        onToggle = { revealNotes = !revealNotes },
                        onCopy = { copy("notes", entry.payload.notes, true) },
                    )
                }
                if (entry.payload.secureNote.isNotBlank()) {
                    HorizontalDivider(color = VaultColors.Border)
                    SecretRow(
                        label = stringResource(R.string.pm_secure_note),
                        value = entry.payload.secureNote,
                        revealed = revealSecureNote,
                        revealDescription = stringResource(R.string.pm_reveal_secure_note),
                        hideDescription = stringResource(R.string.pm_hide_secure_note),
                        onToggle = { revealSecureNote = !revealSecureNote },
                        onCopy = { copy("secure-note", entry.payload.secureNote, true) },
                    )
                }
            }

            if (!isNote && linkedApps.isNotEmpty()) {
                VaultSectionCard {
                    Text(stringResource(R.string.pm_linked_apps_title), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.pm_linked_apps_body), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                    linkedApps.forEach { pkg ->
                        val label = appLabels[pkg] ?: pkg
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, maxLines = 1)
                                if (label != pkg) Text(pkg, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, maxLines = 1)
                            }
                            IconButton(onClick = { confirmUnlink = pkg }, enabled = !readOnly) {
                                Icon(painterResource(R.drawable.ic_vault_delete), stringResource(R.string.pm_linked_app_remove, label),
                                    tint = if (readOnly) VaultColors.TextSecondary else VaultColors.Error)
                            }
                        }
                    }
                }
            }

            if (!isNote && linkedHosts.isNotEmpty()) {
                VaultSectionCard {
                    Text(stringResource(R.string.pm_linked_sites_title), style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.pm_linked_sites_body), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                    linkedHosts.forEach { host ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(host, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, maxLines = 1, modifier = Modifier.weight(1f))
                            IconButton(onClick = { confirmUnlinkHost = host }, enabled = !readOnly) {
                                Icon(painterResource(R.drawable.ic_vault_delete), stringResource(R.string.pm_linked_app_remove, host),
                                    tint = if (readOnly) VaultColors.TextSecondary else VaultColors.Error)
                            }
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

/**
 * The websites a login is offered on besides its own address (V2 M2): catalogue domains and hosts linked by "Search Zekey".
 * Shown in the detail screen, each removable, so a host linked by mistake can be seen and taken away. The address's own
 * host is not listed (it changes with the address in the editor).
 */
internal object LinkedHosts {
    fun of(payload: VaultEntryPayload): List<String> {
        val own = com.qalsmartkeyboard.data.passwordvault.CredentialMatcher.normalizeHost(payload.websiteUrl)
        return payload.domains.mapNotNull(com.qalsmartkeyboard.data.passwordvault.CredentialMatcher::normalizeHost)
            .distinct().filter { it != own }
    }

    /** The login without [host]: every stored spelling of it goes. */
    fun without(payload: VaultEntryPayload, host: String): VaultEntryPayload =
        payload.copy(domains = payload.domains.filter { com.qalsmartkeyboard.data.passwordvault.CredentialMatcher.normalizeHost(it) != host })
}

/** The installed app's name for a linked package, or the package itself when it is not installed (or not visible). */
private fun appLabel(context: android.content.Context, packageName: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
}.getOrDefault(packageName)

/** True when the address is one the system can open for the person (an https or http page), not free text such as "Router". */
internal object CredentialMatcherUrl {
    fun isOpenable(url: String): Boolean {
        val lower = url.trim().lowercase()
        return (lower.startsWith("https://") || lower.startsWith("http://")) && !lower.contains(' ')
    }
}

/**
 * A value that stays hidden until the person taps the eye (passwords, notes, secure notes), with a copy button. A revealed
 * password is monospaced so look-alike characters can be told apart (R3-20).
 */
@Composable
private fun SecretRow(
    label: String,
    value: String,
    revealed: Boolean,
    revealDescription: String,
    hideDescription: String,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    monospace: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
            val hidden = stringResource(R.string.pm_value_hidden)
            Text(
                if (revealed) value else "••••••••••••",
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = if (monospace) FontFamily.Monospace else null,
                color = VaultColors.TextPrimary,
                // Twelve dots read aloud as twelve "bullets"; a hidden value says only that it is hidden.
                modifier = if (revealed) Modifier else Modifier.semantics { contentDescription = hidden },
            )
        }
        IconButton(onClick = onToggle) {
            Icon(
                painterResource(if (revealed) R.drawable.ic_vault_eye_off else R.drawable.ic_vault_eye),
                if (revealed) hideDescription else revealDescription,
                tint = VaultColors.TextSecondary,
            )
        }
        IconButton(onClick = onCopy) {
            Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.TextSecondary)
        }
    }
}

@Composable
private fun DetailActionRow(label: String, value: String, actionIcon: Int, actionDescription: String, onAction: () -> Unit) {
    // A long address or user name is cut after two lines with an ellipsis; a tap on it shows all of it (R3-15).
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(role = Role.Button) { expanded = !expanded }) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = VaultColors.TextSecondary)
            Text(
                value, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary,
                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onAction) {
            Icon(painterResource(actionIcon), actionDescription, tint = VaultColors.TextSecondary)
        }
    }
}
