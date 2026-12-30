package com.qalsmartkeyboard.identity.guest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.LocalDate;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The per-connection bucket: a keyed daily hash, never the address (ADR 0008 amendment 2026-12-30, ADR 0045). */
class GuestConnectionsTest {

	static byte[] secret(int fill) {
		byte[] s = new byte[32];
		Arrays.fill(s, (byte) fill);
		return s;
	}

	final GuestConnections connections = new GuestConnections(mock(JdbcClient.class), secret(7));
	final LocalDate day = LocalDate.of(2026, 12, 30);

	@Test
	void theBucketIsAKeyedHashThatRotatesDaily() {
		String ip = "196.188.10.20";
		String bucket = connections.bucket(day, ip);
		assertThat(bucket).matches("[0-9a-f]{64}").doesNotContain(ip);
		assertThat(connections.bucket(day, ip)).isEqualTo(bucket);
		assertThat(connections.bucket(day.plusDays(1), ip)).as("another day, another key").isNotEqualTo(bucket);
		assertThat(connections.bucket(day, "196.188.10.21")).isNotEqualTo(bucket);
		assertThat(new GuestConnections(mock(JdbcClient.class), secret(8)).bucket(day, ip))
				.as("another server key").isNotEqualTo(bucket);
		assertThat(connections.toString()).doesNotContain(bucket);
	}

	@Test
	void aShortSecretIsRefused() {
		assertThatThrownBy(() -> new GuestConnections(mock(JdbcClient.class), new byte[16]))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
