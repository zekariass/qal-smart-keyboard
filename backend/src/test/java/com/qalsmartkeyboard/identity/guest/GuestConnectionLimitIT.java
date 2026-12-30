package com.qalsmartkeyboard.identity.guest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.qalsmartkeyboard.identity.attestation.MockAttestationTokens;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

/**
 * ADR 0008 amendment 2026-12-30: the per-connection limit on new BASIC guests. Over the limit a guest is still created,
 * marked {@code guest_trial_connection_limited} (no free credits on its first day); VERIFIED guests are exempt and do
 * not count. The connection is the trusted edge's {@code CF-Connecting-IP}, else the peer, and it is never stored or
 * logged: only a keyed daily hash is.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false",
		"qal.identity.attestation.limits.guest-per-ip.capacity=1000",
		"qal.identity.attestation.limits.guest-per-ip.period=1h", "qal.geo.trusted-proxies=10.250.0.0/16" })
@AutoConfigureMockMvc
@Testcontainers
class GuestConnectionLimitIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void limitOfThree() {
		jdbc.update("UPDATE guest_trial_settings SET basic_guests_per_connection = 3 WHERE id = 1");
	}

	static String newIp() {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		return "172." + r.nextInt(16, 32) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
	}

	String nonce() throws Exception {
		return JsonPath.read(mvc.perform(post("/api/v1/auth/attestation-nonces")).andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString(), "$.nonce");
	}

	/** Creates a guest from {@code peer} (with an optional edge header) and returns "TIER/limited?". */
	String guest(String peer, String cfConnectingIp, boolean attested) throws Exception {
		String attestation = "";
		if (attested) {
			String nonce = nonce();
			attestation = ",\"attestation\":{\"provider\":\"PLAY_INTEGRITY\",\"token\":\""
					+ MockAttestationTokens.playIntegrity(nonce) + "\",\"nonce\":\"" + nonce + "\"}";
		}
		var request = post("/api/v1/auth/guest").with(r -> {
			r.setRemoteAddr(peer);
			return r;
		}).contentType(MediaType.APPLICATION_JSON)
				.content("{\"installationId\":\"" + UUID.randomUUID() + "\",\"platform\":\"ANDROID\"" + attestation + "}");
		if (cfConnectingIp != null) {
			request.header("CF-Connecting-IP", cfConnectingIp);
		}
		String body = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return jdbc.queryForObject("""
				SELECT guest_trial_tier || '/' || CASE WHEN guest_trial_connection_limited THEN 'limited' ELSE 'ok' END
				FROM users WHERE id = ?::uuid""", String.class, (String) JsonPath.read(body, "$.user.id"));
	}

	@Test
	void overTheLimitBasicGuestsAreStillCreatedButMarkedAndVerifiedGuestsAreExempt() throws Exception {
		String ip = newIp();
		assertThat(guest(ip, null, false)).isEqualTo("BASIC/ok");
		assertThat(guest(ip, null, true)).isEqualTo("VERIFIED/ok"); // does not count
		assertThat(guest(ip, null, false)).isEqualTo("BASIC/ok");
		assertThat(guest(ip, null, false)).isEqualTo("BASIC/ok");
		assertThat(guest(ip, null, false)).isEqualTo("BASIC/limited");
		assertThat(guest(ip, null, false)).isEqualTo("BASIC/limited");
		assertThat(guest(ip, null, true)).as("VERIFIED is never limited").isEqualTo("VERIFIED/ok");
		assertThat(guest(newIp(), null, false)).as("another connection").isEqualTo("BASIC/ok");

		// the owner raises the limit: the next guest of that connection gets free credits again
		jdbc.update("UPDATE guest_trial_settings SET basic_guests_per_connection = 10 WHERE id = 1");
		assertThat(guest(ip, null, false)).isEqualTo("BASIC/ok");
	}

	@Test
	void theConnectionIsNeverStoredOrLoggedOnlyAKeyedDailyHash() throws Exception {
		String ip = newIp();
		try (CapturedLogs logs = new CapturedLogs()) {
			for (int i = 0; i < 4; i++) {
				guest(ip, null, false);
			}
			assertThat(logs.texts()).noneMatch(t -> t.contains(ip));
		}
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		assertThat(jdbc.queryForList("SELECT connection_hash FROM guest_connection_daily_counts", String.class))
				.allSatisfy(h -> assertThat(h).matches("[0-9a-f]{64}").doesNotContain(ip));
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM guest_connection_daily_counts WHERE count_day = ? AND basic_guests = 4""",
				Integer.class, Date.valueOf(today))).isGreaterThanOrEqualTo(1);
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM information_schema.columns
				WHERE table_name IN ('guest_connection_daily_counts', 'guest_trial_settings', 'guest_trial_pool_days')
				  AND data_type = 'inet'""", Integer.class)).isZero();
	}

	@Test
	void behindTheTrustedEdgeTheClientIsCfConnectingIpAndFromAnywhereElseThePeer() throws Exception {
		String client = newIp();
		// one client behind two edge servers counts as one connection
		for (int i = 0; i < 3; i++) {
			assertThat(guest("10.250.0." + (i + 1), client, false)).isEqualTo("BASIC/ok");
		}
		assertThat(guest("10.250.0.9", client, false)).isEqualTo("BASIC/limited");
		// another client behind the same edge server is another connection
		assertThat(guest("10.250.0.1", newIp(), false)).isEqualTo("BASIC/ok");
		// an untrusted peer cannot pick its connection with the header: it is counted by its own address
		String peer = newIp();
		for (int i = 0; i < 3; i++) {
			assertThat(guest(peer, newIp(), false)).isEqualTo("BASIC/ok");
		}
		assertThat(guest(peer, newIp(), false)).isEqualTo("BASIC/limited");
	}

	@Test
	void bucketsOlderThanYesterdayAreDeletedOnTheNextCreation() throws Exception {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		jdbc.update("INSERT INTO guest_connection_daily_counts VALUES (?, ?, 7)", Date.valueOf(today.minusDays(5)),
				"a".repeat(64));
		jdbc.update("INSERT INTO guest_connection_daily_counts VALUES (?, ?, 7) ON CONFLICT DO NOTHING",
				Date.valueOf(today.minusDays(1)), "b".repeat(64));
		guest(newIp(), null, false);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM guest_connection_daily_counts WHERE count_day < ?",
				Integer.class, Date.valueOf(today.minusDays(1)))).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM guest_connection_daily_counts WHERE count_day = ?",
				Integer.class, Date.valueOf(today.minusDays(1)))).isEqualTo(1);
	}
}
