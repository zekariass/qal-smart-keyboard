package com.qalsmartkeyboard.notifications.email;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.ConsoleNotifier;
import com.qalsmartkeyboard.notifications.EmailCodeMessage;
import com.qalsmartkeyboard.notifications.EmailDeliveryException;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** ADR 0033: the ZeptoMail adapter against an in-process WireMock; never calls the real API. */
class ZeptoMailEmailSenderTest {

	static final String TOKEN = "zepto-test-token-do-not-log-Q7x9";
	static final String TO = "someone@example.com";
	static final String SUBJECT = "Your Zekey verification code: 482913";
	static final String BODY = "Your code is 482913.\nIt expires in 15 minutes.\n";

	static WireMockServer server;

	SimpleMeterRegistry meters;

	@BeforeAll
	static void start() {
		server = new WireMockServer(options().dynamicPort().notifier(new ConsoleNotifier(false)));
		server.start();
	}

	@AfterAll
	static void stop() {
		server.stop();
	}

	@BeforeEach
	void reset() {
		server.resetAll();
		meters = new SimpleMeterRegistry();
	}

	ZeptoMailEmailSender sender(String baseUrl, Duration readTimeout) {
		return new ZeptoMailEmailSender(new ZeptoMailEmailSender.Config(URI.create(baseUrl), TOKEN,
				"noreply@mail.example.org", "Zekey", Duration.ofMillis(500), readTimeout), meters);
	}

	ZeptoMailEmailSender sender() {
		return sender(server.baseUrl(), Duration.ofSeconds(2));
	}

	static void stub(ResponseDefinitionBuilder response) {
		server.stubFor(post(urlPathEqualTo("/v1.1/email")).willReturn(response));
	}

	static ResponseDefinitionBuilder json(int status, String body) {
		return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
	}

	double count(String outcome, String code) {
		var c = meters.find(ZeptoMailEmailSender.METER).tags("provider", "zeptomail", "outcome", outcome, "code", code)
				.counter();
		return c == null ? 0 : c.count();
	}

	EmailProviderException failure() {
		return catchThrowableOfType(EmailProviderException.class, () -> sender().send(TO, SUBJECT, BODY));
	}

	@Test
	void sendsTheDocumentedRequest() {
		stub(json(201, "{\"data\":[{\"code\":\"EM_104\",\"message\":\"OK\"}],\"message\":\"OK\",\"request_id\":\"r1\"}"));
		sender().send(TO, SUBJECT, BODY);
		server.verify(1, postRequestedFor(urlPathEqualTo("/v1.1/email"))
				.withHeader("Authorization", equalTo("Zoho-enczapikey " + TOKEN))
				.withHeader("Content-Type", equalTo("application/json")).withHeader("Accept", equalTo("application/json"))
				.withRequestBody(equalToJson("""
						{"from":{"address":"noreply@mail.example.org","name":"Zekey"},
						 "to":[{"email_address":{"address":"someone@example.com"}}],
						 "subject":"Your Zekey verification code: 482913",
						 "textbody":"Your code is 482913.\\nIt expires in 15 minutes.\\n"}""")));
		assertThat(count("accepted", "none")).isEqualTo(1.0);
	}

	@Test
	void anyTwoXxIsSuccessAndTrailingSlashInBaseUrlIsFine() {
		stub(json(200, "{}"));
		sender(server.baseUrl() + "/", Duration.ofSeconds(2)).send(TO, SUBJECT, BODY);
		server.verify(1, postRequestedFor(urlPathEqualTo("/v1.1/email")));
	}

	@Test
	void aPastedAuthorizationPrefixInTheTokenIsTolerated() {
		stub(json(201, "{}"));
		new ZeptoMailEmailSender(new ZeptoMailEmailSender.Config(URI.create(server.baseUrl()),
				"Zoho-enczapikey " + TOKEN, "noreply@mail.example.org", null, null, null), meters).send(TO, SUBJECT,
						BODY);
		server.verify(1, postRequestedFor(urlPathEqualTo("/v1.1/email")).withHeader("Authorization",
				equalTo("Zoho-enczapikey " + TOKEN)));
	}

	@Test
	void badRequestIsPermanentAndKeepsOnlyTheVendorCode() {
		stub(json(400, "{\"error\":{\"code\":\"TM_3301\",\"message\":\"Bad Syntax for someone@example.com\","
				+ "\"details\":[{\"code\":\"SM_101\",\"target\":\"to\"}]}}"));
		EmailProviderException e = failure();
		assertThat(e.transientFailure()).isFalse();
		assertThat(e).hasNoCause().message().doesNotContain("example.com").doesNotContain(TOKEN);
		assertThat(count("permanent", "TM_3301")).isEqualTo(1.0);
	}

	@Test
	void docsSampleErrorShapeIsRecognisedToo() {
		stub(json(400, "{\"data\":{\"error_code\":\"TM_3004\",\"message\":\"Invalid request\"},\"message\":\"error\"}"));
		assertThat(failure().transientFailure()).isFalse();
		assertThat(count("permanent", "TM_3004")).isEqualTo(1.0);
	}

	@ParameterizedTest
	@ValueSource(ints = { 401, 403 })
	void authenticationFailureIsPermanentAndAlerts(int status) {
		stub(json(status, "{\"error\":{\"code\":\"TM_4001\",\"message\":\"Access Denied\"}}"));
		try (CapturedLogs logs = new CapturedLogs()) {
			assertThat(failure().transientFailure()).isFalse();
			assertThat(logs.texts()).anyMatch(t -> t.contains("ZEKEY_ZEPTOMAIL_TOKEN"));
			assertThat(logs.texts()).noneMatch(t -> t.contains(TOKEN) || t.contains("someone@example.com"));
		}
		assertThat(meters.find(ZeptoMailEmailSender.METER).tag("alert", "true").counter().count()).isEqualTo(1.0);
	}

	@ParameterizedTest
	@ValueSource(ints = { 408, 429, 500, 502, 503, 504 })
	void rateLimitAndServerErrorsAreTransient(int status) {
		stub(json(status, "{\"error\":{\"code\":\"TM_5000\",\"message\":\"later\"}}"));
		assertThat(failure().transientFailure()).isTrue();
		assertThat(count("transient", "TM_5000")).isEqualTo(1.0);
	}

	@Test
	void nonJsonErrorBodyIsHandled() {
		stub(aResponse().withStatus(502).withBody("<html>Bad gateway</html>"));
		assertThat(failure().transientFailure()).isTrue();
		assertThat(count("transient", "unknown")).isEqualTo(1.0);
	}

	@Test
	void unexpectedStatusesArePermanent() {
		for (int status : new int[] { 404, 422, 301 }) {
			stub(json(status, "{}"));
			assertThat(failure().transientFailure()).as("HTTP " + status).isFalse();
		}
	}

	@Test
	void timeoutIsTransientWithinTheReadTimeout() {
		stub(json(201, "{}").withFixedDelay(3000));
		long start = System.nanoTime();
		EmailProviderException e = catchThrowableOfType(EmailProviderException.class,
				() -> sender(server.baseUrl(), Duration.ofMillis(300)).send(TO, SUBJECT, BODY));
		assertThat(e.transientFailure()).isTrue();
		assertThat(e).hasNoCause();
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
		assertThat(count("transient", "timeout")).isEqualTo(1.0);
	}

	@Test
	void connectionRefusedIsTransient() throws Exception {
		int port;
		try (ServerSocket s = new ServerSocket(0)) {
			port = s.getLocalPort();
		}
		EmailProviderException e = catchThrowableOfType(EmailProviderException.class,
				() -> sender("http://localhost:" + port, Duration.ofSeconds(1)).send(TO, SUBJECT, BODY));
		assertThat(e.transientFailure()).isTrue();
		assertThat(count("transient", "io_error")).isEqualTo(1.0);
	}

	@Test
	void invalidInputIsRefusedLocallyWithoutACall() {
		for (String[] in : new String[][] { { "not-an-address", SUBJECT, BODY }, { TO, " ", BODY }, { TO, SUBJECT, "" },
				{ null, SUBJECT, BODY } }) {
			EmailProviderException e = catchThrowableOfType(EmailProviderException.class,
					() -> sender().send(in[0], in[1], in[2]));
			assertThat(e.transientFailure()).isFalse();
		}
		server.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void templatedSenderMapsFailuresAndNeverLogsSecrets() {
		EmailCodeMessage message = new EmailCodeMessage(TO, "482913", Duration.ofMinutes(15),
				EmailCodeMessage.Kind.VERIFY_EMAIL);
		try (CapturedLogs logs = new CapturedLogs()) {
			stub(json(201, "{}"));
			new TemplatedEmailCodeSender(sender(), meters).send(message);
			stub(json(429, "{\"error\":{\"code\":\"TM_429\"}}"));
			EmailDeliveryException transientFailure = catchThrowableOfType(EmailDeliveryException.class,
					() -> new TemplatedEmailCodeSender(sender(), meters).send(message));
			assertThat(transientFailure.transientFailure()).isTrue();
			assertThat(transientFailure).message().doesNotContain("482913").doesNotContain("example.com");
			stub(json(400, "{\"error\":{\"code\":\"TM_3301\"}}"));
			assertThat(catchThrowableOfType(EmailDeliveryException.class,
					() -> new TemplatedEmailCodeSender(sender(), meters).send(message)).transientFailure()).isFalse();
			assertThat(logs.texts()).noneMatch(
					t -> t.contains(TOKEN) || t.contains("482913") || t.contains("someone@example.com"));
		}
		assertThat(meters.find("qal.notifications.email.sent").tags("provider", "zeptomail", "outcome", "accepted")
				.counter().count()).isEqualTo(1.0);
		assertThat(meters.find("qal.notifications.email.sent").tags("provider", "zeptomail", "outcome", "failed")
				.counter().count()).isEqualTo(2.0);
	}

	@Test
	void toStringRedactsTheToken() {
		assertThat(sender().toString()).doesNotContain(TOKEN).doesNotContain("noreply@mail.example.org")
				.contains("<redacted>");
	}
}
