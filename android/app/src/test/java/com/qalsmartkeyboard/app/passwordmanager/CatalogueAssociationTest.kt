package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import org.junit.Assert.assertEquals
import org.junit.Test

/** A1-19: the add form shows, and the entry stores, exactly these catalogue associations. */
class CatalogueAssociationTest {

    private fun site(domains: List<String>, packages: List<String> = emptyList(), certs: List<String> = emptyList()) =
        CachedWebsite("id", "x", "X", "https://x.com/login", domains, "SOCIAL_MEDIA", null, packages, certs)

    @Test fun domainsIncludeCanonicalHostAndOnlyValidDistinctCatalogueDomains() {
        assertEquals(
            listOf("x.com", "www.x.com", "twitter.com"),
            CatalogueAssociation.domains(site(listOf("X.com", "www.x.com", "twitter.com", "*.evil.test", "not a domain"))),
        )
    }

    @Test fun appsAreListedOnlyWhenACertificateCanVerifyThem() {
        assertEquals(emptyList<String>(), CatalogueAssociation.apps(site(listOf("x.com"), listOf("com.twitter.android"))))
        assertEquals(
            listOf("com.twitter.android"),
            CatalogueAssociation.apps(site(listOf("x.com"), listOf("com.twitter.android", "com.twitter.android", " "), listOf("AA".repeat(32)))),
        )
    }
}
