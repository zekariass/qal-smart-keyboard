package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.VaultCrypto
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/** The repository side of the package D1 screens: the crypto revision, re-authentication, and the recovery flag across a restart. */
class PasswordVaultScreenSupportTest : VaultRepositoryTestBase() {
    private val isCryptoPut = { r: okhttp3.mockwebserver.RecordedRequest -> r.method == "PUT" && r.path!!.endsWith("/password-vault/crypto") }

    private fun cryptoBytes(key: String) = Base64.getDecoder().decode(server.vault().crypto[key]!!.jsonPrimitive.content)

    private fun recoveryKeyWorks(key: String): Boolean = runCatching {
        VaultCrypto.unwrapDekWithRecovery(VaultCrypto.decodeRecoveryKey(key),
            VaultCrypto.SealedBytes(cryptoBytes("recoveryWrappedDekNonce"), cryptoBytes("recoveryWrappedDekCiphertext")))
    }.isSuccess

    /** The server's key material as another device's password change would leave it: new master wrap, new counter. */
    private fun changedElsewhere() {
        val v = server.vault()
        v.cryptoRevision++
        v.crypto = buildJsonObject {
            v.crypto.forEach { (k, value) ->
                put(k, if (k == "wrappedDekNonce") JsonPrimitive(Base64.getEncoder().encodeToString(ByteArray(12) { 7 })) else value)
            }
        }
    }

    // ------------------------------------------------------------------ crypto_revision (decision 10, R1-11)

    @Test fun aKeyMaterialUpdateSendsTheCryptoRevisionAndTheEntryRevision() {
        val a = repo()
        blocking { a.createVault(password) }
        blocking { a.saveEntry(login("Gmail", "pw-1")) }
        val cryptoBefore = server.vault().cryptoRevision
        val entryRevision = server.vault().revision
        val bodies = mutableListOf<String>()
        beforeRequest = { r -> if (isCryptoPut(r)) bodies += r.body.clone().readUtf8() }

        blocking { a.changeMasterPassword(password, "another long passphrase".toCharArray()) }

        val sent = Json.parseToJsonElement(bodies.single()).jsonObject
        assertEquals(cryptoBefore, sent["expectedCryptoRevision"]!!.jsonPrimitive.longOrNull)
        assertEquals("older servers compare the entry revision", entryRevision, sent["expectedRevision"]!!.jsonPrimitive.longOrNull)
        assertEquals(cryptoBefore + 1, server.vault().cryptoRevision)
    }

    @Test fun anOlderServerWithoutACryptoRevisionStillWorks() {
        server.omitCryptoRevision = true
        val a = repo()
        blocking { a.createVault(password) }
        val bodies = mutableListOf<String>()
        beforeRequest = { r -> if (isCryptoPut(r)) bodies += r.body.clone().readUtf8() }

        blocking { a.changeMasterPassword(password, "another long passphrase".toCharArray()) }

        val sent = Json.parseToJsonElement(bodies.single()).jsonObject
        assertTrue("no crypto revision to send", sent["expectedCryptoRevision"] == null || sent["expectedCryptoRevision"] is JsonNull)
        assertNotNull(sent["expectedRevision"]?.jsonPrimitive?.longOrNull)
        val b = repo("phone-2")
        assertEquals(UnlockResult.Success, blocking { b.unlockVault("another long passphrase".toCharArray()) })
    }

    @Test fun aKeyChangeFromAnotherDeviceBetweenReadAndWriteIsRefusedAndReported() {
        val a = repo()
        blocking { a.createVault(password) }
        beforeRequest = { r -> if (isCryptoPut(r)) changedElsewhere() }

        try {
            blocking { a.changeMasterPassword(password, "another long passphrase".toCharArray()) }
            fail("the conflict must be reported")
        } catch (e: CryptoRevisionConflictException) {
            assertEquals(server.vault().cryptoRevision, e.currentCryptoRevision)
        }
        // Nothing of ours reached the server, and the screens are told the server's key settings differ from this phone's.
        assertEquals(JsonPrimitive(Base64.getEncoder().encodeToString(ByteArray(12) { 7 })), server.vault().crypto["wrappedDekNonce"])
        assertTrue(a.syncState.value.serverKeyMaterialChanged)
        // The password this phone knows still opens its own copy.
        a.lock()
        assertEquals(UnlockResult.Success, blocking { a.unlockVault(password) })
    }

    @Test fun aRecoveryKeyCommitRetriesOnceAfterAConflictAndCompletes() {
        val a = repo()
        val key = blocking { a.createVault(password) }.recoveryKey
        val fresh = blocking { a.createRecoveryKey() }
        var bumped = false
        beforeRequest = { r -> if (isCryptoPut(r) && !bumped) { bumped = true; server.vault().cryptoRevision++ } }

        blocking { a.commitRecoveryKey(fresh.substringAfterLast('-')) }

        assertTrue(bumped)
        assertTrue(recoveryKeyWorks(fresh))
        assertFalse(recoveryKeyWorks(key))
        assertFalse(a.recoveryKeyUnconfirmed)
    }

    @Test fun aRecoveryWithAConflictAnswersWithServerTroubleNotAWrongKey() {
        val a = repo()
        val key = blocking { a.createVault(password) }.recoveryKey
        val b = repo("phone-2")
        beforeRequest = { r -> if (isCryptoPut(r)) changedElsewhere() }

        val result = blocking { b.recoverVault(key, "brand new passphrase".toCharArray()) }

        assertEquals(UnlockResult.ServerTrouble(409, "REVISION_CONFLICT"), result)
        assertEquals(R_conflict, VaultMessages.forUnlock(result))
    }

    private val R_conflict = com.qalsmartkeyboard.app.R.string.pm_err_crypto_conflict

    // ------------------------------------------------------------------ re-authentication (decision 12)

    @Test fun theMasterPasswordIsCheckedAgainstTheOpenVaultWithoutChangingAnything() {
        val a = repo()
        blocking { a.createVault(password) }
        val callsBefore = server.calls.toMap()

        assertTrue(blocking { a.verifyMasterPassword(password) })
        assertEquals("a correct password is checked locally", callsBefore, server.calls.toMap())
        assertTrue(a.isUnlocked())
        // A wrong one may ask the server once whether the password was changed elsewhere, and never writes anything.
        assertFalse(blocking { a.verifyMasterPassword("not the master password".toCharArray()) })
        assertEquals(callsBefore["POST /me/password-vault"], server.calls["POST /me/password-vault"])
        assertNull(server.calls["PUT /me/password-vault/crypto"])
        assertTrue(a.isUnlocked())

        server.offline = true
        assertTrue("works offline from the cache", blocking { a.verifyMasterPassword(password) })
        assertFalse("a wrong password offline is just wrong", blocking { a.verifyMasterPassword("not the master password".toCharArray()) })
    }

    @Test fun verifyingZeroesTheTypedPasswordAndNeedsAnOpenVault() {
        val a = repo()
        blocking { a.createVault(password) }
        val typed = password
        blocking { a.verifyMasterPassword(typed) }
        assertTrue(typed.all { it == '\u0000' })

        a.lock()
        try {
            blocking { a.verifyMasterPassword(password) }
            fail("a locked vault cannot confirm anything")
        } catch (e: VaultSession.VaultLockedException) {
            // expected
        }
    }

    @Test fun aBiometricConfirmationNeedsAnEnrolmentForThisVault() {
        val a = repo()
        blocking { a.createVault(password) }
        // No fingerprint is enrolled: whatever cipher a prompt handed over, nothing is confirmed.
        assertFalse(blocking { a.verifyBiometric(javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")) })
    }

    // ------------------------------------------------------------------ recovery key flag across a process death (R3-01)

    @Test fun anUnconfirmedRecoveryKeyIsRememberedAcrossARestartButTheKeyIsNot() {
        val a = repo("phone-1")
        blocking { a.createVault(password) }
        val shown = blocking { a.createRecoveryKey() }
        assertEquals(shown, a.pendingRecoveryKey())
        assertTrue(a.recoveryKeyUnconfirmed)

        // A new process: same files, new repository object.
        val restarted = repo("phone-1")
        assertTrue("the app keeps asking", restarted.recoveryKeyUnconfirmed)
        assertEquals(UnlockResult.Success, blocking { restarted.unlockVault(password) })
        assertNull("the key itself lived in memory only", restarted.pendingRecoveryKey())
        assertTrue(restarted.recoveryKeyUnconfirmed)

        // The user makes a new one and confirms it: the flag clears.
        val second = blocking { restarted.createRecoveryKey() }
        blocking { restarted.commitRecoveryKey(second.substringAfterLast('-')) }
        assertFalse(restarted.recoveryKeyUnconfirmed)
        assertTrue(recoveryKeyWorks(second))
    }

    @Test fun keepingTheCurrentKeyClearsTheFlag() {
        val a = repo("phone-1")
        val key = blocking { a.createVault(password) }.recoveryKey
        blocking { a.createRecoveryKey() }
        assertTrue(a.cancelRecoveryKey())
        assertFalse(a.recoveryKeyUnconfirmed)
        assertTrue(recoveryKeyWorks(key))
    }
}
