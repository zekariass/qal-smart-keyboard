package com.qalsmartkeyboard.app.passwordmanager

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.qalsmartkeyboard.app.R

/** What the reveal prompt accepts on each Android version (U5.2). */
internal object RevealAuthenticators {
    /**
     * A strong biometric (the class the vault's fingerprint unlock uses) or the screen lock. Android 9 and 10 cannot combine
     * a strong biometric with the screen lock in one prompt: there the strong biometric alone when one is enrolled, else
     * any biometric or the screen lock, so a phone without a strong biometric can still confirm with its PIN.
     */
    fun forSdk(sdk: Int, strongBiometricEnrolled: Boolean): Int = when {
        sdk >= Build.VERSION_CODES.R || sdk < Build.VERSION_CODES.P -> BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        strongBiometricEnrolled -> BIOMETRIC_STRONG
        else -> BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    }

    /**
     * The authenticators the reveal prompt asks for on [sdk], or null when [canAuthenticate] (BiometricManager's) says
     * none of them is set up: no screen lock and no enrolled biometric. Then no system prompt can be shown and the
     * password manager asks for the master password instead (U5.2b).
     */
    fun available(sdk: Int, canAuthenticate: (Int) -> Int): Int? {
        val strong = canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        val authenticators = forSdk(sdk, strong)
        return authenticators.takeIf { canAuthenticate(it) == BiometricManager.BIOMETRIC_SUCCESS }
    }

    /** How a system prompt error ends the request: a cancel says nothing, everything else says it could not confirm. */
    fun failureFor(errorCode: Int): RevealPromptFailure = when (errorCode) {
        BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_CANCELED -> RevealPromptFailure.CANCELLED
        BiometricPrompt.ERROR_HW_NOT_PRESENT, BiometricPrompt.ERROR_HW_UNAVAILABLE, BiometricPrompt.ERROR_NO_BIOMETRICS,
        BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> RevealPromptFailure.UNAVAILABLE
        else -> RevealPromptFailure.ERROR
    }
}

/**
 * The production [RevealPrompt]: the system BiometricPrompt over [host], with no crypto object (nothing is decrypted; the
 * open vault already holds its key). It is not the unlock's prompt (that one releases the Keystore-wrapped vault key and
 * needs fingerprint unlock to be on); this one works for every open vault, also one opened with the master password.
 */
internal fun biometricRevealPrompt(host: FragmentActivity) = RevealPrompt { onSuccess, onFailure ->
    val manager = BiometricManager.from(host)
    val authenticators = RevealAuthenticators.available(Build.VERSION.SDK_INT, manager::canAuthenticate)
    if (authenticators == null) {
        onFailure(RevealPromptFailure.UNAVAILABLE)
        return@RevealPrompt
    }
    val prompt = BiometricPrompt(host, ContextCompat.getMainExecutor(host),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

            // A finger that was not recognised leaves the prompt open for another try; only its end is reported.
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onFailure(RevealAuthenticators.failureFor(errorCode))
        })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(host.getString(R.string.pm_reveal_auth_title))
        .setSubtitle(host.getString(R.string.pm_reveal_auth_subtitle))
        .setAllowedAuthenticators(authenticators)
    // A prompt that offers the screen lock has its own way out; one without it needs a cancel button.
    if ((authenticators and DEVICE_CREDENTIAL) == 0) info.setNegativeButtonText(host.getString(R.string.pm_cancel))
    try {
        prompt.authenticate(info.build())
    } catch (e: IllegalArgumentException) {
        onFailure(RevealPromptFailure.UNAVAILABLE)
    }
}
