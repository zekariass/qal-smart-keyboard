package com.qalsmartkeyboard.app.autofill

import com.qalsmartkeyboard.app.passwordmanager.UnlockResult
import com.qalsmartkeyboard.app.passwordmanager.VaultRepositoryTestBase
import com.qalsmartkeyboard.data.passwordvault.CredentialLinkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The repository side of autofill against [com.qalsmartkeyboard.app.passwordmanager.FakeVaultServer]: linking an app
 * (R2-01, P1) makes the next request match on this and the user's other phones, a copy with another certificate does
 * not; unlinking takes it away; the unlock chip is not offered to a signed-out phone without a vault (R2-06, D13); and the
 * Credential Manager unlock-then-select step does not ask twice in "Immediately" mode (R2-05).
 */
class AutofillVaultTest : VaultRepositoryTestBase() {
    private val own = "com.zekeysmartkeyboard.app"
    private val cert = "1F".repeat(32)
    private val bank = RequestOrigin("com.example.bank", cert, isBrowser = false, verifiedWebHost = null)

    @Test fun aLinkedAppMatchesOnEveryPhoneAndASideloadedCopyDoesNot() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val id = blocking { a.saveEntry(login("Bank", "b-1")) }
        assertFalse(bank.matches(blocking { a.entries() }.single().payload))

        assertTrue(blocking { a.linkLogin(id, bank.linkTarget(own)!!) })
        assertTrue(bank.matches(blocking { a.entries() }.single().payload))

        val b = repo("phone-2")
        assertEquals(UnlockResult.Success, blocking { b.unlockVault(password) })
        val synced = blocking { b.entries() }.single().payload
        assertTrue("the link syncs to the other phone", bank.matches(synced))
        val sideloaded = bank.copy(certificateSha256 = "2E".repeat(32))
        assertFalse("same package, another certificate", sideloaded.matches(synced))
        assertFalse("another package, same certificate", bank.copy(packageName = "com.evil.bank").matches(synced))
    }

    @Test fun aBrowserPickLinksTheExactHost() {
        val a = repo()
        blocking { a.createVault(password) }
        val id = blocking { a.saveEntry(login("Example", "e-1")) }
        val page = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = "login.example.com")
        blocking { a.linkLogin(id, page.linkTarget(own)!!) }
        val payload = blocking { a.entries() }.single().payload
        assertEquals(listOf("login.example.com"), payload.domains)
        assertTrue(page.matches(payload))
        assertFalse(page.copy(verifiedWebHost = "example.com").matches(payload))
    }

    @Test fun unlinkingAnAppStopsTheMatch() {
        val a = repo()
        blocking { a.createVault(password) }
        val id = blocking { a.saveEntry(login("Bank", "b-1")) }
        blocking { a.linkLogin(id, bank.linkTarget(own)!!) }
        val linked = blocking { a.entries() }.single()
        val unlinked = CredentialLinkPolicy.withoutApp(linked.payload, "com.example.bank") { cert }
        blocking { a.saveEntry(unlinked, id) }
        val payload = blocking { a.entries() }.single().payload
        assertEquals(emptyList<String>(), payload.androidPackageNames)
        assertEquals(emptyList<String>(), payload.signingCertificates)
        assertFalse(bank.matches(payload))
    }

    @Test fun theUnlockChipNeedsAnAccountOrAVaultOnThisPhone() {
        account = null
        assertFalse("signed out, nothing here", repo("fresh").canServeAutofill())
        account = "user-a"
        assertTrue("signed in: a new phone can adopt the account's vault", repo("fresh").canServeAutofill())

        val a = repo("phone-1")
        blocking { a.createVault(password) }
        account = null
        assertTrue("signed out, but this phone holds a vault that opens locally", repo("phone-1").canServeAutofill())
    }

    @Test fun credentialManagerUnlockThenSelectAsksOnceInImmediateMode() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 0
        a.onBackground()
        assertFalse(a.isUnlocked())

        // The unlock activity: unlocked in the foreground, the grace is granted with the result, then it closes.
        a.onForeground()
        assertEquals(UnlockResult.Success, blocking { a.unlockVault(password) })
        a.grantGrace()
        a.onBackground()
        advance(5_000)
        // The selection activity starts: still open, so no second unlock.
        assertTrue(a.isUnlocked())
        a.onForeground()
        a.endGrace()
        assertTrue("released while the selection is on screen", a.isUnlocked())
        a.onBackground()
        assertFalse("and locked again when it closes", a.isUnlocked())
    }
}
