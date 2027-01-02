package com.qalsmartkeyboard.data.passwordvault

import com.qalsmartkeyboard.data.passwordvault.CredentialLinkPolicy.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R2-01 / P1: which apps and sites a login may be linked to, and how a link is removed again. */
class CredentialLinkPolicyTest {
    private val cert = "ab:".repeat(31) + "ab"
    private val own = "com.zekeysmartkeyboard.app"

    @Test fun anOrdinaryAppWithAReadableCertificateMayBeLinked() {
        assertNull(CredentialLinkPolicy.appRefusal("com.example.bank", cert, own))
        assertNull(CredentialLinkPolicy.appRefusal("com.example.bank", "AB".repeat(32), own))
    }

    @Test fun browsersZekeyItselfAndUncheckableAppsAreRefused() {
        assertEquals(Refusal.BROWSER, CredentialLinkPolicy.appRefusal("com.android.chrome", cert, own))
        assertEquals(Refusal.BROWSER, CredentialLinkPolicy.appRefusal("com.chrome.beta", cert, own))
        assertEquals(Refusal.OWN_APP, CredentialLinkPolicy.appRefusal(own, cert, own))
        assertEquals(Refusal.NO_CERTIFICATE, CredentialLinkPolicy.appRefusal("com.example.bank", null, own))
        assertEquals(Refusal.NO_CERTIFICATE, CredentialLinkPolicy.appRefusal("com.example.bank", "abcd", own))
        assertEquals(Refusal.INVALID_PACKAGE, CredentialLinkPolicy.appRefusal("not a package", cert, own))
        assertEquals(Refusal.INVALID_PACKAGE, CredentialLinkPolicy.appRefusal("nodots", cert, own))
    }

    @Test fun onlyAVerifiedHostMayBeLinked() {
        assertNull(CredentialLinkPolicy.hostRefusal("login.example.com"))
        assertEquals(Refusal.UNVERIFIED_HOST, CredentialLinkPolicy.hostRefusal(null))
        assertEquals(Refusal.UNVERIFIED_HOST, CredentialLinkPolicy.hostRefusal("not a host"))
    }

    @Test fun theShortFingerprintIsTheFirstEightHexDigits() {
        assertEquals("ABABABAB", CredentialLinkPolicy.shortFingerprint(cert))
    }

    @Test fun theNewBrowserChannelsStillNeedTheSystemOrPlayCheck() {
        for (pkg in listOf("com.chrome.beta", "org.mozilla.fenix", "com.vivaldi.browser", "com.kiwibrowser.browser")) {
            assertTrue(pkg, CredentialMatcher.isKnownBrowser(pkg))
            assertFalse("$pkg sideloaded", CredentialMatcher.isTrustedBrowser(pkg, cert, isSystemApp = false, installedByPlayStore = false))
            assertTrue("$pkg from Play", CredentialMatcher.isTrustedBrowser(pkg, cert, isSystemApp = false, installedByPlayStore = true))
        }
    }

    private fun entry(packages: List<String>, certs: List<String>) = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Bank", androidPackageNames = packages, signingCertificates = certs,
        createdAt = 1, updatedAt = 1,
    )

    @Test fun removingTheOnlyLinkedAppRemovesEveryCertificate() {
        val result = CredentialLinkPolicy.withoutApp(entry(listOf("com.a.app"), listOf("A".repeat(64), "B".repeat(64))), "com.a.app") { null }
        assertEquals(emptyList<String>(), result.androidPackageNames)
        assertEquals(emptyList<String>(), result.signingCertificates)
    }

    @Test fun removingOneAppKeepsTheCertificatesOfAppsThatStay() {
        val certs = mapOf("com.a.app" to "a".repeat(64), "com.b.app" to "B".repeat(64), "com.c.app" to "B".repeat(64))
        val payload = entry(certs.keys.toList(), listOf("A".repeat(64), "B".repeat(64)))
        val withoutA = CredentialLinkPolicy.withoutApp(payload, "com.a.app") { certs[it] }
        assertEquals(listOf("com.b.app", "com.c.app"), withoutA.androidPackageNames)
        assertEquals(listOf("B".repeat(64)), withoutA.signingCertificates)
        // B and C share a certificate (one developer): removing B keeps it for C.
        val withoutB = CredentialLinkPolicy.withoutApp(withoutA, "com.b.app") { certs[it] }
        assertEquals(listOf("com.c.app"), withoutB.androidPackageNames)
        assertEquals(listOf("B".repeat(64)), withoutB.signingCertificates)
        // An uninstalled app's certificate is unknown: it stays while another app is linked.
        val unknown = CredentialLinkPolicy.withoutApp(payload, "com.a.app") { null }
        assertEquals(payload.signingCertificates, unknown.signingCertificates)
        // A package that is not linked changes nothing.
        assertEquals(payload, CredentialLinkPolicy.withoutApp(payload, "com.z.app") { certs[it] })
    }
}
