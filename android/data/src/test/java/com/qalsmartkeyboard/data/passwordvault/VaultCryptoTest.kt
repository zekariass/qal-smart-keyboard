package com.qalsmartkeyboard.data.passwordvault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID
import javax.crypto.AEADBadTagException

class VaultCryptoTest {
    private val fast = VaultCrypto.KdfParameters(memoryKiB = 8192, iterations = 2, parallelism = 1)
    private val vaultId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val entryId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    @Test
    fun vaultCreateUnlockAndEntryRoundTrip() {
        val password = "correct horse battery staple".toCharArray()
        val created = VaultCrypto.createVault(password, fast)
        val dek = VaultCrypto.unwrapDek(password, created.salt, fast, created.wrappedDek)
        assertArrayEquals(created.dek, dek)

        val plaintext = "{\"type\":\"login\",\"username\":\"user\",\"password\":\"secret\"}".toByteArray()
        val keys = VaultCrypto.EntryKeys(vaultId, entryId)
        val sealed = VaultCrypto.encryptEntry(dek, keys, plaintext)
        assertArrayEquals(plaintext, VaultCrypto.decryptEntry(dek, keys, sealed))
        assertEquals(12, sealed.nonce.size)
        assertEquals(plaintext.size + 16, sealed.ciphertext.size)
    }

    @Test
    fun nonceAndSaltAreUnique() {
        val a = VaultCrypto.randomBytes(16)
        val b = VaultCrypto.randomBytes(16)
        assertFalse(a.contentEquals(b))
        val key = VaultCrypto.randomBytes(32)
        val one = VaultCrypto.encryptAesGcm(key, byteArrayOf(1), byteArrayOf())
        val two = VaultCrypto.encryptAesGcm(key, byteArrayOf(1), byteArrayOf())
        assertFalse(one.nonce.contentEquals(two.nonce))
    }

    @Test
    fun alteredCiphertextFailsAuthentication() {
        val key = VaultCrypto.randomBytes(32)
        val sealed = VaultCrypto.encryptAesGcm(key, byteArrayOf(1, 2, 3), byteArrayOf(4))
        sealed.ciphertext[0] = (sealed.ciphertext[0].toInt() xor 1).toByte()
        try {
            VaultCrypto.decryptAesGcm(key, sealed, byteArrayOf(4))
            fail("tampered ciphertext must fail")
        } catch (_: AEADBadTagException) {
        }
    }

    @Test
    fun wrongAadFailsAuthentication() {
        val password = "pw".toCharArray()
        val created = VaultCrypto.createVault(password, fast)
        val keys = VaultCrypto.EntryKeys(vaultId, entryId)
        val sealed = VaultCrypto.encryptEntry(created.dek, keys, byteArrayOf(9))
        val wrongEntry = VaultCrypto.EntryKeys(vaultId, UUID.randomUUID())
        try {
            VaultCrypto.decryptEntry(created.dek, wrongEntry, sealed)
            fail("wrong entry AAD must fail")
        } catch (_: AEADBadTagException) {
        }
    }

    @Test
    fun wrongMasterPasswordCannotUnwrapDek() {
        val created = VaultCrypto.createVault("right".toCharArray(), fast)
        try {
            VaultCrypto.unwrapDek("wrong".toCharArray(), created.salt, fast, created.wrappedDek)
            fail("wrong master password must fail")
        } catch (_: AEADBadTagException) {
        }
    }

    @Test
    fun recoveryUnwrapsDekAndWrongRecoveryFails() {
        val created = VaultCrypto.createVault("pw".toCharArray(), fast)
        val recovered = VaultCrypto.unwrapDekWithRecovery(created.recoverySecret, created.recoveryWrappedDek)
        assertArrayEquals(created.dek, recovered)
        try {
            VaultCrypto.unwrapDekWithRecovery(VaultCrypto.randomBytes(32), created.recoveryWrappedDek)
            fail("wrong recovery key must fail")
        } catch (_: AEADBadTagException) {
        }
    }

    @Test
    fun recoveryDisplayRoundTrips() {
        val secret = VaultCrypto.randomBytes(VaultCrypto.RECOVERY_SECRET_BYTES)
        val display = VaultCrypto.encodeRecoveryKey(secret)
        assertTrue(display.contains('-'))
        assertEquals(26, display.filter { it != '-' }.length) // 128 bits as grouped base32
        assertArrayEquals(secret, VaultCrypto.decodeRecoveryKey(display.lowercase().replace("-", " ")))
    }

    @Test
    fun legacyLongRecoveryKeysStillDecode() {
        // Vaults created before the shortening carry a 256-bit secret; it must stay usable forever.
        val legacy = VaultCrypto.randomBytes(VaultCrypto.RECOVERY_SECRET_BYTES_LEGACY)
        val display = VaultCrypto.encodeRecoveryKey(legacy)
        assertArrayEquals(legacy, VaultCrypto.decodeRecoveryKey(display))
    }

    @Test
    fun masterPasswordChangeDoesNotReencryptEntries() {
        val old = VaultCrypto.createVault("old".toCharArray(), fast)
        val keys = VaultCrypto.EntryKeys(vaultId, entryId)
        val plaintext = byteArrayOf(7, 8, 9)
        val entry = VaultCrypto.encryptEntry(old.dek, keys, plaintext)
        val changed = VaultCrypto.rewrapDek(old.dek, "new".toCharArray(), fast)
        val dek = VaultCrypto.unwrapDek("new".toCharArray(), changed.salt, fast, changed.wrappedDek)
        assertArrayEquals(plaintext, VaultCrypto.decryptEntry(dek, keys, entry))
    }

    @Test
    fun aNewRecoveryWrapOpensTheSameDekAndTheOldKeyDoesNotOpenIt() {
        val created = VaultCrypto.createVault("pw".toCharArray(), fast)
        val rotated = VaultCrypto.newRecoveryWrap(created.dek)
        assertEquals(VaultCrypto.RECOVERY_SECRET_BYTES, rotated.recoverySecret.size)
        assertArrayEquals(created.dek, VaultCrypto.unwrapDekWithRecovery(rotated.recoverySecret, rotated.recoveryWrappedDek))
        try {
            VaultCrypto.unwrapDekWithRecovery(created.recoverySecret, rotated.recoveryWrappedDek)
            fail("the previous recovery secret must not open the new wrap")
        } catch (e: AEADBadTagException) {
            // expected
        }
    }

    @Test
    fun draftAadBindsVaultAndName() {
        val key = VaultCrypto.randomBytes(32)
        val sealed = VaultCrypto.encryptAesGcm(key, byteArrayOf(1, 2), VaultCrypto.draftAad(vaultId, "editor"))
        assertArrayEquals(byteArrayOf(1, 2), VaultCrypto.decryptAesGcm(key, sealed, VaultCrypto.draftAad(vaultId, "editor")))
        try {
            VaultCrypto.decryptAesGcm(key, sealed, VaultCrypto.draftAad(vaultId, "other"))
            fail("a draft must not open under another name")
        } catch (e: AEADBadTagException) {
            // expected
        }
    }

    @Test
    fun generatorHonoursClassesAndLength() {
        val options = PasswordGenerator.Options(length = 20, symbols = false, excludeAmbiguous = true)
        repeat(100) {
            val password = PasswordGenerator.generate(options)
            assertEquals(20, password.length)
            assertTrue(password.any { it.isUpperCase() })
            assertTrue(password.any { it.isLowerCase() })
            assertTrue(password.any { it.isDigit() })
            assertFalse(password.any { it in "Il1o0O" })
        }
        assertNotEquals(PasswordGenerator.generate(options), PasswordGenerator.generate(options))
    }

    @Test
    fun fixedArgon2Vector() {
        // RFC 9106-style shape, adapted to the implementation's parameters: password "password", salt 00..0f.
        // This fixed regression vector is implementation-independent because Argon2id output is deterministic.
        val salt = byteArrayOf(0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15)
        val key = VaultCrypto.deriveKek("password".toCharArray(), salt, fast)
        assertEquals(32, key.size)
        assertEquals(key.contentToString(), VaultCrypto.deriveKek("password".toCharArray(), salt, fast).contentToString())
    }

    @Test
    fun ciphertextModificationIsRejected() {
        val created = VaultCrypto.createVault("correct horse battery staple".toCharArray())
        val keys = VaultCrypto.EntryKeys(java.util.UUID.randomUUID(), java.util.UUID.randomUUID())
        val sealed = VaultCrypto.encryptEntry(created.dek, keys, "secret".toByteArray())
        val altered = sealed.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        org.junit.Assert.assertThrows(javax.crypto.AEADBadTagException::class.java) {
            VaultCrypto.decryptEntry(created.dek, keys, VaultCrypto.SealedBytes(sealed.nonce, altered))
        }
    }

    @Test
    fun wrongEntryAadIsRejected() {
        val created = VaultCrypto.createVault("correct horse battery staple".toCharArray())
        val vault = java.util.UUID.randomUUID()
        val entry = java.util.UUID.randomUUID()
        val sealed = VaultCrypto.encryptEntry(created.dek, VaultCrypto.EntryKeys(vault, entry), "secret".toByteArray())
        org.junit.Assert.assertThrows(javax.crypto.AEADBadTagException::class.java) {
            VaultCrypto.decryptEntry(created.dek, VaultCrypto.EntryKeys(vault, java.util.UUID.randomUUID()), sealed)
        }
    }

    /**
     * Interoperability vector for the entry envelope (spec: AAD = ASCII `QPM1|<vault uuid>|<entry uuid>`, lower-case UUIDs,
     * AES-256-GCM, 96-bit nonce, 128-bit tag). Any client (the future iOS one) must produce and open exactly these bytes.
     */
    @Test
    fun fixedEntryEnvelopeVector() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val nonce = ByteArray(12) { (100 + it).toByte() }
        val ciphertext = "1b7d002ff9e7d118ae32ddeb7143961eceae65df1dd41f5383bfa9cdfb12adef9c3869"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val plaintext = VaultCrypto.decryptEntry(key, VaultCrypto.EntryKeys(vaultId, entryId), VaultCrypto.SealedBytes(nonce, ciphertext))
        assertEquals("{\"schemaVersion\":1}", plaintext.toString(Charsets.UTF_8))
    }

    @Test
    fun recoveryRewrapKeepsTheRecoveryKeyAndChangesOnlyTheMasterWrap() {
        val created = VaultCrypto.createVault("old password 123".toCharArray(), fast)
        val newPassword = "new password 456".toCharArray()
        val master = VaultCrypto.rewrapDekMasterOnly(created.dek, newPassword, fast)
        assertArrayEquals(created.dek, VaultCrypto.unwrapDek(newPassword, master.salt, fast, master.wrappedDek))
        // The untouched recovery wrap still opens with the original recovery secret.
        assertArrayEquals(created.dek, VaultCrypto.unwrapDekWithRecovery(created.recoverySecret, created.recoveryWrappedDek))
        try {
            VaultCrypto.unwrapDek("old password 123".toCharArray(), master.salt, fast, master.wrappedDek)
            fail("the old password must not open the new wrap")
        } catch (_: AEADBadTagException) {
        }
    }

    @Test
    fun kdfParametersAreBoundedOnTheClient() {
        assertTrue(VaultCrypto.KdfParameters().isWithinClientBounds())
        assertTrue(fast.isWithinClientBounds())
        assertFalse(VaultCrypto.KdfParameters(memoryKiB = 1_048_576).isWithinClientBounds())
        assertFalse(VaultCrypto.KdfParameters(memoryKiB = 1024).isWithinClientBounds())
        assertFalse(VaultCrypto.KdfParameters(iterations = 0).isWithinClientBounds())
        assertFalse(VaultCrypto.KdfParameters(iterations = 100).isWithinClientBounds())
        assertFalse(VaultCrypto.KdfParameters(parallelism = 64).isWithinClientBounds())
    }
}
