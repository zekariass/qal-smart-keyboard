package com.qalsmartkeyboard.identity.attestation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Test fixtures for the Play Integrity verifier: an RSA key pair generated once per JVM (never a real key), a
 * service-account JSON key file written from it, a test certificate digest, and verdict payloads shaped like Google's
 * {@code decodeIntegrityToken} answer.
 */
public final class PlayIntegrityTestSupport {

	public static final String PACKAGE = "com.zekeysmartkeyboard.app";
	public static final String CLIENT_EMAIL = "integrity-test@test-project.iam.example.invalid";
	public static final String KEY_ID = "test-key-id-0001";
	/** A made-up app-signing certificate; its SHA-256 is the allowed digest. */
	public static final byte[] CERTIFICATE = "test app-signing certificate".getBytes(StandardCharsets.UTF_8);
	public static final byte[] OTHER_CERTIFICATE = "another signing certificate".getBytes(StandardCharsets.UTF_8);
	public static final KeyPair KEY_PAIR = generate();

	static final JsonMapper JSON = JsonMapper.builder().build();

	private PlayIntegrityTestSupport() {
	}

	private static KeyPair generate() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	static byte[] sha256(byte[] data) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(data);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The digest as the verdict carries it: base64url without padding. */
	public static String digestBase64Url(byte[] certificate) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(certificate));
	}

	/** The digest as the Play Console shows it: upper-case hex pairs separated by colons. */
	public static String digestHexWithColons(byte[] certificate) {
		StringBuilder hex = new StringBuilder();
		for (byte b : sha256(certificate)) {
			if (!hex.isEmpty()) {
				hex.append(':');
			}
			hex.append(String.format("%02X", b));
		}
		return hex.toString();
	}

	public static String privateKeyPem() {
		return "-----BEGIN PRIVATE KEY-----\n"
				+ Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
						.encodeToString(KEY_PAIR.getPrivate().getEncoded())
				+ "\n-----END PRIVATE KEY-----\n";
	}

	/** A service-account key file like Google's, with {@code token_uri} set to {@code tokenUri}. */
	public static Path writeKeyFile(Path dir, String tokenUri) {
		return writeKeyFile(dir, "service-account.json", tokenUri);
	}

	public static Path writeKeyFile(Path dir, String name, String tokenUri) {
		Map<String, Object> key = new LinkedHashMap<>();
		key.put("type", "service_account");
		key.put("project_id", "test-project");
		key.put("private_key_id", KEY_ID);
		key.put("private_key", privateKeyPem());
		key.put("client_email", CLIENT_EMAIL);
		key.put("client_id", "000000000000000000000");
		key.put("token_uri", tokenUri);
		return write(dir, name, JSON.writeValueAsString(key));
	}

	public static Path write(Path dir, String name, String content) {
		try {
			Path file = dir.resolve(name);
			Files.writeString(file, content, StandardCharsets.UTF_8);
			return file;
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** A verdict that passes every check for {@code nonce}, requested at {@code requestedAt}; with unknown extras. */
	public static ObjectNode validPayload(String nonce, Instant requestedAt) {
		ObjectNode root = JSON.createObjectNode();
		ObjectNode payload = root.putObject("tokenPayloadExternal");
		ObjectNode request = payload.putObject("requestDetails");
		request.put("requestPackageName", PACKAGE);
		request.put("nonce", nonce);
		request.put("timestampMillis", Long.toString(requestedAt.toEpochMilli()));
		ObjectNode app = payload.putObject("appIntegrity");
		app.put("appRecognitionVerdict", "PLAY_RECOGNIZED");
		app.put("packageName", PACKAGE);
		app.putArray("certificateSha256Digest").add(digestBase64Url(CERTIFICATE));
		app.put("versionCode", "42");
		ObjectNode device = payload.putObject("deviceIntegrity");
		device.putArray("deviceRecognitionVerdict").add("MEETS_BASIC_INTEGRITY").add("MEETS_DEVICE_INTEGRITY");
		device.putObject("recentDeviceActivity").put("deviceActivityLevel", "LEVEL_1");
		payload.putObject("accountDetails").put("appLicensingVerdict", "LICENSED");
		payload.putObject("environmentDetails").putObject("appAccessRiskVerdict").putArray("appsDetected")
				.add("KNOWN_INSTALLED");
		payload.put("someFutureField", true);
		return root;
	}

	public static List<String> allowedDigests() {
		return List.of(digestBase64Url(CERTIFICATE));
	}

	/** A clock the test moves by hand. */
	public static final class MutableClock extends Clock {

		private volatile Instant now;

		public MutableClock(Instant now) {
			this.now = now;
		}

		public void advance(Duration d) {
			now = now.plus(d);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
