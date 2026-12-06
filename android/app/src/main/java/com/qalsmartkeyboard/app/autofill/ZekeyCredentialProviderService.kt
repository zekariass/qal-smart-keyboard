package com.qalsmartkeyboard.app.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.Signature
import android.os.Build
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Android Credential Manager provider for passwords (API 34+), built on the androidx.credentials provider API.
 *
 * Locked vault: one authentication action; [AutofillUnlockActivity] unlocks and returns the matching entries as the
 * BeginGetCredentialResponse. Unlocked vault: one [PasswordCredentialEntry] per login that matches the caller (an
 * ordinary app by package + signing certificate; a verified browser by its https origin). Selecting an entry opens
 * [AutofillUnlockActivity], which re-checks the caller and returns the PasswordCredential. Nothing is listed for
 * callers that cannot be verified, and no password leaves the vault before the user picks an entry.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class ZekeyCredentialProviderService : CredentialProviderService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        if (request.beginGetCredentialOptions.none { it is BeginGetPasswordOption }) {
            callback.onResult(BeginGetCredentialResponse())
            return
        }
        val repository = PasswordVaultRepositoryProvider.get(this)
        val unlocked = repository.isUnlocked()
        val job = scope.launch {
            val origin = request.callingAppInfo?.let { CredentialRequests.originOf(this@ZekeyCredentialProviderService, it) }
            val response = when {
                origin == null || !origin.canMatch -> BeginGetCredentialResponse()
                !unlocked -> CredentialRequests.unlockAction(this@ZekeyCredentialProviderService)
                else -> {
                    val entries = runCatching { repository.entries() }.getOrDefault(emptyList())
                    ensureActive()
                    CredentialRequests.entries(this@ZekeyCredentialProviderService, request, origin, entries)
                }
            }
            ensureActive()
            callback.onResult(response)
        }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        // Credential Manager save is not supported: writes go through the explicit vault UI where the destination and
        // custom/catalogue website association are shown. An empty response makes the OS offer other providers.
        callback.onResult(BeginCreateCredentialResponse())
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) {
        callback.onResult(null)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** Shared by the provider service and [AutofillUnlockActivity]. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal object CredentialRequests {

    const val EXTRA_MODE = "com.qalsmartkeyboard.app.autofill.MODE"
    const val EXTRA_ENTRY_ID = "com.qalsmartkeyboard.app.autofill.ENTRY_ID"
    const val MODE_CREDENTIAL_UNLOCK = "credential-unlock"
    const val MODE_CREDENTIAL_SELECT = "credential-select"

    private const val UNLOCK_REQUEST_CODE = 2
    private const val ENTRY_REQUEST_CODE_BASE = 1000

    /**
     * The verified caller, or null. A call carrying a web origin is honoured only from a verified browser (see
     * [RequesterVerifier.isTrustedBrowser]) and only for an https origin; any other privileged caller gets nothing.
     */
    fun originOf(context: Context, info: CallingAppInfo): RequestOrigin? {
        val pkg = info.packageName
        if (info.isOriginPopulated()) {
            if (!RequesterVerifier.isTrustedBrowser(context, pkg)) return null
            val origin = runCatching { info.getOrigin(allowlistFor(pkg, info)) }.getOrNull()
            val host = CredentialMatcher.trustedOriginHost(origin) ?: return null
            return RequestOrigin(pkg, null, isBrowser = true, verifiedWebHost = host)
        }
        val browser = CredentialMatcher.isKnownBrowser(pkg)
        val cert = info.signingInfo.apkContentsSigners.firstOrNull()?.let(RequesterVerifier::sha256Hex)
        return RequestOrigin(pkg, if (browser) null else cert, isBrowser = browser, verifiedWebHost = null)
    }

    /** The privileged-caller allow-list the androidx API wants, built for a browser we verified ourselves. */
    private fun allowlistFor(pkg: String, info: CallingAppInfo): String {
        val signers: List<Signature> = info.signingInfoCompat.signingCertificateHistory + info.signingInfoCompat.apkContentsSigners
        val signatures = JSONArray()
        signers.map { s -> RequesterVerifier.sha256Hex(s).chunked(2).joinToString(":") }.distinct().forEach { fp ->
            signatures.put(JSONObject().put("build", "release").put("cert_fingerprint_sha256", fp))
        }
        val app = JSONObject().put("type", "android")
            .put("info", JSONObject().put("package_name", pkg).put("signatures", signatures))
        return JSONObject().put("apps", JSONArray().put(app)).toString()
    }

    fun unlockAction(context: Context): BeginGetCredentialResponse {
        val intent = Intent(context, AutofillUnlockActivity::class.java).putExtra(EXTRA_MODE, MODE_CREDENTIAL_UNLOCK)
        val pending = PendingIntent.getActivity(context, UNLOCK_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        return BeginGetCredentialResponse.Builder()
            .addAuthenticationAction(AuthenticationAction(context.getString(R.string.pm_unlock_zekey), pending))
            .build()
    }

    fun entries(
        context: Context,
        request: BeginGetCredentialRequest,
        origin: RequestOrigin,
        entries: List<PasswordVaultRepository.EntryView>,
    ): BeginGetCredentialResponse {
        val builder = BeginGetCredentialResponse.Builder()
        val matches = entries.filter { origin.matches(it.payload) && it.payload.password.isNotEmpty() && loginOf(it).isNotBlank() }
        var code = ENTRY_REQUEST_CODE_BASE
        for (option in request.beginGetCredentialOptions.filterIsInstance<BeginGetPasswordOption>()) {
            for (entry in matches) {
                val login = loginOf(entry)
                if (option.allowedUserIds.isNotEmpty() && login !in option.allowedUserIds) continue
                val intent = Intent(context, AutofillUnlockActivity::class.java)
                    .putExtra(EXTRA_MODE, MODE_CREDENTIAL_SELECT)
                    .putExtra(EXTRA_ENTRY_ID, entry.id.toString())
                val pending = PendingIntent.getActivity(context, code++, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                builder.addCredentialEntry(
                    PasswordCredentialEntry.Builder(context, login, pending, option)
                        .setDisplayName(entry.payload.websiteName.ifBlank { null })
                        .build(),
                )
            }
        }
        return builder.build()
    }

    fun loginOf(entry: PasswordVaultRepository.EntryView): String = entry.payload.username.ifBlank { entry.payload.email }
}
