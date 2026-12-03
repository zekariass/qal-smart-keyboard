package com.qalsmartkeyboard.app.autofill

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.content.pm.PackageManager
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import kotlinx.coroutines.runBlocking

/**
 * Android Autofill Framework integration (API 26+). It never uses the keyboard input pipeline. Datasets are only
 * offered after exact/safe host matching or verified package+certificate matching, and the user must tap a dataset.
 */
@RequiresApi(Build.VERSION_CODES.O)
class ZekeyAutofillService : AutofillService() {

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        val parsed = ParsedForm()
        collect(structure.getWindowNodeAt(0).rootViewNode, parsed)
        if (parsed.passwordIds.isEmpty()) return callback.onSuccess(null)

        val repository = repository()
        if (!repository.isUnlocked()) {
            val intent = Intent(this, AutofillUnlockActivity::class.java)
            val sender = PendingIntent.getActivity(this, 1, intent,
                PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE).intentSender
            val presentation = presentation("Unlock Zekey Password Manager", "Authentication is required before filling")
            val response = FillResponse.Builder()
                .setAuthentication(parsed.passwordIds.toTypedArray(), sender, presentation)
                .build()
            callback.onSuccess(response)
            return
        }

        val host = parsed.webDomain?.let(CredentialMatcher::normalizeHost)
        val packageName = structure.activityComponent.packageName
        val cert = signingCertificateSha256(packageName)
        val matches = runBlocking {
            runCatching { repository.entries() }.getOrDefault(emptyList()).filter { entry ->
                val p = entry.payload
                if (p.kind != VaultEntryPayload.Kind.LOGIN) return@filter false
                val webMatch = host != null && hostFromUrl(p.websiteUrl).plus(p.domains).any { stored ->
                    CredentialMatcher.hostMatches(host, listOf(stored))
                }
                val isBrowser = packageName in BROWSER_PACKAGES
                val appMatch = !isBrowser && CredentialMatcher.androidAppMatches(packageName, cert, p.androidPackageNames, p.signingCertificates)
                webMatch || appMatch
            }
        }
        if (matches.isEmpty()) return callback.onSuccess(null)
        val builder = FillResponse.Builder()
        for (entry in matches) {
            val dataset = Dataset.Builder(presentation(entry.payload.websiteName, entry.payload.username))
            parsed.usernameIds.forEach { dataset.setValue(it, AutofillValue.forText(entry.payload.username.ifBlank { entry.payload.email })) }
            parsed.passwordIds.forEach { dataset.setValue(it, AutofillValue.forText(entry.payload.password)) }
            builder.addDataset(dataset.build())
        }
        callback.onSuccess(builder.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // Saving through the framework needs a dedicated confirmation flow; the vault UI already provides explicit save.
        callback.onSuccess()
    }

    private companion object {
        // Browser packages are identified by webDomain; treating them as ordinary package matches would incorrectly
        // couple a browser login to the browser binary rather than the destination website.
        val BROWSER_PACKAGES = setOf(
            "com.android.chrome", "org.mozilla.firefox", "com.microsoft.emmx", "com.brave.browser",
            "com.opera.browser", "com.sec.android.app.sbrowser", "com.duckduckgo.mobile.android",
        )
    }

    private data class ParsedForm(
        val usernameIds: MutableList<AutofillId> = mutableListOf(),
        val passwordIds: MutableList<AutofillId> = mutableListOf(),
        var webDomain: String? = null,
    )

    private fun collect(node: android.app.assist.AssistStructure.ViewNode, out: ParsedForm) {
        val hints = node.autofillHints?.map { it.lowercase() }.orEmpty()
        val id = node.autofillId
        if (id != null) {
            if (hints.any { it.contains("password") } || node.inputType and 0x80 != 0 || node.inputType and 0x10 != 0) out.passwordIds += id
            if (hints.any { it.contains("username") || it.contains("email") }) out.usernameIds += id
        }
        if (out.webDomain == null && !node.webDomain.isNullOrBlank()) out.webDomain = node.webDomain
        for (i in 0 until node.childCount) collect(node.getChildAt(i), out)
    }

    private fun hostFromUrl(url: String): List<String> =
        listOfNotNull(CredentialMatcher.normalizeHost(url))

    private fun presentation(title: String, subtitle: String): RemoteViews = RemoteViews(packageName, R.layout.autofill_dataset).apply {
        setTextViewText(R.id.autofill_title, title)
        setTextViewText(R.id.autofill_subtitle, subtitle)
    }

    private fun repository(): PasswordVaultRepository =
        com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider.get(this)

    private fun signingCertificateSha256(packageName: String): String? = runCatching {
        val cert: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val flags = android.content.pm.PackageManager.PackageInfoFlags.of(android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            packageManager.getPackageInfo(packageName, flags).signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()?.toByteArray()
        }
        cert ?: return null
        java.security.MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    private fun signingCertificateSha256(signingInfo: android.content.pm.SigningInfo?): String? =
        signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()?.let {
            java.security.MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { x -> "%02X".format(x) }
        }
}
