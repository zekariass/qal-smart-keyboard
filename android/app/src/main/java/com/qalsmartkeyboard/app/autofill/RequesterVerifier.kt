package com.qalsmartkeyboard.app.autofill

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.qalsmartkeyboard.app.passwordmanager.LinkTarget
import com.qalsmartkeyboard.data.passwordvault.CredentialLinkPolicy
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.security.MessageDigest

/**
 * Who is asking for a credential. [verifiedWebHost] is set only for an https page reported by a verified browser;
 * [certificateSha256] is the requesting app's signing certificate, used for package matching of ordinary apps.
 */
internal data class RequestOrigin(
    val packageName: String,
    val certificateSha256: String?,
    val isBrowser: Boolean,
    val verifiedWebHost: String?,
) {
    /** False when nothing in the vault could ever match: a browser page that is not https or not verified. */
    val canMatch: Boolean get() = !isBrowser || verifiedWebHost != null

    /**
     * Whether the person may pick any login for this requester ("Search Zekey", P1) and link it: an app whose signing
     * certificate was read, or an https page reported by a verified browser. Never Zekey itself.
     */
    fun searchable(ownPackage: String): Boolean =
        packageName != ownPackage && if (isBrowser) verifiedWebHost != null else certificateSha256 != null

    /** What a confirmed pick links the login to: the verified host in a browser, else the app with its certificate. */
    fun linkTarget(ownPackage: String): LinkTarget? = when {
        isBrowser -> verifiedWebHost?.takeIf { CredentialLinkPolicy.hostRefusal(it) == null }
            ?.let { LinkTarget.Host(it) }
        CredentialLinkPolicy.appRefusal(packageName, certificateSha256, ownPackage) == null ->
            LinkTarget.App(packageName, certificateSha256!!)
        else -> null
    }

    fun matches(payload: VaultEntryPayload): Boolean =
        payload.kind == VaultEntryPayload.Kind.LOGIN &&
            CredentialMatcher.loginMatches(
                packageName, certificateSha256, isBrowser, verifiedWebHost,
                payload.websiteUrl, payload.domains, payload.androidPackageNames, payload.signingCertificates,
            )
}

/** Package-manager facts used to decide whether a requesting package is the genuine app it claims to be. */
internal object RequesterVerifier {

    private const val PLAY_STORE = "com.android.vending"

    fun originForAutofill(context: Context, packageName: String, webDomain: String?, webScheme: String?): RequestOrigin {
        val browser = CredentialMatcher.isKnownBrowser(packageName)
        val trusted = browser && isTrustedBrowser(context, packageName)
        return RequestOrigin(
            packageName = packageName,
            certificateSha256 = if (browser) null else signingCertificateSha256(context.packageManager, packageName),
            isBrowser = browser,
            verifiedWebHost = CredentialMatcher.trustedWebHost(webDomain, webScheme, trusted),
        )
    }

    fun isTrustedBrowser(context: Context, packageName: String): Boolean {
        if (!CredentialMatcher.isKnownBrowser(packageName)) return false
        val pm = context.packageManager
        val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull() ?: return false
        val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        return CredentialMatcher.isTrustedBrowser(
            packageName, signingCertificateSha256(pm, packageName), system, installerOf(pm, packageName) == PLAY_STORE,
        )
    }

    fun signingCertificateSha256(pm: PackageManager, packageName: String): String? = runCatching {
        val cert: Signature? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            pm.getPackageInfo(packageName, flags).signingInfo?.apkContentsSigners?.firstOrNull()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            @Suppress("DEPRECATION", "PackageManagerGetSignatures")
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        }
        cert?.let(::sha256Hex)
    }.getOrNull()

    fun sha256Hex(signature: Signature): String =
        MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02X".format(it) }

    /** True when Google Play installed [packageName] (shown before linking a login to it; "not from Play" is a warning). */
    fun installedFromPlayStore(pm: PackageManager, packageName: String): Boolean = installerOf(pm, packageName) == PLAY_STORE

    private fun installerOf(pm: PackageManager, packageName: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(packageName)
        }
    }.getOrNull()

    fun label(context: Context, origin: RequestOrigin): String = origin.verifiedWebHost ?: runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(origin.packageName, 0)).toString()
    }.getOrDefault(origin.packageName)
}
