package com.qalsmartkeyboard.app.autofill

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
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

/** The confirmation screens of a save, a generated password and an ended save (P2, P3, D3, D7). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp", application = Application::class)
class AutofillSaveScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private val own = "com.zekeysmartkeyboard.app"
    private val cert = "AB12CD34" + "0".repeat(56)
    private val site = SearchRequester.of(RequestOrigin("com.android.chrome", null, true, "accounts.example.com"), "accounts.example.com",
        fromPlayStore = false, readOnly = false, ownPackage = own)
    private val app = SearchRequester.of(RequestOrigin("com.example.bank", cert, false, null), "Example Bank",
        fromPlayStore = false, readOnly = false, ownPackage = own)

    private fun entry(name: String = "Example") = PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = name, username = "alice", password = "old", createdAt = 1, updatedAt = 1,
    ), 1)

    private val confirmed = mutableListOf<String>()
    private var cancelled = 0
    private var regenerated = 0
    private var revealReads = 0

    private fun show(
        requester: SearchRequester = site,
        plan: SavePlan = SavePlan.Create,
        username: String = "alice@example.com",
        generated: Boolean = false,
        blocked: Int? = null,
        busy: Boolean = false,
        error: Int? = null,
    ) = compose.setContent {
        SaveConfirmationScreen(
            requester = requester, plan = plan, username = username, initialName = "example.com",
            password = { revealReads++; "hunter2!" }, generated = generated, blockedReason = blocked, busy = busy, error = error,
            onRegenerate = if (generated) ({ regenerated++ }) else null,
            onConfirm = { confirmed += it }, onCancel = { cancelled++ },
        )
    }

    @Test fun aNewSiteLoginShowsWhoAsksTheNameTheUsernameAndAMaskedPassword() {
        show()
        assertTrue(exists(str(R.string.pm_save_title)))
        assertTrue(exists(str(R.string.pm_search_site, "accounts.example.com")))
        assertTrue(exists(str(R.string.pm_save_create_body)))
        assertTrue(exists("alice@example.com"))
        assertFalse("the password is not in the screen", exists("hunter2!"))
        assertEquals("and was not even read", 0, revealReads)
        assertEquals(1, compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
    }

    @Test fun theEyeRevealsAndHidesThePassword() {
        show()
        compose.onNodeWithContentDescription(str(R.string.pm_show_password)).performClick()
        assertTrue(exists("hunter2!"))
        compose.onNodeWithContentDescription(str(R.string.pm_hide_password)).performClick()
        assertFalse(exists("hunter2!"))
    }

    @Test fun savingNeedsATapAndSendsTheEditedName() {
        show()
        assertEquals(emptyList<String>(), confirmed)
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("My bank")
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        assertEquals(listOf("My bank"), confirmed)
    }

    @Test fun notNowCancels() {
        show()
        compose.onNodeWithText(str(R.string.pm_save_not_now)).performClick()
        assertEquals(1, cancelled)
        assertEquals(emptyList<String>(), confirmed)
    }

    @Test fun anAppShowsItsPackageInstallerAndCertificateStart() {
        show(requester = app)
        assertTrue(exists(str(R.string.pm_search_app_package, "com.example.bank")))
        assertTrue(exists(str(R.string.pm_search_not_from_play)))
        assertTrue(exists(str(R.string.pm_search_app_cert, "AB12CD34")))
    }

    @Test fun noUsernameSaysSo() {
        show(username = "")
        assertTrue(exists(str(R.string.pm_save_no_username)))
    }

    @Test fun anUpdateNamesTheLoginItReplacesAndOffersNoNameField() {
        show(plan = SavePlan.UpdatePassword(entry("Example Mail")))
        assertTrue(exists(str(R.string.pm_save_update_title)))
        assertTrue(exists(str(R.string.pm_save_update_body, "Example Mail")))
        assertEquals(0, compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
        compose.onNodeWithText(str(R.string.pm_save_update_confirm)).performClick()
        assertEquals(1, confirmed.size)
    }

    @Test fun addingAUsernameToTheGeneratedLoginSaysSo() {
        show(plan = SavePlan.AddUsername(entry("Example Mail")))
        assertTrue(exists(str(R.string.pm_save_add_username_title)))
        assertTrue(exists(str(R.string.pm_save_add_username_body, "Example Mail")))
        assertTrue(exists(str(R.string.pm_save_add_username_confirm)))
    }

    @Test fun aGeneratedPasswordIsMaskedCanBeRegeneratedAndIsUsedWithATap() {
        show(generated = true)
        assertTrue(exists(str(R.string.pm_gen_title)))
        assertTrue(exists(str(R.string.pm_gen_body)))
        assertFalse(exists("hunter2!"))
        compose.onNodeWithContentDescription(str(R.string.pm_show_password)).performClick()
        assertTrue(exists("hunter2!"))
        compose.onNodeWithText(str(R.string.pm_regenerate)).performClick()
        assertEquals(1, regenerated)
        assertFalse("regenerating hides the new password again", exists("hunter2!"))
        compose.onNodeWithText(str(R.string.pm_gen_use)).performClick()
        assertEquals(1, confirmed.size)
    }

    @Test fun aReadOnlyVaultShowsTheReasonAndCannotSave() {
        show(blocked = R.string.pm_ro_save_blocked)
        assertTrue(exists(str(R.string.pm_ro_save_blocked)))
        compose.onNodeWithText(str(R.string.pm_save)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.pm_save_not_now)).assertIsEnabled()
    }

    @Test fun whileSavingNothingCanBeTappedTwiceAndAnErrorIsShown() {
        show(busy = true, error = R.string.pm_err_entry_too_large)
        compose.onNodeWithText(str(R.string.pm_save)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.pm_save_not_now)).assertIsNotEnabled()
        assertTrue(exists(str(R.string.pm_err_entry_too_large)))
    }

    @Test fun anEndedSaveSaysSoAndCanBeClosed() {
        var closed = 0
        compose.setContent { SaveEndedScreen(R.string.pm_save_gone) { closed++ } }
        assertTrue(exists(str(R.string.pm_save_gone)))
        compose.onNodeWithText(str(R.string.pm_save_close)).performClick()
        assertEquals(1, closed)
    }
}
