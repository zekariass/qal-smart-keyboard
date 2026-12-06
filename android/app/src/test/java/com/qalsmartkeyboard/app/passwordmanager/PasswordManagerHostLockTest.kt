package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A lock from outside the screen (auto-lock, sign-out) must drop the decrypted entries the vault UI is showing.
 *
 * Effects run on a StandardTestDispatcher, like the UI dispatcher in production: an effect that resumes after the
 * repository's work on a background dispatcher continues on the composition's dispatcher. With the rule's default
 * unconfined dispatcher it continued on the worker thread, and that state write was not always picked up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class PasswordManagerHostLockTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
    private val rig = PrivacyRig()
    private val server = FakeVaultServer()

    @Before fun setUp() {
        rig.start()
        rig.route = server::dispatch
    }

    @After fun tearDown() {
        rig.stop()
    }

    @Test fun lockingDropsTheDecryptedEntriesAndTheScreenIsSecure() {
        val repo = PasswordVaultRepository(compose.activity, rig.clients.api(::PasswordVaultApi),
            rig.clients.api(::PasswordWebsiteCatalogApi), "Test", accountId = { "user-a" })
        runBlocking {
            repo.createVault("correct horse battery".toCharArray())
            repo.saveEntry(VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Gmail", username = "alice",
                password = "secret-1", createdAt = 1, updatedAt = 1))
        }
        compose.setContent { PasswordManagerHost(repo, AccountStatus.Registered, onSignIn = {}, onBack = {}) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Gmail").fetchSemanticsNodes().isNotEmpty() }
        val flags = compose.activity.window.attributes.flags
        assertTrue("FLAG_SECURE while the vault is shown", flags and WindowManager.LayoutParams.FLAG_SECURE != 0)

        compose.runOnUiThread { repo.lock() }
        // The screen reacts in an effect; on the test dispatcher it runs as the clock advances.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Gmail").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Gmail").assertDoesNotExist()
        compose.onAllNodesWithText(compose.activity.getString(R.string.pm_unlock_title)).fetchSemanticsNodes().let {
            assertTrue("the unlock screen is shown", it.isNotEmpty())
        }
        assertEquals(false, repo.unlocked.value)
    }
}
