package com.qalsmartkeyboard.usage;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The daily pool of free guest credits ({@code guest_trial_pool_days}, V43, ADR 0008 amendment 2026-12-30): all guest
 * daily grants of one market day together never exceed the pool of that day ({@code daily_pool_credits}). Registered
 * users never draw from it.
 *
 * <p><b>Concurrency.</b> {@link #tryCharge} is one conditional {@code UPDATE ... WHERE granted + units <= pool}: under
 * READ COMMITTED a concurrent charge waits for the row lock and re-checks the condition on the committed value, so the
 * pool is never exceeded, not even by one grant. A charge whose grant turns out to be a replay is given back
 * ({@link #refund}) in the same transaction. The row lock lasts as long as the caller's transaction, which for the
 * grant is short (a few statements, no external call).
 */
class GuestCreditPool {

	private final JdbcClient jdbc;

	GuestCreditPool(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Takes {@code units} from the day's pool when they still fit; must run in the transaction of the grant. */
	boolean tryCharge(LocalDate day, BigDecimal units, BigDecimal pool, Instant now) {
		if (units.compareTo(pool) > 0) {
			return false;
		}
		jdbc.sql("""
				INSERT INTO guest_trial_pool_days (pool_day, granted_credits, updated_at) VALUES (:day, 0, :now)
				ON CONFLICT (pool_day) DO NOTHING""").param("day", day).param("now", Timestamp.from(now)).update();
		return jdbc.sql("""
				UPDATE guest_trial_pool_days SET granted_credits = granted_credits + :units, updated_at = :now
				WHERE pool_day = :day AND granted_credits + :units <= :pool""").param("day", day).param("units", units)
				.param("pool", pool).param("now", Timestamp.from(now)).update() == 1;
	}

	/** Gives back a charge whose grant was not created (a concurrent request granted the lot first). */
	void refund(LocalDate day, BigDecimal units, Instant now) {
		jdbc.sql("""
				UPDATE guest_trial_pool_days SET granted_credits = GREATEST(granted_credits - :units, 0), updated_at = :now
				WHERE pool_day = :day""").param("day", day).param("units", units).param("now", Timestamp.from(now))
				.update();
	}

	/** Credits granted to guests on {@code day} so far. */
	BigDecimal granted(LocalDate day) {
		return jdbc.sql("SELECT granted_credits FROM guest_trial_pool_days WHERE pool_day = :day").param("day", day)
				.query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
	}
}
