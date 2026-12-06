package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher

/**
 * What a catalogue-backed login is tied to (A1-19). The catalogue is admin-managed, so the add form shows these lists
 * before the user saves, and exactly the shown lists are stored in the entry (later catalogue edits never change it).
 */
internal object CatalogueAssociation {

    /** Hosts the login will be offered on: the canonical URL's host plus the catalogue's valid domains, de-duplicated. */
    fun domains(site: CachedWebsite): List<String> =
        (listOfNotNull(CredentialMatcher.normalizeHost(site.canonicalUrl)) + site.domains.mapNotNull(CredentialMatcher::normalizeHost))
            .distinct()

    /** Apps the login will be offered in; app matching also needs a signing certificate, so none without one. */
    fun apps(site: CachedWebsite): List<String> =
        if (site.signingCertificates.isEmpty()) emptyList() else site.androidPackageNames.filter { it.isNotBlank() }.distinct()
}
