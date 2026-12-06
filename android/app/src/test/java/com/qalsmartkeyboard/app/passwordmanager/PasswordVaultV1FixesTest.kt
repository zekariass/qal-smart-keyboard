package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.SignedOutReason
import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.Base64

/**
 * Regression tests for the independent review V1 (2026-12-06) of the vault core: each test plays out the reviewer's
 * failure scenario against [FakeVaultServer] and fails without its fix.
 */
class PasswordVaultV1FixesTest : VaultRepositoryTestBase() {

    private fun cryptoBytes(key: String) = Base64.getDecoder().decode(server.vault().crypto[key]!!.jsonPrimitive.content)

    private fun serverParams() = server.vault().crypto["kdfParameters"]!!.jsonObject.let {
        VaultCrypto.KdfParameters(it["memoryKiB"]!!.jsonPrimitive.content.toInt(), it["iterations"]!!.jsonPrimitive.content.toInt(),
            it["parallelism"]!!.jsonPrimitive.content.toInt())
    }

    /** True when [key] opens the server's recovery wrap. */
    private fun recoveryKeyWorks(key: String): Boolean = runCatching {
        VaultCrypto.unwrapDekWithRecovery(VaultCrypto.decodeRecoveryKey(key),
            VaultCrypto.SealedBytes(cryptoBytes("recoveryWrappedDekNonce"), cryptoBytes("recoveryWrappedDekCiphertext")))
    }.isSuccess

    private fun passwordWorks(pw: String): Boolean = runCatching {
        VaultCrypto.unwrapDek(pw.toCharArray(), cryptoBytes("kdfSalt"), serverParams(),
            VaultCrypto.SealedBytes(cryptoBytes("wrappedDekNonce"), cryptoBytes("wrappedDekCiphertext")))
    }.isSuccess

    private fun lastGroup(key: String) = key.substringAfterLast('-')

    /** The passwords of every live entry named [site], as a new device that downloads the server vault sees them. */
    private fun serverPasswordsOf(site: String, device: String = "reader"): List<String> {
        val reader = repo(device)
        assertEquals(UnlockResult.Success, blocking { reader.unlockVault(password) })
        return blocking { reader.entries() }.filter { it.payload.websiteName == site }.map { it.payload.password }.sorted()
    }

    private fun signOut(r: PasswordVaultRepository) {
        account = null
        blocking { r.onAccountChanged(SignedOutReason.SIGNED_OUT).join() }
    }

    private fun signIn(r: PasswordVaultRepository, user: String) {
        server.user = user
        account = user
        blocking { r.onAccountChanged().join() }
    }

    // ------------------------------------------------------------------ H1: a recovery key made elsewhere is kept

    @Test fun aRecoveryKeyMadeOnAnotherDeviceRaisesNoBannerAndIsNeverUndone() {
        val a = repo("phone-1")
        val old = blocking { a.createVault(password) }.recoveryKey
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }

        val fresh = blocking { a.createRecoveryKey() }
        blocking { a.commitRecoveryKey(lastGroup(fresh)) }
        assertFalse(blocking { b.syncNow() }.serverKeyMaterialChanged)

        // Even the "put this phone's password back" action leaves the new recovery key in place.
        blocking { b.reuploadCachedKeyMaterial() }
        assertTrue(recoveryKeyWorks(fresh))
        assertFalse(recoveryKeyWorks(old))
        assertTrue(passwordWorks("correct horse battery"))

        // So does restoring the vault from B after it was deleted on A.
        blocking { a.deleteVault() }
        assertEquals(ServerVaultStatus.MISSING, blocking { b.syncNow() }.serverVault)
        blocking { b.restoreVaultToAccount() }
        assertTrue(recoveryKeyWorks(fresh))
    }

    @Test fun onlyAMasterPasswordChangedElsewhereRaisesTheBannerAndTheNewPasswordClearsIt() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { a.changeMasterPassword(password, "the new passphrase 1".toCharArray()) }
        assertTrue(blocking { b.syncNow() }.serverKeyMaterialChanged)
        b.lock()
        // Decision (V1 M6): an unproven server wrap never locks this phone out; the old password still opens its copy.
        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        assertTrue(b.syncState.value.serverKeyMaterialChanged)
        b.lock()
        assertEquals(UnlockResult.Success, blocking { b.unlockVault("the new passphrase 1".toCharArray()) })
        assertFalse(b.syncState.value.serverKeyMaterialChanged)
        b.lock()
        server.offline = true // from now on only the new password opens this phone
        assertEquals(UnlockResult.WrongPassword, blocking { b.unlockVault(password) })
    }

    // ------------------------------------------------------------------ H2: a pending wrap never overwrites a newer key

    @Test fun aPendingRecoveryKeyNeverOverwritesANewerOneMadeOnAnotherDevice() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        val keyA = blocking { a.createRecoveryKey() }
        server.offline = true
        try {
            blocking { a.commitRecoveryKey(lastGroup(keyA)) }
            fail("offline commit must fail")
        } catch (e: ApiError) {
            // expected: the wrap waits on disk
        }
        server.offline = false
        val keyB = blocking { b.createRecoveryKey() }
        blocking { b.commitRecoveryKey(lastGroup(keyB)) }

        a.lock()
        blocking { a.syncNow() } // the background job, no unlock needed
        assertTrue(recoveryKeyWorks(keyB))
        assertFalse(recoveryKeyWorks(keyA))
        assertFalse(a.recoveryKeyUnconfirmed)
        assertTrue(a.syncState.value.recoveryKeyReplaced)
        assertFalse(a.syncState.value.serverKeyMaterialChanged)
        a.acknowledgeRecoveryKeyReplaced()
        assertFalse(a.syncState.value.recoveryKeyReplaced)
        blocking { a.syncNow() }
        assertTrue(recoveryKeyWorks(keyB))
    }

    @Test fun aPendingRecoveryKeyStillGoesUpAfterAPasswordChangeElsewhereAndKeepsThatPassword() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        val keyA = blocking { a.createRecoveryKey() }
        server.offline = true
        runCatching { blocking { a.commitRecoveryKey(lastGroup(keyA)) } }
        server.offline = false
        blocking { b.changeMasterPassword(password, "changed on b 2026".toCharArray()) }
        blocking { a.syncNow() }
        assertTrue(recoveryKeyWorks(keyA))
        assertTrue(passwordWorks("changed on b 2026"))
        assertFalse(a.recoveryKeyUnconfirmed)
        assertFalse(a.syncState.value.recoveryKeyReplaced)
    }

    // ------------------------------------------------------------------ H3: another account never destroys queued rows

    @Test fun anotherAccountsUnlockKeepsTheFirstAccountsQueuedPasswordsForItsNextUnlock() {
        val phone = repo("phone-1")
        blocking { phone.createVault(password) }
        server.offline = true
        val queued = blocking { phone.saveEntry(login("A-offline", "a-2")) }
        server.offline = false
        signOut(phone)

        signIn(phone, "user-b") // account B, whose vault was created on a tablet, signs in on this phone
        blocking { repo("tablet").createVault("b passphrase 123".toCharArray()) }
        assertEquals(UnlockResult.Success, blocking { phone.unlockVault("b passphrase 123".toCharArray()) })
        assertTrue(blocking { phone.entries() }.isEmpty())
        blocking { phone.saveEntry(login("B-site", "b-1")) }
        assertFalse(server.accepted["user-b"].orEmpty().contains(queued.toString()))
        assertFalse(phone.hasOrphanedVault()) // another account's rows are never offered for import
        phone.lock()
        signOut(phone)

        signIn(phone, "user-a")
        assertEquals(UnlockResult.Success, blocking { phone.unlockVault(password) })
        assertEquals("a-2", phone.passwords()["A-offline"])
        assertTrue(server.vault().entries.containsKey(queued.toString()))
        assertEquals(0, phone.syncState.value.pendingCount)
    }

    @Test fun anotherAccountCreatingAVaultKeepsTheFirstAccountsQueue() {
        val phone = repo("phone-1")
        blocking { phone.createVault(password) }
        server.offline = true
        val queued = blocking { phone.saveEntry(login("A-offline", "a-2")) }
        server.offline = false
        phone.lock()
        signOut(phone)

        signIn(phone, "user-b")
        blocking { phone.createVault("b passphrase 123".toCharArray()) }
        assertTrue(blocking { phone.entries() }.isEmpty())
        phone.lock()
        signOut(phone)

        signIn(phone, "user-a")
        assertEquals(UnlockResult.Success, blocking { phone.unlockVault(password) })
        assertEquals("a-2", phone.passwords()["A-offline"])
        assertTrue(server.vault().entries.containsKey(queued.toString()))
    }

    // ------------------------------------------------------------------ M1: sign-out keeps what exists only here

    @Test fun anExplicitSignOutKeepsRowsTheServerRefused() {
        val a = repo()
        blocking { a.createVault(password) }
        server.maxEntryBytes = 200
        blocking { a.saveEntry(login("Big", "b".repeat(300))) }
        server.maxEntryBytes = 65536
        assertEquals(1, a.syncState.value.rejected.size)
        signOut(a)
        assertTrue(File(vaultDir("phone-1"), "vault.json").exists())
        account = "user-a"
        server.offline = true
        assertEquals(UnlockResult.Success, blocking { a.unlockVault(password) })
        assertEquals("b".repeat(300), a.passwords()["Big"])
        assertEquals(1, a.syncState.value.rejected.size)
    }

    @Test fun anExplicitSignOutKeepsTheOnlyCopyOfAVaultTheServerLost() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        b.lock()
        blocking { a.deleteVault() }
        assertEquals(ServerVaultStatus.MISSING, blocking { b.syncNow() }.serverVault)
        signOut(b)
        assertTrue(File(vaultDir("phone-2"), "vault.json").exists())

        account = "user-a"
        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        blocking { b.restoreVaultToAccount() }
        assertEquals(listOf("g-1"), serverPasswordsOf("Gmail"))
    }

    // ------------------------------------------------------------------ M2: a conflict pulled while locked

    @Test fun aConflictPulledWhileLockedKeepsTheOfflineEditThroughUnlockAndSave() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val gmail = blocking { a.saveEntry(login("Gmail", "p1")) }
        val b = repo("phone-2", syncInline = false)
        blocking { b.unlockVault(password) }
        blocking { b.syncNow() }
        blocking { b.saveEntry(login("Gmail", "p2-from-b"), gmail) } // queued, not uploaded
        blocking { a.saveEntry(login("Gmail", "p3-from-a"), gmail) }
        b.lock()
        blocking { b.syncNow() } // locked: A's version is pulled, B's edit waits

        server.offline = true
        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        fun gmails() = blocking { b.entries() }.filter { it.payload.websiteName == "Gmail" }.map { it.payload.password }.sorted()
        assertEquals(listOf("p2-from-b", "p3-from-a"), gmails())
        // Editing the entry the list shows (A's version) keeps B's offline edit as well.
        val shown = blocking { b.entries() }.first { it.id == gmail }
        blocking { b.saveEntry(shown.payload.copy(notes = "edited on b"), gmail) }
        assertEquals(listOf("p2-from-b", "p3-from-a"), gmails())

        server.offline = false
        blocking { b.syncNow() }
        assertEquals(0, b.syncState.value.pendingCount)
        assertEquals(listOf("p2-from-b", "p3-from-a"), serverPasswordsOf("Gmail"))
    }

    // ------------------------------------------------------------------ M3: repair never overwrites a newer version

    /** A: Mail e-1 (rev 1, backed up), e-2, e-3 (rev 3). C downloads everything (cursor 3). */
    private fun vaultWithABackupAndAThirdPhone(): Pair<PasswordVaultRepository, java.util.UUID> {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val mail = blocking { a.saveEntry(login("Mail", "e-1")) }
        backup = server.backup()
        blocking { a.saveEntry(login("Mail", "e-2"), mail) }
        blocking { a.saveEntry(login("Mail", "e-3"), mail) }
        val c = repo("phone-3", syncInline = false)
        blocking { c.unlockVault(password) }
        blocking { c.syncNow() }
        return c to mail
    }

    private var backup: Pair<Long, List<FakeVaultServer.Entry>>? = null

    /** The server is restored to revision 1; then B edits Mail, which reuses revision 2. */
    private fun restoreAndEditOnB(mail: java.util.UUID) {
        server.restoreBackup(backup!!)
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { b.saveEntry(login("Mail", "b-after-restore"), mail) }
    }

    @Test fun aRollbackNeverUploadsAQueuedEditOverAnotherDevicesNewerVersion() {
        val (c, mail) = vaultWithABackupAndAThirdPhone()
        blocking { c.saveEntry(login("Mail", "c-offline"), mail) } // queued on revision 3
        restoreAndEditOnB(mail)
        blocking { c.syncNow() }
        assertNull(c.syncState.value.lastError)
        assertEquals(0, c.syncState.value.pendingCount)
        assertEquals(listOf("b-after-restore", "c-offline"), serverPasswordsOf("Mail"))
    }

    @Test fun aRollbackNeverReuploadsAnOlderCopyOverAnEditMadeAfterTheRestore() {
        val (c, mail) = vaultWithABackupAndAThirdPhone()
        restoreAndEditOnB(mail)
        blocking { c.syncNow() }
        assertNull(c.syncState.value.lastError)
        assertEquals(listOf("b-after-restore", "e-3"), serverPasswordsOf("Mail"))
    }

    @Test fun aQueuedEditOfTheVersionARestoredVaultHoldsGoesUpWithoutACopy() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val one = blocking { a.saveEntry(login("One", "1")) }
        val c = repo("phone-3")
        blocking { c.unlockVault(password) }
        server.offline = true
        blocking { c.saveEntry(login("One", "edited-on-c"), one) }
        server.offline = false
        server.vault().deleted = true
        blocking { c.syncNow() }
        blocking { c.restoreVaultToAccount() }
        assertEquals(listOf("edited-on-c"), serverPasswordsOf("One"))
        assertEquals(1, blocking { c.entries() }.size)
    }

    // ------------------------------------------------------------------ M4: a restore keeps what the server still held

    @Test fun restoringFromAStaleDeviceKeepsEntriesTheServerStillHeld() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        b.lock() // B knows only Gmail
        blocking { a.saveEntry(login("Bank", "b-1")) }
        blocking { a.deleteVault() } // a mistake on A, which also wipes A's copy

        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        assertEquals(ServerVaultStatus.MISSING, b.syncState.value.serverVault)
        blocking { b.restoreVaultToAccount() }
        assertNull(b.syncState.value.lastError)
        assertEquals(mapOf("Gmail" to "g-1", "Bank" to "b-1"), b.passwords())
        assertEquals(2, blocking { b.entries() }.size) // no duplicate of what both had
        assertEquals(2, server.vault().entries.values.count { !it.deleted })
    }

    // ------------------------------------------------------------------ M5: reset deletes only this device's vault

    @Test fun resetOnAStaleDeviceDeletesOnlyItsOwnVault() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        b.lock()
        blocking { a.deleteVault() }
        blocking { a.createVault("the second vault 1".toCharArray()) }
        blocking { a.saveEntry(login("New", "n-1")) }

        blocking { b.resetVault() } // B forgot the old vault's password
        assertFalse(b.hasLocalVault())
        assertNotNull(server.activeVault("user-a"))
        assertEquals(1, server.vault().entries.size)
        assertNull(blocking { a.syncNow() }.lastError)
        assertFalse(a.syncState.value.readOnly)
    }

    // ------------------------------------------------------------------ L1: every replaced vault is kept

    @Test fun twoReplacedVaultsAreBothKeptAndEachImportsWithItsOwnPassword() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        server.offline = true
        blocking { a.saveEntry(login("OnlyInX", "x-1")) }
        server.offline = false
        a.lock()
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { b.deleteVault() }
        blocking { b.createVault("the vault named y 1".toCharArray()) }
        assertEquals(UnlockResult.Success, blocking { a.unlockVault("the vault named y 1".toCharArray()) })
        server.offline = true
        blocking { a.saveEntry(login("OnlyInY", "y-1")) }
        server.offline = false
        a.lock()
        blocking { b.unlockVault("the vault named y 1".toCharArray()) }
        blocking { b.deleteVault() }
        blocking { b.createVault("the vault named z 1".toCharArray()) }
        assertEquals(UnlockResult.Success, blocking { a.unlockVault("the vault named z 1".toCharArray()) })

        assertTrue(a.hasOrphanedVault())
        assertEquals(1, blocking { a.importOrphanedVault(password) }.importedIds.size)
        assertTrue(a.hasOrphanedVault()) // the other one needs its own password
        assertEquals(1, blocking { a.importOrphanedVault("the vault named y 1".toCharArray()) }.importedIds.size)
        assertFalse(a.hasOrphanedVault())
        assertEquals(mapOf("OnlyInX" to "x-1", "OnlyInY" to "y-1"), a.passwords())
    }

    // ------------------------------------------------------------------ L3: two restores of the same vault

    @Test fun aSecondRestoreOfTheSameVaultSucceedsInsteadOfOfferingASwitch() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        val c = repo("phone-3")
        blocking { c.unlockVault(password) }
        server.vault().deleted = true
        blocking { b.syncNow() }
        blocking { c.syncNow() }
        blocking { b.restoreVaultToAccount() }
        blocking { c.restoreVaultToAccount() }
        assertEquals(ServerVaultStatus.OK, c.syncState.value.serverVault)
        assertFalse(c.syncState.value.readOnly)
        assertEquals(listOf("g-1"), serverPasswordsOf("Gmail"))
    }

    // ------------------------------------------------------------------ L8: the confirmed key leaves memory

    @Test fun aConfirmedRecoveryKeyLeavesMemoryAndARetryNeedsNoTypedGroup() {
        val a = repo()
        blocking { a.createVault(password) }
        val fresh = blocking { a.createRecoveryKey() }
        server.offline = true
        runCatching { blocking { a.commitRecoveryKey(lastGroup(fresh)) } }
        assertNull(a.pendingRecoveryKey())
        assertTrue(a.recoveryKeyUnconfirmed)
        server.offline = false
        blocking { a.commitRecoveryKey("") }
        assertTrue(recoveryKeyWorks(fresh))
        assertFalse(a.recoveryKeyUnconfirmed)
    }

    // ------------------------------------------------------------------ L9: a damaged crypto cache

    @Test fun aDamagedCryptoCacheFallsBackToTheServer() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        a.lock()
        val cache = File(vaultDir("phone-1"), "vault-crypto.json")
        cache.writeText(cache.readText().replace(Regex("\"kdfSalt\":\"[^\"]*\""), "\"kdfSalt\":\"%%%\""))
        server.offline = true
        assertEquals(UnlockResult.OfflineWithoutCache, blocking { a.unlockVault(password) })
        server.offline = false
        assertEquals(UnlockResult.Success, blocking { a.unlockVault(password) })
        assertEquals(mapOf("Gmail" to "g-1"), a.passwords())
        assertFalse(cache.readText().contains("%%%")) // the server's proven copy replaced it
    }

    // ------------------------------------------------------------------ L4: the periodic job

    @Test fun thePeriodicSyncStaysOnlyWhileChangesAreQueued() {
        assertTrue(PasswordVaultSyncWorker.keepPeriodic(VaultSyncState(pendingCount = 2, lastError = VaultSyncError.OFFLINE)))
        assertTrue(PasswordVaultSyncWorker.keepPeriodic(VaultSyncState(pendingCount = 1, lastError = VaultSyncError.SERVER_UNAVAILABLE)))
        assertFalse(PasswordVaultSyncWorker.keepPeriodic(VaultSyncState(pendingCount = 0)))
        assertFalse(PasswordVaultSyncWorker.keepPeriodic(VaultSyncState(pendingCount = 1, serverVault = ServerVaultStatus.MISSING)))
        assertFalse(PasswordVaultSyncWorker.keepPeriodic(VaultSyncState(pendingCount = 1, lastError = VaultSyncError.SIGNED_OUT)))
    }
}
