package com.qalsmartkeyboard.monetization;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** Public/mobile records of the monetisation API. Admin endpoints return curated maps. */
final class MonetizationDtos {

	private MonetizationDtos() {
	}

	record AdvertisingConfigDto(boolean enabled, boolean rewardedAdsEnabled, boolean creditRewardsEnabled,
			boolean themeRewardsEnabled, boolean platformEnabled, String countryCode, String regionCode,
			List<PlacementDto> placements) {
	}

	record PlacementDto(String placement, String rewardType, boolean enabled, Integer credits, Integer dailyLimit,
			Integer remainingToday, Integer cooldownSeconds, Instant cooldownUntil, String adUnitId,
			String minAppVersion, String unavailableReason) {
	}

	record CreateRewardSessionRequest(String placement, String themeId) {
	}

	record RewardSessionDto(UUID sessionId, String verificationToken, String status, String placement, String rewardType,
			String themeId, Integer credits, Boolean permanent, Integer rewardDurationSeconds, String adUnitId,
			String expectedRewardItem, Integer expectedRewardAmount, String countryCode, String regionCode,
			Instant expiresAt, Instant rewardedAt, String failureReason) {
	}

	record ThemeCatalogDto(List<ThemeDto> items) {
	}

	record ThemeDto(String themeId, String name, String description, String previewImageUrl, Integer manifestVersion,
			Integer displayOrder, String accessType, String publicationStatus, JsonNode manifest, ThemeAccessDto access,
			boolean premiumAccessEnabled, ThemeRewardDto reward) {
	}

	record ThemeAccessDto(String status, String reason, boolean canActivate, Instant expiresAt) {
	}

	record ThemeRewardDto(boolean enabled, boolean permanent, Integer durationSeconds, boolean repeatActivation,
			Integer dailyLimit, Integer cooldownSeconds) {
	}

	record UserThemesDto(List<UserThemeDto> items) {
	}

	record UserThemeDto(String themeId, String accessType, String source, String status, Instant unlockedAt,
			Instant activationStartsAt, Instant expiresAt) {
	}

	record SsvAckDto(boolean received, String status) {
	}

	/** Small admin request records; responses are curated maps built from database rows. */
	record SettingsUpdate(Boolean adsEnabled, Boolean rewardedAdsEnabled, Boolean creditRewardsEnabled,
			Boolean themeRewardsEnabled, Boolean androidEnabled, Boolean premiumThemeAccessEnabled) {
	}

	record PlacementUpdate(Boolean enabled, String platform, String defaultAdUnitProfileCode, Integer dailyLimit,
			Integer cooldownSeconds, Map<String, Object> eligibility, String minAppVersion) {
	}

	record AdUnitProfileRequest(String profileCode, String platform, String adUnitId, String environment,
			String expectedRewardItem, Integer expectedRewardAmount, String status, String minAppVersion, String notes) {
	}

	record RewardRuleRequest(Integer credits, Integer dailyLimit, Integer cooldownSeconds, Boolean active,
			String adUnitProfileCode) {
	}

	record RegionRequest(String regionCode, String displayName, Boolean active, Integer priority, List<String> countries) {
	}

	record AdminThemeRequest(String themeId, String name, String description, String previewImageUrl, JsonNode manifest,
			Integer displayOrder, List<String> supportedLanguages, List<String> supportedLayouts, String accessType,
			String publicationStatus) {
	}

	record AdminThemeUpdate(String name, String description, String previewImageUrl, JsonNode manifest,
			Integer displayOrder, List<String> supportedLanguages, List<String> supportedLayouts, String accessType,
			String publicationStatus) {
	}

	record ThemeRewardConfigRequest(Boolean enabled, String adUnitProfileCode, Boolean permanent,
			Integer durationSeconds, Boolean repeatActivation, Integer dailyLimit, Integer cooldownSeconds, Boolean active) {
	}
}
