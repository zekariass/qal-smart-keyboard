package com.qalsmartkeyboard.app.autofill

import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillManager
import androidx.annotation.RequiresApi
import androidx.credentials.GetCredentialResponse
import androidx.credentials.PasswordCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.lifecycle.lifecycleScope
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.setContent
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import com.qalsmartkeyboard.app.passwordmanager.VaultBackdrop
import com.qalsmartkeyboard.app.passwordmanager.VaultColors
import com.qalsmartkeyboard.app.passwordmanager.VaultPasswordInput
import com.qalsmartkeyboard.app.passwordmanager.VaultPrimaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultSecondaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultShieldBadge
import kotlinx.coroutines.launch

/**
 * Authentication handoff for the Autofill and Credential Manager flows. It unlocks the process-shared vault session
 * (or finds it unlocked) and then hands the platform its answer as the activity result:
 * - autofill: the matching FillResponse in [AutofillManager.EXTRA_AUTHENTICATION_RESULT], built from the
 *   [AutofillManager.EXTRA_ASSIST_STRUCTURE] the framework attached; the framework does not re-issue the request;
 * - Credential Manager authentication action: the matching entries as a BeginGetCredentialResponse;
 * - Credential Manager entry: the selected PasswordCredential, after re-checking that it matches the caller.
 * The master password is never written to persistence here and never leaves the device. Biometric unlock is optional
 * and only offered when the user previously enrolled it in the vault's security settings.
 */
class AutofillUnlockActivity : FragmentActivity() {
    private var completing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The master password and unlock screen never appear in screenshots, recordings, casts or Recents.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val repository = PasswordVaultRepositoryProvider.get(this)
        if (repository.isUnlocked()) {
            complete(repository)
            return
        }
        setContent {
            VaultBackdrop {
                UnlockPane(
                    unlock = { password ->
                        runCatching { repository.unlock(password.toCharArray()) }.getOrDefault(false)
                    },
                    biometricAvailable = repository.canUseBiometricUnlock(),
                    biometricCipher = { repository.biometricDecryptCipher() },
                    unlockWithBiometric = { cipher ->
                        runCatching { repository.unlockWithBiometricCipher(cipher) }.getOrDefault(false)
                    },
                    onUnlocked = { complete(repository) },
                    onCancel = { setResult(RESULT_CANCELED); finish() },
                )
            }
        }
    }

    private fun complete(repository: PasswordVaultRepository) {
        if (completing) return
        completing = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) { runCatching { resultFor(repository) }.getOrNull() }
            if (result != null) setResult(RESULT_OK, result) else setResult(RESULT_CANCELED)
            finish()
        }
    }

    @android.annotation.SuppressLint("NewApi", "InlinedApi") // only compile-time constants of CredentialRequests are read before the version check
    private suspend fun resultFor(repository: PasswordVaultRepository): Intent? {
        val mode = intent.getStringExtra(CredentialRequests.EXTRA_MODE)
        if (mode != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
            return credentialResult(repository, mode)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return autofillResult(repository)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private suspend fun autofillResult(repository: PasswordVaultRepository): Intent? {
        @Suppress("DEPRECATION")
        val structure = intent.getParcelableExtra<AssistStructure>(AutofillManager.EXTRA_ASSIST_STRUCTURE) ?: return null
        val form = AutofillForm.parse(structure)
        val origin = AutofillResponses.originOf(this, form)
        val response = AutofillResponses.datasets(this, form, origin, repository.entries()) ?: return null
        return Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun credentialResult(repository: PasswordVaultRepository, mode: String): Intent? = when (mode) {
        CredentialRequests.MODE_CREDENTIAL_UNLOCK -> {
            val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent)
            val origin = request?.callingAppInfo?.let { CredentialRequests.originOf(this, it) }
            if (request == null || origin == null || !origin.canMatch) null else {
                val response = CredentialRequests.entries(this, request, origin, repository.entries())
                Intent().also { PendingIntentHandler.setBeginGetCredentialResponse(it, response) }
            }
        }
        CredentialRequests.MODE_CREDENTIAL_SELECT -> {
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
        }
        else -> null
    }
}

@Composable
private fun UnlockPane(
    unlock: suspend (String) -> Boolean,
    biometricAvailable: Boolean,
    biometricCipher: () -> javax.crypto.Cipher?,
    unlockWithBiometric: suspend (javax.crypto.Cipher) -> Boolean,
    onUnlocked: () -> Unit,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val activity = androidx.compose.ui.platform.LocalContext.current as? FragmentActivity

    fun biometric() {
        val cipher = biometricCipher() ?: return
        val host = activity ?: return
        val prompt = BiometricPrompt(host, ContextCompat.getMainExecutor(host),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val unlocked = result.cryptoObject?.cipher ?: return
                    scope.launch { if (unlockWithBiometric(unlocked)) onUnlocked() else error = true }
                }
            })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(host.getString(R.string.pm_biometric_title))
                .setSubtitle(host.getString(R.string.pm_biometric_subtitle))
                .setNegativeButtonText(host.getString(R.string.pm_cancel))
                .build(),
            BiometricPrompt.CryptoObject(cipher),
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        VaultShieldBadge()
        Text(
            stringResource(R.string.pm_unlock_zekey),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = VaultColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.pm_autofill_unlock_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = VaultColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        VaultPasswordInput(
            stringResource(R.string.pm_master_password),
            password,
            { password = it; error = false },
            visible,
        ) { visible = !visible }
        if (error) {
            Text(
                stringResource(R.string.pm_incorrect_master_password),
                color = VaultColors.Error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        VaultPrimaryButton(
            stringResource(R.string.pm_unlock),
            enabled = password.isNotEmpty(),
            onClick = {
                scope.launch {
                    if (unlock(password)) onUnlocked() else error = true
                    password = ""
                }
            },
        )
        if (biometricAvailable) {
            VaultSecondaryButton(stringResource(R.string.pm_unlock_with_biometrics)) { biometric() }
        }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary)
        }
    }
}
