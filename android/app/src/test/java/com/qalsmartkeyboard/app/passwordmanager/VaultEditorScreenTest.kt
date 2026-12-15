package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** The add/edit form: R3-02 (domains), R3-03 (invalid URL), and R3-07 (double Save). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultEditorScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val cert = "AA".repeat(32)
    private val microsoft = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteCatalogId = "ms", websiteName = "Microsoft", websiteUrl = "https://login.live.com/",
        domains = listOf("login.live.com", "login.microsoftonline.com", "microsoft.com"),
        androidPackageNames = listOf("com.microsoft.office.outlook"), signingCertificates = listOf(cert),
        username = "alice", password = "old-secret", createdAt = 10, updatedAt = 20,
    )
    private val saved = mutableListOf<Pair<VaultEntryPayload, UUID>>()

    private fun str(id: Int) = compose.activity.getString(id)
    private fun field(index: Int) = compose.onAllNodes(hasSetTextAction())[index]
    private val nameField = 0
    private val urlField = 1
    private val usernameField = 2
    private val passwordField = 4

    private fun show(initial: VaultEntryPayload?, existing: List<PasswordVaultRepository.EntryView> = emptyList(), busy: () -> Boolean = { false },
                     onSaved: (VaultEntryPayload, UUID) -> Unit = { p, id -> saved += p to id }) {
        val entry = initial?.let { PasswordVaultRepository.EntryView(UUID.randomUUID(), it, 1) }
        compose.setContent {
            val state = remember(entry) { EditorDraftState(entry) }
            AddCredentialScreen(state, emptyList(), false, false, existing, busy(), { "generated" }, PasswordGenerator.Options(), {}, {}, {}, onSaved)
        }
    }

    @Test fun editingOnlyThePasswordKeepsTheCatalogueDomainsAndAppLinks() {
        show(microsoft)
        field(passwordField).performTextReplacement("new-secret")
        compose.onNodeWithText(str(R.string.pm_save)).assertIsEnabled().performClick()
        val payload = saved.single().first
        assertEquals(microsoft.domains, payload.domains)
        assertEquals("ms", payload.websiteCatalogId)
        assertEquals(microsoft.androidPackageNames, payload.androidPackageNames)
        assertEquals(microsoft.signingCertificates, payload.signingCertificates)
        assertEquals("new-secret", payload.password)
    }

    @Test fun anAddressThatIsNotHttpsIsKeptAsTextWithAHintInsteadOfBeingErasedOrRefused() {
        show(microsoft)
        field(urlField).performTextReplacement("http://192.168.1.1/")
        compose.onNodeWithText(str(R.string.pm_url_no_autofill)).assertExists()
        compose.onNodeWithText(str(R.string.pm_save)).assertIsEnabled().performClick()
        val payload = saved.single().first
        assertEquals("http://192.168.1.1/", payload.websiteUrl)
        assertEquals("no autofill domains for an address autofill cannot use", emptyList<String>(), payload.domains)
    }

    @Test fun aLoginWithNoAddressAtAllCanBeSavedLikeAWifiPassword() {
        show(null)
        compose.onNodeWithText(str(R.string.pm_add_custom_website)).performClick()
        field(nameField).performTextReplacement("Home Wi-Fi")
        field(passwordField).performTextReplacement("correct-horse-battery")
        compose.onNodeWithText(str(R.string.pm_save)).assertIsEnabled().performClick()
        val payload = saved.single().first
        assertEquals("Home Wi-Fi", payload.websiteName)
        assertEquals("", payload.websiteUrl)
        assertEquals(emptyList<String>(), payload.domains)
    }

    @Test fun aTapOnAddCustomWebsiteCountsWhenTheWebsiteListArrivesInTheMiddleOfIt() {
        var websites by mutableStateOf(emptyList<CachedWebsite>())
        var loading by mutableStateOf(true)
        compose.setContent {
            val state = remember { EditorDraftState(null) }
            AddCredentialScreen(state, websites, loading, false, emptyList(), false, { "generated" }, PasswordGenerator.Options(), {}, {}, {}, { _, _ -> })
        }
        val button = compose.onNodeWithText(str(R.string.pm_add_custom_website))
        val before = button.fetchSemanticsNode().boundsInRoot
        button.performTouchInput { down(center) }
        compose.runOnIdle {
            websites = listOf(CachedWebsite("g", "gmail", "Gmail", "https://mail.google.com/", listOf("mail.google.com"), "EMAIL_AND_ACCOUNTS"))
            loading = false
        }
        compose.onNodeWithText("Gmail").assertExists()
        assertEquals("the button stays where the finger is", before, button.fetchSemanticsNode().boundsInRoot)
        button.performTouchInput { up() }
        compose.onNodeWithText(str(R.string.pm_website_name)).assertExists()
    }

    @Test fun aBlankNameOnAnEditShowsAFieldErrorAndBlocksSave() {
        show(microsoft)
        field(nameField).performTextReplacement(" ")
        compose.onNodeWithText(str(R.string.pm_name_required)).assertExists()
        compose.onNodeWithText(str(R.string.pm_save)).assertIsNotEnabled()
    }

    @Test fun whileBusyTheButtonIsDisabledAndShowsProgress() {
        var busy by mutableStateOf(false)
        show(microsoft, busy = { busy }) { p, id -> saved += p to id; busy = true }
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.pm_saving)).assertIsNotEnabled().performClick()
        assertEquals("a second tap while saving does nothing", 1, saved.size)
    }

    @Test fun aNewEntryKeepsOneIdSoARepeatedSaveRewritesInsteadOfDuplicating() {
        show(null)
        compose.onNodeWithText(str(R.string.pm_add_custom_website)).performClick()
        field(nameField).performTextReplacement("Router")
        field(urlField).performTextReplacement("192.168.1.1.example")
        field(passwordField).performTextReplacement("pw-1")
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        assertEquals(2, saved.size)
        assertEquals(saved[0].second, saved[1].second)
    }

    @Test fun aSecondLoginForTheSameSiteAndAccountAsksFirst() {
        val other = PasswordVaultRepository.EntryView(UUID.randomUUID(), microsoft, 1)
        show(null, existing = listOf(other))
        compose.onNodeWithText(str(R.string.pm_add_custom_website)).performClick()
        field(nameField).performTextReplacement("Microsoft again")
        field(urlField).performTextReplacement("https://login.live.com/signin")
        field(usernameField).performTextReplacement("Alice")
        field(passwordField).performTextReplacement("pw-2")
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        compose.onNodeWithText(str(R.string.pm_duplicate_login_title)).assertExists()
        assertTrue(saved.isEmpty())
        // The dialog is the last window; the form behind it has a Cancel button of its own.
        compose.onAllNodesWithText(str(R.string.pm_cancel)).onLast().performClick()
        assertTrue(saved.isEmpty())
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        compose.onNodeWithText(str(R.string.pm_duplicate_login_confirm)).performClick()
        assertEquals("Microsoft again", saved.single().first.websiteName)
    }

    @Test fun turningALoginIntoANoteAsksBeforeItDropsTheLoginFields() {
        show(microsoft)
        compose.onNodeWithText(str(R.string.pm_secure_note)).performClick()
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        compose.onNodeWithText(str(R.string.pm_kind_change_title)).assertExists()
        assertTrue(saved.isEmpty())
        compose.onAllNodesWithText(str(R.string.pm_cancel)).onLast().performClick()
        assertTrue(saved.isEmpty())
        compose.onNodeWithText(str(R.string.pm_save)).performClick()
        compose.onNodeWithText(str(R.string.pm_kind_change_confirm)).performClick()
        val note = saved.single().first
        assertEquals(VaultEntryPayload.Kind.SECURE_NOTE, note.kind)
        assertEquals("", note.password)
    }
}
