package com.qalsmartkeyboard.identity.guest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.common.ConsoleNotifier;
import com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport;

import tools.jackson.databind.node.ObjectNode;

/**
 * ADR 0008 amendment 2026-12-24 end to end: {@code POST /auth/guest} with the real Play Integrity verifier (mock off),
 * Google's token and {@code decodeIntegrityToken} endpoints on a local WireMock. A genuine verdict over the issued nonce
 * creates a VERIFIED guest; a failed check or an unavailable Google still creates the guest, BASIC (amendment
 * 2026-12-30), with the device's verdict FAILED or UNSUPPORTED.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.identity.attestation.mock.enabled=false",
		"qal.identity.attestation.play-integrity.enabled=true" })
@AutoConfigureMockMvc
@Testcontainers
class GuestPlayIntegrityIT {

	static final String NONCES = "/api/v1/auth/attestation-nonces";
	static final String GUEST = "/api/v1/auth/guest";
	static final String TOKEN_PATH = "/token";
	static final String DECODE_PATH = "/v1/" + PlayIntegrityTestSupport.PACKAGE + ":decodeIntegrityToken";
	static final String INTEGRITY_TOKEN = "integrity-token-it-do-not-log";

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	static final WireMockServer GOOGLE = new WireMockServer(options().dynamicPort().notifier(new ConsoleNotifier(false)));
	static final Path KEY_DIR;

	static {
		GOOGLE.start();
		try {
			KEY_DIR = Files.createTempDirectory("play-integrity-it");
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@DynamicPropertySource
	static void google(DynamicPropertyRegistry registry) {
		registry.add("qal.identity.attestation.play-integrity.credentials-file",
				() -> PlayIntegrityTestSupport.writeKeyFile(KEY_DIR, GOOGLE.baseUrl() + TOKEN_PATH).toString());
		registry.add("qal.identity.attestation.play-integrity.allowed-certificate-digests",
				() -> PlayIntegrityTestSupport.digestHexWithColons(PlayIntegrityTestSupport.CERTIFICATE));
		registry.add("qal.identity.attestation.play-integrity.api-base-url", GOOGLE::baseUrl);
	}

	@AfterAll
	static void stopGoogle() throws IOException {
		GOOGLE.stop();
		try (var files = Files.list(KEY_DIR)) {
			for (Path f : files.toList()) {
				Files.deleteIfExists(f);
			}
		}
		Files.deleteIfExists(KEY_DIR);
	}

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void reset() {
		GOOGLE.resetAll();
		GOOGLE.stubFor(WireMock.post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody("{\"access_token\":\"ya29.it-access-token\",\"expires_in\":3599,\"token_type\":\"Bearer\"}")));
	}

	static String newIp() {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		return "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
	}

	String nonce() throws Exception {
		return mvc.perform(post(NONCES).header("X-Client-Platform", "ANDROID").with(r -> {
			r.setRemoteAddr(newIp());
			return r;
		})).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()
				.replaceAll(".*\"nonce\":\"([^\"]+)\".*", "$1");
	}

	static void googleAnswers(String nonce, Consumer<ObjectNode> change) {
		ObjectNode root = PlayIntegrityTestSupport.validPayload(nonce, Instant.now().minusSeconds(1));
		change.accept((ObjectNode) root.get("tokenPayloadExternal"));
		GOOGLE.stubFor(WireMock.post(urlPathEqualTo(DECODE_PATH)).willReturn(aResponse().withStatus(200)
				.withHeader("Content-Type", "application/json").withBody(root.toString())));
	}

	ResultActions guest(String nonce, UUID installation) throws Exception {
		String body = "{\"installationId\":\"" + installation + "\",\"platform\":\"ANDROID\",\"attestation\":"
				+ "{\"provider\":\"PLAY_INTEGRITY\",\"token\":\"" + INTEGRITY_TOKEN + "\",\"nonce\":\"" + nonce + "\"}}";
		return mvc.perform(post(GUEST).with(r -> {
			r.setRemoteAddr(newIp());
			return r;
		}).header("X-App-Version", "2.0.3").contentType(MediaType.APPLICATION_JSON).content(body));
	}

	/** The tier and device verdict of the guest on an installation, e.g. {@code BASIC/FAILED}. */
	String guestOf(UUID installation) {
		return jdbc.queryForObject("""
				SELECT u.guest_trial_tier || '/' || d.attestation_status FROM user_devices d JOIN users u ON u.id = d.user_id
				WHERE d.installation_id = ?""", String.class, installation);
	}

	@Test
	void aGenuineVerdictCreatesTheGuestWithAnAttestedDevice() throws Exception {
		String nonce = nonce();
		googleAnswers(nonce, p -> {
		});
		UUID installation = UUID.randomUUID();
		guest(nonce, installation).andExpect(status().isOk()).andExpect(jsonPath("$.user.accountType").value("GUEST"));
		assertThat(guestOf(installation)).isEqualTo("VERIFIED/VALID");
		GOOGLE.verify(1, postRequestedFor(urlPathEqualTo(DECODE_PATH)));
	}

	@Test
	void aFailedCheckMakesABasicGuest() throws Exception {
		for (Consumer<ObjectNode> change : java.util.List.<Consumer<ObjectNode>>of(
				p -> ((ObjectNode) p.get("accountDetails")).put("appLicensingVerdict", "UNLICENSED"),
				p -> ((ObjectNode) p.get("appIntegrity")).put("appRecognitionVerdict", "UNRECOGNIZED_VERSION"),
				p -> ((ObjectNode) p.get("deviceIntegrity")).putArray("deviceRecognitionVerdict"),
				p -> ((ObjectNode) p.get("requestDetails")).put("nonce", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))) {
			String nonce = nonce();
			googleAnswers(nonce, change);
			UUID installation = UUID.randomUUID();
			guest(nonce, installation).andExpect(status().isOk()).andExpect(jsonPath("$.user.accountType").value("GUEST"));
			assertThat(guestOf(installation)).isEqualTo("BASIC/FAILED");
		}
	}

	@Test
	void anUnavailableGoogleMakesABasicGuest() throws Exception {
		for (int status : new int[] { 400, 401, 503 }) {
			String nonce = nonce();
			GOOGLE.stubFor(WireMock.post(urlPathEqualTo(DECODE_PATH)).willReturn(aResponse().withStatus(status)));
			UUID installation = UUID.randomUUID();
			guest(nonce, installation).andExpect(status().isOk()).andExpect(jsonPath("$.user.accountType").value("GUEST"));
			// Google's 400 is a rejected token; 401 and 503 mean Google could not answer
			assertThat(guestOf(installation)).isEqualTo(status == 400 ? "BASIC/FAILED" : "BASIC/UNSUPPORTED");
		}
	}
}
