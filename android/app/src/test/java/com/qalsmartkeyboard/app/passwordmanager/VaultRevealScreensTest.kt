package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * True when [secret] appears anywhere in the semantics tree, merged or not: as text, as a text field's text, or in a
 * content or state description. A value that was never composed cannot be in it.
 */
internal fun SemanticsNodeInteractionsProvider.secretInSemantics(secret: String): Boolean = listOf(false, true).any { unmerged ->
    onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = unmerged).fetchSemanticsNodes().any { node ->
        val c = node.config
        listOfNotNull(
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            c.getOrNull(SemanticsProperties.EditableText)?.text,
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.StateDescription),
        ).any { it.contains(secret) }
    }
}

/**
 * U5.2 on the screens themselves, with the real [FreshUnlockRevealGate] on a controlled clock and a fake prompt: the detail
 * screen's password, notes and secure note, its Edit button, and the edit form's password eye.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultRevealScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var now = 10_000_000L
    private val moment = VaultUnlockMoment { now }.also { it.mark() }
    private val prompt = FakeRevealPrompt()
    private val gate = FreshUnlockRevealGate(moment, prompt)

    private val password = "Xk9!mQ2#vLp4ZrT8"
    private val notes = "branch 4411"
    private val secureNoteText = "door code 7781"

    private fun str(id: Int) = compose.activity.getString(id)
    private fun after(minutes: Int, seconds: Int) { now += minutes * 60_000L + seconds * 1_000L }
    private fun click(description: Int) = compose.onNodeWithContentDescription(str(description)).performClick()
    private fun succeed() { compose.runOnUiThread { prompt.succeed() }; compose.waitForIdle() }
    private fun fail(why: RevealPromptFailure) { compose.runOnUiThread { prompt.fail(why) }; compose.waitForIdle() }

    /** The person leaves the app (ON_STOP) and comes back to the same screen. */
    private fun leaveAndReturn() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    private fun entry(notes: String = "", secureNote: String = "", kind: VaultEntryPayload.Kind = VaultEntryPayload.Kind.LOGIN) =
        PasswordVaultRepository.EntryView(
            UUID.randomUUID(),
            VaultEntryPayload(kind = kind, websiteName = "Bank", username = "alice", password = if (kind == VaultEntryPayload.Kind.LOGIN) password else "",
                notes = notes, secureNote = secureNote, createdAt = 1, updatedAt = 1),
            1,
        )

    private var edits = 0

    private fun detail(e: PasswordVaultRepository.EntryView) {
        compose.setContent { CredentialDetailScreen(e, {}, { edits++ }, {}, {}, revealGate = gate) }
        compose.waitForIdle()
    }

    // ------------------------------------------------------------------ the detail screen

    @Test fun fourMinutesFiftyNineAfterTheUnlockThePasswordShowsAtOnce() {
        detail(entry())
        after(4, 59)
        click(R.string.pm_reveal_password)
        assertEquals(0, prompt.shown)
        assertTrue(compose.secretInSemantics(password))
    }

    @Test fun fiveMinutesOneAsksAndNothingSecretIsInTheTreeBeforeSuccess() {
        detail(entry())
        after(5, 1)
        click(R.string.pm_reveal_password)
        assertEquals(1, prompt.shown)
        assertFalse("not composed while the prompt is open", compose.secretInSemantics(password))
        succeed()
        assertTrue(compose.secretInSemantics(password))
    }

    @Test fun aCancelledOrFailedPromptKeepsThePasswordHidden() {
        detail(entry())
        after(5, 1)
        click(R.string.pm_reveal_password)
        fail(RevealPromptFailure.CANCELLED)
        assertFalse(compose.secretInSemantics(password))
        click(R.string.pm_reveal_password)
        fail(RevealPromptFailure.ERROR)
        assertFalse(compose.secretInSemantics(password))
        assertEquals(2, prompt.shown)
        // Still offered: the eye says "show", not "hide".
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).assertExists()
    }

    @Test fun hidingNeedsNoPromptAndTakesTheValueOutOfTheTree() {
        detail(entry())
        after(5, 1)
        click(R.string.pm_reveal_password)
        succeed()
        after(30, 0)
        click(R.string.pm_hide_password)
        assertEquals("hiding never asks", 1, prompt.shown)
        assertFalse(compose.secretInSemantics(password))
    }

    @Test fun aSuccessfulPromptRestartsTheFiveMinutesForTheNextReveal() {
        detail(entry(notes = notes))
        after(5, 1)
        click(R.string.pm_reveal_password)
        succeed()
        after(4, 59)
        click(R.string.pm_reveal_notes)
        assertEquals(1, prompt.shown)
        assertTrue(compose.secretInSemantics(notes))
    }

    @Test fun aLockedVaultShowsNothingAndDoesNotPrompt() {
        detail(entry())
        compose.runOnUiThread { moment.clear() }
        click(R.string.pm_reveal_password)
        assertEquals(0, prompt.shown)
        assertFalse(compose.secretInSemantics(password))
    }

    @Test fun notesAndASecureNoteAreGatedLikeThePassword() {
        detail(entry(notes = notes))
        after(5, 1)
        click(R.string.pm_reveal_notes)
        assertEquals(1, prompt.shown)
        assertFalse(compose.secretInSemantics(notes))
        succeed()
        assertTrue(compose.secretInSemantics(notes))
    }

    @Test fun aSecureNoteIsGated() {
        detail(entry(secureNote = secureNoteText, kind = VaultEntryPayload.Kind.SECURE_NOTE))
        after(5, 1)
        click(R.string.pm_reveal_secure_note)
        assertEquals(1, prompt.shown)
        assertFalse(compose.secretInSemantics(secureNoteText))
        fail(RevealPromptFailure.CANCELLED)
        assertFalse(compose.secretInSemantics(secureNoteText))
    }

    // ------------------------------------------------------------------ leaving the app hides what was shown

    @Test fun leavingTheAppHidesThePasswordAndTheNotesAndComingBackAsksTheGateAgain() {
        detail(entry(notes = notes))
        click(R.string.pm_reveal_password)
        click(R.string.pm_reveal_notes)
        assertTrue(compose.secretInSemantics(password))
        assertTrue(compose.secretInSemantics(notes))
        leaveAndReturn()
        assertFalse("hidden on return", compose.secretInSemantics(password))
        assertFalse("hidden on return", compose.secretInSemantics(notes))
        // Past the window, showing it again needs a fresh prompt.
        after(5, 1)
        click(R.string.pm_reveal_password)
        assertEquals(1, prompt.shown)
        assertFalse(compose.secretInSemantics(password))
        succeed()
        assertTrue(compose.secretInSemantics(password))
    }

    @Test fun withinTheWindowTheGateShowsItAgainAtOnceAfterReturning() {
        detail(entry())
        click(R.string.pm_reveal_password)
        leaveAndReturn()
        assertFalse(compose.secretInSemantics(password))
        after(1, 0)
        click(R.string.pm_reveal_password)
        assertEquals(0, prompt.shown)
        assertTrue(compose.secretInSemantics(password))
    }

    @Test fun leavingTheAppHidesASecureNote() {
        detail(entry(secureNote = secureNoteText, kind = VaultEntryPayload.Kind.SECURE_NOTE))
        click(R.string.pm_reveal_secure_note)
        assertTrue(compose.secretInSemantics(secureNoteText))
        leaveAndReturn()
        assertFalse(compose.secretInSemantics(secureNoteText))
        after(5, 1)
        click(R.string.pm_reveal_secure_note)
        assertEquals(1, prompt.shown)
    }

    @Test fun aShownPasswordStaysShownWhileThePersonIsLookingAtIt() {
        detail(entry())
        click(R.string.pm_reveal_password)
        after(60, 0)
        compose.mainClock.advanceTimeBy(60 * 60_000L)
        compose.waitForIdle()
        assertTrue("no timer hides it while the app is in front", compose.secretInSemantics(password))
    }

    // ------------------------------------------------------------------ Edit (the form shows notes as text)

    @Test fun editAsksFirstWhenTheFormWouldShowHiddenNotes() {
        detail(entry(notes = notes))
        after(5, 1)
        click(R.string.pm_edit)
        assertEquals(1, prompt.shown)
        assertEquals("the form does not open before the prompt succeeds", 0, edits)
        fail(RevealPromptFailure.CANCELLED)
        assertEquals(0, edits)
        click(R.string.pm_edit)
        succeed()
        assertEquals(1, edits)
    }

    @Test fun editOfALoginWithoutNotesOpensAtOnce() {
        detail(entry())
        after(30, 0)
        click(R.string.pm_edit)
        assertEquals(0, prompt.shown)
        assertEquals(1, edits)
    }

    @Test fun editAfterTheNotesWereShownDoesNotAskAgain() {
        detail(entry(notes = notes))
        after(5, 1)
        click(R.string.pm_reveal_notes)
        succeed()
        after(10, 0)
        click(R.string.pm_edit)
        assertEquals(1, prompt.shown)
        assertEquals(1, edits)
    }

    // ------------------------------------------------------------------ the edit form's password eye

    private fun editor(initial: PasswordVaultRepository.EntryView?) {
        compose.setContent {
            val state = remember { EditorDraftState(initial).also { if (initial == null) it.custom = true } }
            AddCredentialScreen(state, emptyList(), false, false, emptyList(), false, { "Gen-3rated!Pw42" }, PasswordGenerator.Options(), {}, {}, {}, { _, _ -> },
                revealGate = gate)
        }
        compose.waitForIdle()
    }

    private val passwordField get() = compose.onAllNodes(hasSetTextAction())[4]

    @Test fun theFormsEyeAsksForTheSavedPasswordAndHidesItUntilSuccess() {
        editor(entry())
        assertFalse("the saved password is masked in the form", compose.secretInSemantics(password))
        after(5, 1)
        click(R.string.pm_show_password)
        assertEquals(1, prompt.shown)
        assertFalse(compose.secretInSemantics(password))
        fail(RevealPromptFailure.CANCELLED)
        assertFalse(compose.secretInSemantics(password))
        click(R.string.pm_show_password)
        succeed()
        assertTrue(compose.secretInSemantics(password))
        click(R.string.pm_hide_password)
        assertEquals("hiding never asks", 2, prompt.shown)
        assertFalse(compose.secretInSemantics(password))
    }

    @Test fun theFormsEyeShowsTheSavedPasswordAtOnceRightAfterTheUnlock() {
        editor(entry())
        after(4, 59)
        click(R.string.pm_show_password)
        assertEquals(0, prompt.shown)
        assertTrue(compose.secretInSemantics(password))
    }

    @Test fun aPasswordTypedAfterEmptyingTheFieldShowsWithoutAPrompt() {
        editor(entry())
        after(5, 1)
        passwordField.performTextReplacement("")
        passwordField.performTextReplacement("brand-new-pw")
        click(R.string.pm_show_password)
        assertEquals(0, prompt.shown)
        assertTrue(compose.secretInSemantics("brand-new-pw"))
    }

    @Test fun aGeneratedPasswordShowsWithoutAPrompt() {
        editor(entry())
        after(5, 1)
        compose.onNodeWithText(str(R.string.pm_generate_password)).performClick()
        compose.onNodeWithText(str(R.string.pm_use_this_password)).performClick()
        compose.waitForIdle()
        click(R.string.pm_show_password)
        assertEquals(0, prompt.shown)
        assertTrue(compose.secretInSemantics("Gen-3rated!Pw42"))
    }

    @Test fun aNewLoginsPasswordIsNeverGated() {
        editor(null)
        after(30, 0)
        passwordField.performTextReplacement("typed-pw")
        click(R.string.pm_show_password)
        assertEquals(0, prompt.shown)
        assertTrue(compose.secretInSemantics("typed-pw"))
    }

    @Test fun leavingTheAppHidesTheFormsPasswordAndShowingItAgainAsksTheGate() {
        editor(entry())
        click(R.string.pm_show_password)
        assertTrue(compose.secretInSemantics(password))
        leaveAndReturn()
        assertFalse(compose.secretInSemantics(password))
        after(5, 1)
        click(R.string.pm_show_password)
        assertEquals(1, prompt.shown)
        assertFalse(compose.secretInSemantics(password))
    }
}
