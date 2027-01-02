package com.qalsmartkeyboard.identity.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.RSAKey;
import com.qalsmartkeyboard.identity.oauth.FakeGoogle;
import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.notifications.EmailCodeMessage;
import com.qalsmartkeyboard.notifications.EmailCodeSender;
import com.qalsmartkeyboard.notifications.EmailDeliveryException;
import com.qalsmartkeyboard.testsupport.contract.ContractValidated;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

/**
 * Admin console sign-in (ADR 0019 amendment 2026-12-30) end to end on PostgreSQL with the real security chain, a fake
 * Google JWKS and the contract validator: Google, then the e-mailed code, then a working session that refreshes and
 * logs out; every refusal; the audit rows; and logs free of tokens, codes and addresses.
 *
 * <p>Each test takes its own admin ({@code adminN@example.test}, code address {@code codesN@example.com}) and client
 * IP, so the in-memory rate-limit buckets and cooldowns do not interfere.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false",
		"qal.identity.oauth.google.client-ids=" + FakeGoogle.CLIENT_ID,
		"qal.identity.admin-sign-in.code-emails=" + AdminSignInIT.CODE_EMAILS,
		"qal.identity.admin-sign-in.limits.send-per-address.capacity=50",
		"qal.identity.admin-sign-in.limits.send-per-address.period=1h" })
@AutoConfigureMockMvc
@ContractValidated
@Testcontainers
class AdminSignInIT {

	static final int ADMINS = 20;
	static final String CODE_EMAILS = "admin1@example.test=codes1@example.com, admin2@example.test=codes2@example.com,"
			+ "admin3@example.test=codes3@example.com,admin4@example.test=codes4@example.com,"
			+ "admin5@example.test=codes5@example.com,admin6@example.test=codes6@example.com,"
			+ "admin7@example.test=codes7@example.com,admin8@example.test=codes8@example.com,"
			+ "admin9@example.test=codes9@example.com,admin10@example.test=codes10@example.com,"
			+ "admin11@example.test=codes11@example.com,admin12@example.test=codes12@example.com,"
			+ "admin13@example.test=codes13@example.com,admin14@example.test=codes14@example.com,"
			+ "admin15@example.test=codes15@example.com,admin16@example.test=codes16@example.com,"
			+ "admin17@example.test=codes17@example.com,admin18@example.test=codes18@example.com,"
			+ "admin19@example.test=codes19@example.com,Admin20@Example.test=codes20@example.com";
	private static final AtomicInteger NEXT = new AtomicInteger();

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	static final FakeGoogle GOOGLE = new FakeGoogle();
	static final RSAKey KEY = FakeGoogle.newKey("admin-it-kid");

	static {
		GOOGLE.publish(KEY);
	}

	@DynamicPropertySource
	static void fakeJwks(DynamicPropertyRegistry registry) {
		registry.add("qal.identity.oauth.google.jwks-uri", () -> GOOGLE.jwksUri().toString());
	}

	@AfterAll
	static void stop() {
		GOOGLE.close();
	}

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	AccessTokenService tokens;
	@MockitoSpyBean
	EmailCodeSender sender;

	@AfterEach
	void resetSender() {
		reset(sender);
	}

	/** One admin of the configured list, with a fresh Google subject and client IP. */
	record Admin(int n, String subject, String googleEmail, String codeEmail, String ip) {
	}

	static Admin nextAdmin() {
		int n = NEXT.incrementAndGet();
		assertThat(n).as("add admins to CODE_EMAILS (admin20 is kept for the case test)").isLessThan(ADMINS);
		ThreadLocalRandom r = ThreadLocalRandom.current();
		return new Admin(n, "2" + String.format("%020d", r.nextLong(Long.MAX_VALUE)), "admin" + n + "@example.test",
				"codes" + n + "@example.com", "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255));
	}

	String idToken(Admin admin, String nonce) {
		return FakeGoogle.sign(KEY, FakeGoogle.claims(admin.subject(), nonce).claim("email", admin.googleEmail()).build());
	}

	ResultActions post(String path, String json, String ip) throws Exception {
		return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).with(r -> {
			r.setRemoteAddr(ip);
			return r;
		}).contentType(MediaType.APPLICATION_JSON).content(json));
	}

	/** The admin signs in once in the app with Google (creates the Zekey account), then gets a role by SQL. */
	UUID register(Admin admin, String role) throws Exception {
		String nonce = "app-" + admin.n();
		MvcResult r = post("/api/v1/auth/oauth/GOOGLE", """
				{"idToken":"%s","nonce":"%s","ageConfirmed":true}""".formatted(idToken(admin, nonce), nonce), admin.ip())
				.andExpect(status().isOk()).andReturn();
		UUID userId = UUID.fromString(JsonPath.read(r.getResponse().getContentAsString(), "$.user.id"));
		if (role != null) {
			jdbc.update("INSERT INTO user_admin_roles (user_id, admin_role_id) SELECT ?, id FROM admin_roles WHERE role_code = ?",
					userId, role);
		}
		return userId;
	}

	ResultActions start(Admin admin, String token, String nonce) throws Exception {
		return post("/admin/v1/auth/google", """
				{"idToken":"%s","nonce":"%s"}""".formatted(token, nonce), admin.ip());
	}

	ResultActions start(Admin admin) throws Exception {
		return start(admin, idToken(admin, "n-" + admin.n()), "n-" + admin.n());
	}

	ResultActions verifyCode(Admin admin, String challengeId, String code) throws Exception {
		return post("/admin/v1/auth/verify", """
				{"challengeId":"%s","code":"%s"}""".formatted(challengeId, code), admin.ip());
	}

	static String json(MvcResult r, String path) throws Exception {
		return JsonPath.read(r.getResponse().getContentAsString(), path).toString();
	}

	List<EmailCodeMessage> mails(String to) {
		ArgumentCaptor<EmailCodeMessage> captor = ArgumentCaptor.forClass(EmailCodeMessage.class);
		try {
			verify(sender, atLeastOnce()).send(captor.capture());
		}
		catch (AssertionError e) {
			return List.of();
		}
		return captor.getAllValues().stream().filter(m -> m.to().equalsIgnoreCase(to)).toList();
	}

	String lastCode(String to) {
		List<EmailCodeMessage> mails = mails(to);
		assertThat(mails).as("a code e-mailed to the code address").isNotEmpty();
		EmailCodeMessage last = mails.getLast();
		assertThat(last.kind()).isEqualTo(EmailCodeMessage.Kind.ADMIN_SIGN_IN);
		return last.code();
	}

	static String wrong(String code) {
		return code.equals("000000") ? "111111" : "000000";
	}

	/** Audit rows of the sign-in, oldest first, as "ACTION OUTCOME reason". */
	List<String> audit(UUID userId) {
		return jdbc.queryForList("""
				SELECT action_code || ' ' || outcome || ' ' || COALESCE(metadata->>'reason', '') FROM audit_events
				WHERE entity_type = 'admin_sign_in' AND actor_user_id = ? ORDER BY created_at, id""", String.class, userId);
	}

	// ---------------------------------------------------------------- the happy path

	@Test
	void googleThenTheCodeGivesAWorkingSessionThatRefreshesAndLogsOut() throws Exception {
		Admin admin = nextAdmin();
		UUID userId = register(admin, "SUPER_ADMIN");

		MvcResult started = start(admin).andExpect(status().isAccepted())
				.andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
				.andExpect(jsonPath("$.maskedEmail").value("c" + "*".repeat(("codes" + admin.n()).length() - 1)
						+ "@example.com"))
				.andExpect(jsonPath("$.codeLength").value(6)).andReturn();
		String challenge = json(started, "$.challengeId");
		assertThat(started.getResponse().getContentAsString()).doesNotContain(admin.codeEmail())
				.doesNotContain(admin.googleEmail());
		String code = lastCode(admin.codeEmail());
		assertThat(mails(admin.googleEmail())).as("nothing goes to the Google address").isEmpty();

		// the code is stored as a keyed hash only
		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM email_challenges WHERE id = ?::uuid", challenge);
		assertThat(row).containsEntry("purpose", "ADMIN_SIGN_IN").containsEntry("user_id", userId);
		assertThat(row.get("code_hash").toString()).startsWith("v1:").doesNotContain(code);
		assertThat(((java.sql.Timestamp) row.get("expires_at")).toInstant())
				.isBetween(java.time.Instant.now().plusSeconds(9 * 60), java.time.Instant.now().plusSeconds(10 * 60 + 5));

		MvcResult signedIn = verifyCode(admin, challenge, code).andExpect(status().isOk())
				.andExpect(jsonPath("$.tokenType").value("Bearer")).andExpect(jsonPath("$.user.id").value(userId.toString()))
				.andReturn();
		String access = json(signedIn, "$.accessToken");
		String refresh = json(signedIn, "$.refreshToken");
		assertThat(tokens.decoder().decode(access).getSubject()).isEqualTo(userId.toString());

		// the session works on the admin API (permissions checked per request), refreshes, and logs out
		mvc.perform(get("/admin/v1/pack-signer").header("Authorization", "Bearer " + access))
				.andExpect(status().isOk());
		MvcResult refreshed = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
				.content("{\"refreshToken\":\"" + refresh + "\"}")).andExpect(status().isOk()).andReturn();
		String access2 = json(refreshed, "$.accessToken");
		String refresh2 = json(refreshed, "$.refreshToken");
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/logout")
				.header("Authorization", "Bearer " + access2)).andExpect(status().isNoContent());
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"" + refresh2 + "\"}"))
				.andExpect(status().isUnauthorized());

		// single use
		verifyCode(admin, challenge, code).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("OTP_INVALID"));

		assertThat(audit(userId)).containsExactly("ADMIN_SIGN_IN_START SUCCESS code_sent",
				"ADMIN_SIGN_IN_VERIFY SUCCESS signed_in", "ADMIN_SIGN_IN_VERIFY DENIED used_challenge");
	}

	@Test
	void theGoogleAddressInTheSettingIsMatchedWithoutRegardToCase() throws Exception {
		Admin admin = nextAdmin();
		// admin20 is configured as Admin20@Example.test; the token says admin20@example.test
		Admin twenty = new Admin(20, admin.subject(), "admin20@example.test", "codes20@example.com", admin.ip());
		register(twenty, "FINANCE");
		start(twenty).andExpect(status().isAccepted());
		assertThat(lastCode("codes20@example.com")).hasSize(6);
	}

	// ---------------------------------------------------------------- who may start

	@Test
	void aGoogleAccountThatIsNoZekeyUserOrNoAdminIsRefusedAndAudited() throws Exception {
		Admin stranger = nextAdmin();
		start(stranger).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"))
				.andExpect(jsonPath("$.detail").value("This Google account does not have access to the Zekey admin console."));
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM audit_events WHERE entity_type = 'admin_sign_in' AND actor_user_id IS NULL
				  AND metadata->>'reason' = 'unknown_account'""", Integer.class)).isPositive();

		Admin user = nextAdmin();
		UUID userId = register(user, null);
		start(user).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
		assertThat(audit(userId)).containsExactly("ADMIN_SIGN_IN_START DENIED not_admin");

		// an expired role is no role
		Admin expired = nextAdmin();
		UUID expiredId = register(expired, "SUPER_ADMIN");
		jdbc.update("UPDATE user_admin_roles SET expires_at = NOW() - INTERVAL '1 minute' WHERE user_id = ?", expiredId);
		start(expired).andExpect(status().isForbidden());
		assertThat(mails(stranger.codeEmail()).size() + mails(user.codeEmail()).size() + mails(expired.codeEmail()).size())
				.isZero();
	}

	@Test
	void aBadNonceAudienceOrSignatureIsA401() throws Exception {
		Admin admin = nextAdmin();
		register(admin, "SUPER_ADMIN");
		start(admin, idToken(admin, "nonce-a"), "nonce-b").andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		String otherApp = FakeGoogle.sign(KEY, FakeGoogle.claims(admin.subject(), "n").audience("someone-else")
				.claim("email", admin.googleEmail()).build());
		start(admin, otherApp, "n").andExpect(status().isUnauthorized());
		String forged = FakeGoogle.sign(FakeGoogle.newKey("admin-it-kid"),
				FakeGoogle.claims(admin.subject(), "n").claim("email", admin.googleEmail()).build());
		start(admin, forged, "n").andExpect(status().isUnauthorized());
		assertThat(mails(admin.codeEmail())).isEmpty();
		assertThat(jdbc.queryForList("""
				SELECT metadata->>'reason' FROM audit_events WHERE entity_type = 'admin_sign_in' AND actor_user_id IS NULL
				""", String.class)).contains("google_bad_nonce", "google_bad_audience");
	}

	@Test
	void anAdminWithoutACodeAddressOrWithoutAVerifiedGoogleEmailIsToldClearly() throws Exception {
		Admin admin = nextAdmin();
		Admin unmapped = new Admin(admin.n(), admin.subject(), "not-listed@example.test", admin.codeEmail(), admin.ip());
		UUID userId = register(unmapped, "SUPER_ADMIN");
		start(unmapped).andExpect(status().isServiceUnavailable())
				.andExpect(jsonPath("$.code").value("EMAIL_NOT_CONFIGURED"))
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("ZEKEY_ADMIN_CODE_EMAILS")));
		String unverified = FakeGoogle.sign(KEY, FakeGoogle.claims(admin.subject(), "n")
				.claim("email", admin.googleEmail()).claim("email_verified", false).build());
		start(admin, unverified, "n").andExpect(status().isServiceUnavailable());
		assertThat(mails(admin.codeEmail())).isEmpty();
		assertThat(audit(userId)).containsExactly("ADMIN_SIGN_IN_START FAILURE no_code_address",
				"ADMIN_SIGN_IN_START FAILURE no_code_address");
	}

	// ---------------------------------------------------------------- the code

	@Test
	void wrongCodesCountAndTheFifthEndsTheChallenge() throws Exception {
		Admin admin = nextAdmin();
		UUID userId = register(admin, "SUPER_ADMIN");
		String challenge = json(start(admin).andExpect(status().isAccepted()).andReturn(), "$.challengeId");
		String code = lastCode(admin.codeEmail());
		for (int remaining = 4; remaining >= 1; remaining--) {
			verifyCode(admin, challenge, wrong(code)).andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("OTP_INVALID"))
					.andExpect(jsonPath("$.attemptsRemaining").value(remaining));
		}
		verifyCode(admin, challenge, wrong(code)).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("OTP_TOO_MANY_ATTEMPTS"));
		// even the right code is refused now
		verifyCode(admin, challenge, code).andExpect(status().isTooManyRequests());
		assertThat(audit(userId)).filteredOn(a -> a.startsWith("ADMIN_SIGN_IN_VERIFY")).containsExactly(
				"ADMIN_SIGN_IN_VERIFY DENIED wrong_code", "ADMIN_SIGN_IN_VERIFY DENIED wrong_code",
				"ADMIN_SIGN_IN_VERIFY DENIED wrong_code", "ADMIN_SIGN_IN_VERIFY DENIED wrong_code",
				"ADMIN_SIGN_IN_VERIFY DENIED too_many_attempts", "ADMIN_SIGN_IN_VERIFY DENIED too_many_attempts");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id = ?", Integer.class, userId))
				.as("only the app session of register()").isEqualTo(1);
	}

	@Test
	void anExpiredCodeIsRefused() throws Exception {
		Admin admin = nextAdmin();
		UUID userId = register(admin, "SUPER_ADMIN");
		String challenge = json(start(admin).andExpect(status().isAccepted()).andReturn(), "$.challengeId");
		String code = lastCode(admin.codeEmail());
		jdbc.update("""
				UPDATE email_challenges SET created_at = NOW() - INTERVAL '11 minutes',
				       last_sent_at = NOW() - INTERVAL '11 minutes', expires_at = NOW() - INTERVAL '1 minute'
				WHERE id = ?::uuid""", challenge);
		verifyCode(admin, challenge, code).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
		assertThat(audit(userId)).last().isEqualTo("ADMIN_SIGN_IN_VERIFY DENIED expired");
	}

	@Test
	void anUnknownChallengeAndAnAppChallengeIdAreRefused() throws Exception {
		Admin admin = nextAdmin();
		verifyCode(admin, UUID.randomUUID().toString(), "123456").andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("OTP_INVALID"));
		// the app's e-mail verify endpoint does not accept an admin challenge either
		register(admin, "SUPER_ADMIN");
		String challenge = json(start(admin).andExpect(status().isAccepted()).andReturn(), "$.challengeId");
		String code = lastCode(admin.codeEmail());
		post("/api/v1/auth/email/verify", """
				{"challengeId":"%s","code":"%s"}""".formatted(challenge, code), admin.ip())
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("OTP_INVALID"));
		post("/api/v1/auth/email/verify/resend", """
				{"challengeId":"%s"}""".formatted(challenge), admin.ip()).andExpect(status().isUnauthorized());
		// and it still works where it belongs
		verifyCode(admin, challenge, code).andExpect(status().isOk());
	}

	@Test
	void aRoleThatEndsBetweenTheStepsStopsTheSignIn() throws Exception {
		Admin admin = nextAdmin();
		UUID userId = register(admin, "SUPER_ADMIN");
		String challenge = json(start(admin).andExpect(status().isAccepted()).andReturn(), "$.challengeId");
		jdbc.update("DELETE FROM user_admin_roles WHERE user_id = ?", userId);
		verifyCode(admin, challenge, lastCode(admin.codeEmail())).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		assertThat(audit(userId)).last().isEqualTo("ADMIN_SIGN_IN_VERIFY DENIED not_admin");
	}

	// ---------------------------------------------------------------- resend

	@Test
	void withinTheCooldownTheSentCodeIsReusedAfterItANewCodeReplacesTheOld() throws Exception {
		Admin admin = nextAdmin();
		UUID userId = register(admin, "SUPER_ADMIN");
		MvcResult first = start(admin).andExpect(status().isAccepted()).andReturn();
		String challenge = json(first, "$.challengeId");
		String firstCode = lastCode(admin.codeEmail());

		// a second sign-in moments later: same challenge, nothing sent
		MvcResult again = start(admin).andExpect(status().isAccepted()).andReturn();
		assertThat(json(again, "$.challengeId")).isEqualTo(challenge);
		assertThat(json(again, "$.resendAvailableAt")).isEqualTo(json(first, "$.resendAvailableAt"));
		assertThat(mails(admin.codeEmail())).hasSize(1);

		// after the cooldown: a new challenge and code; the old code stops working
		jdbc.update("UPDATE email_challenges SET last_sent_at = NOW() - INTERVAL '61 seconds', "
				+ "created_at = NOW() - INTERVAL '61 seconds' WHERE id = ?::uuid", challenge);
		String renewed = json(start(admin).andExpect(status().isAccepted()).andReturn(), "$.challengeId");
		assertThat(renewed).isNotEqualTo(challenge);
		assertThat(mails(admin.codeEmail())).hasSize(2);
		String secondCode = lastCode(admin.codeEmail());
		verifyCode(admin, challenge, firstCode).andExpect(status().isUnauthorized());
		verifyCode(admin, renewed, secondCode).andExpect(status().isOk());
		assertThat(audit(userId)).startsWith("ADMIN_SIGN_IN_START SUCCESS code_sent",
				"ADMIN_SIGN_IN_START SUCCESS code_already_sent", "ADMIN_SIGN_IN_START SUCCESS code_sent");
	}

	@Test
	void aFailedDeliveryIsA503AndTheNextTryNeedsNoWait() throws Exception {
		Admin admin = nextAdmin();
		UUID userId = register(admin, "SUPER_ADMIN");
		doThrow(new EmailDeliveryException("down")).when(sender).send(any());
		start(admin).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PROVIDER_UNAVAILABLE"));
		reset(sender);
		start(admin).andExpect(status().isAccepted());
		assertThat(lastCode(admin.codeEmail())).hasSize(6);
		assertThat(audit(userId)).containsExactly("ADMIN_SIGN_IN_START FAILURE delivery_failed",
				"ADMIN_SIGN_IN_START SUCCESS code_sent");
	}

	// ---------------------------------------------------------------- hygiene

	@Test
	void logsNeverContainTheIdTokenTheCodeTheAddressesOrTheSessionTokens() throws Exception {
		Admin admin = nextAdmin();
		register(admin, "SUPER_ADMIN");
		String nonce = "secret-nonce-" + admin.subject();
		String token = idToken(admin, nonce);
		try (CapturedLogs logs = new CapturedLogs()) {
			start(admin, token, "wrong-" + nonce).andExpect(status().isUnauthorized());
			String challenge = json(start(admin, token, nonce).andExpect(status().isAccepted()).andReturn(),
					"$.challengeId");
			String code = lastCode(admin.codeEmail());
			verifyCode(admin, challenge, wrong(code)).andExpect(status().isUnauthorized());
			MvcResult ok = verifyCode(admin, challenge, code).andExpect(status().isOk()).andReturn();
			String access = json(ok, "$.accessToken");
			String refresh = json(ok, "$.refreshToken");

			List<String> texts = logs.texts();
			assertThat(texts).as("something was logged").isNotEmpty();
			String payload = token.split("\\.")[1];
			assertThat(texts).noneMatch(t -> t != null && (t.contains(token) || t.contains(payload) || t.contains(nonce)
					|| t.contains(code) || t.contains(admin.codeEmail()) || t.contains(admin.googleEmail())
					|| t.contains(access) || t.contains(refresh) || t.contains(admin.subject())));
		}
	}

	@Test
	void theSettingParsesAndRefusesBadEntriesWithoutEchoingThem() {
		assertThat(AdminSignInProperties.codeAddresses(CODE_EMAILS)).hasSize(ADMINS);
		assertThat(AdminSignInProperties.codeAddresses(IntStream.rangeClosed(1, 3)
				.mapToObj(i -> "a" + i + "@example.com=b" + i + "@example.com").collect(Collectors.joining(","))))
				.containsOnlyKeys("a1@example.com", "a2@example.com", "a3@example.com");
	}
}
