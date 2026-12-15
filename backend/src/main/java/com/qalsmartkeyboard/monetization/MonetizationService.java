package com.qalsmartkeyboard.monetization;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdvertisingConfigDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.CreateRewardSessionRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.PlacementDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RewardSessionDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeAccessDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeCatalogDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeRewardDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.UserThemeDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.UserThemesDto;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.geo.CountryResolution;
import com.qalsmartkeyboard.platform.geo.CountryResolver;
import com.qalsmartkeyboard.usage.CreditSource;
import com.qalsmartkeyboard.usage.Credits;

import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Backend source of truth for rewarded advertising and keyboard-theme access. */
class MonetizationService {

	private static final Logger log = LoggerFactory.getLogger(MonetizationService.class);
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final DurationHolder SESSION_TTL = new DurationHolder(15, ChronoUnit.MINUTES);
	private static final String PREMIUM_THEMES = "PREMIUM_THEMES";

	private record DurationHolder(long amount, ChronoUnit unit) {
	}

	private final JdbcTemplate jdbc;
	private final TransactionTemplate tx;
	private final Credits credits;
	private final EntitlementResolver entitlements;
	private final JsonMapper json;
	private final Clock clock;
	private CountryResolver countries;

	MonetizationService(JdbcTemplate jdbc, TransactionTemplate tx, Credits credits, EntitlementResolver entitlements,
			JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.credits = credits;
		this.entitlements = entitlements;
		this.json = json;
		this.clock = clock;
	}

	void setCountryResolver(CountryResolver countries) {
		this.countries = countries;
	}

	// ---------------------------------------------------------------- advertising configuration

	AdvertisingConfigDto advertisingConfig(AuthenticatedUser user, String platform, String appVersion,
			HttpServletRequest request) {
		String country = rewardCountry(request);
		String region = regionFor(country);
		Map<String, Object> s = settings();
		boolean platformEnabled = bool(s, "ads_enabled") && bool(s, "rewarded_ads_enabled")
				&& platformEnabled(s, platform);
		List<PlacementDto> placements = new ArrayList<>();
		for (Map<String, Object> p : rows("SELECT * FROM advertising_placements ORDER BY placement_code")) {
			placements.add(placementDto(user.userId(), p, s, country, region, platform, appVersion, null));
		}
		return new AdvertisingConfigDto(bool(s, "ads_enabled"), bool(s, "rewarded_ads_enabled"),
				bool(s, "credit_rewards_enabled"), bool(s, "theme_rewards_enabled"), platformEnabled, country, region,
				placements);
	}

	private PlacementDto placementDto(UUID userId, Map<String, Object> p, Map<String, Object> s, String country,
			String region, String platform, String appVersion, String themeKey) {
		String code = str(p, "placement_code");
		String rewardType = str(p, "reward_type");
		String unavailable = null;
		if (!bool(s, "ads_enabled") || !bool(s, "rewarded_ads_enabled")) {
			unavailable = "ADS_DISABLED";
		}
		else if ("CREDITS".equals(rewardType) && !bool(s, "credit_rewards_enabled")) {
			unavailable = "CREDIT_REWARDS_DISABLED";
		}
		else if ("THEME".equals(rewardType) && !bool(s, "theme_rewards_enabled")) {
			unavailable = "THEME_REWARDS_DISABLED";
		}
		else if (!bool(p, "enabled")) {
			unavailable = "PLACEMENT_DISABLED";
		}
		else if (!platform.equalsIgnoreCase(str(p, "platform"))) {
			unavailable = "PLATFORM_UNAVAILABLE";
		}
		String placementVersion = str(p, "min_app_version");
		if (unavailable == null && placementVersion != null && appVersion != null
				&& compareVersions(appVersion, placementVersion) < 0) {
			unavailable = "APP_VERSION_UNSUPPORTED";
		}
		Integer creditsAmount = null;
		String adUnit = null;
		Integer dailyLimit = integer(p, "daily_limit");
		Integer cooldown = integer(p, "cooldown_seconds");
		UUID themeId = null;
		Integer themeDailyLimit = null;
		Integer themeCooldown = null;
		if ("CREDITS".equals(rewardType)) {
			Map<String, Object> rule = resolveCreditRule(country);
			if (rule == null) {
				unavailable = unavailable == null ? "REWARD_RULE_MISSING" : unavailable;
			}
			else {
				creditsAmount = integer(rule, "credits");
				dailyLimit = integer(rule, "daily_limit");
				cooldown = integer(rule, "cooldown_seconds");
				adUnit = str(rule, "ad_unit_id");
				String profileMinVersion = str(rule, "min_app_version");
				if (unavailable == null && profileMinVersion != null && appVersion != null
						&& compareVersions(appVersion, profileMinVersion) < 0) {
					unavailable = "APP_VERSION_UNSUPPORTED";
				}
				if (!"ACTIVE".equals(str(rule, "profile_status")) || !platform.equalsIgnoreCase(str(rule, "platform"))
						|| !Objects.equals(integer(rule, "expected_reward_amount"), creditsAmount)) {
					unavailable = unavailable == null ? "AD_UNIT_INCOMPATIBLE" : unavailable;
				}
			}
		}
		else {
			Map<String, Object> profile = profileById(uuid(p, "default_ad_unit_profile_id"));
			adUnit = profile == null ? null : str(profile, "ad_unit_id");
			if (themeKey != null) {
				Map<String, Object> trc = themeRewardConfig(themeKey);
				if (trc != null) {
					themeId = uuid(trc, "theme_id");
					themeDailyLimit = integer(trc, "daily_limit");
					themeCooldown = integer(trc, "cooldown_seconds");
					Map<String, Object> themedProfile = profileById(uuid(trc, "ad_unit_profile_id"));
					if (themedProfile != null) {
						adUnit = str(themedProfile, "ad_unit_id");
					}
				}
			}
		}
		// The placement's limit and cooldown count every reward of the placement; a theme's own limit and cooldown
		// count only that theme's rewards (A2-07), so unlocking one theme never uses up another theme's allowance.
		int used = rewardedSinceStartOfDay(userId, code, null);
		int remaining = dailyLimit == null ? 0 : Math.max(0, dailyLimit - used);
		Instant cooldownUntil = cooldownUntil(userId, code, null, cooldown == null ? 0 : cooldown);
		if (themeId != null) {
			int themeRemaining = themeDailyLimit == null ? 0
					: Math.max(0, themeDailyLimit - rewardedSinceStartOfDay(userId, code, themeId));
			remaining = Math.min(remaining, themeRemaining);
			Instant themeUntil = cooldownUntil(userId, code, themeId, themeCooldown == null ? 0 : themeCooldown);
			if (themeUntil != null && (cooldownUntil == null || themeUntil.isAfter(cooldownUntil))) {
				cooldownUntil = themeUntil;
			}
			dailyLimit = themeDailyLimit;
			cooldown = themeCooldown;
		}
		if (unavailable == null && remaining <= 0) {
			unavailable = "DAILY_LIMIT_REACHED";
		}
		if (unavailable == null && cooldownUntil != null) {
			unavailable = "COOLDOWN_ACTIVE";
		}
		return new PlacementDto(code, rewardType, unavailable == null, creditsAmount, dailyLimit, remaining, cooldown,
				cooldownUntil, adUnit, placementVersion, unavailable);
	}

	// ---------------------------------------------------------------- reward sessions

	RewardSessionDto createSession(AuthenticatedUser user, CreateRewardSessionRequest request, String platform,
			String appVersion, HttpServletRequest http) {
		if (request == null || request.placement() == null) {
			throw MonetizationErrors.invalid("placement", "required", "placement is required");
		}
		String placementCode = request.placement().trim();
		String country = rewardCountry(http);
		String region = regionFor(country);
		UUID userId = user.userId();
		return tx.execute(status -> {
			jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT pg_advisory_xact_lock(hashtextextended(?, 0))) AS lock_row", Integer.class, userId.toString() + ':' + placementCode);
			Map<String, Object> settings = settings();
			Map<String, Object> placement = row("SELECT * FROM advertising_placements WHERE placement_code = ?", placementCode);
			if (placement == null) {
				throw MonetizationErrors.notFound();
			}
			String rewardType = str(placement, "reward_type");
			String themeKey = "THEME".equals(rewardType) ? request.themeId() : null;
			PlacementDto availability = placementDto(userId, placement, settings, country, region, platform, appVersion,
					themeKey);
			if (!availability.enabled()) {
				if ("DAILY_LIMIT_REACHED".equals(availability.unavailableReason())
						|| "COOLDOWN_ACTIVE".equals(availability.unavailableReason())) {
					throw MonetizationErrors.rewardLimit();
				}
				throw MonetizationErrors.adsDisabled();
			}
			if (bool(placement, "enabled") && user.isGuest() && !guestsAllowed(placement.get("eligibility"))) {
				throw new ApiException(ApiErrorCode.GUEST_NOT_ALLOWED);
			}
			Map<String, Object> pending = row("""
					SELECT id FROM reward_sessions
					WHERE user_id = ? AND placement_code = ? AND session_status IN ('PENDING','VERIFIED') AND expires_at > NOW()
					ORDER BY created_at DESC LIMIT 1""", userId, placementCode);
			if (pending != null) {
				throw MonetizationErrors.conflict("A rewarded-ad session is already pending");
			}
			// the placement-wide re-check below uses the placement's (or credit rule's) own limit and cooldown; the
			// theme's own limit is re-checked per theme further down (A2-07)
			boolean themed = "THEME".equals(rewardType);
			Integer placementLimit = themed ? integer(placement, "daily_limit") : availability.dailyLimit();
			Integer placementCooldown = themed ? integer(placement, "cooldown_seconds") : availability.cooldownSeconds();
			int dailyLimit = placementLimit == null ? 0 : placementLimit;
			UUID themeId = null;
			Integer rewardCredits = null;
			Boolean permanent = null;
			Integer durationSeconds = null;
			Map<String, Object> profile;
			Map<String, Object> snapshot = new LinkedHashMap<>();
			if ("CREDITS".equals(rewardType)) {
				Map<String, Object> rule = resolveCreditRule(country);
				if (rule == null || !"ACTIVE".equals(str(rule, "profile_status"))
					|| !platform.equalsIgnoreCase(str(rule, "platform"))
					|| !Objects.equals(integer(rule, "expected_reward_amount"), integer(rule, "credits"))) {
					throw MonetizationErrors.adsDisabled();
				}
				rewardCredits = integer(rule, "credits");
				profile = profileById(uuid(rule, "ad_unit_profile_id"));
				Map<String, Object> creditRule = new LinkedHashMap<>();
				creditRule.put("scope", str(rule, "scope_type"));
				creditRule.put("country", str(rule, "country_code"));
				creditRule.put("credits", rewardCredits);
				snapshot.put("creditRule", creditRule);
			}
			else {
				if (themeKey == null || themeKey.isBlank()) {
					throw MonetizationErrors.invalid("themeId", "required", "themeId is required");
				}
				Map<String, Object> theme = row("""
						SELECT * FROM themes WHERE theme_key = ? AND publication_status = 'PUBLISHED'""", themeKey);
				if (theme == null || !"REWARDED_AD".equals(str(theme, "access_type"))) {
					throw new ApiException(ApiErrorCode.THEME_UNAVAILABLE);
				}
				themeId = uuid(theme, "id");
				Map<String, Object> cfg = row("SELECT * FROM theme_reward_configs WHERE theme_id = ?", themeId);
				if (cfg == null || !bool(cfg, "enabled") || !bool(cfg, "active")) {
					throw new ApiException(ApiErrorCode.THEME_UNAVAILABLE);
				}
				if (hasActivePermanentThemeEntitlement(userId, themeId)) {
					throw new ApiException(ApiErrorCode.REWARD_SESSION_INVALID, HttpStatus.CONFLICT,
							"Theme is already permanently unlocked");
				}
				permanent = "PERMANENT".equals(str(cfg, "reward_duration_type"));
				durationSeconds = integer(cfg, "duration_seconds");
				// the theme's own ad unit, else the placement's default: the one the placement listing already announces
				profile = profileById(uuid(cfg, "ad_unit_profile_id"));
				if (profile == null) {
					profile = profileById(uuid(placement, "default_ad_unit_profile_id"));
				}
				if (profile == null || !"ACTIVE".equals(str(profile, "profile_status"))
						|| !platform.equalsIgnoreCase(str(profile, "platform"))) {
					throw new ApiException(ApiErrorCode.THEME_UNAVAILABLE);
				}
				int themeToday = rewardedSinceStartOfDay(userId, placementCode, themeId);
				if (integer(cfg, "daily_limit") != null && themeToday >= integer(cfg, "daily_limit")) {
					throw MonetizationErrors.rewardLimit();
				}
				if (cooldownUntil(userId, placementCode, themeId,
						integer(cfg, "cooldown_seconds") == null ? 0 : integer(cfg, "cooldown_seconds")) != null) {
					throw MonetizationErrors.rewardLimit();
				}
				if (!bool(cfg, "repeat_activation") && hasThemeEntitlement(userId, themeId)) {
					throw new ApiException(ApiErrorCode.REWARD_SESSION_INVALID, HttpStatus.CONFLICT,
							"Theme activation cannot be repeated");
				}
				snapshot.put("themeReward", Map.of("permanent", permanent, "durationSeconds",
						durationSeconds == null ? 0 : durationSeconds, "repeatActivation", bool(cfg, "repeat_activation")));
			}
			if (dailyLimit >= 0 && rewardedSinceStartOfDay(userId, placementCode, null) >= dailyLimit) {
				throw MonetizationErrors.rewardLimit();
			}
			Instant cooldownUntil = cooldownUntil(userId, placementCode, null,
					placementCooldown == null ? 0 : placementCooldown);
			if (cooldownUntil != null) {
				throw MonetizationErrors.rewardLimit();
			}
			String token = token();
			UUID id = UUID.randomUUID();
			Instant now = clock.instant();
			Instant expires = now.plus(SESSION_TTL.amount(), SESSION_TTL.unit());
			snapshot.put("placement", placementCode);
			snapshot.put("platform", platform);
			snapshot.put("dailyLimit", dailyLimit);
			snapshot.put("cooldownSeconds", placementCooldown);
			snapshot.put("settingsVersion", asInstant(settings.get("updated_at")));
			snapshot.put("createdAt", now);
			jdbc.update("""
					INSERT INTO reward_sessions (id, verification_token_hash, user_id, placement_code, reward_type, theme_id,
					    theme_key, country_code, region_id, reward_credits, reward_permanent, reward_duration_seconds,
					    ad_unit_profile_id, ad_unit_id, expected_reward_item, expected_reward_amount, policy_snapshot,
					    session_status, expires_at, created_at, updated_at)
					VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,'PENDING',?,?,?)""",
					id, MonetizationErrors.sha256Hex(token), userId, placementCode, rewardType, themeId, themeKey,
					country, region == null ? null : uuid(row("SELECT id FROM reward_regions WHERE region_code = ?", region), "id"),
					rewardCredits, permanent, durationSeconds, uuid(profile, "id"), str(profile, "ad_unit_id"),
					str(profile, "expected_reward_item"), integer(profile, "expected_reward_amount"),
					writeJson(snapshot), Timestamp.from(expires), Timestamp.from(now), Timestamp.from(now));
			return new RewardSessionDto(id, token, "PENDING", placementCode, rewardType, themeKey, rewardCredits,
					permanent, durationSeconds, str(profile, "ad_unit_id"), str(profile, "expected_reward_item"),
					integer(profile, "expected_reward_amount"), country, region, expires, null, null);
		});
	}

	RewardSessionDto sessionStatus(AuthenticatedUser user, UUID sessionId) {
		Map<String, Object> r = row("SELECT * FROM reward_sessions WHERE id = ? AND user_id = ?", sessionId,
				user.userId());
		if (r == null) {
			throw MonetizationErrors.notFound();
		}
		String sessionStatus = str(r, "session_status");
		if (("PENDING".equals(sessionStatus) || "VERIFIED".equals(sessionStatus))
				&& !asInstant(r.get("expires_at")).isAfter(clock.instant())) {
			jdbc.update("""
					UPDATE reward_sessions SET session_status='EXPIRED', updated_at=NOW()
					WHERE id=? AND session_status IN ('PENDING','VERIFIED')""", sessionId);
			r.put("session_status", "EXPIRED");
		}
		return sessionDto(r, null);
	}

	// ---------------------------------------------------------------- themes

	ThemeCatalogDto publishedThemes(AuthenticatedUser user) {
		boolean premium = entitlements.resolve(user.userId()).isAllowed(PREMIUM_THEMES);
		boolean premiumBypass = bool(settings(), "premium_theme_access_enabled");
		List<ThemeDto> out = new ArrayList<>();
		for (Map<String, Object> t : rows("""
				SELECT * FROM themes WHERE publication_status = 'PUBLISHED' ORDER BY display_order, theme_key""")) {
			UUID themeId = uuid(t, "id");
			String accessType = str(t, "access_type");
			Map<String, Object> entitlement = activeThemeEntitlement(user.userId(), themeId);
			ThemeAccessDto access;
			if ("FREE".equals(accessType)) {
				access = new ThemeAccessDto("AVAILABLE", "FREE", true, null);
			}
			else if ("PREMIUM".equals(accessType)) {
				access = premium ? new ThemeAccessDto("AVAILABLE", "PREMIUM_ACTIVE", true, null)
						: new ThemeAccessDto("LOCKED", "PREMIUM_REQUIRED", false, null);
			}
			else if (entitlement != null) {
				access = new ThemeAccessDto("AVAILABLE", "REWARDED_UNLOCKED", true, asInstant(entitlement.get("expires_at")));
			}
			else if (premium && premiumBypass) {
				access = new ThemeAccessDto("AVAILABLE", "PREMIUM_ACTIVE", true, null);
			}
			else {
				access = new ThemeAccessDto("REWARD_REQUIRED", "REWARD_REQUIRED", false, null);
			}
			ThemeRewardDto reward = null;
			if ("REWARDED_AD".equals(accessType)) {
				Map<String, Object> cfg = row("SELECT * FROM theme_reward_configs WHERE theme_id = ?", themeId);
				if (cfg != null) {
					reward = new ThemeRewardDto(bool(cfg, "enabled"),
							"PERMANENT".equals(str(cfg, "reward_duration_type")), integer(cfg, "duration_seconds"),
							bool(cfg, "repeat_activation"), integer(cfg, "daily_limit"), integer(cfg, "cooldown_seconds"));
				}
			}
			out.add(new ThemeDto(str(t, "theme_key"), str(t, "display_name"), str(t, "description"),
					str(t, "preview_image_url"), integer(t, "manifest_version"), integer(t, "display_order"), accessType,
					str(t, "publication_status"), readTree(str(t, "manifest")), access,
					"REWARDED_AD".equals(accessType) && premiumBypass, reward));
		}
		return new ThemeCatalogDto(out);
	}

	UserThemesDto myThemes(AuthenticatedUser user) {
		boolean premium = entitlements.resolve(user.userId()).isAllowed(PREMIUM_THEMES);
		boolean premiumBypass = bool(settings(), "premium_theme_access_enabled");
		List<UserThemeDto> out = new ArrayList<>();
		for (Map<String, Object> t : rows("""
				SELECT * FROM themes WHERE publication_status = 'PUBLISHED' ORDER BY display_order, theme_key""")) {
			UUID themeId = uuid(t, "id");
			String accessType = str(t, "access_type");
			if ("FREE".equals(accessType)) {
				out.add(new UserThemeDto(str(t, "theme_key"), accessType, "FREE", "ACTIVE", null, null, null));
			}
			else if ("PREMIUM".equals(accessType) && premium) {
				out.add(new UserThemeDto(str(t, "theme_key"), accessType, "PREMIUM_SUBSCRIPTION", "ACTIVE", null, null, null));
			}
			else if ("REWARDED_AD".equals(accessType) && premium && premiumBypass) {
				out.add(new UserThemeDto(str(t, "theme_key"), accessType, "PREMIUM_SUBSCRIPTION", "ACTIVE", null, null, null));
			}
		}
		for (Map<String, Object> e : rows("""
				SELECT e.*, t.theme_key, t.access_type FROM user_theme_entitlements e
				JOIN themes t ON t.id = e.theme_id
				WHERE e.user_id = ? AND e.entitlement_status = 'ACTIVE'
				  AND (e.expires_at IS NULL OR e.expires_at > NOW()) ORDER BY e.unlocked_at DESC""", user.userId())) {
			out.add(new UserThemeDto(str(e, "theme_key"), str(e, "access_type"), str(e, "unlock_source"), "ACTIVE",
					asInstant(e.get("unlocked_at")), asInstant(e.get("activation_starts_at")), asInstant(e.get("expires_at"))));
		}
		return new UserThemesDto(out);
	}

	// ---------------------------------------------------------------- SSV grant processing

	void processVerifiedSsv(Map<String, String> parameters) {
		String transactionId = parameters.get("transaction_id");
		String customData = parameters.get("custom_data");
		String adUnit = parameters.get("ad_unit");
		String rewardItem = parameters.get("reward_item");
		String amountText = parameters.get("reward_amount");
		if (transactionId == null || transactionId.isBlank() || customData == null || adUnit == null || rewardItem == null
				|| amountText == null) {
			throw new ApiException(ApiErrorCode.WEBHOOK_SIGNATURE_INVALID, HttpStatus.UNAUTHORIZED, null);
		}
		int amount;
		try {
			amount = Integer.parseInt(amountText);
		}
		catch (NumberFormatException e) {
			throw new ApiException(ApiErrorCode.WEBHOOK_SIGNATURE_INVALID, HttpStatus.UNAUTHORIZED, null);
		}
		tx.executeWithoutResult(status -> {
			String tokenHash = MonetizationErrors.sha256Hex(customData);
			Map<String, Object> session = row(
					"SELECT * FROM reward_sessions WHERE verification_token_hash = ? FOR UPDATE", tokenHash);
			Map<String, Object> existingTx = row("SELECT * FROM admob_ssv_transactions WHERE transaction_id = ?",
					transactionId);
			if (existingTx != null) {
				return; // Google retries: exactly-once means acknowledgement without a second grant.
			}
			if (session == null) {
				// The callback is cryptographically genuine but does not belong to a live backend session. Record it in
				// the same transaction and acknowledge it; throwing here would roll back the security evidence and make
				// Google retry a permanently undeliverable callback.
				insertSsv(transactionId, null, parameters, amount, "REJECTED", "UNKNOWN_SESSION");
				log.warn("Rejected AdMob callback for unknown reward session transaction={}", transactionId);
				return;
			}
			UUID sessionId = uuid(session, "id");
			UUID userId = uuid(session, "user_id");
			Instant now = clock.instant();
			if (!"PENDING".equals(str(session, "session_status"))) {
				insertSsv(transactionId, sessionId, parameters, amount, "DUPLICATE", "SESSION_ALREADY_CONSUMED");
				return;
			}
			if (!asInstant(session.get("expires_at")).isAfter(now)) {
				jdbc.update("UPDATE reward_sessions SET session_status='EXPIRED', updated_at=NOW() WHERE id=?", sessionId);
				insertSsv(transactionId, sessionId, parameters, amount, "REJECTED", "SESSION_EXPIRED");
				return;
			}
			if (!adUnitMatches(str(session, "ad_unit_id"), adUnit) || !Objects.equals(str(session, "expected_reward_item"), rewardItem)
					|| integer(session, "expected_reward_amount") != amount) {
				jdbc.update("UPDATE reward_sessions SET session_status='FAILED', failure_reason='ADMOB_REWARD_MISMATCH', updated_at=NOW() WHERE id=?",
						sessionId);
				insertSsv(transactionId, sessionId, parameters, amount, "REJECTED", "REWARD_MISMATCH");
				log.warn("Rejected AdMob reward mismatch session={} user={}", sessionId, userId);
				return;
			}
			jdbc.update("UPDATE reward_sessions SET session_status='VERIFIED', verified_at=NOW(), updated_at=NOW() WHERE id=?",
					sessionId);
			if ("CREDITS".equals(str(session, "reward_type"))) {
				credits.grant(userId, BigDecimal.valueOf(integer(session, "reward_credits")), CreditSource.REWARDED_AD,
						sessionId.toString(), null);
			}
			else {
				grantThemeEntitlement(session);
			}
			jdbc.update("UPDATE reward_sessions SET session_status='REWARDED', rewarded_at=NOW(), updated_at=NOW() WHERE id=?",
					sessionId);
			insertSsv(transactionId, sessionId, parameters, amount, "VERIFIED", null);
		});
	}

	private void grantThemeEntitlement(Map<String, Object> session) {
		UUID userId = uuid(session, "user_id");
		UUID themeId = uuid(session, "theme_id");
		UUID sessionId = uuid(session, "id");
		boolean permanent = bool(session, "reward_permanent");
		jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT pg_advisory_xact_lock(hashtextextended(?, 0))) AS lock_row", Integer.class, userId.toString() + ":theme:" + themeId);
		jdbc.update("""
				UPDATE user_theme_entitlements SET entitlement_status='EXPIRED', updated_at=NOW()
				WHERE user_id=? AND theme_id=? AND entitlement_status='ACTIVE' AND expires_at IS NOT NULL AND expires_at <= NOW()""",
				userId, themeId);
		if (permanent && hasActivePermanentThemeEntitlement(userId, themeId)) {
			return;
		}
		Instant expires = permanent ? null
				: clock.instant().plusSeconds(integer(session, "reward_duration_seconds").longValue());
		jdbc.update("""
				INSERT INTO user_theme_entitlements (user_id, theme_id, unlock_source, activation_starts_at, expires_at,
				    reward_session_id, entitlement_status)
				VALUES (?,?, 'REWARDED_AD', NOW(), ?, ?, 'ACTIVE')
				ON CONFLICT (reward_session_id) WHERE reward_session_id IS NOT NULL DO NOTHING""",
				userId, themeId, expires == null ? null : Timestamp.from(expires), sessionId);
	}

	private void insertSsv(String transactionId, UUID sessionId, Map<String, String> p, int amount, String status,
			String failure) {
		Long keyId = null;
		try {
			keyId = p.get("key_id") == null ? null : Long.parseLong(p.get("key_id"));
		}
		catch (NumberFormatException ignored) {
		}
		Instant callbackTime = null;
		try {
			callbackTime = p.get("timestamp") == null ? null : Instant.ofEpochMilli(Long.parseLong(p.get("timestamp")));
		}
		catch (NumberFormatException ignored) {
		}
		jdbc.update("""
				INSERT INTO admob_ssv_transactions (transaction_id, reward_session_id, ad_network, ad_unit_id, reward_item,
				    reward_amount, key_id, custom_data_hash, callback_timestamp, verification_status, failure_reason)
				VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (transaction_id) DO NOTHING""",
				transactionId, sessionId, p.get("ad_network"), p.get("ad_unit"), p.get("reward_item"), amount, keyId,
				p.get("custom_data") == null ? null : MonetizationErrors.sha256Hex(p.get("custom_data")),
				callbackTime == null ? null : Timestamp.from(callbackTime), status, failure);
	}

	// ---------------------------------------------------------------- shared helpers

	private RewardSessionDto sessionDto(Map<String, Object> r, String token) {
		String region = null;
		if (r.get("region_id") != null) {
			Map<String, Object> rr = row("SELECT region_code FROM reward_regions WHERE id=?", r.get("region_id"));
			region = rr == null ? null : str(rr, "region_code");
		}
		return new RewardSessionDto(uuid(r, "id"), token, str(r, "session_status"), str(r, "placement_code"),
				str(r, "reward_type"), str(r, "theme_key"), integer(r, "reward_credits"), (Boolean) r.get("reward_permanent"),
				integer(r, "reward_duration_seconds"), str(r, "ad_unit_id"), str(r, "expected_reward_item"),
				integer(r, "expected_reward_amount"), str(r, "country_code"), region, asInstant(r.get("expires_at")),
				asInstant(r.get("rewarded_at")), str(r, "failure_reason"));
	}


	private boolean guestsAllowed(Object eligibility) {
		if (eligibility == null) {
			return true;
		}
		try {
			JsonNode node = json.readTree(eligibility.toString());
			return node.isObject() && node.path("guestAllowed").asBoolean(true);
		}
		catch (Exception e) {
			return false; // malformed operator policy fails closed for rewarded access
		}
	}

	private String rewardCountry(HttpServletRequest request) {
		if (countries == null) {
			return null;
		}
		CountryResolution resolution = countries.resolve(request);
		// Client hints alone are deliberately not authoritative for rewards: only trusted-edge IP or the development
		// mock decides. Unknown geography falls back to the global rule.
		return resolution.source() == CountryResolution.Source.IP_EDGE || resolution.source() == CountryResolution.Source.DEV_MOCK
				? resolution.country() : null;
	}

	private String regionFor(String country) {
		if (country == null) {
			return null;
		}
		Map<String, Object> r = row("""
				SELECT g.region_code FROM reward_region_countries c JOIN reward_regions g ON g.id=c.region_id
				WHERE c.country_code=? AND g.active=TRUE""", country);
		return r == null ? null : str(r, "region_code");
	}

	private Map<String, Object> resolveCreditRule(String country) {
		String sql = """
				SELECT r.*, p.ad_unit_id, p.profile_status, p.expected_reward_item, p.expected_reward_amount, p.min_app_version, p.platform
				FROM advertising_reward_rules r JOIN admob_ad_unit_profiles p ON p.id=r.ad_unit_profile_id
				WHERE r.active=TRUE AND r.scope_type=?""";
		if (country != null) {
			Map<String, Object> rule = row(sql + " AND r.country_code=?", "COUNTRY", country);
			if (rule != null) {
				return rule;
			}
			Map<String, Object> regionRule = row(
					sql + " AND r.region_id=(SELECT c.region_id FROM reward_region_countries c JOIN reward_regions g ON g.id=c.region_id WHERE c.country_code=? AND g.active=TRUE)",
					"REGION", country);
			if (regionRule != null) {
				return regionRule;
			}
		}
		return row(sql, "GLOBAL");
	}

	private Map<String, Object> themeRewardConfig(String themeKey) {
		return row("""
				SELECT c.* FROM theme_reward_configs c JOIN themes t ON t.id=c.theme_id WHERE t.theme_key=?""", themeKey);
	}

	private boolean hasActivePermanentThemeEntitlement(UUID userId, UUID themeId) {
		return row("""
				SELECT id FROM user_theme_entitlements WHERE user_id=? AND theme_id=? AND entitlement_status='ACTIVE'
				AND expires_at IS NULL""", userId, themeId) != null;
	}

	private boolean hasThemeEntitlement(UUID userId, UUID themeId) {
		return row("SELECT id FROM user_theme_entitlements WHERE user_id=? AND theme_id=?", userId, themeId) != null;
	}

	private Map<String, Object> activeThemeEntitlement(UUID userId, UUID themeId) {
		return row("""
				SELECT * FROM user_theme_entitlements WHERE user_id=? AND theme_id=? AND entitlement_status='ACTIVE'
				AND (expires_at IS NULL OR expires_at>NOW()) ORDER BY expires_at NULLS FIRST LIMIT 1""", userId, themeId);
	}

	private int rewardedSinceStartOfDay(UUID userId, String placement, UUID themeId) {
		String zone = "UTC";
		try {
			Map<String, Object> user = row("SELECT time_zone FROM users WHERE id=?", userId);
			if (user != null && user.get("time_zone") != null) {
				zone = str(user, "time_zone");
			}
		}
		catch (Exception ignored) {
		}
		Instant start;
		try {
			start = LocalDate.now(clock.withZone(ZoneId.of(zone))).atStartOfDay(ZoneId.of(zone)).toInstant();
		}
		catch (Exception e) {
			start = LocalDate.now(clock.withZone(ZoneId.of("UTC"))).atStartOfDay(ZoneId.of("UTC")).toInstant();
		}
		String sql = "SELECT count(*) FROM reward_sessions WHERE user_id=? AND placement_code=? AND session_status='REWARDED' AND rewarded_at>=?";
		List<Object> args = new ArrayList<>(List.of(userId, placement, Timestamp.from(start)));
		if (themeId != null) {
			sql += " AND theme_id=?";
			args.add(themeId);
		}
		Integer count = jdbc.queryForObject(sql, Integer.class, args.toArray());
		return count == null ? 0 : count;
	}

	/** @param themeId null for the whole placement, else only that theme's rewards */
	private Instant cooldownUntil(UUID userId, String placement, UUID themeId, int cooldownSeconds) {
		if (cooldownSeconds <= 0) {
			return null;
		}
		Map<String, Object> r = themeId == null ? row("""
				SELECT rewarded_at FROM reward_sessions WHERE user_id=? AND placement_code=? AND session_status='REWARDED'
				ORDER BY rewarded_at DESC LIMIT 1""", userId, placement) : row("""
				SELECT rewarded_at FROM reward_sessions WHERE user_id=? AND placement_code=? AND session_status='REWARDED'
				  AND theme_id=?
				ORDER BY rewarded_at DESC LIMIT 1""", userId, placement, themeId);
		if (r == null || r.get("rewarded_at") == null) {
			return null;
		}
		Instant until = asInstant(r.get("rewarded_at")).plusSeconds(cooldownSeconds);
		return until.isAfter(clock.instant()) ? until : null;
	}

	private boolean platformEnabled(Map<String, Object> settings, String platform) {
		return "ANDROID".equalsIgnoreCase(platform) ? bool(settings, "android_enabled") : false;
	}

	static int compareVersions(String actual, String required) {
		int[] a = parts(actual);
		int[] b = parts(required);
		for (int i = 0; i < Math.max(a.length, b.length); i++) {
			int x = i < a.length ? a[i] : 0;
			int y = i < b.length ? b[i] : 0;
			if (x != y) {
				return Integer.compare(x, y);
			}
		}
		return 0;
	}

	private static int[] parts(String v) {
		String[] raw = v == null ? new String[0] : v.split("[.+-]");
		int[] out = new int[Math.min(raw.length, 4)];
		for (int i = 0; i < out.length; i++) {
			try {
				out[i] = Integer.parseInt(raw[i].replaceAll("[^0-9].*$", ""));
			}
			catch (Exception e) {
				out[i] = 0;
			}
		}
		return out;
	}

	private static boolean adUnitMatches(String expected, String actual) {
		if (Objects.equals(expected, actual)) {
			return true;
		}
		if (expected != null && expected.contains("/") && actual != null && !actual.contains("/")) {
			return expected.endsWith("/" + actual);
		}
		return false;
	}

	private static String token() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	Map<String, Object> settings() {
		return row("SELECT * FROM advertising_settings WHERE singleton=TRUE");
	}

	Map<String, Object> profileById(UUID id) {
		return id == null ? null : row("SELECT * FROM admob_ad_unit_profiles WHERE id=?", id);
	}

	String writeJson(Object value) {
		return json.writeValueAsString(value);
	}

	JsonNode readTree(String value) {
		try {
			return value == null ? null : json.readTree(value);
		}
		catch (Exception e) {
			return null;
		}
	}

	Map<String, Object> row(String sql, Object... args) {
		List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
		return rows.isEmpty() ? null : rows.get(0);
	}

	List<Map<String, Object>> rows(String sql, Object... args) {
		return jdbc.queryForList(sql, args);
	}

	static boolean bool(Map<String, Object> row, String key) {
		return row != null && Boolean.TRUE.equals(row.get(key));
	}

	static String str(Map<String, Object> row, String key) {
		Object value = row == null ? null : row.get(key);
		return value == null ? null : value.toString();
	}

	static Integer integer(Map<String, Object> row, String key) {
		Object value = row == null ? null : row.get(key);
		return value instanceof Number n ? n.intValue() : null;
	}

	static UUID uuid(Map<String, Object> row, String key) {
		Object value = row == null ? null : row.get(key);
		return value instanceof UUID id ? id : value == null ? null : UUID.fromString(value.toString());
	}

	static Instant asInstant(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof Timestamp t) {
			return t.toInstant();
		}
		if (value instanceof java.time.OffsetDateTime t) {
			return t.toInstant();
		}
		return Instant.parse(value.toString());
	}

	Map<String, Object> adminRow(Map<String, Object> row) {
		Map<String, Object> out = new LinkedHashMap<>();
		if (row == null) {
			return out;
		}
		row.forEach((key, value) -> {
			if (value == null) {
				out.put(key, null);
			}
			else if (value instanceof Timestamp || value instanceof java.time.OffsetDateTime) {
				out.put(key, asInstant(value));
			}
			else if ("org.postgresql.util.PGobject".equals(value.getClass().getName())) {
				String text = value.toString();
				JsonNode parsed = text.startsWith("{") || text.startsWith("[") ? readTree(text) : null;
				out.put(key, parsed == null ? text : parsed);
			}
			else if (value instanceof java.sql.Array array) {
				try {
					out.put(key, Arrays.asList((Object[]) array.getArray()));
				}
				catch (Exception e) {
					out.put(key, value.toString());
				}
			}
			else if (value instanceof String text && text.startsWith("{")) {
				JsonNode parsed = readTree(text);
				out.put(key, parsed == null ? value : parsed);
			}
			else {
				out.put(key, value);
			}
		});
		return out;
	}

	List<Map<String, Object>> adminRows(List<Map<String, Object>> rows) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (Map<String, Object> row : rows) {
			out.add(adminRow(row));
		}
		return out;
	}
}
