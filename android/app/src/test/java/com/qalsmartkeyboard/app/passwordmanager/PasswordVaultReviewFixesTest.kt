package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.SignedOutReason
import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.VaultLimits
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.Base64
import javax.crypto.AEADBadTagException

/** The 2026-12 vault review (R1) fixes and the repository APIs later packages build on, against [FakeVaultServer]. */
class PasswordVaultReviewFixesTest : VaultRepositoryTestBase() {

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

    // ------------------------------------------------------------------ R1-01: a refused row never stalls sync

    @Test fun anOversizedEntryIsRefusedBeforeItIsStored() {
        val a = repo()
        blocking { a.createVault(password) }
        val note = VaultEntryPayload(kind = VaultEntryPayload.Kind.SECURE_NOTE, websiteName = "Keys",
            secureNote = "ሀ".repeat(17_000), createdAt = now, updatedAt = now) // 51,000 UTF-8 bytes
        try {
            blocking { a.saveEntry(note) }
            fail("a payload over 48 KiB must be refused")
        } catch (e: VaultEntryTooLargeException) {
            assertTrue(e.bytes > VaultLimits.MAX_PLAINTEXT_BYTES)
        }
        assertTrue(blocking { a.entries() }.isEmpty())
        assertEquals(0, a.syncState.value.pendingCount)
    }

    @Test fun aRowTheServerRefusesIsSetAsideAndEverythingElseKeepsSyncing() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        // A future server rule refuses one row; it must not block the queue or the downloads.
        server.maxEntryBytes = 200
        val big = blocking { a.saveEntry(login("Big", "b".repeat(300))) }
        server.maxEntryBytes = 65536
        assertEquals(listOf(big), a.syncState.value.rejected.map { it.entryId })
        assertEquals("ciphertext:INVALID", a.syncState.value.rejected.single().reason)
        assertEquals(0, a.syncState.value.pendingCount)
        assertEquals("b".repeat(300), a.passwords()["Big"]) // still readable here

        blocking { a.saveEntry(login("Small", "s-1")) }
        blocking { b.saveEntry(login("FromB", "fb-1")) }
        blocking { a.syncNow() }
        assertEquals("s-1", b.passwords()["Small"])
        assertEquals("fb-1", a.passwords()["FromB"])
        assertNull(a.syncState.value.lastError)

        // Retrying (after the server limit changed back) uploads it.
        blocking { a.retryRejectedUploads() }
        assertTrue(a.syncState.value.rejected.isEmpty())
        blocking { b.syncNow() }
        assertEquals("b".repeat(300), b.passwords()["Big"])
    }

    @Test fun downloadsHappenEvenWhenTheUploadFails() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        // B has a queued row the server refuses with something other than 400/409.
        server.offline = true
        blocking { b.saveEntry(login("Queued", "q-1")) }
        server.offline = false
        beforeRequest = { r -> server.failure = if (r.path!!.contains("entries/batch")) FakeVaultServer.Failure.SERVER_ERROR else null }
        val state = blocking { b.syncNow() }
        server.failure = null
        beforeRequest = {}
        assertEquals(VaultSyncError.SERVER_UNAVAILABLE, state.lastError)
        assertEquals(1, state.pendingCount)
        assertEquals("g-1", b.passwords()["Gmail"]) // R1-01 (3): the pull ran in spite of the failed upload
    }

    // ------------------------------------------------------------------ R1-02: local-first unlock

    @Test fun unlockWithACacheNeedsNoServerAtAll() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        for (failure in FakeVaultServer.Failure.values()) {
            a.lock()
            server.failure = failure
            val before = server.calls["GET /me/password-vault"] ?: 0
            assertEquals(failure.name, UnlockResult.Success, blocking { a.unlockVault(password) })
            assertEquals(mapOf("Gmail" to "g-1"), a.passwords())
            // The only server call is the background sync's, after the vault was already open.
            assertEquals(before + 1, server.calls["GET /me/password-vault"])
        }
        server.failure = null
    }

    @Test fun eachUnlockFailureHasItsOwnResult() {
        blocking { repo("phone-1").createVault(password) }
        val fresh = repo("phone-2")
        assertEquals(UnlockResult.WrongPassword, blocking { fresh.unlockVault("not the password".toCharArray()) })
        server.failure = FakeVaultServer.Failure.DISABLED
        assertEquals(UnlockResult.ServerTrouble(503, "PASSWORD_MANAGER_DISABLED"), blocking { fresh.unlockVault(password) })
        server.failure = FakeVaultServer.Failure.CAPTIVE_PORTAL
        assertTrue(blocking { fresh.unlockVault(password) } is UnlockResult.ServerTrouble)
        server.failure = FakeVaultServer.Failure.RATE_LIMITED
        assertEquals(UnlockResult.ServerTrouble(429, "RATE_LIMITED"), blocking { fresh.unlockVault(password) })
        server.failure = null
        server.offline = true
        assertEquals(UnlockResult.OfflineWithoutCache, blocking { fresh.unlockVault(password) })
        server.offline = false
        account = null
        assertEquals(UnlockResult.SignedOut, blocking { fresh.unlockVault(password) })
        account = "user-b"
        server.user = "user-b"
        assertEquals(UnlockResult.NoVault, blocking { fresh.unlockVault(password) })
        assertFalse(blocking { fresh.unlock(password) }) // the old Boolean form: no vault
    }

    @Test fun aPasswordChangedOnAnotherDeviceOpensWithTheNewPasswordAndRefreshesTheCache() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        b.lock()
        blocking { a.changeMasterPassword(password, "the new passphrase 1".toCharArray()) }
        assertEquals(UnlockResult.Success, blocking { b.unlockVault("the new passphrase 1".toCharArray()) })
        b.lock()
        server.offline = true // the refreshed cache now opens with the new password offline
        assertEquals(UnlockResult.Success, blocking { b.unlockVault("the new passphrase 1".toCharArray()) })
    }

    @Test fun unlockZeroesTheMasterPassword() {
        val a = repo()
        blocking { a.createVault(password) }
        a.lock()
        val typed = password
        blocking { a.unlockVault(typed) }
        assertTrue(typed.all { it == '\u0000' })
    }

    // ------------------------------------------------------------------ R1-03: a 404 never destroys the local copy

    @Test fun aVaultDeletedElsewhereStaysReadableReadOnlyAndCanBeRestored() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        b.lock()
        File(vaultDir("phone-2"), "biometric-dek.json").writeText("""{"entryId":"${server.vault().id}","nonce":"bm9uY2Vub25jZTEy","ciphertext":"Y2lwaGVy"}""")

        blocking { a.deleteVault() } // soft delete on the server
        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        assertEquals(mapOf("Gmail" to "g-1"), b.passwords())
        assertEquals(ServerVaultStatus.MISSING, b.syncState.value.serverVault)
        assertTrue(b.syncState.value.readOnly)
        assertTrue(File(vaultDir("phone-2"), "biometric-dek.json").exists()) // never wiped on a 404
        try {
            blocking { b.saveEntry(login("New", "n-1")) }
            fail("read-only while the server lacks the vault")
        } catch (e: VaultReadOnlyException) {
            // expected
        }

        blocking { b.restoreVaultToAccount() }
        assertFalse(b.syncState.value.readOnly)
        assertEquals(1, server.vault().entries.values.count { !it.deleted })
        wipe("phone-1")
        val reinstalled = repo("phone-1")
        assertEquals(UnlockResult.Success, blocking { reinstalled.unlockVault(password) })
        assertEquals(mapOf("Gmail" to "g-1"), reinstalled.passwords())
    }

    @Test fun theOldKillSwitch404OnlyMakesTheCopyReadOnlyUntilTheServerIsBack() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        server.failure = FakeVaultServer.Failure.DISABLED_AS_404
        assertEquals(VaultSyncError.VAULT_MISSING, blocking { a.syncNow() }.lastError)
        assertEquals(mapOf("Gmail" to "g-1"), a.passwords())
        server.failure = null
        assertEquals(ServerVaultStatus.OK, blocking { a.syncNow() }.serverVault)
        blocking { a.saveEntry(login("Next", "n-1")) }
        assertEquals(2, server.vault().entries.size)
    }

    @Test fun the503SwitchKeepsTheVaultWritableAndQueuesEdits() {
        val a = repo()
        blocking { a.createVault(password) }
        server.failure = FakeVaultServer.Failure.DISABLED
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        assertEquals(VaultSyncError.SERVER_UNAVAILABLE, a.syncState.value.lastError)
        assertFalse(a.syncState.value.readOnly)
        assertEquals(1, a.syncState.value.pendingCount)
        server.failure = null
        blocking { a.syncNow() }
        assertEquals(0, a.syncState.value.pendingCount)
    }

    @Test fun creatingAVaultNeverSilentlyDiscardsLocalEntries() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        server.allVaults.clear() // the vault vanished completely (purged)
        a.lock()
        try {
            blocking { a.createVault("another passphrase 9".toCharArray()) }
            fail("must not clear a snapshot with entries")
        } catch (e: LocalVaultNotEmptyException) {
            // expected
        }
        assertTrue(a.hasLocalVault())
        blocking { a.prepareVault("another passphrase 9".toCharArray()) }
        blocking { a.createPreparedVault(lastGroup(a.preparedRecoveryKey()!!), discardLocalEntries = true) }
        assertTrue(blocking { a.entries() }.isEmpty())
    }

    // ------------------------------------------------------------------ R1-04: the recovery key is shown first and never lost

    @Test fun theRecoveryKeyIsConfirmedBeforeTheVaultExists() {
        val a = repo()
        val key = blocking { a.prepareVault(password) }.recoveryKey
        assertEquals(0, server.calls["POST /me/password-vault"] ?: 0)
        a.lock() // a lock (auto-lock while writing the key down) keeps the prepared key
        assertEquals(key, a.preparedRecoveryKey())
        try {
            blocking { a.createPreparedVault("ZZZZ") }
            fail("a wrong group must not create the vault")
        } catch (e: RecoveryKeyMismatchException) {
            // expected
        }
        assertEquals(0, server.calls["POST /me/password-vault"] ?: 0)
        blocking { a.createPreparedVault(" ${lastGroup(key).lowercase()} ") }
        assertTrue(a.isUnlocked())
        assertTrue(recoveryKeyWorks(key))
        assertNull(a.preparedRecoveryKey())
        assertFalse(a.recoveryKeyUnconfirmed)
    }

    @Test fun aCreateWhoseAnswerWasLostIsRecognisedOnRetry() {
        val a = repo()
        val key = blocking { a.prepareVault(password) }.recoveryKey
        server.dropResponses = 1
        try {
            blocking { a.createPreparedVault(lastGroup(key)) }
        } catch (e: ApiError) {
            blocking { a.createPreparedVault(lastGroup(key)) } // the 409 is our own vault
        }
        assertTrue(a.isUnlocked())
        assertEquals(1, server.allVaults.size)
        assertTrue(recoveryKeyWorks(key))
    }

    @Test fun changingTheMasterPasswordKeepsTheRecoveryKey() {
        val a = repo()
        val key = blocking { a.createVault(password) }.recoveryKey
        blocking { a.changeMasterPassword(password, "a changed passphrase".toCharArray()) }
        assertTrue(recoveryKeyWorks(key))
        assertTrue(passwordWorks("a changed passphrase"))
    }

    @Test fun aNewRecoveryKeyIsShownConfirmedAndCommittedRetrySafely() {
        val a = repo()
        val old = blocking { a.createVault(password) }.recoveryKey
        val fresh = blocking { a.createRecoveryKey() }
        assertTrue(a.recoveryKeyUnconfirmed)
        a.lock()
        assertNull(a.pendingRecoveryKey()) // only shown while unlocked...
        blocking { a.unlockVault(password) }
        assertEquals(fresh, a.pendingRecoveryKey()) // ... but kept across the lock
        assertTrue(recoveryKeyWorks(old)) // nothing sent yet

        server.offline = true
        try {
            blocking { a.commitRecoveryKey(lastGroup(fresh)) }
            fail("offline commit must fail")
        } catch (e: ApiError) {
            // expected
        }
        assertFalse(a.cancelRecoveryKey()) // the upload may have reached the server: it is completed, not dropped
        server.offline = false
        blocking { a.syncNow() } // every sync retries the stored wrap
        assertFalse(a.recoveryKeyUnconfirmed)
        assertTrue(recoveryKeyWorks(fresh))
        assertFalse(recoveryKeyWorks(old))
        assertTrue(passwordWorks("correct horse battery"))
    }

    @Test fun aCommitWhoseAnswerWasLostCompletesAndAWrongGroupChangesNothing() {
        val a = repo()
        val old = blocking { a.createVault(password) }.recoveryKey
        val fresh = blocking { a.createRecoveryKey() }
        try {
            blocking { a.commitRecoveryKey("AAAA") }
            fail("wrong group")
        } catch (e: RecoveryKeyMismatchException) {
            // expected
        }
        assertTrue(recoveryKeyWorks(old))
        server.dropResponses = 2 // the GET and the PUT answers are lost; the PUT still applies
        try {
            blocking { a.commitRecoveryKey(lastGroup(fresh)) }
        } catch (e: ApiError) {
            blocking { a.commitRecoveryKey(lastGroup(fresh)) }
        }
        assertFalse(a.recoveryKeyUnconfirmed)
        assertTrue(recoveryKeyWorks(fresh))
    }

    @Test fun cancellingAnUncommittedKeyKeepsTheOldOne() {
        val a = repo()
        val old = blocking { a.createVault(password) }.recoveryKey
        blocking { a.createRecoveryKey() }
        assertTrue(a.cancelRecoveryKey())
        assertFalse(a.recoveryKeyUnconfirmed)
        assertNull(a.pendingRecoveryKey())
        assertTrue(recoveryKeyWorks(old))
    }

    @Test fun aWrongRecoveryKeyHasItsOwnResult() {
        blocking { repo("phone-1").createVault(password) }
        val b = repo("phone-2")
        assertEquals(UnlockResult.WrongRecoveryKey, blocking { b.recoverVault("AAAA-BBBB", "new passphrase 77".toCharArray()) })
        val other = VaultCrypto.encodeRecoveryKey(VaultCrypto.randomBytes(16))
        assertEquals(UnlockResult.WrongRecoveryKey, blocking { b.recoverVault(other, "new passphrase 77".toCharArray()) })
    }

    // ------------------------------------------------------------------ R1-05: a forgotten password can be reset

    @Test fun aLockedVaultCanBeResetAndANewOneCreated() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        a.lock()
        blocking { a.resetVault() }
        assertFalse(a.hasLocalVault())
        assertNull(server.activeVault("user-a"))
        assertTrue(server.allVaults.single().second.deleted) // soft delete: the server keeps it for 30 days
        val key = blocking { a.prepareVault("a fresh start 2026".toCharArray()) }.recoveryKey
        blocking { a.createPreparedVault(lastGroup(key)) }
        assertTrue(a.isUnlocked())
        assertTrue(blocking { a.entries() }.isEmpty())
    }

    @Test fun aResetThatCannotReachTheServerDeletesNothingLocally() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        server.offline = true
        try {
            blocking { a.resetVault() }
            fail("offline reset must fail")
        } catch (e: ApiError) {
            // expected
        }
        assertTrue(a.hasLocalVault())
        assertEquals(mapOf("Gmail" to "g-1"), a.passwords())
    }

    // ------------------------------------------------------------------ R1-06 part 2, decision 9: recently deleted

    @Test fun deletionsHereAndByTheServerStayRestorableFor30Days() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val gmail = blocking { a.saveEntry(login("Gmail", "g-1")) }
        val bank = blocking { a.saveEntry(login("Bank", "b-1")) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }

        blocking { a.deleteEntry(gmail) } // B learns about it from the server
        blocking { b.syncNow() }
        assertEquals(setOf("Bank"), b.passwords().keys)
        assertEquals(listOf("Gmail"), blocking { b.recentlyDeleted() }.map { it.payload.websiteName })

        assertEquals(gmail, blocking { b.restoreDeleted(gmail) })
        assertEquals("g-1", b.passwords()["Gmail"])
        assertTrue(blocking { b.recentlyDeleted() }.isEmpty())
        blocking { a.syncNow() }
        assertEquals("g-1", a.passwords()["Gmail"])

        blocking { a.deleteEntry(bank) }
        advance(VaultLimits.RECENTLY_DELETED_RETENTION_MILLIS + 1)
        blocking { a.saveEntry(login("Later", "l-1")) } // any write prunes expired rows
        assertTrue(blocking { a.recentlyDeleted() }.isEmpty())
    }

    // ------------------------------------------------------------------ R1-07: rollback and re-created vaults

    @Test fun aServerRestoredFromABackupGetsTheLostRowsBack() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Old", "o-1")) }
        val backup = server.backup()
        val gmail = blocking { a.saveEntry(login("Gmail", "g-1")) }
        blocking { a.saveEntry(login("Gmail", "g-2"), gmail) }
        server.restoreBackup(backup) // the server forgets Gmail
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { b.saveEntry(login("FromB", "fb-1")) } // reuses the lost revision numbers

        blocking { a.syncNow() }
        assertEquals(setOf("Old", "Gmail", "FromB"), a.passwords().keys)
        blocking { b.syncNow() }
        assertEquals("g-2", b.passwords()["Gmail"])
    }

    @Test fun aPurgedAndRecreatedVaultIdStartingAtZeroIsDetected() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("One", "1")) }
        blocking { a.saveEntry(login("Two", "2")) }
        val c = repo("phone-3")
        blocking { c.unlockVault(password) } // C has One and Two
        blocking { a.saveEntry(login("Three", "3")) } // A's cursor is now 3; C never sees Three
        server.vault().deleted = true
        server.purge() // after 30 days the id is free again and starts at revision 0
        blocking { c.syncNow() }
        assertEquals(ServerVaultStatus.MISSING, c.syncState.value.serverVault)
        blocking { c.restoreVaultToAccount() } // the same id, revision 0 -> 2
        assertEquals(2, server.vault().entries.size)

        blocking { a.syncNow() } // server revision 2 is below A's cursor 3: A re-pulls and queues what the server lost
        assertNull(a.syncState.value.lastError)
        assertEquals(3, server.vault().entries.size)
        blocking { c.syncNow() }
        assertEquals(setOf("One", "Two", "Three"), c.passwords().keys)
    }

    @Test fun aRestoreOntoAReactivatedVaultSendsEveryLocalRowAgain() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val one = blocking { a.saveEntry(login("One", "1")) }
        val c = repo("phone-3")
        blocking { c.unlockVault(password) }
        server.offline = true
        blocking { c.saveEntry(login("One", "edited-on-c"), one) } // queued with base revision 1
        val onlyOnC = blocking { c.saveEntry(login("OnlyC", "c-1")) }
        server.offline = false
        server.vault().deleted = true // soft-deleted elsewhere (not purged)
        blocking { c.syncNow() }
        assertEquals(ServerVaultStatus.MISSING, c.syncState.value.serverVault)
        blocking { c.restoreVaultToAccount() } // reactivation: same id, no rows, the revision carries on
        assertNull(c.syncState.value.lastError)
        assertEquals(0, c.syncState.value.pendingCount)
        assertEquals(setOf(one.toString(), onlyOnC.toString()), server.vault().entries.keys)
        assertEquals("edited-on-c", c.passwords()["One"])

        blocking { a.syncNow() } // A sees the new createdAt and pulls everything again
        assertEquals(mapOf("One" to "edited-on-c", "OnlyC" to "c-1"), a.passwords())
    }

    @Test fun aQueuedEditForARowTheServerNoLongerHasIsSentAgainAsNew() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val one = blocking { a.saveEntry(login("One", "1")) }
        val c = repo("phone-2")
        blocking { c.unlockVault(password) }
        server.offline = true
        blocking { c.saveEntry(login("One", "edited"), one) } // base revision 1
        server.offline = false
        server.vault().entries.remove(one.toString()) // gone without a tombstone (re-created vault)
        val state = blocking { c.syncNow() }
        assertNull(state.lastError)
        assertEquals(0, state.pendingCount)
        assertEquals(1, server.vault().entries.size)
        blocking { a.syncNow() }
        assertEquals("edited", a.passwords()["One"])
    }

    @Test fun aChangedCreatedAtMakesOtherDevicesQueueWhatTheServerLost() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("One", "1")) }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        // Reactivated by someone else's client: same id, no rows, the revision carries on, a new createdAt.
        val v = server.vault()
        v.entries.clear()
        v.createdAt = "2026-12-02T08:00:00Z"
        blocking { b.syncNow() }
        assertEquals(1, server.vault().entries.size)
        assertNull(b.syncState.value.lastError)
    }

    // ------------------------------------------------------------------ R1-08: writes return at once; sync runs in the background

    @Test fun aSaveReturnsAfterTheLocalWriteAndTheSyncStateShowsTheQueue() {
        val a = repo(syncInline = false)
        blocking { a.createVault(password) }
        blocking { a.syncNow() } // registers the device
        val posts = server.calls["POST /me/password-vault/entries/batch"] ?: 0
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        assertEquals(posts, server.calls["POST /me/password-vault/entries/batch"] ?: 0) // no network on save
        assertEquals(1, a.syncState.value.pendingCount)
        a.lock()
        val state = blocking { a.syncNow() } // works while locked: ciphertext only
        assertEquals(0, state.pendingCount)
        assertEquals(now, state.lastSyncedAt)
        assertEquals(1, server.vault().entries.size)
    }

    @Test fun conflictsWhileLockedWaitForTheNextUnlockedSyncAndTheRestUploads() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val gmail = blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2", syncInline = false)
        blocking { b.unlockVault(password) }
        blocking { b.syncNow() }
        blocking { b.saveEntry(login("Gmail", "from-b"), gmail) }
        blocking { b.saveEntry(login("Other", "o-1")) }
        blocking { a.saveEntry(login("Gmail", "from-a"), gmail) }
        b.lock()
        blocking { b.syncNow() }
        assertEquals(1, b.syncState.value.pendingCount) // the conflicting edit waits; "Other" went up
        assertTrue(server.vault().entries.size == 2)
        blocking { b.unlockVault(password) }
        blocking { b.syncNow() }
        assertEquals(0, b.syncState.value.pendingCount)
        val gmails = blocking { b.entries() }.filter { it.payload.websiteName == "Gmail" }.map { it.payload.password }.sorted()
        assertEquals(listOf("from-a", "from-b"), gmails)
    }

    @Test fun theBackgroundJobRetriesOnlyTransientFailures() {
        assertTrue(PasswordVaultSyncWorker.shouldRetry(VaultSyncError.OFFLINE, 0))
        assertTrue(PasswordVaultSyncWorker.shouldRetry(VaultSyncError.SERVER_UNAVAILABLE, 5))
        assertFalse(PasswordVaultSyncWorker.shouldRetry(VaultSyncError.SERVER_UNAVAILABLE, PasswordVaultSyncWorker.MAX_ATTEMPTS))
        for (e in listOf(null, VaultSyncError.SIGNED_OUT, VaultSyncError.DEVICE_REVOKED, VaultSyncError.VAULT_MISSING,
                VaultSyncError.OTHER_VAULT, VaultSyncError.UNKNOWN)) {
            assertFalse(e.toString(), PasswordVaultSyncWorker.shouldRetry(e, 0))
        }
    }

    // ------------------------------------------------------------------ R1-10: an involuntary session end only locks

    @Test fun anInvoluntarySessionEndLocksButKeepsTheOfflineCopy() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        account = null
        blocking { a.onAccountChanged(SignedOutReason.ACCESS_TOKEN_REJECTED).join() }
        assertFalse(a.isUnlocked())
        assertTrue(File(vaultDir("phone-1"), "vault.json").exists())
        assertTrue(File(vaultDir("phone-1"), "vault-crypto.json").exists())
        server.offline = true
        assertEquals(UnlockResult.Success, blocking { a.unlockVault(password) }) // readable while signed out
        assertEquals(mapOf("Gmail" to "g-1"), a.passwords())
        a.lock()
        blocking { a.onAccountChanged(SignedOutReason.SIGNED_OUT).join() }
        assertFalse(File(vaultDir("phone-1"), "vault.json").exists())
    }

    // ------------------------------------------------------------------ R1-12: auto-lock clock, sign-out during unlock

    @Test fun movingTheWallClockBackDoesNotStopTheAutoLock() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 60
        a.onBackground()
        now -= 3_600_000 // the user moves the clock back an hour
        elapsed += 61_000
        assertFalse(a.isUnlocked())
    }

    @Test fun theTimerReArmsWhenItFiresBeforeTheDeadline() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 60
        a.onBackground()
        elapsed += 30_000 // only half the time passed when the uptime timer fires
        org.robolectric.shadows.ShadowLooper.idleMainLooper(60, java.util.concurrent.TimeUnit.SECONDS)
        assertTrue(a.isUnlocked())
        elapsed += 30_000
        org.robolectric.shadows.ShadowLooper.idleMainLooper(30, java.util.concurrent.TimeUnit.SECONDS)
        assertFalse(a.unlocked.value)
    }

    @Test fun aSignOutDuringUnlockLeavesTheVaultLocked() {
        blocking { repo("phone-2").createVault(password) }
        val fresh = repo("phone-1") // no cache: the unlock asks the server
        beforeRequest = { r -> if (r.method == "GET" && r.path!!.endsWith("/me/password-vault")) account = null }
        assertEquals(UnlockResult.SignedOut, blocking { fresh.unlockVault(password) })
        assertFalse(fresh.isUnlocked())
    }

    // ------------------------------------------------------------------ R2 D12 grace, lock listener

    @Test fun graceKeepsAnImmediateLockOpenOnceAndEndsOnRequest() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 0
        a.grantGrace(60_000)
        a.onBackground()
        assertTrue(a.isUnlocked())
        advance(30_000)
        assertTrue(a.isUnlocked())
        a.endGrace()
        assertFalse(a.isUnlocked())

        blocking { a.unlockVault(password) }
        a.grantGrace(60_000)
        a.onBackground()
        advance(61_000)
        assertFalse(a.isUnlocked()) // the window closes by itself
    }

    @Test fun lockListenersRunOnEveryLock() {
        val a = repo()
        blocking { a.createVault(password) }
        var calls = 0
        val handle = a.addLockListener { calls++ }
        a.lock()
        assertEquals(1, calls)
        blocking { a.unlockVault(password) }
        a.autoLockSeconds = 0
        a.onBackground()
        assertEquals(2, calls)
        handle.close()
        a.lock()
        assertEquals(2, calls)
    }

    // ------------------------------------------------------------------ linkLogin, importEntries, history, drafts

    @Test fun linkingAddsAnAppOrHostOnceAndSyncs() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val id = blocking { a.saveEntry(login("Bank", "b-1")) }
        val cert = "ab:".repeat(31) + "ab"
        assertTrue(blocking { a.linkLogin(id, LinkTarget.App("com.example.bank", cert)) })
        assertFalse(blocking { a.linkLogin(id, LinkTarget.App("com.example.bank", cert.uppercase().replace(":", ""))) })
        assertTrue(blocking { a.linkLogin(id, LinkTarget.Host("Login.Example.com")) })
        assertFalse(blocking { a.linkLogin(id, LinkTarget.Host("login.example.com")) })
        for (bad in listOf(LinkTarget.App("not a package", cert), LinkTarget.App("com.example.bank", "abcd"), LinkTarget.Host("http://x"))) {
            try {
                blocking { a.linkLogin(id, bad) }
                fail("$bad must be refused")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        val entry = blocking { b.entries() }.single().payload
        assertEquals(listOf("com.example.bank"), entry.androidPackageNames)
        assertEquals(listOf("AB".repeat(32)), entry.signingCertificates)
        assertEquals(listOf("login.example.com"), entry.domains)
        assertTrue(com.qalsmartkeyboard.data.passwordvault.CredentialMatcher.androidAppMatches("com.example.bank", cert,
            entry.androidPackageNames, entry.signingCertificates))

        repeat(VaultLimits.MAX_LINKED_TARGETS - 1) { blocking { a.linkLogin(id, LinkTarget.Host("h$it.example.com")) } }
        try {
            blocking { a.linkLogin(id, LinkTarget.Host("one-too-many.example.com")) }
            fail("limit")
        } catch (e: LinkLimitException) {
            // expected
        }
    }

    @Test fun anImportIsOneWriteAndUploadsInChunks() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val batchesBefore = server.calls["POST /me/password-vault/entries/batch"] ?: 0
        val list = (1..120).map { login("Site $it", "p-$it") } +
            VaultEntryPayload(kind = VaultEntryPayload.Kind.SECURE_NOTE, websiteName = "Huge", secureNote = "x".repeat(60_000), createdAt = 0, updatedAt = 0)
        val result = blocking { a.importEntries(list) }
        assertEquals(120, result.importedIds.size)
        assertEquals(listOf(120), result.tooLargeIndexes)
        assertEquals(120, server.vault().entries.size)
        assertEquals(3, (server.calls["POST /me/password-vault/entries/batch"] ?: 0) - batchesBefore) // 50 + 50 + 20
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        assertEquals(120, blocking { b.entries() }.size)
    }

    @Test fun changedPasswordsAreKeptAsHistoryUpToFive() {
        val a = repo()
        blocking { a.createVault(password) }
        val id = blocking { a.saveEntry(login("Gmail", "p0")) }
        for (i in 1..7) {
            advance(1_000)
            blocking { a.saveEntry(login("Gmail", "p$i"), id) } // the editor sends no history: the stored one wins
        }
        blocking { a.saveEntry(login("Gmail", "p7").copy(favourite = true), id) } // same password: no new history
        val entry = blocking { a.entries() }.single().payload
        assertEquals("p7", entry.password)
        assertEquals(listOf("p6", "p5", "p4", "p3", "p2"), entry.previousPasswords.map { it.password })
    }

    @Test fun aDraftSurvivesALockAndOpensOnlyForItsVault() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.sealDraft("editor", """{"site":"Gmail","password":"half-typed"}""") }
        assertFalse(File(vaultDir("phone-1"), "draft-editor.json").readText().contains("half-typed"))
        a.lock()
        try {
            blocking { a.openDraft("editor") }
            fail("a locked vault opens no draft")
        } catch (e: com.qalsmartkeyboard.data.passwordvault.VaultSession.VaultLockedException) {
            // expected
        }
        blocking { a.unlockVault(password) }
        assertEquals("""{"site":"Gmail","password":"half-typed"}""", blocking { a.openDraft("editor") }!!.text)
        blocking { a.clearDraft("editor") }
        assertNull(blocking { a.openDraft("editor") })
    }

    // ------------------------------------------------------------------ another vault on the account

    @Test fun switchingToTheAccountsNewVaultCarriesTheOldEntriesOver() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        // Elsewhere the vault is deleted and a new one is created with another password.
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { b.deleteVault() }
        blocking { b.createVault("the second vault 1".toCharArray()) }
        blocking { b.saveEntry(login("Netflix", "n-1")) }

        assertEquals(ServerVaultStatus.OTHER_VAULT, blocking { a.syncNow() }.serverVault)
        assertTrue(a.syncState.value.readOnly)
        assertEquals(UnlockResult.WrongPassword, blocking { a.switchToAccountVault(password) })
        assertEquals(UnlockResult.Success, blocking { a.switchToAccountVault("the second vault 1".toCharArray()) })
        assertEquals(mapOf("Gmail" to "g-1", "Netflix" to "n-1"), a.passwords())
        assertFalse(a.hasOrphanedVault())
        blocking { b.syncNow() }
        assertEquals(mapOf("Gmail" to "g-1", "Netflix" to "n-1"), b.passwords())
    }

    @Test fun anUnlockThatAdoptsAnotherVaultKeepsTheOldSnapshotForImport() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        server.offline = true
        blocking { a.saveEntry(login("NeverUploaded", "x-1")) }
        server.offline = false
        a.lock()
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { b.deleteVault() }
        blocking { b.createVault("the second vault 1".toCharArray()) }

        // Typing the new vault's password: the cache does not open, the server's vault does.
        assertEquals(UnlockResult.Success, blocking { a.unlockVault("the second vault 1".toCharArray()) })
        assertTrue(a.passwords().isEmpty())
        assertTrue(a.hasOrphanedVault())
        val imported = blocking { a.importOrphanedVault(password) }
        assertEquals(1, imported.importedIds.size)
        assertEquals("x-1", a.passwords()["NeverUploaded"])
        assertFalse(a.hasOrphanedVault())
    }

    @Test fun aWrongPasswordForThePreservedVaultIsReported() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        a.lock()
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { b.deleteVault() }
        blocking { b.createVault("the second vault 1".toCharArray()) }
        blocking { a.unlockVault("the second vault 1".toCharArray()) }
        try {
            blocking { a.importOrphanedVault("wrong one".toCharArray()) }
            fail("wrong password")
        } catch (e: AEADBadTagException) {
            // expected
        }
        assertTrue(a.hasOrphanedVault())
    }

    // ------------------------------------------------------------------ R1-17: the fake server matches the service

    @Test fun aRevokedDeviceStaysRevokedOnAReactivatedVault() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        assertEquals(16, cryptoBytes("kdfSalt").size)
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        blocking { a.revokeDevice(b.currentDeviceId()) }
        assertEquals(VaultSyncError.DEVICE_REVOKED, blocking { b.syncNow() }.lastError)
        server.vault().deleted = true
        blocking { a.syncNow() }
        blocking { a.restoreVaultToAccount() }
        assertEquals(VaultSyncError.DEVICE_REVOKED, blocking { b.syncNow() }.lastError)
        assertNull(a.syncState.value.lastError)
    }
}
