package com.qalsmartkeyboard.platform.crypto.kms;

import java.util.Arrays;
import java.util.Objects;

/**
 * A data key wrapped by a KMS: the KEK identifier ({@code user_data_keys.kms_key_id}), the opaque wrapped bytes
 * ({@code user_data_keys.wrapped_dek}) and the KEK version that wrapped them ({@code user_data_keys.kms_key_version}).
 *
 * @param keyVersion the key version as the KMS reported it on wrap (Google Cloud KMS: the
 *                   {@code .../cryptoKeyVersions/N} resource name; the local dev KMS: its key id), or {@code null}
 *                   when it is not known (a row wrapped before V44, or a KMS that does not report versions)
 */
public record WrappedKey(String kmsKeyId, byte[] ciphertext, String keyVersion) {

	/** Length of {@code user_data_keys.kms_key_version}. */
	public static final int MAX_KEY_VERSION_LENGTH = 512;

	public WrappedKey {
		Objects.requireNonNull(kmsKeyId, "kmsKeyId");
		Objects.requireNonNull(ciphertext, "ciphertext");
		if (kmsKeyId.isBlank() || kmsKeyId.length() > 255) {
			throw new IllegalArgumentException("kmsKeyId must be 1-255 characters");
		}
		if (keyVersion != null && (keyVersion.isBlank() || keyVersion.length() > MAX_KEY_VERSION_LENGTH)) {
			throw new IllegalArgumentException("keyVersion must be 1-" + MAX_KEY_VERSION_LENGTH + " characters");
		}
	}

	/** A wrapped key whose KEK version is not known. */
	public WrappedKey(String kmsKeyId, byte[] ciphertext) {
		this(kmsKeyId, ciphertext, null);
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof WrappedKey that && kmsKeyId.equals(that.kmsKeyId)
				&& Arrays.equals(ciphertext, that.ciphertext) && Objects.equals(keyVersion, that.keyVersion);
	}

	@Override
	public int hashCode() {
		return Objects.hash(kmsKeyId, Arrays.hashCode(ciphertext), keyVersion);
	}

	@Override
	public String toString() {
		return "WrappedKey[kmsKeyId=" + kmsKeyId + ", keyVersion=" + keyVersion + ", length=" + ciphertext.length + "]";
	}
}
