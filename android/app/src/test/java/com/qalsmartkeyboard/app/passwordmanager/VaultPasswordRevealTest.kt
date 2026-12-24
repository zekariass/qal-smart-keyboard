package com.qalsmartkeyboard.app.passwordmanager

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U5.2b: the master-password fallback of the reveal gate on a controlled clock. The verify function is a fake that counts
 * its calls and checks the typed characters; the real repository method is covered by [PasswordManagerHostRevealTest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VaultPasswordRevealTest {
    private var now = 1_000_000L
    private val moment = VaultUnlockMoment { now }
    private val throttle = RevealPasswordThrottle({ now })
    private val master = "correct horse"
    private val checked = mutableListOf<String>()
    private val handedOver = mutableListOf<CharArray>()
    private var verifyAnswer: (suspend (CharArray) -> Boolean)? = null
    private val reveal = MasterPasswordReveal(
        verify = { chars ->
            handedOver += chars
            checked += String(chars)
            verifyAnswer?.invoke(chars) ?: (String(chars) == master)
        },
        throttle = throttle,
    )
    private val biometric = FakeRevealPrompt()
    private val refused = mutableListOf<RevealPromptFailure>()
    private val gate = FreshUnlockRevealGate(moment, biometric.orWhenUnavailable(reveal)) { refused += it }
    private var granted = 0

    private fun request() = gate.request { granted++ }

    /** The vault was unlocked more than five minutes ago and the phone has no screen lock: the dialog is open. */
    private fun openDialog() {
        moment.mark()
        now += 6 * 60_000L
        request()
        biometric.fail(RevealPromptFailure.UNAVAILABLE)
        assertTrue(reveal.isOpen)
    }

    // ------------------------------------------------------------------ when the fallback is offered

    @Test fun theAuthenticatorsAreUnavailableOnlyWhenNeitherABiometricNorAScreenLockIsSetUp() {
        val none: (Int) -> Int = { BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED }
        assertNull(RevealAuthenticators.available(34, none))
        assertNull(RevealAuthenticators.available(29, none))
        val screenLockOnly: (Int) -> Int = { if (it and DEVICE_CREDENTIAL != 0) BiometricManager.BIOMETRIC_SUCCESS else BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED }
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, RevealAuthenticators.available(34, screenLockOnly))
        val fingerprintOnly: (Int) -> Int = { if (it == BIOMETRIC_STRONG) BiometricManager.BIOMETRIC_SUCCESS else BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED }
        assertEquals(BIOMETRIC_STRONG, RevealAuthenticators.available(29, fingerprintOnly))
        val noHardware: (Int) -> Int = { BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE }
        assertNull(RevealAuthenticators.available(34, noHardware))
    }

    @Test fun onlyAnUnavailablePromptOpensThePasswordDialog() {
        moment.mark()
        now += 6 * 60_000L
        request()
        biometric.fail(RevealPromptFailure.CANCELLED)
        assertFalse("a cancelled fingerprint prompt is not followed by the password", reveal.isOpen)
        request()
        biometric.fail(RevealPromptFailure.ERROR)
        assertFalse("a lockout of the system prompt is not followed by the password", reveal.isOpen)
        request()
        biometric.succeed()
        assertFalse(reveal.isOpen)
        assertEquals(1, granted)
        assertEquals(listOf(RevealPromptFailure.CANCELLED, RevealPromptFailure.ERROR), refused)
    }

    @Test fun withinTheFiveMinutesNoDialogOpens() {
        moment.mark()
        now += 4 * 60_000L
        request()
        assertEquals(1, granted)
        assertEquals(0, biometric.shown)
        assertFalse(reveal.isOpen)
    }

    // ------------------------------------------------------------------ the answer

    @Test fun theRightPasswordShowsAndRestartsTheFiveMinutes() = runTest {
        openDialog()
        assertEquals(0, granted)
        reveal.password = master
        reveal.submit()
        assertEquals(1, granted)
        assertFalse(reveal.isOpen)
        assertEquals("", reveal.password)
        assertTrue("the confirmation restarts the window", moment.isFresh())
        now += 4 * 60_000L + 59_000L
        request()
        assertEquals("no second dialog within five minutes", 1, biometric.shown)
        assertEquals(2, granted)
    }

    @Test fun aWrongPasswordKeepsItHiddenSaysSoAndAllowsAnotherTry() = runTest {
        openDialog()
        reveal.password = "wrong"
        reveal.submit()
        assertEquals(0, granted)
        assertTrue("the dialog stays open for another try", reveal.isOpen)
        assertEquals(MasterPasswordReveal.Problem.Wrong, reveal.problem)
        assertFalse("a wrong password does not restart the window", moment.isFresh())
        reveal.password = master
        reveal.submit()
        assertEquals(1, granted)
        assertNull(reveal.problem)
    }

    @Test fun cancelKeepsItHiddenSaysNothingAndForgetsWhatWasTyped() {
        openDialog()
        reveal.password = "half-typ"
        reveal.visible = true
        reveal.cancel()
        assertFalse(reveal.isOpen)
        assertEquals(0, granted)
        assertEquals("", reveal.password)
        assertFalse(reveal.visible)
        assertEquals(listOf(RevealPromptFailure.CANCELLED), refused)
        assertTrue("nothing was checked", checked.isEmpty())
        // The next request starts with an empty field.
        request()
        biometric.fail(RevealPromptFailure.UNAVAILABLE)
        assertEquals("", reveal.password)
    }

    @Test fun theCharactersHandedToTheCheckAreZeroedAfterwards() = runTest {
        openDialog()
        reveal.password = "wrong"
        reveal.submit()
        assertTrue(handedOver.single().all { it == '\u0000' })
    }

    @Test fun aLockedVaultNeverOpensTheDialogAndNeverShows() = runTest {
        moment.mark()
        moment.clear()
        request()
        assertEquals(0, biometric.shown)
        assertFalse(reveal.isOpen)
        assertEquals(0, granted)
    }

    @Test fun aLockWhileTheDialogIsOpenKeepsTheValueHiddenEvenWithTheRightPassword() = runTest {
        openDialog()
        moment.clear() // the repository locked; the host also cancels the dialog then, this checks the gate alone
        reveal.password = master
        reveal.submit()
        assertEquals(0, granted)
        assertFalse(moment.isSet)
    }

    @Test fun aSecondTapWhileTheDialogIsOpenIsIgnored() = runTest {
        openDialog()
        request()
        request()
        assertEquals("the system prompt was asked once", 1, biometric.shown)
        assertTrue(reveal.isOpen)
        reveal.password = master
        reveal.submit()
        assertEquals(1, granted)
        assertEquals(1, checked.size)
    }

    @Test fun aSecondSubmitWhileCheckingIsIgnoredAndACancelMeanwhileWins() = runTest {
        val answer = CompletableDeferred<Boolean>()
        verifyAnswer = { answer.await() }
        openDialog()
        reveal.password = master
        val first = launch { reveal.submit() }
        runCurrent()
        assertTrue(reveal.checking)
        reveal.submit()
        assertEquals("one check at a time", 1, checked.size)
        reveal.cancel()
        answer.complete(true)
        first.join()
        assertEquals("a right answer after the cancel shows nothing", 0, granted)
        assertFalse(reveal.isOpen)
    }

    @Test fun aLockedSessionDuringTheCheckClosesTheDialog() = runTest {
        verifyAnswer = { throw VaultSession.VaultLockedException() }
        openDialog()
        reveal.password = master
        reveal.submit()
        assertFalse(reveal.isOpen)
        assertEquals(0, granted)
        assertEquals(listOf(RevealPromptFailure.CANCELLED), refused)
    }

    @Test fun aCheckThatCouldNotRunSaysWhyAndStaysOpen() = runTest {
        verifyAnswer = { throw ApiError.Network(java.io.IOException("offline")) }
        openDialog()
        reveal.password = master
        reveal.submit()
        assertTrue(reveal.isOpen)
        assertEquals(MasterPasswordReveal.Problem.Failed(R.string.pm_err_network), reveal.problem)
        assertEquals(0, granted)
    }

    // ------------------------------------------------------------------ guessing

    @Test fun afterFiveWrongTriesEachTryWaitsThirtySeconds() = runTest {
        openDialog()
        repeat(4) {
            reveal.password = "wrong-$it"
            reveal.submit()
            assertEquals(MasterPasswordReveal.Problem.Wrong, reveal.problem)
        }
        reveal.password = "wrong-4"
        reveal.submit()
        assertEquals(MasterPasswordReveal.Problem.TooManyTries(30), reveal.problem)
        assertEquals(5, checked.size)

        now += 10_000L
        reveal.password = master
        reveal.submit()
        assertEquals("the sixth try is not checked during the wait", 5, checked.size)
        assertEquals(MasterPasswordReveal.Problem.TooManyTries(20), reveal.problem)
        assertEquals(0, granted)

        now += 20_000L
        reveal.submit()
        assertEquals(6, checked.size)
        assertEquals(1, granted)
        assertEquals("a right password starts over", 0L, throttle.remainingWait())
    }

    @Test fun theWaitOutlivesClosingAndReopeningTheDialog() = runTest {
        openDialog()
        repeat(5) {
            reveal.password = "wrong-$it"
            reveal.submit()
        }
        reveal.cancel()
        request()
        biometric.fail(RevealPromptFailure.UNAVAILABLE)
        reveal.password = master
        reveal.submit()
        assertEquals(5, checked.size)
        assertTrue(reveal.problem is MasterPasswordReveal.Problem.TooManyTries)
    }

    @Test fun theThrottleCountsOnlyWrongTriesInARow() {
        repeat(4) { throttle.onWrong() }
        assertEquals(0L, throttle.remainingWait())
        throttle.onRight()
        repeat(4) { throttle.onWrong() }
        assertEquals("the right password reset the count", 0L, throttle.remainingWait())
        throttle.onWrong()
        assertEquals(30_000L, throttle.remainingWait())
        now -= 5_000L // a clock that went back never waits longer than the rule
        assertEquals(30_000L, throttle.remainingWait())
    }
}
