package com.qalsmartkeyboard.data.passwordvault

import java.net.IDN
import java.net.URI
import java.util.Locale

/** Safe credential matching: registrable-domain-aware host rules and no substring matching. */
object CredentialMatcher {

    /** Normalised ASCII lower-case host, or null for unsafe/unsupported input. */
    fun normalizeHost(input: String): String? {
        var value = input.trim().lowercase(Locale.ROOT)
        if (value.isEmpty() || value.length > 500) return null
        if ("://" in value) {
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            if (uri.scheme?.lowercase() != "https" || uri.host == null || uri.userInfo != null) return null
            value = uri.host.lowercase(Locale.ROOT)
        }
        value = value.substringBefore('/').substringBefore(':').trimEnd('.')
        if (value.isEmpty() || value.length > 253 || value.contains("*") || value.contains("..")) return null
        value = runCatching { IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT) }.getOrNull() ?: return null
        val labels = value.split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() || it.length > 63 || !it.matches(Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?")) }) return null
        return value
    }

    /** True only when host equals an approved domain or is its proper subdomain. */
    fun hostMatches(host: String, approvedDomains: Collection<String>): Boolean {
        val normalized = normalizeHost(host) ?: return false
        return approvedDomains.mapNotNull(::normalizeHost).any { domain ->
            normalized == domain || normalized.endsWith(".$domain")
        }
    }

    /**
     * Matches an Android web-domain request against the registrable part of a stored website. Subdomains of the stored
     * registrable domain match, but sibling registered suffixes and deceptive suffix strings do not.
     */
    fun webDomainMatches(requestedHost: String, storedHostOrUrl: String): Boolean =
        hostMatches(storedHostOrUrl, listOf(requestedHost)) || hostMatches(requestedHost, listOf(storedHostOrUrl))

    /**
     * Android app matching is conservative: a package name alone is never enough. The caller must supply the requesting
     * package's signing-certificate digest and the entry/catalogue must carry a verified fingerprint for that package.
     */
    fun androidAppMatches(packageName: String, signingCertificateSha256: String?, approvedPackages: Collection<String>, verifiedCertificates: Collection<String>): Boolean {
        if (packageName !in approvedPackages || signingCertificateSha256 == null) return false
        val cert = signingCertificateSha256.replace(":", "").uppercase(Locale.ROOT)
        return verifiedCertificates.map { it.replace(":", "").uppercase(Locale.ROOT) }.contains(cert)
    }

    /** Canonicalises a user-entered custom website URL; HTTPS only, no credentials, javascript/data/file or fragments. */
    fun normalizeHttpsUrl(input: String): String? {
        val uri = runCatching { URI(input.trim()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) != "https" || uri.host == null || uri.userInfo != null || uri.fragment != null) return null
        val host = normalizeHost(uri.host) ?: return null
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        return "https://$host$port$path$query"
    }
}
