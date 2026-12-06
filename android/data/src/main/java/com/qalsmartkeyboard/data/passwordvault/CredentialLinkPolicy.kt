package com.qalsmartkeyboard.data.passwordvault

import java.util.Locale

/**
 * Which apps and sites a login may be linked to for autofill (R2-01, P1), and how a link is taken away again. A link is
 * only ever made after the user picked the login for the requesting app and confirmed it; these rules decide whether the
 * "Remember" choice is offered at all.
 *
 * An app is identified by its package plus the SHA-256 of its signing certificate, so a sideloaded copy with the same
 * package name but another certificate never matches. A browser is never linked as an app (that would tie a login to
 * the browser instead of the website), Zekey never links to itself, and an app whose certificate cannot be read cannot be
 * linked. A site is linked by the exact https host a verified browser reported.
 */
object CredentialLinkPolicy {

    enum class Refusal {
        /** A browser package: browsers are matched by the page's verified host, never by their own package. */
        BROWSER,

        /** Zekey itself. */
        OWN_APP,

        /** The signing certificate could not be read, so the app's identity cannot be checked. */
        NO_CERTIFICATE,

        /** Not a valid package name. */
        INVALID_PACKAGE,

        /** No verified https host. */
        UNVERIFIED_HOST,
    }

    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val CERT_SHA256 = Regex("[0-9A-F]{64}")

    /** Why [packageName] signed with [certificateSha256] may not be linked, or null when it may. */
    fun appRefusal(packageName: String, certificateSha256: String?, ownPackage: String): Refusal? = when {
        !PACKAGE_NAME.matches(packageName) || packageName.length > 255 -> Refusal.INVALID_PACKAGE
        packageName == ownPackage -> Refusal.OWN_APP
        CredentialMatcher.isKnownBrowser(packageName) -> Refusal.BROWSER
        certificateSha256 == null || !CERT_SHA256.matches(normalizeCertificate(certificateSha256)) -> Refusal.NO_CERTIFICATE
        else -> null
    }

    /** Why [verifiedHost] (the https host a verified browser reported, or null) may not be linked, or null when it may. */
    fun hostRefusal(verifiedHost: String?): Refusal? =
        if (verifiedHost == null || CredentialMatcher.normalizeHost(verifiedHost) == null) Refusal.UNVERIFIED_HOST else null

    /** Upper-case hex without colons, the form the vault stores. */
    fun normalizeCertificate(value: String): String = value.replace(":", "").trim().uppercase(Locale.ROOT)

    /** The first 8 hex digits of a certificate digest, shown so the person can compare it with what they expect. */
    fun shortFingerprint(certificateSha256: String): String = normalizeCertificate(certificateSha256).take(8)

    /**
     * [payload] without the link to [packageName]. Packages and certificates are stored as two lists without pairing, so
     * the certificate of the removed app ([certificateOf] reads an installed app's certificate) is removed too unless an
     * app that stays linked uses the same one; with no linked app left, every certificate goes. A certificate that no
     * installed app explains stays while other apps are linked: it may belong to one of them.
     */
    fun withoutApp(payload: VaultEntryPayload, packageName: String, certificateOf: (String) -> String?): VaultEntryPayload {
        val remaining = payload.androidPackageNames.filter { it != packageName }
        if (remaining.size == payload.androidPackageNames.size) return payload
        val certificates = if (remaining.isEmpty()) emptyList() else {
            val removed = certificateOf(packageName)?.let(::normalizeCertificate)
            val kept = remaining.mapNotNull { certificateOf(it)?.let(::normalizeCertificate) }.toSet()
            payload.signingCertificates.filter { c ->
                val n = normalizeCertificate(c)
                removed == null || n != removed || n in kept
            }
        }
        return payload.copy(androidPackageNames = remaining, signingCertificates = certificates)
    }
}
