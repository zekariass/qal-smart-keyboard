package com.qalsmartkeyboard.platform.google;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.json.JsonMapper;

/**
 * Test fixtures for Google service-account credentials: an RSA key pair generated once per JVM (never a real key), a
 * service-account JSON key file written from it, and a clock the test moves by hand.
 */
public final class GoogleTestKeys {

	public static final String CLIENT_EMAIL = "kms-test@test-project.iam.example.invalid";
	public static final String KEY_ID = "test-kms-key-id-0001";
	public static final KeyPair KEY_PAIR = generate();

	private GoogleTestKeys() {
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

	public static String privateKeyPem() {
		return "-----BEGIN PRIVATE KEY-----\n"
				+ Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
						.encodeToString(KEY_PAIR.getPrivate().getEncoded())
				+ "\n-----END PRIVATE KEY-----\n";
	}

	/** A service-account key file like Google's, with {@code token_uri} set to {@code tokenUri}. */
	public static Path writeKeyFile(Path dir, String name, String tokenUri) {
		Map<String, Object> key = new LinkedHashMap<>();
		key.put("type", "service_account");
		key.put("project_id", "test-project");
		key.put("private_key_id", KEY_ID);
		key.put("private_key", privateKeyPem());
		key.put("client_email", CLIENT_EMAIL);
		key.put("client_id", "000000000000000000000");
		key.put("token_uri", tokenUri);
		try {
			Path file = dir.resolve(name);
			Files.writeString(file, JsonMapper.builder().build().writeValueAsString(key), StandardCharsets.UTF_8);
			return file;
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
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
