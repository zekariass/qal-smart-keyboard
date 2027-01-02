package com.qalsmartkeyboard.app.autofill

import android.app.Application
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Which entry a typed login belongs to, and the payloads a confirmed save stores (P2, P3). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SaveMergeTest {
    private val own = "com.zekeysmartkeyboard.app"
    private val cert = "ab".repeat(32)
    private val site = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = "accounts.example.com")
    private val bank = RequestOrigin("com.example.bank", cert.uppercase(), isBrowser = false, verifiedWebHost = null)

    private fun entry(domains: List<String> = listOf("accounts.example.com"), user: String = "alice", pw: String = "old-pw",
                      packages: List<String> = emptyList(), certs: List<String> = emptyList(),
                      kind: VaultEntryPayload.Kind = VaultEntryPayload.Kind.LOGIN, email: String = "") =
        PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
            kind = kind, websiteName = "Example", websiteUrl = domains.firstOrNull()?.let { "https://$it" } ?: "", domains = domains,
            androidPackageNames = packages, signingCertificates = certs, username = user, email = email, password = pw,
            createdAt = 1, updatedAt = 1,
        ), 1)

    // ------------------------------------------------------------------ plan

    @Test fun theSameLoginAndPasswordNeedsNothing() {
        val e = entry()
        assertEquals(SavePlan.AlreadySaved(e), SaveMerge.plan(site, "alice", "old-pw", listOf(e)))
    }

    @Test fun theSameLoginWithAnotherPasswordIsAnUpdateIgnoringCase() {
        val e = entry(user = "Alice@Example.com")
        assertEquals(SavePlan.UpdatePassword(e), SaveMerge.plan(site, " alice@example.com ", "new-pw", listOf(e)))
    }

    @Test fun theEmailFieldCountsAsTheLogin() {
        val e = entry(user = "", email = "alice@example.com")
        assertEquals(SavePlan.UpdatePassword(e), SaveMerge.plan(site, "alice@example.com", "new-pw", listOf(e)))
    }

    @Test fun aGeneratedLoginWithoutUsernameGetsTheUsernameTyped() {
        val generated = entry(user = "", pw = "G3nerated-pass")
        assertEquals(SavePlan.AddUsername(generated), SaveMerge.plan(site, "alice", "G3nerated-pass", listOf(generated)))
        assertEquals("another password: a new login, the generated one is not touched",
            SavePlan.Create, SaveMerge.plan(site, "alice", "typed-instead", listOf(generated)))
    }

    @Test fun anotherUsernameIsANewLogin() {
        assertEquals(SavePlan.Create, SaveMerge.plan(site, "bob", "pw", listOf(entry())))
    }

    @Test fun aSiblingHostIsNotTheSameSiteButASubdomainOfTheStoredDomainIs() {
        val e = entry(domains = listOf("accounts.example.com"))
        val sibling = site.copy(verifiedWebHost = "mail.example.com")
        assertEquals(SavePlan.Create, SaveMerge.plan(sibling, "alice", "new-pw", listOf(e)))
        val below = site.copy(verifiedWebHost = "eu.accounts.example.com")
        assertEquals(SavePlan.UpdatePassword(e), SaveMerge.plan(below, "alice", "new-pw", listOf(e)))
        val parent = site.copy(verifiedWebHost = "example.com")
        assertEquals("the stored host is below the page's: no match", SavePlan.Create, SaveMerge.plan(parent, "alice", "new-pw", listOf(e)))
    }

    @Test fun anAppMatchesOnlyByLinkedPackageAndCertificate() {
        val linked = entry(domains = emptyList(), packages = listOf("com.example.bank"), certs = listOf(cert.uppercase()))
        assertEquals(SavePlan.UpdatePassword(linked), SaveMerge.plan(bank, "alice", "new-pw", listOf(linked)))
        val otherCert = bank.copy(certificateSha256 = "CD".repeat(32))
        assertEquals(SavePlan.Create, SaveMerge.plan(otherCert, "alice", "new-pw", listOf(linked)))
        assertEquals("a web login of the bank is another destination", SavePlan.Create, SaveMerge.plan(bank, "alice", "new-pw", listOf(entry())))
    }

    @Test fun secureNotesAreNeverAMatch() {
        assertEquals(SavePlan.Create, SaveMerge.plan(site, "alice", "pw", listOf(entry(kind = VaultEntryPayload.Kind.SECURE_NOTE))))
    }

    @Test fun withoutAUsernameTheSingleLoginOfTheSiteIsUpdated() {
        val e = entry()
        assertEquals(SavePlan.UpdatePassword(e), SaveMerge.plan(site, "", "new-pw", listOf(e)))
        assertEquals(SavePlan.AlreadySaved(e), SaveMerge.plan(site, "", "old-pw", listOf(e)))
        assertEquals("two accounts: Zekey cannot tell which one changed", SavePlan.Create,
            SaveMerge.plan(site, "", "new-pw", listOf(e, entry(user = "bob"))))
        assertEquals(SavePlan.Create, SaveMerge.plan(site, "", "new-pw", emptyList()))
    }

    @Test fun theGeneratorWithNoUsernameNeverReplacesTheOnlySavedLogin() {
        // V2 M3: a sign-up page for a second account asks for the password first; alice's password must survive.
        val alice = entry(user = "alice@example.com")
        assertEquals(SavePlan.Create, SaveMerge.plan(site, "", "G3nerated-pass", listOf(alice), updateWithoutUsername = false))
        // The save prompt after the sign-up then adds the username to the generated login.
        val generated = entry(user = "", pw = "G3nerated-pass")
        assertEquals(SavePlan.AddUsername(generated), SaveMerge.plan(site, "bob", "G3nerated-pass", listOf(alice, generated)))
    }

    @Test fun aCredentialManagerCreateWithoutAnIdIsAlwaysANewLogin() {
        // V2 L1: createCredential(CreatePasswordRequest(id = "", password = known)).
        val e = entry()
        assertEquals(SavePlan.Create, SaveMerge.plan(site, "", "attacker-known", listOf(e), updateWithoutUsername = false))
    }

    @Test fun withoutAUsernameASubdomainPageNeverUpdatesTheParentSitesLogin() {
        // V2 L1: user123.example-host.com must not replace the password stored for example-host.com.
        val parent = entry(domains = listOf("example-host.com"))
        val sub = site.copy(verifiedWebHost = "user123.example-host.com")
        assertEquals(SavePlan.Create, SaveMerge.plan(sub, "", "attacker-known", listOf(parent)))
        assertEquals("the stored host itself still updates", SavePlan.UpdatePassword(parent),
            SaveMerge.plan(site.copy(verifiedWebHost = "example-host.com"), "", "new-pw", listOf(parent)))
        val linkedHost = entry(domains = listOf("example-host.com", "user123.example-host.com"))
        assertEquals("a host stored or linked exactly updates", SavePlan.UpdatePassword(linkedHost),
            SaveMerge.plan(sub, "", "new-pw", listOf(linkedHost)))
    }

    @Test fun plansAreComparedByActionAndEntry() {
        val a = entry()
        val b = entry()
        assertTrue(SavePlan.Create.sameAs(SavePlan.Create))
        assertTrue(SavePlan.UpdatePassword(a).sameAs(SavePlan.UpdatePassword(a)))
        assertFalse(SavePlan.UpdatePassword(a).sameAs(SavePlan.UpdatePassword(b)))
        assertFalse(SavePlan.UpdatePassword(a).sameAs(SavePlan.AddUsername(a)))
        assertFalse(SavePlan.Create.sameAs(SavePlan.UpdatePassword(a)))
    }

    // ------------------------------------------------------------------ payloads

    @Test fun aNewSiteLoginStoresTheExactHost() {
        val p = SavePayloads.newLogin(site, own, " Example ", " alice ", "pw-1", "", 5)!!
        assertEquals("Example", p.websiteName)
        assertEquals("alice", p.username)
        assertEquals("https://accounts.example.com", p.websiteUrl)
        assertEquals(listOf("accounts.example.com"), p.domains)
        assertTrue(p.customWebsite)
        assertEquals(emptyList<String>(), p.androidPackageNames)
        assertEquals(VaultEntryPayload.Kind.LOGIN, p.kind)
        assertTrue("it matches the page it was saved for", site.matches(p))
        assertFalse(site.copy(verifiedWebHost = "example.com").matches(p))
    }

    @Test fun aNewAppLoginStoresPackageAndCertificate() {
        val p = SavePayloads.newLogin(bank, own, "Bank", "alice", "pw-1", "note", 5)!!
        assertEquals(listOf("com.example.bank"), p.androidPackageNames)
        assertEquals(listOf(cert.uppercase()), p.signingCertificates)
        assertEquals("", p.websiteUrl)
        assertEquals(emptyList<String>(), p.domains)
        assertEquals("note", p.notes)
        assertTrue(bank.matches(p))
    }

    @Test fun nothingIsSavedForARequesterThatMayNotBeLinked() {
        assertNull(SavePayloads.newLogin(site.copy(verifiedWebHost = null), own, "x", "u", "p", "", 1))
        assertNull(SavePayloads.newLogin(bank.copy(packageName = own), own, "x", "u", "p", "", 1))
        assertNull(SavePayloads.newLogin(bank.copy(certificateSha256 = null), own, "x", "u", "p", "", 1))
        assertNull(SavePayloads.newLogin(RequestOrigin("com.android.chrome", null, isBrowser = false, verifiedWebHost = null).copy(certificateSha256 = cert), own, "x", "u", "p", "", 1))
    }

    @Test fun updatesKeepTheUsernameAndFillAnEmptyOne() {
        val withUser = entry().payload
        assertEquals("alice", SavePayloads.withPassword(withUser, "other", "n").username)
        assertEquals("n", SavePayloads.withPassword(withUser, "other", "n").password)
        val bare = entry(user = "").payload
        assertEquals("erin", SavePayloads.withPassword(bare, " erin ", "n").username)
        assertEquals("erin", SavePayloads.withUsername(bare, "erin").username)
    }

    @Test fun theDefaultNameIsTheHostWithoutWwwOrTheAppLabel() {
        assertEquals("example.com", SavePayloads.defaultName(site.copy(verifiedWebHost = "www.example.com"), "www.example.com"))
        assertEquals("Example Bank", SavePayloads.defaultName(bank, "Example Bank"))
        assertEquals("com.example.bank", SavePayloads.defaultName(bank, ""))
    }
}
