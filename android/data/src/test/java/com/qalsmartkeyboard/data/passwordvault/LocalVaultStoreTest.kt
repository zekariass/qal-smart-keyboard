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
    }
}
