package com.qalsmartkeyboard.identity.attestation;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.CERTIFICATE;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.CLIENT_EMAIL;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.KEY_ID;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.KEY_PAIR;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.OTHER_CERTIFICATE;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.PACKAGE;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.digestBase64Url;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.sha256;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.validPayload;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.ConsoleNotifier;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.qalsmartkeyboard.identity.AttestationChecker.Evidence;
import com.qalsmartkeyboard.identity.attestation.AttestationVerdict.Outcome;
import com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.MutableClock;
import com.qalsmartkeyboard.platform.google.GoogleServiceAccountTokens;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.node.ObjectNode;

/**
 * ADR 0008 amendment 2026-12-24: the real Play Integrity verifier against an in-process WireMock standing in for both
 * Google endpoints (token and {@code decodeIntegrityToken}); never calls Google.
 */
class GooglePlayIntegrityVerifierTest {

	static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
	static final String INTEGRITY_TOKEN = "eyJhbGciOiJBMjU2S1ciLCJlbmMiOiJBMjU2R0NNIn0.integrity-token-do-not-log-Pq4";
	static final String ACCESS_TOKEN = "ya29.access-token-do-not-log-Wm7";
	static final String DECODE_PATH = "/v1/" + PACKAGE + ":decodeIntegrityToken";
	static final String TOKEN_PATH = "/token";
	/** 32 bytes chosen so the base64url form has '-' and '_' (and the standard form '+', '/' and a pad). */
	static final byte[] NONCE_BYTES = nonceBytes();
	static final String NONCE = Base64.getUrlEncoder().withoutPadding().encodeToString(NONCE_BYTES);

	static WireMockServer server;
	@TempDir
	static Path dir;
	static GoogleServiceAccountTokens.Key key;

	MutableClock clock;
	SimpleMeterRegistry meters;

	static byte[] nonceBytes() {
		byte[] b = new byte[32];
		for (int i = 0; i < 30; i += 3) {
			b[i] = (byte) 0xFB;
			b[i + 1] = (byte) 0xFF;
			b[i + 2] = (byte) 0xBF;
		}
		b[30] = 1;
		b[31] = 2;
		return b;
	}

	@BeforeAll
	static void start() {
		server = new WireMockServer(options().dynamicPort().notifier(new ConsoleNotifier(false)));
		server.start();
		key = GoogleServiceAccountTokens.readKey(
				PlayIntegrityTestSupport.writeKeyFile(dir, server.baseUrl() + TOKEN_PATH).toString(),
				GooglePlayIntegrityVerifier.KEY_FILE);
	}

	@AfterAll
	static void stop() {
		server.stop();
	}

	@BeforeEach
	void reset() {
		server.resetAll();
		clock = new MutableClock(NOW);
		meters = new SimpleMeterRegistry();
		stubToken(200, "{\"access_token\":\"" + ACCESS_TOKEN + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}");
	}

	// ---------------------------------------------------------------- helpers

	GooglePlayIntegrityVerifier verifier(boolean requireLicensed, String apiBase, Duration readTimeout) {
		return new GooglePlayIntegrityVerifier(new GooglePlayIntegrityVerifier.Config(URI.create(apiBase),
				URI.create(server.baseUrl() + TOKEN_PATH), PACKAGE, List.of(sha256(CERTIFICATE)), requireLicensed,
				Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMillis(500), readTimeout), key, clock, meters);
	}

	GooglePlayIntegrityVerifier verifier() {
		return verifier(true, server.baseUrl(), Duration.ofSeconds(2));
	}

	static Evidence evidence() {
		return new Evidence("PLAY_INTEGRITY", INTEGRITY_TOKEN, null, NONCE);
	}

	static void stubToken(int status, String body) {
		server.stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(
				aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body)));
	}

	static void stubDecode(int status, String body) {
		server.stubFor(post(urlPathEqualTo(DECODE_PATH)).willReturn(
				aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body)));
	}

	void stubVerdict(Consumer<ObjectNode> change) {
		ObjectNode root = validPayload(NONCE, clock.instant().minusSeconds(2));
		change.accept((ObjectNode) root.get("tokenPayloadExternal"));
		stubDecode(200, root.toString());
	}

	static ObjectNode obj(ObjectNode parent, String name) {
		return (ObjectNode) parent.get(name);
	}

	Outcome verify() {
		return verifier().verify(evidence(), NONCE).outcome();
	}

	double count(String outcome, String reason) {
		var counter = meters.find(GooglePlayIntegrityVerifier.METER).tags("outcome", outcome, "reason", reason)
				.counter();
		return counter == null ? 0 : counter.count();
	}

	static final int DELAY_MILLIS = 3000;
	/** Long enough for a cold first request on a loaded machine, well below {@link #DELAY_MILLIS}. */
	static final Duration SHORT_READ_TIMEOUT = Duration.ofMillis(1000);

	/**
	 * WireMock journals a delayed request only once it has answered it; waiting keeps that late entry out of the next
	 * test's request counts.
	 */
	static void awaitDelayedRequests(long startNanos) throws InterruptedException {
		long left = DELAY_MILLIS + 300 - Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
		if (left > 0) {
			Thread.sleep(left);
		}
	}

	int tokenCalls() {
		return server.findAll(postRequestedFor(urlPathEqualTo(TOKEN_PATH))).size();
	}

	int decodeCalls() {
		return server.findAll(postRequestedFor(urlPathEqualTo(DECODE_PATH))).size();
	}

	// ---------------------------------------------------------------- happy path and request shape

	@Test
	void aGenuineVerdictForThisNonceIsValidForAnHour() {
		stubVerdict(p -> {
		});
		AttestationVerdict verdict = verifier().verify(evidence(), NONCE);
		assertThat(verdict.outcome()).isEqualTo(Outcome.VALID);
		assertThat(verdict.validUntil()).isEqualTo(NOW.plus(Duration.ofHours(1)));
		server.verify(1, postRequestedFor(urlPathEqualTo(DECODE_PATH))
				.withHeader("Authorization", equalTo("Bearer " + ACCESS_TOKEN))
				.withHeader("Content-Type", equalTo("application/json"))
				.withRequestBody(equalToJson("{\"integrity_token\":\"" + INTEGRITY_TOKEN + "\"}")));
		assertThat(count("valid", "none")).isEqualTo(1.0);
	}

	@Test
	void theAccessTokenComesFromAJwtBearerAssertionSignedWithTheServiceAccountKey() throws Exception {
		stubVerdict(p -> {
		});
		assertThat(verify()).isEqualTo(Outcome.VALID);
		List<LoggedRequest> requests = server.findAll(postRequestedFor(urlPathEqualTo(TOKEN_PATH)));
		assertThat(requests).hasSize(1);
		LoggedRequest request = requests.getFirst();
		assertThat(request.getHeader("Content-Type")).startsWith("application/x-www-form-urlencoded");
		Map<String, String> form = new HashMap<>();
		for (String pair : request.getBodyAsString().split("&")) {
			int eq = pair.indexOf('=');
			form.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
					URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
		}
		assertThat(form).containsOnlyKeys("grant_type", "assertion")
				.containsEntry("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
		SignedJWT jwt = SignedJWT.parse(form.get("assertion"));
		assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) KEY_PAIR.getPublic()))).isTrue();
		assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
		assertThat(jwt.getHeader().getKeyID()).isEqualTo(KEY_ID);
		assertThat(jwt.getHeader().getType()).isEqualTo(JOSEObjectType.JWT);
		JWTClaimsSet claims = jwt.getJWTClaimsSet();
		assertThat(claims.getIssuer()).isEqualTo(CLIENT_EMAIL);
		assertThat(claims.getAudience()).containsExactly(server.baseUrl() + TOKEN_PATH);
		assertThat(claims.getStringClaim("scope")).isEqualTo("https://www.googleapis.com/auth/playintegrity");
		assertThat(claims.getIssueTime().toInstant()).isEqualTo(NOW);
		assertThat(claims.getExpirationTime().toInstant()).isEqualTo(NOW.plus(Duration.ofHours(1)));
	}

	@Test
	void unknownFieldsAreIgnoredAndStrongerDeviceLabelsAreFine() {
		stubVerdict(p -> {
			obj(p, "deviceIntegrity").putArray("deviceRecognitionVerdict").add("MEETS_BASIC_INTEGRITY")
					.add("MEETS_DEVICE_INTEGRITY").add("MEETS_STRONG_INTEGRITY");
			p.putObject("testingDetails").put("isTestingResponse", false);
			obj(p, "requestDetails").put("requestHash", "ignored");
		});
		assertThat(verify()).isEqualTo(Outcome.VALID);
	}

	@Test
	void anyOfSeveralReturnedDigestsMayMatch() {
		stubVerdict(p -> obj(p, "appIntegrity").putArray("certificateSha256Digest")
				.add(digestBase64Url(OTHER_CERTIFICATE)).add(digestBase64Url(CERTIFICATE)));
		assertThat(verify()).isEqualTo(Outcome.VALID);
	}

	@Test
	void aNumericTimestampIsAccepted() {
		stubVerdict(p -> obj(p, "requestDetails").put("timestampMillis", NOW.minusSeconds(10).toEpochMilli()));
		assertThat(verify()).isEqualTo(Outcome.VALID);
	}

	@Test
	void timestampsJustInsideTheWindowAreAccepted() {
		stubVerdict(p -> obj(p, "requestDetails").put("timestampMillis",
				Long.toString(NOW.minus(Duration.ofMinutes(5)).minusSeconds(29).toEpochMilli())));
		assertThat(verify()).isEqualTo(Outcome.VALID);
		stubVerdict(p -> obj(p, "requestDetails").put("timestampMillis",
				Long.toString(NOW.plusSeconds(29).toEpochMilli())));
		assertThat(verify()).isEqualTo(Outcome.VALID);
	}

	@Test
	void withoutTheLicenceRequirementAnUnlicensedAccountPasses() {
		stubVerdict(p -> obj(p, "accountDetails").put("appLicensingVerdict", "UNLICENSED"));
		assertThat(verifier(false, server.baseUrl(), Duration.ofSeconds(2)).verify(evidence(), NONCE).outcome())
				.isEqualTo(Outcome.VALID);
		stubVerdict(p -> p.remove("accountDetails"));
		assertThat(verifier(false, server.baseUrl(), Duration.ofSeconds(2)).verify(evidence(), NONCE).outcome())
				.isEqualTo(Outcome.VALID);
	}

	// ---------------------------------------------------------------- one test per rejection rule

	static Stream<Arguments> rejections() {
		Instant stale = NOW.minus(Duration.ofMinutes(5)).minusSeconds(31);
		return Stream.of(
				Arguments.of("request package differs", "request_package",
						(Consumer<ObjectNode>) p -> obj(p, "requestDetails").put("requestPackageName", "com.example.other")),
				Arguments.of("request package missing", "request_package",
						(Consumer<ObjectNode>) p -> obj(p, "requestDetails").remove("requestPackageName")),
				Arguments.of("requestDetails missing", "request_package",
						(Consumer<ObjectNode>) p -> p.remove("requestDetails")),
				Arguments.of("nonce differs", "nonce", (Consumer<ObjectNode>) p -> obj(p, "requestDetails").put("nonce",
						Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]))),
				Arguments.of("nonce truncated", "nonce", (Consumer<ObjectNode>) p -> obj(p, "requestDetails")
						.put("nonce", NONCE.substring(0, 40))),
				Arguments.of("nonce not base64", "nonce",
						(Consumer<ObjectNode>) p -> obj(p, "requestDetails").put("nonce", "not base64 at all!")),
				Arguments.of("nonce missing", "nonce", (Consumer<ObjectNode>) p -> obj(p, "requestDetails").remove("nonce")),
				Arguments.of("timestamp older than the nonce lifetime plus skew", "timestamp_stale",
						(Consumer<ObjectNode>) p -> obj(p, "requestDetails").put("timestampMillis",
								Long.toString(stale.toEpochMilli()))),
				Arguments.of("timestamp in the future beyond the skew", "timestamp_future",
						(Consumer<ObjectNode>) p -> obj(p, "requestDetails").put("timestampMillis",
								Long.toString(NOW.plusSeconds(31).toEpochMilli()))),
				Arguments.of("timestamp missing", "timestamp_missing",
						(Consumer<ObjectNode>) p -> obj(p, "requestDetails").remove("timestampMillis")),
				Arguments.of("timestamp not a number", "timestamp_missing",
						(Consumer<ObjectNode>) p -> obj(p, "requestDetails").put("timestampMillis", "soon")),
				Arguments.of("app not recognized (sideloaded/modified)", "app_not_recognized",
						(Consumer<ObjectNode>) p -> obj(p, "appIntegrity").put("appRecognitionVerdict", "UNRECOGNIZED_VERSION")),
				Arguments.of("app unevaluated", "app_not_recognized",
						(Consumer<ObjectNode>) p -> obj(p, "appIntegrity").put("appRecognitionVerdict", "UNEVALUATED")),
				Arguments.of("appIntegrity missing", "app_not_recognized",
						(Consumer<ObjectNode>) p -> p.remove("appIntegrity")),
				Arguments.of("app package differs", "app_package",
						(Consumer<ObjectNode>) p -> obj(p, "appIntegrity").put("packageName", "com.example.other")),
				Arguments.of("app package missing", "app_package",
						(Consumer<ObjectNode>) p -> obj(p, "appIntegrity").remove("packageName")),
				Arguments.of("certificate not allowed", "certificate", (Consumer<ObjectNode>) p -> obj(p, "appIntegrity")
						.putArray("certificateSha256Digest").add(digestBase64Url(OTHER_CERTIFICATE))),
				Arguments.of("certificate list empty", "certificate",
						(Consumer<ObjectNode>) p -> obj(p, "appIntegrity").putArray("certificateSha256Digest")),
				Arguments.of("certificate missing", "certificate",
						(Consumer<ObjectNode>) p -> obj(p, "appIntegrity").remove("certificateSha256Digest")),
				Arguments.of("certificate not a list", "certificate", (Consumer<ObjectNode>) p -> obj(p, "appIntegrity")
						.put("certificateSha256Digest", digestBase64Url(CERTIFICATE))),
				Arguments.of("device only basic integrity", "device_integrity", (Consumer<ObjectNode>) p -> obj(p,
						"deviceIntegrity").putArray("deviceRecognitionVerdict").add("MEETS_BASIC_INTEGRITY")),
				Arguments.of("device verdict empty", "device_integrity",
						(Consumer<ObjectNode>) p -> obj(p, "deviceIntegrity").putArray("deviceRecognitionVerdict")),
				Arguments.of("deviceIntegrity missing", "device_integrity",
						(Consumer<ObjectNode>) p -> p.remove("deviceIntegrity")),
				Arguments.of("device verdict not a list", "device_integrity", (Consumer<ObjectNode>) p -> obj(p,
						"deviceIntegrity").put("deviceRecognitionVerdict", "MEETS_DEVICE_INTEGRITY")),
				Arguments.of("unlicensed", "unlicensed",
						(Consumer<ObjectNode>) p -> obj(p, "accountDetails").put("appLicensingVerdict", "UNLICENSED")),
				Arguments.of("licence unevaluated", "unlicensed",
						(Consumer<ObjectNode>) p -> obj(p, "accountDetails").put("appLicensingVerdict", "UNEVALUATED")),
				Arguments.of("accountDetails missing", "unlicensed",
						(Consumer<ObjectNode>) p -> p.remove("accountDetails")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rejections")
	void everyFailedCheckIsRejected(String name, String reason, Consumer<ObjectNode> change) {
		stubVerdict(change);
		assertThat(verify()).as(name).isEqualTo(Outcome.REJECTED);
		assertThat(count("rejected", reason)).as(name).isEqualTo(1.0);
	}

	@Test
	void aMissingPayloadIsRejected() {
		stubDecode(200, "{\"somethingElse\":{}}");
		assertThat(verify()).isEqualTo(Outcome.REJECTED);
		assertThat(count("rejected", "no_payload")).isEqualTo(1.0);
	}

	// ---------------------------------------------------------------- nonce encodings

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "url-unpadded", "url-padded", "std-padded", "std-unpadded" })
	void googlesEchoOfTheNonceMatchesWhateverItsPaddingOrAlphabet(String form) {
		String echoed = switch (form) {
			case "url-unpadded" -> NONCE;
			case "url-padded" -> Base64.getUrlEncoder().encodeToString(NONCE_BYTES);
			case "std-padded" -> Base64.getEncoder().encodeToString(NONCE_BYTES);
			default -> Base64.getEncoder().withoutPadding().encodeToString(NONCE_BYTES);
		};
		assertThat(NONCE).hasSize(43).contains("-").contains("_");
		assertThat(Base64.getEncoder().encodeToString(NONCE_BYTES)).contains("+").contains("/").endsWith("=");
		stubVerdict(p -> obj(p, "requestDetails").put("nonce", echoed));
		assertThat(verify()).as(form).isEqualTo(Outcome.VALID);
	}

	@Test
	void nonceComparisonIsOnDecodedBytes() {
		assertThat(GooglePlayIntegrityVerifier.sameNonce(NONCE, NONCE)).isTrue();
		assertThat(GooglePlayIntegrityVerifier.sameNonce(NONCE + "=", NONCE)).isTrue();
		assertThat(GooglePlayIntegrityVerifier.sameNonce(NONCE + "===", NONCE)).isFalse();
		assertThat(GooglePlayIntegrityVerifier.sameNonce(" " + NONCE + " ", NONCE)).isTrue();
		assertThat(GooglePlayIntegrityVerifier.sameNonce(NONCE.substring(1), NONCE)).isFalse();
		assertThat(GooglePlayIntegrityVerifier.sameNonce("", NONCE)).isFalse();
		assertThat(GooglePlayIntegrityVerifier.sameNonce(null, NONCE)).isFalse();
		assertThat(GooglePlayIntegrityVerifier.sameNonce(NONCE, null)).isFalse();
		assertThat(GooglePlayIntegrityVerifier.sameNonce("A".repeat(43), NONCE)).isFalse();
		assertThat(GooglePlayIntegrityVerifier.sameNonce(NONCE.replace('-', '.'), NONCE)).isFalse();
	}

	@Test
	void evidenceForAnotherNonceOrProviderOrWithoutTokenIsRejectedWithoutCallingGoogle() {
		stubVerdict(p -> {
		});
		GooglePlayIntegrityVerifier verifier = verifier();
		String other = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
		assertThat(verifier.verify(new Evidence("PLAY_INTEGRITY", INTEGRITY_TOKEN, null, other), NONCE).outcome())
				.isEqualTo(Outcome.REJECTED);
		assertThat(verifier.verify(new Evidence("APP_ATTEST", INTEGRITY_TOKEN, "k", NONCE), NONCE).outcome())
				.isEqualTo(Outcome.REJECTED);
		assertThat(verifier.verify(new Evidence("PLAY_INTEGRITY", " ", null, NONCE), NONCE).outcome())
				.isEqualTo(Outcome.REJECTED);
		assertThat(verifier.verify(evidence(), null).outcome()).isEqualTo(Outcome.REJECTED);
		assertThat(verifier.verify(null, NONCE).outcome()).isEqualTo(Outcome.REJECTED);
		assertThat(tokenCalls()).isZero();
		assertThat(decodeCalls()).isZero();
	}

	// ---------------------------------------------------------------- Google's answers

	@Test
	void googles400ForABadTokenIsRejected() {
		stubDecode(400, "{\"error\":{\"code\":400,\"message\":\"Integrity token cannot be decrypted\","
				+ "\"status\":\"INVALID_ARGUMENT\"}}");
		assertThat(verify()).isEqualTo(Outcome.REJECTED);
		assertThat(count("rejected", "google_400")).isEqualTo(1.0);
	}

	@ParameterizedTest
	@ValueSource(ints = { 401, 403, 404, 429, 500, 502, 503, 302 })
	void otherStatusesAreUnavailable(int status) {
		stubDecode(status, "{\"error\":{\"code\":" + status + "}}");
		assertThat(verify()).isEqualTo(Outcome.UNAVAILABLE);
		assertThat(count("unavailable", "http_" + status)).isEqualTo(1.0);
	}

	@Test
	void anUnreadableSuccessIsUnavailable() {
		stubDecode(200, "<html>proxy</html>");
		assertThat(verify()).isEqualTo(Outcome.UNAVAILABLE);
	}

	@Test
	void aTimeoutIsUnavailable() throws Exception {
		server.stubFor(post(urlPathEqualTo(DECODE_PATH)).willReturn(aResponse().withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody(validPayload(NONCE, NOW).toString()).withFixedDelay(DELAY_MILLIS)));
		long start = System.nanoTime();
		assertThat(verifier(true, server.baseUrl(), SHORT_READ_TIMEOUT).verify(evidence(), NONCE).outcome())
				.isEqualTo(Outcome.UNAVAILABLE);
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(DELAY_MILLIS - 200));
		assertThat(count("unavailable", "timeout")).isEqualTo(1.0);
		awaitDelayedRequests(start);
	}

	@Test
	void aRefusedConnectionIsUnavailable() throws Exception {
		int port;
		try (ServerSocket s = new ServerSocket(0)) {
			port = s.getLocalPort();
		}
		assertThat(verifier(true, "http://127.0.0.1:" + port, Duration.ofSeconds(1)).verify(evidence(), NONCE)
				.outcome()).isEqualTo(Outcome.UNAVAILABLE);
		assertThat(count("unavailable", "io_error")).isEqualTo(1.0);
	}

	// ---------------------------------------------------------------- access token

	@Test
	void theAccessTokenIsCachedAndRefreshedShortlyBeforeItExpires() {
		GooglePlayIntegrityVerifier verifier = verifier();
		stubVerdict(p -> {
		});
		assertThat(verifier.verify(evidence(), NONCE).outcome()).isEqualTo(Outcome.VALID);
		clock.advance(Duration.ofMinutes(50));
		stubVerdict(p -> {
		});
		assertThat(verifier.verify(evidence(), NONCE).outcome()).isEqualTo(Outcome.VALID);
		assertThat(tokenCalls()).isEqualTo(1);
		// 3599 s lifetime, refreshed 5 minutes before: at 55 min a new token is fetched
		clock.advance(Duration.ofMinutes(5));
		stubVerdict(p -> {
		});
		assertThat(verifier.verify(evidence(), NONCE).outcome()).isEqualTo(Outcome.VALID);
		assertThat(tokenCalls()).isEqualTo(2);
		assertThat(decodeCalls()).isEqualTo(3);
	}

	@Test
	void aRefusedAccessTokenIsDroppedAndTheNextCallFetchesANewOne() {
		GooglePlayIntegrityVerifier verifier = verifier();
		stubDecode(401, "{}");
		assertThat(verifier.verify(evidence(), NONCE).outcome()).isEqualTo(Outcome.UNAVAILABLE);
		stubVerdict(p -> {
		});
		assertThat(verifier.verify(evidence(), NONCE).outcome()).isEqualTo(Outcome.VALID);
		assertThat(tokenCalls()).isEqualTo(2);
	}

	@ParameterizedTest
	@ValueSource(strings = { "400:{\"error\":\"invalid_grant\",\"error_description\":\"Invalid JWT Signature.\"}",
			"401:{\"error\":\"invalid_client\"}", "500:oops", "200:{\"token_type\":\"Bearer\"}", "200:not json" })
	void aTokenEndpointFailureIsUnavailableAndGoogleIsNotAsked(String answer) {
		int colon = answer.indexOf(':');
		stubToken(Integer.parseInt(answer.substring(0, colon)), answer.substring(colon + 1));
		stubVerdict(p -> {
		});
		assertThat(verify()).isEqualTo(Outcome.UNAVAILABLE);
		assertThat(decodeCalls()).isZero();
	}

	@Test
	void anUnreachableTokenEndpointIsUnavailable() throws Exception {
		server.stubFor(
				post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200).withFixedDelay(DELAY_MILLIS)));
		stubVerdict(p -> {
		});
		long start = System.nanoTime();
		assertThat(verifier(true, server.baseUrl(), SHORT_READ_TIMEOUT).verify(evidence(), NONCE).outcome())
				.isEqualTo(Outcome.UNAVAILABLE);
		assertThat(count("unavailable", "token_timeout")).isEqualTo(1.0);
		assertThat(decodeCalls()).isZero();
		awaitDelayedRequests(start);
	}

	@Test
	void concurrentCallersShareOneTokenRefresh() throws Exception {
		server.stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody("{\"access_token\":\"" + ACCESS_TOKEN + "\",\"expires_in\":3599}").withFixedDelay(300)));
		stubVerdict(p -> {
		});
		GooglePlayIntegrityVerifier verifier = verifier();
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			List<Callable<Outcome>> calls = new ArrayList<>();
			for (int i = 0; i < 8; i++) {
				calls.add(() -> verifier.verify(evidence(), NONCE).outcome());
			}
			for (Future<Outcome> f : pool.invokeAll(calls)) {
				assertThat(f.get()).isEqualTo(Outcome.VALID);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(tokenCalls()).isEqualTo(1);
		assertThat(decodeCalls()).isEqualTo(8);
	}

	// ---------------------------------------------------------------- logging hygiene

	@Test
	void neitherTokensNorTheVerdictNorTheKeyAreEverLogged() {
		String keyBody = PlayIntegrityTestSupport.privateKeyPem().lines().skip(1).findFirst().orElseThrow();
		try (CapturedLogs logs = new CapturedLogs()) {
			stubVerdict(p -> {
			});
			assertThat(verify()).isEqualTo(Outcome.VALID);
			stubVerdict(p -> obj(p, "accountDetails").put("appLicensingVerdict", "UNLICENSED"));
			assertThat(verify()).isEqualTo(Outcome.REJECTED);
			stubDecode(403, "{}");
			assertThat(verify()).isEqualTo(Outcome.UNAVAILABLE);
			stubToken(400, "{\"error\":\"invalid_grant\",\"error_description\":\"" + ACCESS_TOKEN + "\"}");
			assertThat(verify()).isEqualTo(Outcome.UNAVAILABLE);
			assertThat(logs.size()).isPositive();
			assertThat(logs.texts()).noneMatch(t -> t.contains(INTEGRITY_TOKEN) || t.contains(ACCESS_TOKEN)
					|| t.contains(NONCE) || t.contains(keyBody) || t.contains(CLIENT_EMAIL) || t.contains("LEVEL_1"));
		}
		assertThat(verifier().toString()).doesNotContain(keyBody).doesNotContain(CLIENT_EMAIL);
		assertThat(key.toString()).doesNotContain(CLIENT_EMAIL).contains("<redacted>");
	}
}
