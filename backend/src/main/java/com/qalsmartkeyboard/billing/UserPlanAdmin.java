package com.qalsmartkeyboard.billing;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.qalsmartkeyboard.administration.AdminAccess;
import com.qalsmartkeyboard.administration.AuditTrail;
import com.qalsmartkeyboard.entitlements.EffectivePlan;
import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;

import tools.jackson.databind.json.JsonMapper;

/**
 * User lookup and Premium given by hand in the admin console ({@code searchAdminUsers}, {@code getAdminUser},
 * {@code grantAdminPremium}, {@code revokeAdminPremium}): for store reviewers, testers and support.
 *
 * <p>Looking up needs {@code users:read_limited} (SUPPORT, SUPER_ADMIN) and returns account data only, never anything a
 * user typed or saved. Giving and removing needs {@code subscriptions:grant}, which no seeded role lists: SUPER_ADMIN
 * holds it through {@code *}.
 *
 * <p>A grant is the account's one active {@code user_subscriptions} row with source ADMIN_GRANT; granting again moves its
 * end. Paid and store subscriptions are never changed: if the user also pays, both rows run side by side. Every change is
 * audited and noted in {@code subscription_events}.
 */
final class UserPlanAdmin {

	static final String PERMISSION_READ = "users:read_limited";
	static final String PERMISSION_GRANT = "subscriptions:grant";
	static final String ACTION_GRANT = "USER_PREMIUM_GRANT";
	static final String ACTION_REVOKE = "USER_PREMIUM_REVOKE";
	static final String ENTITY = "user";
	static final String PLAN = "PREMIUM";
	static final int MAX_RESULTS = 20;
	static final int MIN_QUERY = 3;
	static final int MAX_QUERY = 320;
	static final Duration MAX_GRANT = Duration.ofDays(3660);
	/** Why Premium was given: a code, so that the audit log never holds free text about a person. */
	static final Set<String> REASONS = Set.of("STORE_REVIEW", "TESTER", "SUPPORT", "GIFT", "OTHER");

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record UserDto(UUID userId, String accountType, String accountStatus, String email, String phone, String displayName,
			Instant createdAt, Instant lastLoginAt, String planCode, String planSource, Instant planUntil) {
	}

	record UserListDto(List<UserDto> items) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record UserSubscriptionDto(UUID subscriptionId, String planCode, String source, String status, Instant periodStart,
			Instant periodEnd, Instant createdAt) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record UserDetailDto(UserDto user, Instant grantedPremiumUntil, List<UserSubscriptionDto> subscriptions) {
	}

	record SearchRequest(String query) {
	}

	record GrantRequest(Instant until, String reason) {
	}

	private static final String SELECT = """
			SELECT u.id, u.account_type, u.account_status, COALESCE(u.email, g.provider_email), u.phone_e164,
			       u.display_name, u.created_at, u.last_login_at
			FROM users u
			LEFT JOIN user_auth_identities g ON g.user_id = u.id AND g.identity_provider = 'GOOGLE'
			WHERE u.deleted_at IS NULL""";

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transactions;
	private final EntitlementResolver entitlements;
	private final AdminAccess admin;
	private final AuditTrail audit;
	private final JsonMapper json;
	private final Clock clock;

	UserPlanAdmin(JdbcTemplate jdbc, TransactionTemplate transactions, EntitlementResolver entitlements,
			AdminAccess admin, AuditTrail audit, JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.transactions = transactions;
		this.entitlements = entitlements;
		this.admin = admin;
		this.audit = audit;
		this.json = json;
		this.clock = clock;
	}

	/** Accounts whose email or phone number starts with the query, or the account with that id; newest first. */
	UserListDto search(AuthenticatedUser caller, SearchRequest body) {
		admin.require(caller, PERMISSION_READ, "USER_SEARCH", ENTITY, null);
		String query = body == null || body.query() == null ? "" : body.query().strip();
		if (query.length() < MIN_QUERY || query.length() > MAX_QUERY) {
			throw BillingErrors.invalid("query", "SIZE", "Enter at least 3 characters of an email address or phone number.");
		}
		Optional<UUID> id = uuid(query);
		if (id.isPresent()) {
			return new UserListDto(find(id.get()).map(List::of).orElse(List.of()));
		}
		String phone = phonePrefix(query);
		String email = like(query.toLowerCase(java.util.Locale.ROOT));
		List<UserDto> rows = jdbc.query(SELECT + """
				 AND u.account_type = 'REGISTERED'
				  AND (u.email_normalized LIKE ? OR LOWER(g.provider_email) LIKE ? OR u.phone_e164 LIKE ?)
				ORDER BY u.created_at DESC, u.id LIMIT ?""", this::user, email, email,
				phone == null ? "" : like(phone), MAX_RESULTS);
		return new UserListDto(rows);
	}

	UserDetailDto get(AuthenticatedUser caller, UUID userId) {
		admin.require(caller, PERMISSION_READ, "USER_READ", ENTITY, userId.toString());
		return detail(userId);
	}

	/** Premium until {@code until}: creates the account's admin grant or moves the end of the one it has. */
	UserDetailDto grant(AuthenticatedUser caller, UUID userId, GrantRequest body) {
		AdminAccess.Actor actor = admin.require(caller, PERMISSION_GRANT, ACTION_GRANT, ENTITY, userId.toString());
		Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
		if (body == null || body.until() == null || !body.until().isAfter(now)
				|| body.until().isAfter(now.plus(MAX_GRANT))) {
			throw BillingErrors.invalid("until", "OUT_OF_RANGE", "A time in the future, at most 10 years ahead.");
		}
		if (body.reason() == null || !REASONS.contains(body.reason())) {
			throw BillingErrors.invalid("reason", "INVALID", "One of STORE_REVIEW, TESTER, SUPPORT, GIFT, OTHER.");
		}
		Instant until = body.until().truncatedTo(ChronoUnit.MICROS);
		transactions.executeWithoutResult(status -> {
			lockGrantable(userId);
			Optional<Grant> existing = activeGrant(userId);
			UUID id = existing.map(Grant::id).orElseGet(UUID::randomUUID);
			if (existing.isPresent()) {
				jdbc.update("""
						UPDATE user_subscriptions
						   SET current_period_start = CASE WHEN current_period_end > ? THEN current_period_start ELSE ? END,
						       current_period_end = ?, updated_at = ?
						 WHERE id = ?""", OrderService.utc(now), OrderService.utc(now), OrderService.utc(until),
						OrderService.utc(now), id);
			}
			else {
				jdbc.update("""
						INSERT INTO user_subscriptions (id, user_id, plan_id, source_type, billing_mode, subscription_status,
						       current_period_start, current_period_end, started_at, created_at, updated_at)
						SELECT ?, ?, p.id, 'ADMIN_GRANT', 'GRANT', 'ACTIVE', ?, ?, ?, ?, ?
						FROM subscription_plans p WHERE p.plan_code = ?""", id, userId, OrderService.utc(now),
						OrderService.utc(until), OrderService.utc(now), OrderService.utc(now), OrderService.utc(now), PLAN);
			}
			Map<String, Object> meta = new java.util.LinkedHashMap<>();
			meta.put("plan", PLAN);
			meta.put("until", until.toString());
			meta.put("reason", body.reason());
			existing.map(Grant::end).ifPresent(end -> meta.put("previousUntil", end.toString()));
			record(actor, ACTION_GRANT, userId, id, existing.isPresent() ? "ADMIN_ADJUSTMENT" : "ACTIVATED",
					existing.isPresent() ? "ACTIVE" : null, "ACTIVE", meta);
		});
		entitlements.invalidate(userId);
		return detail(userId);
	}

	/** Ends the account's admin grant now; nothing changes when it has none. Paid subscriptions stay. */
	UserDetailDto revoke(AuthenticatedUser caller, UUID userId) {
		AdminAccess.Actor actor = admin.require(caller, PERMISSION_GRANT, ACTION_REVOKE, ENTITY, userId.toString());
		Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
		transactions.executeWithoutResult(status -> {
			lockAccount(userId);
			activeGrant(userId).ifPresent(grant -> {
				jdbc.update("""
						UPDATE user_subscriptions SET subscription_status = 'REVOKED', revoked_at = ?, updated_at = ?
						WHERE id = ?""", OrderService.utc(now), OrderService.utc(now), grant.id());
				record(actor, ACTION_REVOKE, userId, grant.id(), "REVOKED", "ACTIVE", "REVOKED", Map.of("plan", PLAN));
			});
		});
		entitlements.invalidate(userId);
		return detail(userId);
	}

	private record Grant(UUID id, Instant end) {
	}

	private Optional<Grant> activeGrant(UUID userId) {
		return jdbc.query("""
				SELECT s.id, s.current_period_end FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
				WHERE s.user_id = ? AND p.plan_code = ? AND s.source_type = 'ADMIN_GRANT'
				  AND s.subscription_status = 'ACTIVE'
				ORDER BY s.current_period_end DESC NULLS FIRST, s.id LIMIT 1""",
				(rs, i) -> new Grant(rs.getObject(1, UUID.class), JdbcRoutingData.instant(rs, 2)), userId, PLAN).stream()
				.findFirst();
	}

	private void record(AdminAccess.Actor actor, String action, UUID userId, UUID subscriptionId, String event,
			String previousStatus, String newStatus, Map<String, Object> meta) {
		jdbc.update("""
				INSERT INTO subscription_events (subscription_id, event_type, previous_status, new_status, actor_type,
				       event_details)
				VALUES (?, ?, ?, ?, 'ADMIN', CAST(? AS JSONB))""", subscriptionId, event, previousStatus, newStatus,
				json.writeValueAsString(meta));
		audit.record(new AuditTrail.Entry(actor.userId(), null, action, ENTITY, userId.toString(),
				AuditTrail.Outcome.SUCCESS, meta));
	}

	/** Locks the account row, so that two grants at once cannot create two rows. Returns type and status. */
	private String[] lockAccount(UUID userId) {
		return jdbc.query("SELECT account_type, account_status FROM users WHERE id = ? AND deleted_at IS NULL FOR UPDATE",
				(rs, i) -> new String[] { rs.getString(1), rs.getString(2) }, userId).stream().findFirst()
				.orElseThrow(() -> new ApiException(ApiErrorCode.NOT_FOUND));
	}

	private void lockGrantable(UUID userId) {
		String[] account = lockAccount(userId);
		if (!"REGISTERED".equals(account[0]) || !"ACTIVE".equals(account[1])) {
			throw new ApiException(ApiErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST,
					"Premium can be given only to an active account that has signed up.");
		}
	}

	private UserDetailDto detail(UUID userId) {
		UserDto user = find(userId).orElseThrow(() -> new ApiException(ApiErrorCode.NOT_FOUND));
		List<UserSubscriptionDto> subscriptions = jdbc.query("""
				SELECT s.id, p.plan_code, s.source_type, s.subscription_status, s.current_period_start,
				       s.current_period_end, s.created_at
				FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
				WHERE s.user_id = ? ORDER BY s.created_at DESC, s.id LIMIT 50""",
				(rs, i) -> new UserSubscriptionDto(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
						rs.getString(4), JdbcRoutingData.instant(rs, 5), JdbcRoutingData.instant(rs, 6),
						JdbcRoutingData.instant(rs, 7)), userId);
		Instant until = activeGrant(userId).map(Grant::end).filter(end -> end.isAfter(clock.instant())).orElse(null);
		return new UserDetailDto(user, until, subscriptions);
	}

	private Optional<UserDto> find(UUID userId) {
		return jdbc.query(SELECT + " AND u.id = ?", this::user, userId).stream().findFirst();
	}

	private UserDto user(ResultSet rs, int i) throws SQLException {
		UUID id = rs.getObject(1, UUID.class);
		Optional<EffectivePlan> plan = entitlements.resolve(id).plan();
		return new UserDto(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
				JdbcRoutingData.instant(rs, 7), JdbcRoutingData.instant(rs, 8), plan.map(EffectivePlan::planCode).orElse(null),
				plan.map(p -> p.source().name()).orElse(null), plan.map(EffectivePlan::effectiveUntil).orElse(null));
	}

	private static Optional<UUID> uuid(String query) {
		try {
			return query.length() == 36 ? Optional.of(UUID.fromString(query)) : Optional.empty();
		}
		catch (IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	/** An E.164 prefix for a typed phone number (Ethiopian 09.../07... included), or null when it is not one. */
	static String phonePrefix(String query) {
		String digits = query.replaceAll("[\\s()\\-]", "");
		if (!digits.matches("\\+?[0-9]+")) {
			return null;
		}
		if (digits.startsWith("+")) {
			return digits;
		}
		if (digits.startsWith("00")) {
			return "+" + digits.substring(2);
		}
		return digits.startsWith("0") ? "+251" + digits.substring(1) : "+" + digits;
	}

	private static String like(String prefix) {
		return prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
	}
}
