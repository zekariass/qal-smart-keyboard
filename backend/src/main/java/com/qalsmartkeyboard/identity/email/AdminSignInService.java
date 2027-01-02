package com.qalsmartkeyboard.identity.email;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.identity.AdminConsoleAccess;
import com.qalsmartkeyboard.identity.AdminConsoleAccess.Outcome;
import com.qalsmartkeyboard.identity.AdminConsoleAccess.Step;
import com.qalsmartkeyboard.identity.account.UserAccount;
import com.qalsmartkeyboard.identity.account.UserAccountStore;
import com.qalsmartkeyboard.identity.email.EmailAddresses.Address;
import com.qalsmartkeyboard.identity.email.EmailStore.Challenge;
import com.qalsmartkeyboard.identity.oauth.GoogleIdTokens;
import com.qalsmartkeyboard.identity.session.IssuedSession;
import com.qalsmartkeyboard.identity.session.SessionContext;
import com.qalsmartkeyboard.identity.session.SessionIssuer;
import com.qalsmartkeyboard.notifications.EmailCodeMessage;
import com.qalsmartkeyboard.notifications.EmailCodeSender;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitDecision;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;
import com.qalsmartkeyboard.platform.ratelimit.RateLimiter;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Admin console sign-in (ADR 0019 amendment 2026-12-30): Google, then a 6-digit code e-mailed to the admin's second
 * address, then a normal session.
 *
 * <p><b>Start</b> ({@code POST /admin/v1/auth/google}): admin surface on (else 404) → per-IP limit → the Google ID token
 * with the app's verifier (audience in {@code ZEKEY_GOOGLE_CLIENT_IDS}, nonce, {@code email_verified}) → the Zekey account
 * linked to that Google identity ({@code user_auth_identities}, provider {@code GOOGLE}, by subject: never by e-mail) →
 * an active admin role → the code address configured for the Google e-mail ({@code ZEKEY_ADMIN_CODE_EMAILS}) →
 * [transaction: within the resend cooldown the open code is reused and nothing is sent; else older codes end, a new
 * {@code ADMIN_SIGN_IN} challenge is stored with the code as a keyed hash] → the e-mail. The answer carries the
 * challenge id and the masked code address.
 *
 * <p><b>Verify</b> ({@code POST /admin/v1/auth/verify}): per-IP limit → [transaction: the challenge (the capability) →
 * used / expired / attempts / wrong code (counted) → the user is still an admin → consume → session]. The response is the
 * ordinary {@code AuthSession}; refresh and logout are the app's endpoints. Permissions stay checked per request by
 * {@code AdminAccess}.
 *
 * <p>Every outcome after the per-IP limit is audited through {@link AdminConsoleAccess}. Logs carry user ids and
 * outcome codes only: never the token, the code or an address.
 */
class AdminSignInService {

	private static final Logger log = LoggerFactory.getLogger(AdminSignInService.class);
	static final int CODE_LENGTH = EmailAuthProperties.CODE_LENGTH;

	/** A code was (or had just been) e-mailed. */
	record PendingCode(UUID challengeId, String maskedEmail, Instant expiresAt, Instant resendAvailableAt,
			int codeLength) {

		/** Never prints the address, even masked. */
		@Override
		public String toString() {
			return "PendingCode[challengeId=" + challengeId + "]";
		}
	}

	record SignedIn(UserAccount user, IssuedSession session) {
	}

	private final AdminConsoleAccess access;
	private final GoogleIdTokens google;
	private final EmailStore store;
	private final EmailSecrets secrets;
	private final EmailCodeSender sender;
	private final UserAccountStore accounts;
	private final SessionIssuer sessions;
	private final RateLimiter limiter;
	private final AdminSignInProperties properties;
	private final Map<String, Address> codeAddresses;
	private final TransactionTemplate transactions;
	private final JdbcClient jdbc;
	private final Clock clock;
	private final SecureRandom random;
	private final MeterRegistry meters;
	private final RateLimitPolicy startPerIp;
	private final RateLimitPolicy verifyPerIp;
	private final RateLimitPolicy sendPerAddress;

	/** @param access {@code null} when no module provides admin roles (slice tests): the sign-in is then off (404) */
	AdminSignInService(AdminConsoleAccess access, GoogleIdTokens google, EmailStore store, EmailSecrets secrets,
			EmailCodeSender sender, UserAccountStore accounts, SessionIssuer sessions, RateLimiter limiter,
			AdminSignInProperties properties, TransactionTemplate transactions, JdbcClient jdbc, Clock clock,
			SecureRandom random, MeterRegistry meters) {
		this.access = access;
		this.google = google;
		this.store = store;
		this.secrets = secrets;
		this.sender = sender;
		this.accounts = accounts;
		this.sessions = sessions;
		this.limiter = limiter;
		this.properties = properties;
		this.codeAddresses = properties.codeAddresses();
		this.transactions = transactions;
		this.jdbc = jdbc;
		this.clock = clock;
		this.random = random;
		this.meters = meters;
		this.startPerIp = properties.limits().startPerIp().policy("admin-sign-in.start.ip");
		this.verifyPerIp = properties.limits().verifyPerIp().policy("admin-sign-in.verify.ip");
		this.sendPerAddress = properties.limits().sendPerAddress().policy("admin-sign-in.send.address");
	}

	boolean enabled() {
		return access != null && access.enabled();
	}

	int configuredAdmins() {
		return codeAddresses.size();
	}

	// ================================================================== start

	PendingCode start(String idToken, String nonce, String clientIp) {
		requireEnabled();
		limit(startPerIp, clientIp, Step.START);
		switch (google.verify(idToken, nonce)) {
			case GoogleIdTokens.Result.Off off -> throw refuse(Step.START, null, null, Outcome.FAILURE, "google_off",
					new ApiException(ApiErrorCode.PROVIDER_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
							"Google sign-in is not set up on this server (ZEKEY_GOOGLE_CLIENT_IDS)."));
			case GoogleIdTokens.Result.Unavailable u -> throw refuse(Step.START, null, null, Outcome.FAILURE,
					"google_unavailable", new ApiException(ApiErrorCode.PROVIDER_UNAVAILABLE,
							HttpStatus.SERVICE_UNAVAILABLE, "Google cannot be reached right now. Try again in a minute."));
			case GoogleIdTokens.Result.Rejected r -> throw refuse(Step.START, null, null, Outcome.DENIED,
					"google_" + r.reason(), new ApiException(ApiErrorCode.UNAUTHENTICATED, HttpStatus.UNAUTHORIZED,
							"The Google sign-in was not accepted. Try again."));
			case GoogleIdTokens.Result.Accepted a -> {
				UUID userId = userOfGoogleSubject(a.subject()).orElse(null);
				if (userId == null) {
					throw refuse(Step.START, null, null, Outcome.DENIED, "unknown_account", notAnAdmin());
				}
				if (!access.isAdmin(userId)) {
					throw refuse(Step.START, userId, null, Outcome.DENIED, "not_admin", notAnAdmin());
				}
				Address to = a.email() == null ? null : codeAddresses.get(normalize(a.email()));
				if (to == null) {
					throw refuse(Step.START, userId, null, Outcome.FAILURE, "no_code_address",
							new ApiException(ApiErrorCode.EMAIL_NOT_CONFIGURED, HttpStatus.SERVICE_UNAVAILABLE,
									"No code address is set up for this admin. Add 'your-google-address=code-address' "
											+ "to ZEKEY_ADMIN_CODE_EMAILS on the server and restart it."));
				}
				if (!sender.available()) {
					throw refuse(Step.START, userId, null, Outcome.FAILURE, "email_not_configured",
							new ApiException(ApiErrorCode.EMAIL_NOT_CONFIGURED, HttpStatus.SERVICE_UNAVAILABLE,
									"The server cannot send e-mail (ZEKEY_EMAIL_PROVIDER is not set up)."));
				}
				return sendCode(userId, to, clientIp);
			}
		}
	}

	private PendingCode sendCode(UUID userId, Address to, String clientIp) {
		String emailHash = secrets.addressHash(to.normalized());
		String masked = mask(to.address());
		StartOutcome outcome = transactions.execute(status -> {
			store.lockAddress(emailHash);
			Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
			Optional<Challenge> open = store.latestOpenForUser(userId, EmailStore.ADMIN_SIGN_IN)
					.filter(c -> c.emailHash().equals(emailHash) && now.isBefore(c.expiresAt())
							&& c.attempts() < c.maxAttempts());
			if (open.isPresent() && now.isBefore(open.get().lastSentAt().plus(properties.resendCooldown()))) {
				Challenge c = open.get();
				return new StartOutcome.Reused(new PendingCode(c.id(), masked, c.expiresAt(),
						c.lastSentAt().plus(properties.resendCooldown()), CODE_LENGTH));
			}
			RateLimitDecision budget = limiter.tryConsume(sendPerAddress, emailHash);
			if (!budget.allowed()) {
				return new StartOutcome.Refused(budget.toProblem());
			}
			store.consumeOpenOfUser(userId, EmailStore.ADMIN_SIGN_IN, now);
			UUID id = UUID.randomUUID();
			String code = String.format("%06d", random.nextInt(1_000_000));
			Instant expiresAt = now.plus(properties.codeTtl());
			store.insertChallenge(id, userId, EmailStore.ADMIN_SIGN_IN, emailHash,
					secrets.codeHash(id, EmailStore.ADMIN_SIGN_IN, code), null, null, properties.maxAttempts(),
					clientIp, now, expiresAt);
			return new StartOutcome.Created(code,
					new PendingCode(id, masked, expiresAt, now.plus(properties.resendCooldown()), CODE_LENGTH));
		});
		return switch (outcome) {
			case StartOutcome.Refused r -> throw refuse(Step.START, userId, null, Outcome.DENIED, "send_limit",
					r.problem());
			case StartOutcome.Reused r -> {
				audit(Step.START, userId, r.pending().challengeId(), Outcome.SUCCESS, "code_already_sent");
				count("start", "reused");
				yield r.pending();
			}
			case StartOutcome.Created c -> {
				try {
					sender.send(new EmailCodeMessage(to.address(), c.code(), properties.codeTtl(),
							EmailCodeMessage.Kind.ADMIN_SIGN_IN));
				}
				catch (RuntimeException e) {
					// end the challenge so the admin can try again at once instead of waiting out the cooldown
					transactions.executeWithoutResult(status -> store.consumeOpenOfUser(userId, EmailStore.ADMIN_SIGN_IN,
							clock.instant()));
					log.warn("Admin console sign-in: the code e-mail for user {} could not be sent ({})", userId,
							e.getClass().getSimpleName());
					throw refuse(Step.START, userId, c.pending().challengeId(), Outcome.FAILURE, "delivery_failed",
							new ApiException(ApiErrorCode.PROVIDER_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
									"The sign-in code could not be e-mailed. Try again in a minute."));
				}
				audit(Step.START, userId, c.pending().challengeId(), Outcome.SUCCESS, "code_sent");
				count("start", "code_sent");
				log.info("Admin console sign-in: code e-mailed for user {}", userId);
				yield c.pending();
			}
		};
	}

	// ================================================================== verify

	SignedIn verify(UUID challengeId, String code, SessionContext session, String clientIp) {
		requireEnabled();
		limit(verifyPerIp, clientIp, Step.VERIFY);
		VerifyOutcome outcome = transactions.execute(status -> verifyInTransaction(challengeId, code, session));
		return switch (outcome) {
			case VerifyOutcome.Refused r -> throw refuse(Step.VERIFY, r.userId(), challengeId, r.outcome(), r.reason(),
					r.problem());
			case VerifyOutcome.Success s -> {
				audit(Step.VERIFY, s.signedIn().user().id(), challengeId, Outcome.SUCCESS, "signed_in");
				count("verify", "signed_in");
				log.info("Admin console sign-in for user {}", s.signedIn().user().id());
				yield s.signedIn();
			}
		};
	}

	private VerifyOutcome verifyInTransaction(UUID challengeId, String code, SessionContext session) {
		Challenge challenge = store.findForUpdate(challengeId).orElse(null);
		if (challenge == null || !EmailStore.ADMIN_SIGN_IN.equals(challenge.purpose())) {
			return new VerifyOutcome.Refused(null, Outcome.DENIED, "unknown_challenge", codeInvalid(null));
		}
		UUID userId = challenge.userId();
		Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
		if (challenge.consumedAt() != null) {
			return new VerifyOutcome.Refused(userId, Outcome.DENIED, "used_challenge", codeInvalid(null));
		}
		if (!now.isBefore(challenge.expiresAt())) {
			return new VerifyOutcome.Refused(userId, Outcome.DENIED, "expired", new ApiException(
					ApiErrorCode.OTP_EXPIRED, HttpStatus.UNAUTHORIZED, "The code has expired. Sign in with Google again."));
		}
		if (challenge.attempts() >= challenge.maxAttempts()) {
			return new VerifyOutcome.Refused(userId, Outcome.DENIED, "too_many_attempts", tooManyAttempts());
		}
		if (code == null || !secrets.codeMatches(challenge.id(), challenge.purpose(), code, challenge.codeHash())) {
			int attempts = store.recordFailedAttempt(challenge.id());
			return attempts >= challenge.maxAttempts()
					? new VerifyOutcome.Refused(userId, Outcome.DENIED, "too_many_attempts", tooManyAttempts())
					: new VerifyOutcome.Refused(userId, Outcome.DENIED, "wrong_code",
							codeInvalid(challenge.maxAttempts() - attempts));
		}
		store.consume(challenge.id(), now);
		UserAccount user = accounts.findById(userId).orElse(null);
		if (user == null || !access.isAdmin(userId)) {
			return new VerifyOutcome.Refused(userId, Outcome.DENIED, "not_admin", notAnAdmin());
		}
		return new VerifyOutcome.Success(new SignedIn(user, sessions.issue(user, session)));
	}

	// ================================================================== helpers

	private Optional<UUID> userOfGoogleSubject(String subject) {
		return jdbc.sql("""
				SELECT user_id FROM user_auth_identities WHERE identity_provider = 'GOOGLE' AND provider_subject = :subject
				""").param("subject", subject).query(UUID.class).optional();
	}

	private static String normalize(String email) {
		try {
			return EmailAddresses.parse(email).normalized();
		}
		catch (IllegalArgumentException e) {
			return email.strip().toLowerCase(Locale.ROOT);
		}
	}

	/** {@code second@example.com} becomes {@code s*****@example.com}: the first character and the domain stay. */
	static String mask(String address) {
		int at = address.lastIndexOf('@');
		if (at < 1) {
			return "***";
		}
		return address.charAt(0) + "*".repeat(Math.max(3, at - 1)) + address.substring(at);
	}

	private void requireEnabled() {
		if (!enabled()) {
			throw new ApiException(ApiErrorCode.NOT_FOUND);
		}
	}

	/** Per-IP floods are refused before anything is known about the caller, so they are counted, not audited. */
	private void limit(RateLimitPolicy policy, String key, Step step) {
		RateLimitDecision decision = limiter.tryConsume(policy, key);
		if (!decision.allowed()) {
			count(step.name().toLowerCase(Locale.ROOT), "rate_limited");
			throw decision.toProblem();
		}
	}

	private ApiException refuse(Step step, UUID userId, UUID challengeId, Outcome outcome, String reason,
			ApiException problem) {
		audit(step, userId, challengeId, outcome, reason);
		count(step.name().toLowerCase(Locale.ROOT), reason);
		log.debug("Admin console sign-in refused at {}: {} (user {})", step, reason, userId);
		return problem;
	}

	private void audit(Step step, UUID userId, UUID challengeId, Outcome outcome, String reason) {
		try {
			access.audit(step, userId, challengeId, outcome, reason);
		}
		catch (RuntimeException e) {
			// the refusal itself must not turn into a 500; the failure is visible in the log
			log.error("Admin console sign-in: the audit row could not be written ({})", e.getClass().getSimpleName());
			if (outcome == Outcome.SUCCESS) {
				throw e;
			}
		}
	}

	static ApiException notAnAdmin() {
		return new ApiException(ApiErrorCode.FORBIDDEN, HttpStatus.FORBIDDEN,
				"This Google account does not have access to the Zekey admin console.");
	}

	private static ApiException codeInvalid(Integer attemptsRemaining) {
		String detail = "The code is not correct.";
		return attemptsRemaining == null
				? new ApiException(ApiErrorCode.OTP_INVALID, HttpStatus.UNAUTHORIZED,
						"The code is not valid any more. Sign in with Google again.")
				: new ApiException(ApiErrorCode.OTP_INVALID, HttpStatus.UNAUTHORIZED, detail, List.of(),
						Map.of("attemptsRemaining", attemptsRemaining));
	}

	private static ApiException tooManyAttempts() {
		return new ApiException(ApiErrorCode.OTP_TOO_MANY_ATTEMPTS, HttpStatus.TOO_MANY_REQUESTS,
				"Too many wrong codes. Sign in with Google again to get a new code.");
	}

	private void count(String step, String outcome) {
		if (meters != null) {
			meters.counter("qal.identity.admin_sign_in", "step", step, "outcome", outcome).increment();
		}
	}

	private sealed interface StartOutcome {
		record Created(String code, PendingCode pending) implements StartOutcome {
			@Override
			public String toString() {
				return "Created[<redacted>]";
			}
		}

		record Reused(PendingCode pending) implements StartOutcome {
		}

		record Refused(ApiException problem) implements StartOutcome {
		}
	}

	private sealed interface VerifyOutcome {
		record Success(SignedIn signedIn) implements VerifyOutcome {
		}

		record Refused(UUID userId, Outcome outcome, String reason, ApiException problem) implements VerifyOutcome {
		}
	}
}
