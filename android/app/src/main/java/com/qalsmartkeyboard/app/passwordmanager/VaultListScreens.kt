package com.qalsmartkeyboard.app.passwordmanager

import android.content.Intent
import com.qalsmartkeyboard.app.ui.components.linesFor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.ZekeyIcons
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import com.qalsmartkeyboard.ime.R as ImeR

/** Test tags of the list and detail screens. */
internal object VaultTestTags {
    /** The security card under the search field: it opens the Security screen. */
    const val SECURITY_CARD = "vault-security-card"

    /** How many of the free passwords are used; it opens the plans. Not there for an account without a limit. */
    const val LIMIT_CARD = "vault-limit-card"
}

// -----------------------------------------------------------------------------------------------
// Dashboard
// -----------------------------------------------------------------------------------------------

/**
 * The list of saved items (frame 33:407). Search first, one security card (amber when something needs fixing, green when
 * not; it is the way into the Security screen), category chips, then one grouped card of logins with a monogram and a
 * copy button on each row. States (R3-10): [loading] until the first read finished, [loadFailed] with a retry, empty with
 * an invitation. [pendingIds] marks entries whose latest change is not on the server yet. A row copies its password with one
 * tap (R3-05); a long press offers the user name and the email. [onBack] is handled by the host's system Back; the frame
 * has no arrow on this screen.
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
    @Suppress("UNUSED_PARAMETER") onBack: () -> Unit,
    onLock: () -> Unit,
    onOpenSecurity: () -> Unit,
    onImport: (() -> Unit)? = null,
    entryLimit: Int? = null,
    onUpgrade: () -> Unit = {},
) {
    val resources = LocalResources.current
    val categoryName = { c: VaultEntryPayload.Category -> resources.getString(categoryLabel(c)) }
    val shown = remember(entries, state.query, state.filter) { VaultListLogic.apply(entries, state.query, state.filter, categoryName) }
    val health = remember(entries) { VaultHealth.of(entries) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.pmu_title),
                style = MaterialTheme.typography.headlineSmall,
                color = VaultColors.TextPrimary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(ImeR.drawable.zk_ic_refresh), stringResource(R.string.pm_sync_now), tint = VaultColors.TextPrimary)
            }
            IconButton(onClick = onLock, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(ImeR.drawable.zk_ic_lock), stringResource(R.string.pm_lock), tint = VaultColors.TextPrimary)
            }
        }
        // With a list the card scrolls in it, under the search. In every other state (loading, failed, empty) it sits here, so the
        // Security screen (import, auto-lock, devices, recovery key, delete) stays one tap away even when there is nothing to list.
        val listShown = !loadFailed && !(loading && entries.isEmpty()) && entries.isNotEmpty()
        if (!listShown) SecurityCard(health, onOpenSecurity, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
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
            else -> PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    Modifier.fillMaxSize(), state = state.listState,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 96.dp),
                ) {
                    item(key = "search") {
                        val logins = VaultListLogic.loginCount(entries)
                        VaultSearchInput(
                            state.query, { state.query = it },
                            if (logins == entries.size) pluralStringResource(R.plurals.pmu_search_logins, logins, logins)
                            else pluralStringResource(R.plurals.pmu_search_items, entries.size, entries.size),
                        )
                    }
                    item(key = "health") { SecurityCard(health, onOpenSecurity, Modifier.padding(top = 12.dp)) }
                    if (entryLimit != null) {
                        item(key = "limit") { LimitCard(entries.size, entryLimit, onUpgrade, Modifier.padding(top = 8.dp)) }
                    }
                    item(key = "chips") { FilterChips(entries, state, Modifier.padding(top = 4.dp, bottom = 8.dp)) }
                    if (shown.isEmpty()) {
                        item(key = "none") {
                            Text(emptyResultText(state), color = VaultColors.TextSecondary, modifier = Modifier.padding(top = 24.dp).fillMaxWidth(), textAlign = TextAlign.Center)
                        }
                    }
                    itemsIndexed(shown, key = { _, e -> e.id }) { index, entry ->
                        CredentialRow(entry, backedUp = entry.id !in pendingIds, first = index == 0, last = index == shown.lastIndex) { onOpen(entry) }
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

/**
 * The security card (frame 33:407): "2 weak passwords, 1 reused / Fix them in Security" in amber, or a calm green line when
 * nothing needs fixing. Either way it opens the Security screen, where the vault's settings live (there is no separate tab).
 */
@Composable
private fun SecurityCard(health: VaultHealth, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val healthy = health.isHealthy
    val container = if (healthy) VaultColors.SuccessSoft else VaultColors.WarningSoft
    val accent = if (healthy) VaultColors.Success else VaultColors.Star
    val title = if (healthy) stringResource(R.string.pmu_health_ok_title) else healthTitle(health)
    val body = stringResource(if (healthy) R.string.pmu_health_ok_body else R.string.pmu_health_fix)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = container,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth().testTag(VaultTestTags.SECURITY_CARD),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(ImeR.drawable.zk_ic_shield), null, tint = accent, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = VaultColors.TextPrimary)
                // On the dark tints the grey second line would be just under 4.5:1 (VaultContrastTest), so it is the plain text colour.
                Text(body, style = MaterialTheme.typography.bodyMedium, color = if (LocalVaultPalette.current.isDark) VaultColors.TextPrimary else VaultColors.TextSecondary)
            }
            Icon(ZekeyIcons.Chevron.painter(), null, tint = VaultColors.TextSecondary, modifier = Modifier.size(20.dp))
        }
    }
}

/** "Free passwords used: 2 of 3", and the way to Premium. An account over a lowered limit sees its real count. */
@Composable
private fun LimitCard(used: Int, limit: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val full = used >= limit
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = VaultColors.Surface,
        border = BorderStroke(1.dp, VaultColors.Border),
        modifier = modifier.fillMaxWidth().testTag(VaultTestTags.LIMIT_CARD),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.pm_limit_used, used, limit), style = MaterialTheme.typography.titleSmall, color = VaultColors.TextPrimary)
                Text(
                    stringResource(if (full) R.string.pm_limit_title else R.string.pm_limit_unlimited),
                    style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary,
                )
            }
            Icon(ZekeyIcons.Chevron.painter(), null, tint = VaultColors.TextSecondary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun healthTitle(health: VaultHealth): String = when {
    health.weak > 0 && health.reused > 0 -> stringResource(
        R.string.pmu_health_both,
        pluralStringResource(R.plurals.pmu_health_weak, health.weak, health.weak),
        pluralStringResource(R.plurals.pmu_health_reused_short, health.reused, health.reused),
    )
    health.weak > 0 -> pluralStringResource(R.plurals.pmu_health_weak, health.weak, health.weak)
    else -> pluralStringResource(R.plurals.pmu_health_reused, health.reused, health.reused)
}

/** All, Favourites, Notes and one chip per category in use. Choosing the chip again does not clear it: All does. */
@Composable
private fun FilterChips(entries: List<PasswordVaultRepository.EntryView>, state: VaultListState, modifier: Modifier = Modifier) {
    val favourites = entries.count { it.payload.favourite }
    val notes = VaultListLogic.noteCount(entries)
    val star = VaultColors.Star
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        VaultChip(stringResource(R.string.pm_filter_all), state.filter == ListFilter.All, { state.filter = ListFilter.All })
        VaultChip(
            stringResource(R.string.pm_favourites) + if (favourites > 0) " ($favourites)" else "",
            state.filter == ListFilter.Favourites, { state.filter = ListFilter.Favourites },
            leadingIcon = painterResource(R.drawable.ic_vault_star), iconTint = star,
        )
        if (notes > 0) {
            VaultChip(
                stringResource(R.string.pm_filter_notes, notes), state.filter == ListFilter.Notes, { state.filter = ListFilter.Notes },
                leadingIcon = painterResource(R.drawable.ic_vault_note),
            )
        }
        VaultListLogic.usedCategories(entries).forEach { category ->
            VaultChip(stringResource(categoryLabel(category)), state.filter == ListFilter.InCategory(category), { state.filter = ListFilter.InCategory(category) })
        }
    }
}

/**
 * The look of one row in a stack that reads as a single rounded card: the first row has the top corners, the last the
 * bottom ones, every row but the last ends in a hairline. The outline is drawn with its far edges pushed outside the row
 * and clipped, so neighbouring rows do not draw a double line between them.
 */
private fun Modifier.groupedRow(first: Boolean, last: Boolean, fill: Color, border: Color, radius: Dp = 16.dp): Modifier {
    val shape = RoundedCornerShape(
        topStart = if (first) radius else 0.dp, topEnd = if (first) radius else 0.dp,
        bottomStart = if (last) radius else 0.dp, bottomEnd = if (last) radius else 0.dp,
    )
    return this.clip(shape).clipToBounds().drawBehind {
        val r = radius.toPx()
        val stroke = 1.dp.toPx()
        val half = stroke / 2
        val top = if (first) 0f else -2 * r
        val bottom = if (last) size.height else size.height + 2 * r
        drawRoundRect(fill, Offset(0f, top), Size(size.width, bottom - top), CornerRadius(r), style = Fill)
        drawRoundRect(
            border, Offset(half, top + half), Size(size.width - stroke, bottom - top - stroke),
            CornerRadius(r - half), style = Stroke(stroke),
        )
        if (!last) drawLine(border, Offset(0f, size.height - half), Offset(size.width, size.height - half), strokeWidth = stroke)
    }
}

/**
 * One saved item. The row opens the detail; the copy button gives the password in one tap (R3-05, marked sensitive so the
 * system hides it in the clipboard preview); a long press offers the user name and the email. Nothing is copied by itself.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CredentialRow(entry: PasswordVaultRepository.EntryView, backedUp: Boolean, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val copy = rememberVaultCopier()
    var menuOpen by remember { mutableStateOf(false) }
    val p = entry.payload
    val hasMenu = p.username.isNotBlank() || p.email.isNotBlank()
    val menuLabel = stringResource(R.string.pmu_row_more_label)
    Box(Modifier.fillMaxWidth().groupedRow(first, last, VaultColors.Surface, VaultColors.Border)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .combinedClickable(
                        role = Role.Button, onClick = onClick,
                        onLongClick = if (hasMenu) ({ menuOpen = true }) else null,
                        onLongClickLabel = if (hasMenu) menuLabel else null,
                    )
                    .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VaultLetterIcon(p.websiteName, size = 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(p.websiteName, style = MaterialTheme.typography.titleSmall, color = VaultColors.TextPrimary, maxLines = linesFor(1), overflow = TextOverflow.Ellipsis)
                    Text(
                        p.username.ifBlank { p.email }.ifBlank { p.websiteUrl },
                        style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, maxLines = linesFor(1), overflow = TextOverflow.Ellipsis,
                    )
                    if (!backedUp) {
                        Text(stringResource(R.string.pm_not_backed_up), style = MaterialTheme.typography.labelSmall, color = VaultColors.Amber)
                    }
                }
                // The star is part of the row's spoken text, not only a colour.
                if (p.favourite) Icon(painterResource(R.drawable.ic_vault_star), stringResource(R.string.pm_favourite), tint = VaultColors.Star, modifier = Modifier.size(18.dp))
            }
            if (p.kind == VaultEntryPayload.Kind.LOGIN && p.password.isNotEmpty()) {
                IconButton(onClick = { copy("password", p.password, true) }, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(ImeR.drawable.zk_ic_copy), stringResource(R.string.pm_copy_password_for, p.websiteName), tint = VaultColors.TextSecondary)
                }
            } else Spacer(Modifier.width(8.dp))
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
}

// -----------------------------------------------------------------------------------------------
// Credential detail
// -----------------------------------------------------------------------------------------------

/**
 * One saved login (frame 33:582): monogram and name, the category and a favourite chip, then one card with a copy button
 * on every field and the password hidden above its strength bar, and a separate card for the notes. Every reveal of a stored
 * secret asks [revealGate] first, and so does Edit while the form would show notes or a secure note still hidden here (U5.2).
 */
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
    revealGate: VaultRevealGate = VaultRevealGate.Always,
) {
    val context = LocalContext.current
    val copy = rememberVaultCopier()
    var reveal by remember { mutableStateOf(false) }
    var revealNotes by remember { mutableStateOf(false) }
    var revealSecureNote by remember { mutableStateOf(false) }
    // Leaving the app hides all three: coming back asks the gate again (U5.2).
    HideSecretsOnLeave {
        reveal = false
        revealNotes = false
        revealSecureNote = false
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmUnlink by remember { mutableStateOf<String?>(null) }
    var confirmUnlinkHost by remember { mutableStateOf<String?>(null) }
    val isNote = entry.payload.kind == VaultEntryPayload.Kind.SECURE_NOTE
    val linkedApps = entry.payload.androidPackageNames
    val appLabels = remember(linkedApps) { linkedApps.associateWith { appLabel(context, it) } }
    val linkedHosts = remember(entry.payload) { LinkedHosts.of(entry.payload) }
    // Showing goes through the gate; hiding again never does.
    fun toggle(shown: Boolean, set: (Boolean) -> Unit) {
        if (shown) set(false) else revealGate.request { set(true) }
    }
    // The form shows the notes and the secure note as text (U5.2): while either is still hidden here, Edit asks the gate too.
    fun edit() {
        if (EditorReveal.showsHiddenSecret(entry.payload, notesShown = revealNotes, secureNoteShown = revealSecureNote)) revealGate.request(onEdit) else onEdit()
    }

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
            IconButton(onClick = { edit() }, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(ImeR.drawable.zk_ic_pencil), stringResource(R.string.pm_edit), tint = VaultColors.TextPrimary)
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VaultLetterIcon(entry.payload.websiteName, size = 64.dp)
            // The name is already the screen's heading above; this larger copy is for the eye only.
            Text(
                entry.payload.websiteName, style = MaterialTheme.typography.titleLarge, color = VaultColors.TextPrimary, textAlign = TextAlign.Center,
                modifier = Modifier.clearAndSetSemantics {},
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                VaultBadge(stringResource(categoryLabel(entry.payload.category)))
                val favouriteLabel = stringResource(if (entry.payload.favourite) R.string.pm_remove_favourite else R.string.pm_add_favourite)
                VaultChip(
                    stringResource(R.string.pm_favourite), entry.payload.favourite, onToggleFavourite,
                    // The chip's name says what a tap does; its text and tick say how it stands.
                    modifier = Modifier.semantics { contentDescription = favouriteLabel },
                    leadingIcon = painterResource(R.drawable.ic_vault_star), iconTint = VaultColors.Star,
                    enabled = !readOnly,
                )
            }

            VaultSectionCard {
                val showUsername = entry.payload.username.isNotBlank()
                val showEmail = entry.payload.email.isNotBlank()
                val showPassword = !isNote && entry.payload.password.isNotEmpty()
                val showWebsite = !isNote && entry.payload.websiteUrl.isNotBlank()
                if (showUsername) {
                    DetailActionRow(
                        label = stringResource(R.string.pm_username),
                        value = entry.payload.username,
                        actionIcon = ImeR.drawable.zk_ic_copy,
                        actionDescription = stringResource(R.string.pm_copy),
                    ) { copy("username", entry.payload.username, false) }
                }
                if (showEmail) {
                    if (showUsername) HorizontalDivider(color = VaultColors.Border)
                    DetailActionRow(
                        label = stringResource(R.string.pm_email),
                        value = entry.payload.email,
                        actionIcon = ImeR.drawable.zk_ic_copy,
                        actionDescription = stringResource(R.string.pm_copy),
                    ) { copy("email", entry.payload.email, false) }
                }
                if (showPassword) {
                    if (showUsername || showEmail) HorizontalDivider(color = VaultColors.Border)
                    SecretRow(
                        label = stringResource(R.string.pm_password),
                        value = entry.payload.password,
                        revealed = reveal,
                        monospace = true,
                        revealDescription = stringResource(R.string.pm_reveal_password),
                        hideDescription = stringResource(R.string.pm_hide_password),
                        onToggle = { toggle(reveal) { reveal = it } },
                        onCopy = { copy("password", entry.payload.password, true) },
                        below = { VaultStrengthMeter(entry.payload.password, showTitle = false) },
                    )
                }
                if (showWebsite) {
                    if (showUsername || showEmail || showPassword) HorizontalDivider(color = VaultColors.Border)
                    val openable = CredentialMatcherUrl.isOpenable(entry.payload.websiteUrl)
                    DetailActionRow(
                        label = stringResource(R.string.pm_website),
                        value = entry.payload.websiteUrl,
                        actionIcon = if (openable) ImeR.drawable.zk_ic_external else ImeR.drawable.zk_ic_copy,
                        actionDescription = stringResource(if (openable) R.string.pm_open_website else R.string.pm_copy),
                    ) {
                        if (openable) runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(entry.payload.websiteUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } else copy("website", entry.payload.websiteUrl, false)
                    }
                }
            }

            if (entry.payload.notes.isNotBlank()) {
                VaultSectionCard {
                    SecretRow(
                        label = stringResource(R.string.pm_notes),
                        value = entry.payload.notes,
                        revealed = revealNotes,
                        revealDescription = stringResource(R.string.pm_reveal_notes),
                        hideDescription = stringResource(R.string.pm_hide_notes),
                        onToggle = { toggle(revealNotes) { revealNotes = it } },
                        onCopy = { copy("notes", entry.payload.notes, true) },
                    )
                }
            }
            if (entry.payload.secureNote.isNotBlank()) {
                VaultSectionCard {
                    SecretRow(
                        label = stringResource(R.string.pm_secure_note),
                        value = entry.payload.secureNote,
                        revealed = revealSecureNote,
                        revealDescription = stringResource(R.string.pm_reveal_secure_note),
                        hideDescription = stringResource(R.string.pm_hide_secure_note),
                        onToggle = { toggle(revealSecureNote) { revealSecureNote = it } },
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
                                Text(label, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, maxLines = linesFor(1))
                                if (label != pkg) Text(pkg, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, maxLines = linesFor(1))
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
                            Text(host, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, maxLines = linesFor(1), modifier = Modifier.weight(1f))
                            IconButton(onClick = { confirmUnlinkHost = host }, enabled = !readOnly) {
                                Icon(painterResource(R.drawable.ic_vault_delete), stringResource(R.string.pm_linked_app_remove, host),
                                    tint = if (readOnly) VaultColors.TextSecondary else VaultColors.Error)
                            }
                        }
                    }
                }
            }

            if (entry.payload.updatedAt > 0) {
                val changed = remember(entry.payload.updatedAt) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.payload.updatedAt)) }
                Text(stringResource(R.string.pmu_last_changed, changed), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, textAlign = TextAlign.Center)
            }
            TextButton(onClick = { confirmDelete = true }, enabled = !readOnly) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(ImeR.drawable.zk_ic_trash), null, tint = if (readOnly) VaultColors.TextSecondary else VaultColors.Error, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.pm_delete), style = MaterialTheme.typography.labelLarge, color = if (readOnly) VaultColors.TextSecondary else VaultColors.Error)
                }
            }
            if (readOnly) {
                Text(stringResource(R.string.pm_ro_save_blocked), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error, textAlign = TextAlign.Center)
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
 * password is monospaced so look-alike characters can be told apart (R3-20). [below] draws under the value (the strength bar).
 * The eye button only calls [onToggle]: whether showing is allowed is the caller's decision (the reveal seam).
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
    below: (@Composable () -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            IconButton(onClick = onToggle, modifier = Modifier.size(48.dp)) {
                Icon(
                    painterResource(if (revealed) R.drawable.ic_vault_eye_off else R.drawable.ic_vault_eye),
                    if (revealed) hideDescription else revealDescription,
                    tint = VaultColors.TextSecondary,
                )
            }
            IconButton(onClick = onCopy, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(ImeR.drawable.zk_ic_copy), stringResource(R.string.pm_copy), tint = VaultColors.TextSecondary)
            }
        }
        below?.invoke()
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
                maxLines = if (expanded) Int.MAX_VALUE else linesFor(2), overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onAction, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(actionIcon), actionDescription, tint = VaultColors.TextSecondary)
        }
    }
}
