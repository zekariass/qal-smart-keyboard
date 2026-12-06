package com.qalsmartkeyboard.app.autofill

import com.qalsmartkeyboard.app.passwordmanager.LinkTarget
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.data.passwordvault.CredentialLinkPolicy
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.util.Locale

/** What saving a login from another app or site does to the vault (P2, P3). */
internal sealed interface SavePlan {
    /** Same site or app, same login, same password: nothing to do. */
    data class AlreadySaved(val entry: PasswordVaultRepository.EntryView) : SavePlan

    /** Same site or app and login, another password: the stored password becomes history (the repository keeps 5). */
    data class UpdatePassword(val entry: PasswordVaultRepository.EntryView) : SavePlan

    /** The generator saved this password without a username; the username typed beside it is added. */
    data class AddUsername(val entry: PasswordVaultRepository.EntryView) : SavePlan

    /** Nothing stored for this site or app and login. */
    data object Create : SavePlan

    /** Whether showing [this] and then applying [other] would do the same thing (an entry id included). */
    fun sameAs(other: SavePlan): Boolean = when (this) {
        is AlreadySaved -> other is AlreadySaved && other.entry.id == entry.id
        is UpdatePassword -> other is UpdatePassword && other.entry.id == entry.id
        is AddUsername -> other is AddUsername && other.entry.id == entry.id
        Create -> other === Create
    }
}

/**
 * Decides, without any UI, whether a typed login is new or belongs to an entry that exists (P2, D3). A login belongs to an
 * entry when the entry would be offered for the same requester: [RequestOrigin.matches], that is an app linked by package
 * and signing certificate, or a verified host equal to or below a stored domain. A sibling host of the same registrable
 * domain does not match and is saved as its own login, because it may be another account.
 *
 * - Username on the form: the entry with the same login (ignoring case) is the same account: same password means
 *   nothing to do, another one means update. Without such an entry, an entry of the same site with no login and the same
 *   password is the one the generator saved a moment ago: the username is added to it. Otherwise a new login.
 * - No username (change-password pages): an entry with the same password is already saved; a single entry of the site is
 *   updated; with several the person must create one, since Zekey cannot tell which account changed.
 */
internal object SaveMerge {
    fun plan(origin: RequestOrigin, username: String, password: String, entries: List<PasswordVaultRepository.EntryView>): SavePlan {
        val same = entries.filter { origin.matches(it.payload) }
        val typed = username.normalised()
        if (typed.isNotEmpty()) {
            same.firstOrNull { loginOf(it) == typed }?.let {
                return if (it.payload.password == password) SavePlan.AlreadySaved(it) else SavePlan.UpdatePassword(it)
            }
            same.firstOrNull { loginOf(it).isEmpty() && it.payload.password == password }?.let { return SavePlan.AddUsername(it) }
            return SavePlan.Create
        }
        same.firstOrNull { it.payload.password == password }?.let { return SavePlan.AlreadySaved(it) }
        return same.singleOrNull()?.let { SavePlan.UpdatePassword(it) } ?: SavePlan.Create
    }

    private fun loginOf(e: PasswordVaultRepository.EntryView) = e.payload.username.ifBlank { e.payload.email }.normalised()

    private fun String.normalised() = trim().lowercase(Locale.ROOT)
}

/** The payloads a confirmed save stores. */
internal object SavePayloads {
    /**
     * A new login for [origin]: a site is stored as its exact https host (the host a verified browser reported, not the
     * registrable domain) with `customWebsite`; an app by package and signing certificate, with no address. Null when the
     * origin may not be linked ([RequestOrigin.linkTarget]: a browser without a verified host, Zekey itself, an app whose
     * certificate cannot be read).
     */
    fun newLogin(origin: RequestOrigin, ownPackage: String, name: String, username: String, password: String, notes: String, now: Long): VaultEntryPayload? {
        val base = VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN,
            websiteName = name.trim(),
            username = username.trim(),
            password = password,
            notes = notes,
            customWebsite = true,
            createdAt = now,
            updatedAt = now,
        )
        return when (val target = origin.linkTarget(ownPackage)) {
            is LinkTarget.Host -> base.copy(websiteUrl = "https://${target.host}", domains = listOf(target.host))
            is LinkTarget.App -> base.copy(
                androidPackageNames = listOf(target.packageName),
                signingCertificates = listOf(CredentialLinkPolicy.normalizeCertificate(target.certificateSha256)),
            )
            null -> null
        }
    }

    /** The stored login with the new password (and a username when it had none). */
    fun withPassword(old: VaultEntryPayload, username: String, password: String): VaultEntryPayload =
        old.copy(password = password, username = if (old.username.isBlank() && old.email.isBlank()) username.trim() else old.username)

    /** The generated login with the username typed beside it. */
    fun withUsername(old: VaultEntryPayload, username: String): VaultEntryPayload = old.copy(username = username.trim())

    /** The name a new login starts with: the host without a leading "www.", or the app's label. */
    fun defaultName(origin: RequestOrigin, label: String): String =
        (origin.verifiedWebHost?.removePrefix("www.") ?: label).ifBlank { origin.packageName }
}
