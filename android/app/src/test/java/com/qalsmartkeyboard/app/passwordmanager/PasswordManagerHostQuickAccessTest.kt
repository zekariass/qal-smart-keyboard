package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.privacy.PrivacyRig
import com.qalsmartkeyboard.data.passwordvault.CachedCatalogue
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.LocalVaultStore
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * Package D2 through the real host, repository and a fake server: getting a password out fast (R3-05), a form draft that
 * survives rotation and lock (R3-04), the list's search and sync (R3-08, R3-12), the start screen (R3-09), the older-vault
 * import and the recovery key as a file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class PasswordManagerHostQuickAccessTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
    private val rig = PrivacyRig()
    private val server = FakeVaultServer()
    private var account: String? = "user-a"
    private val pw = "correct horse battery"

    @Before fun setUp() {
        rig.start()
        rig.route = server::dispatch
    }

    @After fun tearDown() {
        rig.stop()
    }

    // ------------------------------------------------------------------ helpers

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private fun otherDevice(name: String): Context = object : ContextWrapper(compose.activity) {
        override fun getNoBackupFilesDir(): File = File(compose.activity.filesDir, "devices/$name").also { it.mkdirs() }
    }

    private fun offlineAware(client: okhttp3.Call.Factory) = okhttp3.Call.Factory { request ->
        if (!server.offline) client.newCall(request)
        else client.newCall(request.newBuilder().url(request.url.newBuilder().host("127.0.0.1").port(1).build()).build())
    }

    private fun repo(context: Context? = null, name: String = "Test") = PasswordVaultRepository(
        context ?: compose.activity,
        rig.clients.api { base, client -> PasswordVaultApi(base, offlineAware(client)) },
        rig.clients.api(::PasswordWebsiteCatalogApi), name, accountId = { account },
    )

    private fun login(site: String, password: String = "secret-1", username: String = "alice", favourite: Boolean = false) = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = site, username = username, password = password, favourite = favourite, createdAt = 1, updatedAt = 1,
    )

    private fun showHost(repository: PasswordVaultRepository) {
        compose.setContent { PasswordManagerHost(repository, AccountStatus.Registered, onSignIn = {}, onBack = {}) }
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun hasDescription(text: String) = compose.onAllNodesWithContentDescription(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String = "condition", timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (!condition()) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeByFrame()
            if (condition()) return
            Thread.sleep(10)
            if (System.nanoTime() > end) throw AssertionError("Still waiting for $what after $timeoutMs ms")
        }
    }
    private fun waitText(text: String) = waitFor("the text \"$text\"") { shown(text) }
    private fun waitGone(text: String) = waitFor("the text \"$text\" to go away") { !shown(text) }
    private fun waitDescription(text: String) = waitFor("the description \"$text\"") { hasDescription(text) }

    /**
     * The edit form is gone. Waiting for the entry's "Show password" alone is not enough: the form's password field has a
     * toggle with the same description. The form closes only after a save was written; while it runs the button reads
     * "Saving…", so neither label nor the form's header may be left.
     */
    private fun waitForTheEditFormToClose() = waitFor("the edit form to close") {
        !shown(str(R.string.pm_edit_credential)) && !shown(str(R.string.pm_save)) && !shown(str(R.string.pm_saving))
    }
    private fun click(text: String) = compose.onNodeWithText(text).performClick()
    private fun field(index: Int) = compose.onAllNodes(hasSetTextAction())[index]
    private fun back() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    private val clipboard get() = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private fun clip() = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()

    /** The activity's own device: a vault created and left open, with the given sites saved. */
    private fun openVaultWith(vararg payloads: VaultEntryPayload): PasswordVaultRepository {
        val repository = repo()
        runBlocking {
            repository.createVault(pw.toCharArray())
            payloads.forEach { repository.saveEntry(it) }
        }
        return repository
    }

    private fun lockedDeviceWithEntry(site: String = "Gmail"): PasswordVaultRepository {
        val seed = repo(otherDevice("seed"), "Seed")
        runBlocking { seed.createVault(pw.toCharArray()); seed.saveEntry(login(site)); seed.syncNow() }
        val repository = repo()
        runBlocking {
            assertEquals(UnlockResult.Success, repository.unlockVault(pw.toCharArray()))
            repository.syncNow()
        }
        repository.lock()
        return repository
    }

    private fun dismissAutofillOffer() {
        if (shown(str(R.string.pm_autofill_prompt_title))) compose.onAllNodesWithText(str(R.string.pm_cancel)).onLast().performClick()
        waitGone(str(R.string.pm_autofill_prompt_title))
    }

    private fun plainTextOnDisk(secret: String): List<File> =
        File(compose.activity.noBackupFilesDir, "password-vault").walkTopDown().filter { it.isFile && secret in it.readText() }.toList()

    // ------------------------------------------------------------------ R3-05: one tap from the list

    @Test fun aRowCopiesItsPasswordInOneTapAndTheScreenConfirmsIt() {
        val repository = openVaultWith(login("Gmail"), login("Netflix", "n-secret"))
        showHost(repository)
        waitText("Netflix")
        compose.onNodeWithContentDescription(str(R.string.pm_copy_password_for, "Netflix")).performClick()
        assertEquals("n-secret", clip())
        assertTrue("flagged sensitive so the system hides the preview", clipboard.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        waitText(str(R.string.pm_copied_sensitive, 45))
    }

    @Test fun theUserNameCopiesFromTheRowMenuWithAPlainConfirmation() {
        val repository = openVaultWith(login("Gmail", username = "alice@example.com"))
        showHost(repository)
        waitText("Gmail")
        compose.onNodeWithText("Gmail").performTouchInput { longClick() }
        click(str(R.string.pm_copy_username))
        assertEquals("alice@example.com", clip())
        waitText(str(R.string.pm_copied))
    }

    @Test fun enterOnTheKeyboardUnlocksTheVault() {
        val repository = lockedDeviceWithEntry()
        showHost(repository)
        waitText(str(R.string.pm_unlock_title))
        field(0).performTextReplacement(pw)
        field(0).performImeAction()
        waitText("Gmail")
        assertTrue(repository.isUnlocked())
    }

    @Test fun theUnlockScreenOffersThePasswordAndForgotAndNoFingerprintWithoutEnrolment() {
        val repository = lockedDeviceWithEntry()
        showHost(repository)
        waitText(str(R.string.pm_unlock_title))
        assertTrue(shown(str(R.string.pmu_unlock_promise)))
        assertTrue(shown(str(R.string.pm_master_password)))
        assertTrue(shown(str(R.string.pm_forgot_password)))
        // The recovery key lives behind "Forgot...", not beside the password.
        assertFalse(shown(str(R.string.pm_recovery_key)))
        assertFalse(shown("Biometric"))
        assertFalse(shown(str(R.string.pm_unlock_biometric)))
        click(str(R.string.pm_forgot_password))
        assertTrue(shown(str(R.string.pm_recovery_key)))
    }

    // ------------------------------------------------------------------ R3-12: the search stays while an entry is open

    @Test fun theSearchAndTheChipSurviveOpeningAnEntryAndComingBack() {
        val repository = openVaultWith(login("Gmail"), login("Netflix", favourite = true), login("Bank"))
        showHost(repository)
        waitText("Netflix")
        field(0).performTextReplacement("net")
        waitFor { !shown("Gmail") }
        click("Netflix")
        waitDescription(str(R.string.pm_reveal_password))
        back()
        waitText("Netflix")
        compose.onNode(hasSetTextAction() and hasText("net")).assertExists()
        assertFalse("the list is still filtered", shown("Gmail"))
    }

    // ------------------------------------------------------------------ R3-04: the form is not lost

    private fun openNewCustomForm(repository: PasswordVaultRepository) {
        showHost(repository)
        waitText(str(R.string.pm_add_password))
        compose.onNodeWithText(str(R.string.pm_add_password)).performClick()
        waitText(str(R.string.pm_choose_website))
        click(str(R.string.pm_add_custom_website))
        waitText(str(R.string.pm_website_name))
    }

    private fun typeRouterForm() {
        field(0).performTextReplacement("Router")
        field(4).performTextReplacement("wifi-pass-1")
    }

    @Test fun whatIsTypedSurvivesARotation() {
        val repository = openVaultWith(login("Gmail"))
        openNewCustomForm(repository)
        typeRouterForm()

        compose.activityRule.scenario.recreate()
        showHost(repository)
        waitText(str(R.string.pm_website_name))
        compose.onNode(hasSetTextAction() and hasText("Router")).assertExists()
    }

    @Test fun aLockSealsTheFormWithTheVaultKeyAndTheNextUnlockBringsItBack() {
        val repository = lockedDeviceWithEntry()
        runBlocking { assertEquals(UnlockResult.Success, repository.unlockVault(pw.toCharArray())) }
        openNewCustomForm(repository)
        typeRouterForm()
        compose.mainClock.advanceTimeBy(1_000)
        waitFor("the sealed draft") { runBlocking { repository.openDraft(ENTRY_DRAFT_NAME) } != null }

        assertTrue("no plain password on disk", plainTextOnDisk("wifi-pass-1").isEmpty())
        assertTrue("no plain name on disk", plainTextOnDisk("Router").isEmpty())

        compose.runOnUiThread { repository.lock() }
        waitText(str(R.string.pm_unlock_title))
        assertFalse("nothing typed stays on a locked screen", shown("Router"))
        field(0).performTextReplacement(pw)
        click(str(R.string.pm_unlock))
        waitText(str(R.string.pm_website_name))
        compose.onNode(hasSetTextAction() and hasText("Router")).assertExists()
        waitText(str(R.string.pm_draft_restored))
        dismissAutofillOffer()
    }

    @Test fun backWithTypedTextAsksAndDiscardingClearsTheSealedCopy() {
        val repository = openVaultWith(login("Gmail"))
        openNewCustomForm(repository)
        typeRouterForm()
        compose.mainClock.advanceTimeBy(1_000)
        waitFor("the sealed draft") { runBlocking { repository.openDraft(ENTRY_DRAFT_NAME) } != null }

        back()
        waitText(str(R.string.pm_discard_changes_title))
        compose.onAllNodesWithText(str(R.string.pm_cancel)).onLast().performClick()
        waitGone(str(R.string.pm_discard_changes_title))
        assertTrue("still in the form", shown(str(R.string.pm_website_name)))

        back()
        waitText(str(R.string.pm_discard_changes_title))
        click(str(R.string.pm_discard))
        waitText("Gmail")
        assertNull("the sealed copy is gone", runBlocking { repository.openDraft(ENTRY_DRAFT_NAME) })
        assertFalse(shown(str(R.string.pm_website_name)))
    }

    @Test fun backFromAnUntouchedFormGoesToThePickerThenToTheList() {
        val repository = openVaultWith(login("Gmail"))
        openNewCustomForm(repository)
        back()
        waitText(str(R.string.pm_choose_website))
        assertFalse("nothing to discard, so no question", shown(str(R.string.pm_discard_changes_title)))
        back()
        waitText("Gmail")
        assertFalse(shown(str(R.string.pm_choose_website)))
    }

    @Test fun backFromAnEditReturnsToTheEntryAndSavingLandsThereToo() {
        val repository = openVaultWith(login("Gmail"))
        showHost(repository)
        waitText("Gmail")
        click("Gmail")
        waitDescription(str(R.string.pm_reveal_password))
        compose.onNodeWithContentDescription(str(R.string.pm_edit)).performClick()
        waitText(str(R.string.pm_edit_credential))
        back()
        waitForTheEditFormToClose()
        waitDescription(str(R.string.pm_reveal_password))
        assertFalse("back from an edit goes to the entry, not the list", shown(str(R.string.pm_edit_credential)))

        compose.onNodeWithContentDescription(str(R.string.pm_edit)).performClick()
        waitText(str(R.string.pm_edit_credential))
        field(4).performTextReplacement("changed-secret")
        click(str(R.string.pm_save))
        waitForTheEditFormToClose()
        waitDescription(str(R.string.pm_reveal_password))
        assertEquals("changed-secret", runBlocking { repository.entries() }.single().payload.password)
        assertNull("saving clears the sealed copy", runBlocking { repository.openDraft(ENTRY_DRAFT_NAME) })
    }

    // ------------------------------------------------------------------ R3-20: detail

    @Test fun theStarInTheDetailHeaderMakesAFavouriteWithoutTheEditForm() {
        val repository = openVaultWith(login("Gmail"))
        showHost(repository)
        waitText("Gmail")
        click("Gmail")
        waitDescription(str(R.string.pm_add_favourite))
        compose.onNodeWithContentDescription(str(R.string.pm_add_favourite)).performClick()
        waitDescription(str(R.string.pm_remove_favourite))
        assertTrue(runBlocking { repository.entries() }.single().payload.favourite)
    }

    // ------------------------------------------------------------------ R3-09: the start screen

    @Test fun anAccountThatHasAVaultOnTheServerIsOfferedOnlyUnlock() {
        runBlocking { repo(otherDevice("seed"), "Seed").createVault(pw.toCharArray()) }
        showHost(repo())
        waitText(str(R.string.pm_unlock_existing))
        assertFalse(shown(str(R.string.pm_create_vault)))
        assertTrue(shown(str(R.string.pm_start_has_vault_body)))
    }

    @Test fun anAccountWithoutAVaultIsOfferedOnlyCreate() {
        showHost(repo())
        waitText(str(R.string.pm_create_vault))
        assertFalse(shown(str(R.string.pm_unlock_existing)))
    }

    @Test fun whenTheServerCannotBeAskedBothAreOfferedWithANoteAndCheckAgainWorks() {
        server.offline = true
        showHost(repo())
        waitText(str(R.string.pm_unlock_existing))
        assertTrue(shown(str(R.string.pm_create_vault)))
        assertTrue(shown(str(R.string.pm_start_unknown_body)))
        server.offline = false
        click(str(R.string.pm_check_again))
        waitText(str(R.string.pm_create_vault))
        waitGone(str(R.string.pm_unlock_existing))
    }

    @Test fun backFromUnlockWithNoVaultOnThisPhoneReturnsToTheStartScreen() {
        runBlocking { repo(otherDevice("seed"), "Seed").createVault(pw.toCharArray()) }
        showHost(repo())
        waitText(str(R.string.pm_unlock_existing))
        click(str(R.string.pm_unlock_existing))
        waitText(str(R.string.pm_unlock_title))
        back()
        waitText(str(R.string.pm_start_has_vault_body))
    }

    // ------------------------------------------------------------------ the cached catalogue shows at once (R3-10)

    @Test fun theWebsitePickerShowsTheSavedCatalogueEvenWhenTheServerCannotBeReached() {
        val repository = openVaultWith(login("Gmail"))
        LocalVaultStore(compose.activity).writeCatalogue(CachedCatalogue(1, listOf(
            CachedWebsite("n", "netflix", "Netflix", "https://netflix.com/", listOf("netflix.com"), "ENTERTAINMENT"),
        ), 1))
        server.offline = true
        showHost(repository)
        waitText(str(R.string.pm_add_password))
        compose.onNodeWithText(str(R.string.pm_add_password)).performClick()
        waitText(str(R.string.pm_choose_website))
        waitText("Netflix")
        assertFalse("no failure text while a saved list is shown", shown(str(R.string.pm_websites_failed)))
    }

    // ------------------------------------------------------------------ the older vault of this phone

    /** This phone's vault replaced by the account's newer one, with an entry only the old vault had. */
    private fun phoneWithAnOlderVault(): PasswordVaultRepository {
        val old = "the old master password"
        val a = repo()
        runBlocking { a.createVault(old.toCharArray()) }
        server.offline = true
        runBlocking { a.saveEntry(login("NeverUploaded", "x-1")) }
        server.offline = false
        a.lock()
        val b = repo(otherDevice("b"), "B")
        runBlocking {
            b.unlockVault(old.toCharArray())
            b.deleteVault()
            b.createVault("the second vault 1".toCharArray())
            assertEquals(UnlockResult.Success, a.unlockVault("the second vault 1".toCharArray()))
        }
        assertTrue(a.hasOrphanedVault())
        return a
    }

    @Test fun anOlderVaultOfThisPhoneCanBeImportedWithItsOwnPassword() {
        val repository = phoneWithAnOlderVault()
        showHost(repository)
        waitText(str(R.string.pm_orphan_title))
        click(str(R.string.pm_orphan_action))
        waitText(str(R.string.pm_orphan_screen_title))

        field(0).performTextReplacement("not the old password")
        click(str(R.string.pm_orphan_import))
        waitText(str(R.string.pm_err_wrong_password))
        assertTrue("nothing was lost by a wrong password", repository.hasOrphanedVault())

        field(0).performTextReplacement("the old master password")
        click(str(R.string.pm_orphan_import))
        waitText("NeverUploaded")
        waitText(resourcesPlural(R.plurals.pm_orphan_imported, 1))
        assertFalse(repository.hasOrphanedVault())
        assertFalse(shown(str(R.string.pm_orphan_title)))
        assertEquals("x-1", runBlocking { repository.entries() }.single { it.payload.websiteName == "NeverUploaded" }.payload.password)
    }

    private fun resourcesPlural(id: Int, n: Int) = compose.activity.resources.getQuantityString(id, n, n)

    @Test fun anOlderVaultCanBeDiscardedAfterAConfirmation() {
        val repository = phoneWithAnOlderVault()
        showHost(repository)
        waitText(str(R.string.pm_orphan_title))
        click(str(R.string.pm_orphan_action))
        waitText(str(R.string.pm_orphan_screen_title))
        click(str(R.string.pm_orphan_discard))
        waitText(str(R.string.pm_orphan_discard_title))
        assertTrue("still there until confirmed", repository.hasOrphanedVault())
        compose.onAllNodesWithText(str(R.string.pm_orphan_discard_confirm)).onLast().performClick()
        waitText(str(R.string.pm_orphan_discarded))
        assertFalse(repository.hasOrphanedVault())
        assertTrue(runBlocking { repository.entries() }.none { it.payload.websiteName == "NeverUploaded" })
    }

    @Test fun noBannerWhenThereIsNoOlderVault() {
        val repository = openVaultWith(login("Gmail"))
        showHost(repository)
        waitText("Gmail")
        assertFalse(shown(str(R.string.pm_orphan_title)))
    }

    // ------------------------------------------------------------------ the recovery key as a file

    private fun reachTheRecoveryKeyScreen(repository: PasswordVaultRepository): String {
        waitText(str(R.string.pm_create_vault))
        click(str(R.string.pm_create_vault))
        waitText(str(R.string.pm_setup_title))
        field(0).performTextReplacement(pw)
        field(1).performTextReplacement(pw)
        click(str(R.string.pm_continue))
        waitText(str(R.string.pm_create_key_title))
        return repository.preparedRecoveryKey()!!
    }

    private class FakePicker(private val answer: Uri?) : ActivityResultRegistry() {
        val launched = mutableListOf<Any?>()
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += input
            dispatchResult(requestCode, answer)
        }
    }

    private fun showHostWithPicker(repository: PasswordVaultRepository, picker: ActivityResultRegistry) {
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = picker }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                PasswordManagerHost(repository, AccountStatus.Registered, onSignIn = {}, onBack = {})
            }
        }
    }

    @Test fun theRecoveryKeyIsSavedToTheChosenDocumentAfterAWarning() {
        val target = File.createTempFile("zekey-key", ".txt")
        val picker = FakePicker(Uri.fromFile(target))
        val repository = repo()
        showHostWithPicker(repository, picker)
        val key = reachTheRecoveryKeyScreen(repository)

        click(str(R.string.pm_save_key_file))
        waitText(str(R.string.pm_save_key_file_title))
        assertTrue("the warning says the file is the key", shown(str(R.string.pm_save_key_file_body)))
        assertTrue("the picker is not opened before the warning is accepted", picker.launched.isEmpty())

        click(str(R.string.pm_save_key_file_confirm))
        waitFor { picker.launched.isNotEmpty() && target.length() > 0 }
        assertEquals(listOf<Any?>(RecoveryKeyFile.SUGGESTED_NAME), picker.launched)
        assertTrue(target.readText().contains(key))
        waitText(str(R.string.pm_key_file_saved))
        assertTrue("the vault still exists only after the key is confirmed", server.calls["POST /me/password-vault"] == null)
    }

    @Test fun cancellingThePickerWritesNothingAndKeepsTheKeyOnScreen() {
        val picker = FakePicker(null)
        val repository = repo()
        showHostWithPicker(repository, picker)
        val key = reachTheRecoveryKeyScreen(repository)
        click(str(R.string.pm_save_key_file))
        waitText(str(R.string.pm_save_key_file_title))
        click(str(R.string.pm_save_key_file_confirm))
        waitFor { picker.launched.isNotEmpty() }
        compose.waitForIdle()
        assertTrue(shown(key))
        assertFalse(shown(str(R.string.pm_key_file_saved)))
        compose.onNodeWithText(str(R.string.pm_create_key_confirm)).assertExists()
    }

    @Test fun aFailedWriteIsReportedAndTheKeyStaysOnScreen() {
        val picker = FakePicker(Uri.parse("content://no.such.documents.provider/document/1"))
        val repository = repo()
        showHostWithPicker(repository, picker)
        val key = reachTheRecoveryKeyScreen(repository)
        click(str(R.string.pm_save_key_file))
        waitText(str(R.string.pm_save_key_file_title))
        click(str(R.string.pm_save_key_file_confirm))
        waitText(str(R.string.pm_key_file_failed))
        assertTrue(shown(key))
    }

    @Test fun theFingerprintOfferComesAfterCreationAndDecliningLeavesItOff() {
        val repository = repo()
        showHost(repository)
        val key = reachTheRecoveryKeyScreen(repository)
        field(0).performTextReplacement(RecoveryKeys.lastGroup(key))
        compose.onNodeWithText(str(R.string.pm_create_key_confirm)).assertIsEnabled().performClick()
        waitText(str(R.string.pm_biometric_offer_title))
        compose.onAllNodesWithText(str(R.string.pm_cancel)).onLast().performClick()
        waitGone(str(R.string.pm_biometric_offer_title))
        // The setup screen follows the offer, whatever the answer was; Done goes on to the list.
        waitText(str(R.string.pm_qa_title))
        assertTrue(shown(str(R.string.pm_qa_first_intro)))
        click(str(R.string.pm_qa_done))
        waitText(str(R.string.pm_empty_title))
        assertFalse("declining turns nothing on", repository.canUseBiometricUnlock())
        assertNotNull(server.vault())
    }

    @Test fun theSecuritySettingsOpenTheQuickAccessScreenAndBackReturnsThere() {
        val repository = openVaultWith(login("Gmail"))
        showHost(repository)
        waitFor("the security card") { compose.onAllNodesWithTag(VaultTestTags.SECURITY_CARD).fetchSemanticsNodes().isNotEmpty() }
        // The list lays out over a few frames (the search field above the card gets its height after the first one); a tap during that
        // would land on the card's old place.
        repeat(30) { ShadowLooper.idleMainLooper(); compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag(VaultTestTags.SECURITY_CARD).performSemanticsAction(SemanticsActions.OnClick) // its click action: a touch can miss while the list settles
        waitText(str(R.string.pm_qa_row_subtitle))
        click(str(R.string.pm_qa_title))
        waitText(str(R.string.pm_qa_intro))
        // From the settings the screen is plain: no welcome text and no Done button; the rows say where they stand.
        assertFalse(shown(str(R.string.pm_qa_first_intro)))
        assertFalse(shown(str(R.string.pm_qa_done)))
        waitText(str(R.string.pm_qa_kb_title))
        waitText(str(R.string.pm_qa_bio_title))
        back()
        waitText(str(R.string.pm_qa_row_subtitle))
        assertFalse(shown(str(R.string.pm_qa_intro)))
    }
}
