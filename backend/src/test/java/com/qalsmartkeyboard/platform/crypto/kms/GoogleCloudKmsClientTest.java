package com.qalsmartkeyboard.platform.crypto.kms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.ConsoleNotifier;
import com.github.tomakehurst.wiremock.extension.ResponseDefinitionTransformerV2;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.nimbusds.jwt.SignedJWT;
import com.qalsmartkeyboard.platform.crypto.KeyManagementException;
import com.qalsmartkeyboard.platform.crypto.kms.GoogleCloudKmsClient.CloudKmsCallException;
import com.qalsmartkeyboard.platform.google.GoogleAccessTokens;
import com.qalsmartkeyboard.platform.google.GoogleMetadataServerTokens;
import com.qalsmartkeyboard.platform.google.GoogleServiceAccountTokens;
import com.qalsmartkeyboard.platform.google.GoogleTestKeys;
import com.qalsmartkeyboard.platform.google.GoogleTestKeys.MutableClock;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * ADR 0005 amendment 2026-12-30: the Google Cloud KMS client against an in-process WireMock standing in for the OAuth
 * token endpoint, the metadata server and Cloud KMS (a fake that really encrypts with AES-GCM, binding the AAD); never
 * calls Google.
 */
class GoogleCloudKmsClientTest {

	static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
	static final String KEY = "projects/test-project/locations/europe-west1/keyRings/zekey/cryptoKeys/user-dek";
	static final String ACCESS_TOKEN = "ya29.kms-access-token-do-not-log-Zq3";
	static final String TOKEN_PATH = "/token";
	static final String ENCRYPT_PATH = "/v1/" + KEY + ":encrypt";
	static final String DECRYPT_PATH = "/v1/" + KEY + ":decrypt";
	static final Map<String, String> CONTEXT = Map.of("purpose", "user-dek", "userId",
			"5f0c3a52-8d0e-4e55-9b0c-1d2e3f405162", "keyVersion", "1");
	static final GoogleServiceAccountTokens.KeyFileSetting SETTING = new GoogleServiceAccountTokens.KeyFileSetting(
			"Cloud KMS", "qal.crypto.cloud-kms.credentials-file", "ZEKEY_CLOUD_KMS_CREDENTIALS_FILE");
	static final JsonMapper JSON = JsonMapper.builder().build();

	/** What the fake KMS spoils in its next answers. */
	enum Tamper {
		NONE, CIPHERTEXT_CRC, PLAINTEXT_CRC, UNVERIFIED_PLAINTEXT, UNVERIFIED_AAD, WRONG_KEY_NAME, NO_CIPHERTEXT
	}

	static volatile Tamper tamper = Tamper.NONE;
	static WireMockServer server;
	@TempDir
	static Path dir;
	static GoogleServiceAccountTokens.Key key;

	MutableClock clock;
	byte[] dek;

	/** Cloud KMS stand-in: AES-256-GCM under a per-JVM key, AAD bound, CRC32C checked and returned like Google. */
	static final class FakeKms implements ResponseDefinitionTransformerV2 {

		private final SecretKeySpec kek;
		private final SecureRandom random = new SecureRandom();

		FakeKms() {
			byte[] k = new byte[32];
			random.nextBytes(k);
			kek = new SecretKeySpec(k, "AES");
		}

		@Override
		public String getName() {
			return "fake-kms";
		}

		@Override
		public boolean applyGlobally() {
			return false;
		}

		@Override
		public ResponseDefinition transform(ServeEvent event) {
			String path = event.getRequest().getUrl();
			JsonNode req = JSON.readTree(event.getRequest().getBodyAsString());
			byte[] aad = Base64.getDecoder().decode(req.path("additionalAuthenticatedData").asString());
			if (Long.parseLong(req.path("additionalAuthenticatedDataCrc32c").asString()) != crc(aad)) {
				return error(400, "INVALID_ARGUMENT");
			}
			try {
				ObjectNode answer = JSON.createObjectNode();
				if (path.endsWith(":encrypt")) {
					byte[] plaintext = Base64.getDecoder().decode(req.path("plaintext").asString());
					if (Long.parseLong(req.path("plaintextCrc32c").asString()) != crc(plaintext)) {
						return error(400, "INVALID_ARGUMENT");
					}
					byte[] nonce = new byte[12];
					random.nextBytes(nonce);
					Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
					c.init(Cipher.ENCRYPT_MODE, kek, new GCMParameterSpec(128, nonce));
					c.updateAAD(aad);
					byte[] ct = c.doFinal(plaintext);
					byte[] blob = new byte[12 + ct.length];
					System.arraycopy(nonce, 0, blob, 0, 12);
					System.arraycopy(ct, 0, blob, 12, ct.length);
					answer.put("name", tamper == Tamper.WRONG_KEY_NAME
							? "projects/test-project/locations/europe-west1/keyRings/zekey/cryptoKeys/other/cryptoKeyVersions/1"
							: KEY + "/cryptoKeyVersions/3");
					if (tamper != Tamper.NO_CIPHERTEXT) {
						answer.put("ciphertext", Base64.getEncoder().encodeToString(blob));
					}
					answer.put("ciphertextCrc32c", Long.toString(crc(blob) + (tamper == Tamper.CIPHERTEXT_CRC ? 1 : 0)));
					answer.put("verifiedPlaintextCrc32c", tamper != Tamper.UNVERIFIED_PLAINTEXT);
					answer.put("verifiedAdditionalAuthenticatedDataCrc32c", tamper != Tamper.UNVERIFIED_AAD);
					answer.put("protectionLevel", "SOFTWARE");
				}
				else {
					byte[] blob = Base64.getDecoder().decode(req.path("ciphertext").asString());
					if (Long.parseLong(req.path("ciphertextCrc32c").asString()) != crc(blob)) {
						return error(400, "INVALID_ARGUMENT");
					}
					Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
					c.init(Cipher.DECRYPT_MODE, kek, new GCMParameterSpec(128, blob, 0, 12));
					c.updateAAD(aad);
					byte[] plaintext;
					try {
						plaintext = c.doFinal(blob, 12, blob.length - 12);
					}
					catch (GeneralSecurityException e) {
						return error(400, "INVALID_ARGUMENT");
					}
					answer.put("plaintext", Base64.getEncoder().encodeToString(plaintext));
					answer.put("plaintextCrc32c", Long.toString(crc(plaintext) + (tamper == Tamper.PLAINTEXT_CRC ? 1 : 0)));
					answer.put("usedPrimary", true);
					answer.put("protectionLevel", "SOFTWARE");
				}
				return aResponse().withStatus(200).withHeader("Content-Type", "application/json")
						.withBody(answer.toString()).build();
			}
			catch (GeneralSecurityException e) {
				throw new IllegalStateException(e);
			}
		}

		private static ResponseDefinition error(int status, String googleStatus) {
			return aResponse().withStatus(status).withHeader("Content-Type", "application/json")
					.withBody("{\"error\":{\"code\":" + status + ",\"message\":\"Decryption failed: secret detail\","
							+ "\"status\":\"" + googleStatus + "\"}}")
					.build();
		}
	}

	static long crc(byte[] data) {
		return GoogleCloudKmsClient.crc32c(data);
	}

	@BeforeAll
	static void start() {
		server = new WireMockServer(options().dynamicPort().notifier(new ConsoleNotifier(false))
				.extensions(new FakeKms()));
		server.start();
		key = GoogleServiceAccountTokens.readKey(
				GoogleTestKeys.writeKeyFile(dir, "kms-sa.json", server.baseUrl() + TOKEN_PATH).toString(), SETTING);
	}

	@AfterAll
	static void stop() {
		server.stop();
	}

	@BeforeEach
	void reset() {
		server.resetAll();
		tamper = Tamper.NONE;
		clock = new MutableClock(NOW);
		dek = new byte[32];
		new SecureRandom().nextBytes(dek);
		stubToken(200, "{\"access_token\":\"" + ACCESS_TOKEN + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}");
		stubKms();
	}

	// ---------------------------------------------------------------- helpers

	static void stubToken(int status, String body) {
		server.stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(
				aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body)));
	}

	static void stubKms() {
		server.stubFor(post(urlPathMatching("/v1/.*:(encrypt|decrypt)"))
				.willReturn(aResponse().withTransformers("fake-kms")));
	}

	static void stubKms(String path, int status, String body) {
		server.stubFor(post(urlPathEqualTo(path)).willReturn(
				aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body)));
	}

	GoogleCloudKmsClient client(Duration readTimeout) {
		RestClient rest = GoogleCloudKmsClient.restClient(Duration.ofMillis(500), readTimeout);
		GoogleAccessTokens tokens = new GoogleServiceAccountTokens(key, URI.create(server.baseUrl() + TOKEN_PATH),
				GoogleCloudKmsClient.SCOPE, SETTING, rest, clock);
		return new GoogleCloudKmsClient(URI.create(server.baseUrl() + "/"), tokens, rest);
	}

	GoogleCloudKmsClient client() {
		return client(Duration.ofSeconds(2));
	}

	GoogleCloudKmsClient metadataClient() {
		RestClient rest = GoogleCloudKmsClient.restClient(Duration.ofMillis(500), Duration.ofSeconds(2));
		GoogleAccessTokens tokens = new GoogleMetadataServerTokens(URI.create(server.baseUrl()), "Cloud KMS",
				"check the service account", rest, clock);
		return new GoogleCloudKmsClient(URI.create(server.baseUrl()), tokens, rest);
	}

	int tokenCalls() {
		return server.findAll(postRequestedFor(urlPathEqualTo(TOKEN_PATH))).size();
	}

	int kmsCalls(String path) {
		return server.findAll(postRequestedFor(urlPathEqualTo(path))).size();
	}

	static String reason(Runnable call) {
		try {
			call.run();
		}
		catch (CloudKmsCallException e) {
			return e.reason();
		}
		throw new AssertionError("no CloudKmsCallException");
	}

	// ---------------------------------------------------------------- round trip and request shape

	@Test
	void encryptThenDecryptReturnsThePlaintext() {
		GoogleCloudKmsClient kms = client();
		byte[] ciphertext = kms.encrypt(KEY, dek, CONTEXT);
		assertThat(ciphertext).isNotEqualTo(dek).hasSizeGreaterThan(dek.length);
		assertThat(kms.decrypt(KEY, ciphertext, CONTEXT)).isEqualTo(dek);
		server.verify(1, postRequestedFor(urlPathEqualTo(ENCRYPT_PATH))
				.withHeader("Authorization", equalTo("Bearer " + ACCESS_TOKEN))
				.withHeader("Content-Type", equalTo("application/json")));
		server.verify(1, postRequestedFor(urlPathEqualTo(DECRYPT_PATH))
				.withHeader("Authorization", equalTo("Bearer " + ACCESS_TOKEN)));
	}

	@Test
	void theCloudKeyManagementServiceWrapsAndUnwrapsThroughIt() {
		CloudKeyManagementService service = new CloudKeyManagementService(client(), KEY);
		WrappedKey wrapped = service.wrap(dek, CONTEXT);
		assertThat(wrapped.kmsKeyId()).isEqualTo(KEY);
		// the version Google names in the encrypt answer is recorded with the row (kms_key_version, re-wrap job)
		assertThat(wrapped.keyVersion()).isEqualTo(KEY + "/cryptoKeyVersions/3");
		assertThat(service.unwrap(wrapped, CONTEXT)).isEqualTo(dek);
		Map<String, String> otherUser = new HashMap<>(CONTEXT);
		otherUser.put("userId", "00000000-0000-4000-8000-000000000000");
		assertThatThrownBy(() -> service.unwrap(wrapped, otherUser)).isInstanceOf(KeyManagementException.class)
				.hasMessage("Cloud KMS decrypt failed (CloudKmsCallException)");
	}

	@Test
	void theContextIsSentAsCanonicalAadWithChecksums() {
		GoogleCloudKmsClient kms = client();
		byte[] ciphertext = kms.encrypt(KEY, dek, CONTEXT);
		kms.decrypt(KEY, ciphertext, CONTEXT);
		byte[] aad = KmsContext.canonicalBytes(CONTEXT);
		String aadB64 = Base64.getEncoder().encodeToString(aad);

		JsonNode enc = JSON.readTree(server.findAll(postRequestedFor(urlPathEqualTo(ENCRYPT_PATH))).getFirst()
				.getBodyAsString());
		assertThat(enc.path("plaintext").asString()).isEqualTo(Base64.getEncoder().encodeToString(dek));
		assertThat(enc.path("plaintextCrc32c").asString()).isEqualTo(Long.toString(crc(dek)));
		assertThat(enc.path("additionalAuthenticatedData").asString()).isEqualTo(aadB64);
		assertThat(enc.path("additionalAuthenticatedDataCrc32c").asString()).isEqualTo(Long.toString(crc(aad)));

		JsonNode dec = JSON.readTree(server.findAll(postRequestedFor(urlPathEqualTo(DECRYPT_PATH))).getFirst()
				.getBodyAsString());
		assertThat(dec.path("ciphertext").asString()).isEqualTo(Base64.getEncoder().encodeToString(ciphertext));
		assertThat(dec.path("ciphertextCrc32c").asString()).isEqualTo(Long.toString(crc(ciphertext)));
		assertThat(dec.path("additionalAuthenticatedData").asString()).isEqualTo(aadB64);
		assertThat(dec.path("additionalAuthenticatedDataCrc32c").asString()).isEqualTo(Long.toString(crc(aad)));
	}

	@Test
	void anotherContextDoesNotDecrypt() {
		GoogleCloudKmsClient kms = client();
		byte[] ciphertext = kms.encrypt(KEY, dek, CONTEXT);
		Map<String, String> moved = new HashMap<>(CONTEXT);
		moved.put("keyVersion", "2");
		assertThat(reason(() -> kms.decrypt(KEY, ciphertext, moved))).isEqualTo("http_400");
	}

	@Test
	void theServiceAccountTokenHasTheCloudKmsScope() throws Exception {
		client().encrypt(KEY, dek, CONTEXT);
		LoggedRequest request = server.findAll(postRequestedFor(urlPathEqualTo(TOKEN_PATH))).getFirst();
		String assertion = null;
		for (String pair : request.getBodyAsString().split("&")) {
			if (pair.startsWith("assertion=")) {
				assertion = URLDecoder.decode(pair.substring("assertion=".length()), StandardCharsets.UTF_8);
			}
		}
		SignedJWT jwt = SignedJWT.parse(assertion);
		assertThat(jwt.getJWTClaimsSet().getStringClaim("scope")).isEqualTo("https://www.googleapis.com/auth/cloudkms");
		assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo(GoogleTestKeys.CLIENT_EMAIL);
	}

	// ---------------------------------------------------------------- failures

	@ParameterizedTest
	@ValueSource(ints = { 400, 403, 404, 429, 500, 503 })
	void anErrorStatusIsAnExceptionWithoutGooglesText(int status) {
		stubKms(ENCRYPT_PATH, status, "{\"error\":{\"code\":" + status + ",\"message\":\"Permission denied on "
				+ "secret-resource-detail\",\"status\":\"PERMISSION_DENIED\"}}");
		try (CapturedLogs logs = new CapturedLogs()) {
			assertThatThrownBy(() -> client().encrypt(KEY, dek, CONTEXT)).isInstanceOf(CloudKmsCallException.class)
					.hasMessage("http_" + status);
			assertThat(logs.texts()).anyMatch(t -> t.contains("HTTP " + status) && t.contains("PERMISSION_DENIED"));
			assertThat(logs.texts()).noneMatch(t -> t.contains("secret-resource-detail"));
		}
		assertThat(kmsCalls(ENCRYPT_PATH)).isEqualTo(1);
	}

	@Test
	void a401DropsTheTokenAndIsTriedOnceMore() {
		server.stubFor(post(urlPathEqualTo(ENCRYPT_PATH)).inScenario("expired").whenScenarioStateIs(STARTED)
				.willReturn(aResponse().withStatus(401).withBody("{}")).willSetStateTo("fresh"));
		server.stubFor(post(urlPathEqualTo(ENCRYPT_PATH)).inScenario("expired").whenScenarioStateIs("fresh")
				.willReturn(aResponse().withTransformers("fake-kms")));
		GoogleCloudKmsClient kms = client();
		assertThat(kms.decrypt(KEY, kms.encrypt(KEY, dek, CONTEXT), CONTEXT)).isEqualTo(dek);
		assertThat(kmsCalls(ENCRYPT_PATH)).isEqualTo(2);
		assertThat(tokenCalls()).isEqualTo(2);
	}

	@Test
	void aPersistent401FailsAfterOneRetry() {
		stubKms(ENCRYPT_PATH, 401, "{}");
		assertThat(reason(() -> client().encrypt(KEY, dek, CONTEXT))).isEqualTo("http_401");
		assertThat(kmsCalls(ENCRYPT_PATH)).isEqualTo(2);
	}

	@ParameterizedTest
	@ValueSource(strings = { "not json", "[]", "{}", "{\"plaintext\":\"***\",\"plaintextCrc32c\":\"1\"}",
			"{\"plaintext\":\"\"}" })
	void aMalformedDecryptAnswerIsAnException(String body) {
		stubKms(DECRYPT_PATH, 200, body);
		assertThat(reason(() -> client().decrypt(KEY, new byte[] { 1, 2, 3 }, CONTEXT)))
				.isIn("malformed_answer", "crc_mismatch");
	}

	@Test
	void aMalformedEncryptAnswerIsAnException() {
		stubKms(ENCRYPT_PATH, 200, "not json");
		assertThat(reason(() -> client().encrypt(KEY, dek, CONTEXT))).isEqualTo("malformed_answer");
		stubKms(ENCRYPT_PATH, 200, "{}");
		assertThat(reason(() -> client().encrypt(KEY, dek, CONTEXT))).isEqualTo("wrong_key");
		stubKms();
		tamper = Tamper.NO_CIPHERTEXT;
		assertThat(reason(() -> client().encrypt(KEY, dek, CONTEXT))).isEqualTo("malformed_answer");
	}

	@Test
	void checksumProblemsAreExceptions() {
		GoogleCloudKmsClient kms = client();
		byte[] ciphertext = kms.encrypt(KEY, dek, CONTEXT);
		tamper = Tamper.CIPHERTEXT_CRC;
		assertThat(reason(() -> kms.encrypt(KEY, dek, CONTEXT))).isEqualTo("crc_mismatch");
		tamper = Tamper.UNVERIFIED_PLAINTEXT;
		assertThat(reason(() -> kms.encrypt(KEY, dek, CONTEXT))).isEqualTo("crc_unverified");
		tamper = Tamper.UNVERIFIED_AAD;
		assertThat(reason(() -> kms.encrypt(KEY, dek, CONTEXT))).isEqualTo("crc_unverified");
		tamper = Tamper.PLAINTEXT_CRC;
		assertThat(reason(() -> kms.decrypt(KEY, ciphertext, CONTEXT))).isEqualTo("crc_mismatch");
		tamper = Tamper.NONE;
		assertThat(kms.decrypt(KEY, ciphertext, CONTEXT)).isEqualTo(dek);
	}

	@Test
	void anAnswerForAnotherKeyIsRefused() {
		tamper = Tamper.WRONG_KEY_NAME;
		assertThat(reason(() -> client().encrypt(KEY, dek, CONTEXT))).isEqualTo("wrong_key");
	}

	@ParameterizedTest
	@ValueSource(strings = { "local:dev-1", "projects/p/locations/l/keyRings/r/cryptoKeys/k/cryptoKeyVersions/1",
			"projects/p/locations/l/keyRings/r/cryptoKeys/../../x", "projects/p/locations/l/keyRings/r/cryptoKeys/k?x=1" })
	void aKeyNameThatIsNotACryptoKeyIsRefusedWithoutACall(String name) {
		GoogleCloudKmsClient kms = client();
		assertThat(reason(() -> kms.encrypt(name, dek, CONTEXT))).isEqualTo("not_a_cloud_kms_key_name");
		assertThat(reason(() -> kms.decrypt(name, dek, CONTEXT))).isEqualTo("not_a_cloud_kms_key_name");
		assertThat(server.getAllServeEvents()).isEmpty();
	}

	@Test
	void aSlowKmsTimesOut() throws InterruptedException {
		server.stubFor(post(urlPathEqualTo(ENCRYPT_PATH)).willReturn(aResponse().withStatus(200).withFixedDelay(2500)));
		long start = System.nanoTime();
		assertThat(reason(() -> client(Duration.ofMillis(800)).encrypt(KEY, dek, CONTEXT))).isEqualTo("timeout");
		long left = 2800 - Duration.ofNanos(System.nanoTime() - start).toMillis();
		if (left > 0) {
			Thread.sleep(left);
		}
	}

	@Test
	void aTokenFailureIsAnExceptionAndKmsIsNotAsked() {
		stubToken(400, "{\"error\":\"invalid_grant\",\"error_description\":\"" + ACCESS_TOKEN + "\"}");
		assertThat(reason(() -> client().encrypt(KEY, dek, CONTEXT))).isEqualTo("token_http_400");
		assertThat(kmsCalls(ENCRYPT_PATH)).isZero();
	}

	// ---------------------------------------------------------------- token cache

	@Test
	void theTokenIsCachedAndRefreshedBeforeItExpires() {
		GoogleCloudKmsClient kms = client();
		byte[] ciphertext = kms.encrypt(KEY, dek, CONTEXT);
		kms.decrypt(KEY, ciphertext, CONTEXT);
		kms.encrypt(KEY, dek, CONTEXT);
		assertThat(tokenCalls()).isEqualTo(1);
		clock.advance(Duration.ofMinutes(54));
		kms.decrypt(KEY, ciphertext, CONTEXT);
		assertThat(tokenCalls()).isEqualTo(1);
		clock.advance(Duration.ofMinutes(1));
		kms.decrypt(KEY, ciphertext, CONTEXT);
		assertThat(tokenCalls()).isEqualTo(2);
	}

	// ---------------------------------------------------------------- metadata server

	static final String METADATA_PATH = "/computeMetadata/v1/instance/service-accounts/default/token";

	static void stubMetadata(boolean flavorHeader) {
		var response = aResponse().withStatus(200).withHeader("Content-Type", "application/json")
				.withBody("{\"access_token\":\"" + ACCESS_TOKEN + "\",\"expires_in\":1800,\"token_type\":\"Bearer\"}");
		if (flavorHeader) {
			response = response.withHeader("Metadata-Flavor", "Google");
		}
		server.stubFor(get(urlPathEqualTo(METADATA_PATH)).withHeader("Metadata-Flavor", equalTo("Google"))
				.willReturn(response));
	}

	@Test
	void theMetadataServerSuppliesTheToken() {
		stubMetadata(true);
		GoogleCloudKmsClient kms = metadataClient();
		assertThat(kms.decrypt(KEY, kms.encrypt(KEY, dek, CONTEXT), CONTEXT)).isEqualTo(dek);
		server.verify(1, getRequestedFor(urlPathEqualTo(METADATA_PATH)).withHeader("Metadata-Flavor", equalTo("Google")));
		server.verify(1, postRequestedFor(urlPathEqualTo(ENCRYPT_PATH))
				.withHeader("Authorization", equalTo("Bearer " + ACCESS_TOKEN)));
		assertThat(tokenCalls()).isZero();
		clock.advance(Duration.ofMinutes(26));
		kms.encrypt(KEY, dek, CONTEXT);
		server.verify(2, getRequestedFor(urlPathEqualTo(METADATA_PATH)));
	}

	@Test
	void anAnswerWithoutTheMetadataFlavorHeaderIsRefused() {
		stubMetadata(false);
		assertThat(reason(() -> metadataClient().encrypt(KEY, dek, CONTEXT))).isEqualTo("token_not_metadata_server");
		assertThat(kmsCalls(ENCRYPT_PATH)).isZero();
	}

	@Test
	void aMetadataServerErrorIsAnException() {
		server.stubFor(get(urlPathEqualTo(METADATA_PATH)).willReturn(aResponse().withStatus(404)
				.withHeader("Metadata-Flavor", "Google").withBody("not found")));
		assertThat(reason(() -> metadataClient().encrypt(KEY, dek, CONTEXT))).isEqualTo("token_http_404");
	}

	// ---------------------------------------------------------------- logging hygiene

	@Test
	void neitherDataNorTokensNorTheKeyAreEverLogged() {
		String keyBody = GoogleTestKeys.privateKeyPem().lines().skip(1).findFirst().orElseThrow();
		String dekB64 = Base64.getEncoder().encodeToString(dek);
		String aadB64 = Base64.getEncoder().encodeToString(KmsContext.canonicalBytes(CONTEXT));
		try (CapturedLogs logs = new CapturedLogs()) {
			GoogleCloudKmsClient kms = client();
			byte[] ciphertext = kms.encrypt(KEY, dek, CONTEXT);
			kms.decrypt(KEY, ciphertext, CONTEXT);
			tamper = Tamper.PLAINTEXT_CRC;
			reason(() -> kms.decrypt(KEY, ciphertext, CONTEXT));
			stubKms(DECRYPT_PATH, 403, "{\"error\":{\"status\":\"PERMISSION_DENIED\",\"message\":\"" + dekB64 + "\"}}");
			reason(() -> kms.decrypt(KEY, ciphertext, CONTEXT));
			stubToken(400, "{\"error\":\"invalid_grant\",\"error_description\":\"" + ACCESS_TOKEN + "\"}");
			reason(() -> client().encrypt(KEY, dek, CONTEXT));
			assertThat(logs.size()).isPositive();
			String ctB64 = Base64.getEncoder().encodeToString(ciphertext);
			assertThat(logs.texts()).noneMatch(t -> t.contains(ACCESS_TOKEN) || t.contains(dekB64) || t.contains(aadB64)
					|| t.contains(ctB64) || t.contains(keyBody) || t.contains(GoogleTestKeys.CLIENT_EMAIL)
					|| t.contains(CONTEXT.get("userId")));
		}
		assertThat(client().toString()).doesNotContain(keyBody).doesNotContain(GoogleTestKeys.CLIENT_EMAIL);
		assertThat(key.toString()).doesNotContain(GoogleTestKeys.CLIENT_EMAIL).contains("<redacted>");
	}
}
