package com.qalsmartkeyboard.app.autofill

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.CredentialDetailScreen
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** P1 "Search Zekey" screen and the linked apps in the entry detail (R2-01). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp", application = Application::class)
class VaultSearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private val own = "com.qalsmartkeyboard.app"
    private val cert = "AB12CD34" + "0".repeat(56)

    private fun entry(name: String, user: String, pw: String = "pw", packages: List<String> = emptyList()) =
        PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteName = name, username = user, password = pw,
            androidPackageNames = packages, signingCertificates = if (packages.isEmpty()) emptyList() else listOf(cert),
            createdAt = 1, updatedAt = 1,
        ), 1)

    private val appRequester = SearchRequester.of(RequestOrigin("com.example.bank", cert, false, null), "Example Bank",
        fromPlayStore = false, readOnly = false, ownPackage = own)

    private val confirmed = mutableListOf<Pair<String, Boolean>>()

    private fun show(requester: SearchRequester, entries: List<PasswordVaultRepository.EntryView>) = compose.setContent {
        VaultSearchScreen(requester, entries, usable = { it.payload.password.isNotEmpty() }, busy = false, error = null,
            onConfirm = { e, link -> confirmed += e.payload.websiteName to link }, onCancel = {})
    }

    @Test fun theListSearchesAndHidesWhatCannotBeFilled() {
        show(appRequester, listOf(entry("Bank", "alice"), entry("Mail", "bob"), entry("Empty", "carol", pw = "")))
        assertTrue(exists(str(R.string.pm_search_for, "Example Bank")))
        assertTrue(exists("Bank"))
        assertTrue(exists("Mail"))
        assertFalse("a login without a password cannot fill a password form", exists("Empty"))
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("bob")
        assertFalse(exists("Bank"))
        assertTrue(exists("Mail"))
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("nothing")
        assertTrue(exists(str(R.string.pm_search_empty)))
    }

    @Test fun pickingShowsWhoAsksAndRemembersByDefault() {
        show(appRequester, listOf(entry("Bank", "alice")))
        compose.onNodeWithText("Bank").performClick()
        assertTrue(exists(str(R.string.pm_search_confirm_title, "alice", "Example Bank")))
        assertTrue(exists(str(R.string.pm_search_app_package, "com.example.bank")))
        assertTrue("a sideloaded app is called out", exists(str(R.string.pm_search_not_from_play)))
        assertTrue(exists(str(R.string.pm_search_app_cert, "AB12CD34")))
        assertTrue(exists(str(R.string.pm_search_remember_app)))
        compose.onNodeWithText(str(R.string.pm_search_fill)).performClick()
        assertEquals(listOf("Bank" to true), confirmed)
    }

    @Test fun rememberCanBeTurnedOff() {
        show(appRequester, listOf(entry("Bank", "alice")))
        compose.onNodeWithText("Bank").performClick()
        compose.onNodeWithText(str(R.string.pm_search_remember_app)).performClick()
        compose.onNodeWithText(str(R.string.pm_search_fill)).performClick()
        assertEquals(listOf("Bank" to false), confirmed)
    }

    @Test fun aBrowserRemembersTheExactHost() {
        val requester = SearchRequester.of(RequestOrigin("com.android.chrome", null, true, "login.example.com"), "login.example.com",
            fromPlayStore = false, readOnly = false, ownPackage = own)
        show(requester, listOf(entry("Example", "alice")))
        compose.onNodeWithText("Example").performClick()
        assertTrue(exists(str(R.string.pm_search_site, "login.example.com")))
        assertTrue(exists(str(R.string.pm_search_remember_host, "login.example.com")))
        assertFalse("no installer warning for a page", exists(str(R.string.pm_search_not_from_play)))
    }

    @Test fun aReadOnlyVaultFillsButDoesNotRemember() {
        val requester = SearchRequester.of(RequestOrigin("com.example.bank", cert, false, null), "Example Bank",
            fromPlayStore = true, readOnly = true, ownPackage = own)
        show(requester, listOf(entry("Bank", "alice")))
        compose.onNodeWithText("Bank").performClick()
        assertTrue(exists(str(R.string.pm_search_no_link_readonly)))
        assertFalse(exists(str(R.string.pm_search_remember_app)))
        assertTrue(exists(str(R.string.pm_search_from_play)))
        compose.onNodeWithText(str(R.string.pm_search_fill)).performClick()
        assertEquals(listOf("Bank" to false), confirmed)
    }

    @Test fun requestersThatCannotBeLinkedSaySo() {
        assertNull(appRequester.noLinkReason)
        val browserAsApp = SearchRequester.of(RequestOrigin("com.android.chrome", null, true, null), "Chrome", true, false, own)
        assertEquals(R.string.pm_search_no_link, browserAsApp.noLinkReason)
        val noCert = SearchRequester.of(RequestOrigin("com.example.bank", null, false, null), "Bank", true, false, own)
        assertEquals(R.string.pm_search_no_link, noCert.noLinkReason)
        assertEquals("AB12CD34", appRequester.certificatePrefix)
        assertNull(appRequester.host)
    }

    // ------------------------------------------------------------------ linked apps in the detail screen

    @Test fun linkedAppsAreListedAndRemovableAfterConfirmation() {
        val removed = mutableListOf<String>()
        val e = entry("Bank", "alice", packages = listOf("com.example.bank"))
        compose.setContent { CredentialDetailScreen(e, {}, {}, {}, {}, onUnlinkApp = { removed += it }) }
        assertTrue(exists(str(R.string.pm_linked_apps_title)))
        assertTrue(exists("com.example.bank"))
        compose.onNodeWithContentDescription(str(R.string.pm_linked_app_remove, "com.example.bank")).performClick()
        assertTrue(exists(str(R.string.pm_linked_app_remove_body, "com.example.bank")))
        compose.onNodeWithText(str(R.string.pm_linked_app_remove_confirm)).performClick()
        assertEquals(listOf("com.example.bank"), removed)
    }

    @Test fun noLinkedAppsNoSection() {
        compose.setContent { CredentialDetailScreen(entry("Bank", "alice"), {}, {}, {}, {}) }
        assertFalse(exists(str(R.string.pm_linked_apps_title)))
    }
}
