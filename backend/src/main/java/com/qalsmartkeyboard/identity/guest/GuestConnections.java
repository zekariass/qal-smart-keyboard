package com.qalsmartkeyboard.identity.guest;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Objects;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Counts new BASIC guests per internet connection and UTC day ({@code guest_connection_daily_counts}, V43; ADR 0008
 * amendment 2026-12-30) <b>without storing the IP address</b> (ADR 0045).
 *
 * <p>The row key is hex HMAC-SHA-256 over {@code day || 0x00 || ip} under a server key derived from the OTP secret
 * with its own label. Because the day is inside the MAC, the effective key rotates daily: one day's rows cannot be
 * linked to another day's, and rows older than yesterday are deleted on the next creation, so the table only ever
 * holds today's and yesterday's buckets. Neither the address nor the hash is logged.
 */
final class GuestConnections {

	static final String KEY_LABEL = "qal.guest.connection-count.v1";

	private final JdbcClient jdbc;
	private final SecretKeySpec key;

	/** @param secret the server secret the key is derived from (at least 32 bytes); copied */
	GuestConnections(JdbcClient jdbc, byte[] secret) {
		this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
		if (secret == null || secret.length < 32) {
			throw new IllegalArgumentException("the guest connection key needs a secret of at least 32 bytes");
		}
		this.key = new SecretKeySpec(mac(new SecretKeySpec(secret, "HmacSHA256"),
				KEY_LABEL.getBytes(StandardCharsets.US_ASCII)), "HmacSHA256");
	}

	/** The day's bucket of a client address: never the address itself. */
	String bucket(LocalDate day, String clientIp) {
		byte[] d = day.toString().getBytes(StandardCharsets.US_ASCII);
		byte[] ip = (clientIp == null ? "" : clientIp).getBytes(StandardCharsets.UTF_8);
		byte[] message = new byte[d.length + 1 + ip.length];
		System.arraycopy(d, 0, message, 0, d.length);
		System.arraycopy(ip, 0, message, d.length + 1, ip.length);
		return HexFormat.of().formatHex(mac(key, message));
	}

	/**
	 * Counts one more BASIC guest for the connection on {@code day}, atomically, in the caller's transaction (so a
	 * creation that rolls back does not count), and returns the new count. Deletes buckets older than yesterday.
	 */
	int increment(LocalDate day, String clientIp) {
		jdbc.sql("DELETE FROM guest_connection_daily_counts WHERE count_day < :cutoff")
				.param("cutoff", day.minusDays(1)).update();
		return jdbc.sql("""
				INSERT INTO guest_connection_daily_counts AS c (count_day, connection_hash, basic_guests)
				VALUES (:day, :hash, 1)
				ON CONFLICT (count_day, connection_hash) DO UPDATE SET basic_guests = c.basic_guests + 1
				RETURNING basic_guests""").param("day", day).param("hash", bucket(day, clientIp))
				.query(Integer.class).single();
	}

	private static byte[] mac(SecretKeySpec key, byte[] message) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(key);
			return mac.doFinal(message);
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("HmacSHA256 is not available", e);
		}
	}

	@Override
	public String toString() {
		return "GuestConnections[key=<redacted>]";
	}
}
