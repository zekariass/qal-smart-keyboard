package com.qalsmartkeyboard.platform.crypto.kms;

import java.util.Map;

/**
 * Extension point for a managed cloud KMS. The owner chose Google Cloud KMS (ADR 0005 amendment 2026-12-30):
 * {@link GoogleCloudKmsClient} is registered for {@code qal.crypto.kms.provider=cloud}, over the REST API, so
 * there is no cloud SDK dependency.
 *
 * <p>How a provider slots in (ADR 0005):
 * <ul>
 * <li><b>GCP Cloud KMS</b> ({@link GoogleCloudKmsClient}): {@code :encrypt} with {@code name = keyName} (a
 * {@code projects/../cryptoKeys/..} resource), {@code plaintext} and
 * {@code additionalAuthenticatedData = KmsContext.canonicalBytes(context)}; {@code :decrypt} with the same
 * name and AAD. Cloud KMS picks the key version from the ciphertext, so KEK rotation needs no change
 * here. The encrypt answer names the key version used, which {@link #encryptReportingVersion} returns so that
 * {@code user_data_keys.kms_key_version} records it (the re-wrap job, ADR 0005 amendment 2026-12-30).</li>
 * <li><b>AWS KMS:</b> {@code KmsClient.encrypt(keyId = keyName, plaintext, encryptionContext = context)} and
 * {@code decrypt(ciphertextBlob, encryptionContext = context, keyId = keyName)}.</li>
 * </ul>
 * Implementations throw any exception on failure; {@link CloudKeyManagementService} wraps it without
 * exposing data.
 */
public interface CloudKmsClient {

	/**
	 * A ciphertext and the key version that produced it.
	 *
	 * @param keyVersion the provider's name of the key version, or {@code null} when the provider did not name one
	 */
	record Encrypted(byte[] ciphertext, String keyVersion) {

		@Override
		public String toString() {
			return "Encrypted[keyVersion=" + keyVersion + ", length=" + ciphertext.length + "]";
		}
	}

	/** Encrypts {@code plaintext} under {@code keyName}, authenticating {@code context}. */
	byte[] encrypt(String keyName, byte[] plaintext, Map<String, String> context);

	/**
	 * {@link #encrypt} that also returns the key version the provider used. The default does not know it
	 * ({@code null}); a client whose provider reports it overrides this.
	 */
	default Encrypted encryptReportingVersion(String keyName, byte[] plaintext, Map<String, String> context) {
		return new Encrypted(encrypt(keyName, plaintext, context), null);
	}

	/** Decrypts a blob produced by {@link #encrypt} with the same key name and context. */
	byte[] decrypt(String keyName, byte[] ciphertext, Map<String, String> context);
}
