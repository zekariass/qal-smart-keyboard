package com.qalsmartkeyboard.monetization;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.qalsmartkeyboard.administration.AuditTrail;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdUnitProfileRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdminThemeRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdminThemeUpdate;
import com.qalsmartkeyboard.monetization.MonetizationDtos.PlacementUpdate;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RegionRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RewardRuleRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.SettingsUpdate;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeRewardConfigRequest;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;

/** Administrative management of advertising, geographic rewards and backend themes. Every mutation is audited. */
@Service
class MonetizationAdminService {

	private final JdbcTemplate jdbc;
	private final AuditTrail audit;
	private final MonetizationService service;

	MonetizationAdminService(JdbcTemplate jdbc, AuditTrail audit, MonetizationService service) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.service = service;
	}

	Map<String, Object> settings() {
		Map<String, Object> out = service.adminRow(service.settings());
		out.put("warnings", warnings());
		return out;
	}

	@Transactional
	Map<String, Object> updateSettings(UUID actor, SettingsUpdate r) {
		jdbc.update("""
				UPDATE advertising_settings SET ads_enabled=COALESCE(?,ads_enabled), rewarded_ads_enabled=COALESCE(?,rewarded_ads_enabled),
				    credit_rewards_enabled=COALESCE(?,credit_rewards_enabled), theme_rewards_enabled=COALESCE(?,theme_rewards_enabled),
				    android_enabled=COALESCE(?,android_enabled), premium_theme_access_enabled=COALESCE(?,premium_theme_access_enabled),
				    updated_by_user_id=?, updated_at=NOW() WHERE singleton=TRUE""",
				r.adsEnabled(), r.rewardedAdsEnabled(), r.creditRewardsEnabled(), r.themeRewardsEnabled(), r.androidEnabled(),
				r.premiumThemeAccessEnabled(), actor);
		audit(actor, "ADVERTISING_SETTINGS_UPDATE", "advertising_settings", "global", Map.of());
		return settings();
	}

	List<Map<String, Object>> placements() {
		List<Map<String, Object>> rows = service.rows("""
				SELECT p.*, a.profile_code AS default_ad_unit_profile_code FROM advertising_placements p
				LEFT JOIN admob_ad_unit_profiles a ON a.id=p.default_ad_unit_profile_id ORDER BY p.placement_code""");
		return service.adminRows(rows);
	}

	@Transactional
	Map<String, Object> updatePlacement(UUID actor, String code, PlacementUpdate r) {
		UUID profile = r.defaultAdUnitProfileCode() == null ? null : profileId(r.defaultAdUnitProfileCode());
		int changed = jdbc.update("""
				UPDATE advertising_placements SET enabled=COALESCE(?,enabled), platform=COALESCE(?,platform),
				    default_ad_unit_profile_id=COALESCE(?,default_ad_unit_profile_id), daily_limit=COALESCE(?,daily_limit),
				    cooldown_seconds=COALESCE(?,cooldown_seconds), eligibility=COALESCE(?::jsonb,eligibility),
				    min_app_version=COALESCE(?,min_app_version), updated_at=NOW() WHERE placement_code=?""",
				r.enabled(), r.platform(), profile, r.dailyLimit(), r.cooldownSeconds(),
				r.eligibility() == null ? null : service.writeJson(r.eligibility()), r.minAppVersion(), code);
		if (changed == 0) throw MonetizationErrors.notFound();
		audit(actor, "ADVERTISING_PLACEMENT_UPDATE", "advertising_placement", code, Map.of());
		return service.adminRow(service.row("""
				SELECT p.*, a.profile_code AS default_ad_unit_profile_code FROM advertising_placements p
				LEFT JOIN admob_ad_unit_profiles a ON a.id=p.default_ad_unit_profile_id WHERE p.placement_code=?""", code));
	}

	List<Map<String, Object>> adUnits() {
		return service.adminRows(service.rows("SELECT * FROM admob_ad_unit_profiles ORDER BY platform, profile_code"));
	}

	@Transactional
	Map<String, Object> createAdUnit(UUID actor, AdUnitProfileRequest r) {
		validateAdUnit(r);
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO admob_ad_unit_profiles (id, profile_code, platform, ad_unit_id, environment, expected_reward_item,
				    expected_reward_amount, profile_status, min_app_version, notes, created_by_user_id, updated_by_user_id)
				VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""",
				id, r.profileCode(), r.platform(), r.adUnitId(), valueOr(r.environment(), "TEST"), r.expectedRewardItem(),
				r.expectedRewardAmount(), valueOr(r.status(), "ACTIVE"), r.minAppVersion(), r.notes(), actor, actor);
		audit(actor, "ADMOB_AD_UNIT_CREATE", "admob_ad_unit_profile", r.profileCode(), Map.of("platform", r.platform()));
		return service.adminRow(service.row("SELECT * FROM admob_ad_unit_profiles WHERE id=?", id));
	}

	@Transactional
	Map<String, Object> updateAdUnit(UUID actor, String code, AdUnitProfileRequest r) {
		int changed = jdbc.update("""
				UPDATE admob_ad_unit_profiles SET platform=COALESCE(?,platform), ad_unit_id=COALESCE(?,ad_unit_id),
				    environment=COALESCE(?,environment), expected_reward_item=COALESCE(?,expected_reward_item),
				    expected_reward_amount=COALESCE(?,expected_reward_amount), profile_status=COALESCE(?,profile_status),
				    min_app_version=COALESCE(?,min_app_version), notes=COALESCE(?,notes), updated_by_user_id=?, updated_at=NOW()
				WHERE profile_code=?""",
				r.platform(), r.adUnitId(), r.environment(), r.expectedRewardItem(), r.expectedRewardAmount(), r.status(),
				r.minAppVersion(), r.notes(), actor, code);
		if (changed == 0) throw MonetizationErrors.notFound();
		audit(actor, "ADMOB_AD_UNIT_UPDATE", "admob_ad_unit_profile", code, Map.of());
		return service.adminRow(service.row("SELECT * FROM admob_ad_unit_profiles WHERE profile_code=?", code));
	}

	List<Map<String, Object>> rewardRules() {
		List<Map<String, Object>> rows = service.rows("""
				SELECT r.*, p.profile_code AS ad_unit_profile_code, p.expected_reward_amount, g.region_code
				FROM advertising_reward_rules r JOIN admob_ad_unit_profiles p ON p.id=r.ad_unit_profile_id
				LEFT JOIN reward_regions g ON g.id=r.region_id
				ORDER BY r.scope_type, r.country_code NULLS FIRST, g.region_code NULLS FIRST""");
		List<Map<String, Object>> out = new ArrayList<>();
		for (Map<String, Object> row : rows) {
			Map<String, Object> m = service.adminRow(row);
			m.put("adUnitRewardMatches", MonetizationService.integer(row, "credits")
					.equals(MonetizationService.integer(row, "expected_reward_amount")));
			out.add(m);
		}
		return out;
	}

	@Transactional
	Map<String, Object> upsertRewardRule(UUID actor, String scope, String key, RewardRuleRequest r) {
		if (r.credits() == null || r.credits() <= 0 || r.dailyLimit() == null || r.dailyLimit() < 0
				|| r.cooldownSeconds() == null || r.cooldownSeconds() < 0 || r.adUnitProfileCode() == null) {
			throw MonetizationErrors.invalid("rewardRule", "invalid", "credits, dailyLimit, cooldownSeconds and adUnitProfileCode are required");
		}
		UUID profile = profileId(r.adUnitProfileCode());
		String country = null;
		UUID region = null;
		if ("COUNTRY".equals(scope)) {
			if (key == null || !key.matches("[A-Z]{2}")) throw MonetizationErrors.invalid("countryCode", "invalid", "ISO alpha-2 required");
			country = key;
		}
		else if ("REGION".equals(scope)) {
			region = regionId(key);
		}
		else if (!"GLOBAL".equals(scope)) {
			throw MonetizationErrors.notFound();
		}
		// Partial unique indexes cannot be named in a portable ON CONFLICT target, so resolve manually.
		Map<String, Object> existing = findRule(scope, country, region);
		if (existing == null) {
			jdbc.update("""
					INSERT INTO advertising_reward_rules (scope_type,country_code,region_id,credits,daily_limit,cooldown_seconds,active,
					    ad_unit_profile_id,created_by_user_id,updated_by_user_id) VALUES (?,?,?,?,?,?,?,?,?,?)""",
					scope, country, region, r.credits(), r.dailyLimit(), r.cooldownSeconds(),
					Boolean.FALSE.equals(r.active()) ? false : true, profile, actor, actor);
		}
		else {
			jdbc.update("""
					UPDATE advertising_reward_rules SET credits=?,daily_limit=?,cooldown_seconds=?,active=?,ad_unit_profile_id=?,
					    updated_by_user_id=?,updated_at=NOW() WHERE id=?""",
					r.credits(), r.dailyLimit(), r.cooldownSeconds(), Boolean.FALSE.equals(r.active()) ? false : true, profile,
					actor, MonetizationService.uuid(existing, "id"));
		}
		audit(actor, "ADVERTISING_REWARD_RULE_UPSERT", "advertising_reward_rule", scope + ':' + (key == null ? "GLOBAL" : key),
				Map.of("credits", r.credits()));
		return rewardRules().stream().filter(m -> scope.equals(m.get("scope_type"))
				&& (key == null || key.equals(m.get("country_code")) || key.equals(m.get("region_code")))).findFirst().orElseThrow();
	}

	private Map<String, Object> findRule(String scope, String country, UUID region) {
		if ("GLOBAL".equals(scope)) return service.row("SELECT id FROM advertising_reward_rules WHERE scope_type='GLOBAL'");
		if ("COUNTRY".equals(scope)) return service.row("SELECT id FROM advertising_reward_rules WHERE scope_type='COUNTRY' AND country_code=?", country);
		return service.row("SELECT id FROM advertising_reward_rules WHERE scope_type='REGION' AND region_id=?", region);
	}

	List<Map<String, Object>> regions() {
		List<Map<String, Object>> out = new ArrayList<>();
		for (Map<String, Object> r : service.rows("SELECT * FROM reward_regions ORDER BY priority DESC, region_code")) {
			Map<String, Object> m = service.adminRow(r);
			m.put("countries", jdbc.queryForList("SELECT country_code FROM reward_region_countries WHERE region_id=? ORDER BY country_code",
					String.class, MonetizationService.uuid(r, "id")));
			out.add(m);
		}
		return out;
	}

	@Transactional
	Map<String, Object> upsertRegion(UUID actor, String existingCode, RegionRequest r) {
		String code = existingCode == null ? r.regionCode() : existingCode;
		if (code == null || !code.matches("[A-Z][A-Z0-9_]{1,59}") || r.displayName() == null || r.displayName().isBlank()) {
			throw MonetizationErrors.invalid("regionCode", "invalid", "A region code and display name are required");
		}
		UUID id;
		if (existingCode == null) {
			id = UUID.randomUUID();
			jdbc.update("INSERT INTO reward_regions (id,region_code,display_name,active,priority,created_by_user_id,updated_by_user_id) VALUES (?,?,?,?,?,?,?)",
					id, code, r.displayName(), r.active() == null || r.active(), r.priority() == null ? 0 : r.priority(), actor, actor);
		}
		else {
			Map<String, Object> old = service.row("SELECT id FROM reward_regions WHERE region_code=?", code);
			if (old == null) throw MonetizationErrors.notFound();
			id = MonetizationService.uuid(old, "id");
			jdbc.update("UPDATE reward_regions SET display_name=?, active=COALESCE(?,active), priority=COALESCE(?,priority), updated_by_user_id=?, updated_at=NOW() WHERE id=?",
					r.displayName(), r.active(), r.priority(), actor, id);
		}
		if (r.countries() != null) {
			jdbc.update("DELETE FROM reward_region_countries WHERE region_id=?", id);
			for (String raw : r.countries()) {
				String country = raw == null ? "" : raw.trim().toUpperCase();
				if (!country.matches("[A-Z]{2}")) throw MonetizationErrors.invalid("countries", "invalid", "Countries must be ISO alpha-2");
				jdbc.update("DELETE FROM reward_region_countries WHERE country_code=?", country); // explicit reassignment
				jdbc.update("INSERT INTO reward_region_countries (region_id,country_code) VALUES (?,?)", id, country);
			}
		}
		audit(actor, existingCode == null ? "REWARD_REGION_CREATE" : "REWARD_REGION_UPDATE", "reward_region", code, Map.of());
		return regions().stream().filter(m -> code.equals(m.get("region_code"))).findFirst().orElseThrow();
	}

	@Transactional
	void deleteRegion(UUID actor, String code) {
		UUID id = regionId(code);
		jdbc.update("DELETE FROM reward_regions WHERE id=?", id);
		audit(actor, "REWARD_REGION_DELETE", "reward_region", code, Map.of());
	}

	List<Map<String, Object>> themes() {
		List<Map<String, Object>> rows = service.rows("SELECT * FROM themes ORDER BY display_order, theme_key");
		return service.adminRows(rows);
	}

	@Transactional
	Map<String, Object> createTheme(UUID actor, AdminThemeRequest r) {
		validateThemeRequest(r.themeId(), r.accessType(), r.publicationStatus(), r.manifest());
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO themes (id,theme_key,display_name,description,preview_image_url,manifest,display_order,supported_languages,
				    supported_layouts,access_type,publication_status,published_at,created_by_user_id,updated_by_user_id)
				VALUES (?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?)""",
				id, r.themeId(), r.name(), r.description(), r.previewImageUrl(), service.writeJson(r.manifest()),
				r.displayOrder() == null ? 100 : r.displayOrder(), sqlArray(r.supportedLanguages()), sqlArray(r.supportedLayouts()),
				r.accessType(), valueOr(r.publicationStatus(), "DRAFT"), "PUBLISHED".equals(r.publicationStatus()) ? Timestamp.from(java.time.Instant.now()) : null,
				actor, actor);
		audit(actor, "THEME_CREATE", "theme", r.themeId(), Map.of("accessType", r.accessType()));
		return service.adminRow(service.row("SELECT * FROM themes WHERE id=?", id));
	}

	@Transactional
	Map<String, Object> updateTheme(UUID actor, String key, AdminThemeUpdate r) {
		Map<String, Object> old = service.row("SELECT * FROM themes WHERE theme_key=?", key);
		if (old == null) throw MonetizationErrors.notFound();
		if (r.manifest() != null) ThemeManifests.validate(r.manifest());
		if (r.accessType() != null && !r.accessType().matches("FREE|PREMIUM|REWARDED_AD"))
			throw MonetizationErrors.invalid("accessType", "invalid", "Unknown access type");
		if (r.publicationStatus() != null && !r.publicationStatus().matches("DRAFT|PUBLISHED|UNPUBLISHED|ARCHIVED"))
			throw MonetizationErrors.invalid("publicationStatus", "invalid", "Unknown publication status");
		jdbc.update("""
				UPDATE themes SET display_name=COALESCE(?,display_name), description=COALESCE(?,description),
				    preview_image_url=COALESCE(?,preview_image_url), manifest=COALESCE(?::jsonb,manifest),
				    manifest_version=manifest_version + CASE WHEN ?::jsonb IS NULL THEN 0 ELSE 1 END,
				    display_order=COALESCE(?,display_order), supported_languages=COALESCE(?,supported_languages),
				    supported_layouts=COALESCE(?,supported_layouts), access_type=COALESCE(?,access_type),
				    publication_status=COALESCE(?,publication_status), published_at=CASE WHEN ?='PUBLISHED' AND published_at IS NULL THEN NOW() ELSE published_at END,
				    updated_by_user_id=?,updated_at=NOW() WHERE theme_key=?""",
				r.name(), r.description(), r.previewImageUrl(), r.manifest() == null ? null : service.writeJson(r.manifest()),
				r.manifest() == null ? null : service.writeJson(r.manifest()), r.displayOrder(), sqlArray(r.supportedLanguages()),
				sqlArray(r.supportedLayouts()), r.accessType(), r.publicationStatus(), r.publicationStatus(), actor, key);
		audit(actor, "THEME_UPDATE", "theme", key, Map.of());
		return service.adminRow(service.row("SELECT * FROM themes WHERE theme_key=?", key));
	}

	Map<String, Object> themeReward(String key) {
		Map<String, Object> row = service.row("""
				SELECT c.*, p.profile_code AS ad_unit_profile_code FROM theme_reward_configs c JOIN themes t ON t.id=c.theme_id
				LEFT JOIN admob_ad_unit_profiles p ON p.id=c.ad_unit_profile_id WHERE t.theme_key=?""", key);
		return service.adminRow(row);
	}

	@Transactional
	Map<String, Object> updateThemeReward(UUID actor, String key, ThemeRewardConfigRequest r) {
		Map<String, Object> theme = service.row("SELECT id FROM themes WHERE theme_key=?", key);
		if (theme == null) throw MonetizationErrors.notFound();
		UUID themeId = MonetizationService.uuid(theme, "id");
		UUID profile = r.adUnitProfileCode() == null ? null : profileId(r.adUnitProfileCode());
		boolean permanent = r.permanent() == null || r.permanent();
		if (!permanent && (r.durationSeconds() == null || r.durationSeconds() <= 0))
			throw MonetizationErrors.invalid("durationSeconds", "required", "Temporary theme access needs a positive duration");
		jdbc.update("""
				INSERT INTO theme_reward_configs (theme_id,enabled,ad_unit_profile_id,reward_duration_type,duration_seconds,repeat_activation,
				    daily_limit,cooldown_seconds,active) VALUES (?,?,?,?,?,?,?,?,?)
				ON CONFLICT (theme_id) DO UPDATE SET enabled=EXCLUDED.enabled,ad_unit_profile_id=EXCLUDED.ad_unit_profile_id,
				    reward_duration_type=EXCLUDED.reward_duration_type,duration_seconds=EXCLUDED.duration_seconds,
				    repeat_activation=EXCLUDED.repeat_activation,daily_limit=EXCLUDED.daily_limit,cooldown_seconds=EXCLUDED.cooldown_seconds,
				    active=EXCLUDED.active,updated_at=NOW()""",
				themeId, r.enabled() != null && r.enabled(), profile, permanent ? "PERMANENT" : "TEMPORARY",
				permanent ? null : r.durationSeconds(), r.repeatActivation() == null || r.repeatActivation(),
				r.dailyLimit() == null ? 1 : r.dailyLimit(), r.cooldownSeconds() == null ? 300 : r.cooldownSeconds(),
				r.active() == null || r.active());
		audit(actor, "THEME_REWARD_CONFIG_UPDATE", "theme", key, Map.of("permanent", permanent));
		return themeReward(key);
	}

	Map<String, Object> overview() {
		Map<String, Object> out = settings();
		out.put("completedRewardedAds", count("SELECT count(*) FROM reward_sessions WHERE session_status='REWARDED'"));
		out.put("creditsAwarded", count("SELECT COALESCE(sum(reward_credits),0) FROM reward_sessions WHERE reward_type='CREDITS' AND session_status='REWARDED'"));
		out.put("themesUnlocked", count("SELECT count(*) FROM user_theme_entitlements WHERE unlock_source='REWARDED_AD'"));
		out.put("verificationFailures", count("SELECT count(*) FROM admob_ssv_transactions WHERE verification_status='REJECTED'"));
		out.put("pendingSessions", count("SELECT count(*) FROM reward_sessions WHERE session_status IN ('PENDING','VERIFIED') AND expires_at>NOW()"));
		return out;
	}

	List<Map<String, Object>> rewardTransactions(int limit) {
		return service.adminRows(service.rows("""
				SELECT s.id AS session_id,s.user_id,s.reward_type,s.placement_code,s.country_code,g.region_code,s.theme_key,
				    s.reward_credits,t.transaction_id AS admob_transaction_id,t.verification_status,s.created_at,s.rewarded_at
				FROM reward_sessions s LEFT JOIN reward_regions g ON g.id=s.region_id
				LEFT JOIN admob_ssv_transactions t ON t.reward_session_id=s.id
				ORDER BY s.created_at DESC LIMIT ?""", Math.min(Math.max(limit, 1), 200)));
	}

	List<Map<String, Object>> auditEvents(int limit) {
		return service.adminRows(service.rows("""
				SELECT id,actor_type,actor_user_id,action_code,entity_type,entity_id,outcome,created_at,metadata
				FROM audit_events WHERE entity_type IN ('advertising_settings','advertising_placement','admob_ad_unit_profile',
				    'advertising_reward_rule','reward_region','theme') ORDER BY created_at DESC LIMIT ?""",
				Math.min(Math.max(limit, 1), 200)));
	}

	private List<String> warnings() {
		List<String> out = new ArrayList<>();
		for (Map<String, Object> r : rewardRules()) {
			if (Boolean.FALSE.equals(r.get("adUnitRewardMatches"))) {
				out.add("REWARD_AD_UNIT_MISMATCH:" + r.get("scope_type") + ':' + (r.get("country_code") == null ? r.get("region_code") : r.get("country_code")));
			}
		}
		if (count("SELECT count(*) FROM admob_ad_unit_profiles WHERE profile_status='ACTIVE' AND environment='PRODUCTION'") == 0) {
			out.add("NO_ACTIVE_PRODUCTION_AD_UNIT");
		}
		return out;
	}

	private long count(String sql) {
		Long n = jdbc.queryForObject(sql, Long.class);
		return n == null ? 0 : n;
	}

	private UUID profileId(String code) {
		Map<String, Object> row = service.row("SELECT id FROM admob_ad_unit_profiles WHERE profile_code=?", code);
		if (row == null) throw MonetizationErrors.invalid("adUnitProfileCode", "unknown", "Unknown ad-unit profile");
		return MonetizationService.uuid(row, "id");
	}

	private UUID regionId(String code) {
		Map<String, Object> row = service.row("SELECT id FROM reward_regions WHERE region_code=?", code);
		if (row == null) throw MonetizationErrors.invalid("regionCode", "unknown", "Unknown region");
		return MonetizationService.uuid(row, "id");
	}

	private void validateAdUnit(AdUnitProfileRequest r) {
		if (r.adUnitId() == null || r.adUnitId().isBlank() || r.expectedRewardAmount() == null || r.expectedRewardAmount() <= 0
				|| r.expectedRewardItem() == null || r.expectedRewardItem().isBlank()) {
			throw MonetizationErrors.invalid("adUnit", "invalid", "adUnitId, expectedRewardItem and a positive expectedRewardAmount are required");
		}
	}

	private void validateThemeRequest(String key, String accessType, String publication, tools.jackson.databind.JsonNode manifest) {
		if (key == null || !key.matches("[a-z][a-z0-9_]{0,39}")) throw MonetizationErrors.invalid("themeId", "invalid", "Invalid theme id");
		if (accessType == null || !accessType.matches("FREE|PREMIUM|REWARDED_AD"))
			throw MonetizationErrors.invalid("accessType", "invalid", "Unknown access type");
		if (publication != null && !publication.matches("DRAFT|PUBLISHED|UNPUBLISHED|ARCHIVED"))
			throw MonetizationErrors.invalid("publicationStatus", "invalid", "Unknown publication status");
		ThemeManifests.validate(manifest);
	}

	private Object sqlArray(List<String> values) {
		if (values == null) return null;
		return values.toArray(new String[0]);
	}

	private void audit(UUID actor, String action, String entityType, String entityId, Map<String, ?> metadata) {
		audit.record(new AuditTrail.Entry(actor, null, action, entityType, entityId, AuditTrail.Outcome.SUCCESS, metadata));
	}

	private static String valueOr(String value, String fallback) {
		return value == null ? fallback : value;
	}
}
