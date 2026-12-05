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
		boolean accountMoved = carryCredits(guest, target, now);
		// in-flight reservations belong to the target now. A reservation holding credits keeps settling against the
		// account its hold was drawn from: when that account moved to the target the reservation moves with it; when
		// the guest's account stays behind (the target had its own), the reservation stays on the guest so settle finds
		// its hold (A2-04). Its counter is the guest's either way. Known limit: the unused part of such a hold, returned
		// when it settles after the merge, stays on the merged guest's account (at most one request's estimate).
		int reservations = jdbc.sql("""
				UPDATE usage_reservations SET user_id = :target
				WHERE user_id = :guest AND reservation_status = 'RESERVED' AND (:moved OR credits_held = 0)
				""").param("target", target).param("guest", guest).param("moved", accountMoved).update();
		if (reservations > 0) {
			log.info("Guest merge {} -> {}: {} in-flight reservation(s) reassigned", guest, target, reservations);
		}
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
	 * account is reassigned wholesale — audit-perfect, nothing else changes. When both sides have accounts every live
	 * guest lot (remaining units, not expired) is granted to the target as an ADJUSTMENT lot <b>with the same expiry</b>
	 * (idempotent by {@code guest-merge:<lot id>}), so a daily grant that ends tonight still ends tonight (A2-03), and
	 * the guest lot is emptied through an ADJUSTMENT ledger row, so the guest's ledger keeps summing to its lots.
	 * Expired-but-unswept lots are left for the expiry job and never carried. Lots that would expire within a minute are
	 * left too, as a grant must expire after the grant time.
	 *
	 * @return true when the guest's account was reassigned to the target as a whole
	 */
	private boolean carryCredits(UUID guest, UUID target, Instant now) {
		List<UUID> accounts = jdbc.sql("""
				SELECT id, user_id FROM ai_credit_accounts WHERE user_id IN (:guest, :target) ORDER BY id FOR UPDATE
				""").param("guest", guest).param("target", target)
				.query((rs, n) -> rs.getObject("user_id", UUID.class)).list();
		if (!accounts.contains(guest)) {
			return false; // the guest never held credits
		}
		if (!accounts.contains(target)) {
			jdbc.sql("UPDATE ai_credit_accounts SET user_id = :target, updated_at = :now WHERE user_id = :guest")
					.param("target", target).param("now", Timestamp.from(now)).param("guest", guest).update();
			log.info("Guest merge {} -> {}: credit account reassigned", guest, target);
			return true;
		}
		List<LiveLot> lots = jdbc.sql("""
				SELECT l.id, l.remaining_units, l.expires_at
				FROM ai_credit_lots l JOIN ai_credit_accounts a ON a.id = l.credit_account_id
				WHERE a.user_id = :guest AND l.remaining_units > 0
				  AND (l.expires_at IS NULL OR l.expires_at > :cutoff)
				ORDER BY l.expires_at NULLS LAST, l.created_at, l.id
				""").param("guest", guest).param("cutoff", Timestamp.from(now.plus(CARRY_MARGIN)))
				.query((rs, n) -> {
					Timestamp expires = rs.getTimestamp("expires_at");
					return new LiveLot(rs.getObject("id", UUID.class), rs.getBigDecimal("remaining_units"),
							expires == null ? null : expires.toInstant());
				}).list();
		BigDecimal carried = BigDecimal.ZERO;
		for (LiveLot lot : lots) {
			String ref = "guest-merge:" + lot.id();
			credits.grant(target, lot.remaining(), CreditSource.ADJUSTMENT, ref, lot.expiresAt());
			credits.adjust(guest, lot.id(), lot.remaining().negate(), ref, "carried to " + target + " on guest merge");
			carried = carried.add(lot.remaining());
		}
		if (!lots.isEmpty()) {
			log.info("Guest merge {} -> {}: {} credit unit(s) in {} lot(s) re-granted to the target", guest, target,
					carried, lots.size());
		}
		return false;
	}

	/** Margin before a lot's expiry inside which it is not carried (a grant must expire after the grant time). */
	private static final java.time.Duration CARRY_MARGIN = java.time.Duration.ofMinutes(1);

	private record LiveLot(UUID id, BigDecimal remaining, Instant expiresAt) {
	}
}
