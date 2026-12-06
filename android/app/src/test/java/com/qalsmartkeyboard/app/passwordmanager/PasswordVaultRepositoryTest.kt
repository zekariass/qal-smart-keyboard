package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.robolectric.Robolectric
import java.io.File
import java.util.Base64

/** The earlier A1 fixes, still holding after the 2026-12 rework (see [PasswordVaultReviewFixesTest] for the new ones). */
class PasswordVaultRepositoryTest : VaultRepositoryTestBase() {
    // ------------------------------------------------------------------ A1-01: new device / reinstall

    @Test fun aSecondDeviceAndAReinstallUnlockAndSeeTheEntries() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }

        val b = repo("phone-2")
        assertFalse(b.hasLocalVault())
        assertTrue(blocking { b.unlock(password) })
        assertEquals(mapOf("Gmail" to "g-1"), b.passwords())

        wipe("phone-1") // reinstall / clear data
        val reinstalled = repo("phone-1")
        assertTrue(blocking { reinstalled.unlock(password) })
        assertEquals(mapOf("Gmail" to "g-1"), reinstalled.passwords())
        assertTrue(reinstalled.hasLocalVault())
    }

    // ------------------------------------------------------------------ A1-02: recovery keeps the recovery key

    @Test fun recoveryOnANewDeviceKeepsTheRecoveryKeyValidAndSetsTheNewPassword() {
        val a = repo("phone-1")
        val key = blocking { a.createVault(password) }.recoveryKey
        blocking { a.saveEntry(login("Bank", "b-1")) }
        val recoveryWrapBefore = server.vault().crypto["recoveryWrappedDekCiphertext"]

        val b = repo("phone-2")
        val newPassword = "a brand new passphrase".toCharArray()
        assertTrue(blocking { b.recover(key, newPassword.copyOf()) })
        assertEquals(mapOf("Bank" to "b-1"), b.passwords())
        assertEquals(recoveryWrapBefore, server.vault().crypto["recoveryWrappedDekCiphertext"])

        // The printed key still opens the server's recovery wrap, and the new password opens the master wrap.
        val c = server.vault().crypto
        fun bytes(k: String) = Base64.getDecoder().decode(c[k]!!.jsonPrimitive.content)
        val viaKey = VaultCrypto.unwrapDekWithRecovery(VaultCrypto.decodeRecoveryKey(key),
            VaultCrypto.SealedBytes(bytes("recoveryWrappedDekNonce"), bytes("recoveryWrappedDekCiphertext")))
        val params = c["kdfParameters"]!!.jsonObject
        val viaPassword = VaultCrypto.unwrapDek(newPassword, bytes("kdfSalt"),
            VaultCrypto.KdfParameters(params["memoryKiB"]!!.jsonPrimitive.content.toInt(),
                params["iterations"]!!.jsonPrimitive.content.toInt(), params["parallelism"]!!.jsonPrimitive.content.toInt()),
            VaultCrypto.SealedBytes(bytes("wrappedDekNonce"), bytes("wrappedDekCiphertext")))
        assertArrayEquals(viaKey, viaPassword)

        // ... so the same key recovers a second time.
        wipe("phone-2")
        assertTrue(blocking { repo("phone-2").recover(key, "yet another passphrase".toCharArray()) })
    }

    // ------------------------------------------------------------------ A1-03 / A1-10: auto-lock in the background

    @Test fun theTimedAutoLockHoldsInTheBackgroundWithoutTheAppReturning() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 60
        a.onBackground()
        advance(59_000)
        assertTrue(a.isUnlocked())
        advance(2_000)
        // No onForeground: the keyboard or the autofill service asking is enough to enforce the deadline.
        assertFalse(a.isUnlocked())
        assertFalse(a.unlocked.value)
        try {
            blocking { a.entries() }
            fail("entries must not be readable after the deadline")
        } catch (e: Exception) {
            assertTrue(e is com.qalsmartkeyboard.data.passwordvault.VaultSession.VaultLockedException)
        }
    }

    @Test fun theMainThreadTimerLocksAtTheDeadline() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 300
        a.onBackground()
        advance(300_000)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.SECONDS)
        assertFalse(a.unlocked.value)
    }

    @Test fun immediateModeLocksWhenTheAppLeavesAndReturningInTimeKeepsTheVaultOpen() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 60
        a.onBackground()
        advance(30_000)
        a.onForeground()
        advance(3_600_000) // in the foreground no background deadline runs
        assertTrue(a.isUnlocked())

        a.autoLockSeconds = 0
        a.onBackground()
        assertFalse(a.isUnlocked())
    }

    @Test fun theForegroundTrackerFollowsTheLastVisibleActivity() {
        val a = repo()
        blocking { a.createVault(password) }
        a.autoLockSeconds = 0
        val tracker = VaultForegroundTracker(a)
        val first = Robolectric.buildActivity(android.app.Activity::class.java).get()
        val second = Robolectric.buildActivity(android.app.Activity::class.java).get()
        tracker.onActivityStarted(first)
        tracker.onActivityStarted(second)
        tracker.onActivityStopped(first)
        assertTrue(a.isUnlocked()) // the autofill unlock screen closing over the app is not leaving the app
        tracker.onActivityStopped(second)
        assertFalse(a.isUnlocked())
    }

    // ------------------------------------------------------------------ A1-06: sync with several devices

    @Test fun uploadsDoNotSkipOtherDevicesChangesAndAConflictKeepsBothVersions() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val gmail = blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2")
        blocking { b.unlock(password) }

        // A edits Gmail; B then uploads something else. B must still receive A's edit.
        blocking { a.saveEntry(login("Gmail", "g-2"), gmail) }
        blocking { b.saveEntry(login("Netflix", "n-1")) }
        blocking { b.synchronise() }
        assertEquals(mapOf("Gmail" to "g-2", "Netflix" to "n-1"), b.passwords())

        // Both edit Gmail; B's upload conflicts. Neither edit is lost and sync keeps working.
        blocking { a.saveEntry(login("Gmail", "from-a"), gmail) }
        blocking { b.saveEntry(login("Gmail", "from-b"), gmail) }
        blocking { b.synchronise() }
        val onB = blocking { b.entries() }.filter { it.payload.websiteName == "Gmail" }.map { it.payload.password }.sorted()
        assertEquals(listOf("from-a", "from-b"), onB)
        blocking { a.synchronise() }
        val onA = blocking { a.entries() }.filter { it.payload.websiteName == "Gmail" }.map { it.payload.password }.sorted()
        assertEquals(listOf("from-a", "from-b"), onA)

        // A later edit on B uploads normally (the queue is not poisoned).
        blocking { b.saveEntry(login("Spotify", "s-1")) }
        blocking { a.synchronise() }
        assertEquals("s-1", a.passwords()["Spotify"])
    }

    @Test fun aStaleDeleteYieldsToTheOtherDevicesEdit() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val id = blocking { a.saveEntry(login("Shop", "s-1")) }
        val b = repo("phone-2")
        blocking { b.unlock(password) }
        blocking { a.saveEntry(login("Shop", "s-2"), id) }
        blocking { b.deleteEntry(id) }
        blocking { b.synchronise() }
        assertEquals(mapOf("Shop" to "s-2"), b.passwords())
    }

    @Test fun anOfflineUnlockUsesTheCacheAndTheLocalSnapshot() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "g-1")) }
        a.lock()
        server.offline = true
        assertTrue(blocking { a.unlock(password) }) // offline: the cached crypto and the local snapshot
        assertEquals(mapOf("Gmail" to "g-1"), a.passwords())
    }

    @Test fun aRevisionConflictDuringUnlockDoesNotFailTheUnlock() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val id = blocking { a.saveEntry(login("Gmail", "g-1")) }
        val b = repo("phone-2")
        blocking { b.unlock(password) }
        server.offline = true
        blocking { b.saveEntry(login("Gmail", "offline-b"), id) } // queued with base revision 1
        server.offline = false
        blocking { a.saveEntry(login("Gmail", "g-2"), id) }
        b.lock()
        assertTrue(blocking { b.unlock(password) })
        val gmail = blocking { b.entries() }.filter { it.payload.websiteName == "Gmail" }.map { it.payload.password }.sorted()
        assertEquals(listOf("g-2", "offline-b"), gmail)
    }

    // ------------------------------------------------------------------ A1-07: account binding

    @Test fun signingOutLocksAndForgetsAndAnotherAccountNeverReceivesTheQueue() {
        val phone = repo("phone-1")
        blocking { phone.createVault(password) }
        blocking { phone.saveEntry(login("A-site", "a-1")) }
        server.offline = true
        val queued = blocking { phone.saveEntry(login("A-offline", "a-2")) } // stays in the local queue
        server.offline = false

        // Account B (own vault created elsewhere) signs in on the same phone.
        server.user = "user-b"
        account = "user-b"
        blocking { repo("tablet").createVault("b passphrase 123".toCharArray()) }
        blocking { phone.onAccountChanged().join() }
        assertFalse(phone.isUnlocked())
        assertFalse(phone.hasLocalVault()) // A's snapshot is not offered to B

        assertTrue(blocking { phone.unlock("b passphrase 123".toCharArray()) })
        assertTrue(blocking { phone.entries() }.isEmpty())
        assertFalse(server.accepted["user-b"].orEmpty().contains(queued.toString()))
        assertTrue(server.vault().entries.isEmpty())
    }

    @Test fun aSignOutWithoutQueuedEditsRemovesTheLocalCiphertext() {
        val phone = repo("phone-1")
        blocking { phone.createVault(password) }
        blocking { phone.saveEntry(login("A-site", "a-1")) }
        account = null
        blocking { phone.onAccountChanged().join() }
        assertFalse(phone.isUnlocked())
        assertFalse(File(app.filesDir, "devices/phone-1/password-vault/vault.json").exists())
        assertFalse(File(app.filesDir, "devices/phone-1/password-vault/vault-crypto.json").exists())

        account = "user-a" // signs back in: the master password restores everything from the server
        assertTrue(blocking { phone.unlock(password) })
        assertEquals(mapOf("A-site" to "a-1"), phone.passwords())
    }

    @Test fun aTokenRefreshForTheSameAccountKeepsTheVaultOpen() {
        val phone = repo()
        blocking { phone.createVault(password) }
        blocking { phone.onAccountChanged().join() }
        assertTrue(phone.isUnlocked())
        assertTrue(phone.hasLocalVault())
    }

    @Test fun legacyFilesWithoutAnOwnerStillUnlockOffline() {
        val phone = repo()
        blocking { phone.createVault(password) }
        blocking { phone.saveEntry(login("Gmail", "g-1")) }
        phone.lock()
        // Files written before account binding carry no owner.
        val dir = vaultDir("phone-1")
        for (name in listOf("vault.json", "vault-crypto.json")) {
            val f = File(dir, name)
            f.writeText(f.readText().replace(Regex(""","ownerAccountId":"[^"]*""""), ""))
        }
        server.offline = true
        assertTrue(blocking { repo().unlock(password) })
    }

    // ------------------------------------------------------------------ A1-08: revoked devices

    @Test fun aRevokedDeviceCannotSyncUntilItProvesTheMasterPassword() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val stolen = repo("phone-2")
        blocking { stolen.unlock(password) }
        val stolenId = stolen.currentDeviceId()
        blocking { a.revokeDevice(stolenId) }

        blocking { a.saveEntry(login("New", "n-1")) }
        try {
            blocking { stolen.synchronise() }
            fail("a revoked device must not sync")
        } catch (e: com.qalsmartkeyboard.api.ApiError.Http) {
            assertEquals(403, e.status)
        }
        assertEquals("REVOKED", server.vault().devices[stolenId.toString()]!!.status)

        // The owner using the old phone again with the master password re-enrols it under a new device id.
        stolen.lock()
        assertTrue(blocking { stolen.unlock(password) })
        assertNotEquals(stolenId, stolen.currentDeviceId())
        assertEquals("n-1", stolen.passwords()["New"])
    }

    // ------------------------------------------------------------------ A1-18: unverified server metadata

    @Test fun corruptedServerWrapsDoNotReplaceTheKnownGoodCacheAndDoNotLockTheUserOut() {
        val a = repo()
        blocking { a.createVault(password) }
        a.lock()
        val cache = File(vaultDir("phone-1"), "vault-crypto.json")
        val before = cache.readText()
        val good = server.vault().crypto
        val v = server.vault()
        v.crypto = buildJsonObject {
            v.crypto.forEach { (k, value) -> put(k, value) }
            put("wrappedDekCiphertext", Base64.getEncoder().encodeToString(ByteArray(48) { 7 }))
        }
        // R1-06 part 1: the known-good cache opens the vault although the server's wrap is garbage...
        assertEquals(UnlockResult.Success, blocking { a.unlockVault(password) })
        assertEquals(before, cache.readText())
        // ... the background sync notices the difference and the cached copy can be put back.
        assertTrue(a.syncState.value.serverKeyMaterialChanged)
        blocking { a.reuploadCachedKeyMaterial() }
        assertEquals(good["wrappedDekCiphertext"], server.vault().crypto["wrappedDekCiphertext"])
        assertFalse(blocking { a.syncNow() }.serverKeyMaterialChanged)
    }

    @Test fun absurdKdfParametersAreRefusedBeforeArgon2Runs() {
        blocking { repo("phone-2").createVault(password) }
        val a = repo() // a new device: no cache, so the server's parameters are the only ones
        val v = server.vault()
        v.crypto = buildJsonObject {
            v.crypto.forEach { (k, value) -> put(k, value) }
            put("kdfParameters", Json.parseToJsonElement("""{"memoryKiB":1048576,"iterations":3,"parallelism":1}"""))
        }
        try {
            blocking { a.unlock(password) }
            fail("1 GiB Argon2 must be refused")
        } catch (e: PasswordVaultRepository.UnsupportedVaultParametersException) {
            // expected
        }
        assertEquals(UnlockResult.UnsupportedParameters, blocking { a.unlockVault(password) })
    }

    // ------------------------------------------------------------------ A1-12: no biometric hardware

    @Test fun biometricEnrolmentWithoutAUsableKeystoreReturnsNoCipherInsteadOfCrashing() {
        val a = repo()
        blocking { a.createVault(password) }
        assertEquals(null, a.biometricEncryptCipher())
        assertFalse(a.canUseBiometricUnlock())
        assertEquals(null, a.biometricDecryptCipher())
    }

    // ------------------------------------------------------------------ account id from the access token

    @Test fun theAccountIsTheAccessTokenSubject() {
        fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        val token = b64("""{"alg":"ES256"}""") + "." + b64("""{"sub":"5b5b5b5b-1a79-4cfb-9a8e-7b8a1f4d2c10","sid":"x"}""") + ".sig"
        assertEquals("5b5b5b5b-1a79-4cfb-9a8e-7b8a1f4d2c10", accessTokenSubject(token))
        assertEquals(null, accessTokenSubject("access-token"))
        assertEquals(null, accessTokenSubject(b64("{}") + "." + b64("""{"sid":"x"}""") + ".sig"))
    }
}
