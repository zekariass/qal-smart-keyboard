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
}
