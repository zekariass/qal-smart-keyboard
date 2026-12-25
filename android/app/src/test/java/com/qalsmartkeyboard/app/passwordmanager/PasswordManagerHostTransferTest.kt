package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.privacy.PrivacyRig
import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.ZekeyExport
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Import and export through the real host, repository and a fake server and a fake system file picker (package G). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class PasswordManagerHostTransferTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
    private val rig = PrivacyRig()
    private val server = FakeVaultServer()
    private val pw = "correct horse battery"

    @Before fun setUp() {
        rig.start()
        rig.route = server::dispatch
    }

    @After fun tearDown() {
        rig.stop()
    }

    // ------------------------------------------------------------------ helpers

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun plural(id: Int, n: Int) = compose.activity.resources.getQuantityString(id, n, n)

    private fun repo() = PasswordVaultRepository(
        compose.activity,
        rig.clients.api(::PasswordVaultApi),
        rig.clients.api(::PasswordWebsiteCatalogApi), "Test", accountId = { "user-a" },
    )

    private fun login(site: String, password: String = "secret-1", username: String = "alice", url: String = "https://$site.example.com/") = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = site, websiteUrl = url, domains = listOf("$site.example.com"),
        username = username, password = password, createdAt = 1, updatedAt = 1,
    )

    private fun openVaultWith(vararg payloads: VaultEntryPayload): PasswordVaultRepository {
        val repository = repo()
        runBlocking {
            repository.createVault(pw.toCharArray())
            payloads.forEach { repository.saveEntry(it) }
        }
        return repository
    }

    /** Answers every picker with [answer] (changeable) and records what each launch was given. */
    private class FakePicker(var answer: Uri?) : ActivityResultRegistry() {
        val launched = mutableListOf<Any?>()
        /** Runs while the picker is "open", before it answers (a lock while the app is in the background). */
        var whileOpen: () -> Unit = {}
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += input
            whileOpen()
            dispatchResult(requestCode, answer)
        }
    }

    private fun showHost(repository: PasswordVaultRepository, picker: ActivityResultRegistry) {
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = picker }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                PasswordManagerHost(repository, AccountStatus.Registered, onSignIn = {}, onBack = {})
            }
        }
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(timeoutMs: Long = 60_000, condition: () -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (!condition()) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeByFrame()
            if (condition()) return
            Thread.sleep(10)
            if (System.nanoTime() > end) throw AssertionError("Condition still not satisfied after $timeoutMs ms")
        }
    }
    private fun waitText(text: String) = waitFor { shown(text) }
    private fun waitGone(text: String) = waitFor { !shown(text) }
    private fun click(text: String) = compose.onNodeWithText(text).performClick()
    private fun field(index: Int) = compose.onAllNodes(hasSetTextAction())[index]

    private fun tempFile(text: String = "") = File.createTempFile("zekey-transfer", ".tmp").apply { writeText(text); deleteOnExit() }

    private fun vaultViewModel(): VaultViewModel =
        ViewModelProvider(compose.activity, viewModelFactory { initializer<VaultViewModel> { VaultViewModel() } })[VaultViewModel::class.java]

    private fun openSecurity() {
        waitFor { compose.onAllNodesWithTag(VaultTestTags.SECURITY_CARD).fetchSemanticsNodes().isNotEmpty() }
        // The list lays out over a few frames (the search field above the card gets its height after the first one); a tap during that
        // would land on the card's old place.
        repeat(30) { ShadowLooper.idleMainLooper(); compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag(VaultTestTags.SECURITY_CARD).performSemanticsAction(SemanticsActions.OnClick) // its click action: a touch can miss while the list settles
        waitText(str(R.string.pm_import_title))
    }

    private fun startImportFrom(repository: PasswordVaultRepository, file: File): FakePicker {
        val picker = FakePicker(Uri.fromFile(file))
        showHost(repository, picker)
        openSecurity()
        click(str(R.string.pm_import_title))
        waitText(str(R.string.pm_import_choose))
        return picker
    }

    /**
     * Every vault file that holds [secret] in plain text. The vault saves through a temp file and a rename on a background
     * thread, so a scan can meet a file being written (Windows locks it) or one renamed away: such a scan is repeated, it
     * never skips the file, so a plain-text temp file is still caught.
     */
    private fun plainTextOnDisk(secret: String): List<File> {
        val dir = File(compose.activity.noBackupFilesDir, "password-vault")
        var lastError: java.io.IOException? = null
        repeat(40) {
            try {
                return dir.walkTopDown().filter { it.isFile && secret in it.readText() }.toList()
            } catch (e: java.io.IOException) {
                lastError = e
                Thread.sleep(50)
            }
        }
        throw AssertionError("the vault files stayed unreadable", lastError)
    }

    private val chrome = """
        name,url,username,password,note
        Shop,https://shop.example.com/,alice,secret-1,Billing
        Fresh,https://fresh.example.com/,bob,fresh-secret,
        Broken,https://broken.example.com/,carl,,
    """.trimIndent() + "\n"

    // ------------------------------------------------------------------ import

    @Test fun aCsvIsPreviewedThenImportedAndTheReminderToDeleteTheFileIsShown() {
        val repository = openVaultWith(login("Shop"))
        val file = tempFile(chrome)
        val picker = startImportFrom(repository, file)
        assertTrue(shown(str(R.string.pm_import_plain_warning)))

        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_preview_title))
        assertEquals(1, picker.launched.size)
        assertTrue(shown(str(R.string.pm_import_format, str(R.string.pm_import_format_chrome))))
        assertTrue(shown(str(R.string.pm_import_count_duplicates)))
        assertTrue(shown(str(R.string.pm_import_count_invalid)))
        assertEquals("nothing is stored before the button", 1, runBlocking { repository.entries() }.size)
        // The duplicate (same site, user name and password) is skipped by default: one new entry.
        waitText(plural(R.plurals.pm_import_action, 1))

        click(str(R.string.pm_import_dup_keep))
        waitText(plural(R.plurals.pm_import_action, 2))
        click(plural(R.plurals.pm_import_action, 2))
        waitText(str(R.string.pm_import_done_title))
        assertTrue("the reminder", shown(str(R.string.pm_import_done_plain)))
        assertTrue(shown(compose.activity.resources.getQuantityString(R.plurals.pm_orphan_imported, 2, 2)))

        val stored = runBlocking { repository.entries() }.map { "${it.payload.websiteName}:${it.payload.password}" }.sorted()
        assertEquals(listOf("Fresh:fresh-secret", "Shop:secret-1", "Shop:secret-1"), stored)
        assertTrue("stored encrypted, never as plain text", plainTextOnDisk("fresh-secret").isEmpty())

        click(str(R.string.pm_import_done_action))
        waitText(str(R.string.pm_security))
        assertNull("the parsed entries are gone", vaultViewModel().import)
    }

    @Test fun skippingDuplicatesImportsOnlyTheNewEntry() {
        val repository = openVaultWith(login("Shop"))
        startImportFrom(repository, tempFile(chrome))
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_preview_title))
        click(plural(R.plurals.pm_import_action, 1))
        waitText(str(R.string.pm_import_done_title))
        assertEquals(setOf("Shop", "Fresh"), runBlocking { repository.entries() }.map { it.payload.websiteName }.toSet())
    }

    @Test fun cancellingThePickerImportsNothingAndStaysOnTheFirstStep() {
        val repository = openVaultWith(login("Shop"))
        val picker = startImportFrom(repository, tempFile(chrome))
        picker.answer = null
        click(str(R.string.pm_import_choose))
        compose.waitForIdle()
        assertTrue(shown(str(R.string.pm_import_choose)))
        assertFalse(shown(str(R.string.pm_import_preview_title)))
        assertEquals(1, runBlocking { repository.entries() }.size)
    }

    @Test fun aFileThatIsNotAPasswordExportShowsAClearError() {
        val repository = openVaultWith(login("Shop"))
        startImportFrom(repository, tempFile("hello,world\n1,2\n"))
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_err_unrecognised))
        assertTrue("still on the first step", shown(str(R.string.pm_import_choose)))
        assertEquals(1, runBlocking { repository.entries() }.size)
    }

    @Test fun anEmptyFileAndAnUnreadableFileAreExplained() {
        val repository = openVaultWith(login("Shop"))
        val picker = startImportFrom(repository, tempFile(""))
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_err_empty))
        picker.answer = Uri.parse("content://no.such.documents.provider/document/1")
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_err_unreadable))
    }

    @Test fun backFromThePreviewDropsTheParsedEntriesAndLockingWipesThem() {
        val repository = openVaultWith(login("Shop"))
        startImportFrom(repository, tempFile(chrome))
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_preview_title))
        assertTrue(vaultViewModel().import?.plan != null)

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitText(str(R.string.pm_import_choose))
        assertNull(vaultViewModel().import?.plan)

        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_preview_title))
        assertTrue(vaultViewModel().import?.plan != null)
        repository.lock()
        waitText(str(R.string.pm_unlock_title))
        assertNull("locking drops the import and what it holds", vaultViewModel().import)
    }

    @Test fun aZekeyExportAsksForItsPasswordAndImportsIdenticalEntries() {
        val repository = openVaultWith(login("Existing"))
        val exported = listOf(login("Mail", "m-1").copy(notes = "kept", favourite = true, updatedAt = 777, createdAt = 555), login("Bank", "b-1"))
        val file = File.createTempFile("zekey-export", ".json").apply {
            writeBytes(ZekeyExport.encrypt(exported, "export pass 123".toCharArray(), 1L, VaultCrypto.KdfParameters(8192, 1, 1))); deleteOnExit()
        }
        startImportFrom(repository, file)
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_zekey_title))

        field(0).performTextReplacement("not the password")
        click(str(R.string.pm_import_zekey_open))
        waitText(str(R.string.pm_import_err_wrong_password))
        assertEquals("still asking", 1, compose.onAllNodesWithText(str(R.string.pm_import_zekey_open)).fetchSemanticsNodes().size)

        field(0).performTextReplacement("export pass 123")
        click(str(R.string.pm_import_zekey_open))
        waitText(str(R.string.pm_import_preview_title))
        assertTrue(shown(str(R.string.pm_import_format, str(R.string.pm_import_format_zekey))))
        click(plural(R.plurals.pm_import_action, 2))
        waitText(str(R.string.pm_import_done_title))
        assertTrue("the encrypted file gets the short reminder", shown(str(R.string.pm_import_done_encrypted)))

        val stored = runBlocking { repository.entries() }.map { it.payload }.associateBy { it.websiteName }
        assertEquals(exported[0], stored.getValue("Mail"))
        assertEquals(exported[1], stored.getValue("Bank"))
    }

    @Test fun aFileChosenWhileTheVaultLockedContinuesAfterTheNextUnlock() {
        val repository = openVaultWith(login("Shop"))
        val picker = startImportFrom(repository, tempFile(chrome))
        picker.whileOpen = { repository.lock() }
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_unlock_title))
        assertNull("nothing is read while locked", vaultViewModel().import?.plan)
        assertTrue("only the address waits", vaultViewModel().pendingImportUri != null)

        field(0).performTextReplacement(pw)
        field(0).performImeAction()
        waitText(str(R.string.pm_import_preview_title))
        assertNull(vaultViewModel().pendingImportUri)
    }

    @Test fun theEmptyListOffersTheImportToo() {
        val repository = openVaultWith()
        val picker = FakePicker(Uri.fromFile(tempFile(chrome)))
        showHost(repository, picker)
        waitText(str(R.string.pm_empty_title))
        click(str(R.string.pm_import_title))
        waitText(str(R.string.pm_import_choose))
        click(str(R.string.pm_import_choose))
        waitText(str(R.string.pm_import_preview_title))
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitText(str(R.string.pm_import_choose))
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitText(str(R.string.pm_empty_title))
    }

    @Test fun aReadOnlyVaultCannotStartAnImport() {
        val repository = openVaultWith(login("Shop"))
        // A vault the server no longer holds: another device deletes it, then this one syncs.
        val elsewhere = PasswordVaultRepository(
            object : ContextWrapper(compose.activity) {
                override fun getNoBackupFilesDir(): File = File(compose.activity.filesDir, "devices/elsewhere").also { it.mkdirs() }
            },
            rig.clients.api(::PasswordVaultApi), rig.clients.api(::PasswordWebsiteCatalogApi), "Elsewhere", accountId = { "user-a" },
        )
        runBlocking { elsewhere.unlockVault(pw.toCharArray()); elsewhere.deleteVault(); repository.syncNow() }
        assertTrue(repository.syncState.value.readOnly)
        showHost(repository, FakePicker(null))
        openSecurity()
        click(str(R.string.pm_import_title))
        waitText(str(R.string.pm_import_choose))
        compose.onNodeWithText(str(R.string.pm_import_choose)).assertIsNotEnabled()
        assertTrue(shown(str(R.string.pm_ro_save_blocked)))
    }

    // ------------------------------------------------------------------ export

    private fun startExport(repository: PasswordVaultRepository, target: File?): FakePicker {
        val picker = FakePicker(target?.let(Uri::fromFile))
        showHost(repository, picker)
        openSecurity()
        click(str(R.string.pm_export_vault))
        waitText(str(R.string.pm_export_save_encrypted))
        return picker
    }

    @Test fun theEncryptedExportUsesTheSystemPickerAndOpensWithTheMasterPasswordOnly() {
        val repository = openVaultWith(login("Shop", "secret-1"), login("Mail", "secret-2"))
        val target = tempFile()
        val picker = startExport(repository, target)

        compose.onNodeWithText(str(R.string.pm_export_save_encrypted)).assertIsNotEnabled()
        field(0).performTextReplacement("not the master password")
        click(str(R.string.pm_export_save_encrypted))
        waitText(str(R.string.pm_err_wrong_password))
        assertTrue("no picker for a wrong password", picker.launched.isEmpty())
        assertEquals(0L, target.length())

        field(0).performTextReplacement(pw)
        click(str(R.string.pm_export_save_encrypted))
        waitFor { target.length() > 0 }
        waitText(str(R.string.pm_export_saved))
        val name = picker.launched.single() as String
        assertTrue(name, Regex("zekey-vault-export-\\d{4}-\\d{2}-\\d{2}\\.json").matches(name))

        val text = target.readText()
        assertFalse("no password in the clear", text.contains("secret-1") || text.contains("Shop"))
        val back = ZekeyExport.decrypt(target.readBytes(), pw.toCharArray())
        assertEquals(setOf("Shop" to "secret-1", "Mail" to "secret-2"), back.map { it.websiteName to it.password }.toSet())
        assertEquals("back on the settings", true, shown(str(R.string.pm_security)))
    }

    @Test fun aSeparateExportPasswordIsCheckedForStrengthAndUsedAfterTheMasterPassword() {
        val repository = openVaultWith(login("Shop", "secret-1"))
        val target = tempFile()
        val picker = startExport(repository, target)
        click(str(R.string.pm_export_use_own))
        field(0).performTextReplacement("short")
        field(1).performTextReplacement("short")
        compose.onNodeWithText(str(R.string.pm_export_save_encrypted)).assertIsNotEnabled()
        field(0).performTextReplacement("a long enough export password")
        field(1).performTextReplacement("something different")
        compose.onNodeWithText(str(R.string.pm_export_save_encrypted)).assertIsNotEnabled()
        field(1).performTextReplacement("a long enough export password")
        compose.onNodeWithText(str(R.string.pm_export_save_encrypted)).assertIsEnabled().performClick()
        // V2 M5: whoever picks the export password can open the file, so the master password (or fingerprint) comes first.
        waitText(str(R.string.pm_export_own_reauth_title))
        assertTrue("no picker before the person proved who they are", picker.launched.isEmpty())
        field(0).performTextReplacement("not the master password")
        click(str(R.string.pm_export_save_encrypted))
        waitText(str(R.string.pm_err_wrong_password))
        assertTrue("no picker for a wrong master password", picker.launched.isEmpty())
        assertEquals(0L, target.length())
        field(0).performTextReplacement(pw)
        click(str(R.string.pm_export_save_encrypted))
        waitFor { target.length() > 0 }
        waitText(str(R.string.pm_export_saved))
        assertEquals("secret-1", ZekeyExport.decrypt(target.readBytes(), "a long enough export password".toCharArray()).single().password)
        try {
            ZekeyExport.decrypt(target.readBytes(), pw.toCharArray())
            throw AssertionError("the master password must not open an export with its own password")
        } catch (_: com.qalsmartkeyboard.data.passwordvault.ImportException) {
        }
    }

    @Test fun cancellingTheExportPickerWritesNothing() {
        val repository = openVaultWith(login("Shop"))
        val picker = startExport(repository, null)
        field(0).performTextReplacement(pw)
        click(str(R.string.pm_export_save_encrypted))
        waitFor { picker.launched.isNotEmpty() }
        compose.waitForIdle()
        assertFalse(shown(str(R.string.pm_export_saved)))
        assertTrue("still on the export screen", shown(str(R.string.pm_export_save_encrypted)))
        assertNull(vaultViewModel().pendingExport)
    }

    @Test fun anEmptyVaultHasNothingToExport() {
        val repository = openVaultWith()
        val picker = startExport(repository, tempFile())
        field(0).performTextReplacement(pw)
        click(str(R.string.pm_export_save_encrypted))
        waitText(str(R.string.pm_export_empty))
        assertTrue(picker.launched.isEmpty())
    }

    @Test fun thePlainCsvNeedsTheMasterPasswordAndAWarningThenWritesReadableCsv() {
        val repository = openVaultWith(login("Shop", "secret-1"))
        val target = tempFile()
        val picker = startExport(repository, target)
        assertTrue("a separate, marked action", shown(str(R.string.pm_export_plain_title)))
        click(str(R.string.pm_export_plain_action))
        waitText(str(R.string.pm_export_plain_warning))
        assertTrue("no picker before the confirmation", picker.launched.isEmpty())

        field(0).performTextReplacement("not the master password")
        click(str(R.string.pm_export_plain_confirm))
        waitText(str(R.string.pm_err_wrong_password))
        assertTrue(picker.launched.isEmpty())
        assertEquals(0L, target.length())

        field(0).performTextReplacement(pw)
        click(str(R.string.pm_export_plain_confirm))
        waitFor { target.length() > 0 }
        waitText(str(R.string.pm_export_plain_saved))
        val name = picker.launched.single() as String
        assertTrue(name, Regex("zekey-passwords-\\d{4}-\\d{2}-\\d{2}\\.csv").matches(name))
        val csv = target.readText()
        assertTrue(csv.startsWith("name,url,username,password,note"))
        assertTrue(csv.contains("secret-1"))
        assertNull("the picker request is dropped after writing", vaultViewModel().pendingExport)
    }

    @Test fun cancellingThePlainCsvPickerWritesNothingAndHoldsNoPlainText() {
        val repository = openVaultWith(login("Shop", "secret-1"))
        val picker = startExport(repository, null)
        click(str(R.string.pm_export_plain_action))
        waitText(str(R.string.pm_export_plain_warning))
        field(0).performTextReplacement(pw)
        click(str(R.string.pm_export_plain_confirm))
        waitFor { picker.launched.isNotEmpty() }
        compose.waitForIdle()
        assertFalse(shown(str(R.string.pm_export_plain_saved)))
        assertNull(vaultViewModel().pendingExport)
    }

    @Test fun noExportGoesThroughAShareIntentAnyMore() {
        // The old export built an ACTION_SEND with the file's text; the host no longer references it.
        val source = File("src/main/java/com/qalsmartkeyboard/app/passwordmanager/PasswordManagerHost.kt").readText()
        assertFalse(source.contains("ACTION_SEND"))
        assertFalse(source.contains("EXTRA_TEXT"))
        assertFalse(source.contains("createChooser"))
    }
}
