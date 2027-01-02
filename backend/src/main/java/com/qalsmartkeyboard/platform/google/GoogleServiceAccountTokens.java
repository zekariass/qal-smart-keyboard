package com.qalsmartkeyboard.platform.google;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import tools.jackson.databind.JsonNode;

/**
 * Google OAuth 2.0 access tokens for a service account (the JWT-bearer grant, RFC 7523): an RS256 assertion signed with
 * the account's private key ({@code iss} = {@code client_email}, {@code aud} = the token URI, {@code scope}, {@code iat},
 * {@code exp} = {@code iat} + 1h) is exchanged at {@code POST <token-uri>} for an access token. Caching, single flight
 * and failures as in {@link GoogleAccessTokens}.
 */
public final class GoogleServiceAccountTokens extends GoogleAccessTokens {

	public static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:jwt-bearer";
	public static final URI DEFAULT_TOKEN_URI = URI.create("https://oauth2.googleapis.com/token");
	public static final Duration ASSERTION_LIFETIME = Duration.ofHours(1);

	private static final Logger log = LoggerFactory.getLogger(GoogleServiceAccountTokens.class);
	private static final long MAX_KEY_FILE_BYTES = 64 * 1024;

	/**
	 * Which setting holds the key file, for messages: they name it, never the file's content.
	 *
	 * @param purpose  for example "Play Integrity" or "Cloud KMS"
	 * @param property the configuration property, for example {@code qal.crypto.cloud-kms.credentials-file}
	 * @param env      the environment variable, for example {@code ZEKEY_CLOUD_KMS_CREDENTIALS_FILE}
	 */
	public record KeyFileSetting(String purpose, String property, String env) {

		public KeyFileSetting {
			Objects.requireNonNull(purpose, "purpose");
			Objects.requireNonNull(property, "property");
			Objects.requireNonNull(env, "env");
		}

		String where() {
			return " (" + property + ", env " + env + ")";
		}
	}

	/**
	 * The fields of a service-account JSON key that are used.
	 *
	 * @param tokenUri the key file's {@code token_uri}, or {@code null}
	 */
	public record Key(String clientEmail, String privateKeyId, RSAPrivateKey privateKey, URI tokenUri) {

		public Key {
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
	public static Key readKey(String credentialsFile, KeyFileSetting setting) {
		String where = setting.where();
		String what = "The " + setting.purpose() + " service-account key file";
		if (credentialsFile == null || credentialsFile.isBlank()) {
			throw new IllegalStateException(what + " is not set" + where);
		}
		JsonNode json;
		try {
			Path path = Path.of(credentialsFile.strip());
			if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
				throw new IllegalStateException(what + " does not exist or is not readable" + where);
			}
			if (Files.size(path) > MAX_KEY_FILE_BYTES) {
				throw new IllegalStateException(what + " is too large" + where);
			}
			json = JSON.readTree(Files.readString(path, StandardCharsets.UTF_8));
		}
		catch (IllegalStateException e) {
			throw e;
		}
		catch (IOException | RuntimeException e) {
			throw new IllegalStateException(what + " cannot be read as JSON (" + e.getClass().getSimpleName() + ")"
					+ where);
		}
		if (json == null || !json.isObject()) {
			throw new IllegalStateException(what + " is not a JSON object" + where);
		}
		String type = text(json, "type");
		if (type != null && !"service_account".equals(type)) {
			throw new IllegalStateException("The " + setting.purpose() + " key file is not a service-account key (type "
					+ "service_account expected)" + where);
		}
		String clientEmail = text(json, "client_email");
		if (clientEmail == null || clientEmail.indexOf('@') < 1) {
			throw new IllegalStateException(what + " has no client_email" + where);
		}
		RSAPrivateKey privateKey = rsaPrivateKey(text(json, "private_key"), setting);
		String tokenUri = text(json, "token_uri");
		URI uri;
		try {
			uri = tokenUri == null ? null : URI.create(tokenUri);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException("The token_uri of the " + setting.purpose() + " service-account key is not "
					+ "a URI" + where);
		}
		return new Key(clientEmail, text(json, "private_key_id"), privateKey, uri);
	}

	private static RSAPrivateKey rsaPrivateKey(String pem, KeyFileSetting setting) {
		String where = setting.where();
		if (pem == null) {
			throw new IllegalStateException("The " + setting.purpose() + " service-account key file has no private_key"
					+ where);
		}
		if (pem.contains("BEGIN RSA PRIVATE KEY") || pem.contains("ENCRYPTED")) {
			throw new IllegalStateException("The private_key of the " + setting.purpose() + " service-account key must "
					+ "be an unencrypted PKCS#8 PEM (BEGIN PRIVATE KEY), as Google issues it" + where);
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
		throw new IllegalStateException("The private_key of the " + setting.purpose() + " service-account key is not an "
				+ "RSA private key of at least 2048 bits" + where);
	}

	private final Key key;
	private final URI tokenUri;
	private final String scope;
	private final KeyFileSetting setting;
	private final RestClient client;
	private final RSASSASigner signer;

	/**
	 * @param scope   the OAuth scope, for example {@code https://www.googleapis.com/auth/cloudkms}
	 * @param setting names the key file setting in log lines
	 */
	public GoogleServiceAccountTokens(Key key, URI tokenUri, String scope, KeyFileSetting setting, RestClient client,
			Clock clock) {
		super(clock, setting.purpose());
		this.key = Objects.requireNonNull(key, "key");
		this.tokenUri = Objects.requireNonNull(tokenUri, "tokenUri");
		this.scope = Objects.requireNonNull(scope, "scope");
		this.setting = setting;
		this.client = Objects.requireNonNull(client, "client");
		this.signer = new RSASSASigner(key.privateKey());
	}

	@Override
	public String toString() {
		return "GoogleServiceAccountTokens[tokenUri=" + tokenUri + ", scope=" + scope + ", key=" + key + "]";
	}

	@Override
	protected Token fetch(Instant now) {
		String form = "grant_type=" + URLEncoder.encode(GRANT_TYPE, StandardCharsets.UTF_8) + "&assertion="
				+ URLEncoder.encode(assertion(now), StandardCharsets.UTF_8);
		try {
			return client.post().uri(tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.accept(MediaType.APPLICATION_JSON).body(form.getBytes(StandardCharsets.US_ASCII))
					.exchange((req, res) -> parse(res, now, "Google token endpoint",
							"check " + setting.env() + " and that the key is active"));
		}
		catch (Unavailable e) {
			throw e;
		}
		catch (RuntimeException e) {
			throw unreachable("Google token endpoint", e);
		}
	}

	/** The signed JWT-bearer assertion for {@code now}. */
	public String assertion(Instant now) {
		Instant iat = Instant.ofEpochSecond(now.getEpochSecond());
		JWSHeader.Builder header = new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT);
		if (key.privateKeyId() != null) {
			header.keyID(key.privateKeyId());
		}
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(key.clientEmail()).audience(tokenUri.toString())
				.claim("scope", scope).issueTime(Date.from(iat)).expirationTime(Date.from(iat.plus(ASSERTION_LIFETIME)))
				.build();
		SignedJWT jwt = new SignedJWT(header.build(), claims);
		try {
			jwt.sign(signer);
		}
		catch (JOSEException e) {
			log.warn("The {} token assertion could not be signed ({})", purpose(), e.getClass().getSimpleName());
			throw new Unavailable("token_signing");
		}
		return jwt.serialize();
	}
}
