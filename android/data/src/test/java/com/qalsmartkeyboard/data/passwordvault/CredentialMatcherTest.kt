package com.qalsmartkeyboard.data.passwordvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialMatcherTest {
    @Test
    fun exactAndSubdomainHostsMatch() {
        val domains = listOf("example.com", "accounts.example.com")
        assertTrue(CredentialMatcher.hostMatches("example.com", domains))
        assertTrue(CredentialMatcher.hostMatches("login.accounts.example.com", domains))
        assertTrue(CredentialMatcher.hostMatches("https://www.example.com/login", listOf("example.com")))
    }

    @Test
    fun deceptiveSuffixesDoNotMatch() {
        val domains = listOf("example.com")
        assertFalse(CredentialMatcher.hostMatches("example.com.evil.test", domains))
        assertFalse(CredentialMatcher.hostMatches("evil-example.com", domains))
        assertFalse(CredentialMatcher.hostMatches("notexample.com", domains))
        assertFalse(CredentialMatcher.hostMatches("example.com@evil.test", domains))
    }

    @Test
    fun unsafeUrlsAndSchemesRejected() {
        assertNull(CredentialMatcher.normalizeHttpsUrl("javascript:alert(1)"))
        assertNull(CredentialMatcher.normalizeHttpsUrl("data:text/html,x"))
        assertNull(CredentialMatcher.normalizeHttpsUrl("file:///etc/passwd"))
        assertNull(CredentialMatcher.normalizeHttpsUrl("http://example.com"))
        assertNull(CredentialMatcher.normalizeHttpsUrl("https://user@example.com"))
        assertNull(CredentialMatcher.normalizeHttpsUrl("https://EXAMPLE.com/login#fragment"))
        assertEquals("https://example.com/login", CredentialMatcher.normalizeHttpsUrl("https://EXAMPLE.com/login"))
    }

    @Test
    fun packageNameAloneDoesNotMatchAndroidApp() {
        assertFalse(CredentialMatcher.androidAppMatches("com.example", null, listOf("com.example"), emptyList()))
        assertFalse(CredentialMatcher.androidAppMatches("com.example", "aa".repeat(32), listOf("com.example"), emptyList()))
        assertTrue(CredentialMatcher.androidAppMatches("com.example", "aa".repeat(32), listOf("com.example"), listOf("AA".repeat(32))))
    }

    // A1-04: a web domain is only trusted from a verified browser on an https page.

    private val chromeCert = "F0:FD:6C:5B:41:0F:25:CB:25:C3:B5:33:46:C8:97:2F:AE:30:F8:EE:74:11:DF:91:04:80:AD:6B:2D:60:DB:83"

    private fun googleLogin(
        requester: String,
        cert: String?,
        webHost: String?,
        packages: List<String> = emptyList(),
        certs: List<String> = emptyList(),
    ) = CredentialMatcher.loginMatches(
        requester, cert, CredentialMatcher.isKnownBrowser(requester), webHost,
        "https://accounts.google.com", listOf("google.com", "accounts.google.com"), packages, certs,
    )

    @Test
    fun webDomainFromAnArbitraryAppIsIgnored() {
        // A non-browser app claims accounts.google.com via setWebDomain(): even a "verified" host must not match it.
        val host = CredentialMatcher.trustedWebHost("accounts.google.com", "https", fromTrustedBrowser = false)
        assertNull(host)
        assertFalse(googleLogin("com.evil.vpn", "BB".repeat(32), host))
        assertFalse(googleLogin("com.evil.vpn", "BB".repeat(32), "accounts.google.com"))
    }

    @Test
    fun trustedBrowserOnHttpsMatchesByWebDomain() {
        val host = CredentialMatcher.trustedWebHost("Accounts.Google.com", "https", fromTrustedBrowser = true)
        assertEquals("accounts.google.com", host)
        assertTrue(googleLogin("com.android.chrome", null, host))
        assertFalse(googleLogin("com.android.chrome", null, CredentialMatcher.trustedWebHost("google.com.evil.test", "https", true)))
    }

    @Test
    fun plainHttpOrUnknownSchemeNeverMatches() {
        assertNull(CredentialMatcher.trustedWebHost("accounts.google.com", "http", fromTrustedBrowser = true))
        assertNull(CredentialMatcher.trustedWebHost("accounts.google.com", null, fromTrustedBrowser = true))
        assertFalse(googleLogin("com.android.chrome", null, null))
    }

    @Test
    fun browserIsNeverMatchedByItsOwnPackage() {
        assertFalse(googleLogin("com.android.chrome", chromeCert, null, listOf("com.android.chrome"), listOf(chromeCert)))
    }

    @Test
    fun ordinaryAppMatchesOnlyByPackageAndCertificate() {
        assertTrue(googleLogin("com.google.android.gm", "CC".repeat(32), null, listOf("com.google.android.gm"), listOf("CC".repeat(32))))
        assertFalse(googleLogin("com.google.android.gm", "DD".repeat(32), null, listOf("com.google.android.gm"), listOf("CC".repeat(32))))
    }

    @Test
    fun browserTrustNeedsPinnedCertificateOrPlatformVouching() {
        assertTrue(CredentialMatcher.isTrustedBrowser("com.android.chrome", chromeCert, isSystemApp = false, installedByPlayStore = false))
        // A sideloaded impostor reusing Chrome's package name.
        assertFalse(CredentialMatcher.isTrustedBrowser("com.android.chrome", "EE".repeat(32), isSystemApp = false, installedByPlayStore = false))
        assertTrue(CredentialMatcher.isTrustedBrowser("com.brave.browser", "EE".repeat(32), isSystemApp = false, installedByPlayStore = true))
        assertTrue(CredentialMatcher.isTrustedBrowser("com.sec.android.app.sbrowser", null, isSystemApp = true, installedByPlayStore = false))
        assertFalse(CredentialMatcher.isTrustedBrowser("com.brave.browser", null, isSystemApp = false, installedByPlayStore = false))
        // Pinned from Google's privileged-browser list: a genuine Edge counts even when sideloaded, a lookalike does not.
        val edgeCert = "01:E1:99:97:10:A8:2C:27:49:B4:D5:0C:44:5D:C8:5D:67:0B:61:36:08:9D:0A:76:6A:73:82:7C:82:A1:EA:C9"
        assertTrue(CredentialMatcher.isTrustedBrowser("com.microsoft.emmx", edgeCert, isSystemApp = false, installedByPlayStore = false))
        assertFalse(CredentialMatcher.isTrustedBrowser("com.microsoft.emmx", "EE".repeat(32), isSystemApp = false, installedByPlayStore = false))
        assertTrue(CredentialMatcher.TRUSTED_BROWSERS.values.flatten().all { it.matches(Regex("[0-9A-F]{64}")) })
        // Not a known browser at all, however it was installed.
        assertFalse(CredentialMatcher.isTrustedBrowser("com.evil.browser", chromeCert, isSystemApp = true, installedByPlayStore = true))
    }

    @Test
    fun credentialManagerOriginMustBeHttps() {
        assertEquals("example.com", CredentialMatcher.trustedOriginHost("https://example.com"))
        assertEquals("login.example.com", CredentialMatcher.trustedOriginHost("https://login.example.com/"))
        assertNull(CredentialMatcher.trustedOriginHost("http://example.com"))
        assertNull(CredentialMatcher.trustedOriginHost("android:apk-key-hash:abc"))
        assertNull(CredentialMatcher.trustedOriginHost(null))
    }
}
