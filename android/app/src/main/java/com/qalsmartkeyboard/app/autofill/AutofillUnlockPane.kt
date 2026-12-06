package com.qalsmartkeyboard.app.autofill

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.app.passwordmanager.UnlockResult
import com.qalsmartkeyboard.app.passwordmanager.VaultColors
import com.qalsmartkeyboard.app.passwordmanager.VaultMessages
import com.qalsmartkeyboard.app.passwordmanager.VaultPasswordInput
import com.qalsmartkeyboard.app.passwordmanager.VaultPrimaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultSecondaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultShieldBadge
import com.qalsmartkeyboard.ime.KeyboardImeService
import com.qalsmartkeyboard.ime.ai.AiLink
import kotlinx.coroutines.launch
import javax.crypto.Cipher

/** What an autofill unlock screen says after a failed attempt (R2-06): never "wrong password" for everything. */
internal object AutofillUnlockMessages {
    data class Message(@param:StringRes val text: Int, val offerSignIn: Boolean)

    /** [result] null means the attempt failed unexpectedly (no server answer to read). */
    fun forResult(result: UnlockResult?): Message? = when (result) {
        UnlockResult.Success -> null
        null -> Message(R.string.pm_err_generic, false)
        else -> Message(VaultMessages.forUnlock(result) ?: R.string.pm_err_generic, result == UnlockResult.SignedOut)
    }

    /** BiometricPrompt errors that mean "use the master password now" (lockout, no hardware); a cancel says nothing. */
    @StringRes
    fun forBiometricError(code: Int): Int? = when (code) {
        BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> R.string.pm_af_biometric_lockout
        BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_CANCELED -> null
        else -> R.string.pm_af_biometric_failed
    }
}

/** Starts a biometric prompt; false when no cipher could be made (the enrolment changed and the wrap was removed). */
internal fun interface BiometricStarter {
    fun start(onCipher: (Cipher) -> Unit, onError: (Int) -> Unit): Boolean
}

/** The production [BiometricStarter]: a BiometricPrompt over the repository's wrapped vault key. */
internal fun promptBiometricStarter(host: FragmentActivity, repository: PasswordVaultRepository) = BiometricStarter { onCipher, onError ->
    val cipher = repository.biometricDecryptCipher() ?: return@BiometricStarter false
    val prompt = BiometricPrompt(host, ContextCompat.getMainExecutor(host),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                result.cryptoObject?.cipher?.let(onCipher)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onError(errorCode)
        })
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle(host.getString(R.string.pm_biometric_title))
            .setSubtitle(host.getString(R.string.pm_biometric_subtitle))
            .setNegativeButtonText(host.getString(R.string.pm_cancel))
            .build(),
        BiometricPrompt.CryptoObject(cipher),
    )
    true
}

/** Opens the app's sign-in (the same link the keyboard uses), for an unlock that failed because nobody is signed in. */
internal fun openSignIn(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    launch.putExtra(KeyboardImeService.EXTRA_OPEN_LINK, AiLink.SIGN_IN.name)
    runCatching { context.startActivity(launch) }
}

/**
 * The unlock screen of the autofill, Credential Manager and search flows. The fingerprint prompt starts by itself when
 * biometric unlock is set up (R2-10, D11); the master-password field is the fallback and takes focus whenever the
 * fingerprint cannot be used. Each failure gets its own message (R2-06), cleared on the next attempt or edit.
 *
 * @param unlock null result: the attempt failed unexpectedly
 */
@Composable
internal fun AutofillUnlockPane(
    unlock: suspend (String) -> UnlockResult?,
    biometricAvailable: Boolean,
    biometric: BiometricStarter,
    unlockWithBiometric: suspend (Cipher) -> UnlockResult?,
    onUnlocked: () -> Unit,
    onSignIn: () -> Unit,
    onCancel: () -> Unit,
    title: String = stringResource(R.string.pm_unlock_zekey),
    subtitle: String = stringResource(R.string.pm_autofill_unlock_subtitle),
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<AutofillUnlockMessages.Message?>(null) }
    var biometricOn by remember { mutableStateOf(biometricAvailable) }
    var focusRequests by remember { mutableIntStateOf(if (biometricAvailable) 0 else 1) }
    val focus = remember { FocusRequester() }

    fun handle(result: UnlockResult?) {
        busy = false
        if (result == UnlockResult.Success) return onUnlocked()
        message = AutofillUnlockMessages.forResult(result)
        if (result == UnlockResult.BiometricInvalidated) biometricOn = false
        focusRequests++
    }

    fun startBiometric() {
        message = null
        val started = biometric.start(
            onCipher = { cipher ->
                busy = true
                scope.launch { handle(unlockWithBiometric(cipher)) }
            },
            onError = { code ->
                AutofillUnlockMessages.forBiometricError(code)?.let { message = AutofillUnlockMessages.Message(it, false) }
                focusRequests++
            },
        )
        if (!started) {
            // The enrolment changed and the wrap is gone: say so once and fall back to the master password.
            biometricOn = false
            message = AutofillUnlockMessages.Message(R.string.pm_err_biometric_invalidated, false)
            focusRequests++
        }
    }

    LaunchedEffect(Unit) { if (biometricOn) startBiometric() }
    LaunchedEffect(focusRequests) { if (focusRequests > 0) runCatching { focus.requestFocus() } }

    fun submit() {
        if (password.isEmpty() || busy) return
        message = null
        busy = true
        val typed = password
        password = ""
        scope.launch { handle(unlock(typed)) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        VaultShieldBadge()
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            color = VaultColors.TextPrimary, textAlign = TextAlign.Center)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        VaultPasswordInput(
            stringResource(R.string.pm_master_password),
            password,
            { password = it; message = null },
            visible,
            onImeDone = ::submit,
            focusRequester = focus,
        ) { visible = !visible }
        message?.let {
            Text(stringResource(it.text), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth())
        }
        VaultPrimaryButton(stringResource(R.string.pm_unlock), enabled = password.isNotEmpty() && !busy, onClick = ::submit)
        if (message?.offerSignIn == true) {
            VaultSecondaryButton(stringResource(R.string.pm_sign_in), onClick = onSignIn)
        }
        if (biometricOn) {
            VaultSecondaryButton(stringResource(R.string.pm_unlock_with_biometrics), enabled = !busy) { startBiometric() }
        }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary)
        }
    }
}
