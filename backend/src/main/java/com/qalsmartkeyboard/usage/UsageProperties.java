package com.qalsmartkeyboard.usage;

import java.time.DateTimeException;
import java.time.Duration;
import java.math.BigDecimal;
import java.time.ZoneId;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param defaultTimeZone    window time zone when {@code users.time_zone} is missing or not a valid zone id (SD 15.3:
 *                           the market time zone, default {@code Africa/Addis_Ababa})
 * @param reservationTtl     how long a reservation lives before the sweeper may release it (SD 15.3: 15 minutes)
 * @param sweeperEnabled     run the expiry sweeper as a db-scheduler recurring task
 * @param sweepInterval      delay between sweeper runs
 * @param sweepBatchSize     reservations examined per sweeper batch (the run continues while batches are full)
 * @param creditExpiryEnabled run the credit lot expiry job (B4.3) as a db-scheduler recurring task
 * @param creditExpiryInterval delay between expiry job runs (SD 15.4: daily; shorter keeps the ledger current)
 * @param creditExpiryBatchSize lots expired per batch (the run continues while batches are full)
 * @param dailyGrantEnabled   run the daily free credit grant (V35) as a db-scheduler recurring task
 * @param dailyGrantInterval  delay between grant job runs (idempotent per market day, so frequency is harmless)
 * @param dailyGrantRegisteredCredits credits granted to each registered user without an active paid subscription per
 *                           market day; 0 (the default) disables it — the simplified model grants guests only
 * @param dailyGrantBatchSize users scanned per batch (the run continues while batches are full)
 * @param dailyGrantActiveWithin the job pre-funds only users with a session created or used this recently; everyone
 *                           else is funded lazily on first use of the day (so dormant guests cost nothing)
 *
 * <p>The guests' amounts (VERIFIED and BASIC tier), the per-connection limit and the daily guest pool are not settings
 * here: they live in {@code guest_trial_settings} and are edited in the admin console (ADR 0008 amendment 2026-12-30).
 */
@ConfigurationProperties("qal.usage")
record UsageProperties(@DefaultValue("Africa/Addis_Ababa") String defaultTimeZone,
		@DefaultValue("15m") Duration reservationTtl, @DefaultValue("true") boolean sweeperEnabled,
		@DefaultValue("1m") Duration sweepInterval, @DefaultValue("100") int sweepBatchSize,
		@DefaultValue("true") boolean creditExpiryEnabled, @DefaultValue("1h") Duration creditExpiryInterval,
		@DefaultValue("100") int creditExpiryBatchSize,
		@DefaultValue("true") boolean dailyGrantEnabled, @DefaultValue("1h") Duration dailyGrantInterval,
		@DefaultValue("0") BigDecimal dailyGrantRegisteredCredits,
		@DefaultValue("500") int dailyGrantBatchSize, @DefaultValue("7d") Duration dailyGrantActiveWithin) {

	UsageProperties {
		try {
			ZoneId.of(defaultTimeZone);
		} catch (DateTimeException | NullPointerException e) {
			throw new IllegalArgumentException("qal.usage.default-time-zone must be a valid zone id", e);
		}
		if (reservationTtl.isNegative() || reservationTtl.isZero()) {
			throw new IllegalArgumentException("qal.usage.reservation-ttl must be positive");
		}
		if (sweepInterval.isNegative() || sweepInterval.isZero()) {
			throw new IllegalArgumentException("qal.usage.sweep-interval must be positive");
		}
		if (sweepBatchSize < 1) {
			throw new IllegalArgumentException("qal.usage.sweep-batch-size must be positive");
		}
		if (creditExpiryInterval.isNegative() || creditExpiryInterval.isZero()) {
			throw new IllegalArgumentException("qal.usage.credit-expiry-interval must be positive");
		}
		if (creditExpiryBatchSize < 1) {
			throw new IllegalArgumentException("qal.usage.credit-expiry-batch-size must be positive");
		}
		if (dailyGrantInterval.isNegative() || dailyGrantInterval.isZero()) {
			throw new IllegalArgumentException("qal.usage.daily-grant-interval must be positive");
		}
		if (dailyGrantRegisteredCredits.signum() < 0) {
			throw new IllegalArgumentException("qal.usage.daily-grant-registered-credits must not be negative");
		}
		if (dailyGrantBatchSize < 1) {
			throw new IllegalArgumentException("qal.usage.daily-grant-batch-size must be positive");
		}
		if (dailyGrantActiveWithin.isNegative() || dailyGrantActiveWithin.isZero()) {
			throw new IllegalArgumentException("qal.usage.daily-grant-active-within must be positive");
		}
	}

	ZoneId zone() {
		return ZoneId.of(defaultTimeZone);
	}
}
