package com.qalsmartkeyboard.app.autofill

import com.qalsmartkeyboard.app.passwordmanager.UnlockResult
import com.qalsmartkeyboard.app.passwordmanager.VaultRepositoryTestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The in-memory hand-off of typed passwords (R2 D2): single use, five minutes, wiped on lock, never printed. */
class PendingSecretHandoffTest : VaultRepositoryTestBase() {
    private val site = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = "example.com")
    private var tick = 1_000L
    private val handoff = PendingSecretHandoff { tick }

    private fun save(pw: String = "hunter2!") = PendingSave(site, "example.com", "alice", pw.toCharArray())

    @Test fun aTokenNamesOneValueAndConsumingRemovesAndWipesIt() {
        val s = save()
        val token = handoff.put(s)
        assertEquals(32, token.length)
        assertTrue(token.all { it in "0123456789abcdef" })
        assertEquals("hunter2!", handoff.peek(token)!!.passwordText())
        assertEquals("peeking again is fine: a re-created screen reads the same token", "hunter2!", handoff.peek(token)!!.passwordText())
        handoff.consume(token)
        assertNull(handoff.peek(token))
        assertTrue(s.isWiped)
        assertNull(s.passwordText())
        assertEquals(0, handoff.size)
    }

    @Test fun tokensAreUniqueAndUnknownOnesGiveNothing() {
        val a = handoff.put(save("a"))
        val b = handoff.put(save("b"))
        assertNotEquals(a, b)
        assertNull(handoff.peek("0".repeat(32)))
        assertNull(handoff.peek(null))
        handoff.consume("nope")
        handoff.consume(null)
        assertEquals(2, handoff.size)
    }

    @Test fun aValueExpiresAfterFiveMinutes() {
        val s = save()
        val token = handoff.put(s)
        tick += PendingSecretHandoff.TTL_MILLIS - 1
        assertNotNull(handoff.peek(token))
        tick += 1
        assertNull(handoff.peek(token))
        assertTrue("expired values are wiped, not just forgotten", s.isWiped)
    }

    @Test fun onlyAFewValuesWaitAtOnceAndTheOldestGoesFirst() {
        val all = (1..PendingSecretHandoff.MAX_PENDING + 1).map { save("pw-$it") }
        val tokens = all.map { handoff.put(it) }
        assertEquals(PendingSecretHandoff.MAX_PENDING, handoff.size)
        assertNull(handoff.peek(tokens.first()))
        assertTrue(all.first().isWiped)
        assertNotNull(handoff.peek(tokens.last()))
    }

    @Test fun lockingTheVaultWipesEverythingAndUnlockingDoesNotBringItBack() {
        val a = repo()
        blocking { a.createVault(password) }
        handoff.bindTo(a)
        val s = save()
        val token = handoff.put(s)
        assertNotNull(handoff.peek(token))
        a.lock()
        assertNull(handoff.peek(token))
        assertTrue(s.isWiped)
        assertEquals(UnlockResult.Success, blocking { a.unlockVault(password) })
        assertNull("typing the master password does not revive a wiped value", handoff.peek(token))
    }

    @Test fun bindingIsIdempotentAndFollowsTheLatestRepository() {
        val a = repo("phone-1")
        val b = repo("phone-2")
        blocking { a.createVault(password) }
        handoff.bindTo(a)
        handoff.bindTo(a)
        val token = handoff.put(save())
        handoff.bindTo(b)
        a.lock()
        assertNotNull("the first repository no longer clears this hand-off", handoff.peek(token))
        b.lock()
        assertNull(handoff.peek(token))
    }

    @Test fun nothingPrintsTheValues() {
        val s = save()
        assertFalse(s.toString().contains("hunter2"))
        assertFalse(s.toString().contains("alice"))
        assertEquals("PendingSave(redacted)", s.toString())
    }
}
