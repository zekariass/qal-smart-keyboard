package com.qalsmartkeyboard.platform.crypto.internal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.crypto.AEADBadTagException;

import com.qalsmartkeyboard.platform.crypto.kms.Aes256Gcm;
import com.qalsmartkeyboard.platform.crypto.kms.CloudKmsClient;
import com.qalsmartkeyboard.platform.crypto.kms.KmsContext;

/**
 * A stand-in for Google Cloud KMS with key versions, behind the real {@code CloudKeyManagementService}. Like Cloud
 * KMS it encrypts with the primary version, names that version in the answer, and finds the version from the
 * ciphertext on decrypt; a disabled version no longer decrypts. Ciphertext: {@code version(1) || nonce || AES-GCM}, AAD
 * = key name || canonical context. Test hooks: {@link #onDecrypt}, {@link #failDecrypt}, {@link #sealWrongPlaintext},
 * {@link #reportVersions}.
 */
final class VersionedFakeCloudKms implements CloudKmsClient {

	private static final SecureRandom RANDOM = new SecureRandom();

	private final Map<Integer, byte[]> keks = new ConcurrentHashMap<>();
	private final Set<Integer> disabled = ConcurrentHashMap.newKeySet();
	private volatile int primary;

	final AtomicInteger encrypts = new AtomicInteger();
	final AtomicInteger decrypts = new AtomicInteger();
	/** Runs before every decrypt, with its context (simulates a concurrent writer). */
	volatile Consumer<Map<String, String>> onDecrypt = context -> {
	};
	/** Decrypts whose context matches fail like a KMS error. */
	volatile Predicate<Map<String, String>> failDecrypt = context -> false;
	/** Data-key wraps seal a different key than they were given (a broken KMS answer). */
	volatile boolean sealWrongPlaintext;
	/** Whether the answer names the key version (Cloud KMS always does). */
	volatile boolean reportVersions = true;

	VersionedFakeCloudKms() {
		primary = addVersion();
	}

	/** Adds a key version (not primary yet) and returns its number. */
	synchronized int addVersion() {
		int version = keks.size() + 1;
		byte[] kek = new byte[Aes256Gcm.KEY_BYTES];
		RANDOM.nextBytes(kek);
		keks.put(version, kek);
		return version;
	}

	/** Makes {@code version} the primary (Cloud KMS rotation). */
	void setPrimary(int version) {
		primary = version;
	}

	/** Disables {@code version}: decrypting under it fails from now on. */
	void disable(int version) {
		disabled.add(version);
	}

	static String versionName(String keyName, int version) {
		return keyName + "/cryptoKeyVersions/" + version;
	}

	@Override
	public byte[] encrypt(String keyName, byte[] plaintext, Map<String, String> context) {
		return encryptReportingVersion(keyName, plaintext, context).ciphertext();
	}

	@Override
	public Encrypted encryptReportingVersion(String keyName, byte[] plaintext, Map<String, String> context) {
		encrypts.incrementAndGet();
		int version = primary;
		byte[] input = plaintext.clone();
		if (sealWrongPlaintext && "qal.user-data-key".equals(context.get("purpose"))) {
			input[0] ^= 1;
		}
		byte[] nonce = new byte[Aes256Gcm.NONCE_BYTES];
		RANDOM.nextBytes(nonce);
		byte[] sealed = Aes256Gcm.seal(keks.get(version), nonce, aad(keyName, context), input);
		Arrays.fill(input, (byte) 0);
		byte[] out = new byte[1 + nonce.length + sealed.length];
		out[0] = (byte) version;
		System.arraycopy(nonce, 0, out, 1, nonce.length);
		System.arraycopy(sealed, 0, out, 1 + nonce.length, sealed.length);
		return new Encrypted(out, reportVersions ? versionName(keyName, version) : null);
	}

	@Override
	public byte[] decrypt(String keyName, byte[] ciphertext, Map<String, String> context) {
		decrypts.incrementAndGet();
		onDecrypt.accept(context);
		if (failDecrypt.test(context)) {
			throw new IllegalStateException("fake KMS: decrypt refused");
		}
		int version = ciphertext[0];
		if (disabled.contains(version)) {
			throw new IllegalStateException("fake KMS: key version " + version + " is disabled");
		}
		byte[] kek = keks.get(version);
		if (kek == null) {
			throw new IllegalStateException("fake KMS: unknown key version");
		}
		byte[] nonce = Arrays.copyOfRange(ciphertext, 1, 1 + Aes256Gcm.NONCE_BYTES);
		try {
			return Aes256Gcm.open(kek, nonce, aad(keyName, context), ciphertext, 1 + Aes256Gcm.NONCE_BYTES,
					ciphertext.length - 1 - Aes256Gcm.NONCE_BYTES);
		}
		catch (AEADBadTagException e) {
			throw new IllegalStateException("fake KMS: authentication failed");
		}
	}

	private static byte[] aad(String keyName, Map<String, String> context) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.writeBytes(keyName.getBytes(StandardCharsets.UTF_8));
		out.writeBytes(KmsContext.canonicalBytes(context));
		return out.toByteArray();
	}
}
