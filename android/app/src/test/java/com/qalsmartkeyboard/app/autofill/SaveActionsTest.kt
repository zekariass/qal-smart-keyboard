package com.qalsmartkeyboard.app.autofill

import com.qalsmartkeyboard.app.passwordmanager.UnlockResult
import com.qalsmartkeyboard.app.passwordmanager.VaultReadOnlyException
import com.qalsmartkeyboard.app.passwordmanager.VaultRepositoryTestBase
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * A confirmed save against the real repository and FakeVaultServer (P2, P3): new, duplicate, update with history, the
 * generator's login getting its username, a vault that changed under the screen, a read-only vault and a locked one.
 */
class SaveActionsTest : VaultRepositoryTestBase() {
    private val own = "com.zekeysmartkeyboard.app"
    private val site = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = "accounts.example.com")
    private val cert = "1F".repeat(32)
    private val bank = RequestOrigin("com.example.bank", cert, isBrowser = false, verifiedWebHost = null)

    private fun commit(a: com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository, origin: RequestOrigin, user: String, pw: String,
                       name: String = "Example", notes: String = "") = blocking {
        val shown = SaveActions.plan(a, origin, user, pw)
        SaveActions.commit(a, shown, origin, own, name, user, pw, notes, now)
    }

    @Test fun aNewLoginIsSavedAndReachesTheOtherPhone() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val outcome = commit(a, site, "alice", "pw-1")
        assertTrue(outcome is SaveOutcome.Saved && outcome.plan == SavePlan.Create)
        val saved = blocking { a.entries() }.single().payload
        assertEquals(listOf("accounts.example.com"), saved.domains)
        assertEquals("alice", saved.username)
        assertTrue(site.matches(saved))

        val b = repo("phone-2")
        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        assertEquals("pw-1", blocking { b.entries() }.single().payload.password)
    }

    @Test fun savingTheSameLoginTwiceStoresItOnce() {
        val a = repo()
        blocking { a.createVault(password) }
        commit(a, site, "alice", "pw-1")
        val again = commit(a, site, "ALICE", "pw-1")
        assertTrue(again is SaveOutcome.AlreadySaved)
        assertEquals(1, blocking { a.entries() }.size)
    }

    @Test fun anUpdateKeepsTheLastFivePreviousPasswords() {
        val a = repo()
        blocking { a.createVault(password) }
        commit(a, site, "alice", "pw-0")
        for (i in 1..7) {
            advance(1_000)
            val outcome = commit(a, site, "alice", "pw-$i")
            assertTrue(outcome is SaveOutcome.Saved && outcome.plan is SavePlan.UpdatePassword)
        }
        val entry = blocking { a.entries() }.single().payload
        assertEquals("pw-7", entry.password)
        assertEquals(listOf("pw-6", "pw-5", "pw-4", "pw-3", "pw-2"), entry.previousPasswords.map { it.password })
        assertEquals("the update changed the entry, it did not add one", 1, blocking { a.entries() }.size)
    }

    @Test fun theGeneratedLoginGetsTheUsernameTypedBesideIt() {
        val a = repo()
        blocking { a.createVault(password) }
        // The generator screen saved the password first, with the username known at that time (none).
        commit(a, site, "", "G3nerated-pass", notes = "Created by Zekey generator")
        val outcome = commit(a, site, "alice", "G3nerated-pass")
        assertTrue(outcome is SaveOutcome.Saved && outcome.plan is SavePlan.AddUsername)
        val entry = blocking { a.entries() }.single().payload
        assertEquals("alice", entry.username)
        assertEquals("G3nerated-pass", entry.password)
        assertEquals("Created by Zekey generator", entry.notes)
        assertEquals(emptyList<Any>(), entry.previousPasswords)
    }

    @Test fun aNewAppLoginIsLinkedToThatAppOnly() {
        val a = repo()
        blocking { a.createVault(password) }
        commit(a, bank, "alice", "pw-1", name = "Example Bank")
        val saved = blocking { a.entries() }.single().payload
        assertEquals(listOf("com.example.bank"), saved.androidPackageNames)
        assertTrue(bank.matches(saved))
        assertFalse(bank.copy(certificateSha256 = "2E".repeat(32)).matches(saved))
    }

    @Test fun aVaultThatChangedUnderTheScreenWritesNothingAndShowsTheNewAction() {
        val a = repo()
        blocking { a.createVault(password) }
        val shown = blocking { SaveActions.plan(a, site, "alice", "pw-2") }
        assertEquals(SavePlan.Create, shown)
        // Meanwhile (a sync, another phone) the login appeared.
        blocking { a.saveEntry(login("Example", "pw-1").copy(domains = listOf("accounts.example.com"), websiteUrl = "https://accounts.example.com")) }
        val outcome = blocking { SaveActions.commit(a, shown, site, own, "Example", "alice", "pw-2", "", now) }
        assertTrue(outcome is SaveOutcome.PlanChanged && outcome.plan is SavePlan.UpdatePassword)
        assertEquals("nothing was written", "pw-1", blocking { a.entries() }.single().payload.password)
    }

    @Test fun aReadOnlyVaultRefusesTheSaveAndKeepsEverything() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        commit(a, site, "alice", "pw-1")
        val b = repo("phone-2")
        blocking { b.unlockVault(password) }
        b.lock()
        blocking { a.deleteVault() }
        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        assertTrue(b.syncState.value.readOnly)
        try {
            commit(b, site, "bob", "pw-2")
            fail("read-only")
        } catch (e: VaultReadOnlyException) {
            // expected: the screen shows its reason and keeps the typed values
        }
        assertEquals(1, blocking { b.entries() }.size)
    }

    @Test fun aLockedVaultCannotBeSavedInto() {
        val a = repo()
        blocking { a.createVault(password) }
        val shown = blocking { SaveActions.plan(a, site, "alice", "pw-1") }
        a.lock()
        try {
            blocking { SaveActions.commit(a, shown, site, own, "Example", "alice", "pw-1", "", now) }
            fail("locked")
        } catch (e: VaultSession.VaultLockedException) {
            // expected
        }
    }
}
