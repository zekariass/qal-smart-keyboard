package com.qalsmartkeyboard.usage;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

import com.qalsmartkeyboard.identity.GuestTrialLimits;

/**
 * The owner's guest trial numbers ({@code guest_trial_settings}, V43, ADR 0008 amendment 2026-12-30): the daily free
 * credits of a VERIFIED and of a BASIC guest, the per-connection limit on new BASIC guests and the daily pool shared by
 * all guests. One row, edited in the admin console ({@link GuestTrialAdmin}); read on every grant, so a change applies
 * to the next grant without a restart. Also the {@link GuestTrialLimits} port for guest creation.
 */
class GuestTrialSettings implements GuestTrialLimits {

	/**
	 * One snapshot of the row.
	 *
	 * @param updatedBy the admin of the last change, or null (the migration's defaults)
	 */
	record Values(BigDecimal verifiedDailyCredits, BigDecimal basicDailyCredits, int basicGuestsPerConnection,
			BigDecimal dailyPoolCredits, int revision, UUID updatedBy, Instant updatedAt) {
	}

	/** The V43 defaults, used only if the row is missing (it never is after the migration). */
	static final Values DEFAULTS = new Values(new BigDecimal("5"), new BigDecimal("2"),
			DEFAULT_BASIC_GUESTS_PER_CONNECTION, new BigDecimal("2000"), 1, null, null);

	private final JdbcClient jdbc;

	GuestTrialSettings(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Values current() {
		return read(false);
	}

	/** The row, locked for update (the caller's transaction). */
	Values lockForUpdate() {
		return read(true);
	}

	private Values read(boolean lock) {
		return jdbc.sql("""
				SELECT verified_daily_credits, basic_daily_credits, basic_guests_per_connection, daily_pool_credits,
				       revision, updated_by_user_id, updated_at
				FROM guest_trial_settings WHERE id = 1""" + (lock ? " FOR UPDATE" : ""))
				.query((rs, i) -> new Values(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getInt(3), rs.getBigDecimal(4),
						rs.getInt(5), rs.getObject(6, UUID.class), rs.getTimestamp(7).toInstant()))
				.optional().orElse(DEFAULTS);
	}

	/** Replaces the numbers and bumps the revision; returns the new snapshot. */
	Values update(BigDecimal verified, BigDecimal basic, int perConnection, BigDecimal pool, UUID by, Instant now) {
		jdbc.sql("""
				INSERT INTO guest_trial_settings AS s (id, verified_daily_credits, basic_daily_credits,
				    basic_guests_per_connection, daily_pool_credits, revision, updated_by_user_id, updated_at)
				VALUES (1, :verified, :basic, :perConnection, :pool, 2, :by, :now)
				ON CONFLICT (id) DO UPDATE SET verified_daily_credits = EXCLUDED.verified_daily_credits,
				    basic_daily_credits = EXCLUDED.basic_daily_credits,
				    basic_guests_per_connection = EXCLUDED.basic_guests_per_connection,
				    daily_pool_credits = EXCLUDED.daily_pool_credits, revision = s.revision + 1,
				    updated_by_user_id = EXCLUDED.updated_by_user_id, updated_at = EXCLUDED.updated_at
				""").param("verified", verified).param("basic", basic).param("perConnection", perConnection)
				.param("pool", pool).param("by", by).param("now", Timestamp.from(now)).update();
		return current();
	}

	@Override
	public int basicGuestsPerConnectionPerDay() {
		return Math.max(1, current().basicGuestsPerConnection());
	}
}
