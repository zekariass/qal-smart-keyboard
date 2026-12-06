package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.util.UUID

/** What the add/edit form holds while the user types. */
internal data class EntryDraft(
    val isNote: Boolean,
    val custom: Boolean,
    val name: String,
    val url: String,
    val username: String,
    val email: String,
    val password: String,
    val notes: String,
    val secureNote: String,
    val category: VaultEntryPayload.Category,
    val favourite: Boolean,
)

/** Why a draft cannot be saved yet. The website address is optional (R3-11), so it is never one of the reasons. */
internal enum class EntryProblem { NAME_REQUIRED, PASSWORD_REQUIRED }

/** Canonicalises a user-entered URL; adds https:// when the scheme is missing, then applies the HTTPS-only rules. */
internal fun normalizeUserUrl(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
    return CredentialMatcher.normalizeHttpsUrl(withScheme)
}

/**
 * The rules of the add/edit form as pure functions: when a draft may be saved, and the payload it produces. Editing never
 * drops what the form cannot see: the catalogue domains, linked apps and certificates of the stored entry survive an edit
 * that leaves the website unchanged (R3-02, R1-09), and an invalid URL never replaces the stored one (R3-03).
 */
internal object EntryPayloadBuilder {

    /**
     * One rule for new and edited entries. Empty means the draft can be saved. A login needs a name and a password; the
     * address is optional: Wi-Fi passwords, router pages (`http://192.168.1.1`), app PINs and bank codes have none that
     * autofill could match. An address that is not an https one is kept as typed text with no autofill domains
     * ([hasAutofillAddress] says so on the form), never dropped (R3-03, R3-11).
     */
    fun problems(draft: EntryDraft): Set<EntryProblem> = buildSet {
        if (draft.name.isBlank()) add(EntryProblem.NAME_REQUIRED)
        if (draft.isNote) return@buildSet
        if (draft.password.isEmpty()) add(EntryProblem.PASSWORD_REQUIRED)
    }

    /**
     * False when the form holds an address autofill cannot use: text was typed but it is not an https address, so the login
     * is saved without domains. A blank address is not a problem (nothing to match, nothing to warn about).
     */
    fun hasAutofillAddress(draft: EntryDraft): Boolean {
        val typed = draft.url.trim()
        return typed.isEmpty() || normalizeUserUrl(typed) != null
    }

    /** Builds the payload to store. Call only when [problems] is empty. */
    fun build(draft: EntryDraft, initial: VaultEntryPayload?, selected: CachedWebsite?, now: Long): VaultEntryPayload {
        val base = initial ?: VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, createdAt = now, updatedAt = now)
        if (draft.isNote) {
            return base.copy(
                kind = VaultEntryPayload.Kind.SECURE_NOTE,
                websiteCatalogId = null,
                websiteName = draft.name,
                websiteUrl = "",
                domains = emptyList(),
                androidPackageNames = emptyList(),
                signingCertificates = emptyList(),
                username = "",
                email = "",
                password = "",
                notes = draft.notes,
                secureNote = draft.secureNote,
                category = draft.category,
                favourite = draft.favourite,
                customWebsite = draft.custom || initial?.customWebsite == true,
                updatedAt = now,
            )
        }
        val common = base.copy(
            kind = VaultEntryPayload.Kind.LOGIN,
            websiteName = draft.name,
            username = draft.username,
            email = draft.email,
            password = draft.password,
            notes = draft.notes,
            secureNote = draft.secureNote,
            category = draft.category,
            favourite = draft.favourite,
            updatedAt = now,
        )
        if (selected != null) {
            return common.copy(
                websiteCatalogId = selected.id,
                websiteUrl = draft.url,
                domains = CatalogueAssociation.domains(selected),
                androidPackageNames = CatalogueAssociation.apps(selected),
                signingCertificates = selected.signingCertificates,
                customWebsite = draft.custom || initial?.customWebsite == true,
            )
        }
        val typed = draft.url.trim()
        // An https address is canonicalised; anything else the person typed is kept as it is (text, no domains).
        val url = if (initial != null && typed == initial.websiteUrl) initial.websiteUrl else normalizeUserUrl(typed) ?: typed
        val host = CredentialMatcher.normalizeHost(url)
        val sameSite = initial != null && host == CredentialMatcher.normalizeHost(initial.websiteUrl)
        // Keep the stored domains while the site is the same; when the host changed, only those that still cover the new host.
        val kept = when {
            initial == null -> emptyList()
            sameSite -> initial.domains
            host == null -> emptyList()
            else -> initial.domains.filter { CredentialMatcher.hostMatches(host, listOf(it)) }
        }
        val domains = if (host != null && !CredentialMatcher.hostMatches(host, kept)) kept + host else kept
        // The catalogue association stays while the site does; another site leaves it.
        val catalogueId = initial?.websiteCatalogId?.takeIf { sameSite || kept.isNotEmpty() }
        return common.copy(
            websiteCatalogId = catalogueId,
            websiteUrl = url,
            domains = domains,
            customWebsite = draft.custom || initial?.customWebsite == true || (initial?.websiteCatalogId != null && catalogueId == null),
        )
    }

    /** True when saving would turn a stored login into a note and so remove what the note cannot hold. */
    fun discardsLoginFields(draft: EntryDraft, initial: VaultEntryPayload?): Boolean =
        initial != null && initial.kind == VaultEntryPayload.Kind.LOGIN && draft.isNote &&
            listOf(initial.websiteUrl, initial.username, initial.email, initial.password).any { it.isNotBlank() }

    /**
     * Another stored login for the same site and account, when saving [draft] would add a second one (R3-07). Entries
     * whose identity the edit does not change are not reported.
     */
    fun duplicateOf(
        draft: EntryDraft,
        initial: VaultEntryPayload?,
        selected: CachedWebsite?,
        others: List<PasswordVaultRepository.EntryView>,
        selfId: UUID?,
    ): PasswordVaultRepository.EntryView? {
        if (draft.isNote) return null
        val account = accountOf(draft.username, draft.email)
        val host = CredentialMatcher.normalizeHost(selected?.canonicalUrl ?: normalizeUserUrl(draft.url).orEmpty())
        if (account.isEmpty() || host == null) return null
        if (initial != null && accountOf(initial.username, initial.email) == account &&
            CredentialMatcher.normalizeHost(initial.websiteUrl) == host) return null
        return others.firstOrNull { other ->
            other.id != selfId && other.payload.kind == VaultEntryPayload.Kind.LOGIN &&
                accountOf(other.payload.username, other.payload.email) == account &&
                CredentialMatcher.normalizeHost(other.payload.websiteUrl) == host
        }
    }

    private fun accountOf(username: String, email: String): String = username.ifBlank { email }.trim().lowercase()
}
