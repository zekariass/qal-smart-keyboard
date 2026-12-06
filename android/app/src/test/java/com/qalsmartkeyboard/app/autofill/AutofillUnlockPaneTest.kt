package com.qalsmartkeyboard.app.autofill

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.UnlockResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** R2-06 (a message per failure, sign-in when signed out) and R2-10 (the fingerprint prompt starts by itself). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp", application = Application::class)
class AutofillUnlockPaneTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int) = compose.activity.getString(id)
    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private var biometricStarts = 0
    private var cipherAvailable = true
    private var biometricError: Int? = null
    private var nextResult: UnlockResult? = UnlockResult.WrongPassword
    private var unlocked = 0
    private var signIns = 0

    private fun show(biometricAvailable: Boolean) = compose.setContent {
        AutofillUnlockPane(
            unlock = { nextResult },
            biometricAvailable = biometricAvailable,
            biometric = BiometricStarter { _, onError ->
                biometricStarts++
                biometricError?.let(onError)
                cipherAvailable
            },
            unlockWithBiometric = { UnlockResult.Success },
            onUnlocked = { unlocked++ },
            onSignIn = { signIns++ },
            onCancel = {},
        )
    }

    private fun type(text: String) = compose.onAllNodes(hasSetTextAction())[0].performTextReplacement(text)

    @Test fun theFingerprintPromptStartsByItselfOnce() {
        show(biometricAvailable = true)
        compose.waitForIdle()
        assertEquals(1, biometricStarts)
        assertTrue(exists(str(R.string.pm_unlock_with_biometrics)))
    }

    @Test fun noPromptWithoutBiometricUnlock() {
        show(biometricAvailable = false)
        compose.waitForIdle()
        assertEquals(0, biometricStarts)
        assertFalse(exists(str(R.string.pm_unlock_with_biometrics)))
    }

    @Test fun aResetEnrolmentHidesTheButtonAndSaysWhy() {
        cipherAvailable = false
        show(biometricAvailable = true)
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_err_biometric_invalidated)))
        assertFalse(exists(str(R.string.pm_unlock_with_biometrics)))
    }

    @Test fun aLockoutFallsBackToTheMasterPassword() {
        biometricError = BiometricPrompt.ERROR_LOCKOUT
        show(biometricAvailable = true)
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_af_biometric_lockout)))
    }

    @Test fun eachFailureHasItsOwnMessageAndAnEditClearsIt() {
        show(biometricAvailable = false)
        type("wrong")
        compose.onNodeWithText(str(R.string.pm_unlock)).performClick()
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_err_wrong_password)))
        type("x")
        assertFalse("editing clears the message", exists(str(R.string.pm_err_wrong_password)))

        nextResult = UnlockResult.OfflineWithoutCache
        compose.onNodeWithText(str(R.string.pm_unlock)).performClick()
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_err_offline_no_cache)))
        assertFalse(exists(str(R.string.pm_err_wrong_password)))
        assertFalse(exists(str(R.string.pm_sign_in)))
    }

    @Test fun signedOutOffersSignIn() {
        nextResult = UnlockResult.SignedOut
        show(biometricAvailable = false)
        type("pw")
        compose.onNodeWithText(str(R.string.pm_unlock)).performClick()
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_err_signed_out)))
        compose.onNodeWithText(str(R.string.pm_sign_in)).performClick()
        assertEquals(1, signIns)
    }

    @Test fun successUnlocks() {
        nextResult = UnlockResult.Success
        show(biometricAvailable = false)
        type("pw")
        compose.onNodeWithText(str(R.string.pm_unlock)).performClick()
        compose.waitForIdle()
        assertEquals(1, unlocked)
    }

    @Test fun messagesMapEveryResult() {
        assertNull(AutofillUnlockMessages.forResult(UnlockResult.Success))
        assertEquals(R.string.pm_err_generic, AutofillUnlockMessages.forResult(null)!!.text)
        assertEquals(R.string.pm_err_no_vault, AutofillUnlockMessages.forResult(UnlockResult.NoVault)!!.text)
        assertEquals(R.string.pm_err_unsupported_params, AutofillUnlockMessages.forResult(UnlockResult.UnsupportedParameters)!!.text)
        assertEquals(R.string.pm_err_server, AutofillUnlockMessages.forResult(UnlockResult.ServerTrouble(500, null))!!.text)
        assertTrue(AutofillUnlockMessages.forResult(UnlockResult.SignedOut)!!.offerSignIn)
        assertFalse(AutofillUnlockMessages.forResult(UnlockResult.WrongPassword)!!.offerSignIn)
        assertNull(AutofillUnlockMessages.forBiometricError(BiometricPrompt.ERROR_USER_CANCELED))
        assertNull(AutofillUnlockMessages.forBiometricError(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
        assertEquals(R.string.pm_af_biometric_lockout, AutofillUnlockMessages.forBiometricError(BiometricPrompt.ERROR_LOCKOUT_PERMANENT))
        assertEquals(R.string.pm_af_biometric_failed, AutofillUnlockMessages.forBiometricError(BiometricPrompt.ERROR_HW_UNAVAILABLE))
    }
}
