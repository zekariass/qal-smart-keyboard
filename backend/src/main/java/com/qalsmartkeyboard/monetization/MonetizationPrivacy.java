package com.qalsmartkeyboard.monetization;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.identity.ExportRows;
import com.qalsmartkeyboard.identity.ExportWriter;
import com.qalsmartkeyboard.identity.UserDeletionParticipant;
import com.qalsmartkeyboard.identity.UserExportParticipant;

/**
 * Privacy lifecycle of monetisation. Theme entitlements are access state and are deleted with the account. Reward
 * sessions and verified AdMob callback rows are the financial-style evidence of granted credits: they remain attached
 * only to the pseudonymised user id, contain no IP address or free text, and are exported before deletion.
 */
@Component
class MonetizationPrivacy implements UserDeletionParticipant, UserExportParticipant {

	private static final Logger log = LoggerFactory.getLogger(MonetizationPrivacy.class);

	private final JdbcClient jdbc;

	MonetizationPrivacy(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public int deletionOrder() {
		return UserDeletionParticipant.MONETIZATION;
	}

	@Override
	public int exportOrder() {
		return UserExportParticipant.MONETIZATION;
	}

	@Override
	public int purgeUser(UUID userId, Instant now) {
		int entitlements = jdbc.sql("DELETE FROM user_theme_entitlements WHERE user_id = :user").param("user", userId)
				.update();
		log.info("Account deletion {}: {} theme entitlements deleted", userId, entitlements);
		return entitlements;
	}

	@Override
	public void exportUser(UUID userId, ExportWriter out) {
		Map<String, Object> user = Map.of("u", userId);
		out.section("rewardSessions", "Rewarded advertisements",
				"Backend-created rewarded-ad sessions and their snapshotted reward policy.", ExportRows.query(jdbc, """
						SELECT id, placement_code, reward_type, theme_key, country_code, reward_credits,
						       reward_permanent, reward_duration_seconds, ad_unit_id, expected_reward_item,
						       expected_reward_amount, policy_snapshot, session_status, failure_reason, expires_at,
						       verified_at, rewarded_at, created_at
						FROM reward_sessions WHERE user_id = :u ORDER BY created_at, id
						""", user));
		out.section("themeEntitlements", "Theme access",
				"Rewarded theme entitlements, including permanent unlocks and temporary expiry times.",
				ExportRows.query(jdbc, """
						SELECT e.id, t.theme_key, e.unlock_source, e.unlocked_at, e.activation_starts_at, e.expires_at,
						       e.reward_session_id, e.entitlement_status, e.created_at, e.updated_at
						FROM user_theme_entitlements e JOIN themes t ON t.id = e.theme_id
						WHERE e.user_id = :u ORDER BY e.created_at, e.id
						""", user));
		out.excluded("advertisingConfiguration", "Global/placement/geographic advertising configuration is operator configuration, not user data.");
		out.excluded("admobVerificationRows", "AdMob callback rows are linked only through pseudonymous reward sessions and contain no user identifiers beyond that link.");
	}
}
