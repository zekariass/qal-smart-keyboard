package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.app.autofill.RequestOrigin
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.ime.vault.FieldRole
import com.qalsmartkeyboard.ime.vault.RequesterIdentity
import com.qalsmartkeyboard.ime.vault.VaultRequester
import com.qalsmartkeyboard.ime.vault.VaultState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The keyboard's vault port over the real repository and [FakeVaultServer] (ADR 0051): matching by package and
 * certificate, labels only, a value released only while unlocked and never into Zekey, and the unlock grace it owns.
 */
class KeyboardVaultPortTest : VaultRepositoryTestBase() {
    private val own = "com.zekeysmartkeyboard.app"
    private val bankPkg = "com.example.bank"
    private val cert = "1F".repeat(32)
    private val bank = RequestOrigin(bankPkg, cert, isBrowser = false, verifiedWebHost = null)
    private val certificates = mutableMapOf(bankPkg to cert, "com.evil.bank" to "2E".repeat(32))
    private var unlockStarts = 0
    private var unlockOpens = true
    private var phoneLocked = false

    private fun port(r: PasswordVaultRepository) = KeyboardVaultPort(
        r, own,
        certificateOf = { certificates[it] },
        startUnlock = { unlockStarts++; unlockOpens },
        mainPost = { it.run() },
        labelOf = { if (it == bankPkg) "Bank" else it },
        vouchedFor = { it == bankPkg },
        deviceLocked = { phoneLocked },
    )

    @Before fun resetRelay() = KeyboardUnlockRelay.resetForTest()

    @After fun clearRelay() = KeyboardUnlockRelay.resetForTest()

    private fun note(name: String) = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.SECURE_NOTE, websiteName = name, secureNote = "note body", createdAt = now, updatedAt = now,
    )

    /** An unlocked vault with Bank (linked to the bank app), Mail (unlinked) and a secure note. */
    private fun vault(): Pair<PasswordVaultRepository, Map<String, String>> {
        val r = repo()
        blocking { r.createVault(password) }
        val bankId = blocking { r.saveEntry(login("Bank", "b-1")) }
        advance(1_000)
        val mailId = blocking { r.saveEntry(login("Mail", "m-1").copy(username = "", email = "carol@example.com", domains = listOf("mail.example.com"))) }
        val noteId = blocking { r.saveEntry(note("Diary")) }
        assertTrue(blocking { r.linkLogin(bankId, bank.linkTarget(own)!!) })
        return r to mapOf("bank" to bankId.toString(), "mail" to mailId.toString(), "note" to noteId.toString())
    }

    @Test fun theStateFollowsTheVault() {
        account = null
        assertEquals(VaultState.NO_VAULT, port(repo("fresh")).state())
        account = "user-a"
        val (r, _) = vault()
        val p = port(r)
        assertEquals(VaultState.UNLOCKED, p.state())
        r.lock()
        assertEquals(VaultState.LOCKED, p.state())
    }

    @Test fun whoIsAsking() {
        val p = port(repo())
        assertEquals(VaultRequester.OWN_APP, p.requester(own))
        assertEquals(VaultRequester.BROWSER, p.requester("com.android.chrome"))
        assertEquals(VaultRequester.APP, p.requester(bankPkg))
    }

    @Test fun matchesNeedThePackageAndItsCertificate() {
        val (r, ids) = vault()
        val p = port(r)
        val m = p.matches(bankPkg)
        assertEquals(listOf(ids["bank"]), m.map { it.id })
        assertEquals("Bank", m.single().title)
        assertEquals("al•••ce", m.single().maskedLogin)
        assertTrue(m.single().hasLogin && m.single().hasPassword)
        assertTrue("another certificate", p.matches("com.evil.bank").isEmpty())
        assertTrue("a certificate that cannot be read", p.matches("com.unknown").isEmpty())
        assertTrue("never a browser", p.matches("com.android.chrome").isEmpty())
        assertTrue("never Zekey", p.matches(own).isEmpty())
    }

    @Test fun theSearchLooksAtNamesLoginsAndAddressesNeverPasswordsOrNotes() {
        val (r, ids) = vault()
        val p = port(r)
        assertEquals(listOf("Bank", "Mail"), p.search("").map { it.title }) // logins only, by name
        assertEquals(listOf(ids["mail"]), p.search("carol").map { it.id })
        assertEquals(listOf(ids["mail"]), p.search("mail.example").map { it.id })
        assertTrue(p.search("b-1").isEmpty())
        assertTrue(p.search("Diary").isEmpty())
        assertEquals("ca•••@example.com", p.search("Mail").single().maskedLogin)
        r.lock()
        assertTrue(p.search("").isEmpty())
    }

    @Test fun aValueIsReleasedOnlyForItsRoleWhileUnlockedAndNeverIntoZekey() {
        val (r, ids) = vault()
        val p = port(r)
        assertEquals("b-1", String(p.release(ids["bank"]!!, bankPkg, FieldRole.PASSWORD, false)!!))
        assertEquals("alice", String(p.release(ids["bank"]!!, bankPkg, FieldRole.USERNAME, false)!!))
        // A login picked for another app is released for the field it was picked for (no link is made).
        assertEquals("carol@example.com", String(p.release(ids["mail"]!!, "com.unlinked", FieldRole.USERNAME, false)!!))
        assertNull(p.release(ids["bank"]!!, own, FieldRole.PASSWORD, true))
        assertNull(p.release(ids["note"]!!, bankPkg, FieldRole.PASSWORD, true))
        assertNull(p.release("not-an-id", bankPkg, FieldRole.PASSWORD, true))
        r.lock()
        assertNull(p.release(ids["bank"]!!, bankPkg, FieldRole.PASSWORD, false))
    }

    @Test fun aPasswordGoesIntoAnAppItIsNotLinkedToOnlyAfterTheConfirmation() {
        // V2 H1: a sideloaded look-alike (another certificate) or any unlinked app, and every browser.
        val (r, ids) = vault()
        val p = port(r)
        assertNull("look-alike, no confirmation", p.release(ids["bank"]!!, "com.evil.bank", FieldRole.PASSWORD, false))
        assertNull("unlinked app, no confirmation", p.release(ids["mail"]!!, bankPkg, FieldRole.PASSWORD, false))
        assertNull("browser, no confirmation", p.release(ids["bank"]!!, "com.android.chrome", FieldRole.PASSWORD, false))
        assertNull("no certificate, no confirmation", p.release(ids["bank"]!!, "com.unknown", FieldRole.PASSWORD, false))
        assertEquals("b-1", String(p.release(ids["bank"]!!, "com.evil.bank", FieldRole.PASSWORD, true)!!))
        assertEquals("m-1", String(p.release(ids["mail"]!!, "com.android.chrome", FieldRole.PASSWORD, true)!!))
    }

    @Test fun theAppIsNamedWithItsPackageAndWhetherPlayInstalledIt() {
        val p = port(repo())
        assertEquals(RequesterIdentity("Bank", bankPkg, true), p.identity(bankPkg))
        assertEquals(RequesterIdentity("com.evil.bank", "com.evil.bank", false), p.identity("com.evil.bank"))
    }

    @Test fun nothingIsListedOrReleasedWhileThePhoneIsLocked() {
        // V2 L2: a field over the lock screen while the vault's own auto-lock has not run yet.
        val (r, ids) = vault()
        val p = port(r)
        phoneLocked = true
        assertEquals(VaultState.DEVICE_LOCKED, p.state())
        assertTrue(p.search("").isEmpty())
        assertTrue(p.matches(bankPkg).isEmpty())
        assertNull(p.release(ids["bank"]!!, bankPkg, FieldRole.PASSWORD, true))
        assertNull(p.release(ids["bank"]!!, bankPkg, FieldRole.USERNAME, true))
        r.lock()
        assertEquals("no unlock over the lock screen either", VaultState.DEVICE_LOCKED, p.state())
        phoneLocked = false
        assertEquals(VaultState.LOCKED, p.state())
    }

    @Test fun theUnlockGraceIsOwnedByTheKeyboardAndEndsWhenThePanelIsDone() {
        val (r, _) = vault()
        r.autoLockSeconds = 0
        r.onBackground()
        assertFalse(r.isUnlocked())
        val p = port(r)
        val answers = ArrayList<Boolean>()
        p.requestUnlock { answers += it }
        assertEquals(1, unlockStarts)
        // The unlock screen: in the foreground, unlocked, the grace granted, then it closes.
        r.onForeground()
        blocking { r.unlockVault(password) }
        r.grantGrace(owner = GraceOwner.KEYBOARD)
        KeyboardUnlockRelay.report(true)
        r.onBackground()
        assertEquals(listOf(true), answers)
        advance(5_000)
        assertTrue("open for the fill", r.isUnlocked())
        p.finished()
        assertFalse("locked once the panel is done", r.isUnlocked())
    }

    @Test fun aGraceWindowOpenedByAnotherScreenIsLeftAlone() {
        val (r, _) = vault()
        r.autoLockSeconds = 0
        r.grantGrace()
        r.onBackground()
        port(r).finished()
        assertTrue(r.isUnlocked())
    }

    @Test fun aSearchZekeyScreenClosingDoesNotEndTheKeyboardsGraceNorTheOtherWayRound() {
        // V2 L4: one grace window per owner; each screen ends only its own.
        val (r, _) = vault()
        r.autoLockSeconds = 0
        val p = port(r)
        p.requestUnlock { }
        r.grantGrace(owner = GraceOwner.KEYBOARD)
        KeyboardUnlockRelay.report(true)
        r.grantGrace(owner = GraceOwner.AUTOFILL)
        r.onBackground()
        r.endGrace(GraceOwner.AUTOFILL) // a Search Zekey screen closed
        assertTrue("the keyboard's grace still holds", r.isUnlocked())
        r.grantGrace(owner = GraceOwner.AUTOFILL) // the autofill unlock opens one for the system sheet
        p.finished() // the keyboard panel closes
        assertTrue("the autofill grace still holds", r.isUnlocked())
        r.endGrace(GraceOwner.AUTOFILL)
        assertFalse(r.isUnlocked())
    }

    @Test fun anUnlockScreenThatCannotOpenOrANewerRequestAnswersNo() {
        val p = port(repo())
        val answers = ArrayList<Boolean>()
        unlockOpens = false
        p.requestUnlock { answers += it }
        assertEquals(listOf(false), answers)
        unlockOpens = true
        p.requestUnlock { answers += it }
        p.requestUnlock { answers += it } // the older one is answered no
        assertEquals(listOf(false, false), answers)
        KeyboardUnlockRelay.report(false)
        assertEquals(listOf(false, false, false), answers)
        KeyboardUnlockRelay.report(true) // nobody waits any more
        assertEquals(3, answers.size)
    }

    @Test fun theListenerHearsALock() {
        val (r, _) = vault()
        val heard = CountDownLatch(1)
        val handle = port(r).addListener { heard.countDown() }
        r.lock()
        assertTrue(heard.await(5, TimeUnit.SECONDS))
        handle.close()
    }
}
