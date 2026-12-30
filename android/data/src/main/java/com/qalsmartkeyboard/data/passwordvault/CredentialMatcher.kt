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
     * Browsers whose reported web domain may be trusted, with the SHA-256 digests of their release signing certificates.
     * Any other app can call `ViewStructure.setWebDomain()` (or show a page in an embedded web view) and claim to be any
     * website, so a web domain from any other package is ignored.
     *
     * The digests are Google's own list of privileged browsers for Credential Manager
     * (https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json, release builds, checked 2026-12-30). An empty set:
     * the browser is not on that list, so it counts only as a preinstalled app or when installed by Google Play.
     */
    val TRUSTED_BROWSERS: Map<String, Set<String>> = mapOf(
        "com.android.chrome" to setOf("F0FD6C5B410F25CB25C3B53346C8972FAE30F8EE7411DF910480AD6B2D60DB83"),
        "org.mozilla.firefox" to setOf("A78B62A5165B4494B2FEAD9E76A280D22D937FEE6251AECE599446B2EA319B04"),
        "com.microsoft.emmx" to setOf("01E1999710A82C2749B4D50C445DC85D670B6136089D0A766A73827C82A1EAC9"),
        "com.brave.browser" to setOf("9C2DB70513515FDBFBBC585B3EDF3D7123D4DC67C94FFD306361C1D79BBF18AC"),
        "com.opera.browser" to setOf("5D6AFBF87F652AF04647ADA0DF634CF22370900B164B09D50BD23AA2CB5285B8"),
        "com.sec.android.app.sbrowser" to setOf("34DF0E7A9F1CF1892E45C056B4973CD81CCF148A4050D11AEA4AC5A65F900A42"),
        "com.duckduckgo.mobile.android" to setOf("BB7BB31C573C46A1DA7FC5C528A6ACF432108456FEEC50810C7F33694EB3D2D4"),
        // Pre-release channels and further browsers (R2-02).
        "com.chrome.beta" to setOf("DA633D34B69E63AE2103B49D53CE052FC5F7F3C53AAB94FDC2A208BDFD14249C", "3D7A1223019AA39D9EA0E3436AB7C0896BFB4FB679F4DE5FE7C23F326C8F994A"),
        "com.chrome.dev" to setOf("9044EE5FEE4BBC5E21DD44665431C4EB1F1F71A32716A0BC927BCBB39233CABF", "3D7A1223019AA39D9EA0E3436AB7C0896BFB4FB679F4DE5FE7C23F326C8F994A"),
        "com.chrome.canary" to setOf("2019DFA1FB23EFBF70C5BCD1443C5BEAB04F3F2FF4366E9AC1E3457639A24CFC"),
        "org.mozilla.firefox_beta" to setOf("A78B62A5165B4494B2FEAD9E76A280D22D937FEE6251AECE599446B2EA319B04"),
        "org.mozilla.fenix" to setOf("5004779088E7F988D5BC5CC5F8798FEBF4F8CD084A1B2A46EFD4C8EE4AEAF211"),
        "org.mozilla.focus" to setOf("6203A473BE36D64EE37F87FA500EDBC79EAB930610AB9B9FA4CA7D5C1F1B4FFC"),
        "com.vivaldi.browser" to setOf("E8A78544655BA8C09817F732768F5689B1662EC4B2BC5A0BC0EC138D33CA3D1E"),
        "com.sec.android.app.sbrowser.beta" to setOf("34DF0E7A9F1CF1892E45C056B4973CD81CCF148A4050D11AEA4AC5A65F900A42"),
        // Not on Google's list: no pin.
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
