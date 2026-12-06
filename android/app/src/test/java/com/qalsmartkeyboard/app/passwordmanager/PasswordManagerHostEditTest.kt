package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The save path through the real host and repository: an edit keeps the catalogue domains, a double tap stores one entry. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class PasswordManagerHostEditTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
    private val rig = PrivacyRig()
    private val server = FakeVaultServer()
    private val domains = listOf("login.live.com", "login.microsoftonline.com", "microsoft.com")

    @Before fun setUp() {
        rig.start()
        rig.route = server::dispatch
    }

    @After fun tearDown() {
        rig.stop()
    }

    private fun str(id: Int) = compose.activity.getString(id)
    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /**
     * Polls [condition] and runs the main looper and a frame each round: the host's save resumes on the main thread
     * after the repository's background work, and Robolectric's paused looper only runs it when told to.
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

    /**
     * The form closes only after the save was written (the host saves, reloads, then navigates). While the save runs the
     * button reads "Saving…" instead of "Save", so the form is gone only when neither label is shown.
     */
    private fun waitForTheFormToClose() = waitFor { !shown(str(R.string.pm_save)) && !shown(str(R.string.pm_saving)) }

    private fun openHostWithMicrosoft(): PasswordVaultRepository {
        val repo = PasswordVaultRepository(compose.activity, rig.clients.api(::PasswordVaultApi),
            rig.clients.api(::PasswordWebsiteCatalogApi), "Test", accountId = { "user-a" })
        runBlocking {
            repo.createVault("correct horse battery".toCharArray())
            repo.saveEntry(VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteCatalogId = "ms", websiteName = "Microsoft",
                websiteUrl = "https://login.live.com/", domains = domains, androidPackageNames = listOf("com.microsoft.office.outlook"),
                signingCertificates = listOf("AA".repeat(32)), username = "alice", password = "secret-1", createdAt = 1, updatedAt = 1))
        }
        compose.setContent { PasswordManagerHost(repo, AccountStatus.Registered, onSignIn = {}, onBack = {}) }
        waitFor { shown("Microsoft") }
        return repo
    }

    @Test fun changingAPasswordInTheEditorKeepsTheLoginsDomains() {
        val repo = openHostWithMicrosoft()
        compose.onNodeWithText("Microsoft").performClick()
        waitFor { shown(str(R.string.pm_delete)) }
        compose.onNodeWithContentDescription(str(R.string.pm_edit)).performClick()
        waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= 5 }
        compose.onAllNodes(hasSetTextAction())[4].performTextReplacement("secret-2")
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        waitForTheFormToClose()
        // An edit returns to the entry.
        waitFor { shown(str(R.string.pm_delete)) }

        val stored = runBlocking { repo.entries() }.single().payload
        assertEquals("secret-2", stored.password)
        assertEquals(domains, stored.domains)
        assertEquals("ms", stored.websiteCatalogId)
        assertEquals(listOf("com.microsoft.office.outlook"), stored.androidPackageNames)
        assertEquals(listOf("AA".repeat(32)), stored.signingCertificates)
    }

    @Test fun tappingSaveTwiceOnANewLoginStoresItOnce() {
        val repo = openHostWithMicrosoft()
        compose.onNodeWithContentDescription(str(R.string.pm_add_password)).performClick()
        waitFor { shown(str(R.string.pm_add_custom_website)) }
        compose.onNodeWithText(str(R.string.pm_add_custom_website)).performClick()
        waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= 5 }
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("Router")
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("router.example")
        compose.onAllNodes(hasSetTextAction())[4].performTextReplacement("pw-router")
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        runCatching { compose.onNodeWithText(str(R.string.pm_save)).performClick() }
        waitForTheFormToClose()
        // A new entry returns to the list, which now shows it.
        waitFor { shown("Router") }

        val entries = runBlocking { repo.entries() }
        assertEquals(listOf("Microsoft", "Router"), entries.map { it.payload.websiteName }.sorted())
    }
}
