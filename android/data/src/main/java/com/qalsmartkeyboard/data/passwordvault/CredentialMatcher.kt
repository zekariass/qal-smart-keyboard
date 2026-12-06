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
        val cert = normalizeFingerprint(signingCertificateSha256)
        return verifiedCertificates.map(::normalizeFingerprint).contains(cert)
    }

    /**
     * Browsers whose reported web domain may be trusted, with the SHA-256 digests of their release signing certificates
     * where they are pinned here. Any other app can call `ViewStructure.setWebDomain()` (or show a page in an embedded
     * web view) and claim to be any website, so a web domain from any other package is ignored.
     */
    val TRUSTED_BROWSERS: Map<String, Set<String>> = mapOf(
        "com.android.chrome" to setOf("F0FD6C5B410F25CB25C3B53346C8972FAE30F8EE7411DF910480AD6B2D60DB83"),
        "org.mozilla.firefox" to setOf("A78B62A5165B4494B2FEAD9E76A280D22D937FEE6251AECE599446B2EA319B04"),
        "com.microsoft.emmx" to emptySet(),
        "com.brave.browser" to emptySet(),
        "com.opera.browser" to emptySet(),
        "com.sec.android.app.sbrowser" to emptySet(),
        "com.duckduckgo.mobile.android" to emptySet(),
        // Pre-release channels and further browsers (R2-02). Not pinned: like the unpinned browsers above they count
        // only as a preinstalled app or when installed by Google Play.
        "com.chrome.beta" to emptySet(),
        "com.chrome.dev" to emptySet(),
        "com.chrome.canary" to emptySet(),
        "org.mozilla.firefox_beta" to emptySet(),
        "org.mozilla.fenix" to emptySet(),
        "org.mozilla.focus" to emptySet(),
        "com.vivaldi.browser" to emptySet(),
        "com.sec.android.app.sbrowser.beta" to emptySet(),
        "com.kiwibrowser.browser" to emptySet(),
        "com.opera.gx" to emptySet(),
    )

    fun isKnownBrowser(packageName: String): Boolean = packageName in TRUSTED_BROWSERS

    /**
     * A known browser package counts as genuine when its signing certificate matches a pinned digest, or when Android
     * vouches for the package name: a preinstalled (system) app, or one installed by Google Play, which enforces unique
     * package names. A sideloaded app that merely reuses a browser's package name passes none of these checks.
     */
    fun isTrustedBrowser(packageName: String, signingCertificateSha256: String?, isSystemApp: Boolean, installedByPlayStore: Boolean): Boolean {
        val pins = TRUSTED_BROWSERS[packageName] ?: return false
        if (signingCertificateSha256 != null && normalizeFingerprint(signingCertificateSha256) in pins) return true
        return isSystemApp || installedByPlayStore
    }

    /** The host a browser fill request may be matched by: only an https page reported by a trusted browser counts. */
    fun trustedWebHost(webDomain: String?, webScheme: String?, fromTrustedBrowser: Boolean): String? {
        if (!fromTrustedBrowser || webDomain.isNullOrBlank()) return null
        if (webScheme?.lowercase(Locale.ROOT) != "https") return null
        return normalizeHost(webDomain)
    }

    /** Host of a Credential Manager origin such as `https://example.com`; null unless it is an https origin. */
    fun trustedOriginHost(origin: String?): String? {
        val value = origin?.trim()?.takeIf { it.lowercase(Locale.ROOT).startsWith("https://") } ?: return null
        return normalizeHost(value)
    }

    /**
     * Whether a stored login may be offered to a requester. A browser is matched only by a verified web host (see
     * [trustedWebHost]), never by its own package, which would tie a login to the browser instead of the website. Any
     * other app is matched only by its own package name plus a verified signing certificate; a web domain it reports
     * is never used.
     */
    fun loginMatches(
        requesterPackage: String,
        requesterCertificateSha256: String?,
        requesterIsBrowser: Boolean,
        verifiedWebHost: String?,
        websiteUrl: String,
        domains: Collection<String>,
        approvedPackages: Collection<String>,
        verifiedCertificates: Collection<String>,
    ): Boolean {
        if (requesterIsBrowser) {
            val host = verifiedWebHost ?: return false
            return hostMatches(host, listOfNotNull(normalizeHost(websiteUrl)) + domains)
        }
        return androidAppMatches(requesterPackage, requesterCertificateSha256, approvedPackages, verifiedCertificates)
    }

    private fun normalizeFingerprint(value: String): String = value.replace(":", "").uppercase(Locale.ROOT)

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
