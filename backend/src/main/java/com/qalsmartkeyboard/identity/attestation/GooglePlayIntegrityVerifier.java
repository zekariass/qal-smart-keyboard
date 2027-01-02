package com.qalsmartkeyboard.identity.attestation;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.qalsmartkeyboard.identity.AttestationChecker.Evidence;
import com.qalsmartkeyboard.platform.google.GoogleAccessTokens;
import com.qalsmartkeyboard.platform.google.GoogleServiceAccountTokens;

import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real {@link PlayIntegrityVerifier} (ADR 0008, amendment 2026-12-24): a classic Play Integrity request, made by
 * the app over the server nonce, decoded by Google and checked here.
 *
 * <p><b>Call:</b> {@code POST {api-base-url}/v1/{package}:decodeIntegrityToken} with {@code {"integrity_token": ...}}
 * and a service-account access token ({@link GoogleServiceAccountTokens}, scope {@code playintegrity}). RestClient on a
 * JDK {@link HttpClient} (HTTP/1.1, no redirects), connect and read timeouts from configuration, no retry.
 *
 * <p><b>Accepted only when every check holds</b> (anything missing counts as a failure; unknown fields are ignored):
 * <ul>
 * <li>{@code requestDetails.requestPackageName} is the configured package;</li>
 * <li>{@code requestDetails.nonce} is the nonce the service just consumed: compared as decoded bytes in constant time,
 * so padding and the standard/url-safe alphabet do not matter (the server issues 43 base64url characters without
 * padding);</li>
 * <li>{@code requestDetails.timestampMillis} is at most the nonce lifetime plus the clock skew old, and at most the
 * clock skew in the future;</li>
 * <li>{@code appIntegrity}: {@code PLAY_RECOGNIZED}, the configured package, and one of the configured certificate
 * digests among {@code certificateSha256Digest};</li>
 * <li>{@code deviceIntegrity.deviceRecognitionVerdict} contains {@code MEETS_DEVICE_INTEGRITY};</li>
 * <li>{@code accountDetails.appLicensingVerdict} is {@code LICENSED} (unless {@code require-licensed=false}).</li>
 * </ul>
 *
 * <p><b>Failures:</b> Google's 400 (bad, garbled or foreign token) and a failed check are REJECTED. 401/403 (our
 * credentials; the cached access token is dropped), 404, 429, 5xx, other statuses, timeouts, I/O errors, an unreadable
 * answer and any token-endpoint failure are UNAVAILABLE. Both mean no guest (fail closed). Logged: only the outcome,
 * a reason code, the HTTP status or the exception class; never the integrity token, the verdict, the nonce, the access
 * token or the key. Counts {@code qal.identity.attestation.play_integrity{outcome,reason}}.
 */
final class GooglePlayIntegrityVerifier implements PlayIntegrityVerifier {

	static final String PROVIDER = "PLAY_INTEGRITY";
	static final String DEFAULT_API_BASE_URL = "https://playintegrity.googleapis.com";
	static final String SCOPE = "https://www.googleapis.com/auth/playintegrity";
	/** The key file setting, named in startup errors and log lines. */
	static final GoogleServiceAccountTokens.KeyFileSetting KEY_FILE = new GoogleServiceAccountTokens.KeyFileSetting(
			"Play Integrity", "qal.identity.attestation.play-integrity.credentials-file",
			"ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE");
	/** How long a VALID verdict may be relied on ({@code validUntil}); the same hour as the mock verifiers. */
	static final Duration VERDICT_VALIDITY = Duration.ofHours(1);
	static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(5);
	static final String METER = "qal.identity.attestation.play_integrity";

	private static final Logger log = LoggerFactory.getLogger(GooglePlayIntegrityVerifier.class);
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
	private static final Pattern HEX_DIGEST = Pattern.compile("(?i)[0-9a-f]{2}(:?[0-9a-f]{2}){31}");

	/** Validated settings; every problem is an {@link IllegalStateException} that names the property and env var. */
	record Config(URI apiBaseUrl, URI tokenUri, String packageName, List<byte[]> allowedCertificateDigests,
			boolean requireLicensed, Duration nonceTtl, Duration clockSkew, Duration connectTimeout,
			Duration readTimeout) {

		Config {
			if (packageName == null || !PACKAGE.matcher(packageName).matches()) {
				throw new IllegalStateException("qal.identity.attestation.play-integrity.package-name is not an "
						+ "Android application id (env ZEKEY_PLAY_INTEGRITY_PACKAGE_NAME)");
			}
			Objects.requireNonNull(apiBaseUrl, "apiBaseUrl");
			Objects.requireNonNull(tokenUri, "tokenUri");
			if (allowedCertificateDigests == null || allowedCertificateDigests.isEmpty()) {
				throw new IllegalStateException("qal.identity.attestation.play-integrity.allowed-certificate-digests "
						+ "is empty (env ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS): set the SHA-256 of the Play app-signing "
						+ "certificate");
			}
			allowedCertificateDigests = allowedCertificateDigests.stream().map(byte[]::clone).toList();
			Objects.requireNonNull(nonceTtl, "nonceTtl");
			if (clockSkew == null || clockSkew.isNegative() || clockSkew.compareTo(MAX_CLOCK_SKEW) > 0) {
				throw new IllegalStateException("qal.identity.attestation.play-integrity.clock-skew must be between 0 "
						+ "and 5m");
			}
			connectTimeout = positiveOr(connectTimeout, Duration.ofSeconds(2));
			readTimeout = positiveOr(readTimeout, Duration.ofSeconds(5));
		}

		/**
		 * Builds the settings from the properties (the key file is read by the caller, which passes its
		 * {@code token_uri}).
		 *
		 * @param keyTokenUri    the key file's {@code token_uri}, or {@code null}
		 * @param productionLike https is required for both URLs
		 */
		static Config from(AttestationProperties.PlayIntegrity p, Duration nonceTtl, URI keyTokenUri,
				boolean productionLike) {
			URI api = url(p.apiBaseUrl() == null || p.apiBaseUrl().isBlank() ? DEFAULT_API_BASE_URL : p.apiBaseUrl(),
					"api-base-url", "ZEKEY_PLAY_INTEGRITY_API_BASE_URL", productionLike);
			URI token = p.tokenUri() != null && !p.tokenUri().isBlank()
					? url(p.tokenUri(), "token-uri", "ZEKEY_PLAY_INTEGRITY_TOKEN_URI", productionLike)
					: url(keyTokenUri != null ? keyTokenUri.toString() : GoogleServiceAccountTokens.DEFAULT_TOKEN_URI
							.toString(), "token-uri (from the key file's token_uri)", "ZEKEY_PLAY_INTEGRITY_TOKEN_URI",
							productionLike);
			List<byte[]> digests = new ArrayList<>();
			for (String digest : p.allowedCertificateDigests()) {
				digests.add(certificateDigest(digest));
			}
			return new Config(api, token, p.packageName() == null ? null : p.packageName().strip(), digests,
					p.requireLicensed(), nonceTtl, p.clockSkew(), p.connectTimeout(), p.readTimeout());
		}

		private static URI url(String value, String property, String env, boolean productionLike) {
			URI uri;
			try {
				uri = URI.create(value.strip());
			}
			catch (IllegalArgumentException e) {
				uri = null;
			}
			String scheme = uri == null || uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			if (uri == null || uri.getHost() == null || !(scheme.equals("https") || scheme.equals("http"))
					|| uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
				throw new IllegalStateException("qal.identity.attestation.play-integrity." + property + " must be an "
						+ "absolute http(s) URL without query (env " + env + ")");
			}
			if (!scheme.equals("https") && productionLike) {
				throw new IllegalStateException("qal.identity.attestation.play-integrity." + property + " must use "
						+ "https under the prod/production/staging profiles (env " + env + ")");
			}
			return uri;
		}

		private static Duration positiveOr(Duration d, Duration fallback) {
			return d == null || d.isZero() || d.isNegative() ? fallback : d;
		}

		@Override
		public String toString() {
			return "Config[apiBaseUrl=" + apiBaseUrl + ", tokenUri=" + tokenUri + ", packageName=" + packageName
					+ ", allowedCertificateDigests=" + allowedCertificateDigests.size() + ", requireLicensed="
					+ requireLicensed + ", nonceTtl=" + nonceTtl + ", clockSkew=" + clockSkew + ", connectTimeout="
					+ connectTimeout + ", readTimeout=" + readTimeout + "]";
		}
	}

	/**
	 * A certificate SHA-256 as the Play Console shows it (hex, colons allowed) or as the verdict carries it (base64url,
	 * padding optional). Exactly 32 bytes.
	 */
	static byte[] certificateDigest(String value) {
		String v = value == null ? "" : value.strip();
		byte[] digest = HEX_DIGEST.matcher(v).matches() ? HexFormat.of().parseHex(v.replace(":", "")) : base64(v);
		if (digest == null || digest.length != 32) {
			throw new IllegalStateException("An entry of qal.identity.attestation.play-integrity."
					+ "allowed-certificate-digests (env ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS) is not a SHA-256 digest in hex "
					+ "or base64url");
		}
		return digest;
	}

	/**
	 * Decodes base64 leniently: url-safe or standard alphabet, with or without padding. {@code null} when it is not
	 * base64 at all.
	 */
	static byte[] base64(String value) {
		if (value == null) {
			return null;
		}
		String v = value.strip();
		int end = v.length();
		while (end > 0 && v.charAt(end - 1) == '=' && v.length() - end < 2) {
			end--;
		}
		v = v.substring(0, end);
		if (v.isEmpty() || v.chars().anyMatch(c -> !(Character.isLetterOrDigit(c) && c < 128) && c != '-' && c != '_'
				&& c != '+' && c != '/')) {
			return null;
		}
		try {
			return Base64.getUrlDecoder().decode(v.replace('+', '-').replace('/', '_'));
		}
		catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** The nonce Google echoes back covers the expected one: same decoded bytes, compared in constant time. */
	static boolean sameNonce(String echoed, String expected) {
		byte[] a = base64(echoed);
		byte[] b = base64(expected);
		return a != null && b != null && b.length > 0 && MessageDigest.isEqual(a, b);
	}

	/** A failed check: REJECTED, with a reason code for the log and the metric. */
	private record Rejection(String reason) {
	}

	private final Config config;
	private final GoogleServiceAccountTokens tokens;
	private final RestClient client;
	private final Clock clock;
	private final MeterRegistry meters;
	private final URI decodeUri;

	GooglePlayIntegrityVerifier(Config config, GoogleServiceAccountTokens.Key key, Clock clock, MeterRegistry meters) {
		this.config = Objects.requireNonNull(config, "config");
		this.clock = Objects.requireNonNull(clock, "clock");
		this.meters = meters;
		HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
				.followRedirects(HttpClient.Redirect.NEVER).connectTimeout(config.connectTimeout()).build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
		factory.setReadTimeout(config.readTimeout());
		this.client = RestClient.builder().requestFactory(factory).build();
		this.tokens = new GoogleServiceAccountTokens(key, config.tokenUri(), SCOPE, KEY_FILE, client, clock);
		String base = config.apiBaseUrl().toString();
		while (base.endsWith("/")) {
			base = base.substring(0, base.length() - 1);
		}
		this.decodeUri = URI.create(base + "/v1/" + config.packageName() + ":decodeIntegrityToken");
	}

	Config config() {
		return config;
	}

	@Override
	public String toString() {
		return "GooglePlayIntegrityVerifier[" + config + "]";
	}

	@Override
	public AttestationVerdict verify(Evidence evidence, String expectedNonce) {
		if (evidence == null || !PROVIDER.equals(evidence.provider()) || evidence.token() == null
				|| evidence.token().isBlank() || expectedNonce == null || expectedNonce.isBlank()
				|| !sameNonce(evidence.nonce(), expectedNonce)) {
			return rejected("incomplete");
		}
		String accessToken;
		try {
			accessToken = tokens.accessToken();
		}
		catch (GoogleAccessTokens.Unavailable e) {
			return unavailable(e.reason(), 0);
		}
		Object result;
		try {
			byte[] body = JSON.writeValueAsBytes(Map.of("integrity_token", evidence.token()));
			result = client.post().uri(decodeUri).contentType(MediaType.APPLICATION_JSON)
					.accept(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + accessToken).body(body)
					.exchange((req, res) -> handle(res, expectedNonce));
		}
		catch (RuntimeException e) {
			String reason = GoogleAccessTokens.transportReason(e);
			log.warn("Play Integrity API unreachable ({}, {}); the verdict is unavailable", reason,
					e.getClass().getSimpleName());
			return unavailable(reason, 0);
		}
		if (result instanceof Rejection r) {
			return rejected(r.reason());
		}
		if (result instanceof Integer status) {
			if (status == 401 || status == 403) {
				tokens.invalidate(accessToken);
			}
			return unavailable("http_" + status, status);
		}
		if (result instanceof String malformed) {
			return unavailable(malformed, 200);
		}
		count("valid", "none");
		return AttestationVerdict.valid(clock.instant().plus(VERDICT_VALIDITY));
	}

	/** @return {@code null} when every check holds, a {@link Rejection}, an HTTP status (unavailable) or a reason */
	private Object handle(ClientHttpResponse res, String expectedNonce) throws IOException {
		int status = res.getStatusCode().value();
		String body = GoogleAccessTokens.readBounded(res.getBody());
		if (status == 400) {
			return new Rejection("google_400");
		}
		if (status != 200) {
			return status;
		}
		JsonNode json;
		try {
			json = JSON.readTree(body);
		}
		catch (RuntimeException e) {
			return "unreadable_answer";
		}
		if (json == null || !json.isObject()) {
			return "unreadable_answer";
		}
		Rejection rejection = check(json.path("tokenPayloadExternal"), expectedNonce);
		return rejection == null ? Boolean.TRUE : rejection;
	}

	/** The checks of the class comment, in order; the first failure wins. */
	private Rejection check(JsonNode payload, String expectedNonce) {
		if (!payload.isObject()) {
			return new Rejection("no_payload");
		}
		JsonNode request = payload.path("requestDetails");
		if (!config.packageName().equals(text(request, "requestPackageName"))) {
			return new Rejection("request_package");
		}
		if (!sameNonce(text(request, "nonce"), expectedNonce)) {
			return new Rejection("nonce");
		}
		Long timestamp = millis(request.path("timestampMillis"));
		if (timestamp == null) {
			return new Rejection("timestamp_missing");
		}
		Instant requestedAt = Instant.ofEpochMilli(timestamp);
		Instant now = clock.instant();
		if (requestedAt.isBefore(now.minus(config.nonceTtl()).minus(config.clockSkew()))) {
			return new Rejection("timestamp_stale");
		}
		if (requestedAt.isAfter(now.plus(config.clockSkew()))) {
			return new Rejection("timestamp_future");
		}
		JsonNode app = payload.path("appIntegrity");
		if (!"PLAY_RECOGNIZED".equals(text(app, "appRecognitionVerdict"))) {
			return new Rejection("app_not_recognized");
		}
		if (!config.packageName().equals(text(app, "packageName"))) {
			return new Rejection("app_package");
		}
		if (!allowedCertificate(app.path("certificateSha256Digest"))) {
			return new Rejection("certificate");
		}
		if (!contains(payload.path("deviceIntegrity").path("deviceRecognitionVerdict"), "MEETS_DEVICE_INTEGRITY")) {
			return new Rejection("device_integrity");
		}
		if (config.requireLicensed()
				&& !"LICENSED".equals(text(payload.path("accountDetails"), "appLicensingVerdict"))) {
			return new Rejection("unlicensed");
		}
		return null;
	}

	private boolean allowedCertificate(JsonNode digests) {
		if (!digests.isArray()) {
			return false;
		}
		for (JsonNode d : digests) {
			byte[] digest = d.isString() ? base64(d.asString()) : null;
			if (digest != null) {
				for (byte[] allowed : config.allowedCertificateDigests()) {
					if (MessageDigest.isEqual(digest, allowed)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean contains(JsonNode array, String value) {
		if (!array.isArray()) {
			return false;
		}
		for (JsonNode v : array) {
			if (v.isString() && value.equals(v.asString())) {
				return true;
			}
		}
		return false;
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.path(field);
		return value.isString() ? value.asString() : null;
	}

	/** int64 fields arrive as JSON strings (proto3 JSON); a plain number is accepted too. */
	private static Long millis(JsonNode value) {
		if (value.isIntegralNumber() && value.canConvertToLong()) {
			return value.asLong();
		}
		if (value.isString() && value.asString().matches("[0-9]{1,18}")) {
			return Long.parseLong(value.asString());
		}
		return null;
	}

	// ------------------------------------------------------------------ outcomes

	private AttestationVerdict rejected(String reason) {
		count("rejected", reason);
		log.info("Play Integrity verdict rejected (reason {})", reason);
		return AttestationVerdict.REJECTED;
	}

	private AttestationVerdict unavailable(String reason, int httpStatus) {
		count("unavailable", reason);
		if (httpStatus == 401 || httpStatus == 403 || httpStatus == 404) {
			log.error("Play Integrity API refused our request (HTTP {}): check that the service account of "
					+ "ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE may call the Play Integrity API of the Google Cloud project "
					+ "linked to the app, and ZEKEY_PLAY_INTEGRITY_PACKAGE_NAME", httpStatus);
		}
		else if (httpStatus != 0) {
			log.warn("Play Integrity verdict unavailable (reason {})", reason);
		}
		return AttestationVerdict.UNAVAILABLE;
	}

	private void count(String outcome, String reason) {
		if (meters != null) {
			meters.counter(METER, "outcome", outcome, "reason", reason).increment();
		}
	}
}
