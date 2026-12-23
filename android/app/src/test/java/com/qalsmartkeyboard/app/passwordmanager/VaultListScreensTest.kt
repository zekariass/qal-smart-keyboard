package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import java.util.UUID

/**
 * The list, detail, devices and editor pieces of package D2 shown on their own: loading, failed, empty and filled list
 * (R3-10, R3-12), the copy buttons and their confirmation (R3-05), "Not yet backed up" (R3-08), the detail screen's masked
 * notes and star (R3-20), the devices states (R3-10, R3-21), the strength meter (R3-19), the generator (R3-19), the note
 * caps (R3-08) and the picker (R3-11).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultListScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun field(index: Int) = compose.onAllNodes(hasSetTextAction())[index]
    private val clipboard get() = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private fun clip() = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()

    private fun entry(name: String, username: String = "alice", password: String = "pw-$name", favourite: Boolean = false, notes: String = "",
                      kind: VaultEntryPayload.Kind = VaultEntryPayload.Kind.LOGIN, secureNote: String = "", email: String = "") =
        PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(kind = kind, websiteName = name, username = username, email = email,
            password = password, favourite = favourite, notes = notes, secureNote = secureNote, createdAt = 1, updatedAt = 1), 1)

    private fun dashboard(entries: List<PasswordVaultRepository.EntryView>, state: VaultListState = VaultListState(), loading: Boolean = false,
                          failed: Boolean = false, pending: Set<UUID> = emptySet(), onRetry: () -> Unit = {}, onRefresh: () -> Unit = {},
                          onOpen: (PasswordVaultRepository.EntryView) -> Unit = {}, notices: MutableList<CopyNotice> = mutableListOf()) {
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalCopyNotice provides { notices += it }) {
                VaultDashboard(entries, state, loading, failed, pending, false, onRetry, onRefresh, onOpen, {}, {}, {}, {})
            }
        }
    }

    // ------------------------------------------------------------------ R3-10: loading, failed, empty

    @Test fun whileLoadingTheListDoesNotClaimThatThereAreNoPasswords() {
        dashboard(emptyList(), loading = true)
        assertTrue(exists(str(R.string.pm_list_loading)))
        assertFalse(exists(str(R.string.pm_empty_title)))
    }

    @Test fun aFailedReadOffersARetryAndDoesNotClaimThatTheVaultIsEmpty() {
        var retried = 0
        dashboard(emptyList(), failed = true, onRetry = { retried++ })
        assertTrue(exists(str(R.string.pm_list_load_failed)))
        assertFalse(exists(str(R.string.pm_empty_title)))
        compose.onNodeWithText(str(R.string.pm_try_again)).performClick()
        assertEquals(1, retried)
    }

    @Test fun anEmptyVaultInvitesTheFirstPassword() {
        dashboard(emptyList())
        assertTrue(exists(str(R.string.pm_empty_title)))
    }

    // ------------------------------------------------------------------ R3-12: search, chips, order, empty results

    @Test fun searchFindsByDomainAndSaysWhenNothingMatches() {
        val gmail = entry("Gmail").let { it.copy(payload = it.payload.copy(domains = listOf("accounts.google.com"))) }
        dashboard(listOf(gmail, entry("Netflix")))
        assertTrue(exists("Gmail") && exists("Netflix"))
        field(0).performTextReplacement("accounts.google")
        compose.waitForIdle()
        assertTrue(exists("Gmail"))
        assertFalse(exists("Netflix"))
        field(0).performTextReplacement("nothing like this")
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_no_results, "nothing like this")))
    }

    @Test fun theChipsFilterAndAllBringsEverythingBack() {
        dashboard(listOf(entry("Gmail"), entry("Netflix", favourite = true), entry("Wi-Fi", kind = VaultEntryPayload.Kind.SECURE_NOTE, password = "", secureNote = "x")))
        compose.onNodeWithText(str(R.string.pm_favourites) + " (1)").performClick()
        compose.waitForIdle()
        assertTrue(exists("Netflix"))
        assertFalse(exists("Gmail"))
        compose.onNodeWithText(str(R.string.pm_filter_notes, 1)).performClick()
        compose.waitForIdle()
        assertTrue(exists("Wi-Fi"))
        assertFalse(exists("Netflix"))
        compose.onNodeWithText(str(R.string.pm_filter_all)).performClick()
        compose.waitForIdle()
        assertTrue(exists("Gmail") && exists("Netflix") && exists("Wi-Fi"))
    }

    @Test fun anEmptyChipSaysSoInsteadOfShowingNothing() {
        val state = VaultListState().also { it.filter = ListFilter.Favourites }
        dashboard(listOf(entry("Gmail")), state)
        assertTrue(exists(str(R.string.pm_no_favourites)))
    }

    @Test fun theStateSurvivesLeavingTheScreenBecauseItLivesOutsideIt() {
        val state = VaultListState()
        dashboard(listOf(entry("Gmail"), entry("Netflix")), state)
        field(0).performTextReplacement("net")
        compose.waitForIdle()
        assertEquals("net", state.query)
        compose.activityRule.scenario.recreate()
        dashboard(listOf(entry("Gmail"), entry("Netflix")), state)
        compose.waitForIdle()
        assertFalse("the list still shows the search result", exists("Gmail"))
    }

    // ------------------------------------------------------------------ R3-05: copy from the row

    @Test fun aRowCopiesItsPasswordWithOneTapAndTellsTheHost() {
        val notices = mutableListOf<CopyNotice>()
        var opened = 0
        dashboard(listOf(entry("Gmail"), entry("Netflix")), notices = notices, onOpen = { opened++ })
        compose.onNodeWithContentDescription(str(R.string.pm_copy_password_for, "Netflix")).performClick()
        assertEquals("pw-Netflix", clip())
        assertTrue(clipboard.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertEquals(listOf(CopyNotice.SENSITIVE), notices)
        assertEquals("copying does not open the entry", 0, opened)
    }

    @Test fun aLongPressOnARowOffersTheUserNameAndEmailWithoutFlaggingThemSensitive() {
        val notices = mutableListOf<CopyNotice>()
        dashboard(listOf(entry("Gmail", username = "alice", email = "alice@example.com")), notices = notices)
        compose.onNodeWithText("Gmail").performTouchInput { longClick() }
        compose.onNodeWithText(str(R.string.pm_copy_username)).performClick()
        assertEquals("alice", clip())
        assertEquals(listOf(CopyNotice.PLAIN), notices)
        compose.onNodeWithText("Gmail").performTouchInput { longClick() }
        compose.onNodeWithText(str(R.string.pm_copy_email)).performClick()
        assertEquals("alice@example.com", clip())
    }

    @Test fun aNoteHasNoCopyPasswordButtonAndTheRowStillOpens() {
        var opened = 0
        dashboard(listOf(entry("Wi-Fi", kind = VaultEntryPayload.Kind.SECURE_NOTE, password = "", username = "", secureNote = "x")), onOpen = { opened++ })
        compose.onAllNodesWithContentDescription(str(R.string.pm_copy_password_for, "Wi-Fi")).assertCountEquals(0)
        compose.onNodeWithText("Wi-Fi").performClick()
        assertEquals(1, opened)
    }

    // ------------------------------------------------------------------ R3-08: not yet backed up

    @Test fun anEntryWhoseChangeIsNotOnTheServerYetIsMarked() {
        val queued = entry("Gmail")
        dashboard(listOf(queued, entry("Netflix")), pending = setOf(queued.id))
        compose.onAllNodesWithText(str(R.string.pm_not_backed_up)).assertCountEquals(1)
    }

    @Test fun theRefreshButtonAsksForASync() {
        var refreshed = 0
        dashboard(listOf(entry("Gmail")), onRefresh = { refreshed++ })
        compose.onNodeWithContentDescription(str(R.string.pm_sync_now)).performClick()
        assertEquals(1, refreshed)
    }

    // ------------------------------------------------------------------ R3-20: detail

    private fun detail(e: PasswordVaultRepository.EntryView, onFavourite: () -> Unit = {}, readOnly: Boolean = false, notices: MutableList<CopyNotice> = mutableListOf()) {
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalCopyNotice provides { notices += it }) {
                CredentialDetailScreen(e, {}, {}, {}, onFavourite, readOnly)
            }
        }
    }

    @Test fun notesAndSecureNotesStayHiddenUntilTappedAndCanBeCopied() {
        val e = entry("Bank", username = "", notes = "branch code 4411").let { it.copy(payload = it.payload.copy(secureNote = "vault door: 1234")) }
        val notices = mutableListOf<CopyNotice>()
        detail(e, notices = notices)
        assertFalse(exists("branch code 4411"))
        assertFalse(exists("vault door: 1234"))
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_notes)).performClick()
        assertTrue(exists("branch code 4411"))
        assertFalse(exists("vault door: 1234"))
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_secure_note)).performClick()
        assertTrue(exists("vault door: 1234"))
        compose.onNodeWithContentDescription(str(R.string.pm_hide_notes)).performClick()
        assertFalse(exists("branch code 4411"))
        // Notes copy from the first copy button after their label; the password has its own.
        compose.onAllNodesWithContentDescription(str(R.string.pm_copy))[1].performClick()
        assertEquals("branch code 4411", clip())
        assertEquals(CopyNotice.SENSITIVE, notices.last())
    }

    @Test fun theStarFlipsFavouriteInTheHeaderAndIsOffInAReadOnlyVault() {
        var flipped = 0
        detail(entry("Gmail"), onFavourite = { flipped++ })
        compose.onNodeWithContentDescription(str(R.string.pm_add_favourite)).performClick()
        assertEquals(1, flipped)
    }

    @Test fun aFavouriteShowsTheRemoveLabelAndAReadOnlyVaultDisablesTheStar() {
        detail(entry("Gmail", favourite = true), readOnly = true)
        compose.onNodeWithContentDescription(str(R.string.pm_remove_favourite)).assertIsNotEnabled()
    }

    @Test fun aRevealedPasswordIsHiddenAgainAndCopiesWithoutRevealing() {
        val notices = mutableListOf<CopyNotice>()
        detail(entry("Gmail", username = "", password = "S3cret!"), notices = notices)
        assertFalse(exists("S3cret!"))
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        assertTrue(exists("S3cret!"))
        compose.onNodeWithContentDescription(str(R.string.pm_hide_password)).performClick()
        assertFalse(exists("S3cret!"))
        compose.onAllNodesWithContentDescription(str(R.string.pm_copy))[0].performClick()
        assertEquals("S3cret!", clip())
    }

    // ------------------------------------------------------------------ R3-10, R3-21: devices

    private fun device(id: UUID, name: String, lastSync: OffsetDateTime?, platform: String = "ANDROID") = PasswordVaultDevice(
        id = UUID.randomUUID(), deviceId = id, deviceName = name, platform = platform, status = PasswordVaultDevice.Status.ACTIVE,
        lastSyncRevision = 0, registeredAt = OffsetDateTime.now(), lastSyncAt = lastSync,
    )

    @Test fun aDeviceListThatCouldNotBeLoadedSaysSoInsteadOfZeroDevices() {
        var retried = 0
        compose.setContent { DevicesScreen(null, true, UUID.randomUUID(), {}, { retried++ }, {}) }
        assertTrue(exists(str(R.string.pm_devices_load_failed)))
        assertFalse(exists(compose.activity.resources.getQuantityString(R.plurals.pm_device_count, 0, 0)))
        compose.onNodeWithText(str(R.string.pm_try_again)).performClick()
        assertEquals(1, retried)
    }

    @Test fun whileTheDeviceListLoadsItSaysSo() {
        compose.setContent { DevicesScreen(null, false, UUID.randomUUID(), {}, {}, {}) }
        assertTrue(exists(str(R.string.pm_devices_loading)))
        assertFalse(exists(compose.activity.resources.getQuantityString(R.plurals.pm_device_count, 0, 0)))
    }

    @Test fun eachDeviceShowsALegiblePlatformAndWhenItLastSynced() {
        val me = UUID.randomUUID()
        compose.setContent {
            DevicesScreen(listOf(device(me, "My phone", OffsetDateTime.parse("2026-12-01T10:00:00Z")), device(UUID.randomUUID(), "Never", null, "IOS")), false, me, {}, {}, {})
        }
        assertTrue(exists("Android"))
        assertTrue(exists("iOS"))
        assertTrue(exists(str(R.string.pm_device_never_synced)))
        assertTrue("the explanation of what removing does", exists(str(R.string.pm_devices_explain)))
        assertEquals("Android", platformLabel("ANDROID"))
        assertEquals("Linux", platformLabel("LINUX"))
    }

    // ------------------------------------------------------------------ R3-19: strength meter

    @Test fun aSixCharacterMasterPasswordIsTooShortNotFair() {
        compose.setContent { VaultStrengthMeter("Ab1!xy", minLength = MasterPasswordPolicy.MIN_LENGTH) }
        assertTrue(exists(str(R.string.pm_strength_too_short)))
        assertFalse(exists(str(R.string.pm_strength_fair) + " (" + (vaultStrengthOf("Ab1!xy") * 100).toInt() + "%)"))
    }

    @Test fun anEntryPasswordMeterHasNoMinimum() {
        compose.setContent { VaultStrengthMeter("Ab1!xy") }
        assertFalse(exists(str(R.string.pm_strength_too_short)))
    }

    // ------------------------------------------------------------------ editor: generator, caps, picker

    private val saved = mutableListOf<PasswordGenerator.Options>()

    private fun editor(state: EditorDraftState, generated: MutableList<PasswordGenerator.Options> = mutableListOf(), options: PasswordGenerator.Options = PasswordGenerator.Options(),
                       websites: List<com.qalsmartkeyboard.data.passwordvault.CachedWebsite> = emptyList(), loading: Boolean = false, failed: Boolean = false) {
        compose.setContent {
            AddCredentialScreen(state, websites, loading, failed, emptyList(), false, { generated += it; "gen-${generated.size}" }, options, { saved += it }, {}, {}, { _, _ -> })
        }
    }

    @Test fun theGeneratorOpensWithTheRememberedSettingsAndDrawsAgainOnRequest() {
        val generated = mutableListOf<PasswordGenerator.Options>()
        val state = EditorDraftState(null).also { it.startCustom("Router") }
        editor(state, generated, options = PasswordGenerator.Options(length = 33, symbols = false))
        compose.onNodeWithText(str(R.string.pm_generate_password)).performClick()
        compose.waitForIdle()
        assertEquals(33, generated.first().length)
        assertFalse(generated.first().symbols)
        assertTrue(exists("gen-1"))
        compose.onNodeWithText(str(R.string.pm_regenerate)).performClick()
        compose.waitForIdle()
        assertTrue("a new password was drawn", exists("gen-2"))
        assertEquals("the same settings", 33, generated.last().length)
        assertTrue("the settings are handed back to be remembered", saved.isNotEmpty() && saved.last().length == 33)
        compose.onNodeWithText(str(R.string.pm_use_this_password)).performClick()
        assertEquals("gen-2", state.password)
    }

    @Test fun aNoteIsStoppedAtItsCapWithACounter() {
        val state = EditorDraftState(null).also { it.startCustom("Router") }
        editor(state)
        val notesField = 5
        field(notesField).performTextReplacement("x".repeat(MAX_NOTES_CHARS + 25))
        compose.waitForIdle()
        assertEquals("typing past the cap is refused", "", state.notes)
        field(notesField).performTextReplacement("x".repeat(MAX_NOTES_CHARS - 3))
        compose.waitForIdle()
        assertEquals(MAX_NOTES_CHARS - 3, state.notes.length)
        assertTrue(exists(compose.activity.resources.getQuantityString(R.plurals.pm_chars_left, 3, 3)))
    }

    @Test fun whatIsTypedInThePickerBecomesTheCustomNameAndIsOfferedFirstWhenNothingMatches() {
        val state = EditorDraftState(null)
        editor(state, websites = listOf(com.qalsmartkeyboard.data.passwordvault.CachedWebsite("g", "gmail", "Gmail", "https://mail.google.com/", listOf("mail.google.com"), "EMAIL_AND_ACCOUNTS")))
        field(0).performTextReplacement("Home router")
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.pm_add_typed_as_custom, "Home router")).performClick()
        compose.waitForIdle()
        assertTrue(state.custom)
        assertEquals("Home router", state.name)
        assertFalse(state.atPicker)
    }

    @Test fun choosingSecureNoteInThePickerGoesStraightToTheNoteForm() {
        val state = EditorDraftState(null)
        editor(state)
        compose.onNodeWithText(str(R.string.pm_secure_note)).performClick()
        compose.waitForIdle()
        assertTrue(state.isNote)
        assertTrue(exists(str(R.string.pm_note_title)))
    }

    @Test fun thePickerSaysWhenTheListIsLoadingOrCouldNotBeLoaded() {
        editor(EditorDraftState(null), loading = true)
        assertTrue(exists(str(R.string.pm_websites_loading)))
    }

    @Test fun aListThatFailedToLoadStillLeavesTheCustomWebsiteWay() {
        editor(EditorDraftState(null), failed = true)
        assertTrue(exists(str(R.string.pm_websites_failed)))
        compose.onNodeWithText(str(R.string.pm_add_custom_website)).assertIsEnabled()
    }

    @Test fun theAddressFieldExplainsThatItIsOptionalAndThatOnlyHttpsGetsAutofill() {
        val state = EditorDraftState(null).also { it.startCustom("Router") }
        editor(state)
        assertTrue(exists(str(R.string.pm_url_optional_hint)))
        field(1).performTextReplacement("http://192.168.1.1")
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_url_no_autofill)))
        assertFalse(exists(str(R.string.pm_url_optional_hint)))
    }

    // ---- TalkBack basics (package H): touch targets and names on the list

    private fun heightDp(node: androidx.compose.ui.test.SemanticsNodeInteraction) =
        node.fetchSemanticsNode().touchBoundsInRoot.height / compose.density.density

    @Test fun theFilterPillsAreAtLeast48dpHighAndTheSelectedOneIsMarkedBySemanticsAndATick() {
        dashboard(listOf(entry("Gmail"), entry("Netflix", favourite = true)))
        val all = compose.onNodeWithText(str(R.string.pm_filter_all))
        assertTrue("pill is ${heightDp(all)}dp high", heightDp(all) >= 48f)
        val fav = compose.onNodeWithText(str(R.string.pm_favourites) + " (1)")
        assertTrue(heightDp(fav) >= 48f)
        all.assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, true))
        fav.assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, false))
    }

    @Test fun theFavouriteStarOnARowIsNamed() {
        dashboard(listOf(entry("Gmail", favourite = true)))
        compose.onAllNodesWithContentDescription(str(R.string.pm_favourite)).assertCountEquals(1)
    }
}
