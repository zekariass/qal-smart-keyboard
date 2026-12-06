package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload.Category
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** R3-02 / R1-09 (an edit keeps what the form cannot show), R3-03 (one validity rule), R3-07 (duplicate warning). */
class EntryPayloadBuilderTest {
    private val cert = "AA".repeat(32)

    /** A catalogue login as saved from the picker: several domains, a linked app and its certificate. */
    private val microsoft = VaultEntryPayload(
        kind = Kind.LOGIN, websiteCatalogId = "ms", websiteName = "Microsoft", websiteUrl = "https://login.live.com/",
        domains = listOf("login.live.com", "login.microsoftonline.com", "microsoft.com"),
        androidPackageNames = listOf("com.microsoft.office.outlook"), signingCertificates = listOf(cert),
        username = "alice", password = "old-secret", category = Category.EMAIL_AND_ACCOUNTS, favourite = false,
        createdAt = 10, updatedAt = 20,
    )

    private fun draftOf(p: VaultEntryPayload, custom: Boolean = p.customWebsite) = EntryDraft(
        isNote = p.kind == Kind.SECURE_NOTE, custom = custom, name = p.websiteName, url = p.websiteUrl, username = p.username,
        email = p.email, password = p.password, notes = p.notes, secureNote = p.secureNote, category = p.category, favourite = p.favourite,
    )

    private fun site() = CachedWebsite("ms", "microsoft", "Microsoft", "https://login.live.com/", listOf("microsoftonline.com", "login.microsoftonline.com"),
        "EMAIL_AND_ACCOUNTS", null, listOf("com.microsoft.office.outlook"), listOf(cert))

    // --- R3-02 / R1-09 -----------------------------------------------------------------------------------------

    @Test fun changingOnlyThePasswordKeepsEveryDomainAndTheAppLinks() {
        val draft = draftOf(microsoft).copy(password = "new-secret")
        assertTrue(EntryPayloadBuilder.problems(draft).isEmpty())
        val saved = EntryPayloadBuilder.build(draft, microsoft, null, now = 99)
        assertEquals(microsoft.domains, saved.domains)
        assertEquals("ms", saved.websiteCatalogId)
        assertEquals(microsoft.androidPackageNames, saved.androidPackageNames)
        assertEquals(microsoft.signingCertificates, saved.signingCertificates)
        assertEquals("new-secret", saved.password)
        assertEquals(10L, saved.createdAt)
        assertEquals(99L, saved.updatedAt)
        assertEquals(microsoft.websiteUrl, saved.websiteUrl)
    }

    @Test fun tickingFavouriteOnAnImportedEntryWithNoDomainsDoesNotInventOrDropAnything() {
        val imported = microsoft.copy(domains = listOf("a.example", "b.example"), websiteCatalogId = null, websiteUrl = "https://a.example/")
        val saved = EntryPayloadBuilder.build(draftOf(imported).copy(favourite = true), imported, null, 1)
        assertEquals(listOf("a.example", "b.example"), saved.domains)
        assertTrue(saved.favourite)
    }

    @Test fun anEntryWithoutDomainsGetsTheHostOfItsUrl() {
        val old = microsoft.copy(domains = emptyList(), websiteCatalogId = null)
        assertEquals(listOf("login.live.com"), EntryPayloadBuilder.build(draftOf(old), old, null, 1).domains)
    }

    @Test fun aChangedPathOnTheSameHostIsTheSameSite() {
        val draft = draftOf(microsoft).copy(url = "login.live.com/other?x=1")
        val saved = EntryPayloadBuilder.build(draft, microsoft, null, 1)
        assertEquals("https://login.live.com/other?x=1", saved.websiteUrl)
        assertEquals(microsoft.domains, saved.domains)
        assertEquals("ms", saved.websiteCatalogId)
    }

    @Test fun aNewHostCoveredByAStoredDomainKeepsOnlyThoseDomainsAndTheCatalogueLink() {
        val draft = draftOf(microsoft).copy(url = "https://account.microsoft.com/")
        val saved = EntryPayloadBuilder.build(draft, microsoft, null, 1)
        assertEquals(listOf("microsoft.com"), saved.domains)
        assertEquals("ms", saved.websiteCatalogId)
    }

    @Test fun aHostOfAnotherSiteReplacesTheDomainsAndDropsTheCatalogueLink() {
        val draft = draftOf(microsoft).copy(url = "https://other.example/")
        val saved = EntryPayloadBuilder.build(draft, microsoft, null, 1)
        assertEquals(listOf("other.example"), saved.domains)
        assertNull(saved.websiteCatalogId)
        assertTrue("the entry is now a custom website", saved.customWebsite)
        // Apps the user or the catalogue linked stay with the entry.
        assertEquals(microsoft.androidPackageNames, saved.androidPackageNames)
    }

    @Test fun aNewCatalogueLoginStoresTheCatalogueAssociation() {
        val site = site()
        val draft = EntryDraft(false, false, "Microsoft", site.canonicalUrl, "bob", "", "pw", "", "", Category.OTHER, false)
        assertTrue(EntryPayloadBuilder.problems(draft).isEmpty())
        val saved = EntryPayloadBuilder.build(draft, null, site, 5)
        assertEquals(CatalogueAssociation.domains(site), saved.domains)
        assertEquals("ms", saved.websiteCatalogId)
        assertEquals(listOf(cert), saved.signingCertificates)
        assertEquals(listOf("com.microsoft.office.outlook"), saved.androidPackageNames)
        assertEquals(5L, saved.createdAt)
    }

    @Test fun aNewCustomLoginGetsTheHostOfItsUrl() {
        val draft = EntryDraft(false, true, "Router", "https://Router.Example:8443/admin", "root", "", "pw", "", "", Category.OTHER, false)
        val saved = EntryPayloadBuilder.build(draft, null, null, 5)
        assertEquals(listOf("router.example"), saved.domains)
        assertEquals("https://router.example:8443/admin", saved.websiteUrl)
        assertTrue(saved.customWebsite)
    }

    @Test fun theStoredPasswordHistoryAndSchemaSurviveAnEdit() {
        val withHistory = microsoft.copy(previousPasswords = listOf(com.qalsmartkeyboard.data.passwordvault.PreviousPassword("older", 3)))
        assertEquals(withHistory.previousPasswords, EntryPayloadBuilder.build(draftOf(withHistory), withHistory, null, 1).previousPasswords)
    }

    // --- R3-03 -------------------------------------------------------------------------------------------------

    @Test fun anAddressThatIsNotHttpsIsKeptAsTextWithNoDomainsAndNeverErasedOrRefused() {
        // R3-11 (which replaces the "invalid URL blocks Save" rule of R3-03): the address is optional and free text is kept.
        for (typed in listOf("http://192.168.1.1/", "javascript:alert(1)", "https://user:pw@x.example/", "not a url at all")) {
            val draft = draftOf(microsoft).copy(url = typed)
            assertTrue("for $typed", EntryPayloadBuilder.problems(draft).isEmpty())
            assertFalse("for $typed", EntryPayloadBuilder.hasAutofillAddress(draft))
            val saved = EntryPayloadBuilder.build(draft, microsoft, null, 9)
            assertEquals("for $typed", typed, saved.websiteUrl)
            assertEquals("for $typed: no domains to autofill on", emptyList<String>(), saved.domains)
        }
        assertTrue(EntryPayloadBuilder.hasAutofillAddress(draftOf(microsoft)))
        assertTrue("a blank address is not a warning", EntryPayloadBuilder.hasAutofillAddress(draftOf(microsoft).copy(url = "")))
    }

    @Test fun anUnchangedStoredUrlThatTheFormWouldRefuseIsKeptAsItIs() {
        val old = microsoft.copy(websiteUrl = "http://192.168.1.1/", domains = emptyList(), websiteCatalogId = null)
        assertTrue(EntryPayloadBuilder.problems(draftOf(old)).isEmpty())
        val saved = EntryPayloadBuilder.build(draftOf(old).copy(favourite = true), old, null, 1)
        assertEquals("http://192.168.1.1/", saved.websiteUrl)
        assertEquals(emptyList<String>(), saved.domains)
    }

    @Test fun aBlankNameBlocksTheSaveForNewAndEditedEntries() {
        assertEquals(setOf(EntryProblem.NAME_REQUIRED), EntryPayloadBuilder.problems(draftOf(microsoft).copy(name = "  ")))
        val note = EntryDraft(true, false, "", "", "", "", "", "", "text", Category.OTHER, false)
        assertEquals(setOf(EntryProblem.NAME_REQUIRED), EntryPayloadBuilder.problems(note))
        assertTrue(EntryPayloadBuilder.problems(note.copy(name = "Wi-Fi")).isEmpty())
    }

    @Test fun aNewCustomLoginNeedsANameAndAPasswordButNoAddress() {
        val draft = EntryDraft(false, true, "Router", "", "root", "", "", "", "", Category.OTHER, false)
        assertEquals(setOf(EntryProblem.PASSWORD_REQUIRED), EntryPayloadBuilder.problems(draft))
        val wifi = draft.copy(name = "Home Wi-Fi", username = "", password = "hunter2hunter2")
        assertTrue(EntryPayloadBuilder.problems(wifi).isEmpty())
        val saved = EntryPayloadBuilder.build(wifi, null, null, 5)
        assertEquals("", saved.websiteUrl)
        assertEquals(emptyList<String>(), saved.domains)
        assertTrue(saved.customWebsite)
    }

    @Test fun anEditedEntryMayHaveNoUrl() {
        val old = microsoft.copy(websiteUrl = "", domains = emptyList(), websiteCatalogId = null)
        assertTrue(EntryPayloadBuilder.problems(draftOf(old)).isEmpty())
    }

    @Test fun switchingALoginToANoteAsksFirstBecauseItDropsTheLoginFields() {
        val toNote = draftOf(microsoft).copy(isNote = true)
        assertTrue(EntryPayloadBuilder.discardsLoginFields(toNote, microsoft))
        assertFalse(EntryPayloadBuilder.discardsLoginFields(draftOf(microsoft), microsoft))
        assertFalse(EntryPayloadBuilder.discardsLoginFields(toNote, null))
        val saved = EntryPayloadBuilder.build(toNote, microsoft, null, 1)
        assertEquals(Kind.SECURE_NOTE, saved.kind)
        assertEquals("", saved.password)
        assertEquals(emptyList<String>(), saved.domains)
    }

    // --- R3-07 -------------------------------------------------------------------------------------------------

    private fun view(p: VaultEntryPayload) = PasswordVaultRepository.EntryView(UUID.randomUUID(), p, 1)

    @Test fun aSecondLoginForTheSameSiteAndAccountIsReported() {
        val existing = view(microsoft)
        val draft = EntryDraft(false, true, "Microsoft", "https://login.live.com/", "ALICE", "", "pw", "", "", Category.OTHER, false)
        assertEquals(existing, EntryPayloadBuilder.duplicateOf(draft, null, null, listOf(existing), null))
        assertNull(EntryPayloadBuilder.duplicateOf(draft.copy(username = "bob"), null, null, listOf(existing), null))
        assertNull(EntryPayloadBuilder.duplicateOf(draft.copy(url = "https://other.example"), null, null, listOf(existing), null))
    }

    @Test fun editingAnEntryIsNotADuplicateOfItself() {
        val existing = view(microsoft)
        val draft = draftOf(microsoft).copy(password = "new")
        assertNull(EntryPayloadBuilder.duplicateOf(draft, microsoft, null, listOf(existing), existing.id))
    }

    @Test fun movingAnEditedEntryOntoAnotherLoginsAccountIsReported() {
        val a = view(microsoft)
        val b = view(microsoft.copy(username = "bob"))
        val moved = draftOf(microsoft).copy(username = "bob")
        assertNotNull(EntryPayloadBuilder.duplicateOf(moved, microsoft, null, listOf(a, b), a.id))
    }

    @Test fun notesAndLoginsWithoutAnAccountAreNeverDuplicates() {
        val existing = view(microsoft)
        val note = EntryDraft(true, false, "Microsoft", "", "", "", "", "", "x", Category.OTHER, false)
        assertNull(EntryPayloadBuilder.duplicateOf(note, null, null, listOf(existing), null))
        val noAccount = EntryDraft(false, true, "Microsoft", "https://login.live.com/", "", "", "pw", "", "", Category.OTHER, false)
        assertNull(EntryPayloadBuilder.duplicateOf(noAccount, null, null, listOf(existing), null))
    }
}
