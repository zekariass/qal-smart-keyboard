package com.qalsmartkeyboard.notifications.email;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Production e-mail adapter for ZeptoMail, Zoho's transactional e-mail API ({@code qal.notifications.email.provider=
 * zeptomail}, ADR 0033; chosen by the owner on 2026-12-24). One call per message:
 * {@code POST {baseUrl}/v1.1/email} with {@code Authorization: Zoho-enczapikey <send-mail-token>} and
 * {@code {"from":{"address","name"},"to":[{"email_address":{"address"}}],"subject","textbody"}}; success is 201.
 * <ul>
 * <li>RestClient on a JDK {@link HttpClient} (HTTP/1.1, no redirects), connect and read timeouts from configuration.
 * No retry here (the identity flow offers "send a new code" after a cooldown, a blind retry could mail the code
 * twice). A failure is an {@link EmailProviderException}: transient for 408, 429, 5xx, timeouts and connection errors,
 * permanent for other statuses and an unreadable success body.</li>
 * <li>Plain-text body only: no HTML, no open or click tracking (the request sets none; make sure tracking is also off
 * on the Mail Agent in the ZeptoMail console).</li>
 * <li>Nothing logged here contains the token, the address, the subject or the body. Error bodies are read (bounded)
 * only to extract {@code error.code} (e.g. {@code TM_3201}), which is logged and used as a metric tag when it looks like
 * a vendor code; the vendor's message text is dropped because it can echo the recipient.</li>
 * <li>Counts {@code qal.notifications.email.provider.responses{provider,outcome,code,alert}} (the per-message
 * {@code qal.notifications.email.sent} counter is kept by {@link TemplatedEmailCodeSender}).</li>
 * </ul>
 */
final class ZeptoMailEmailSender implements EmailSender {

	static final String ID = "zeptomail";
	static final String SEND_PATH = "/v1.1/email";
	static final String METER = "qal.notifications.email.provider.responses";
	static final String TOKEN_PREFIX = "Zoho-enczapikey";

	private static final Logger log = LoggerFactory.getLogger(ZeptoMailEmailSender.class);
	private static final Pattern VENDOR_CODE = Pattern.compile("[A-Za-z0-9_.-]{1,40}");
	private static final int MAX_BODY_BYTES = 16 * 1024;
	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** Validated settings; every problem is an {@link IllegalStateException} that names the property and env var. */
	record Config(URI baseUrl, String token, String fromAddress, String fromName, Duration connectTimeout,
			Duration readTimeout) {

		Config {
			if (token == null || token.isBlank()) {
				throw new IllegalStateException("qal.notifications.email.zeptomail.token is not set (env "
						+ "ZEKEY_ZEPTOMAIL_TOKEN); it is required when qal.notifications.email.provider=zeptomail");
			}
			token = token.strip();
			if (token.regionMatches(true, 0, TOKEN_PREFIX, 0, TOKEN_PREFIX.length())) {
				token = token.substring(TOKEN_PREFIX.length()).strip();
			}
			if (token.isEmpty() || token.chars().anyMatch(c -> c <= ' ' || c > '~')) {
				throw new IllegalStateException("qal.notifications.email.zeptomail.token is not a valid Send Mail "
						+ "token (env ZEKEY_ZEPTOMAIL_TOKEN)");
			}
			if (fromAddress == null || fromAddress.isBlank()) {
				throw new IllegalStateException("qal.notifications.email.zeptomail.from-address is not set (env "
						+ "ZEKEY_EMAIL_FROM_ADDRESS); it is required when qal.notifications.email.provider=zeptomail");
			}
			fromAddress = fromAddress.strip();
			int at = fromAddress.indexOf('@');
			if (at < 1 || at != fromAddress.lastIndexOf('@') || at == fromAddress.length() - 1
					|| fromAddress.chars().anyMatch(Character::isWhitespace)) {
				throw new IllegalStateException("qal.notifications.email.zeptomail.from-address is not an e-mail "
						+ "address (env ZEKEY_EMAIL_FROM_ADDRESS)");
			}
			fromName = fromName == null || fromName.isBlank() ? "Zekey" : fromName.strip();
			Objects.requireNonNull(baseUrl, "baseUrl");
			connectTimeout = positiveOr(connectTimeout, Duration.ofSeconds(2));
			readTimeout = positiveOr(readTimeout, Duration.ofSeconds(10));
		}

		private static Duration positiveOr(Duration d, Duration fallback) {
			return d == null || d.isZero() || d.isNegative() ? fallback : d;
		}

		@Override
		public String toString() {
			return "Config[baseUrl=" + baseUrl + ", token=<redacted>, fromAddress=" + EmailMask.mask(fromAddress)
					+ ", fromName=" + fromName + ", connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout
					+ "]";
		}
	}

	private final Config config;
	private final MeterRegistry meters;
	private final RestClient client;

	ZeptoMailEmailSender(Config config, MeterRegistry meters) {
		this.config = Objects.requireNonNull(config, "config");
		this.meters = meters;
		HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
				.followRedirects(HttpClient.Redirect.NEVER).connectTimeout(config.connectTimeout()).build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
		factory.setReadTimeout(config.readTimeout());
		String base = config.baseUrl().toString();
		while (base.endsWith("/")) {
			base = base.substring(0, base.length() - 1);
		}
		this.client = RestClient.builder().requestFactory(factory).baseUrl(base).build();
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String toString() {
		return "ZeptoMailEmailSender[" + config + "]";
	}

	@Override
	public void send(String to, String subject, String textBody) {
		if (to == null || to.isBlank() || to.indexOf('@') < 1 || subject == null || subject.isBlank()
				|| textBody == null || textBody.isBlank()) {
			throw failure("local_reject", 0, false, false);
		}
		Map<String, Object> from = new LinkedHashMap<>();
		from.put("address", config.fromAddress());
		from.put("name", config.fromName());
		Map<String, Object> request = new LinkedHashMap<>();
		request.put("from", from);
		request.put("to", List.of(Map.of("email_address", Map.of("address", to))));
		request.put("subject", subject);
		request.put("textbody", textBody);
		try {
			byte[] json = JSON.writeValueAsBytes(request);
			client.post().uri(SEND_PATH).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
					.header("Authorization", TOKEN_PREFIX + " " + config.token()).body(json)
					.exchange((req, res) -> handle(res));
		}
		catch (EmailProviderException e) {
			throw e;
		}
		catch (RuntimeException e) {
			throw transportFailure(e);
		}
		count("accepted", "none", false);
	}

	// ------------------------------------------------------------------ responses

	private Void handle(ClientHttpResponse res) throws IOException {
		int status = res.getStatusCode().value();
		if (status >= 200 && status < 300) {
			// Drain (bounded); the body only carries the vendor request id, which we do not need.
			readBounded(res.getBody());
			return null;
		}
		String code = vendorCode(readBounded(res.getBody()));
		if (status == 401 || status == 403) {
			throw failure(code, status, false, true);
		}
		if (status == 408 || status == 429 || status >= 500) {
			throw failure(code, status, true, false);
		}
		// 3xx (redirects are not followed: wrong base URL), 404 (wrong path or region) or another 4xx: rejected request
		// (invalid sender domain, unverified Mail Agent, blocked recipient, malformed body, ...)
		throw failure(code, status, false, status != 400 && status != 422);
	}

	/** Only the vendor error code, and only when it looks like one. */
	private static String vendorCode(String body) {
		try {
			JsonNode json = JSON.readTree(body);
			if (json != null) {
				// {"error":{"code":"TM_3201",...}} (seen in the field) or {"data":{"error_code":"TM_3004",...}} (docs sample)
				for (JsonNode code : new JsonNode[] { json.path("error").path("code"),
						json.path("data").path("error_code") }) {
					if (code.isString() && VENDOR_CODE.matcher(code.asString()).matches()) {
						return code.asString();
					}
				}
			}
		}
		catch (RuntimeException e) {
			// not JSON (a proxy's HTML page, an empty body)
		}
		return "unknown";
	}

	/** Classifies by walking the cause chain; the original exception is dropped so no URL or body detail escapes. */
	private EmailProviderException transportFailure(RuntimeException e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof InterruptedException) {
				Thread.currentThread().interrupt();
				return failure("interrupted", 0, true, false);
			}
			if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
				return failure("timeout", 0, true, false);
			}
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof IOException) {
				return failure("io_error", 0, true, false);
			}
		}
		return failure("client_error", 0, false, true);
	}

	// ------------------------------------------------------------------ logging and metrics

	private EmailProviderException failure(String code, int httpStatus, boolean transientFailure, boolean alert) {
		count(transientFailure ? "transient" : "permanent", code, alert);
		String status = httpStatus == 0 ? "none" : Integer.toString(httpStatus);
		if (alert) {
			log.error("ZeptoMail did not accept a message ({} failure, code {}, HTTP {}): check "
					+ "ZEKEY_ZEPTOMAIL_TOKEN, that the token's Mail Agent is in the data center of the base URL, and "
					+ "that the from-address domain is verified in ZeptoMail", transientFailure ? "transient" : "permanent",
					code, status);
		}
		else {
			log.warn("ZeptoMail did not accept a message ({} failure, code {}, HTTP {})",
					transientFailure ? "transient" : "permanent", code, status);
		}
		return new EmailProviderException("ZeptoMail did not accept the message", transientFailure);
	}

	private void count(String outcome, String code, boolean alert) {
		if (meters != null) {
			meters.counter(METER, "provider", ID, "outcome", outcome, "code", code, "alert", Boolean.toString(alert))
					.increment();
		}
	}

	private static String readBounded(InputStream in) throws IOException {
		if (in == null) {
			return "";
		}
		try (in) {
			return new String(in.readNBytes(MAX_BODY_BYTES), StandardCharsets.UTF_8);
		}
	}
}
