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
import org.springframework.transaction.support.TransactionTemplate;

import io.micrometer.core.instrument.MeterRegistry;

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
 *
 * <p><b>Guest tiers and the daily pool</b> (ADR 0008 amendment 2026-12-30). A guest's amount comes from the owner's
 * settings ({@link GuestTrialSettings}, admin console) by its tier ({@code users.guest_trial_tier}): VERIFIED (a valid
 * Play Integrity verdict; also every guest from before the tiers) or BASIC (everyone else). A BASIC guest created over
 * the per-connection limit ({@code guest_trial_connection_limited}) gets nothing on the market day it was created. Every
 * guest grant is charged to the day's pool ({@link GuestCreditPool}) in the grant's transaction; when the pool is
 * spent, guests get no grant that day (they see the app's usual sign-up prompt) until the next market day or until the
 * owner raises the pool. The job pre-funds VERIFIED guests only, so BASIC guests, which cost nothing to create, take
 * from the pool only when they really use AI. Registered users never touch the pool.
 */
class DailyCreditGrant {

	private static final Logger log = LoggerFactory.getLogger(DailyCreditGrant.class);

	private final JdbcClient jdbc;
	private final Credits credits;
	private final GuestTrialSettings settings;
	private final GuestCreditPool pool;
	private final TransactionTemplate transactions;
	private final UsageProperties properties;
	private final Clock clock;
	private final MeterRegistry meters;

	DailyCreditGrant(JdbcClient jdbc, Credits credits, GuestTrialSettings settings, GuestCreditPool pool,
			TransactionTemplate transactions, UsageProperties properties, Clock clock, MeterRegistry meters) {
		this.jdbc = jdbc;
		this.credits = credits;
		this.settings = settings;
		this.pool = pool;
		this.transactions = transactions;
		this.properties = properties;
		this.clock = clock;
		this.meters = meters;
	}

	/**
	 * Grants today's credits to every recently active VERIFIED guest (charged to the pool; the run stops granting guests
	 * once the pool is spent) and to registered free-plan users when {@code qal.usage.daily-grant.registered-credits} is
	 * above zero. Batches by keyset pagination; a failure for one user is logged and skipped so one broken row never
	 * stops the run.
	 */
	void grantDue() {
		Instant now = clock.instant();
		LocalDate today = today(now);
		Instant expiresAt = endOfDay(today);
		Instant activeSince = now.minus(properties.dailyGrantActiveWithin());
		GuestTrialSettings.Values trial = settings.current();
		grantForAccountType("GUEST", trial.verifiedDailyCredits(), today, expiresAt, activeSince);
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
		Optional<Due> due = jdbc.sql("""
				SELECT u.account_type, u.guest_trial_tier, u.guest_trial_connection_limited, u.created_at FROM users u
				WHERE u.id = :user AND u.account_status = 'ACTIVE' AND u.deleted_at IS NULL
				  AND NOT EXISTS (SELECT 1 FROM ai_credit_lots l JOIN ai_credit_accounts a ON a.id = l.credit_account_id
				                  WHERE a.user_id = u.id AND l.id = :lot)
				""" + NO_PAID_SUBSCRIPTION).param("user", userId)
				.param("lot", JdbcCredits.lotId(userId, CreditSource.GRANT, sourceRef(today)))
				.query((rs, i) -> new Due(rs.getString(1), rs.getString(2), rs.getBoolean(3),
						rs.getTimestamp(4).toInstant()))
				.optional();
		if (due.isEmpty()) {
			return false;
		}
		Due d = due.get();
		return switch (d.accountType()) {
			case "GUEST" -> {
				GuestTrialSettings.Values trial = settings.current();
				BigDecimal units = guestUnits(trial, d, today);
				if (units.signum() <= 0) {
					count("none");
					yield false;
				}
				yield grantGuest(userId, units, trial.dailyPoolCredits(), today, expiresAt) == GuestGrant.CREATED;
			}
			case "REGISTERED" -> {
				BigDecimal units = properties.dailyGrantRegisteredCredits();
				yield units.signum() > 0
						&& credits.grant(userId, units, CreditSource.GRANT, sourceRef(today), expiresAt).created();
			}
			default -> false;
		};
	}

	/** What {@link #ensureToday} reads about a user who does not hold today's lot yet. */
	private record Due(String accountType, String guestTier, boolean connectionLimited, Instant createdAt) {
	}

	/**
	 * A guest's amount for {@code today}: by tier (no tier, a guest from before the tiers, counts as VERIFIED), and
	 * nothing on the creation day of a guest created over the per-connection limit.
	 */
	private BigDecimal guestUnits(GuestTrialSettings.Values trial, Due due, LocalDate today) {
		if (due.connectionLimited() && today(due.createdAt()).equals(today)) {
			return BigDecimal.ZERO;
		}
		return "BASIC".equals(due.guestTier()) ? trial.basicDailyCredits() : trial.verifiedDailyCredits();
	}

	enum GuestGrant {
		CREATED, REPLAY, POOL_EMPTY
	}

	/**
	 * Charges the day's pool and grants the lot in one transaction (joining the caller's, if any). A replay (another
	 * request created the lot first) gives the charge back, so the pool counts each lot once.
	 */
	GuestGrant grantGuest(UUID userId, BigDecimal units, BigDecimal dailyPool, LocalDate today, Instant expiresAt) {
		GuestGrant outcome = transactions.execute(status -> {
			Instant now = clock.instant();
			if (!pool.tryCharge(today, units, dailyPool, now)) {
				return GuestGrant.POOL_EMPTY;
			}
			if (credits.grant(userId, units, CreditSource.GRANT, sourceRef(today), expiresAt).created()) {
				return GuestGrant.CREATED;
			}
			pool.refund(today, units, now);
			return GuestGrant.REPLAY;
		});
		count(outcome == GuestGrant.CREATED ? "granted" : outcome == GuestGrant.POOL_EMPTY ? "pool_empty" : "replay");
		return outcome;
	}

	private void count(String outcome) {
		if (meters != null) {
			meters.counter("qal.usage.guest_daily_grant", "outcome", outcome).increment();
		}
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
		boolean guests = "GUEST".equals(accountType);
		BigDecimal dailyPool = guests ? settings.current().dailyPoolCredits() : null;
		UUID after = new UUID(0, 0);
		int granted = 0;
		int scanned = 0;
		boolean poolEmpty = false;
		for (;;) {
			// recently active users only (session created or used inside the window); users already holding today's
			// lot (a GRANT lot that ends exactly at today's end) are skipped without a transaction
			List<UUID> batch = jdbc.sql("""
					SELECT u.id FROM users u
					WHERE u.account_type = :type AND u.account_status = 'ACTIVE' AND u.deleted_at IS NULL
					  AND (u.account_type <> 'GUEST' OR COALESCE(u.guest_trial_tier, 'VERIFIED') = 'VERIFIED')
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
					if (guests) {
						GuestGrant outcome = grantGuest(userId, units, dailyPool, day, expiresAt);
						if (outcome == GuestGrant.CREATED) {
							granted++;
						}
						else if (outcome == GuestGrant.POOL_EMPTY) {
							poolEmpty = true; // the rest are funded lazily, if the owner raises the pool today
							break;
						}
					}
					else if (credits.grant(userId, units, CreditSource.GRANT, sourceRef, expiresAt).created()) {
						granted++;
					}
				} catch (RuntimeException e) {
					log.warn("daily credit grant skipped user {} ({}): {}", userId, e.getClass().getSimpleName(),
							e.getMessage());
				}
				after = userId;
			}
			if (poolEmpty || batch.size() < properties.dailyGrantBatchSize()) {
				break;
			}
		}
		if (granted > 0 || scanned > 0) {
			log.info("daily credit grant {} for {}: {} granted, {} scanned, ref {}{}", units.stripTrailingZeros(),
					accountType, granted, scanned, sourceRef, poolEmpty ? " (daily guest pool spent)" : "");
		}
	}
}
