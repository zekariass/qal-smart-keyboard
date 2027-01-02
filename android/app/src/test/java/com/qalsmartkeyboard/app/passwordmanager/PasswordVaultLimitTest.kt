package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.api.ProblemCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The free limit on saved passwords: only adding is refused, nothing stored is ever locked or lost, Premium lifts it. */
class PasswordVaultLimitTest : VaultRepositoryTestBase() {
    private fun names(r: PasswordVaultRepository) = r.passwords().keys.sorted()
    private fun serverCount() = server.vault().entries.values.count { !it.deleted }

    private fun refused(block: suspend () -> Unit) {
        try {
            blocking { block() }
            fail("the free limit must refuse this")
        } catch (e: VaultLimitReachedException) {
            assertEquals(server.entryLimit, e.limit)
        }
    }

    private fun fullVault(vararg sites: String = arrayOf("A", "B", "C")): PasswordVaultRepository {
        server.entryLimit = sites.size
        return repo().also { r -> blocking { r.createVault(password); sites.forEach { r.saveEntry(login(it, "p")) } } }
    }

    @Test fun theFourthPasswordIsRefusedAndTheOthersCanStillBeChanged() {
        val phone = fullVault()
        assertEquals(3, phone.syncState.value.entryLimit)
        assertFalse(blocking { phone.hasRoom() })
        refused { phone.saveEntry(login("D", "p")) }
        assertEquals(listOf("A", "B", "C"), names(phone))

        val a = blocking { phone.entries() }.first { it.payload.websiteName == "A" }
        blocking { phone.saveEntry(a.payload.copy(password = "new"), a.id) }
        assertEquals("new", phone.passwords()["A"])
        assertTrue(phone.syncState.value.rejected.isEmpty())

        blocking { phone.deleteEntry(a.id) }
        refused { phone.saveEntry(login("D", "p")); phone.restoreDeleted(a.id) } // D takes the free place, so A cannot come back
        assertEquals(listOf("B", "C", "D"), names(phone))
        assertEquals("A can be restored later", 1, blocking { phone.recentlyDeleted() }.size)
    }

    @Test fun premiumCountsAtOnceWithoutWaitingForASync() {
        val phone = fullVault()
        server.entryLimit = null
        blocking { phone.saveEntry(login("D", "p")) }
        assertEquals(4, serverCount())
        assertNull(phone.syncState.value.entryLimit)
    }

    @Test fun offlineTheLastKnownLimitCounts() {
        val phone = fullVault()
        server.offline = true
        refused { phone.saveEntry(login("D", "p")) }
    }

    @Test fun loweringTheLimitKeepsEveryEntry() {
        val phone = fullVault()
        server.entryLimit = 1
        blocking { phone.syncNow() }
        assertEquals(1, phone.syncState.value.entryLimit)
        assertEquals(listOf("A", "B", "C"), names(phone))
        val b = blocking { phone.entries() }.first { it.payload.websiteName == "B" }
        blocking { phone.saveEntry(b.payload.copy(password = "new"), b.id) }
        assertTrue(phone.syncState.value.rejected.isEmpty())
        refused { phone.saveEntry(login("D", "p")) }
    }

    @Test fun passwordsSavedOfflineOnTwoPhonesStayOnThePhoneUntilThereIsRoom() {
        server.entryLimit = 2
        val one = repo("phone-1")
        blocking { one.createVault(password); one.saveEntry(login("A", "p")) }
        val two = repo("phone-2", syncInline = false)
        blocking { two.unlockVault(password); two.syncNow() }
        blocking { two.saveEntry(login("FromTwo", "p")) } // queued: phone-2 sees one place left
        blocking { one.saveEntry(login("FromOne", "p")) } // takes it first

        blocking { two.syncNow() }
        assertNull("the sync itself worked", two.syncState.value.lastError)
        assertEquals(ProblemCodes.PASSWORD_LIMIT_REACHED, two.syncState.value.rejected.single().reason)
        assertEquals(listOf("A", "FromOne", "FromTwo"), names(two))
        assertEquals(2, serverCount())

        server.entryLimit = null // Premium: the next sync sends it by itself
        blocking { two.syncNow() }
        assertTrue(two.syncState.value.rejected.isEmpty())
        assertEquals(3, serverCount())
    }

    @Test fun aDeletionInTheSameUploadMakesRoom() {
        server.entryLimit = 1
        val phone = repo(syncInline = false)
        blocking { phone.createVault(password); phone.saveEntry(login("A", "p")); phone.syncNow() }
        val a = blocking { phone.entries() }.single()
        blocking { phone.deleteEntry(a.id); phone.saveEntry(login("B", "p")); phone.syncNow() }
        assertTrue(phone.syncState.value.rejected.isEmpty())
        assertEquals(1, serverCount())
    }

    @Test fun anImportStoresWhatFitsAndCountsTheRest() {
        server.entryLimit = 3
        val phone = repo()
        blocking { phone.createVault(password); phone.saveEntry(login("A", "p")) }
        val result = blocking { phone.importEntries((1..5).map { login("I$it", "p") }) }
        assertEquals(2, result.importedIds.size)
        assertEquals(3, result.overLimitCount)
        assertEquals(listOf("A", "I1", "I2"), names(phone))
        assertEquals(3, serverCount())
    }

    @Test fun anOldVaultThatDoesNotFitStaysOnThePhone() {
        val phone = repo()
        blocking { phone.createVault(password); listOf("A", "B", "C").forEach { phone.saveEntry(login(it, "p")) } }
        server.vault().deleted = true
        server.purge()
        val other = repo("phone-2")
        blocking { other.createVault("another password 1".toCharArray()) }
        server.entryLimit = 2
        blocking { phone.syncNow() }
        assertEquals(UnlockResult.Success, blocking { phone.switchToAccountVault("another password 1".toCharArray()) })
        assertEquals(2, blocking { phone.entries() }.size)
        assertTrue("the entry without room is still on this phone", phone.hasOrphanedVault())

        server.entryLimit = null
        assertEquals(1, blocking { phone.importOrphanedVault(password) }.importedIds.size)
        assertEquals(listOf("A", "B", "C"), names(phone))
        assertFalse(phone.hasOrphanedVault())
    }
}
