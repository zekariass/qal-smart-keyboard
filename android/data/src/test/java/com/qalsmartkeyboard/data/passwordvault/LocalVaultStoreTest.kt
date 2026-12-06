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

    @Test fun clearingTheVaultRemovesDraftsThePendingRecoveryWrapAndTheOrphanButNotTheDeviceId() {
        val device = store.deviceId()
        store.writeVault(LocalVaultFile("v1", 1, listOf(row("a", 1))))
        store.writeVaultCrypto(CachedVaultCrypto("v1", "s", 32768, 3, 1, "n", "c", "rn", "rc"))
        store.writeDraft("editor", SealedDraft("v1", "n", "c", 5))
        store.writePendingRecoveryWrap(PendingRecoveryWrap("v1", "n", "c", 5))
        store.preserveOrphan()
        assertEquals("v1", store.readOrphanVault()!!.vaultId)
        assertEquals("v1", store.readOrphanCrypto()!!.vaultId)
        assertEquals(5L, store.readDraft("editor")!!.savedAt)
        store.clearVault()
        assertNull(store.readVault())
        assertNull(store.readDraft("editor"))
        assertNull(store.readPendingRecoveryWrap())
        assertNull(store.readOrphanVault())
        assertEquals(device, store.deviceId())
    }

    @Test(expected = IllegalArgumentException::class)
    fun draftNamesCannotEscapeTheDirectory() {
        store.writeDraft("../vault", SealedDraft("v1", "n", "c", 5))
    }
}
