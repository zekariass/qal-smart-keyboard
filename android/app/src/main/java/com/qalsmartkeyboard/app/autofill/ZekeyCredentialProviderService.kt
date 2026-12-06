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
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.Action
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreatePasswordCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android Credential Manager provider for passwords (API 34+), built on the androidx.credentials provider API.
 *
 * Locked vault: one authentication action; [AutofillUnlockActivity] unlocks and returns the matching entries as the
 * BeginGetCredentialResponse. Unlocked vault: one [PasswordCredentialEntry] per login that matches the caller (an
 * ordinary app by package + signing certificate; a verified browser by its https origin). Selecting an entry opens
 * [AutofillUnlockActivity], which re-checks the caller and returns the PasswordCredential. A "Search Zekey" action lets
 * the person pick any login for an acceptable caller and link it (P1). A password create request (`createCredential`)
 * gets one "save in Zekey" entry for an acceptable caller; it opens [AutofillSaveActivity], the same confirmation as the
 * autofill save (P3). Passkeys are out of scope: a passkey create request gets no entry, so the system offers its other
 * providers. Nothing is listed for callers that cannot be
 * verified, and no password leaves the vault before the user picks an entry. A failure answers with an error instead
 * of crashing the process the keyboard shares (R2-09).
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class ZekeyCredentialProviderService : CredentialProviderService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + SilentExceptionHandler)

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        val answer = OnceResponder<Result<BeginGetCredentialResponse>> { r ->
            r.fold({ callback.onResult(it) }, { callback.onError(GetCredentialUnknownException()) })
        }
        try {
            if (request.beginGetCredentialOptions.none { it is BeginGetPasswordOption }) {
                answer.send(Result.success(BeginGetCredentialResponse()))
                return
            }
            val repository = PasswordVaultRepositoryProvider.get(this)
            val context = this
            val job = scope.launch {
                val result = try {
                    val origin = request.callingAppInfo?.let { CredentialRequests.originOf(context, it) }
                    Result.success(
                        when {
                            origin == null || !origin.canMatch -> BeginGetCredentialResponse()
                            // Signed out with no vault on this phone: no unlock action that could only fail (R2-06, D13).
                            !repository.canServeAutofill() -> BeginGetCredentialResponse()
                            !repository.isUnlocked() -> CredentialRequests.unlockAction(context, origin)
                            else -> {
                                val entries = runCatching { repository.entries() }.getOrDefault(emptyList())
                                ensureActive()
                                CredentialRequests.entries(context, request, origin, entries)
                            }
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                ensureActive()
                answer.send(result)
            }
            cancellationSignal.setOnCancelListener { job.cancel() }
        } catch (e: Exception) {
            answer.send(Result.failure(e))
        }
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        val answer = OnceResponder<Result<BeginCreateCredentialResponse>> { r ->
            r.fold({ callback.onResult(it) }, { callback.onError(CreateCredentialUnknownException()) })
        }
        try {
            // Passwords only (D14). A passkey request, or any other type, gets no entry: an empty response is how a provider
            // declines cleanly, and the system then offers its other providers.
            if (request !is BeginCreatePasswordCredentialRequest) {
                answer.send(Result.success(BeginCreateCredentialResponse()))
                return
            }
            val repository = PasswordVaultRepositoryProvider.get(this)
            val context = this
            val job = scope.launch {
                val result = try {
                    val origin = request.callingAppInfo?.let { CredentialRequests.originOf(context, it) }
                    // The caller must be one Zekey may save for (a verified app, an https page of a verified browser, never
                    // Zekey itself), and there must be a vault, or one to adopt, to save into (D13).
                    val entry = origin?.let { CredentialRequests.createEntry(context, it) }
                    Result.success(
                        if (entry == null || !repository.canServeAutofill()) BeginCreateCredentialResponse()
                        else BeginCreateCredentialResponse.Builder().addCreateEntry(entry).build(),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                ensureActive()
                answer.send(result)
            }
            cancellationSignal.setOnCancelListener { job.cancel() }
        } catch (e: Exception) {
            answer.send(Result.failure(e))
        }
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) {
        OnceResponder<Unit> { callback.onResult(null) }.send(Unit)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** Shared by the provider service, [AutofillUnlockActivity] and [VaultSearchActivity]. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal object CredentialRequests {

    const val EXTRA_MODE = "com.qalsmartkeyboard.app.autofill.MODE"
    const val EXTRA_ENTRY_ID = "com.qalsmartkeyboard.app.autofill.ENTRY_ID"
    const val MODE_CREDENTIAL_UNLOCK = "credential-unlock"
    const val MODE_CREDENTIAL_SELECT = "credential-select"
    const val MODE_CREDENTIAL_SEARCH = "credential-search"

    /** The action of the intent behind the "save to Zekey" create entry ([AutofillSaveActivity]). */
    const val ACTION_CREATE = "com.qalsmartkeyboard.app.autofill.CREATE_CREDENTIAL"

    private const val UNLOCK_REQUEST_CODE = 2
    private const val SEARCH_REQUEST_CODE = 3

    /**
     * Entry intents carry the entry id; a fixed code per position would let a second request's FLAG_UPDATE_CURRENT
     * rewrite the first request's entries (the R2-13 pattern), so every entry intent gets its own code.
     */
    private val entryCodes = AtomicInteger(0)
    private const val ENTRY_REQUEST_CODE_BASE = 1000
    private const val ENTRY_REQUEST_CODE_SPAN = 100_000

    private fun nextEntryCode() = ENTRY_REQUEST_CODE_BASE + Math.floorMod(entryCodes.getAndIncrement(), ENTRY_REQUEST_CODE_SPAN)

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

    fun unlockAction(context: Context, origin: RequestOrigin): BeginGetCredentialResponse {
        val intent = Intent(context, AutofillUnlockActivity::class.java).putExtra(EXTRA_MODE, MODE_CREDENTIAL_UNLOCK)
        val pending = PendingIntent.getActivity(context, UNLOCK_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        return BeginGetCredentialResponse.Builder()
            .addAuthenticationAction(AuthenticationAction(context.getString(R.string.pm_unlock_zekey), pending))
            .also { b -> searchAction(context, origin)?.let(b::addAction) }
            .build()
    }

    /** "Search Zekey" for a caller the person may pick and link any login for (P1); null for anyone else. */
    fun searchAction(context: Context, origin: RequestOrigin): Action? {
        if (!origin.searchable(context.packageName)) return null
        val intent = Intent(context, VaultSearchActivity::class.java).putExtra(EXTRA_MODE, MODE_CREDENTIAL_SEARCH)
        val pending = PendingIntent.getActivity(context, SEARCH_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        return Action(context.getString(R.string.pm_search_zekey), pending, context.getString(R.string.pm_search_cm_subtitle))
    }

    /**
     * The "save this password in Zekey" entry for a caller the person may save for (the same test as "Search Zekey":
     * [RequestOrigin.searchable] and a link target), null for anyone else. It opens [AutofillSaveActivity], which shows who
     * asks and saves only after a tap. Mutable so the system can attach the full request (the password), unique code per
     * entry, not one-shot (the system may fire it again), as the Credential Manager guide asks. It carries no secret of ours.
     */
    fun createEntry(context: Context, origin: RequestOrigin): CreateEntry? {
        if (!origin.searchable(context.packageName) || origin.linkTarget(context.packageName) == null) return null
        val intent = Intent(context, AutofillSaveActivity::class.java).setAction(ACTION_CREATE)
        val pending = PendingIntent.getActivity(context, nextEntryCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        return CreateEntry.Builder(context.getString(R.string.pm_title), pending)
            .setDescription(context.getString(R.string.pm_cm_create_description))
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
            .take(AutofillPlanner.MAX_DATASETS)
        for (option in request.beginGetCredentialOptions.filterIsInstance<BeginGetPasswordOption>()) {
            for (entry in matches) {
                val login = loginOf(entry)
                if (option.allowedUserIds.isNotEmpty() && login !in option.allowedUserIds) continue
                val intent = Intent(context, AutofillUnlockActivity::class.java)
                    .putExtra(EXTRA_MODE, MODE_CREDENTIAL_SELECT)
                    .putExtra(EXTRA_ENTRY_ID, entry.id.toString())
                val pending = PendingIntent.getActivity(context, nextEntryCode(), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                builder.addCredentialEntry(
                    PasswordCredentialEntry.Builder(context, login, pending, option)
                        .setDisplayName(entry.payload.websiteName.ifBlank { null })
                        .build(),
                )
            }
        }
        searchAction(context, origin)?.let(builder::addAction)
        return builder.build()
    }

    fun loginOf(entry: PasswordVaultRepository.EntryView): String = entry.payload.username.ifBlank { entry.payload.email }
}
