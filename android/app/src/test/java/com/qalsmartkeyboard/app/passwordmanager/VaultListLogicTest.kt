package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** R3-12: search, chips, order and counts of the list. */
class VaultListLogicTest {
    private fun entry(name: String, kind: VaultEntryPayload.Kind = VaultEntryPayload.Kind.LOGIN, username: String = "", email: String = "", url: String = "",
                      domains: List<String> = emptyList(), category: Category = Category.OTHER, favourite: Boolean = false, notes: String = "",
                      password: String = "pw", secureNote: String = "") =
        PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(kind = kind, websiteName = name, username = username, email = email,
            websiteUrl = url, domains = domains, category = category, favourite = favourite, notes = notes, password = password, secureNote = secureNote,
            createdAt = 1, updatedAt = 1), 1)

    private val gmail = entry("Gmail", username = "alice", url = "https://mail.google.com/", domains = listOf("mail.google.com", "accounts.google.com"), category = Category.EMAIL_AND_ACCOUNTS)
    private val netflix = entry("netflix", email = "alice@example.com", category = Category.ENTERTAINMENT, favourite = true, notes = "family plan")
    private val bank = entry("Bank", category = Category.OTHER, password = "hunter2-top-secret")
    private val wifi = entry("Home Wi-Fi", kind = VaultEntryPayload.Kind.SECURE_NOTE, password = "", secureNote = "router admin: swordfish")
    private val all = listOf(gmail, netflix, bank, wifi)
    private val label = { c: Category -> c.name.lowercase().replace('_', ' ') }

    private fun names(query: String = "", filter: ListFilter = ListFilter.All) =
        VaultListLogic.apply(all, query, filter, label).map { it.payload.websiteName }

    @Test fun favouritesComeFirstThenNamesIgnoringCase() {
        assertEquals(listOf("netflix", "Bank", "Gmail", "Home Wi-Fi"), names())
    }

    @Test fun searchCoversNameUserEmailAddressDomainsCategoryAndNotes() {
        assertEquals(listOf("Gmail"), names("MAIL.GOOGLE"))
        assertEquals(listOf("Gmail"), names("accounts.google"))
        assertEquals(listOf("netflix", "Gmail"), names("alice"))
        assertEquals(listOf("netflix"), names("family"))
        assertEquals(listOf("netflix"), names("entertainment"))
        assertEquals(listOf("Gmail"), names("email and acc"))
        assertEquals(listOf("Gmail"), names("  gmail "))
    }

    @Test fun searchNeverMatchesAPasswordOrASecureNote() {
        assertTrue(names("hunter2").isEmpty())
        assertTrue(names("swordfish").isEmpty())
    }

    @Test fun chipsFilterAndCombineWithTheSearch() {
        assertEquals(listOf("netflix"), names(filter = ListFilter.Favourites))
        assertEquals(listOf("Home Wi-Fi"), names(filter = ListFilter.Notes))
        assertEquals(listOf("Gmail"), names(filter = ListFilter.InCategory(Category.EMAIL_AND_ACCOUNTS)))
        assertTrue(names("gmail", ListFilter.Favourites).isEmpty())
        assertEquals(listOf("netflix"), names("alice", ListFilter.Favourites))
    }

    @Test fun countsSeparateLoginsFromNotesAndListOnlyCategoriesInUse() {
        assertEquals(3, VaultListLogic.loginCount(all))
        assertEquals(1, VaultListLogic.noteCount(all))
        assertEquals(listOf(Category.EMAIL_AND_ACCOUNTS, Category.ENTERTAINMENT, Category.OTHER), VaultListLogic.usedCategories(all))
    }

    @Test fun theListStateRemembersAndForgetsTheSearch() {
        val state = VaultListState()
        state.query = "mail"; state.filter = ListFilter.Notes
        state.reset()
        assertEquals("", state.query)
        assertEquals(ListFilter.All, state.filter)
    }
}
