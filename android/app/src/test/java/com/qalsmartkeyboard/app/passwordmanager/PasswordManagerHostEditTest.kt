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
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Microsoft").fetchSemanticsNodes().isNotEmpty() }
        return repo
    }

    @Test fun changingAPasswordInTheEditorKeepsTheLoginsDomains() {
        val repo = openHostWithMicrosoft()
        compose.onNodeWithText("Microsoft").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(str(R.string.pm_delete)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(str(R.string.pm_edit)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= 5 }
        compose.onAllNodes(hasSetTextAction())[4].performTextReplacement("secret-2")
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(str(R.string.pm_save)).fetchSemanticsNodes().isEmpty() }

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
        compose.waitUntil(10_000) { compose.onAllNodesWithText("+  " + str(R.string.pm_add_custom_website)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("+  " + str(R.string.pm_add_custom_website)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= 5 }
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("Router")
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("router.example")
        compose.onAllNodes(hasSetTextAction())[4].performTextReplacement("pw-router")
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        runCatching { compose.onNodeWithText(str(R.string.pm_save)).performClick() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(str(R.string.pm_save)).fetchSemanticsNodes().isEmpty() }

        val entries = runBlocking { repo.entries() }
        assertEquals(listOf("Microsoft", "Router"), entries.map { it.payload.websiteName }.sorted())
    }
}
