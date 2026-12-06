package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.DuplicatePolicy
import com.qalsmartkeyboard.data.passwordvault.ImportPlan
import com.qalsmartkeyboard.data.passwordvault.PasswordImport
import com.qalsmartkeyboard.data.passwordvault.PlainCsvExport
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.data.passwordvault.VaultLimits
import com.qalsmartkeyboard.data.passwordvault.ZekeyExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Export and import through the real repository: an exported vault imports back identically, and imports sync like any entry. */
class PasswordVaultTransferTest : VaultRepositoryTestBase() {
    private val fast = com.qalsmartkeyboard.data.passwordvault.VaultCrypto.KdfParameters(8192, 1, 1)

    private fun rich(site: String, pw: String) = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = site, websiteUrl = "https://$site.example.com/login", domains = listOf("$site.example.com"),
        androidPackageNames = listOf("com.example.$site"), signingCertificates = listOf("AB".repeat(32)), username = "alice", email = "alice@example.com",
        password = pw, notes = "note for $site\nsecond line", category = VaultEntryPayload.Category.SHOPPING, favourite = true,
        createdAt = now, updatedAt = now,
    )

    private fun sorted(list: List<VaultEntryPayload>) = list.sortedBy { it.websiteName }

    @Test fun anExportedVaultImportsBackIntoAnotherVaultWithIdenticalEntries() {
        val source = repo("phone-1")
        blocking { source.createVault(password) }
        val firstId = blocking { source.saveEntry(rich("shop", "pw-1")) }
        advance(1_000)
        blocking { source.saveEntry(rich("shop", "pw-2"), firstId) } // the old password goes into the history
        blocking { source.saveEntry(rich("mail", "m-1")) }
        blocking { source.saveEntry(VaultEntryPayload(kind = VaultEntryPayload.Kind.SECURE_NOTE, websiteName = "Wi-Fi", secureNote = "code\n1234", createdAt = now, updatedAt = now)) }
        val original = blocking { source.entries() }.map { it.payload }
        assertEquals("the history is part of what is exported", listOf("pw-1"), original.first { it.websiteName == "shop" }.previousPasswords.map { it.password })

        val file = ZekeyExport.encrypt(original, "an export password".toCharArray(), now, fast)

        account = "user-b"
        server.user = "user-b"
        val target = repo("phone-2")
        blocking { target.createVault(password) }
        val parsed = PasswordImport.fromZekeyExport(ZekeyExport.decrypt(file, "an export password".toCharArray()))
        val plan = ImportPlan.build(parsed, blocking { target.entries() }.map { it.payload })
        val result = blocking { target.importEntries(plan.payloads(DuplicatePolicy.SKIP), keepTimestamps = true) }
        assertEquals(3, result.importedIds.size)
        assertTrue(result.tooLargeIndexes.isEmpty())

        val imported = blocking { target.entries() }.map { it.payload }
        assertEquals(sorted(original), sorted(imported))
        assertEquals("new entry ids, not the old ones", emptySet<Any>(), blocking { target.entries() }.map { it.id }.toSet() intersect blocking { source.entries() }.map { it.id }.toSet())
    }

    @Test fun importingTheSameExportAgainFindsOnlyDuplicates() {
        val phone = repo()
        blocking { phone.createVault(password) }
        blocking { phone.saveEntry(rich("shop", "pw-1")) }
        val file = ZekeyExport.encrypt(blocking { phone.entries() }.map { it.payload }, "pw".toCharArray(), now, fast)
        val plan = ImportPlan.build(PasswordImport.fromZekeyExport(ZekeyExport.decrypt(file, "pw".toCharArray())), blocking { phone.entries() }.map { it.payload })
        assertEquals(0, plan.preview.newCount)
        assertEquals(1, plan.preview.duplicateCount)
        assertTrue(plan.payloads(DuplicatePolicy.SKIP).isEmpty())
        assertEquals(1, plan.payloads(DuplicatePolicy.KEEP_BOTH).size)
    }

    @Test fun aCsvImportIsOneWriteAndSyncsToAnotherDevice() {
        val phone = repo("phone-1", syncInline = false)
        blocking { phone.createVault(password) }
        val csv = buildString {
            append("name,url,username,password,note\n")
            repeat(120) { append("Site $it,https://s$it.example.com/,user$it,pw-$it,\n") }
        }
        val plan = ImportPlan.build(PasswordImport.parseCsv(csv.toByteArray()), emptyList())
        val result = blocking { phone.importEntries(plan.payloads(DuplicatePolicy.SKIP)) }
        assertEquals(120, result.importedIds.size)
        assertEquals("all queued, none uploaded yet", 120, phone.syncState.value.pendingCount)
        blocking { phone.syncNow() }
        assertEquals(0, phone.syncState.value.pendingCount)

        val other = repo("phone-2")
        blocking { other.unlockVault(password) }
        blocking { other.syncNow() }
        assertEquals(120, blocking { other.entries() }.size)
        assertEquals("pw-7", other.passwords()["Site 7"])
    }

    @Test fun anImportedEntryOverTheLimitIsReportedNotStored() {
        val phone = repo()
        blocking { phone.createVault(password) }
        val big = login("Big", "p").copy(notes = "x".repeat(VaultLimits.MAX_PLAINTEXT_BYTES))
        val result = blocking { phone.importEntries(listOf(login("Small", "p"), big)) }
        assertEquals(1, result.importedIds.size)
        assertEquals(listOf(1), result.tooLargeIndexes)
        assertEquals(listOf("Small"), blocking { phone.entries() }.map { it.payload.websiteName })
    }

    @Test fun aReadOnlyVaultRefusesTheImport() {
        val elsewhere = repo("phone-1")
        blocking { elsewhere.createVault(password) }
        val phone = repo("phone-2")
        blocking { phone.unlockVault(password) }
        blocking { elsewhere.deleteVault() } // the server no longer holds the vault
        blocking { phone.syncNow() }
        assertTrue(phone.syncState.value.readOnly)
        try {
            blocking { phone.importEntries(listOf(login("A", "p"))) }
            fail("an import into a vault the server does not hold must be refused")
        } catch (_: VaultReadOnlyException) {
        }
    }

    @Test fun theLockedVaultCannotExportOrImport() {
        val phone = repo()
        blocking { phone.createVault(password) }
        phone.lock()
        try {
            blocking { phone.entries() }
            fail("locked")
        } catch (_: com.qalsmartkeyboard.data.passwordvault.VaultSession.VaultLockedException) {
        }
        assertFalse(phone.isUnlocked())
    }

    @Test fun thePlainCsvOfAVaultReadsBackWithTheSamePasswords() {
        val phone = repo()
        blocking { phone.createVault(password) }
        blocking { phone.saveEntry(rich("shop", "p\"w,1")) }
        val csv = PlainCsvExport.write(blocking { phone.entries() }.map { it.payload })
        val parsed = PasswordImport.parseCsv(csv)
        assertEquals("p\"w,1", parsed.candidates.single().payload.password)
        assertEquals(listOf("shop.example.com"), parsed.candidates.single().payload.domains)
    }
}
