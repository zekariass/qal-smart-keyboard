package com.qalsmartkeyboard.data.passwordvault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android-Keystore wrapping for optional biometric unlock. The key never leaves the device. Encryption requires a
 * BiometricPrompt-authenticated CryptoObject cipher; the master password remains the independent new-device unlock.
 */
object VaultKeystore {
    private const val KEY_ALIAS = "zekey.password-vault.biometric.v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    fun keyExists(): Boolean = keystore().containsAlias(KEY_ALIAS)

    fun deleteKey() {
        keystore().deleteEntry(KEY_ALIAS)
    }

    /** Creates/returns the biometric-bound key. Invalidates existing keys when biometric enrolment changes. */
    fun createKey() {
        if (keyExists()) return
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build())
        generator.generateKey()
    }

    /**
     * Encryption cipher for use as BiometricPrompt CryptoObject. A key invalidated by a biometric-enrolment change is
     * replaced by a fresh one (enabling biometric unlock wraps the DEK again anyway). Throws when the device cannot hold
     * an authentication-bound key at all (no secure lock screen or no enrolled biometric): callers must handle that.
     */
    fun encryptCipher(): Cipher {
        createKey()
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            deleteKey()
            createKey()
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        }
    }

    /** Decryption cipher for use as BiometricPrompt CryptoObject. Throws [KeyPermanentlyInvalidatedException] after an
     *  enrolment change: the wrapped DEK can then never be opened again and must be discarded. */
    fun decryptCipher(iv: ByteArray): Cipher {
        require(keyExists()) { "biometric vault key does not exist" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        }
    }

    fun encryptWithAuthenticatedCipher(cipher: Cipher, dek: ByteArray): VaultCrypto.SealedBytes {
        val ciphertext = cipher.doFinal(dek)
        return VaultCrypto.SealedBytes(cipher.iv, ciphertext)
    }

    fun decryptWithAuthenticatedCipher(cipher: Cipher, sealed: VaultCrypto.SealedBytes): ByteArray =
        cipher.doFinal(sealed.ciphertext)

    private fun secretKey(): SecretKey =
        (keystore().getEntry(KEY_ALIAS, null) as KeyStore.SecretKeyEntry).secretKey

    private fun keystore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
}
