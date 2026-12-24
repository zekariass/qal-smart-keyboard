package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.privacy.PrivacyRig
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * U5.2 through the real host and repository: the unlock moment comes from the repository (its monotonic clock is the
 * test's), and the host hands the gate to the detail screen, the edit form and the restored draft.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class PasswordManagerHostRevealTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
    private val rig = PrivacyRig()
    private val server = FakeVaultServer()
    private var elapsed = 50_000_000L
    private val prompt = FakeRevealPrompt()

    private val secret = "secret-1-Zq"
    private val notes = "branch 4411"

    @Before fun setUp() {
        rig.start()
        rig.route = server::dispatch
    }

    @After fun tearDown() {
        rig.stop()
    }

    private fun str(id: Int) = compose.activity.getString(id)
    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (!condition()) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeByFrame()
            if (condition()) return
            Thread.sleep(10)
            if (System.nanoTime() > end) throw AssertionError("Condition still not satisfied after $timeoutMs ms")
        }
    }

    private fun vault(beforeHost: suspend (PasswordVaultRepository) -> Unit = {}): PasswordVaultRepository {
        val repo = PasswordVaultRepository(compose.activity, rig.clients.api(::PasswordVaultApi),
            rig.clients.api(::PasswordWebsiteCatalogApi), "Test", accountId = { "user-a" }, elapsedClock = { elapsed })
        runBlocking {
            repo.createVault("correct horse battery".toCharArray())
            repo.saveEntry(VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Bank", username = "alice",
                password = secret, notes = notes, createdAt = 1, updatedAt = 1))
            beforeHost(repo)
        }
        return repo
    }

    private fun host(repo: PasswordVaultRepository, withPrompt: Boolean = true) {
        compose.setContent {
            // The master-password step in a popup: Robolectric never idles with a text field in a dialog window.
            CompositionLocalProvider(LocalRevealDialogAsPopup provides true) {
                PasswordManagerHost(repo, AccountStatus.Registered, onSignIn = {}, onBack = {}, revealPrompt = if (withPrompt) prompt else null)
            }
        }
    }

    private fun openDetail(repo: PasswordVaultRepository) {
        host(repo)
        waitFor { shown("Bank") }
        compose.onNodeWithText("Bank").performClick()
        waitFor { shown(str(R.string.pm_delete)) }
    }

    @Test fun theDetailAsksFiveMinutesAfterTheUnlockAndShowsOnlyAfterSuccess() {
        val repo = vault()
        openDetail(repo)
        elapsed += 4 * 60_000L + 59_000L
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        waitFor { compose.secretInSemantics(secret) }
        assertEquals(0, prompt.shown)
        compose.onNodeWithContentDescription(str(R.string.pm_hide_password)).performClick()
        waitFor { !compose.secretInSemantics(secret) }

        elapsed += 2_000L // 5:01
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        waitFor { prompt.isOpen }
        assertFalse(compose.secretInSemantics(secret))
        compose.runOnUiThread { prompt.succeed() }
        waitFor { compose.secretInSemantics(secret) }
        assertEquals(1, prompt.shown)
    }

    @Test fun editAsksWhenTheFormWouldShowHiddenNotes() {
        val repo = vault()
        openDetail(repo)
        elapsed += 5 * 60_000L + 1_000L
        compose.onNodeWithContentDescription(str(R.string.pm_edit)).performClick()
        waitFor { prompt.isOpen }
        assertFalse("the form is not open", shown(str(R.string.pm_save)))
        compose.runOnUiThread { prompt.fail(RevealPromptFailure.CANCELLED) }
        waitFor { shown(str(R.string.pm_delete)) }
        assertFalse(compose.secretInSemantics(notes))

        compose.onNodeWithContentDescription(str(R.string.pm_edit)).performClick()
        waitFor { prompt.isOpen }
        compose.runOnUiThread { prompt.succeed() }
        waitFor { shown(str(R.string.pm_save)) }
        waitFor { compose.secretInSemantics(notes) }
    }

    @Test fun aRestoredDraftOfAnEntryWithNotesWaitsForThePrompt() {
        val repo = vault { r ->
            val editor = EditorDraftState(r.entries().single()).apply { username = "alice-2" }
            r.sealDraft(ENTRY_DRAFT_NAME, editor.toJson())
        }
        elapsed += 6 * 60_000L
        host(repo)
        waitFor { prompt.isOpen }
        assertFalse("the form waits for the prompt", shown(str(R.string.pm_save)))
        assertFalse(compose.secretInSemantics(notes))
        compose.runOnUiThread { prompt.succeed() }
        waitFor { shown(str(R.string.pm_save)) }
        waitFor { compose.secretInSemantics("alice-2") }
    }

    // ------------------------------------------------------------------ U5.2b: no screen lock, no biometric

    private val master = "correct horse battery"

    /** No fake prompt: the test activity is no FragmentActivity, so no system prompt can be shown (like a phone without a screen lock). */
    private fun openDetailWithoutScreenLock(repo: PasswordVaultRepository) {
        host(repo, withPrompt = false)
        waitFor { shown("Bank") }
        compose.onNodeWithText("Bank").performClick()
        waitFor { shown(str(R.string.pm_delete)) }
        elapsed += 10 * 60_000L
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        waitFor { shown(str(R.string.pm_reveal_pw_title)) }
    }

    private fun typeMasterPassword(text: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        compose.onNodeWithText(str(R.string.pm_reveal_pw_confirm)).performClick()
    }

    @Test fun withoutAScreenLockTheMasterPasswordShowsItAndAWrongOneDoesNot() {
        val repo = vault()
        openDetailWithoutScreenLock(repo)
        assertFalse(compose.secretInSemantics(secret))
        assertFalse("the old snackbar is gone", shown("lock the vault and unlock it again"))

        typeMasterPassword("not the password")
        waitFor { shown(str(R.string.pm_err_wrong_password)) }
        assertFalse(compose.secretInSemantics(secret))
        assertTrue("the dialog stays open for another try", shown(str(R.string.pm_reveal_pw_title)))
        assertTrue(repo.isUnlocked())
        assertFalse("a wrong password does not restart the window", repo.unlockMoment.isFresh())

        typeMasterPassword(master)
        waitFor { compose.secretInSemantics(secret) }
        assertFalse(shown(str(R.string.pm_reveal_pw_title)))
        assertTrue("the right password restarts the five minutes", repo.unlockMoment.isFresh())
        assertTrue(repo.isUnlocked())
    }

    @Test fun cancellingThePasswordKeepsItHiddenAndForgetsWhatWasTyped() {
        val repo = vault()
        openDetailWithoutScreenLock(repo)
        compose.onNode(hasSetTextAction()).performTextReplacement("half-typed")
        compose.onNodeWithText(str(R.string.pm_cancel)).performClick()
        waitFor { !shown(str(R.string.pm_reveal_pw_title)) }
        assertFalse(compose.secretInSemantics(secret))

        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        waitFor { shown(str(R.string.pm_reveal_pw_title)) }
        compose.onNodeWithText(str(R.string.pm_reveal_pw_confirm)).assertIsNotEnabled()
        assertFalse("the field starts empty again", compose.secretInSemantics("half-typed"))
    }

    @Test fun aLockWhileTheDialogIsOpenClosesItAndShowsNothing() {
        val repo = vault()
        openDetailWithoutScreenLock(repo)
        compose.runOnUiThread { repo.lock() }
        waitFor { !shown(str(R.string.pm_reveal_pw_title)) }
        assertFalse(compose.secretInSemantics(secret))
        assertFalse(repo.isUnlocked())
    }

    @Test fun checkingTheMasterPasswordChangesNeitherTheLockNorTheUnlockMoment() {
        val repo = vault()
        elapsed += 6 * 60_000L
        runBlocking {
            assertFalse(repo.verifyMasterPassword("not the password".toCharArray()))
            assertTrue(repo.isUnlocked())
            assertFalse(repo.unlockMoment.isFresh())
            assertTrue(repo.verifyMasterPassword(master.toCharArray()))
        }
        assertTrue(repo.isUnlocked())
        assertFalse("only the gate restarts the window, after a right password", repo.unlockMoment.isFresh())
        assertTrue(repo.unlockMoment.isSet)
    }
}
