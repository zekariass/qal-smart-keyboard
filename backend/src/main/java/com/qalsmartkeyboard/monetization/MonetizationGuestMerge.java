package com.qalsmartkeyboard.monetization;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.identity.GuestMergeParticipant;

/**
 * Guest merge (ADR 0010) for monetisation (audit A2-04 / A4-08): a guest's rewarded-ad history and theme unlocks move
 * to the registered account, so signing in neither re-locks a theme the person earned nor resets the placement's daily
 * limit and cooldown.
 *
 * <ul>
 * <li><b>Reward sessions</b> move first, all of them. A PENDING/VERIFIED session whose AdMob callback arrives after the
 * merge then rewards the target ({@code processVerifiedSsv} grants to the session's current user), and the client,
 * now signed in as the target, can still poll it. The UPDATE waits for a callback that holds the session row, so a
 * reward granted concurrently is on the guest before the theme rows (below) and the credits (usage participant, later)
 * move.</li>
 * <li><b>Theme entitlements</b> move by changing {@code user_id}. Conflict rule: a permanent ACTIVE unlock the target
 * already holds for the same theme wins (unique index {@code ux_theme_permanent_entitlement}); the guest's duplicate
 * is deleted. Temporary unlocks never conflict and simply move.</li>
 * </ul>
 */
@Component
class MonetizationGuestMerge implements GuestMergeParticipant {

	private static final Logger log = LoggerFactory.getLogger(MonetizationGuestMerge.class);

	private final JdbcClient jdbc;

	MonetizationGuestMerge(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public int mergeOrder() {
		return MONETIZATION;
	}

	@Override
	public void mergeGuest(UUID guest, UUID target, Instant now) {
		Timestamp at = Timestamp.from(now);
		int sessions = jdbc.sql("UPDATE reward_sessions SET user_id = :target, updated_at = :now WHERE user_id = :guest")
				.param("target", target).param("now", at).param("guest", guest).update();
		int duplicates = jdbc.sql("""
				DELETE FROM user_theme_entitlements g
				WHERE g.user_id = :guest AND g.expires_at IS NULL AND g.entitlement_status = 'ACTIVE'
				  AND EXISTS (SELECT 1 FROM user_theme_entitlements t
				              WHERE t.user_id = :target AND t.theme_id = g.theme_id
				                AND t.expires_at IS NULL AND t.entitlement_status = 'ACTIVE')
				""").param("guest", guest).param("target", target).update();
		int entitlements = jdbc.sql("""
				UPDATE user_theme_entitlements SET user_id = :target, updated_at = :now WHERE user_id = :guest
				""").param("target", target).param("now", at).param("guest", guest).update();
		if (sessions + duplicates + entitlements > 0) {
			log.info("Guest merge {} -> {}: {} reward session(s) and {} theme entitlement(s) moved, {} duplicate(s) "
					+ "dropped", guest, target, sessions, entitlements, duplicates);
		}
	}
}
