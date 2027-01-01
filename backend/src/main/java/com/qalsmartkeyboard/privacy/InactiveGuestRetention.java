package com.qalsmartkeyboard.privacy;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.platform.retention.RetentionAction;
import com.qalsmartkeyboard.platform.retention.RetentionParticipant;
import com.qalsmartkeyboard.platform.retention.RetentionRule;

/**
 * Retention (ADR 0020) of unused guest accounts. Opening the AI tools while signed out creates a {@code GUEST} account
 * (SD 9.1) that holds free trial credits, rewarded-ad theme unlocks and synced settings. A guest that is never merged
 * into a registered account and not used for the period (default 90 days) is deleted <b>exactly like an account whose
 * owner asked for deletion</b>: this rule only schedules a deletion request due at once
 * ({@link DeletionRequestService#scheduleInactiveGuest}); the {@link DeletionExecutor} then closes the account,
 * crypto-shreds its data keys, runs every {@code UserDeletionParticipant} and anonymises the row, and the
 * {@code deleted-account-tombstones} rule removes the row later unless financial records still point at it. No table is
 * cleaned here.
 *
 * <p><b>"Not used"</b>: nothing the guest does reaches the server without a session. Every API call needs an access
 * token of at most 15 minutes, and a new one is only issued by rotating the refresh token, which stamps the old session
 * row ({@code last_used_at}, {@code rotated_at}) and inserts a new one ({@code created_at}). So the last activity is the
 * newest of those three columns over the guest's sessions, and of {@code users.created_at} and
 * {@code users.last_login_at} (the guest's creation). AI requests, usage, settings sync and ad rewards all happen inside
 * such a session. With the default settings a session family is kept 90 days after its last use (60-day refresh token,
 * then {@code user-sessions} 30 days later), so the sessions alone are enough; because those periods are configurable,
 * two durable records count as well: {@code user_devices.last_seen_at} and the guest's credit ledger
 * ({@code ai_credit_transactions.created_at}, every AI use and grant; not {@code EXPIRY} rows, which a sweep writes
 * without the guest). A guest idle for more than the refresh-token lifetime can no longer get in anyway (there is no
 * resume, ADR 0008).
 *
 * <p><b>Never deleted</b> (the guest stays until a person looks at it):
 * <ul>
 * <li>any row of a table that references the account with {@code ON DELETE RESTRICT} (payment orders, mandates and
 * attempts, store purchases, subscriptions; read from the catalogue, so a financial table added later is respected),
 * except the three free-tier tables every guest may have: {@code ai_credit_accounts}, {@code reward_sessions} and
 * {@code user_theme_entitlements}, which are checked below and kept pseudonymised by the normal deletion;</li>
 * <li>a credit lot that is not free ({@code PURCHASE}, {@code ADJUSTMENT}, or tied to a payment order or store
 * purchase) or a credit transaction tied to a payment: paid money never disappears silently;</li>
 * <li>a theme unlocked by a subscription;</li>
 * <li>an open deletion request, or an account that is not an {@code ACTIVE}, unmerged guest. A merge (or an upgrade in
 * place) happens inside the sign-in transaction, which holds the guest row lock: that row is skipped
 * ({@code SKIP LOCKED}) and is no longer an active guest afterwards.</li>
 * </ul>
 * Batches: up to {@code batch-size} guests per transaction, locked {@code FOR NO KEY UPDATE SKIP LOCKED} (the lock
 * sign-in and merge take), re-checked under the lock, then scheduled. Safe to re-run: a scheduled guest is
 * {@code DELETION_PENDING} and no longer matches.
 */
@Component
class InactiveGuestRetention implements RetentionParticipant {

	private static final Logger log = LoggerFactory.getLogger(InactiveGuestRetention.class);

	static final String INACTIVE_GUESTS = "inactive-guest-accounts";

	/** RESTRICT tables a free guest normally has rows in; each is checked by a narrower condition instead. */
	static final Set<String> FREE_TIER_TABLES = Set.of("ai_credit_accounts", "reward_sessions",
			"user_theme_entitlements");

	/** A guest used at or after {@code :cutoff}; {@code u} is the {@code users} row. */
	private static final String USED_SINCE_CUTOFF = """
			(GREATEST(u.created_at, u.last_login_at) >= :cutoff
			 OR EXISTS (SELECT 1 FROM user_sessions s WHERE s.user_id = u.id
			            AND (s.created_at >= :cutoff OR s.last_used_at >= :cutoff OR s.rotated_at >= :cutoff))
			 OR EXISTS (SELECT 1 FROM user_devices d WHERE d.user_id = u.id AND d.last_seen_at >= :cutoff)
			 OR EXISTS (SELECT 1 FROM ai_credit_accounts a JOIN ai_credit_transactions t ON t.credit_account_id = a.id
			            WHERE a.user_id = u.id AND t.transaction_type <> 'EXPIRY' AND t.created_at >= :cutoff))
			""";

	private static final String DELETABLE_GUEST = """
			u.account_type = 'GUEST' AND u.account_status = 'ACTIVE' AND u.deleted_at IS NULL
			AND u.merged_into_user_id IS NULL
			AND NOT EXISTS (SELECT 1 FROM user_deletion_requests r WHERE r.user_id = u.id
			                AND r.request_status IN ('REQUESTED', 'SCHEDULED', 'PROCESSING'))
			AND NOT EXISTS (SELECT 1 FROM ai_credit_accounts a JOIN ai_credit_lots l ON l.credit_account_id = a.id
			                WHERE a.user_id = u.id
			                  -- free lots (V38): daily and trial grants, promotions, rewarded ads, service refunds
			                  AND (l.lot_source NOT IN ('GRANT', 'PROMOTION', 'REWARDED_AD', 'REFUND')
			                       OR l.payment_order_id IS NOT NULL OR l.store_purchase_id IS NOT NULL))
			AND NOT EXISTS (SELECT 1 FROM ai_credit_accounts a JOIN ai_credit_transactions t ON t.credit_account_id = a.id
			                WHERE a.user_id = u.id
			                  AND (t.payment_order_id IS NOT NULL OR t.payment_transaction_id IS NOT NULL))
			AND NOT EXISTS (SELECT 1 FROM user_theme_entitlements e WHERE e.user_id = u.id
			                AND e.unlock_source = 'PREMIUM_SUBSCRIPTION')
			""";

	private final JdbcClient jdbc;
	private final DeletionRequestService deletions;
	private final InactiveGuestProperties properties;

	InactiveGuestRetention(JdbcClient jdbc, DeletionRequestService deletions, InactiveGuestProperties properties) {
		this.jdbc = jdbc;
		this.deletions = deletions;
		this.properties = properties;
	}

	@Override
	public int order() {
		return 950;
	}

	@Override
	public List<RetentionRule> rules() {
		return List.of(new RetentionRule(INACTIVE_GUESTS, "privacy", RetentionAction.DELETE, Duration.ofDays(90),
				"ADR 0020 (owner decision 2027-01-01); deleted through the ADR 0015 executor",
				"ACTIVE guest accounts never merged and without session activity, counted from the newest of "
						+ "users.created_at/last_login_at, user_sessions.created_at/last_used_at/rotated_at, "
						+ "user_devices.last_seen_at and ai_credit_transactions.created_at (not EXPIRY); never "
						+ "guests with a payment, store purchase, subscription or paid credits"));
	}

	@Override
	public int purge(RetentionRule rule, Instant now, Instant cutoff, int limit) {
		if (!INACTIVE_GUESTS.equals(rule.code())) {
			throw new IllegalArgumentException("Not an executable guest rule: " + rule.code());
		}
		if (!properties.enabled()) {
			return 0;
		}
		Timestamp cut = Timestamp.from(cutoff);
		String deletable = DELETABLE_GUEST + blocking() + " AND NOT " + USED_SINCE_CUTOFF;
		List<UUID> candidates = jdbc.sql("SELECT u.id FROM users u WHERE " + deletable
				+ " ORDER BY u.created_at, u.id LIMIT :limit FOR NO KEY UPDATE OF u SKIP LOCKED")
				.param("cutoff", cut).param("limit", limit).query(UUID.class).list();
		int scheduled = 0;
		int changedMeanwhile = 0;
		for (UUID guest : candidates) {
			// again under the row lock: a refresh or a purchase committed after the candidate query (neither conflicts
			// with this lock) keeps the guest
			boolean stillIdle = jdbc.sql("SELECT EXISTS (SELECT 1 FROM users u WHERE u.id = :id AND " + deletable + ")")
					.param("id", guest).param("cutoff", cut).query(Boolean.class).single();
			if (stillIdle && deletions.scheduleInactiveGuest(guest, now)) {
				scheduled++;
			}
			else {
				changedMeanwhile++;
			}
		}
		if (!candidates.isEmpty()) {
			log.info("Inactive guests: {} guest account(s) unused since {} scheduled for deletion, {} skipped "
					+ "(used or changed meanwhile)", scheduled, cutoff, changedMeanwhile);
		}
		// a short count ends the rule for this run (RetentionParticipant contract); the rest follow in the next run
		return scheduled;
	}

	/** {@code AND NOT EXISTS} for every RESTRICT reference to {@code users(id)} but the free-tier tables. */
	private String blocking() {
		return jdbc.sql("""
				SELECT c.conrelid::regclass::text AS tbl, quote_ident(a.attname) AS col
				FROM pg_constraint c
				CROSS JOIN LATERAL unnest(c.conkey, c.confkey) AS k(conattnum, confattnum)
				JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.conattnum
				JOIN pg_attribute ra ON ra.attrelid = c.confrelid AND ra.attnum = k.confattnum AND ra.attname = 'id'
				WHERE c.contype = 'f' AND c.confrelid = 'users'::regclass AND c.confdeltype IN ('r', 'a')
				ORDER BY 1, 2
				""").query((rs, n) -> new String[] { rs.getString(1), rs.getString(2) }).list().stream()
				.filter(b -> !FREE_TIER_TABLES.contains(b[0]))
				.map(b -> " AND NOT EXISTS (SELECT 1 FROM " + b[0] + " x WHERE x." + b[1] + " = u.id)")
				.collect(Collectors.joining());
	}
}
