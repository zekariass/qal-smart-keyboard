package com.qalsmartkeyboard.app.autofill

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.ListFilter
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.app.passwordmanager.VaultColors
import com.qalsmartkeyboard.app.passwordmanager.VaultHeader
import com.qalsmartkeyboard.app.passwordmanager.VaultLetterIcon
import com.qalsmartkeyboard.app.passwordmanager.VaultListLogic
import com.qalsmartkeyboard.app.passwordmanager.VaultPrimaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultSearchInput
import com.qalsmartkeyboard.app.passwordmanager.VaultSecondaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultSectionCard
import com.qalsmartkeyboard.data.passwordvault.CredentialLinkPolicy
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload

/**
 * Who asked for a login, as the search screen shows it before anything is filled or linked (P1 security rules): the
 * app's label, package, installer and the start of its certificate digest, or the exact host in a verified browser.
 */
internal data class SearchRequester(
    val label: String,
    val packageName: String,
    /** The verified https host when the request came from a browser; null for an app. */
    val host: String?,
    /** The first 8 hex digits of the app's signing certificate; null for a browser. */
    val certificatePrefix: String?,
    val fromPlayStore: Boolean,
    /** Why "Remember" is not offered, or null when it is. */
    @param:StringRes val noLinkReason: Int?,
) {
    val canLink: Boolean get() = noLinkReason == null

    /**
     * Whether "Remember" starts checked for a login (V2 M2): only when it can link, the login is not saved for another site
     * or app ([LinkContext.savedElsewhere]), and an app was installed by Google Play. A link is a lasting decision; a
     * look-alike page or a sideloaded app must not get it by default.
     */
    fun rememberByDefault(savedElsewhere: String?): Boolean = canLink && savedElsewhere == null && (host != null || fromPlayStore)

    companion object {
        fun of(origin: RequestOrigin, label: String, fromPlayStore: Boolean, readOnly: Boolean, ownPackage: String) = SearchRequester(
            label = label,
            packageName = origin.packageName,
            host = origin.verifiedWebHost.takeIf { origin.isBrowser },
            certificatePrefix = origin.certificateSha256?.takeIf { !origin.isBrowser }?.let(CredentialLinkPolicy::shortFingerprint),
            fromPlayStore = fromPlayStore,
            noLinkReason = when {
                readOnly -> R.string.pm_search_no_link_readonly
                origin.linkTarget(ownPackage) == null -> R.string.pm_search_no_link
                else -> null
            },
        )
    }
}

/** Where a picked login already belongs, compared with who asks for it (V2 M2). */
internal object LinkContext {
    /**
     * The site or app a login is saved for when that is not the requester, or null when it matches the requester or says
     * nothing about where it belongs. A page: the login's own address or linked hosts, when none covers the page's host
     * (`bank.com` for a login picked on `bank-secure-login.com`). An app: the apps the login is linked to, when this app is
     * not one of them. A login saved for a site, picked in an app, is the ordinary case linking exists for: no warning.
     */
    fun savedElsewhere(origin: RequestOrigin, payload: VaultEntryPayload): String? {
        if (origin.matches(payload)) return null
        return if (origin.isBrowser) {
            val hosts = (listOfNotNull(CredentialMatcher.normalizeHost(payload.websiteUrl)) + payload.domains.mapNotNull(CredentialMatcher::normalizeHost)).distinct()
            hosts.firstOrNull()
        } else {
            payload.androidPackageNames.firstOrNull { it.isNotBlank() && it != origin.packageName }
        }
    }
}

/**
 * The vault search of "Search Zekey": every usable login with a search box; picking one opens an inline confirmation
 * ("Fill … in …?", the requester's identity, "Remember for this app"). Inline, not a dialog, so the screen is testable and
 * nothing covers the identity lines. "Remember" starts checked only when it is safe to ([SearchRequester.rememberByDefault]);
 * a login saved for another site or app is warned about (V2 M2).
 *
 * @param usable which entries can be filled here (a password form needs a password, Credential Manager a login name)
 * @param savedElsewhere where a login belongs when that is not the requester ([LinkContext.savedElsewhere]), or null
 * @param onConfirm the picked entry and whether to remember it for the requester
 */
@Composable
internal fun VaultSearchScreen(
    requester: SearchRequester,
    entries: List<PasswordVaultRepository.EntryView>,
    usable: (PasswordVaultRepository.EntryView) -> Boolean,
    busy: Boolean,
    error: Int?,
    onConfirm: (PasswordVaultRepository.EntryView, Boolean) -> Unit,
    onCancel: () -> Unit,
    savedElsewhere: (PasswordVaultRepository.EntryView) -> String? = { null },
) {
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<PasswordVaultRepository.EntryView?>(null) }
    val chosen = picked
    if (chosen != null) {
        LinkConfirmation(requester, chosen, savedElsewhere(chosen), busy, error, onConfirm = { remember -> onConfirm(chosen, remember) }, onBack = { picked = null })
        return
    }
    val logins = remember(entries) { entries.filter { it.payload.kind == VaultEntryPayload.Kind.LOGIN && usable(it) } }
    val shown = VaultListLogic.apply(logins, query, ListFilter.All) { "" }
    Column(Modifier.fillMaxSize()) {
        VaultHeader(stringResource(R.string.pm_search_title), onCancel)
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.pm_search_for, requester.label), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultSearchInput(query, { query = it }, stringResource(R.string.pm_search_hint))
        }
        when {
            logins.isEmpty() -> EmptyText(R.string.pm_search_no_logins)
            shown.isEmpty() -> EmptyText(R.string.pm_search_empty)
            else -> LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                items(shown, key = { it.id }) { entry ->
                    val p = entry.payload
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { picked = entry }.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        VaultLetterIcon(p.websiteName)
                        Column(Modifier.weight(1f)) {
                            Text(p.websiteName, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium, maxLines = 1)
                            val login = p.username.ifBlank { p.email }
                            if (login.isNotBlank()) Text(login, color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                    HorizontalDivider(color = VaultColors.Border)
                }
            }
        }
    }
}

@Composable
private fun EmptyText(@StringRes text: Int) {
    Text(stringResource(text), color = VaultColors.TextSecondary, modifier = Modifier.fillMaxWidth().padding(24.dp))
}

@Composable
private fun LinkConfirmation(
    requester: SearchRequester,
    entry: PasswordVaultRepository.EntryView,
    elsewhere: String?,
    busy: Boolean,
    error: Int?,
    onConfirm: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var remember by remember(entry.id) { mutableStateOf(requester.rememberByDefault(elsewhere)) }
    val p = entry.payload
    val login = p.username.ifBlank { p.email }.ifBlank { p.websiteName }
    Column(Modifier.fillMaxSize()) {
        VaultHeader(stringResource(R.string.pm_search_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_search_confirm_title, login, requester.label),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
            RequesterIdentityCard(requester)
            if (elsewhere != null) {
                Text(
                    if (requester.host != null) stringResource(R.string.pm_search_mismatch_host, elsewhere, requester.host)
                    else stringResource(R.string.pm_search_mismatch_app, elsewhere),
                    color = VaultColors.Error, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (requester.canLink) {
                Row(
                    Modifier.fillMaxWidth().toggleable(value = remember, role = Role.Checkbox, onValueChange = { remember = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = remember, onCheckedChange = null,
                        colors = CheckboxDefaults.colors(checkedColor = VaultColors.Primary, uncheckedColor = VaultColors.TextSecondary))
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(
                            if (requester.host != null) stringResource(R.string.pm_search_remember_host, requester.host)
                            else stringResource(R.string.pm_search_remember_app),
                            color = VaultColors.TextPrimary,
                        )
                        Text(stringResource(R.string.pm_search_remember_body), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                requester.noLinkReason?.let { Text(stringResource(it), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodySmall) }
            }
            error?.let { Text(stringResource(it), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall) }
            VaultPrimaryButton(stringResource(R.string.pm_search_fill), enabled = !busy) { onConfirm(remember && requester.canLink) }
            VaultSecondaryButton(stringResource(R.string.pm_back), enabled = !busy, onClick = onBack)
        }
    }
}

/** Who is asking, in the lines the person checks before anything is filled, linked or saved (shared with the save screens). */
@Composable
internal fun RequesterIdentityCard(requester: SearchRequester) {
    VaultSectionCard {
        if (requester.host != null) {
            Text(stringResource(R.string.pm_search_site, requester.host), color = VaultColors.TextPrimary)
        } else {
            Text(stringResource(R.string.pm_search_app_package, requester.packageName), color = VaultColors.TextPrimary)
            Text(
                stringResource(if (requester.fromPlayStore) R.string.pm_search_from_play else R.string.pm_search_not_from_play),
                color = if (requester.fromPlayStore) VaultColors.TextSecondary else VaultColors.Error,
                style = MaterialTheme.typography.bodySmall,
            )
            requester.certificatePrefix?.let {
                Text(stringResource(R.string.pm_search_app_cert, it), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
