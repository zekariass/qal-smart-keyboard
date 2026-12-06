package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** R3-04: the form's draft outside composition: when it counts as changed, and the text that is sealed with the vault key. */
class VaultEditorDraftTest {
    private val site = CachedWebsite(id = "gmail", slug = "gmail", name = "Gmail", canonicalUrl = "https://mail.google.com/", domains = listOf("mail.google.com"), category = "EMAIL_AND_ACCOUNTS")
    private val stored = PasswordVaultRepository.EntryView(
        UUID.randomUUID(),
        VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Netflix", websiteUrl = "https://netflix.com/", username = "alice",
            password = "old-secret", notes = "family plan", favourite = false, category = VaultEntryPayload.Category.ENTERTAINMENT, createdAt = 1, updatedAt = 2),
        3,
    )

    // ------------------------------------------------------------------ changed or not

    @Test fun aNewFormThatNothingWasTypedInIsNotDirtyEvenWithASitePicked() {
        val state = EditorDraftState(null)
        assertTrue(state.atPicker)
        assertFalse(state.isDirty())
        state.pick(site)
        assertFalse("the site's own name and address are not the person's work", state.isDirty())
        assertFalse(state.atPicker)
    }

    @Test fun typingAnythingMakesANewFormDirty() {
        val fields = listOf<(EditorDraftState) -> Unit>(
            { it.username = "a" }, { it.email = "a@b.c" }, { it.password = "p" }, { it.notes = "n" }, { it.secureNote = "s" },
            { it.favourite = true }, { it.category = VaultEntryPayload.Category.SHOPPING },
        )
        for (change in fields) {
            val state = EditorDraftState(null).also { it.pick(site) }
            change(state)
            assertTrue(state.isDirty())
        }
    }

    @Test fun aCustomNameCopiedFromTheSearchIsNotDirtyUntilItIsChanged() {
        val state = EditorDraftState(null)
        state.startCustom("  Home router ")
        assertEquals("Home router", state.name)
        assertFalse(state.isDirty())
        state.name = "Home router 2"
        assertTrue(state.isDirty())
    }

    @Test fun anEditIsDirtyOnlyWhenAFieldDiffersFromTheStoredEntry() {
        val state = EditorDraftState(stored)
        assertFalse(state.isDirty())
        state.password = "new-secret"
        assertTrue(state.isDirty())
        state.password = "old-secret"
        assertFalse("typing it back is no change", state.isDirty())
        state.isNote = true
        assertTrue(state.isDirty())
    }

    @Test fun backToThePickerForgetsTheSiteAndTheSwitches() {
        val state = EditorDraftState(null)
        state.pick(site)
        state.backToPicker()
        assertTrue(state.atPicker)
        assertEquals("", state.name)
        state.startCustom("x")
        state.backToPicker()
        assertTrue(state.atPicker)
        state.isNote = true
        assertFalse(state.atPicker)
        state.backToPicker()
        assertFalse(state.isNote)
    }

    // ------------------------------------------------------------------ the sealed text

    @Test fun aDraftSurvivesTheRoundTripWithEveryField() {
        val state = EditorDraftState(null)
        state.pick(site)
        state.username = "alice"; state.email = "alice@example.com"; state.password = "p\"w\\ with ሀ quotes"
        state.notes = "line one\nline two"; state.favourite = true; state.category = VaultEntryPayload.Category.WORK_AND_DEVELOPMENT
        val back = EditorDraftState.fromJson(state.toJson(), { null }, { if (it == "gmail") site else null })!!
        assertEquals(state.newEntryId, back.newEntryId)
        assertEquals(site, back.selectedSite)
        assertEquals(state.draft(), back.draft())
        assertNull(back.initial)
    }

    @Test fun anEditDraftComesBackAttachedToTheStoredEntry() {
        val state = EditorDraftState(stored)
        state.password = "changed"
        val back = EditorDraftState.fromJson(state.toJson(), { if (it == stored.id) stored else null }, { null })!!
        assertEquals(stored, back.initial)
        assertEquals("changed", back.password)
        assertTrue(back.isDirty())
    }

    @Test fun aDraftOfAnEntryThatNoLongerExistsIsNotRestored() {
        val state = EditorDraftState(stored)
        state.password = "changed"
        assertNull(EditorDraftState.fromJson(state.toJson(), { null }, { null }))
    }

    @Test fun aCatalogueSiteThatIsGoneBecomesACustomWebsiteWithItsTypedNameAndAddress() {
        val state = EditorDraftState(null)
        state.pick(site)
        state.password = "pw"
        val back = EditorDraftState.fromJson(state.toJson(), { null }, { null })!!
        assertNull(back.selectedSite)
        assertTrue(back.custom)
        assertEquals("Gmail", back.name)
        assertEquals("https://mail.google.com/", back.url)
        assertFalse(back.atPicker)
    }

    @Test fun unreadableOrForeignTextIsRefused() {
        for (text in listOf("", "not json", "[]", "{}", "{\"v\":2}", "{\"v\":1,\"editing\":\"nope\"}")) {
            assertNull("for '$text'", EditorDraftState.fromJson(text, { null }, { null }))
        }
        assertNotNull(EditorDraftState.fromJson("{\"v\":1}", { null }, { null }))
    }

    @Test fun notesLongerThanTheTypingCapComeBackWhole() {
        // An imported entry can hold longer notes than the editor lets anyone type (V1 M7): a restored draft keeps them.
        val state = EditorDraftState(null)
        state.custom = true
        state.notes = "n".repeat(MAX_NOTES_CHARS + 2_000)
        state.secureNote = "s".repeat(MAX_SECURE_NOTE_CHARS + 2_000)
        val back = EditorDraftState.fromJson(state.toJson(), { null }, { null })!!
        assertEquals(MAX_NOTES_CHARS + 2_000, back.notes.length)
        assertEquals(MAX_SECURE_NOTE_CHARS + 2_000, back.secureNote.length)
    }

    @Test fun theSnapshotChangesWheneverTheFormDoes() {
        val state = EditorDraftState(null)
        val before = state.snapshot()
        assertEquals(before, state.snapshot())
        state.password = "x"
        assertFalse(before == state.snapshot())
    }
}
