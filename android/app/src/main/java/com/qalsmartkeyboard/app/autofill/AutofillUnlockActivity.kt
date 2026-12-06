package com.qalsmartkeyboard.app.autofill

import android.app.Activity
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.credentials.GetCredentialResponse
import androidx.credentials.PasswordCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.GraceOwner
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import com.qalsmartkeyboard.app.passwordmanager.VaultBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Authentication handoff for the Autofill and Credential Manager flows. It unlocks the process-shared vault session
 * (or finds it unlocked) and then hands the platform its answer as the activity result:
 * - autofill: the matching FillResponse in [AutofillManager.EXTRA_AUTHENTICATION_RESULT], built from the
 *   [AutofillManager.EXTRA_ASSIST_STRUCTURE] the framework attached; with no match it holds only "Search Zekey" (R2-08);
 * - Credential Manager authentication action: the matching entries as a BeginGetCredentialResponse;
 * - Credential Manager entry: the selected PasswordCredential, after re-checking that it matches the caller.
 *
 * With auto-lock "Immediately" the vault would lock as soon as this activity closes, before the person picks a login in
 * the system sheet (or taps "Search Zekey"). The unlock path therefore opens one short grace window
 * ([PasswordVaultRepository.grantGrace], R2-05 / D12) that the selection closes again ([PasswordVaultRepository.endGrace]).
 * The master password is never written to persistence here and never leaves the device.
 */
class AutofillUnlockActivity : FragmentActivity() {
    private var completing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureVaultWindow(this)
        val repository = PasswordVaultRepositoryProvider.get(this)
        if (repository.isUnlocked()) {
            complete(repository)
            return
        }
        setContent {
            VaultBackdrop {
                AutofillUnlockPane(
                    unlock = { password -> runCatching { repository.unlockVault(password.toCharArray()) }.getOrNull() },
                    biometricAvailable = repository.canUseBiometricUnlock(),
                    biometric = promptBiometricStarter(this@AutofillUnlockActivity, repository),
                    unlockWithBiometric = { cipher -> runCatching { repository.unlockWithBiometric(cipher) }.getOrNull() },
                    onUnlocked = { complete(repository) },
                    onSignIn = { openSignIn(this@AutofillUnlockActivity); setResult(RESULT_CANCELED); finish() },
                    onCancel = { setResult(RESULT_CANCELED); finish() },
                )
            }
        }
    }

    private class Outcome(val result: Intent?, val nothingToFill: Boolean = false)

    private fun complete(repository: PasswordVaultRepository) {
        if (completing) return
        completing = true
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.Default) { runCatching { resultFor(repository) }.getOrNull() }
            if (outcome?.result != null) {
                setResult(RESULT_OK, outcome.result)
            } else {
                setResult(RESULT_CANCELED)
                // Unlocked, but this screen has nothing Zekey may fill: say so instead of returning to an empty field.
                if (outcome?.nothingToFill == true) Toast.makeText(this@AutofillUnlockActivity, R.string.pm_af_nothing_to_fill, Toast.LENGTH_LONG).show()
            }
            finish()
        }
    }

    @android.annotation.SuppressLint("NewApi", "InlinedApi") // only compile-time constants of CredentialRequests are read before the version check
    private suspend fun resultFor(repository: PasswordVaultRepository): Outcome {
        val mode = intent.getStringExtra(CredentialRequests.EXTRA_MODE)
        if (mode != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return Outcome(null)
            return Outcome(credentialResult(repository, mode))
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return Outcome(null)
        return autofillResult(repository)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private suspend fun autofillResult(repository: PasswordVaultRepository): Outcome {
        @Suppress("DEPRECATION")
        val structure = intent.getParcelableExtra<AssistStructure>(AutofillManager.EXTRA_ASSIST_STRUCTURE) ?: return Outcome(null)
        val form = AutofillForm.parse(structure)
        val origin = AutofillResponses.originOf(this, form)
        val entries = repository.entries()
        // The unlock came from the chip, so the person asked for Zekey: "Search Zekey" is offered even on a username page.
        val canWrite = !repository.syncState.value.readOnly
        val plan = AutofillPlanner.plan(form, origin, entries, packageName, manual = true, canWrite = canWrite)
            ?: return Outcome(null, nothingToFill = true)
        val requestId = intent.getIntExtra(AutofillResponses.EXTRA_REQUEST_ID, 0)
        // The unlocked response replaces the locked one, so it carries the save offer too (P2).
        val save = AutofillSaving.offer(this, form, origin, intent.getBundleExtra(AutofillManager.EXTRA_CLIENT_STATE))
        // The keyboard's inline request comes with the authentication intent (the extra exists from API 31): the unlocked
        // chips show there too.
        @Suppress("DEPRECATION")
        val inline: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { intent.getParcelableExtra<android.view.inputmethod.InlineSuggestionsRequest>(AutofillManager.EXTRA_INLINE_SUGGESTIONS_REQUEST) }.getOrNull()
        } else {
            null
        }
        val response = AutofillResponses.fillResponse(this, form, origin, entries, requestId, manual = true, save = save, canWrite = canWrite, inlineRequest = inline)
            ?: return Outcome(null, nothingToFill = true)
        // "Search Zekey" and "Suggest strong password" open another activity after this one closed: keep an
        // "Immediately" vault open for that tap.
        if (plan.search || plan.generator) repository.grantGrace(owner = GraceOwner.AUTOFILL)
        return Outcome(Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response))
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun credentialResult(repository: PasswordVaultRepository, mode: String): Intent? = when (mode) {
        CredentialRequests.MODE_CREDENTIAL_UNLOCK -> {
            val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent)
            val origin = request?.callingAppInfo?.let { CredentialRequests.originOf(this, it) }
            if (request == null || origin == null || !origin.canMatch) null else {
                val response = CredentialRequests.entries(this, request, origin, repository.entries())
                // The person picks a login in the system sheet after this activity closed (R2-05).
                repository.grantGrace(owner = GraceOwner.AUTOFILL)
                Intent().also { PendingIntentHandler.setBeginGetCredentialResponse(it, response) }
            }
        }
        CredentialRequests.MODE_CREDENTIAL_SELECT -> try {
            val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
            val origin = request?.let { CredentialRequests.originOf(this, it.callingAppInfo) }
            val entryId = intent.getStringExtra(CredentialRequests.EXTRA_ENTRY_ID)
            // Re-check the caller: the entry was listed for it, but the selection intent is answered on its own.
            val entry = repository.entries().firstOrNull { it.id.toString() == entryId }
                ?.takeIf { origin != null && origin.matches(it.payload) && it.payload.password.isNotEmpty() }
            val login = entry?.let(CredentialRequests::loginOf)
            if (entry == null || login.isNullOrBlank()) null else {
                val response = GetCredentialResponse(PasswordCredential(login, entry.payload.password))
                Intent().also { PendingIntentHandler.setGetCredentialResponse(it, response) }
            }
        } finally {
            // The selection was the point of the grace window; an "Immediately" vault locks when this activity closes.
            repository.endGrace(GraceOwner.AUTOFILL)
        }
        else -> null
    }
}

/**
 * Every vault surface outside the app (unlock, search, link confirmation) stays out of screenshots, recordings, casts
 * and the Recents thumbnail.
 */
internal fun secureVaultWindow(activity: Activity) {
    activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
}
