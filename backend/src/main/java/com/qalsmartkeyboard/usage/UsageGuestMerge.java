package com.qalsmartkeyboard.usage;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.entitlements.FeatureEntitlement;
import com.qalsmartkeyboard.entitlements.MeteringUnit;
import com.qalsmartkeyboard.entitlements.ResolvedEntitlements;
import com.qalsmartkeyboard.identity.GuestMergeParticipant;

/**
 * Guest merge (B2.6, ADR 0010) for metering: <b>the guest's consumption in its current windows carries over</b> to the
 * registered account, so signing in can never reset an allowance (SD 9.1 "remaining trial usage moves", SD 15.3).
 * Without this, a person could use the guest trial, sign in and use the full registered allowance of the same day on
 * top.
 *
 * <p>For every {@code usage_counters} row of the guest whose window has not ended ({@code period_end > now}) and that
 * has consumption, {@code used_units + reserved_units} (an in-flight reservation counts as used: conservative; it is
 * settled or released on the guest's counter later) is added to the {@code used_units} of the target's counter for
 * <b>the window the metering engine computes for the target now</b> (B4.2, ADR 0011: the target's plan, reset period,
 * paid-period anchor and time zone). The guest's window may overlap the target's without being equal (another time
 * zone, a DAILY guest window against an anchored MONTHLY one, ...): the consumption always lands in exactly the counter
 * the engine locks on the target's next reserve, so it is neither lost nor counted twice. Allowances are never summed:
 * the target's plan limit applies to the combined consumption. A feature the target cannot meter (not in the active
 * catalogue, or unit NONE) carries nothing.
 *
 * <p>Not moved, on purpose: the guest's counters stay as they are (history; {@code usage_events} and
 * {@code usage_reservations} reference them), and {@code usage_events} is an append-only ledger keyed by subject id.
 * Credits move with the guest (TIME_BASED_V3): guests cannot buy (SD 9.1), but the daily credit grant is theirs —
 * their lots are rehomed to the target's credit account (created when missing) so free usage is not lost by
 * registering. Subscriptions are not touched: guests hold none.
 */
@Component
class UsageGuestMerge implements GuestMergeParticipant {

	private static final Logger log = LoggerFactory.getLogger(UsageGuestMerge.class);

	private final JdbcClient jdbc;
	private final EntitlementResolver entitlements;
	private final Credits credits;
	private final UsageCounters counters;
	private final UserWindows windows;

	UsageGuestMerge(JdbcClient jdbc, EntitlementResolver entitlements, UsageProperties properties, Credits credits) {
		this.jdbc = jdbc;
		this.entitlements = entitlements;
		this.credits = credits;
		this.counters = new UsageCounters(jdbc);
		this.windows = new UserWindows(jdbc, properties.zone());
	}

	@Override
	public int mergeOrder() {
		return USAGE;
	}

	private record Consumption(String feature, long units) {
	}

	@Override
	public void mergeGuest(UUID guest, UUID target, Instant now) {
		List<Consumption> current = jdbc.sql("""
				SELECT feature_code, used_units + reserved_units AS units
				FROM usage_counters
				WHERE subject_type = 'USER' AND user_id = :guest AND period_end > :now
				  AND used_units + reserved_units > 0
				ORDER BY feature_code, period_start
				FOR UPDATE
				""").param("guest", guest).param("now", Timestamp.from(now))
				.query((rs, n) -> new Consumption(rs.getString("feature_code"), rs.getLong("units")))
				.list();
		if (!current.isEmpty()) {
			carryUsage(guest, target, now, current);
		}
		// in-flight reservations belong to the target now: settling one charges the moved credit account
		int reservations = jdbc.sql("""
				UPDATE usage_reservations SET user_id = :target
				WHERE user_id = :guest AND reservation_status = 'RESERVED'
				""").param("target", target).param("guest", guest).update();
		if (reservations > 0) {
			log.info("Guest merge {} -> {}: {} in-flight reservation(s) reassigned", guest, target, reservations);
		}
		carryCredits(guest, target, now);
	}

	private void carryUsage(UUID guest, UUID target, Instant now, List<Consumption> current) {
		ResolvedEntitlements resolved = entitlements.resolve(target, now);
		long carried = 0;
		int counted = 0;
		for (Consumption c : current) {
			Optional<FeatureEntitlement> feature = resolved.feature(c.feature())
					.filter(f -> f.unit() != MeteringUnit.NONE);
			if (feature.isEmpty()) {
				continue;
			}
			UsageWindow window = windows.current(target, feature.get(), resolved.plan(), now);
			UsageCounters.Counter counter = counters.lock(target, c.feature(), window, now);
			counters.addUsed(counter.id(), c.units(), now);
			carried += c.units();
			counted++;
		}
		log.info("Guest merge {} -> {}: {} unit(s) of current usage carried over in {} counter update(s)", guest,
				target, carried, counted);
	}

	/**
	 * Rehomes the guest's credits to the target (TIME_BASED_V3). The ledger is append-only and references lots by
	 * (lot, account), so lots can never move accounts: when the target has no credit account of its own the guest's
	 * account is reassigned wholesale — audit-perfect, nothing else changes. When both sides have accounts the
	 * guest's remaining balance is granted to the target as one ADJUSTMENT lot (idempotent by the merge reference)
	 * and the guest's lots are emptied; the guest account's ledger keeps the audit of its life up to the merge.
	 */
	private void carryCredits(UUID guest, UUID target, Instant now) {
		List<UUID> accounts = jdbc.sql("""
				SELECT id, user_id FROM ai_credit_accounts WHERE user_id IN (:guest, :target) ORDER BY id FOR UPDATE
				""").param("guest", guest).param("target", target)
				.query((rs, n) -> rs.getObject("user_id", UUID.class)).list();
		if (!accounts.contains(guest)) {
			return; // the guest never held credits
		}
		if (!accounts.contains(target)) {
			jdbc.sql("UPDATE ai_credit_accounts SET user_id = :target, updated_at = :now WHERE user_id = :guest")
					.param("target", target).param("now", Timestamp.from(now)).param("guest", guest).update();
			log.info("Guest merge {} -> {}: credit account reassigned", guest, target);
			return;
		}
		BigDecimal balance = jdbc.sql("SELECT balance_units FROM ai_credit_accounts WHERE user_id = :guest")
				.param("guest", guest).query(BigDecimal.class).single();
		if (balance.signum() <= 0) {
			return;
		}
		credits.grant(target, balance, CreditSource.ADJUSTMENT, "guest-merge:" + guest, null);
		int emptied = jdbc.sql("""
				UPDATE ai_credit_lots SET remaining_units = 0, updated_at = :now
				WHERE credit_account_id = (SELECT id FROM ai_credit_accounts WHERE user_id = :guest) AND remaining_units > 0
				""").param("now", Timestamp.from(now)).param("guest", guest).update();
		jdbc.sql("UPDATE ai_credit_accounts SET balance_units = 0, updated_at = :now WHERE user_id = :guest")
				.param("now", Timestamp.from(now)).param("guest", guest).update();
		log.info("Guest merge {} -> {}: {} credit unit(s) re-granted to the target, {} lot(s) emptied", guest, target,
				balance, emptied);
	}
}
