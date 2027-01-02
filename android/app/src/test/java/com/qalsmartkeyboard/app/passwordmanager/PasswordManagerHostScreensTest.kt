package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText as hasTextMatcher
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.privacy.PrivacyRig
import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import java.util.Base64

/**
 * The package D1 flows through the real host, repository and a fake server: creating a vault (key first, typed back),
 * the recovery key across rotation, lock, back and a restart, one message per unlock failure, offline unlock from the
 * cache, Reset vault, read-only restore, the sync status, delete vault re-authentication, Recently deleted and a new
 * recovery key from Settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class PasswordManagerHostScreensTest {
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

    /** While [FakeVaultServer.offline], calls go to a closed local port: a real connection failure. */
    private fun offlineAware(client: okhttp3.Call.Factory) = okhttp3.Call.Factory { request ->
        if (!server.offline) client.newCall(request)
        else client.newCall(request.newBuilder().url(request.url.newBuilder().host("127.0.0.1").port(1).build()).build())
    }

    private fun repo(context: Context? = null, name: String = "Test") = PasswordVaultRepository(
        context ?: compose.activity,
        rig.clients.api { base, client -> PasswordVaultApi(base, offlineAware(client)) },
        rig.clients.api(::PasswordWebsiteCatalogApi), name, accountId = { account },
    )

    private fun login(site: String, password: String = "secret-1") = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = site, username = "alice", password = password, createdAt = 1, updatedAt = 1,
    )

    private fun showHost(repository: PasswordVaultRepository) {
        compose.setContent { PasswordManagerHost(repository, AccountStatus.Registered, onSignIn = {}, onBack = {}) }
    }

    private fun hasText(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    /**
     * Like [androidx.compose.ui.test.junit4.ComposeTestRule.waitUntil], but also runs the main looper each round: the
     * repository's coroutines resume on the main thread after their IO work, and Robolectric's paused looper only runs
     * them when told to.
     */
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
    private fun waitText(text: String) = waitFor { hasText(text) }
    private fun waitGone(text: String) = waitFor { !hasText(text) }
    private fun click(text: String) = compose.onNodeWithText(text).performClick()

    /**
     * Waits until a button with [text] can be pressed. A sync started in the background (each save asks for one) shows
     * "Syncing…" on the sync screen's button, and the host's busy flag disables the buttons until its action has finished.
     */
    private fun waitEnabled(text: String) = waitFor { compose.onAllNodes(hasTextMatcher(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    private fun field(index: Int) = compose.onAllNodes(hasSetTextAction())[index]

    /** The start screen first checks the account (R3-09); the unlock button appears once that is answered. */
    private fun startUnlock() {
        waitText(str(R.string.pm_unlock_existing))
        click(str(R.string.pm_unlock_existing))
    }

    private fun unlockWithPassword(password: String) {
        waitText(str(R.string.pm_unlock_title))
        field(0).performTextReplacement(password)
        click(str(R.string.pm_unlock))
    }

    private fun openSecurity() {
        compose.onNodeWithTag(VaultTestTags.SECURITY_CARD).performSemanticsAction(SemanticsActions.OnClick) // its click action: a touch can miss while the list settles
        waitText(str(R.string.pm_change_master_password))
    }

    private fun cryptoBytes(key: String) = Base64.getDecoder().decode(server.vault().crypto[key]!!.jsonPrimitive.content)

    private fun recoveryKeyWorks(key: String): Boolean = runCatching {
        VaultCrypto.unwrapDekWithRecovery(VaultCrypto.decodeRecoveryKey(key),
            VaultCrypto.SealedBytes(cryptoBytes("recoveryWrappedDekNonce"), cryptoBytes("recoveryWrappedDekCiphertext")))
    }.isSuccess

    /** A vault on the account, opened once on the activity's device (so it has a crypto cache), then locked. */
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

    // ------------------------------------------------------------------ creating a vault: the key comes first (R1-04, decision 4)

    @Test fun creatingAVaultShowsTheKeyFirstAndTheServerIsCalledOnlyAfterTheLastGroupIsTypedBack() {
        val repository = repo()
        showHost(repository)
        waitText(str(R.string.pm_create_vault))
        click(str(R.string.pm_create_vault))
        waitText(str(R.string.pm_setup_title))
        field(0).performTextReplacement(pw)
        field(1).performTextReplacement(pw)
        click(str(R.string.pm_continue))
        waitText(str(R.string.pm_create_key_title))

        val key = repository.preparedRecoveryKey()!!
        compose.onNodeWithText(key).assertExists()
        assertNull("no vault is created before the key is confirmed", server.calls["POST /me/password-vault"])
        compose.onNodeWithText(str(R.string.pm_create_key_confirm)).assertIsNotEnabled()

        field(0).performTextReplacement("ZZZZZZZZ")
        compose.onNodeWithText(str(R.string.pm_err_recovery_mismatch)).assertExists()
        compose.onNodeWithText(str(R.string.pm_create_key_confirm)).assertIsNotEnabled()
        assertNull(server.calls["POST /me/password-vault"])

        field(0).performTextReplacement(RecoveryKeys.lastGroup(key))
        compose.onNodeWithText(str(R.string.pm_create_key_confirm)).assertIsEnabled().performClick()
        // A new vault offers the fingerprint first (declined here); the quick-access setup follows, in place of the old
        // autofill dialog, and Done goes on to the list.
        waitText(str(R.string.pm_biometric_offer_title))
        compose.onAllNodesWithText(str(R.string.pm_cancel)).onLast().performClick()
        waitText(str(R.string.pm_qa_title))
        assertFalse(hasText(str(R.string.pm_autofill_prompt_title)))
        click(str(R.string.pm_qa_done))
        waitText(str(R.string.pm_empty_title))
        assertEquals(1, server.calls["POST /me/password-vault"])
        assertTrue(repository.isUnlocked())
        assertTrue("the key that was shown works", recoveryKeyWorks(key))
    }

    @Test fun leavingTheKeyScreenCreatesNothingAndStartsOver() {
        val repository = repo()
        showHost(repository)
        waitText(str(R.string.pm_create_vault))
        click(str(R.string.pm_create_vault))
        waitText(str(R.string.pm_setup_title))
        field(0).performTextReplacement(pw)
        field(1).performTextReplacement(pw)
        click(str(R.string.pm_continue))
        waitText(str(R.string.pm_create_key_title))

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitText(str(R.string.pm_recovery_leave_title))
        click(str(R.string.pm_leave))
        waitText(str(R.string.pm_setup_title))
        assertNull(repository.preparedRecoveryKey())
        assertNull(server.calls["POST /me/password-vault"])
    }

    // ------------------------------------------------------------------ the recovery key survives rotation, lock, back and a restart (R3-01)

    @Test fun theNewRecoveryKeySurvivesRotationLockBackAndConfirmationWorks() {
        val repository = repo()
        val key = runBlocking { repository.createVault(pw.toCharArray()); repository.createRecoveryKey() }
        showHost(repository)
        waitText(key)

        // Rotation: the activity is re-created; the same key is shown, not a new one.
        compose.activityRule.scenario.recreate()
        showHost(repository)
        waitText(key)
        assertEquals(key, repository.pendingRecoveryKey())

        // Lock: after unlocking again the app asks again, with the same key.
        compose.runOnUiThread { repository.lock() }
        waitText(str(R.string.pm_unlock_title))
        unlockWithPassword(pw)
        waitText(key)
        // The one-time autofill offer shows after the first unlock; answer it like a user would.
        if (hasText(str(R.string.pm_autofill_prompt_title))) click(str(R.string.pm_cancel))
        waitGone(str(R.string.pm_autofill_prompt_title))

        // Back asks first; leaving keeps the pending key and the dashboard offers to confirm it.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitText(str(R.string.pm_recovery_leave_title))
        click(str(R.string.pm_leave))
        waitText(str(R.string.pm_recovery_banner))
        assertTrue(repository.recoveryKeyUnconfirmed)
        assertEquals(key, repository.pendingRecoveryKey())

        click(str(R.string.pm_recovery_banner_action))
        waitText(key)
        field(0).performTextReplacement(RecoveryKeys.lastGroup(key))
        click(str(R.string.pm_new_key_confirm))
        // The banner is not shown on the confirm screen, so wait for the commit itself.
        waitFor { !repository.recoveryKeyUnconfirmed }
        assertTrue(recoveryKeyWorks(key))
    }

    @Test fun afterARestartTheAppKeepsAskingAndOffersANewKey() {
        val first = repo()
        runBlocking { first.createVault(pw.toCharArray()); first.createRecoveryKey() }
        first.lock()

        // A new process: same files, a new repository object. The key itself is gone; the flag is not.
        val restarted = repo()
        showHost(restarted)
        unlockWithPassword(pw)
        waitText(str(R.string.pm_recovery_unconfirmed_title))
        assertNull(restarted.pendingRecoveryKey())

        click(str(R.string.pm_recovery_intro_create))
        waitText(str(R.string.pm_new_key_title))
        val key = restarted.pendingRecoveryKey()!!
        compose.onNodeWithText(key).assertExists()
        field(0).performTextReplacement(RecoveryKeys.lastGroup(key))
        click(str(R.string.pm_new_key_confirm))
        waitText(str(R.string.pm_empty_title))
        assertFalse(restarted.recoveryKeyUnconfirmed)
        assertTrue(recoveryKeyWorks(key))
    }

    @Test fun theScreenIsKeptWhenTheActivityIsRecreated() {
        val repository = repo()
        runBlocking { repository.createVault(pw.toCharArray()) }
        showHost(repository)
        waitText(str(R.string.pm_empty_title))
        openSecurity()

        compose.activityRule.scenario.recreate()
        showHost(repository)
        waitText(str(R.string.pm_change_master_password))
        assertFalse("not thrown back to the list", hasText(str(R.string.pm_empty_title)))
    }

    @Test fun aNewRecoveryKeyFromSettingsIsConfirmedAndAFailedCommitCanBeRetried() {
        val repository = repo()
        val oldKey = runBlocking { repository.createVault(pw.toCharArray()).recoveryKey }
        showHost(repository)
        waitText(str(R.string.pm_empty_title))
        openSecurity()
        click(str(R.string.pm_recovery_row_title))
        waitText(str(R.string.pm_recovery_intro_title))
        click(str(R.string.pm_recovery_intro_create))
        waitText(str(R.string.pm_new_key_title))
        val key = repository.pendingRecoveryKey()!!

        // The upload fails (offline): the key stays on screen, nothing changed on the server, the old key still works.
        server.offline = true
        field(0).performTextReplacement(RecoveryKeys.lastGroup(key))
        click(str(R.string.pm_new_key_confirm))
        waitText(str(R.string.pm_err_network))
        compose.onNodeWithText(key).assertExists()
        assertTrue(recoveryKeyWorks(oldKey))
        assertTrue(repository.recoveryKeyUnconfirmed)

        server.offline = false
        click(str(R.string.pm_new_key_confirm))
        waitText(str(R.string.pm_change_master_password))
        assertTrue(recoveryKeyWorks(key))
        assertFalse(recoveryKeyWorks(oldKey))
        assertFalse(repository.recoveryKeyUnconfirmed)
    }

    @Test fun changingTheMasterPasswordKeepsTheRecoveryKeyWorking() {
        val repository = repo()
        val key = runBlocking { repository.createVault(pw.toCharArray()).recoveryKey }
        showHost(repository)
        waitText(str(R.string.pm_empty_title))
        openSecurity()
        click(str(R.string.pm_change_master_password))
        waitText(str(R.string.pm_current_password))
        field(0).performTextReplacement(pw)
        field(1).performTextReplacement("a new long passphrase")
        field(2).performTextReplacement("a new long passphrase")
        // The header and the button share the label; the button is the second one.
        compose.onAllNodesWithText(str(R.string.pm_change_master_password))[1].performClick()
        waitGone(str(R.string.pm_current_password))

        assertTrue("the recovery key was not rotated", recoveryKeyWorks(key))
        val other = repo(otherDevice("other"))
        assertEquals(UnlockResult.Success, runBlocking { other.unlockVault("a new long passphrase".toCharArray()) })
    }

    // ------------------------------------------------------------------ unlock: one message per failure, offline from the cache (R1-02)

    @Test fun unlockWorksOfflineFromTheLocalCache() {
        val repository = lockedDeviceWithEntry("Gmail")
        server.offline = true
        showHost(repository)
        unlockWithPassword(pw)
        waitText("Gmail")
        assertTrue(repository.isUnlocked())
    }

    @Test fun aWrongPasswordIsSaidSoAndNothingElse() {
        val repository = lockedDeviceWithEntry()
        showHost(repository)
        unlockWithPassword("not the master password")
        waitText(str(R.string.pm_err_wrong_password))
        assertFalse(repository.isUnlocked())
    }

    @Test fun offlineWithoutALocalCopyHasItsOwnMessage() {
        runBlocking { repo(otherDevice("seed"), "Seed").createVault(pw.toCharArray()) }
        server.offline = true
        showHost(repo())
        startUnlock()
        unlockWithPassword(pw)
        waitText(str(R.string.pm_err_offline_no_cache))
        assertFalse(hasText(str(R.string.pm_err_wrong_password)))
    }

    @Test fun aServerInTroubleIsNotAWrongPassword() {
        runBlocking { repo(otherDevice("seed"), "Seed").createVault(pw.toCharArray()) }
        server.failure = FakeVaultServer.Failure.SERVER_ERROR
        showHost(repo())
        startUnlock()
        unlockWithPassword(pw)
        waitText(str(R.string.pm_err_server))
        assertFalse(hasText(str(R.string.pm_err_wrong_password)))
    }

    @Test fun theProductSwitchIsAMaintenanceMessage() {
        runBlocking { repo(otherDevice("seed"), "Seed").createVault(pw.toCharArray()) }
        server.failure = FakeVaultServer.Failure.DISABLED
        showHost(repo())
        startUnlock()
        unlockWithPassword(pw)
        waitText(str(R.string.pm_err_disabled))
    }

    @Test fun anAccountWithoutAVaultIsToldSoAndSentToCreate() {
        // The start screen only offers Create when the server has no vault; go offline for the check so both show,
        // then come back online: unlocking must still say there is no vault rather than a wrong password.
        server.offline = true
        showHost(repo())
        startUnlock()
        server.offline = false
        unlockWithPassword(pw)
        waitText(str(R.string.pm_err_no_vault))
        waitText(str(R.string.pm_create_vault))
    }

    @Test fun aSignedOutAccountGetsTheSignInScreen() {
        runBlocking { repo(otherDevice("seed"), "Seed").createVault(pw.toCharArray()) }
        account = null
        showHost(repo())
        startUnlock()
        unlockWithPassword(pw)
        waitText(str(R.string.pm_signin_required_title))
    }

    @Test fun parametersThisAppCannotRunAreSaidSo() {
        runBlocking { repo(otherDevice("seed"), "Seed").createVault(pw.toCharArray()) }
        val v = server.vault()
        v.crypto = buildJsonObject {
            v.crypto.forEach { (k, value) ->
                put(k, if (k == "kdfParameters") buildJsonObject {
                    put("memoryKiB", JsonPrimitive(999_999)); put("iterations", JsonPrimitive(3)); put("parallelism", JsonPrimitive(1))
                } else value)
            }
        }
        showHost(repo())
        startUnlock()
        unlockWithPassword(pw)
        waitText(str(R.string.pm_err_unsupported_params))
    }

    // ------------------------------------------------------------------ Reset vault (R1-05, decision 5)

    @Test fun resetVaultNeedsTheTypedPhraseAndStartsOver() {
        val repository = lockedDeviceWithEntry()
        showHost(repository)
        waitText(str(R.string.pm_unlock_title))
        // Resetting is the last resort and sits behind "Forgot..." next to the recovery key.
        click(str(R.string.pm_forgot_password))
        waitText(str(R.string.pm_reset_vault))
        click(str(R.string.pm_reset_vault))
        waitText(str(R.string.pm_reset_vault_title))
        compose.onNodeWithText(str(R.string.pm_reset_vault_confirm)).assertIsNotEnabled()
        assertNotNull(server.activeVault("user-a"))

        field(0).performTextReplacement("nope")
        compose.onNodeWithText(str(R.string.pm_reset_vault_confirm)).assertIsNotEnabled()
        field(0).performTextReplacement(str(R.string.pm_reset_phrase).lowercase())
        compose.onNodeWithText(str(R.string.pm_reset_vault_confirm)).assertIsEnabled().performClick()

        waitText(str(R.string.pm_create_vault))
        assertNull("the server vault is deleted", server.activeVault("user-a"))
        assertFalse(repository.hasLocalVault())
    }

    // ------------------------------------------------------------------ read-only, restore, sync state (R1-03, R1-08)

    @Test fun aVaultTheServerLostOpensReadOnlyAndCanBeRestored() {
        val repository = repo()
        runBlocking { repository.createVault(pw.toCharArray()); repository.saveEntry(login("Gmail")) }
        server.vault().deleted = true
        runBlocking { repository.syncNow() }
        assertTrue(repository.syncState.value.readOnly)

        showHost(repository)
        waitText("Gmail")
        waitText(str(R.string.pm_ro_missing_title))
        click(str(R.string.pm_ro_restore))
        waitGone(str(R.string.pm_ro_missing_title))

        assertNotNull(server.activeVault("user-a"))
        waitFor { server.activeVault("user-a")?.entries?.size == 1 }
        assertFalse(repository.syncState.value.readOnly)
    }

    @Test fun anUnwellServerShowsACalmBannerNotAnError() {
        val repository = repo()
        runBlocking { repository.createVault(pw.toCharArray()); repository.saveEntry(login("Gmail")) }
        server.failure = FakeVaultServer.Failure.DISABLED
        runBlocking { repository.syncNow() }
        assertEquals(VaultSyncError.SERVER_UNAVAILABLE, repository.syncState.value.lastError)

        showHost(repository)
        waitText("Gmail")
        waitText(str(R.string.pm_sync_unavailable_title))
        assertFalse("no red error for a server in maintenance", hasText(str(R.string.pm_err_server)) || hasText(str(R.string.pm_err_disabled)))
    }

    @Test fun aFullFreeVaultOffersPremiumInsteadOfTheForm() {
        server.entryLimit = 1
        val repository = repo()
        runBlocking { repository.createVault(pw.toCharArray()); repository.saveEntry(login("Gmail")); repository.syncNow() }
        var upgrades = 0
        compose.setContent { PasswordManagerHost(repository, AccountStatus.Registered, onSignIn = {}, onBack = {}, onUpgrade = { upgrades++ }) }
        waitText("Gmail")
        waitText(str(R.string.pm_limit_used, 1, 1))
        compose.onNodeWithTag(VaultTestTags.LIMIT_CARD).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, upgrades)

        compose.onNodeWithText(str(R.string.pm_add_password)).performClick()
        waitText(str(R.string.pm_limit_body, 1))
        click(str(R.string.pm_limit_action))
        assertEquals(2, upgrades)

        // Premium bought: the card goes with the next sync and the form opens.
        server.entryLimit = null
        compose.onNodeWithText(str(R.string.pm_add_password)).performClick()
        waitGone("Gmail")
        assertFalse(hasText(str(R.string.pm_limit_body, 1)))
    }

    @Test fun theSyncStatusShowsWhichEntryWasRefusedAndWhyAndSyncsOnRequest() {
        val repository = repo()
        runBlocking { repository.createVault(pw.toCharArray()) }
        server.maxEntryBytes = 200
        runBlocking { repository.saveEntry(login("BigSite", "b".repeat(300))); repository.syncNow() }
        server.maxEntryBytes = 65536
        assertEquals(1, repository.syncState.value.rejected.size)

        showHost(repository)
        waitText("BigSite")
        openSecurity()
        click(str(R.string.pm_sync_title))
        waitText(str(R.string.pm_sync_rejected_title))
        compose.onNodeWithText("BigSite").assertExists()
        compose.onNodeWithText(str(R.string.pm_sync_reason_too_large)).assertExists()

        // The save above asked for a background sync, which may still run; "Sync now" is offered once it is done.
        waitEnabled(str(R.string.pm_sync_now))
        val before = server.calls["GET /me/password-vault"] ?: 0
        click(str(R.string.pm_sync_now))
        waitFor { (server.calls["GET /me/password-vault"] ?: 0) > before }
        // The retry button is disabled while a sync runs (and while the host is busy), so let this one finish first.
        waitEnabled(str(R.string.pm_sync_retry_rejected))
        click(str(R.string.pm_sync_retry_rejected))
        waitFor { repository.syncState.value.rejected.isEmpty() }
        // The retry queues the entry and syncs in the background; the upload lands a moment later.
        waitFor { server.vault().entries.size == 1 }
        assertEquals("the retried entry reached the server", 1, server.vault().entries.size)
    }

    // ------------------------------------------------------------------ delete vault asks again (decision 12)

    /** Security -> Delete vault -> its warning -> the password prompt, whose confirm button shares the row's label. */
    private fun deleteVaultWithPassword(password: String) {
        click(str(R.string.pm_delete_vault))
        waitText(str(R.string.pm_delete_vault_dialog_title))
        compose.onAllNodesWithText(str(R.string.pm_delete_vault)).onLast().performClick()
        waitText(str(R.string.pm_reauth_title))
        field(0).performTextReplacement(password)
        compose.onAllNodesWithText(str(R.string.pm_delete_vault)).onLast().performClick()
    }

    @Test fun deletingTheVaultNeedsTheMasterPassword() {
        val repository = repo()
        runBlocking { repository.createVault(pw.toCharArray()); repository.saveEntry(login("Gmail")) }
        showHost(repository)
        waitText("Gmail")
        openSecurity()

        deleteVaultWithPassword("not the master password")
        waitText(str(R.string.pm_err_wrong_password))
        assertNotNull("a wrong password deleted nothing", server.activeVault("user-a"))
        assertTrue(repository.hasLocalVault())

        deleteVaultWithPassword(pw)
        waitText(str(R.string.pm_create_vault))
        assertNull(server.activeVault("user-a"))
        assertFalse(repository.hasLocalVault())
    }

    // ------------------------------------------------------------------ recently deleted (decision 9)

    @Test fun aDeletedEntryCanBeRestoredFromRecentlyDeleted() {
        val repository = repo()
        runBlocking {
            repository.createVault(pw.toCharArray())
            val id = repository.saveEntry(login("Gmail"))
            repository.saveEntry(login("Keep"))
            repository.deleteEntry(id)
        }
        showHost(repository)
        waitText("Keep")
        assertFalse(hasText("Gmail"))
        openSecurity()
        click(str(R.string.pm_recently_deleted_title))
        waitText(str(R.string.pm_recently_deleted_explain))
        waitText("Gmail")
        click(str(R.string.pm_restore))
        waitText(str(R.string.pm_recently_deleted_empty))
        assertEquals(setOf("Gmail", "Keep"), runBlocking { repository.entries() }.map { it.payload.websiteName }.toSet())
    }
}
