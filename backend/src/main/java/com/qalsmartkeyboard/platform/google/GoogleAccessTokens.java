package com.qalsmartkeyboard.platform.google;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.ClientHttpResponse;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A Google OAuth 2.0 access token source with a cache: the token is kept until {@link #REFRESH_MARGIN} before it
 * expires; one caller refreshes while the others wait for its result (single flight). {@link #invalidate} drops a token
 * the API refused.
 *
 * <p>Any failure is an {@link Unavailable} that carries only a short reason code (no retry here). Nothing logged
 * contains a key, an assertion or an access token; only the HTTP status and Google's {@code error} code (for example
 * {@code invalid_grant}) when it looks like one.
 */
public abstract class GoogleAccessTokens {

	public static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);
	/** Used when Google's answer has no {@code expires_in} (it always sends one). */
	public static final Duration FALLBACK_LIFETIME = Duration.ofMinutes(10);

	private static final Logger log = LoggerFactory.getLogger(GoogleAccessTokens.class);
	static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Pattern OAUTH_ERROR = Pattern.compile("[a-z_]{1,40}");
	private static final int MAX_BODY_BYTES = 64 * 1024;

	/** No token could be obtained; carries only a short reason code (no detail, no stack trace). */
	public static final class Unavailable extends RuntimeException {

		private static final long serialVersionUID = 1L;

		public Unavailable(String reason) {
			super(reason, null, false, false);
		}

		public String reason() {
			return getMessage();
		}
	}

	/** A token and when to refresh it. */
	protected record Token(String value, Instant refreshAt) {

		@Override
		public String toString() {
			return "Token[refreshAt=" + refreshAt + "]";
		}
	}

	private final Clock clock;
	private final String purpose;
	private final ReentrantLock refresh = new ReentrantLock();
	private volatile Token cached;

	/** @param purpose what the token is for, in log lines only (for example "Play Integrity", "Cloud KMS") */
	protected GoogleAccessTokens(Clock clock, String purpose) {
		this.clock = Objects.requireNonNull(clock, "clock");
		this.purpose = Objects.requireNonNull(purpose, "purpose");
	}

	/** A valid access token, cached or freshly obtained. @throws Unavailable when none can be obtained */
	public final String accessToken() {
		Token current = cached;
		if (current != null && clock.instant().isBefore(current.refreshAt())) {
			return current.value();
		}
		refresh.lock();
		try {
			current = cached;
			if (current != null && clock.instant().isBefore(current.refreshAt())) {
				return current.value();
			}
			Token fresh = fetch(clock.instant());
			cached = fresh;
			return fresh.value();
		}
		finally {
			refresh.unlock();
		}
	}

	/** Forgets {@code token} if it is the cached one (the API refused it), so the next call fetches a new one. */
	public final void invalidate(String token) {
		refresh.lock();
		try {
			Token current = cached;
			if (current != null && current.value().equals(token)) {
				cached = null;
			}
		}
		finally {
			refresh.unlock();
		}
	}

	/** Obtains a new token; called by one thread at a time. @throws Unavailable on any failure */
	protected abstract Token fetch(Instant now);

	protected final String purpose() {
		return purpose;
	}

	/**
	 * Reads a token answer ({@code access_token}, {@code expires_in}), the shape of both the OAuth token endpoint and
	 * the metadata server.
	 *
	 * @param endpoint names the endpoint in log lines
	 * @param hint     what to check when it refuses, in log lines (setting names, never values)
	 */
	protected final Token parse(ClientHttpResponse res, Instant now, String endpoint, String hint) throws IOException {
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
			log.warn("{} refused the token request (HTTP {}, error {}): {} calls fail; {}", endpoint, status,
					error != null && OAUTH_ERROR.matcher(error).matches() ? error : "unknown", purpose, hint);
			throw new Unavailable("token_http_" + status);
		}
		String token = json == null ? null : text(json, "access_token");
		if (token == null || token.chars().anyMatch(c -> c <= ' ' || c > '~')) {
			log.warn("{} answered without a usable access token (HTTP {}): {} calls fail", endpoint, status, purpose);
			throw new Unavailable("token_malformed");
		}
		JsonNode expiresIn = json.path("expires_in");
		Duration lifetime = expiresIn.isIntegralNumber() && expiresIn.asLong() > 0
				? Duration.ofSeconds(Math.min(expiresIn.asLong(), Duration.ofDays(1).toSeconds()))
				: FALLBACK_LIFETIME;
		Duration margin = REFRESH_MARGIN.compareTo(lifetime.dividedBy(2)) < 0 ? REFRESH_MARGIN : lifetime.dividedBy(2);
		return new Token(token, now.plus(lifetime).minus(margin));
	}

	/** Logs an unreachable endpoint and returns the {@link Unavailable} to throw. */
	protected final Unavailable unreachable(String endpoint, RuntimeException e) {
		String reason = transportReason(e);
		log.warn("{} unreachable ({}, {}): {} calls fail", endpoint, reason, e.getClass().getSimpleName(), purpose);
		return new Unavailable("token_" + reason);
	}

	/** {@code timeout}, {@code interrupted} (the flag is restored), {@code io_error} or {@code client_error}. */
	public static String transportReason(RuntimeException e) {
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

	/** At most 64 KiB of a response body, as UTF-8. */
	public static String readBounded(InputStream in) throws IOException {
		if (in == null) {
			return "";
		}
		try (in) {
			return new String(in.readNBytes(MAX_BODY_BYTES), StandardCharsets.UTF_8);
		}
	}

	static String text(JsonNode json, String field) {
		JsonNode value = json.path(field);
		return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
	}
}
