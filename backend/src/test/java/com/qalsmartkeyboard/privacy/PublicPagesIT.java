package com.qalsmartkeyboard.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.qalsmartkeyboard.notifications.EmailCodeMessage;
import com.qalsmartkeyboard.notifications.EmailCodeSender;
import com.qalsmartkeyboard.notifications.OtpMessage;
import com.qalsmartkeyboard.notifications.OtpSender;

/**
 * The public web pages ({@link PublicPagesController}) through the real security chain on PostgreSQL 18: each page and
 * asset is served anonymously with its content type and security headers, nothing else of the server became public,
 * and the calls {@code /assets/delete-account.js} makes work end to end from a browser's point of view (no bearer
 * until signed in, no installation id, no {@code ageConfirmed}): phone code, e-mail and password, forgotten password,
 * then read, request and cancel the deletion and sign out. Also what the flow reveals about accounts that do not
 * exist. Not {@code @ContractValidated}: the pages are HTML outside the contract (the API calls are validated by
 * {@code DeletionIT}, {@code OtpIT} and {@code EmailAuthIT}).
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.public-pages.contact-email=privacy@example.com",
		"qal.identity.email.resend-cooldown=0s" })
@AutoConfigureMockMvc
@Testcontainers
class PublicPagesIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	static final String PASSWORD = "bunna and injera 4ever";
	static final String NEW_PASSWORD = "tej and tibs at noon";

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoSpyBean
	OtpSender sms;
	@MockitoSpyBean
	EmailCodeSender mail;

	// ---------------------------------------------------------------- pages

	@ParameterizedTest
	@CsvSource({ "/, Zekey Smart Keyboard", "/support, Help and support", "/privacy, Privacy policy", "/terms, Terms of use",
			"/delete-account, Delete your Zekey account" })
	void pagesAreHtmlWithStrictSecurityHeaders(String path, String heading) throws Exception {
		String body = page(get(path)).andExpect(content().contentType("text/html;charset=UTF-8"))
				.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
		// links to other sites are fine; nothing may be loaded from one
		String loaded = body.replaceAll("<a href=\"https://[^\"<>]+\">", "<a>");
		assertThat(body).startsWith("<!DOCTYPE html>").contains("<h1>" + heading + "</h1>")
				.contains("<a href=\"mailto:privacy@example.com\">privacy@example.com</a>")
				.contains("<link rel=\"stylesheet\" href=\"/assets/site.css\">")
				// placeholders filled, editing notes removed, nothing inline the CSP would block
				.doesNotContain("{{").doesNotContain("<!--").doesNotContain("<style").doesNotContain("style=\"")
				.doesNotContain("http://");
		assertThat(loaded).doesNotContain("https://");
		assertThat(body.replace("<script src=\"/assets/delete-account.js\" defer></script>", "")).doesNotContain("<script");
		// the shared chrome: one h1, the skip link's target, the footer links, never the admin console
		assertThat(body).containsOnlyOnce("<h1>").containsOnlyOnce("<header class=\"site\">")
				.containsOnlyOnce("<footer class=\"site\">").contains("<a class=\"skip\" href=\"#main\">")
				.contains("<main id=\"main\"").contains("<summary>Menu</summary>").contains("href=\"/support\"")
				.contains("href=\"/privacy\"").contains("href=\"/terms\"").contains("href=\"/delete-account\"")
				.contains("<link rel=\"icon\" href=\"/assets/favicon.svg\" type=\"image/svg+xml\">")
				.doesNotContainIgnoringCase("admin.").doesNotContain("href=\"/admin").doesNotContain("Beta");
	}

	@ParameterizedTest
	@ValueSource(strings = { "/support", "/privacy", "/terms" })
	void theNavigationMarksTheCurrentPage(String path) throws Exception {
		String body = page(get(path)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
		assertThat(body).contains("<a href=\"" + path + "\" aria-current=\"page\">");
		for (String other : new String[] { "/support", "/privacy", "/terms" }) {
			if (!other.equals(path)) {
				assertThat(body).doesNotContain("href=\"" + other + "\" aria-current");
			}
		}
	}

	@Test
	void theProductPageLinksToTheStoreListingAndGivesNoPrices() throws Exception {
		String body = page(get("/")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
				.replaceAll("\\s+", " ");
		assertThat(body)
				.contains("<a href=\"https://play.google.com/store/apps/details?id=com.zekeysmartkeyboard.app\">")
				.contains("id=\"features\"").contains("What you type stays on your phone.")
				.contains("<a href=\"/privacy\">Read the full privacy policy</a>")
				.doesNotContain("ETB").doesNotContain("USD").doesNotContain("$");
	}

	@Test
	void theSupportPageAnswersAndGivesTheContactAndTheDeletionPage() throws Exception {
		String body = page(get("/support")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
				.replaceAll("\\s+", " ");
		assertThat(body).contains("id=\"getting-started\"").contains("Which languages can I type in?")
				.contains("<a href=\"/delete-account\">our account deletion page</a>").contains("14 days after you ask")
				.contains("Write to <a href=\"mailto:privacy@example.com\">");
	}

	@Test
	void privacyAndTermsCarryTheTextAndTheServerValues() throws Exception {
		String privacy = page(get("/privacy")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
				.replaceAll("\\s+", " ");
		assertThat(privacy).contains("What you type stays on your phone.")
				.contains("Deletion takes effect after 14 days").contains("deleted automatically after 90 days")
				.contains("<a href=\"/delete-account\">our account deletion page</a>");
		String terms = page(get("/terms")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
				.replaceAll("\\s+", " ");
		assertThat(terms).contains("Check it before you send or rely on it").contains("<strong>Report</strong>")
				.contains("<a href=\"/privacy\">our privacy policy</a>");
	}

	@Test
	void theDeletionPageStatesTheWindowWhatIsKeptAndTheOtherWays() throws Exception {
		String body = page(get("/delete-account")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
				.replaceAll("\\s+", " ");
		assertThat(body).contains("<strong>14 days</strong> after you ask")
				.contains("Settings → Privacy &amp; data → Delete my account")
				.contains("kept for 10 years").contains("up to 7 years")
				.contains("removed automatically after 90 days of no use")
				.contains("This page cannot sign in with Google")
				.contains("<script src=\"/assets/delete-account.js\" defer></script>");
	}

	@ParameterizedTest
	@CsvSource({ "/assets/site.css, text/css;charset=UTF-8", "/assets/delete-account.js, text/javascript;charset=UTF-8",
			"/assets/favicon.svg, image/svg+xml;charset=UTF-8" })
	void assetsHaveTheirTypeAndTheSameHeaders(String path, String type) throws Exception {
		String body = page(get(path)).andExpect(content().contentType(type)).andReturn().getResponse()
				.getContentAsString(StandardCharsets.UTF_8);
		assertThat(body).isNotBlank().doesNotContain("{{contact}}");
	}

	@Test
	void aBearerHeaderIsIgnoredOnThePages() throws Exception {
		page(get("/delete-account").header("Authorization", "Bearer not-a-token"));
		page(get("/privacy").header("Authorization", "Basic dXNlcjpwYXNz"));
	}

	ResultActions page(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
			throws Exception {
		return mvc.perform(request).andExpect(status().isOk())
				.andExpect(header().string("Content-Security-Policy", PublicPagesController.CONTENT_SECURITY_POLICY))
				.andExpect(header().string("X-Frame-Options", "DENY"))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Referrer-Policy", "no-referrer"))
				.andExpect(header().string("Cache-Control", "max-age=300, public"))
				.andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
	}

	// ---------------------------------------------------------------- nothing else became public

	@ParameterizedTest
	@ValueSource(strings = { "/index.html", "/privacy.html", "/privacy/", "/privacy/x", "/terms.html",
			"/delete-account/", "/delete-account.html", "/delete-account.js", "/site.css", "/assets", "/assets/",
			"/assets/other.css", "/assets/site.css.map", "/public-pages/privacy.html", "/public-pages/delete-account.js",
			"/static/privacy.html", "/support/", "/support.html", "/site-header.html", "/assets/favicon.ico",
			"/assets/x.svg", "/favicon.svg", "/public-pages/favicon.svg", "/api/v1/me", "/api/v1/me/deletion-request", "/admin/v1/guest-trial/settings",
			"/actuator/env", "/actuator/info", "/favicon.ico" })
	void otherPathsStillNeedAToken(String path) throws Exception {
		mvc.perform(get(path)).andExpect(status().isUnauthorized())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
	}

	@ParameterizedTest
	@CsvSource({ "POST, /privacy", "PUT, /terms", "DELETE, /delete-account", "PATCH, /assets/site.css",
			"POST, /assets/delete-account.js", "POST, /support", "PUT, /", "DELETE, /assets/favicon.svg" })
	void otherMethodsOnThePagesStillNeedAToken(String method, String path) throws Exception {
		mvc.perform(request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isUnauthorized());
	}

	// ---------------------------------------------------------------- the page's flow: phone

	@Test
	void phoneOwnerSignsInOnThePageRequestsSeesAndCancelsTheDeletion() throws Exception {
		String phone = newPhone();
		String accountId = registerByPhone(phone);

		// the page: start (no installation id), verify without ageConfirmed
		MvcResult signedIn = verifyOnPage(phone).andExpect(status().isOk())
				.andExpect(jsonPath("$.user.id").value(accountId)).andExpect(jsonPath("$.isNewUser").value(false))
				.andExpect(jsonPath("$.user.phoneNumberMasked").isString()).andReturn();
		String token = json(signedIn, "$.accessToken");

		mvc.perform(get("/api/v1/me/deletion-request").header("Authorization", "Bearer " + token))
				.andExpect(status().isNotFound());
		MvcResult requested = mvc.perform(post("/api/v1/me/deletion-request").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":true}")).andExpect(status().isAccepted())
				.andExpect(jsonPath("$.status").value("SCHEDULED")).andReturn();
		Instant purgeAt = Instant.parse(json(requested, "$.scheduledPurgeAt"));
		assertThat(Duration.between(Instant.now(), purgeAt)).isBetween(Duration.ofDays(14).minusMinutes(5),
				Duration.ofDays(14));

		// a second visit to the page shows the pending request (sign-in still works during the window)
		String again = json(verifyOnPage(phone).andExpect(status().isOk()).andReturn(), "$.accessToken");
		MvcResult pending = mvc.perform(get("/api/v1/me/deletion-request").header("Authorization", "Bearer " + again))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SCHEDULED")).andReturn();
		// the stored value is rounded to microseconds, the POST answer has the clock's full precision
		assertThat(Instant.parse(json(pending, "$.scheduledPurgeAt"))).isBetween(purgeAt.minusNanos(1000),
				purgeAt.plusNanos(1000));
		mvc.perform(post("/api/v1/me/deletion-request").header("Authorization", "Bearer " + again)
				.contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":true}")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("DELETION_PENDING"));

		// "Keep my account", then "Sign out"
		mvc.perform(delete("/api/v1/me/deletion-request").header("Authorization", "Bearer " + again))
				.andExpect(status().isNoContent());
		assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE id = ?::uuid", String.class, accountId))
				.isEqualTo("ACTIVE");
		mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + again))
				.andExpect(status().isNoContent());
	}

	@Test
	void aNumberWithoutAnAccountLearnsNothingBeforeTheCodeAndGetsNoAccountAfterIt() throws Exception {
		String known = newPhone();
		registerByPhone(known);
		String unknown = newPhone();

		MvcResult knownStart = start(known).andExpect(status().isAccepted()).andReturn();
		MvcResult unknownStart = start(unknown).andExpect(status().isAccepted()).andReturn();
		// the same answer for both numbers: same members, same code length
		Map<String, Object> a = JsonPath.read(knownStart.getResponse().getContentAsString(), "$");
		Map<String, Object> b = JsonPath.read(unknownStart.getResponse().getContentAsString(), "$");
		assertThat(a.keySet()).isEqualTo(b.keySet());
		assertThat(a.get("codeLength")).isEqualTo(b.get("codeLength"));

		// only the holder of the number, with the right code, learns that it has no account; none is created
		String[] challenge = lastChallenge(unknownStart, unknown);
		mvc.perform(post("/api/v1/auth/otp/verify").with(ip()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"challengeId\":\"" + challenge[0] + "\",\"code\":\"" + challenge[1] + "\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("ageConfirmed"));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE phone_e164 = ?", Integer.class, unknown))
				.isZero();
	}

	// ---------------------------------------------------------------- the page's flow: e-mail

	@Test
	void emailOwnerSignsInWithThePasswordAndRequestsTheDeletion() throws Exception {
		String email = newEmail();
		String accountId = signUpByEmail(email);

		MvcResult signedIn = call("/api/v1/auth/email/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email,
				PASSWORD)).andExpect(status().isOk()).andExpect(jsonPath("$.user.id").value(accountId))
				.andExpect(jsonPath("$.user.email").isString()).andReturn();
		String token = json(signedIn, "$.accessToken");
		mvc.perform(post("/api/v1/me/deletion-request").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":true}")).andExpect(status().isAccepted())
				.andExpect(jsonPath("$.scheduledPurgeAt").isString());
		assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE id = ?::uuid", String.class, accountId))
				.isEqualTo("DELETION_PENDING");
	}

	@Test
	void aForgottenPasswordIsResetWithTheEmailedCodeThenTheDeletionProceeds() throws Exception {
		String email = newEmail();
		signUpByEmail(email);

		// "Forgot your password?": the same 202 for an address without an account
		call("/api/v1/auth/password/forgot", "{\"email\":\"%s\"}".formatted(newEmail())).andExpect(status().isAccepted());
		call("/api/v1/auth/password/forgot", "{\"email\":\"%s\"}".formatted(email)).andExpect(status().isAccepted());
		String code = lastCode(email, EmailCodeMessage.Kind.PASSWORD_RESET);

		call("/api/v1/auth/password/reset", "{\"email\":\"%s\",\"token\":\"%s\",\"newPassword\":\"%s\"}"
				.formatted(email, code, NEW_PASSWORD)).andExpect(status().isNoContent());
		String token = json(call("/api/v1/auth/email/login",
				"{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, NEW_PASSWORD)).andExpect(status().isOk())
				.andReturn(), "$.accessToken");
		mvc.perform(get("/api/v1/me/deletion-request").header("Authorization", "Bearer " + token))
				.andExpect(status().isNotFound());
	}

	@Test
	void aWrongPasswordGivesTheSameAnswerWhetherTheAddressHasAnAccountOrNot() throws Exception {
		String email = newEmail();
		signUpByEmail(email);
		Map<String, Object> known = wrongPassword(email);
		Map<String, Object> unknown = wrongPassword(newEmail());
		assertThat(known).containsEntry("code", "INVALID_CREDENTIALS").isEqualTo(unknown);
	}

	// ---------------------------------------------------------------- helpers

	/** The 401 Problem of a wrong password, without its per-request correlation id. */
	Map<String, Object> wrongPassword(String email) throws Exception {
		MvcResult r = call("/api/v1/auth/email/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email,
				NEW_PASSWORD)).andExpect(status().isUnauthorized()).andReturn();
		Map<String, Object> problem = new java.util.HashMap<>(JsonPath.read(r.getResponse().getContentAsString(), "$"));
		problem.remove("correlationId");
		return problem;
	}

	static String newPhone() {
		return "+2519" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));
	}

	static String newEmail() {
		return "web" + ThreadLocalRandom.current().nextInt(1_000_000_000) + "@example.com";
	}

	static org.springframework.test.web.servlet.request.RequestPostProcessor ip() {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		String ip = "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
		return request -> {
			request.setRemoteAddr(ip);
			return request;
		};
	}

	static String json(MvcResult result, String path) throws Exception {
		return JsonPath.read(result.getResponse().getContentAsString(), path).toString();
	}

	ResultActions call(String path, String body) throws Exception {
		return mvc.perform(post(path).with(ip()).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	/** As the page sends it: the number only (no installation id, no bearer). */
	ResultActions start(String phone) throws Exception {
		// past the per-number resend cooldown of an earlier code
		jdbc.update("UPDATE otp_challenges SET created_at = created_at - interval '61 seconds', "
				+ "expires_at = expires_at - interval '61 seconds' WHERE expires_at > now() + interval '2 minutes'");
		return call("/api/v1/auth/otp/start", "{\"phoneNumber\":\"" + phone + "\",\"channel\":\"SMS\"}");
	}

	/** @return challenge id and the code texted to {@code phone} */
	String[] lastChallenge(MvcResult started, String phone) throws Exception {
		ArgumentCaptor<OtpMessage> captor = ArgumentCaptor.forClass(OtpMessage.class);
		verify(sms, atLeastOnce()).send(captor.capture());
		List<OtpMessage> all = captor.getAllValues();
		for (int i = all.size() - 1; i >= 0; i--) {
			if (all.get(i).phoneE164().equals(phone)) {
				return new String[] { json(started, "$.challengeId"), all.get(i).code() };
			}
		}
		throw new AssertionError("no code sent");
	}

	ResultActions verifyOnPage(String phone) throws Exception {
		String[] challenge = lastChallenge(start(phone).andExpect(status().isAccepted()).andReturn(), phone);
		return call("/api/v1/auth/otp/verify",
				"{\"challengeId\":\"" + challenge[0] + "\",\"code\":\"" + challenge[1] + "\"}");
	}

	/** The account as the app makes it (age confirmed). @return its id */
	String registerByPhone(String phone) throws Exception {
		String[] challenge = lastChallenge(start(phone).andExpect(status().isAccepted()).andReturn(), phone);
		return json(call("/api/v1/auth/otp/verify", "{\"challengeId\":\"" + challenge[0] + "\",\"code\":\""
				+ challenge[1] + "\",\"ageConfirmed\":true}").andExpect(status().isOk())
				.andExpect(jsonPath("$.isNewUser").value(true)).andReturn(), "$.user.id");
	}

	/** The newest code of {@code kind} e-mailed to {@code to}; waits up to 5 s (some e-mails are sent after commit). */
	String lastCode(String to, EmailCodeMessage.Kind kind) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (true) {
			ArgumentCaptor<EmailCodeMessage> captor = ArgumentCaptor.forClass(EmailCodeMessage.class);
			List<EmailCodeMessage> all = List.of();
			try {
				verify(mail, atLeastOnce()).send(captor.capture());
				all = captor.getAllValues().stream().filter(m -> m.to().equalsIgnoreCase(to))
						.filter(m -> m.kind() == kind).toList();
			}
			catch (AssertionError nothingSentYet) {
				// keep waiting
			}
			if (!all.isEmpty()) {
				return all.get(all.size() - 1).code();
			}
			if (System.nanoTime() > deadline) {
				throw new AssertionError("no " + kind + " e-mail sent");
			}
			Thread.sleep(50);
		}
	}

	/** Sign-up with the e-mailed code, as the app does it. @return the account id */
	String signUpByEmail(String email) throws Exception {
		MvcResult registered = call("/api/v1/auth/email/register",
				"{\"email\":\"%s\",\"password\":\"%s\",\"ageConfirmed\":true}".formatted(email, PASSWORD))
				.andExpect(status().isAccepted()).andReturn();
		return json(call("/api/v1/auth/email/verify", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(
				json(registered, "$.challengeId"), lastCode(email, EmailCodeMessage.Kind.SIGN_UP)))
				.andExpect(status().isOk()).andReturn(), "$.user.id");
	}
}
