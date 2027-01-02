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

    private val own = "com.zekeysmartkeyboard.app"
    private val cert = "AB12CD34" + "0".repeat(56)

    private fun entry(name: String, user: String, pw: String = "pw", packages: List<String> = emptyList(), url: String = "", domains: List<String> = emptyList()) =
        PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteName = name, username = user, password = pw,
            androidPackageNames = packages, signingCertificates = if (packages.isEmpty()) emptyList() else listOf(cert),
            websiteUrl = url, domains = domains, createdAt = 1, updatedAt = 1,
        ), 1)

    private val bankOrigin = RequestOrigin("com.example.bank", cert, false, null)
    private val appRequester = SearchRequester.of(bankOrigin, "Example Bank", fromPlayStore = false, readOnly = false, ownPackage = own)
    private val playRequester = SearchRequester.of(bankOrigin, "Example Bank", fromPlayStore = true, readOnly = false, ownPackage = own)

    private val confirmed = mutableListOf<Pair<String, Boolean>>()

    private fun show(requester: SearchRequester, entries: List<PasswordVaultRepository.EntryView>, origin: RequestOrigin? = null) = compose.setContent {
        VaultSearchScreen(requester, entries, usable = { it.payload.password.isNotEmpty() }, busy = false, error = null,
            onConfirm = { e, link -> confirmed += e.payload.websiteName to link }, onCancel = {},
            savedElsewhere = { e -> origin?.let { LinkContext.savedElsewhere(it, e.payload) } })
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

    @Test fun pickingShowsWhoAsksAndASideloadedAppIsNotRememberedByDefault() {
        // V2 M2: a link is a lasting decision; an app Play did not install must not get it without a deliberate tick.
        show(appRequester, listOf(entry("Bank", "alice")))
        compose.onNodeWithText("Bank").performClick()
        assertTrue(exists(str(R.string.pm_search_confirm_title, "alice", "Example Bank")))
        assertTrue(exists(str(R.string.pm_search_app_package, "com.example.bank")))
        assertTrue("a sideloaded app is called out", exists(str(R.string.pm_search_not_from_play)))
        assertTrue(exists(str(R.string.pm_search_app_cert, "AB12CD34")))
        assertTrue("still offered", exists(str(R.string.pm_search_remember_app)))
        compose.onNodeWithText(str(R.string.pm_search_fill)).performClick()
        assertEquals(listOf("Bank" to false), confirmed)
    }

    @Test fun anAppFromPlayIsRememberedByDefault() {
        show(playRequester, listOf(entry("Bank", "alice", url = "https://bank.example.com")), bankOrigin)
        compose.onNodeWithText("Bank").performClick()
        assertFalse("a site login picked in an app is what linking is for", exists(str(R.string.pm_search_mismatch_app, "com.other.bank")))
        compose.onNodeWithText(str(R.string.pm_search_fill)).performClick()
        assertEquals(listOf("Bank" to true), confirmed)
    }

    @Test fun aLoginSavedForAnotherSiteIsWarnedAboutAndNotRememberedByDefault() {
        // V2 M2: a look-alike page in Chrome; the person picks the real bank's login.
        val page = RequestOrigin("com.android.chrome", null, true, "bank-secure-login.com")
        val requester = SearchRequester.of(page, "bank-secure-login.com", fromPlayStore = false, readOnly = false, ownPackage = own)
        show(requester, listOf(entry("Bank", "alice", url = "https://bank.com", domains = listOf("bank.com"))), page)
        compose.onNodeWithText("Bank").performClick()
        assertTrue(exists(str(R.string.pm_search_mismatch_host, "bank.com", "bank-secure-login.com")))
        assertTrue(exists(str(R.string.pm_search_remember_host, "bank-secure-login.com")))
        compose.onNodeWithText(str(R.string.pm_search_fill)).performClick()
        assertEquals(listOf("Bank" to false), confirmed)
    }

    @Test fun aLoginLinkedToAnotherAppIsWarnedAboutAndNotRememberedByDefault() {
        show(playRequester, listOf(entry("Bank", "alice", packages = listOf("com.other.bank"))), bankOrigin)
        compose.onNodeWithText("Bank").performClick()
        assertTrue(exists(str(R.string.pm_search_mismatch_app, "com.other.bank")))
        compose.onNodeWithText(str(R.string.pm_search_fill)).performClick()
        assertEquals(listOf("Bank" to false), confirmed)
    }

    @Test fun whereALoginBelongsComparedWithWhoAsks() {
        val page = RequestOrigin("com.android.chrome", null, true, "login.bank.com")
        fun p(url: String = "", domains: List<String> = emptyList(), packages: List<String> = emptyList()) = VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Bank", websiteUrl = url, domains = domains,
            androidPackageNames = packages, signingCertificates = if (packages.isEmpty()) emptyList() else listOf(cert),
            createdAt = 1, updatedAt = 1,
        )
        assertNull("a subdomain of the stored site", LinkContext.savedElsewhere(page, p(url = "https://bank.com")))
        assertEquals("bank.com", LinkContext.savedElsewhere(RequestOrigin("com.android.chrome", null, true, "bank.com.evil.io"), p(url = "https://bank.com")))
        assertNull("a login with no site says nothing", LinkContext.savedElsewhere(page, p()))
        assertNull("linked to this app", LinkContext.savedElsewhere(bankOrigin, p(packages = listOf("com.example.bank"))))
        assertEquals("com.other.bank", LinkContext.savedElsewhere(bankOrigin, p(packages = listOf("com.other.bank"))))
        assertNull("a site login in an app", LinkContext.savedElsewhere(bankOrigin, p(url = "https://bank.com")))
    }

    @Test fun theLinkIsStoredOnlyWhenSomethingWasFilled() = kotlinx.coroutines.runBlocking {
        // V2 L6: the vault locked or the entry went away between the tap and the release.
        var links = 0
        val nothing = VaultSearchActivity.fillThenLink<String>(true, release = { null }, link = { links++; null })
        assertEquals(null to null, nothing)
        assertEquals(0, links)
        val filled = VaultSearchActivity.fillThenLink(true, release = { "dataset" }, link = { links++; R.string.pm_search_link_limit })
        assertEquals("dataset" to R.string.pm_search_link_limit, filled)
        assertEquals(1, links)
        assertEquals("dataset" to null, VaultSearchActivity.fillThenLink(false, release = { "dataset" }, link = { links++; null }))
        assertEquals(1, links)
    }

    @Test fun rememberCanBeTurnedOff() {
        show(playRequester, listOf(entry("Bank", "alice")))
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

    @Test fun linkedWebsitesAreListedAndRemovableAfterConfirmation() {
        // V2 M2: a host linked by Search Zekey (by mistake, on a look-alike page) can be seen and taken away.
        val removed = mutableListOf<String>()
        val e = entry("Bank", "alice", url = "https://bank.com", domains = listOf("bank.com", "bank-secure-login.com"))
        compose.setContent { CredentialDetailScreen(e, {}, {}, {}, {}, onUnlinkHost = { removed += it }) }
        assertTrue(exists(str(R.string.pm_linked_sites_title)))
        assertTrue(exists("bank-secure-login.com"))
        assertFalse("the address's own host is not a link", exists("bank.com"))
        compose.onNodeWithContentDescription(str(R.string.pm_linked_app_remove, "bank-secure-login.com")).performClick()
        assertTrue(exists(str(R.string.pm_linked_site_remove_body, "bank-secure-login.com")))
        compose.onNodeWithText(str(R.string.pm_linked_app_remove_confirm)).performClick()
        assertEquals(listOf("bank-secure-login.com"), removed)
    }

    @Test fun removingALinkedWebsiteDropsEverySpellingOfItOnly() {
        val p = entry("Bank", "alice", url = "https://bank.com", domains = listOf("bank.com", "Bank-Secure-Login.com", "m.bank.com")).payload
        assertEquals(listOf("bank-secure-login.com", "m.bank.com"), com.qalsmartkeyboard.app.passwordmanager.LinkedHosts.of(p))
        assertEquals(listOf("bank.com", "m.bank.com"), com.qalsmartkeyboard.app.passwordmanager.LinkedHosts.without(p, "bank-secure-login.com").domains)
    }

    @Test fun noLinkedAppsNoSection() {
        compose.setContent { CredentialDetailScreen(entry("Bank", "alice"), {}, {}, {}, {}) }
        assertFalse(exists(str(R.string.pm_linked_apps_title)))
    }
}
