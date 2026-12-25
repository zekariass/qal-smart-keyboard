package com.qalsmartkeyboard.identity.attestation;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Google OAuth 2.0 access tokens for a service account (the JWT-bearer grant, RFC 7523): an RS256 assertion signed with
 * the account's private key ({@code iss} = {@code client_email}, {@code aud} = the token URI, {@code scope}, {@code iat},
 * {@code exp} = {@code iat} + 1h) is exchanged at {@code POST <token-uri>} for an access token.
 *
 * <ul>
 * <li>The token is cached until {@link #REFRESH_MARGIN} before it expires; one caller refreshes while the others wait
 * for its result (single flight). {@link #invalidate} drops a token the API refused.</li>
 * <li>Any failure is an {@link Unavailable} (no retry here): the Play Integrity verdict is then UNAVAILABLE.</li>
 * <li>Nothing logged contains the key, the assertion or the access token; only the HTTP status and Google's
 * {@code error} code (for example {@code invalid_grant}) when it looks like one.</li>
 * </ul>
 */
final class GoogleServiceAccountTokens {

	static final String SCOPE = "https://www.googleapis.com/auth/playintegrity";
	static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:jwt-bearer";
	static final URI DEFAULT_TOKEN_URI = URI.create("https://oauth2.googleapis.com/token");
	static final Duration ASSERTION_LIFETIME = Duration.ofHours(1);
	static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);
	/** Used when Google's answer has no {@code expires_in} (it always sends one). */
	static final Duration FALLBACK_LIFETIME = Duration.ofMinutes(10);

	private static final Logger log = LoggerFactory.getLogger(GoogleServiceAccountTokens.class);
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Pattern OAUTH_ERROR = Pattern.compile("[a-z_]{1,40}");
	private static final long MAX_KEY_FILE_BYTES = 64 * 1024;
	private static final int MAX_BODY_BYTES = 64 * 1024;

	/** A failure that makes the verdict UNAVAILABLE; carries only a short reason code (no detail, no stack trace). */
	static final class Unavailable extends RuntimeException {

		private static final long serialVersionUID = 1L;

		Unavailable(String reason) {
			super(reason, null, false, false);
		}

		String reason() {
			return getMessage();
		}
	}

	/**
	 * The fields of a service-account JSON key that are used.
	 *
	 * @param tokenUri the key file's {@code token_uri}, or {@code null}
	 */
	record Key(String clientEmail, String privateKeyId, RSAPrivateKey privateKey, URI tokenUri) {

		Key {
			Objects.requireNonNull(clientEmail, "clientEmail");
			Objects.requireNonNull(privateKey, "privateKey");
		}

		@Override
		public String toString() {
			return "Key[clientEmail=<set>, privateKeyId=" + (privateKeyId == null ? "<unset>" : "<set>")
					+ ", privateKey=<redacted>, tokenUri=" + tokenUri + "]";
		}
	}

	/**
	 * Reads a service-account JSON key file ({@code type}, {@code client_email}, {@code private_key},
	 * {@code private_key_id}, {@code token_uri}). Every problem is an {@link IllegalStateException} that names the
	 * property and the env var, never the file's content (parser messages are dropped because they can quote it).
	 */
	static Key readKey(String credentialsFile) {
		String where = " (qal.identity.attestation.play-integrity.credentials-file, env "
				+ "QAL_PLAY_INTEGRITY_CREDENTIALS_FILE)";
		if (credentialsFile == null || credentialsFile.isBlank()) {
			throw new IllegalStateException("The Play Integrity service-account key file is not set" + where);
		}
		JsonNode json;
		try {
			Path path = Path.of(credentialsFile.strip());
			if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
				throw new IllegalStateException("The Play Integrity service-account key file does not exist or is not "
						+ "readable" + where);
			}
			if (Files.size(path) > MAX_KEY_FILE_BYTES) {
				throw new IllegalStateException("The Play Integrity service-account key file is too large" + where);
			}
			json = JSON.readTree(Files.readString(path, StandardCharsets.UTF_8));
		}
		catch (IllegalStateException e) {
			throw e;
		}
		catch (IOException | RuntimeException e) {
			throw new IllegalStateException("The Play Integrity service-account key file cannot be read as JSON ("
					+ e.getClass().getSimpleName() + ")" + where);
		}
		if (json == null || !json.isObject()) {
			throw new IllegalStateException("The Play Integrity service-account key file is not a JSON object" + where);
		}
		String type = text(json, "type");
		if (type != null && !"service_account".equals(type)) {
			throw new IllegalStateException("The Play Integrity key file is not a service-account key (type "
					+ "service_account expected)" + where);
		}
		String clientEmail = text(json, "client_email");
		if (clientEmail == null || clientEmail.indexOf('@') < 1) {
			throw new IllegalStateException("The Play Integrity service-account key file has no client_email" + where);
		}
		RSAPrivateKey privateKey = rsaPrivateKey(text(json, "private_key"), where);
		String tokenUri = text(json, "token_uri");
		URI uri;
		try {
			uri = tokenUri == null ? null : URI.create(tokenUri);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException("The token_uri of the Play Integrity service-account key is not a URI"
					+ where);
		}
		return new Key(clientEmail, text(json, "private_key_id"), privateKey, uri);
	}

	private static RSAPrivateKey rsaPrivateKey(String pem, String where) {
		if (pem == null) {
			throw new IllegalStateException("The Play Integrity service-account key file has no private_key" + where);
		}
		if (pem.contains("BEGIN RSA PRIVATE KEY") || pem.contains("ENCRYPTED")) {
			throw new IllegalStateException("The private_key of the Play Integrity service-account key must be an "
					+ "unencrypted PKCS#8 PEM (BEGIN PRIVATE KEY), as Google issues it" + where);
		}
		try {
			byte[] der = Base64.getMimeDecoder()
					.decode(pem.replaceAll("-----(BEGIN|END) [A-Z ]+-----", "").replaceAll("\\s", ""));
			PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
			if (key instanceof RSAPrivateKey rsa && rsa.getModulus().bitLength() >= 2048) {
				return rsa;
			}
		}
		catch (IllegalArgumentException | GeneralSecurityException e) {
			// fall through: the message is generic on purpose
		}
		throw new IllegalStateException("The private_key of the Play Integrity service-account key is not an RSA "
				+ "private key of at least 2048 bits" + where);
	}

	private static String text(JsonNode json, String field) {
		JsonNode value = json.path(field);
		return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
	}

	private record Cached(String token, Instant refreshAt) {
		@Override
		public String toString() {
			return "Cached[refreshAt=" + refreshAt + "]";
		}
	}

	private final Key key;
	private final URI tokenUri;
	private final RestClient client;
	private final Clock clock;
	private final RSASSASigner signer;
	private final ReentrantLock refresh = new ReentrantLock();
	private volatile Cached cached;

	GoogleServiceAccountTokens(Key key, URI tokenUri, RestClient client, Clock clock) {
		this.key = Objects.requireNonNull(key, "key");
		this.tokenUri = Objects.requireNonNull(tokenUri, "tokenUri");
		this.client = Objects.requireNonNull(client, "client");
		this.clock = Objects.requireNonNull(clock, "clock");
		this.signer = new RSASSASigner(key.privateKey());
	}

	@Override
	public String toString() {
		return "GoogleServiceAccountTokens[tokenUri=" + tokenUri + ", key=" + key + "]";
	}

	/** A valid access token, cached or freshly obtained. @throws Unavailable when none can be obtained */
	String accessToken() {
		Cached current = cached;
		if (current != null && clock.instant().isBefore(current.refreshAt())) {
			return current.token();
		}
		refresh.lock();
		try {
			current = cached;
			if (current != null && clock.instant().isBefore(current.refreshAt())) {
				return current.token();
			}
			Cached fresh = fetch();
			cached = fresh;
			return fresh.token();
		}
		finally {
			refresh.unlock();
		}
	}

	/** Forgets {@code token} if it is the cached one (the API refused it), so the next call fetches a new one. */
	void invalidate(String token) {
		refresh.lock();
		try {
			Cached current = cached;
			if (current != null && current.token().equals(token)) {
				cached = null;
			}
		}
		finally {
			refresh.unlock();
		}
	}

	private Cached fetch() {
		Instant now = clock.instant();
		String form = "grant_type=" + URLEncoder.encode(GRANT_TYPE, StandardCharsets.UTF_8) + "&assertion="
				+ URLEncoder.encode(assertion(now), StandardCharsets.UTF_8);
		try {
			return client.post().uri(tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.accept(MediaType.APPLICATION_JSON).body(form.getBytes(StandardCharsets.US_ASCII))
					.exchange((req, res) -> handle(res, now));
		}
		catch (Unavailable e) {
			throw e;
		}
		catch (RuntimeException e) {
			String reason = transportReason(e);
			log.warn("Google token endpoint unreachable ({}, {}): Play Integrity verdicts are unavailable", reason,
					e.getClass().getSimpleName());
			throw new Unavailable("token_" + reason);
		}
	}

	String assertion(Instant now) {
		Instant iat = Instant.ofEpochSecond(now.getEpochSecond());
		JWSHeader.Builder header = new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT);
		if (key.privateKeyId() != null) {
			header.keyID(key.privateKeyId());
		}
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(key.clientEmail()).audience(tokenUri.toString())
				.claim("scope", SCOPE).issueTime(Date.from(iat)).expirationTime(Date.from(iat.plus(ASSERTION_LIFETIME)))
				.build();
		SignedJWT jwt = new SignedJWT(header.build(), claims);
		try {
			jwt.sign(signer);
		}
		catch (JOSEException e) {
			log.warn("The Play Integrity token assertion could not be signed ({})", e.getClass().getSimpleName());
			throw new Unavailable("token_signing");
		}
		return jwt.serialize();
	}

	private Cached handle(ClientHttpResponse res, Instant now) throws IOException {
		int status = res.getStatusCode().value();
		String body = readBounded(res.getBody());
		JsonNode json = null;
		try {
			json = JSON.readTree(body);
		}
		catch (RuntimeException e) {
			// not JSON
		}
		if (status < 200 || status >= 300) {
			String error = json == null ? null : text(json, "error");
			log.warn("Google token endpoint refused the service-account assertion (HTTP {}, error {}): Play Integrity "
					+ "verdicts are unavailable; check QAL_PLAY_INTEGRITY_CREDENTIALS_FILE and that the key is active",
					status, error != null && OAUTH_ERROR.matcher(error).matches() ? error : "unknown");
			throw new Unavailable("token_http_" + status);
		}
		String token = json == null ? null : text(json, "access_token");
		if (token == null || token.chars().anyMatch(c -> c <= ' ' || c > '~')) {
			log.warn("Google token endpoint answered without a usable access token (HTTP {})", status);
			throw new Unavailable("token_malformed");
		}
		JsonNode expiresIn = json.path("expires_in");
		Duration lifetime = expiresIn.isIntegralNumber() && expiresIn.asLong() > 0
				? Duration.ofSeconds(Math.min(expiresIn.asLong(), Duration.ofDays(1).toSeconds()))
				: FALLBACK_LIFETIME;
		Duration margin = REFRESH_MARGIN.compareTo(lifetime.dividedBy(2)) < 0 ? REFRESH_MARGIN : lifetime.dividedBy(2);
		return new Cached(token, now.plus(lifetime).minus(margin));
	}

	static String transportReason(RuntimeException e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof InterruptedException) {
				Thread.currentThread().interrupt();
				return "interrupted";
			}
			if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
				return "timeout";
			}
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof IOException) {
				return "io_error";
			}
		}
		return "client_error";
	}

	static String readBounded(InputStream in) throws IOException {
		if (in == null) {
			return "";
		}
		try (in) {
			return new String(in.readNBytes(MAX_BODY_BYTES), StandardCharsets.UTF_8);
		}
	}
}
