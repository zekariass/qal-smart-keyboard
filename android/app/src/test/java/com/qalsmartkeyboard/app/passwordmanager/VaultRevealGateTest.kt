package com.qalsmartkeyboard.app.passwordmanager

import android.os.Build
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** A prompt the test answers by hand: it counts how often it was shown and holds the callbacks of the open one. */
internal class FakeRevealPrompt : RevealPrompt {
    var shown = 0
        private set
    private var success: (() -> Unit)? = null
    private var failure: ((RevealPromptFailure) -> Unit)? = null
    val isOpen: Boolean get() = success != null

    override fun show(onSuccess: () -> Unit, onFailure: (RevealPromptFailure) -> Unit) {
        shown++
        success = onSuccess
        failure = onFailure
    }

    fun succeed() {
        val s = checkNotNull(success) { "no prompt is open" }
        success = null; failure = null
        s()
    }

    fun fail(why: RevealPromptFailure = RevealPromptFailure.CANCELLED) {
        val f = checkNotNull(failure) { "no prompt is open" }
        success = null; failure = null
        f(why)
    }
}

/** U5.2: the reveal gate's timing on a controlled clock, the prompt's authenticators and the edit form's rules. */
class VaultRevealGateTest {
    private var now = 1_000_000L
    private val moment = VaultUnlockMoment { now }
    private val prompt = FakeRevealPrompt()
    private val refused = mutableListOf<RevealPromptFailure>()
    private val gate = FreshUnlockRevealGate(moment, prompt) { refused += it }
    private var granted = 0

    private fun request() = gate.request { granted++ }
    private fun minutes(m: Int, s: Int = 0) = m * 60_000L + s * 1_000L

    @Test fun fourMinutesFiftyNineAfterTheUnlockShowsAtOnceWithoutAPrompt() {
        moment.mark()
        now += minutes(4, 59)
        request()
        assertEquals(1, granted)
        assertEquals(0, prompt.shown)
    }

    @Test fun exactlyFiveMinutesStillShowsAtOnce() {
        moment.mark()
        now += REVEAL_FRESH_MILLIS
        request()
        assertEquals(1, granted)
        assertEquals(0, prompt.shown)
    }

    @Test fun fiveMinutesOneAsksAndShowsOnlyAfterSuccess() {
        moment.mark()
        now += minutes(5, 1)
        request()
        assertEquals(1, prompt.shown)
        assertEquals("nothing is shown while the prompt is open", 0, granted)
        prompt.succeed()
        assertEquals(1, granted)
    }

    @Test fun aCancelledOrFailedPromptShowsNothing() {
        moment.mark()
        now += minutes(5, 1)
        request()
        prompt.fail(RevealPromptFailure.CANCELLED)
        request()
        prompt.fail(RevealPromptFailure.ERROR)
        request()
        prompt.fail(RevealPromptFailure.UNAVAILABLE)
        assertEquals(0, granted)
        assertEquals(3, prompt.shown)
        assertEquals(listOf(RevealPromptFailure.CANCELLED, RevealPromptFailure.ERROR, RevealPromptFailure.UNAVAILABLE), refused)
    }

    @Test fun aSuccessfulPromptRestartsTheFiveMinutes() {
        moment.mark()
        now += minutes(5, 1)
        request()
        prompt.succeed()
        now += minutes(4, 59)
        request()
        assertEquals("no second prompt within five minutes of the confirmation", 1, prompt.shown)
        assertEquals(2, granted)
        now += minutes(0, 2)
        request()
        assertEquals(2, prompt.shown)
    }

    @Test fun aRevealWithinTheWindowDoesNotExtendIt() {
        moment.mark()
        now += minutes(4)
        request()
        now += minutes(1, 1)
        request()
        assertEquals("only an unlock or a confirmation restarts the window", 1, prompt.shown)
    }

    @Test fun aLockedVaultNeverShowsAndNeverPrompts() {
        moment.mark()
        moment.clear()
        request()
        assertEquals(0, granted)
        assertEquals(0, prompt.shown)
    }

    @Test fun aLockWhileThePromptIsOpenKeepsTheValueHidden() {
        moment.mark()
        now += minutes(6)
        request()
        moment.clear()
        prompt.succeed()
        assertEquals(0, granted)
        assertFalse("the success does not reopen a locked vault's window", moment.isSet)
    }

    @Test fun aSecondTapWhileThePromptIsOpenOpensNoSecondPrompt() {
        moment.mark()
        now += minutes(6)
        request()
        request()
        assertEquals(1, prompt.shown)
        prompt.succeed()
        assertEquals(1, granted)
    }

    @Test fun aClockThatWentBackIsNotFresh() {
        moment.mark()
        now -= 1
        assertFalse(moment.isFresh())
    }

    // ------------------------------------------------------------------ the system prompt

    @Test fun thePromptTakesAStrongBiometricOrTheScreenLockWhereAndroidAllowsBoth() {
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, RevealAuthenticators.forSdk(Build.VERSION_CODES.R, strongBiometricEnrolled = true))
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, RevealAuthenticators.forSdk(36, strongBiometricEnrolled = false))
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, RevealAuthenticators.forSdk(Build.VERSION_CODES.O_MR1, strongBiometricEnrolled = false))
        // Android 9 and 10 cannot combine the two.
        assertEquals(BIOMETRIC_STRONG, RevealAuthenticators.forSdk(Build.VERSION_CODES.P, strongBiometricEnrolled = true))
        assertEquals(BIOMETRIC_WEAK or DEVICE_CREDENTIAL, RevealAuthenticators.forSdk(Build.VERSION_CODES.Q, strongBiometricEnrolled = false))
    }

    @Test fun aCancelSaysNothingAndALockoutSaysItCouldNotConfirm() {
        assertEquals(RevealPromptFailure.CANCELLED, RevealAuthenticators.failureFor(BiometricPrompt.ERROR_USER_CANCELED))
        assertEquals(RevealPromptFailure.CANCELLED, RevealAuthenticators.failureFor(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
        assertEquals(RevealPromptFailure.CANCELLED, RevealAuthenticators.failureFor(BiometricPrompt.ERROR_CANCELED))
        assertEquals(RevealPromptFailure.ERROR, RevealAuthenticators.failureFor(BiometricPrompt.ERROR_LOCKOUT))
        assertEquals(RevealPromptFailure.ERROR, RevealAuthenticators.failureFor(BiometricPrompt.ERROR_LOCKOUT_PERMANENT))
        assertEquals(RevealPromptFailure.UNAVAILABLE, RevealAuthenticators.failureFor(BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL))
        assertEquals(RevealPromptFailure.UNAVAILABLE, RevealAuthenticators.failureFor(BiometricPrompt.ERROR_NO_BIOMETRICS))
    }

    // ------------------------------------------------------------------ the edit form

    private fun view(p: VaultEntryPayload) = PasswordVaultRepository.EntryView(UUID.randomUUID(), p, 1)
    private val login = VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Bank", username = "alice", password = "pw-1", createdAt = 1, updatedAt = 1)

    @Test fun editAsksOnlyWhileTheFormWouldShowNotesOrASecureNoteTheDetailStillHides() {
        assertFalse(EditorReveal.showsHiddenSecret(login, notesShown = false, secureNoteShown = false))
        val withNotes = login.copy(notes = "branch 4411")
        assertTrue(EditorReveal.showsHiddenSecret(withNotes, notesShown = false, secureNoteShown = false))
        assertFalse(EditorReveal.showsHiddenSecret(withNotes, notesShown = true, secureNoteShown = false))
        val note = login.copy(kind = VaultEntryPayload.Kind.SECURE_NOTE, password = "", secureNote = "PIN 1234")
        assertTrue(EditorReveal.showsHiddenSecret(note, notesShown = true, secureNoteShown = false))
        assertFalse(EditorReveal.showsHiddenSecret(note, notesShown = false, secureNoteShown = true))
    }

    @Test fun theFormsEyeAsksForTheSavedPasswordButNotForATypedOrGeneratedOne() {
        val editing = EditorDraftState(view(login))
        assertTrue(EditorReveal.holdsStoredPassword(editing, replaced = false))
        editing.password = "pw-" // edited in place: still the saved one, mostly
        assertTrue(EditorReveal.holdsStoredPassword(editing, replaced = false))
        assertFalse("emptied or generated since the form opened", EditorReveal.holdsStoredPassword(editing, replaced = true))
        assertFalse("a new login has no saved password", EditorReveal.holdsStoredPassword(EditorDraftState(null).apply { password = "typed" }, replaced = false))
        assertFalse("a saved login without a password", EditorReveal.holdsStoredPassword(EditorDraftState(view(login.copy(password = ""))).apply { password = "typed" }, replaced = false))
    }

    @Test fun aRestoredDraftOfASavedEntryWithNotesAsks() {
        assertFalse(EditorReveal.draftShowsSecret(EditorDraftState(view(login))))
        assertTrue(EditorReveal.draftShowsSecret(EditorDraftState(view(login.copy(notes = "n")))))
        assertFalse("a new entry's draft is the person's own typing", EditorReveal.draftShowsSecret(EditorDraftState(null).apply { notes = "typed" }))
    }
}
