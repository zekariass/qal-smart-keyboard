package com.qalsmartkeyboard.monetization;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.administration.AdminAccess;
import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdUnitProfileRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdminThemeRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdminThemeUpdate;
import com.qalsmartkeyboard.monetization.MonetizationDtos.PlacementUpdate;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RegionRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RewardRuleRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.SettingsUpdate;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeRewardConfigRequest;

/** Administrative monetisation API. Uses the existing interim admin RBAC/audit surface. */
@RestController
class AdminMonetizationController {

	static final String ADS_READ = "ads:read";
	static final String ADS_MANAGE = "ads:manage";
	static final String THEMES_READ = "themes:read";
	static final String THEMES_MANAGE = "themes:manage";
	static final String REWARDS_READ = "rewards:read";

	private final AdminAccess access;
	private final MonetizationAdminService service;

	AdminMonetizationController(AdminAccess access, MonetizationAdminService service) {
		this.access = access;
		this.service = service;
	}

	@GetMapping("/admin/v1/advertising/settings")
	Map<String, Object> settings(@AuthenticationPrincipal AuthenticatedUser user) {
		access.require(user, ADS_READ, "ADVERTISING_SETTINGS_READ", "advertising_settings", "global");
		return service.settings();
	}

	@PutMapping("/admin/v1/advertising/settings")
	Map<String, Object> updateSettings(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody SettingsUpdate body) {
		access.require(user, ADS_MANAGE, "ADVERTISING_SETTINGS_UPDATE", "advertising_settings", "global");
		return service.updateSettings(user.userId(), body);
	}

	@GetMapping("/admin/v1/advertising/placements")
	List<Map<String, Object>> placements(@AuthenticationPrincipal AuthenticatedUser user) {
		access.require(user, ADS_READ, "ADVERTISING_PLACEMENTS_READ", "advertising_placement", null);
		return service.placements();
	}

	@PutMapping("/admin/v1/advertising/placements/{code}")
	Map<String, Object> updatePlacement(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String code,
			@RequestBody PlacementUpdate body) {
		access.require(user, ADS_MANAGE, "ADVERTISING_PLACEMENT_UPDATE", "advertising_placement", code);
		return service.updatePlacement(user.userId(), code, body);
	}

	@GetMapping("/admin/v1/advertising/ad-unit-profiles")
	List<Map<String, Object>> adUnits(@AuthenticationPrincipal AuthenticatedUser user) {
		access.require(user, ADS_READ, "ADMOB_AD_UNITS_READ", "admob_ad_unit_profile", null);
		return service.adUnits();
	}

	@PostMapping("/admin/v1/advertising/ad-unit-profiles")
	Map<String, Object> createAdUnit(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody AdUnitProfileRequest body) {
		access.require(user, ADS_MANAGE, "ADMOB_AD_UNIT_CREATE", "admob_ad_unit_profile", body.profileCode());
		return service.createAdUnit(user.userId(), body);
	}

	@PatchMapping("/admin/v1/advertising/ad-unit-profiles/{code}")
	Map<String, Object> updateAdUnit(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String code,
			@RequestBody AdUnitProfileRequest body) {
		access.require(user, ADS_MANAGE, "ADMOB_AD_UNIT_UPDATE", "admob_ad_unit_profile", code);
		return service.updateAdUnit(user.userId(), code, body);
	}

	@GetMapping("/admin/v1/advertising/reward-rules")
	List<Map<String, Object>> rewardRules(@AuthenticationPrincipal AuthenticatedUser user) {
		access.require(user, ADS_READ, "ADVERTISING_REWARD_RULES_READ", "advertising_reward_rule", null);
		return service.rewardRules();
	}

	@PutMapping("/admin/v1/advertising/reward-rules/default")
	Map<String, Object> defaultRule(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody RewardRuleRequest body) {
		access.require(user, ADS_MANAGE, "ADVERTISING_REWARD_RULE_UPSERT", "advertising_reward_rule", "GLOBAL");
		return service.upsertRewardRule(user.userId(), "GLOBAL", null, body);
	}

	@PutMapping("/admin/v1/advertising/reward-rules/countries/{country}")
	Map<String, Object> countryRule(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String country,
			@RequestBody RewardRuleRequest body) {
		access.require(user, ADS_MANAGE, "ADVERTISING_REWARD_RULE_UPSERT", "advertising_reward_rule", country);
		return service.upsertRewardRule(user.userId(), "COUNTRY", country.toUpperCase(), body);
	}

	@PutMapping("/admin/v1/advertising/reward-rules/regions/{region}")
	Map<String, Object> regionRule(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String region,
			@RequestBody RewardRuleRequest body) {
		access.require(user, ADS_MANAGE, "ADVERTISING_REWARD_RULE_UPSERT", "advertising_reward_rule", region);
		return service.upsertRewardRule(user.userId(), "REGION", region, body);
	}

	@GetMapping("/admin/v1/advertising/reward-regions")
	List<Map<String, Object>> regions(@AuthenticationPrincipal AuthenticatedUser user) {
		access.require(user, ADS_READ, "REWARD_REGIONS_READ", "reward_region", null);
		return service.regions();
	}

	@PostMapping("/admin/v1/advertising/reward-regions")
	Map<String, Object> createRegion(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody RegionRequest body) {
		access.require(user, ADS_MANAGE, "REWARD_REGION_CREATE", "reward_region", body.regionCode());
		return service.upsertRegion(user.userId(), null, body);
	}

	@PutMapping("/admin/v1/advertising/reward-regions/{code}")
	Map<String, Object> updateRegion(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String code,
			@RequestBody RegionRequest body) {
		access.require(user, ADS_MANAGE, "REWARD_REGION_UPDATE", "reward_region", code);
		return service.upsertRegion(user.userId(), code, body);
	}

	@DeleteMapping("/admin/v1/advertising/reward-regions/{code}")
	void deleteRegion(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String code) {
		access.require(user, ADS_MANAGE, "REWARD_REGION_DELETE", "reward_region", code);
		service.deleteRegion(user.userId(), code);
	}

	@GetMapping("/admin/v1/advertising/overview")
	Map<String, Object> overview(@AuthenticationPrincipal AuthenticatedUser user) {
		access.require(user, ADS_READ, "ADVERTISING_OVERVIEW_READ", "advertising_settings", "global");
		return service.overview();
	}

	@GetMapping("/admin/v1/advertising/reward-transactions")
	List<Map<String, Object>> transactions(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestParam(defaultValue = "100") int limit) {
		access.require(user, REWARDS_READ, "REWARD_TRANSACTIONS_READ", "reward_session", null);
		return service.rewardTransactions(limit);
	}

	@GetMapping("/admin/v1/themes")
	List<Map<String, Object>> themes(@AuthenticationPrincipal AuthenticatedUser user) {
		access.require(user, THEMES_READ, "THEMES_READ", "theme", null);
		return service.themes();
	}

	@PostMapping("/admin/v1/themes")
	Map<String, Object> createTheme(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody AdminThemeRequest body) {
		access.require(user, THEMES_MANAGE, "THEME_CREATE", "theme", body.themeId());
		return service.createTheme(user.userId(), body);
	}

	@PatchMapping("/admin/v1/themes/{themeId}")
	Map<String, Object> updateTheme(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String themeId,
			@RequestBody AdminThemeUpdate body) {
		access.require(user, THEMES_MANAGE, "THEME_UPDATE", "theme", themeId);
		return service.updateTheme(user.userId(), themeId, body);
	}

	@GetMapping("/admin/v1/themes/{themeId}/reward-config")
	Map<String, Object> themeReward(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String themeId) {
		access.require(user, THEMES_READ, "THEME_REWARD_CONFIG_READ", "theme", themeId);
		return service.themeReward(themeId);
	}

	@PutMapping("/admin/v1/themes/{themeId}/reward-config")
	Map<String, Object> updateThemeReward(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String themeId,
			@RequestBody ThemeRewardConfigRequest body) {
		access.require(user, THEMES_MANAGE, "THEME_REWARD_CONFIG_UPDATE", "theme", themeId);
		return service.updateThemeReward(user.userId(), themeId, body);
	}

	@GetMapping("/admin/v1/monetization/audit-events")
	List<Map<String, Object>> audit(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestParam(defaultValue = "100") int limit) {
		access.require(user, "audit:read", "MONETIZATION_AUDIT_READ", "audit_event", null);
		return service.auditEvents(limit);
	}
}
