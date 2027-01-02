package com.qalsmartkeyboard.platform.crypto.kms;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.zip.CRC32C;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.qalsmartkeyboard.platform.google.GoogleAccessTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link CloudKmsClient} for Google Cloud KMS over its REST API (ADR 0005, amendment 2026-12-30). No Google SDK: the
 * JDK HTTP client (HTTP/1.1, no redirects, bounded connect and read timeouts) behind Spring's {@link RestClient}.
 *
 * <ul>
 * <li>{@code POST {api}/v1/{keyName}:encrypt} with {@code plaintext}, {@code additionalAuthenticatedData} =
 * {@link KmsContext#canonicalBytes} of the context, and their CRC32C. The answer must name a version of this key,
 * confirm both checksums ({@code verifiedPlaintextCrc32c}, {@code verifiedAdditionalAuthenticatedDataCrc32c}) and carry
 * a {@code ciphertextCrc32c} that matches the ciphertext. The version it names is the key version of the wrap
 * ({@link #encryptReportingVersion}).</li>
 * <li>{@code POST {api}/v1/{keyName}:decrypt} with {@code ciphertext}, the same AAD, and their CRC32C (Google refuses a
 * mismatch). The answer's {@code plaintextCrc32c} must match the plaintext.</li>
 * <li>{@code keyName} is a CryptoKey ({@code projects/../locations/../keyRings/../cryptoKeys/..}); Cloud KMS uses the
 * primary version to encrypt and finds the version from the ciphertext to decrypt, so key rotation needs nothing
 * here.</li>
 * <li>A 401 drops the cached access token and is tried once more with a new one. Any other failure (an error status,
 * a timeout, an unreadable or inconsistent answer, no access token) is a {@link CloudKmsCallException} that carries a
 * reason code only; there is no other retry.</li>
 * <li>Logged: the operation, the HTTP status, Google's error status code (for example {@code PERMISSION_DENIED}) and the
 * reason; never plaintext, ciphertext, AAD, the access token or a response body.</li>
 * </ul>
 */
public final class GoogleCloudKmsClient implements CloudKmsClient {

	public static final String SCOPE = "https://www.googleapis.com/auth/cloudkms";
	public static final String DEFAULT_API_BASE_URL = "https://cloudkms.googleapis.com";
	/** A CryptoKey resource name (never a CryptoKeyVersion). */
	public static final Pattern KEY_NAME = Pattern.compile("projects/[A-Za-z0-9.:_-]{1,100}/locations/[a-z0-9-]{1,63}"
			+ "/keyRings/[A-Za-z0-9_-]{1,63}/cryptoKeys/[A-Za-z0-9_-]{1,63}");

	private static final Logger log = LoggerFactory.getLogger(GoogleCloudKmsClient.class);
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Pattern GOOGLE_STATUS = Pattern.compile("[A-Z_]{1,40}");
	private static final int MAX_BODY_BYTES = 64 * 1024;

	/** A failed Cloud KMS call; the message is a reason code only (no data, no Google text, no stack trace). */
	public static final class CloudKmsCallException extends RuntimeException {

		private static final long serialVersionUID = 1L;

		public CloudKmsCallException(String reason) {
			super(reason, null, false, false);
		}

		public String reason() {
			return getMessage();
		}
	}

	/** An HTTP answer: status, the JSON body when it is one, Google's error status code when it looks like one. */
	private record Answer(int status, JsonNode json, String googleStatus) {

		@Override
		public String toString() {
			return "Answer[status=" + status + "]";
		}
	}

	private final URI apiBaseUrl;
	private final GoogleAccessTokens tokens;
	private final RestClient client;

	/**
	 * @param apiBaseUrl validated by the caller (https, or http to a loopback host in tests)
	 * @param client     from {@link #restClient}; the token source should share it
	 */
	public GoogleCloudKmsClient(URI apiBaseUrl, GoogleAccessTokens tokens, RestClient client) {
		String base = Objects.requireNonNull(apiBaseUrl, "apiBaseUrl").toString();
		while (base.endsWith("/")) {
			base = base.substring(0, base.length() - 1);
		}
		this.apiBaseUrl = URI.create(base);
		this.tokens = Objects.requireNonNull(tokens, "tokens");
		this.client = Objects.requireNonNull(client, "client");
	}

	/** A RestClient on a JDK HttpClient: HTTP/1.1, no redirects, the given connect and read timeouts. */
	public static RestClient restClient(Duration connectTimeout, Duration readTimeout) {
		HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
				.followRedirects(HttpClient.Redirect.NEVER).connectTimeout(connectTimeout).build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
		factory.setReadTimeout(readTimeout);
		return RestClient.builder().requestFactory(factory).build();
	}

	@Override
	public String toString() {
		return "GoogleCloudKmsClient[apiBaseUrl=" + apiBaseUrl + ", tokens=" + tokens + "]";
	}

	@Override
	public byte[] encrypt(String keyName, byte[] plaintext, Map<String, String> context) {
		return encryptReportingVersion(keyName, plaintext, context).ciphertext();
	}

	/**
	 * The answer's {@code name} is the CryptoKeyVersion that encrypted; it is returned as the key version when it is a
	 * version of {@code keyName} ({@code null} if Google named only the key).
	 */
	@Override
	public Encrypted encryptReportingVersion(String keyName, byte[] plaintext, Map<String, String> context) {
		checkKeyName(keyName);
		byte[] aad = KmsContext.canonicalBytes(context);
		ObjectNode request = JSON.createObjectNode();
		request.put("plaintext", Base64.getEncoder().encodeToString(plaintext));
		request.put("plaintextCrc32c", Long.toString(crc32c(plaintext)));
		request.put("additionalAuthenticatedData", Base64.getEncoder().encodeToString(aad));
		request.put("additionalAuthenticatedDataCrc32c", Long.toString(crc32c(aad)));
		JsonNode answer = call(keyName, "encrypt", request);
		String name = text(answer, "name");
		if (name == null || !(name.equals(keyName) || name.startsWith(keyName + "/cryptoKeyVersions/"))) {
			throw fail("encrypt", "wrong_key");
		}
		if (!isTrue(answer.path("verifiedPlaintextCrc32c"))
				|| !isTrue(answer.path("verifiedAdditionalAuthenticatedDataCrc32c"))) {
			throw fail("encrypt", "crc_unverified");
		}
		byte[] ciphertext = base64(text(answer, "ciphertext"));
		if (ciphertext == null || ciphertext.length == 0) {
			throw fail("encrypt", "malformed_answer");
		}
		Long crc = int64(answer.path("ciphertextCrc32c"));
		if (crc == null || crc != crc32c(ciphertext)) {
			throw fail("encrypt", "crc_mismatch");
		}
		String version = name.startsWith(keyName + "/cryptoKeyVersions/")
				&& name.length() <= WrappedKey.MAX_KEY_VERSION_LENGTH ? name : null;
		return new Encrypted(ciphertext, version);
	}

	@Override
	public byte[] decrypt(String keyName, byte[] ciphertext, Map<String, String> context) {
		checkKeyName(keyName);
		byte[] aad = KmsContext.canonicalBytes(context);
		ObjectNode request = JSON.createObjectNode();
		request.put("ciphertext", Base64.getEncoder().encodeToString(ciphertext));
		request.put("ciphertextCrc32c", Long.toString(crc32c(ciphertext)));
		request.put("additionalAuthenticatedData", Base64.getEncoder().encodeToString(aad));
		request.put("additionalAuthenticatedDataCrc32c", Long.toString(crc32c(aad)));
		JsonNode answer = call(keyName, "decrypt", request);
		byte[] plaintext = base64(text(answer, "plaintext"));
		if (plaintext == null || plaintext.length == 0) {
			throw fail("decrypt", "malformed_answer");
		}
		Long crc = int64(answer.path("plaintextCrc32c"));
		if (crc == null || crc != crc32c(plaintext)) {
			Arrays.fill(plaintext, (byte) 0);
			throw fail("decrypt", "crc_mismatch");
		}
		return plaintext;
	}

	private static void checkKeyName(String keyName) {
		if (keyName == null || !KEY_NAME.matcher(keyName).matches()) {
			// The stored kms_key_id of another provider (for example local:dev-1) ends up here.
			throw new CloudKmsCallException("not_a_cloud_kms_key_name");
		}
	}

	/** The JSON object of a 200 answer; a 401 is tried once more with a new access token. */
	private JsonNode call(String keyName, String operation, ObjectNode request) {
		URI uri = URI.create(apiBaseUrl + "/v1/" + keyName + ":" + operation);
		byte[] body = JSON.writeValueAsBytes(request);
		try {
			for (int attempt = 1;; attempt++) {
				String accessToken;
				try {
					accessToken = tokens.accessToken();
				}
				catch (GoogleAccessTokens.Unavailable e) {
					throw fail(operation, e.reason());
				}
				Answer answer;
				try {
					answer = client.post().uri(uri).contentType(MediaType.APPLICATION_JSON)
							.accept(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + accessToken)
							.body(body).exchange((req, res) -> read(res));
				}
				catch (RuntimeException e) {
					throw fail(operation, GoogleAccessTokens.transportReason(e));
				}
				if (answer.status() == 401) {
					tokens.invalidate(accessToken);
					if (attempt == 1) {
						continue;
					}
				}
				if (answer.status() != 200) {
					if (answer.status() == 401 || answer.status() == 403 || answer.status() == 404) {
						log.error("Cloud KMS refused {} (HTTP {}, status {}): check ZEKEY_CLOUD_KMS_KEY_NAME, that the key "
								+ "is enabled, and that the service account has roles/cloudkms.cryptoKeyEncrypterDecrypter "
								+ "on it", operation, answer.status(), answer.googleStatus());
					}
					else {
						log.warn("Cloud KMS {} failed (HTTP {}, status {})", operation, answer.status(),
								answer.googleStatus());
					}
					throw new CloudKmsCallException("http_" + answer.status());
				}
				if (answer.json() == null || !answer.json().isObject()) {
					throw fail(operation, "malformed_answer");
				}
				return answer.json();
			}
		}
		finally {
			Arrays.fill(body, (byte) 0);
		}
	}

	private static Answer read(ClientHttpResponse res) throws IOException {
		int status = res.getStatusCode().value();
		byte[] bytes = readBounded(res.getBody());
		JsonNode json = null;
		try {
			json = JSON.readTree(bytes);
		}
		catch (RuntimeException e) {
			// not JSON
		}
		finally {
			Arrays.fill(bytes, (byte) 0);
		}
		String googleStatus = "unknown";
		if (status != 200 && json != null) {
			String s = text(json.path("error"), "status");
			if (s != null && GOOGLE_STATUS.matcher(s).matches()) {
				googleStatus = s;
			}
		}
		return new Answer(status, json, googleStatus);
	}

	private static byte[] readBounded(InputStream in) throws IOException {
		if (in == null) {
			return new byte[0];
		}
		try (in) {
			return in.readNBytes(MAX_BODY_BYTES);
		}
	}

	private static CloudKmsCallException fail(String operation, String reason) {
		log.warn("Cloud KMS {} failed ({})", operation, reason);
		return new CloudKmsCallException(reason);
	}

	static long crc32c(byte[] data) {
		CRC32C crc = new CRC32C();
		crc.update(data);
		return crc.getValue();
	}

	private static boolean isTrue(JsonNode value) {
		return value.isBoolean() && value.booleanValue();
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.path(field);
		return value.isString() && !value.asString().isEmpty() ? value.asString() : null;
	}

	/** int64 fields arrive as JSON strings (proto3 JSON); a plain number is accepted too. */
	private static Long int64(JsonNode value) {
		if (value.isIntegralNumber() && value.canConvertToLong()) {
			return value.asLong();
		}
		if (value.isString() && value.asString().matches("[0-9]{1,19}")) {
			try {
				return Long.parseLong(value.asString());
			}
			catch (NumberFormatException e) {
				return null;
			}
		}
		return null;
	}

	/** proto3 JSON bytes: standard base64; the url-safe alphabet is accepted too. {@code null} when not base64. */
	private static byte[] base64(String value) {
		if (value == null) {
			return null;
		}
		try {
			return Base64.getDecoder().decode(value);
		}
		catch (IllegalArgumentException e) {
			try {
				return Base64.getUrlDecoder().decode(value);
			}
			catch (IllegalArgumentException e2) {
				return null;
			}
		}
	}
}
