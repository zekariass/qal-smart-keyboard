package com.qalsmartkeyboard.data.passwordvault

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalVaultStoreTest {
    private val dir: File = Files.createTempDirectory("vault-store").toFile()
    private val store = LocalVaultStore(dir)
    private fun row(id: String, rev: Long) = EncryptedVaultEntry(id, "bm9uY2U=", "Y2lwaGVy", revision = rev)

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    @Test fun replacingAVaultNeverLeavesItMissingAndLeavesNoTemporaryFile() {
        store.writeVault(LocalVaultFile("v1", 1, listOf(row("a", 1))))
        store.writeVault(LocalVaultFile("v1", 2, listOf(row("a", 1), row("b", 2)), ownerAccountId = "user-a"))
        val read = store.readVault()!!
        assertEquals(2L, read.vaultRevision)
        assertEquals(listOf("a", "b"), read.entries.map { it.entryId })
        assertEquals("user-a", read.ownerAccountId)
        assertFalse(File(dir, "vault.json.tmp").exists())
    }

    @Test fun aWriteInterruptedAfterTheOldDeleteIsRecoveredFromTheTemporaryFile() {
        // The pre-fix store deleted vault.json before renaming; a process killed in between left only the .tmp file.
        store.writeVault(LocalVaultFile("v1", 5, listOf(row("a", 5)), pendingUploads = listOf(row("a", 5))))
        File(dir, "vault.json").renameTo(File(dir, "vault.json.tmp"))
        val recovered = store.readVault()!!
        assertEquals(5L, recovered.vaultRevision)
        assertEquals(1, recovered.pendingUploads.size)
        assertTrue(File(dir, "vault.json").isFile)
    }

    @Test fun aPartialTemporaryFileIsIgnoredAndTheCompleteVaultWins() {
        store.writeVault(LocalVaultFile("v1", 3))
        File(dir, "vault.json.tmp").writeText("{\"vaultId\":\"v1\",\"vaultRev")
        assertEquals(3L, store.readVault()!!.vaultRevision)
        File(dir, "vault.json").delete()
        assertNull(store.readVault())
    }

    @Test fun filesWithoutTheOwnerFieldStillDecode() {
        File(dir, "vault.json").writeText("""{"vaultId":"v1","vaultRevision":4,"entries":[],"pendingUploads":[]}""")
        File(dir, "vault-crypto.json").writeText("""{"vaultId":"v1","kdfSalt":"s","memoryKiB":32768,"iterations":3,"parallelism":1,""" +
            """"wrappedDekNonce":"n","wrappedDekCiphertext":"c","recoveryWrappedDekNonce":"rn","recoveryWrappedDekCiphertext":"rc"}""")
        assertEquals(4L, store.readVault()!!.vaultRevision)
        assertNull(store.readVault()!!.ownerAccountId)
        assertEquals(32768, store.readVaultCrypto()!!.memoryKiB)
        assertNull(store.readVaultCrypto()!!.ownerAccountId)
        // Files written before the rejected and recently-deleted lists existed decode with empty lists.
        assertTrue(store.readVault()!!.rejectedUploads.isEmpty())
        assertTrue(store.readVault()!!.recentlyDeleted.isEmpty())
    }

    @Test fun anEmptyOrBrokenDeviceIdIsReplacedAndAValidOneIsKept() {
        val first = store.deviceId()
        assertEquals(first, store.deviceId())
        File(dir, "device.id").writeText("") // a process killed during an old in-place write
        val second = store.deviceId()
        assertTrue(second != first)
        assertEquals(second, store.deviceId())
        File(dir, "device.id").writeText("not-a-uuid")
        assertTrue(store.deviceId() != second)
        assertFalse(File(dir, "device.id.tmp").exists())
    }

    @Test fun clearingTheVaultRemovesDraftsAndThePendingRecoveryWrapButNotSetAsideVaultsOrTheDeviceId() {
        val device = store.deviceId()
        store.writeVault(LocalVaultFile("v1", 1, listOf(row("a", 1))))
        store.writeVaultCrypto(CachedVaultCrypto("v1", "s", 32768, 3, 1, "n", "c", "rn", "rc"))
        store.setAside()
        store.writeVault(LocalVaultFile("v2", 1, listOf(row("b", 1))))
        store.writeVaultCrypto(CachedVaultCrypto("v2", "s", 32768, 3, 1, "n", "c", "rn", "rc"))
        store.writeDraft("editor", SealedDraft("v2", "n", "c", 5))
        store.writePendingRecoveryWrap(PendingRecoveryWrap("v2", "n", "c", 5))
        assertEquals(5L, store.readDraft("editor")!!.savedAt)
        store.clearVault()
        assertNull(store.readVault())
        assertNull(store.readVaultCrypto())
        assertNull(store.readDraft("editor"))
        assertNull(store.readPendingRecoveryWrap())
        assertEquals(listOf("v1"), store.setAsideVaults().map { it.vault.vaultId }) // another vault's data stays (V1 M1)
        assertEquals(device, store.deviceId())
    }

    @Test fun everyReplacedVaultGetsItsOwnSlotWithItsCryptoAndPendingWrapAndComesBackWhole() {
        store.writeVault(LocalVaultFile("v1", 3, listOf(row("a", 1)), pendingUploads = listOf(row("a", 1)), ownerAccountId = "user-a"))
        store.writeVaultCrypto(CachedVaultCrypto("v1", "s1", 32768, 3, 1, "n", "c", "rn", "rc", "user-a"))
        store.writePendingRecoveryWrap(PendingRecoveryWrap("v1", "pn", "pc", 5, "bn", "bc"))
        store.setAside()
        assertNull(store.readPendingRecoveryWrap()) // it travels with its vault
        store.writeVault(LocalVaultFile("v2", 1, listOf(row("b", 1)), ownerAccountId = "user-b"))
        store.writeVaultCrypto(CachedVaultCrypto("", "s2", 32768, 3, 1, "n", "c", "rn", "rc", "user-b")) // a cache of no vault
        store.setAside()
        val slots = store.setAsideVaults().associateBy { it.vault.vaultId }
        assertEquals(setOf("v1", "v2"), slots.keys) // the second never overwrites the first (V1 L1)
        assertEquals("s1", slots.getValue("v1").crypto!!.kdfSalt)
        assertNull(slots.getValue("v2").crypto)

        store.writeVault(LocalVaultFile("v3"))
        val back = store.restoreSetAside("v1")!!
        assertEquals("user-a", back.ownerAccountId)
        assertEquals(back, store.readVault())
        assertEquals("s1", store.readVaultCrypto()!!.kdfSalt)
        assertEquals("pn", store.readPendingRecoveryWrap()!!.nonce)
        assertEquals(listOf("v2"), store.setAsideVaults().map { it.vault.vaultId })
        assertNull(store.restoreSetAside("v1"))
        store.clearSetAside("v2")
        assertTrue(store.setAsideVaults().isEmpty())
    }

    @Test fun anOrphanFromAnEarlierVersionBecomesASlot() {
        File(dir, "orphan-vault.json").writeText("""{"vaultId":"old-1","entries":[{"entryId":"a","nonce":"n","ciphertext":"c"}]}""")
        File(dir, "orphan-vault-crypto.json").writeText("""{"vaultId":"old-1","kdfSalt":"s","memoryKiB":32768,"iterations":3,"parallelism":1,""" +
            """"wrappedDekNonce":"n","wrappedDekCiphertext":"c","recoveryWrappedDekNonce":"rn","recoveryWrappedDekCiphertext":"rc"}""")
        val slot = store.setAsideVaults().single()
        assertEquals("old-1", slot.vault.vaultId)
        assertEquals("s", slot.crypto!!.kdfSalt)
        assertFalse(File(dir, "orphan-vault.json").exists())
    }

    @Test fun aVaultIdThatIsNotAPlainNameCannotEscapeTheSlotDirectory() {
        store.writeVault(LocalVaultFile("../../evil"))
        store.setAside()
        assertEquals("../../evil", store.setAsideVaults().single().vault.vaultId)
        assertTrue(File(dir, "set-aside").listFiles()!!.single().name.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun anUnreadableSnapshotIsKeptAsideInsteadOfBeingTreatedAsAbsent() {
        File(dir, "vault.json").writeText("{\"vaultId\":\"v1\",\"entries\":[{\"entryId\":")
        assertNull(store.readVault())
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("vault.json.corrupt-") })
        store.writeVault(LocalVaultFile("v1")) // the next write cannot destroy the damaged copy (V1 L5)
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("vault.json.corrupt-") })
    }

    @Test(expected = IllegalArgumentException::class)
    fun draftNamesCannotEscapeTheDirectory() {
        store.writeDraft("../vault", SealedDraft("v1", "n", "c", 5))
    }
}
