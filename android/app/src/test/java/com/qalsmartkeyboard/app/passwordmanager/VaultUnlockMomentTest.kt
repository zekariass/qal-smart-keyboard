package com.qalsmartkeyboard.app.passwordmanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** U5.2: the repository records when the vault opened, on its monotonic clock, and forgets it on every kind of lock. */
class VaultUnlockMomentTest : VaultRepositoryTestBase() {
    @Test fun creatingAndUnlockingStartTheFiveMinutesAndLockingEndsThem() {
        val r = repo()
        assertFalse("nothing before the vault opened", r.unlockMoment.isSet)
        blocking { r.createVault(password) }
        assertTrue(r.unlockMoment.isFresh())
        advance(4 * 60_000L + 59_000L)
        assertTrue(r.unlockMoment.isFresh())
        advance(2_000L)
        assertFalse("5:01 after the unlock", r.unlockMoment.isFresh())
        assertTrue("still open", r.unlockMoment.isSet)

        r.lock()
        assertFalse(r.unlockMoment.isSet)
        assertEquals(UnlockResult.Success, blocking { r.unlockVault(password) })
        assertTrue("a new unlock starts a new window", r.unlockMoment.isFresh())
    }

    @Test fun theAutoLockAndASignOutClearTheMomentToo() {
        val r = repo()
        blocking { r.createVault(password) }
        r.onBackground()
        advance((r.autoLockSeconds + 1) * 1_000L)
        assertFalse(r.isUnlocked())
        assertFalse(r.unlockMoment.isSet)

        assertEquals(UnlockResult.Success, blocking { r.unlockVault(password) })
        r.onForeground()
        assertTrue(r.unlockMoment.isSet)
        account = null
        r.onAccountChanged()
        assertFalse(r.unlockMoment.isSet)
    }
}
