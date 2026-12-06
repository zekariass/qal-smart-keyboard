package com.qalsmartkeyboard.app.autofill

import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.autofill.AutofillManager
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.credentials.GetCredentialResponse
import androidx.credentials.PasswordCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.LinkLimitException
import com.qalsmartkeyboard.app.passwordmanager.GraceOwner
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import com.qalsmartkeyboard.app.passwordmanager.VaultBackdrop
import com.qalsmartkeyboard.app.passwordmanager.VaultReadOnlyException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Search Zekey" (P1, fixes R2-01 and R2-08): the person picks any login for the app or site that asked, confirms it and,
 * by default, links it, so the next request from that app (package + signing certificate) or that exact https host is
 * offered the login directly. Opened by autofill dataset authentication (the framework attaches the structure) and by the
 * Credential Manager "Search Zekey" action.
 *
 * The requester is recomputed here from what the platform attached; nothing the service decided earlier is trusted. A
 * link is made only after the person confirmed it, never for a browser package, Zekey itself, or an app whose
 * certificate cannot be read ([com.qalsmartkeyboard.data.passwordvault.CredentialLinkPolicy]). The password is released
 * only if the vault is still unlocked at that moment. If the vault locks while this screen is open, it closes and the
 * decrypted list goes with it.
 */
@RequiresApi(Build.VERSION_CODES.O) // started only by autofill (API 26+) and Credential Manager (API 34+)
class VaultSearchActivity : FragmentActivity() {
    private var lockHandle: AutoCloseable? = null
    private var finishing = false

    /** What the platform asked for, recomputed from the attached request. */
    private class Target(val origin: RequestOrigin, val requester: SearchRequester, val form: AutofillForm?, val credentialManager: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureVaultWindow(this)
        val repository = PasswordVaultRepositoryProvider.get(this)
        lockHandle = repository.addLockListener { runOnUiThread { finishWith(repository, null) } }
        setContent {
            VaultBackdrop {
                var target by remember { mutableStateOf<Target?>(null) }
                var unlocked by remember { mutableStateOf(repository.isUnlocked()) }
                var entries by remember { mutableStateOf<List<PasswordVaultRepository.EntryView>?>(null) }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf<Int?>(null) }
                val scope = rememberCoroutineScope()

                LaunchedEffect(Unit) {
                    val t = withContext(Dispatchers.Default) { runCatching { target(repository) }.getOrNull() }
                    if (t == null) finishWith(repository, null) else target = t
                }
                LaunchedEffect(unlocked, target) {
                    if (unlocked && target != null) {
                        entries = runCatching { repository.entries() }.getOrNull() ?: run { finishWith(repository, null); null }
                    }
                }
                val t = target
                val list = entries
                when {
                    t == null -> Unit
                    !unlocked -> AutofillUnlockPane(
                        unlock = { password -> runCatching { repository.unlockVault(password.toCharArray()) }.getOrNull() },
                        biometricAvailable = repository.canUseBiometricUnlock(),
                        biometric = promptBiometricStarter(this@VaultSearchActivity, repository),
                        unlockWithBiometric = { cipher -> runCatching { repository.unlockWithBiometric(cipher) }.getOrNull() },
                        onUnlocked = { unlocked = true },
                        onSignIn = { openSignIn(this@VaultSearchActivity); finishWith(repository, null) },
                        onCancel = { finishWith(repository, null) },
                        subtitle = stringResource(R.string.pm_search_for, t.requester.label),
                    )
                    list != null -> VaultSearchScreen(
                        requester = t.requester,
                        entries = list,
                        usable = { e -> usable(t, e) },
                        busy = busy,
                        error = error,
                        onConfirm = { entry, link ->
                            busy = true
                            error = null
                            scope.launch {
                                val (result, linkError) = fillThenLink(
                                    link,
                                    release = { withContext(Dispatchers.Default) { runCatching { release(repository, t, entry.id) }.getOrNull() } },
                                    link = { linkError(repository, t, entry) },
                                )
                                if (linkError != null) {
                                    // The fill still happens; the person is told the link was not stored.
                                    android.widget.Toast.makeText(this@VaultSearchActivity, linkError, android.widget.Toast.LENGTH_LONG).show()
                                }
                                finishWith(repository, result)
                            }
                        },
                        onCancel = { finishWith(repository, null) },
                        savedElsewhere = { e -> LinkContext.savedElsewhere(t.origin, e.payload) },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        lockHandle?.close()
        lockHandle = null
        super.onDestroy()
    }

    private fun finishWith(repository: PasswordVaultRepository, result: Intent?) {
        if (finishing) return
        finishing = true
        if (result != null) setResult(RESULT_OK, result) else setResult(RESULT_CANCELED)
        // Closes a grace window an "Immediately" unlock opened for this tap (R2-05).
        repository.endGrace(GraceOwner.AUTOFILL)
        finish()
    }

    @android.annotation.SuppressLint("NewApi", "InlinedApi") // CredentialRequests constants are compile-time; its calls are behind the check
    private suspend fun target(repository: PasswordVaultRepository): Target? {
        val credentialManager = intent.getStringExtra(CredentialRequests.EXTRA_MODE) == CredentialRequests.MODE_CREDENTIAL_SEARCH
        val (origin, form) = if (credentialManager) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
            val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return null
            (CredentialRequests.originOf(this, request.callingAppInfo) ?: return null) to null
        } else {
            autofillOrigin() ?: return null
        }
        if (!origin.searchable(packageName)) return null
        val readOnly = repository.syncState.value.readOnly
        val requester = SearchRequester.of(
            origin,
            RequesterVerifier.label(this, origin),
            !origin.isBrowser && RequesterVerifier.installedFromPlayStore(packageManager, origin.packageName),
            readOnly,
            packageName,
        )
        return Target(origin, requester, form, credentialManager)
    }

    private fun autofillOrigin(): Pair<RequestOrigin, AutofillForm>? {
        @Suppress("DEPRECATION")
        val structure = intent.getParcelableExtra<AssistStructure>(AutofillManager.EXTRA_ASSIST_STRUCTURE) ?: return null
        val form = AutofillForm.parse(structure)
        if (!form.canFill) return null
        return AutofillResponses.originOf(this, form) to form
    }

    private fun usable(t: Target, e: PasswordVaultRepository.EntryView): Boolean {
        val login = e.payload.username.ifBlank { e.payload.email }
        return when {
            t.credentialManager -> login.isNotBlank() && e.payload.password.isNotEmpty()
            t.form?.isUsernameOnly == true -> login.isNotBlank()
            else -> e.payload.password.isNotEmpty()
        }
    }

    internal companion object {
        /**
         * Releases first and links only when there is something to fill (V2 L6): a vault that locked, or an entry that
         * changed or went away meanwhile, leaves no link behind. Returns the answer and the link's error string, if any.
         */
        suspend fun <R : Any> fillThenLink(remember: Boolean, release: suspend () -> R?, link: suspend () -> Int?): Pair<R?, Int?> {
            val result = release() ?: return null to null
            return result to if (remember) link() else null
        }
    }

    /** Links the picked login to the requester; the string to show when that did not work, or null. */
    private suspend fun linkError(repository: PasswordVaultRepository, t: Target, entry: PasswordVaultRepository.EntryView): Int? {
        val link = t.origin.linkTarget(packageName) ?: return R.string.pm_search_no_link
        return try {
            repository.linkLogin(entry.id, link)
            null
        } catch (e: LinkLimitException) {
            R.string.pm_search_link_limit
        } catch (e: VaultReadOnlyException) {
            R.string.pm_search_no_link_readonly
        } catch (e: Exception) {
            R.string.pm_search_link_failed
        }
    }

    /** The answer for the platform, built from the entry as stored now, and only while the vault is still unlocked. */
    @android.annotation.SuppressLint("NewApi") // the Credential Manager branch runs only for a request made on API 34+
    private suspend fun release(repository: PasswordVaultRepository, t: Target, id: java.util.UUID): Intent? {
        if (!repository.isUnlocked()) return null
        val entry = repository.entries().firstOrNull { it.id == id } ?: return null
        if (!usable(t, entry)) return null
        val p = entry.payload
        val login = p.username.ifBlank { p.email }
        if (t.credentialManager) {
            val response = GetCredentialResponse(PasswordCredential(login, p.password))
            return Intent().also { PendingIntentHandler.setGetCredentialResponse(it, response) }
        }
        val form = t.form ?: return null
        val dataset = AutofillResponses.pickedDataset(this, form, p.websiteName.ifBlank { t.requester.label }, login, p.password) ?: return null
        return Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
    }
}
