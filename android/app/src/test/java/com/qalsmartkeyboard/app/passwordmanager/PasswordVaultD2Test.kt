package com.qalsmartkeyboard.app.passwordmanager

import android.net.Uri
import com.qalsmartkeyboard.data.passwordvault.CachedCatalogue
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.LocalVaultStore
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The repository additions of package D2: the account check, pending marks, generator memory, the cached catalogue and the key file. */
class PasswordVaultD2Test : VaultRepositoryTestBase() {

    @Test fun theAccountCheckSaysFalseTrueAndNullOffline() {
        val phone = repo()
        assertEquals("no vault yet", false, blocking { phone.accountVaultExists() })
        blocking { phone.createVault(password) }
        assertEquals("a vault exists", true, blocking { repo("phone-2").accountVaultExists() })
        server.offline = true
        assertNull("cannot be told offline", blocking { repo("phone-2").accountVaultExists() })
    }

    @Test fun anEntrySavedOfflineIsMarkedPendingUntilItSyncs() {
        val phone = repo(syncInline = false)
        blocking { phone.createVault(password) }
        val id = blocking { phone.saveEntry(login("Gmail", "pw-1")) }
        assertTrue("marked while not uploaded", id in phone.syncState.value.pendingIds)
        assertEquals(1, phone.syncState.value.pendingCount)

        blocking { phone.syncNow() }
        assertTrue("cleared after the upload", phone.syncState.value.pendingIds.isEmpty())
    }

    @Test fun theGeneratorRemembersItsSettingsAndKeepsThemInBounds() {
        val phone = repo()
        assertEquals("defaults first", PasswordGenerator.Options(), phone.generatorOptions)
        phone.generatorOptions = phone.generatorOptions.copy(length = 30, symbols = false, excludeAmbiguous = false)
        val again = repo("phone-1").generatorOptions
        assertEquals(30, again.length)
        assertFalse(again.symbols)
        assertFalse(again.excludeAmbiguous)

        phone.generatorOptions = phone.generatorOptions.copy(length = 500)
        assertEquals("clamped to the generator's maximum", 64, phone.generatorOptions.length)
        phone.generatorOptions = phone.generatorOptions.copy(length = 1)
        assertEquals("clamped to the minimum", 12, phone.generatorOptions.length)
    }

    @Test fun theCachedCatalogueIsReadWithoutTheNetwork() {
        val phone = repo()
        assertTrue(blocking { phone.cachedCatalogue() }.isEmpty())
        val site = CachedWebsite("n", "netflix", "Netflix", "https://netflix.com/", listOf("netflix.com"), "ENTERTAINMENT")
        LocalVaultStore(object : android.content.ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = vaultDir("phone-1").parentFile!!
        }).writeCatalogue(CachedCatalogue(1, listOf(site), 1))
        server.offline = true
        assertEquals(listOf("Netflix"), blocking { phone.cachedCatalogue() }.map { it.name })
    }

    @Test fun theRecoveryKeyFileHoldsTheKeyAndReplacesWhatWasThere() {
        val target = File.createTempFile("zekey-key", ".txt").apply { writeText("an old and much longer text that must not survive the new write " + "x".repeat(200)) }
        val key = "ABCD-EFGH-JKLM-NPQR-STUV-WXYZ-2345-6789"
        assertTrue(RecoveryKeyFile.write(app, Uri.fromFile(target), key))
        val text = target.readText()
        assertTrue(text.contains(key))
        assertTrue("says what the file is", text.startsWith(RecoveryKeyFile.contents(app, key).lineSequence().first()))
        assertEquals(RecoveryKeyFile.contents(app, key), text)
        assertEquals("text/plain", RecoveryKeyFile.MIME_TYPE)
    }

    @Test fun anUnwritableTargetIsReportedNotThrown() {
        assertFalse(RecoveryKeyFile.write(app, Uri.parse("content://no.such.documents.provider/document/1"), "KEY"))
        assertFalse(RecoveryKeyFile.write(app, Uri.fromFile(File("/no/such/dir/key.txt")), "KEY"))
    }
}
