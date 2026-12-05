package com.qalsmartkeyboard.usage;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The free daily credit allowance of the simplified billing model (V35, owner decision 2026-11-29): guests hold no
 * per-feature allowances any more — their free AI usage is a small credit grant, written once per user and market day
 * as a GRANT lot that expires at the end of that day. Pay-per-use then works exactly like purchased credits, so the
 * guest experience is the same pipeline as the paid one, only the lot source differs.
 *
 * <p><b>Idempotency.</b> {@link Credits#grant} is idempotent by {@code (user, source, sourceRef)}; the reference is
 * {@code "daily-grant:yyyy-mm-dd"} in the market time zone, so the job may run at any frequency and on several
 * instances — only the first grant of a day creates a lot, later runs are replays. A run after midnight grants the
 * new day even if the previous lot has not been swept yet (expired lots do not count towards the balance anyway).
 *
 * <p><b>Lazy grant.</b> A user is also funded on demand ({@link #ensureToday}): the metering engine calls it before it
 * draws credits and the read side calls it before it reports a balance, so a guest created a second ago can use its
 * free AI at once instead of waiting for the next job run (audit A2-01), and a guest who returns after weeks gets the
 * day's lot on first use.
 *
 * <p><b>Scale.</b> Because of the lazy path the job only pre-funds users with recent session activity
 * ({@code qal.usage.daily-grant-active-within}); dormant guests cost nothing (A2-05). Users already holding today's lot
 * are skipped by an anti-join in the scan, so a second run on the same day writes nothing and opens no transaction.
 * Each remaining grant is its own short transaction inside {@link Credits#grant}.
 */
class DailyCreditGrant {

	private static final Logger log = LoggerFactory.getLogger(DailyCreditGrant.class);

	private final JdbcClient jdbc;
	private final Credits credits;
	private final UsageProperties properties;
	private final Clock clock;

	DailyCreditGrant(JdbcClient jdbc, Credits credits, UsageProperties properties, Clock clock) {
		this.jdbc = jdbc;
		this.credits = credits;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Grants today's credits to every active guest (and to registered free-plan users when
	 * {@code qal.usage.daily-grant.registered-credits} is above zero). Batches by keyset pagination; a failure for one
	 * user is logged and skipped so one broken row never stops the run.
	 */
	void grantDue() {
		Instant now = clock.instant();
		LocalDate today = today(now);
		Instant expiresAt = endOfDay(today);
		Instant activeSince = now.minus(properties.dailyGrantActiveWithin());
		grantForAccountType("GUEST", properties.dailyGrantGuestCredits(), today, expiresAt, activeSince);
		if (properties.dailyGrantRegisteredCredits().signum() > 0) {
			grantForAccountType("REGISTERED", properties.dailyGrantRegisteredCredits(), today, expiresAt, activeSince);
		}
	}

	/**
	 * Grants today's lot to one user if the user is eligible (an active guest, or a registered user without a paid
	 * subscription when registered credits are configured) and does not hold it yet. One indexed read when there is
	 * nothing to do; the grant itself is idempotent, so concurrent first requests create one lot. Joins the caller's
	 * transaction when there is one.
	 *
	 * @return true when this call created the lot
	 */
	boolean ensureToday(UUID userId) {
		Instant now = clock.instant();
		LocalDate today = today(now);
		Instant expiresAt = endOfDay(today);
		Optional<String> accountType = jdbc.sql("""
				SELECT u.account_type FROM users u
				WHERE u.id = :user AND u.account_status = 'ACTIVE' AND u.deleted_at IS NULL
				  AND NOT EXISTS (SELECT 1 FROM ai_credit_lots l JOIN ai_credit_accounts a ON a.id = l.credit_account_id
				                  WHERE a.user_id = u.id AND l.id = :lot)
				""" + NO_PAID_SUBSCRIPTION).param("user", userId)
				.param("lot", JdbcCredits.lotId(userId, CreditSource.GRANT, sourceRef(today)))
				.query(String.class).optional();
		if (accountType.isEmpty()) {
			return false;
		}
		BigDecimal units = switch (accountType.get()) {
			case "GUEST" -> properties.dailyGrantGuestCredits();
			case "REGISTERED" -> properties.dailyGrantRegisteredCredits();
			default -> BigDecimal.ZERO;
		};
		if (units.signum() <= 0) {
			return false;
		}
		return credits.grant(userId, units, CreditSource.GRANT, sourceRef(today), expiresAt).created();
	}

	private static final String NO_PAID_SUBSCRIPTION = """
			  AND NOT EXISTS (SELECT 1 FROM user_subscriptions s
			                  WHERE s.user_id = u.id AND s.subscription_status IN ('ACTIVE', 'GRACE_PERIOD', 'PAST_DUE')
			                    AND s.current_period_end > NOW())
			""";

	private LocalDate today(Instant now) {
		return LocalDate.ofInstant(now, properties.zone());
	}

	private Instant endOfDay(LocalDate day) {
		ZoneId zone = properties.zone();
		ZonedDateTime end = day.plusDays(1).atStartOfDay(zone);
		return end.toInstant();
	}

	private static String sourceRef(LocalDate day) {
		return "daily-grant:" + day;
	}

	private void grantForAccountType(String accountType, BigDecimal units, LocalDate day, Instant expiresAt,
			Instant activeSince) {
		if (units.signum() <= 0) {
			return;
		}
		String sourceRef = sourceRef(day);
		UUID after = new UUID(0, 0);
		int granted = 0;
		int scanned = 0;
		for (;;) {
			// recently active users only (session created or used inside the window); users already holding today's
			// lot (a GRANT lot that ends exactly at today's end) are skipped without a transaction
			List<UUID> batch = jdbc.sql("""
					SELECT u.id FROM users u
					WHERE u.account_type = :type AND u.account_status = 'ACTIVE' AND u.deleted_at IS NULL
					  AND u.id > :after
					  AND EXISTS (SELECT 1 FROM user_sessions us
					              WHERE us.user_id = u.id
					                AND (us.created_at >= :since OR us.last_used_at >= :since))
					  AND NOT EXISTS (SELECT 1 FROM ai_credit_lots l JOIN ai_credit_accounts a ON a.id = l.credit_account_id
					                  WHERE a.user_id = u.id AND l.lot_source = 'GRANT' AND l.expires_at = :expires)
					""" + NO_PAID_SUBSCRIPTION + """
					ORDER BY u.id
					LIMIT :limit
					""").param("type", accountType).param("after", after)
					.param("since", java.sql.Timestamp.from(activeSince))
					.param("expires", java.sql.Timestamp.from(expiresAt))
					.param("limit", properties.dailyGrantBatchSize())
					.query(UUID.class).list();
			if (batch.isEmpty()) {
				break;
			}
			for (UUID userId : batch) {
				scanned++;
				try {
					if (credits.grant(userId, units, CreditSource.GRANT, sourceRef, expiresAt).created()) {
						granted++;
					}
				} catch (RuntimeException e) {
					log.warn("daily credit grant skipped user {} ({}): {}", userId, e.getClass().getSimpleName(),
							e.getMessage());
				}
				after = userId;
			}
			if (batch.size() < properties.dailyGrantBatchSize()) {
				break;
			}
		}
		if (granted > 0 || scanned > 0) {
			log.info("daily credit grant {} for {}: {} granted, {} scanned, ref {}", units.stripTrailingZeros(),
					accountType, granted, scanned, sourceRef);
		}
	}
}
