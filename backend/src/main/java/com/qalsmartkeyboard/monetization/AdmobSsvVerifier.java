package com.qalsmartkeyboard.monetization;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Verifies Google AdMob rewarded-ad SSV callbacks. The signed bytes are the exact callback query string up to, but not
 * including, {@code &signature=}; decoding or reordering it would invalidate the ECDSA signature. Google's verifier keys
 * are cached for at most 24 hours because they rotate.
 */
@Component
class AdmobSsvVerifier {

	private static final Logger log = LoggerFactory.getLogger(AdmobSsvVerifier.class);
	private static final URI KEYS_URI = URI.create("https://gstatic.com/admob/reward/verifier-keys.json");
	private static final Duration KEY_CACHE_TTL = Duration.ofHours(12);
	/**
	 * Minimum time between two fetches forced by an unknown key id (A2-09): Google may sign with a key that was not
	 * published at the last fetch, and waiting for the 12 h cache would refuse every genuine callback until then. The
	 * limit stops forged key ids from turning each callback into a request to Google.
	 */
	static final Duration FORCED_REFRESH_INTERVAL = Duration.ofMinutes(1);

	/** Source of the verifier-keys JSON document (Google's key server in production). */
	@FunctionalInterface
	interface KeySource {
		String fetch() throws Exception;
	}

	private record ParsedQuery(String signedContent, String signature, long keyId) {
	}


	private final JsonMapper json;
	private final Clock clock;
	private final KeySource keySource;
	private final Map<Long, CachedKey> keys = new ConcurrentHashMap<>();
	private volatile Instant keysFetchedAt = Instant.EPOCH;
	private volatile Instant lastFetchAttemptAt = Instant.EPOCH;

	@Autowired
	AdmobSsvVerifier(JsonMapper json, ObjectProvider<Clock> clock) {
		this(json, clock.getIfAvailable(Clock::systemUTC), googleKeySource());
	}

	AdmobSsvVerifier(JsonMapper json, Clock clock, KeySource keySource) {
		this.json = json;
		this.clock = clock;
		this.keySource = keySource;
	}

	private static KeySource googleKeySource() {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
		return () -> {
			HttpResponse<String> response = http.send(HttpRequest.newBuilder(KEYS_URI).GET()
					.timeout(Duration.ofSeconds(8)).build(), HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() != 200) {
				throw new IllegalStateException("verifier keys HTTP " + response.statusCode());
			}
			return response.body();
		};
	}

	private record CachedKey(PublicKey key, Instant fetchedAt) {
	}

	/** Verifies {@code rawQuery} and returns its decoded parameters. Throws 401 on any cryptographic or shape failure. */
	Map<String, String> verify(String rawQuery) {
		if (rawQuery == null || rawQuery.isBlank()) {
			throw invalid();
		}
		int signatureAt = rawQuery.lastIndexOf("&signature=");
		int prefixLength = 0;
		String encodedSignature;
		String signedContent;
		if (signatureAt >= 0) {
			signedContent = rawQuery.substring(0, signatureAt);
			encodedSignature = rawQuery.substring(signatureAt + "&signature=".length());
		}
		else if (rawQuery.startsWith("signature=")) {
			throw invalid();
		}
		else {
			throw invalid();
		}
		int amp = encodedSignature.indexOf('&');
		if (amp >= 0) {
			encodedSignature = encodedSignature.substring(0, amp);
		}
		Map<String, String> parameters = decode(signedContent);
		// key_id is the final parameter after signature and therefore is not part of the signed bytes. Parse it
		// from the complete raw query, not from signedContent.
		Map<String, String> allParameters = decode(rawQuery);
		String keyIdText = allParameters.get("key_id");
		if (keyIdText == null || encodedSignature.isBlank()) {
			throw invalid();
		}
		final long keyId;
		try {
			keyId = Long.parseLong(keyIdText);
		}
		catch (NumberFormatException e) {
			throw invalid();
		}
		PublicKey key = key(keyId);
		try {
			Signature verifier = Signature.getInstance("SHA256withECDSA");
			verifier.initVerify(key);
			verifier.update(signedContent.getBytes(StandardCharsets.UTF_8));
			byte[] signature = decodeSignature(encodedSignature);
			if (!verifier.verify(signature)) {
				log.warn("AdMob SSV signature verification failed keyId={}", keyId);
				throw invalid();
			}
			parameters.put("key_id", keyIdText);
			parameters.put("signature", URLDecoder.decode(encodedSignature, StandardCharsets.UTF_8));
			return parameters;
		}
		catch (ApiException e) {
			throw e;
		}
		catch (Exception e) {
			log.warn("AdMob SSV verification error keyId={}", keyId, e);
			throw invalid();
		}
	}

	/** Test-only key installation; production keys come solely from Google's key server. */
	void installKeyForTest(long keyId, PublicKey publicKey) {
		keys.put(keyId, new CachedKey(publicKey, clock.instant()));
		keysFetchedAt = clock.instant();
	}

	private PublicKey key(long keyId) {
		CachedKey cached = keys.get(keyId);
		if (cached != null && cached.fetchedAt().plus(KEY_CACHE_TTL).isAfter(clock.instant())) {
			return cached.key();
		}
		// an unknown key id forces a refetch (rate limited); a known but stale key refetches once the cache is old
		refreshKeys(cached == null);
		cached = keys.get(keyId);
		if (cached == null) {
			throw invalid();
		}
		return cached.key();
	}

	private synchronized void refreshKeys(boolean unknownKey) {
		Instant now = clock.instant();
		boolean cacheFresh = keysFetchedAt.plus(KEY_CACHE_TTL).isAfter(now);
		boolean recentlyTried = lastFetchAttemptAt.plus(FORCED_REFRESH_INTERVAL).isAfter(now);
		if (cacheFresh && (!unknownKey || recentlyTried)) {
			return;
		}
		lastFetchAttemptAt = now;
		try {
			JsonNode root = json.readTree(keySource.fetch());
			Map<Long, CachedKey> fresh = new HashMap<>();
			for (JsonNode key : root.path("keys")) {
				long id = key.path("keyId").asLong();
				byte[] der = Base64.getDecoder().decode(key.path("base64").asText());
				PublicKey publicKey = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
				fresh.put(id, new CachedKey(publicKey, clock.instant()));
			}
			if (!fresh.isEmpty()) {
				keys.putAll(fresh);
				keysFetchedAt = clock.instant();
			}
		}
		catch (Exception e) {
			log.warn("Could not refresh AdMob verifier keys", e);
			if (keys.isEmpty()) {
				throw invalid();
			}
		}
	}

	private static Map<String, String> decode(String query) {
		Map<String, String> out = new LinkedHashMap<>();
		for (String pair : query.split("&")) {
			int eq = pair.indexOf('=');
			String name = eq < 0 ? pair : pair.substring(0, eq);
			String value = eq < 0 ? "" : pair.substring(eq + 1);
			out.put(URLDecoder.decode(name, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
		}
		return out;
	}

	private static byte[] decodeSignature(String encoded) {
		try {
			return Base64.getUrlDecoder().decode(encoded);
		}
		catch (IllegalArgumentException ignored) {
			try {
				return Base64.getDecoder().decode(encoded);
			}
			catch (IllegalArgumentException e) {
				throw invalid();
			}
		}
	}

	private static ApiException invalid() {
		return new ApiException(ApiErrorCode.WEBHOOK_SIGNATURE_INVALID, HttpStatus.UNAUTHORIZED, null);
	}
}
