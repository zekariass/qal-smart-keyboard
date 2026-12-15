package com.qalsmartkeyboard.monetization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdminThemeRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.CreateRewardSessionRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RewardRuleRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RewardSessionDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeRewardConfigRequest;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.usage.Credits;

import tools.jackson.databind.json.JsonMapper;

/**
 * PostgreSQL proof of the monetisation security model: backend geographic precedence, exactly-once verified rewards,
 * backend-enforced limits/cooldowns, expired-session rejection, reward mismatch rejection and temporary/permanent theme
 * entitlement behaviour. These tests bypass HTTP and signature verification deliberately; {@link AdmobSsvVerifier}
 * is the cryptographic boundary, while this suite verifies the transactional reward processor.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.entitlements.cache-ttl=0s",
		"qal.geo.trusted-proxies=0.0.0.0/0" })
@Testcontainers
class MonetizationIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	@Autowired
	MonetizationService service;
	@Autowired
	MonetizationAdminService admin;
	@Autowired
	JsonMapper jsonMapper;
	@Autowired
	Credits credits;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	MonetizationGuestMerge guestMerge;
	@Autowired
	org.springframework.transaction.PlatformTransactionManager txManager;

	@BeforeEach
	void resetMonetization() {
		jdbc.update("DELETE FROM user_theme_entitlements");
		jdbc.update("DELETE FROM admob_ssv_transactions");
		jdbc.update("DELETE FROM reward_sessions");
		jdbc.update("DELETE FROM advertising_reward_rules");
		jdbc.update("DELETE FROM reward_region_countries");
		jdbc.update("DELETE FROM reward_regions");
		jdbc.update("DELETE FROM theme_reward_configs");
		jdbc.update("UPDATE advertising_placements SET default_ad_unit_profile_id = NULL");
		jdbc.update("DELETE FROM admob_ad_unit_profiles");
		jdbc.update("DELETE FROM themes WHERE theme_key LIKE 'it_%'");
		jdbc.update("""
				UPDATE advertising_settings SET ads_enabled=TRUE, rewarded_ads_enabled=TRUE, credit_rewards_enabled=TRUE,
				    theme_rewards_enabled=TRUE, android_enabled=TRUE, premium_theme_access_enabled=FALSE
				WHERE singleton=TRUE""");
		jdbc.update("UPDATE advertising_placements SET enabled=TRUE, daily_limit=5, cooldown_seconds=0, platform='ANDROID'");
		profile("P1", "ca-app-pub-test/one", "credits", 1);
		profile("P3", "ca-app-pub-test/three", "credits", 3);
		profile("P7", "ca-app-pub-test/seven", "credits", 7);
		profile("THEME", "ca-app-pub-test/theme", "theme", 1);
		rule("GLOBAL", null, null, 1, 5, 0, "P1");
	}

	@Test
	void countryRuleWinsOverRegionAndGlobalAndClientHintsDoNotChooseTheCountry() {
		region("EAST_AFRICA", "East Africa", "ET", "KE");
		rule("REGION", null, "EAST_AFRICA", 3, 5, 0, "P3");
		rule("COUNTRY", "ET", null, 7, 5, 0, "P7");
		AuthenticatedUser user = user();

		RewardSessionDto session = service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request("ET", "US", "US"));

		assertThat(session.credits()).isEqualTo(7);
		assertThat(session.countryCode()).isEqualTo("ET");
		assertThat(session.regionCode()).isEqualTo("EAST_AFRICA");
		assertThat(session.adUnitId()).isEqualTo("ca-app-pub-test/seven");
	}

	@Test
	void regionIsUsedBeforeGlobalAndUnknownCountryFallsBackToGlobal() {
		region("EAST_AFRICA", "East Africa", "ET", "KE");
		rule("REGION", null, "EAST_AFRICA", 3, 5, 0, "P3");

		RewardSessionDto regional = service.createSession(user(), new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request("KE", null, null));
		assertThat(regional.credits()).isEqualTo(3);
		assertThat(regional.regionCode()).isEqualTo("EAST_AFRICA");

		RewardSessionDto global = service.createSession(user(), new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request("BR", null, null));
		assertThat(global.credits()).isEqualTo(1);
		assertThat(global.regionCode()).isNull();

		RewardSessionDto unknown = service.createSession(user(), new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, "ET", "ET"));
		assertThat(unknown.credits()).isEqualTo(1);
		assertThat(unknown.countryCode()).isNull();
	}

	@Test
	void verifiedSsvGrantsCreditsExactlyOnceAndDuplicateCallbacksDoNotGrantAgain() {
		AuthenticatedUser user = user();
		RewardSessionDto session = creditSession(user);

		ssv(session, "tx-one", 1, "credits");
		assertThat(balance(user)).isEqualByComparingTo("1");
		assertThat(service.sessionStatus(user, session.sessionId()).status()).isEqualTo("REWARDED");

		ssv(session, "tx-one", 1, "credits");
		assertThat(balance(user)).isEqualByComparingTo("1");

		ssv(session, "tx-two", 1, "credits");
		assertThat(balance(user)).isEqualByComparingTo("1");
		assertThat(count("SELECT count(*) FROM admob_ssv_transactions WHERE verification_status='DUPLICATE'")).isOne();
		assertThat(count("SELECT count(*) FROM ai_credit_lots l JOIN ai_credit_accounts a ON a.id=l.credit_account_id "
				+ "WHERE a.user_id=? AND l.lot_source='REWARDED_AD'", user.userId())).isOne();
	}

	@Test
	void unknownSessionAndRewardMismatchNeverGrantCredits() {
		AuthenticatedUser user = user();
		RewardSessionDto session = creditSession(user);
		Map<String, String> unknown = new HashMap<>();
		unknown.put("transaction_id", "tx-unknown");
		unknown.put("custom_data", "not-a-live-session-token");
		unknown.put("ad_unit", session.adUnitId());
		unknown.put("reward_item", "credits");
		unknown.put("reward_amount", "1");
		service.processVerifiedSsv(unknown);
		assertThat(count("SELECT count(*) FROM admob_ssv_transactions WHERE transaction_id='tx-unknown' "
				+ "AND verification_status='REJECTED' AND failure_reason='UNKNOWN_SESSION'")).isOne();

		ssv(session, "tx-wrong-amount", 7, "credits");
		assertThat(balance(user)).isEqualByComparingTo("0");
		assertThat(service.sessionStatus(user, session.sessionId()).status()).isEqualTo("FAILED");
		assertThat(count("SELECT count(*) FROM admob_ssv_transactions WHERE failure_reason='REWARD_MISMATCH'")).isOne();
	}

	@Test
	void expiredSessionsAreRejectedWithoutAReward() {
		AuthenticatedUser user = user();
		RewardSessionDto session = creditSession(user);
		jdbc.update("UPDATE reward_sessions SET created_at=NOW()-INTERVAL '20 minutes', updated_at=NOW(), expires_at=NOW()-INTERVAL '1 second' WHERE id=?", session.sessionId());

		ssv(session, "tx-expired", 1, "credits");

		assertThat(balance(user)).isEqualByComparingTo("0");
		assertThat(service.sessionStatus(user, session.sessionId()).status()).isEqualTo("EXPIRED");
		assertThat(count("SELECT count(*) FROM admob_ssv_transactions WHERE failure_reason='SESSION_EXPIRED'")).isOne();
	}

	@Test
	void dailyLimitAndCooldownAreBackendEnforced() {
		AuthenticatedUser user = user();
		jdbc.update("UPDATE advertising_reward_rules SET daily_limit=2, cooldown_seconds=300 WHERE scope_type='GLOBAL'");
		RewardSessionDto first = creditSession(user);
		ssv(first, "tx-limit-one", 1, "credits");

		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);

		jdbc.update("UPDATE reward_sessions SET rewarded_at=NOW()-INTERVAL '301 seconds' WHERE id=?", first.sessionId());
		RewardSessionDto second = creditSession(user);
		ssv(second, "tx-limit-two", 1, "credits");

		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
		assertThat(count("SELECT count(*) FROM reward_sessions WHERE user_id=? AND session_status='REWARDED'", user.userId()))
				.isEqualTo(2);
	}

	@Test
	void concurrentPendingSessionsForOnePlacementAreRejected() {
		AuthenticatedUser user = user();
		creditSession(user);
		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
	}

	@Test
	void disabledAdvertisingAndDisabledPlacementRefuseNewSessions() {
		AuthenticatedUser user = user();
		jdbc.update("UPDATE advertising_settings SET ads_enabled=FALSE");
		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);

		jdbc.update("UPDATE advertising_settings SET ads_enabled=TRUE");
		jdbc.update("UPDATE advertising_placements SET enabled=FALSE WHERE placement_code='REWARDED_CREDITS'");
		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
	}

	@Test
	void permanentThemeRewardUnlocksOnceAndTemporaryThemeAccessExpires() {
		String permanent = theme("it_permanent", true, null, true, 5, 0);
		String temporary = theme("it_temporary", false, 3600, true, 5, 0);
		AuthenticatedUser user = user();

		RewardSessionDto permanentSession = service.createSession(user,
				new CreateRewardSessionRequest("REWARDED_THEME", permanent), "ANDROID", "1.0.0", request(null, null, null));
		assertThat(permanentSession.permanent()).isTrue();
		ssv(permanentSession, "tx-theme-permanent", 1, "theme");

		assertThat(count("SELECT count(*) FROM user_theme_entitlements e JOIN themes t ON t.id=e.theme_id "
				+ "WHERE e.user_id=? AND t.theme_key=? AND e.expires_at IS NULL AND e.entitlement_status='ACTIVE'",
				user.userId(), permanent)).isOne();
		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_THEME", permanent),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);

		RewardSessionDto temporarySession = service.createSession(user,
				new CreateRewardSessionRequest("REWARDED_THEME", temporary), "ANDROID", "1.0.0", request(null, null, null));
		assertThat(temporarySession.rewardDurationSeconds()).isEqualTo(3600);
		ssv(temporarySession, "tx-theme-temporary", 1, "theme");
		assertThat(count("SELECT count(*) FROM user_theme_entitlements e JOIN themes t ON t.id=e.theme_id "
				+ "WHERE e.user_id=? AND t.theme_key=? AND e.expires_at IS NOT NULL AND e.entitlement_status='ACTIVE'",
				user.userId(), temporary)).isOne();
		assertThat(service.myThemes(user).items()).anySatisfy(item -> {
			assertThat(item.themeId()).isEqualTo(temporary);
			assertThat(item.expiresAt()).isNotNull();
		});

		jdbc.update("UPDATE user_theme_entitlements SET activation_starts_at=NOW()-INTERVAL '2 hours', expires_at=NOW()-INTERVAL '1 second' WHERE reward_session_id=?",
				temporarySession.sessionId());
		assertThat(service.myThemes(user).items()).noneMatch(item -> temporary.equals(item.themeId()));
		assertThat(service.publishedThemes(user).items()).anySatisfy(item -> {
			if (temporary.equals(item.themeId())) {
				assertThat(item.access().canActivate()).isFalse();
				assertThat(item.access().reason()).isEqualTo("REWARD_REQUIRED");
			}
		});
	}

	@Test
	void eachThemeHasItsOwnDailyLimitAndCooldownUnderThePlacementLimit() {
		// A2-07: theme A's limit (1 a day) and cooldown must not block theme B; the placement limit still applies
		jdbc.update("UPDATE advertising_placements SET daily_limit=2, cooldown_seconds=0 WHERE placement_code='REWARDED_THEME'");
		String a = theme("it_limit_a", true, null, true, 1, 3600);
		String b = theme("it_limit_b", true, null, true, 1, 3600);
		String c = theme("it_limit_c", true, null, true, 1, 3600);
		AuthenticatedUser user = user();

		ssv(themeSession(user, a), "tx-limit-a", 1, "theme");
		assertThatThrownBy(() -> themeSession(user, a)).isInstanceOf(ApiException.class); // already permanent
		RewardSessionDto second = themeSession(user, b);
		ssv(second, "tx-limit-b", 1, "theme");
		assertThat(count("SELECT count(*) FROM user_theme_entitlements WHERE user_id=? AND entitlement_status='ACTIVE'",
				user.userId())).isEqualTo(2);
		// two rewards today exhaust the placement's own limit of 2 for every theme
		assertThatThrownBy(() -> themeSession(user, c)).isInstanceOf(ApiException.class);
	}

	@Test
	void guestMergeMovesThemeUnlocksAndPendingRewardsToTheTarget() {
		// A2-04 / A4-08
		jdbc.update("UPDATE advertising_placements SET eligibility='{}'::jsonb");
		String permanent = theme("it_merge_perm", true, null, true, 5, 0);
		String shared = theme("it_merge_shared", true, null, true, 5, 0);
		AuthenticatedUser guest = guestUser();
		AuthenticatedUser target = user();
		ssv(themeSession(guest, permanent), "tx-merge-perm", 1, "theme");
		ssv(themeSession(guest, shared), "tx-merge-shared-guest", 1, "theme");
		ssv(themeSession(target, shared), "tx-merge-shared-target", 1, "theme");
		RewardSessionDto pending = creditSession(guest);

		new org.springframework.transaction.support.TransactionTemplate(txManager)
				.executeWithoutResult(s -> guestMerge.mergeGuest(guest.userId(), target.userId(), Instant.now()));

		assertThat(service.myThemes(target).items()).extracting(item -> item.themeId()).contains(permanent, shared);
		assertThat(count("SELECT count(*) FROM user_theme_entitlements WHERE user_id=?", guest.userId())).isZero();
		assertThat(count("SELECT count(*) FROM user_theme_entitlements e JOIN themes t ON t.id=e.theme_id "
				+ "WHERE e.user_id=? AND t.theme_key=?", target.userId(), shared)).isOne();
		// the callback for the guest's pending ad now rewards the target, who can poll it
		ssv(pending, "tx-merge-pending", 1, "credits");
		assertThat(balance(target)).isEqualByComparingTo("1");
		assertThat(service.sessionStatus(target, pending.sessionId()).status()).isEqualTo("REWARDED");
	}

	private RewardSessionDto themeSession(AuthenticatedUser user, String themeKey) {
		return service.createSession(user, new CreateRewardSessionRequest("REWARDED_THEME", themeKey), "ANDROID",
				"1.0.0", request(null, null, null));
	}

	private AuthenticatedUser guestUser() {
		UUID id = jdbc.queryForObject("INSERT INTO users (account_type, account_status) VALUES ('GUEST', 'ACTIVE') "
				+ "RETURNING id", UUID.class);
		return new AuthenticatedUser(id, UUID.randomUUID(), null, AuthenticatedUser.GUEST);
	}

	@Test
	void nonRepeatableTemporaryThemeCannotBeActivatedAgain() {
		String themeKey = theme("it_no_repeat", false, 3600, false, 5, 0);
		AuthenticatedUser user = user();
		RewardSessionDto session = service.createSession(user, new CreateRewardSessionRequest("REWARDED_THEME", themeKey),
				"ANDROID", "1.0.0", request(null, null, null));
		ssv(session, "tx-no-repeat", 1, "theme");

		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_THEME", themeKey),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
	}

	@Test
	void everySeededThemeButTheClassicsCanBeUnlockedWithThePlacementsOwnAdUnit() {
		List<String> keys = jdbc.queryForList("""
				SELECT theme_key FROM themes WHERE created_by_user_id IS NULL AND theme_key NOT LIKE 'it\\_%'
				AND theme_key NOT IN ('classic_light', 'classic_dark')""", String.class);
		assertThat(keys).hasSize(45).contains("ocean_blue", "aurora", "twilight", "custom");
		// the configs as V40 seeds them (the reset above removed them): enabled, no ad unit of their own
		jdbc.update("""
				INSERT INTO theme_reward_configs (theme_id, enabled, ad_unit_profile_id, reward_duration_type, duration_seconds,
				    repeat_activation, daily_limit, cooldown_seconds)
				SELECT id, TRUE, NULL::uuid, 'TEMPORARY', 86400, TRUE, 3, 0 FROM themes
				WHERE access_type = 'REWARDED_AD' AND theme_key NOT LIKE 'it\\_%'""");
		// without an ad unit anywhere there is no ad to play
		assertThatThrownBy(() -> themeSession(user(), "ocean_blue")).isInstanceOf(ApiException.class);
		jdbc.update("""
				UPDATE advertising_placements SET default_ad_unit_profile_id =
				(SELECT id FROM admob_ad_unit_profiles WHERE profile_code='THEME') WHERE placement_code='REWARDED_THEME'""");
		String adUnit = jdbc.queryForObject("SELECT ad_unit_id FROM admob_ad_unit_profiles WHERE profile_code='THEME'",
				String.class);
		for (String key : keys) {
			assertThat(themeSession(user(), key).adUnitId()).as(key).isEqualTo(adUnit);
		}
	}

	@Test
	void unpublishedAndNonRewardThemesCannotStartThemeRewardSessions() {
		String unpublished = theme("it_unpublished", true, null, true, 5, 0);
		jdbc.update("UPDATE themes SET publication_status='DRAFT' WHERE theme_key=?", unpublished);
		AuthenticatedUser user = user();
		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_THEME", unpublished),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_THEME", "classic_dark"),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
	}



	@Test
	void adminThemeAndRewardConfigurationApplyWithoutAnAppRelease() throws Exception {
		AuthenticatedUser user = user();
		UUID actor = user.userId();
		Map<String, Object> created = admin.createTheme(actor,
				new AdminThemeRequest("it_admin_remote", "Admin Remote", "Created by the dashboard", null,
						jsonMapper.readTree(manifest()), 222, List.of("am"), List.of("qwerty"), "REWARDED_AD", "PUBLISHED"));
		assertThat(created).containsEntry("theme_key", "it_admin_remote").containsEntry("access_type", "REWARDED_AD");

		Map<String, Object> reward = admin.updateThemeReward(actor, "it_admin_remote",
				new ThemeRewardConfigRequest(true, "THEME", false, 3600, true, 2, 0, true));
		assertThat(reward).containsEntry("enabled", true).containsEntry("duration_seconds", 3600);

		var published = service.publishedThemes(user).items().stream()
				.filter(item -> "it_admin_remote".equals(item.themeId())).findFirst().orElseThrow();
		assertThat(published.accessType()).isEqualTo("REWARDED_AD");
		assertThat(published.access().canActivate()).isFalse();
		assertThat(published.reward().enabled()).isTrue();
		assertThat(published.reward().permanent()).isFalse();
		assertThat(published.reward().durationSeconds()).isEqualTo(3600);
		assertThat(published.manifest().path("tokens").path("accent").asText()).isEqualTo("FF8E24AA");

		RewardSessionDto session = service.createSession(user,
				new CreateRewardSessionRequest("REWARDED_THEME", "it_admin_remote"), "ANDROID", "1.0.0", request(null, null, null));
		ssv(session, "tx-admin-theme", 1, "theme");
		assertThat(service.myThemes(user).items()).anySatisfy(item -> {
			assertThat(item.themeId()).isEqualTo("it_admin_remote");
			assertThat(item.expiresAt()).isNotNull();
		});
	}

	@Test
	void adminRewardRuleUpsertDrivesGeographicBackendResolution() {
		AuthenticatedUser user = user();
		admin.upsertRewardRule(user.userId(), "COUNTRY", "ET", new RewardRuleRequest(7, 5, 0, true, "P7"));

		RewardSessionDto session = service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request("ET", null, null));

		assertThat(session.credits()).isEqualTo(7);
		assertThat(session.adUnitId()).isEqualTo("ca-app-pub-test/seven");
	}

	@Test
	void mismatchedAdUnitPlatformNeverStartsARewardSession() {
		jdbc.update("UPDATE admob_ad_unit_profiles SET platform='IOS' WHERE profile_code='P1'");
		AuthenticatedUser user = user();

		assertThatThrownBy(() -> service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
		assertThat(service.advertisingConfig(user, "ANDROID", "1.0.0", request(null, null, null)).placements())
				.anySatisfy(placement -> {
					if ("REWARDED_CREDITS".equals(placement.placement())) {
						assertThat(placement.enabled()).isFalse();
						assertThat(placement.unavailableReason()).isEqualTo("AD_UNIT_INCOMPATIBLE");
					}
				});
	}

	@Test
	void guestEligibilityIsParsedAsJsonAndFailsClosed() {
		jdbc.update("UPDATE advertising_placements SET eligibility='{\"guestAllowed\": false}'::jsonb WHERE placement_code='REWARDED_CREDITS'");
		UUID id = jdbc.queryForObject("INSERT INTO users (account_type, account_status) VALUES ('GUEST', 'ACTIVE') RETURNING id", UUID.class);
		AuthenticatedUser guest = new AuthenticatedUser(id, UUID.randomUUID(), null, AuthenticatedUser.GUEST);

		assertThatThrownBy(() -> service.createSession(guest, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);

		jdbc.update("UPDATE advertising_placements SET eligibility='true'::jsonb WHERE placement_code='REWARDED_CREDITS'");
		assertThatThrownBy(() -> service.createSession(guest, new CreateRewardSessionRequest("REWARDED_CREDITS", null),
				"ANDROID", "1.0.0", request(null, null, null))).isInstanceOf(ApiException.class);
	}

	private RewardSessionDto creditSession(AuthenticatedUser user) {
		return service.createSession(user, new CreateRewardSessionRequest("REWARDED_CREDITS", null), "ANDROID", "1.0.0",
				request(null, null, null));
	}

	private void ssv(RewardSessionDto session, String transactionId, int amount, String item) {
		Map<String, String> p = new HashMap<>();
		p.put("transaction_id", transactionId);
		p.put("custom_data", session.verificationToken());
		p.put("ad_unit", session.adUnitId());
		p.put("reward_item", item);
		p.put("reward_amount", String.valueOf(amount));
		p.put("ad_network", "5450213213286189855");
		p.put("timestamp", String.valueOf(Instant.now().toEpochMilli()));
		p.put("key_id", "1");
		service.processVerifiedSsv(p);
	}

	private MockHttpServletRequest request(String ipCountry, String networkHint, String simHint) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("203.0.113.10");
		if (ipCountry != null) {
			request.addHeader("CF-IPCountry", ipCountry);
		}
		if (networkHint != null) {
			request.addHeader("X-Qal-Network-Country", networkHint);
		}
		if (simHint != null) {
			request.addHeader("X-Qal-Sim-Country", simHint);
		}
		return request;
	}

	private void profile(String code, String adUnit, String item, int amount) {
		jdbc.update("""
				INSERT INTO admob_ad_unit_profiles (profile_code, platform, ad_unit_id, environment, expected_reward_item,
				    expected_reward_amount, profile_status)
				VALUES (?, 'ANDROID', ?, 'TEST', ?, ?, 'ACTIVE')""", code, adUnit, item, amount);
	}

	private void rule(String scope, String country, String region, int amount, int daily, int cooldown, String profile) {
		UUID regionId = region == null ? null
				: jdbc.queryForObject("SELECT id FROM reward_regions WHERE region_code=?", UUID.class, region);
		UUID profileId = jdbc.queryForObject("SELECT id FROM admob_ad_unit_profiles WHERE profile_code=?", UUID.class,
				profile);
		jdbc.update("""
				INSERT INTO advertising_reward_rules (scope_type, country_code, region_id, credits, daily_limit, cooldown_seconds,
				    active, ad_unit_profile_id)
				VALUES (?,?,?,?,?,?,TRUE,?)""", scope, country, regionId, amount, daily, cooldown, profileId);
	}

	private void region(String code, String name, String... countries) {
		jdbc.update("INSERT INTO reward_regions (region_code, display_name, active, priority) VALUES (?,?,TRUE,0)", code, name);
		UUID id = jdbc.queryForObject("SELECT id FROM reward_regions WHERE region_code=?", UUID.class, code);
		for (String country : countries) {
			jdbc.update("INSERT INTO reward_region_countries (region_id, country_code) VALUES (?,?)", id, country);
		}
	}

	private String theme(String key, boolean permanent, Integer duration, boolean repeat, int daily, int cooldown) {
		jdbc.update("""
				INSERT INTO themes (theme_key, display_name, manifest, display_order, access_type, publication_status, published_at)
				VALUES (?, ?, ?::jsonb, 200, 'REWARDED_AD', 'PUBLISHED', NOW())""", key, key, manifest());
		UUID themeId = jdbc.queryForObject("SELECT id FROM themes WHERE theme_key=?", UUID.class, key);
		UUID profileId = jdbc.queryForObject("SELECT id FROM admob_ad_unit_profiles WHERE profile_code='THEME'", UUID.class);
		jdbc.update("""
				INSERT INTO theme_reward_configs (theme_id, enabled, ad_unit_profile_id, reward_duration_type, duration_seconds,
				    repeat_activation, daily_limit, cooldown_seconds, active)
				VALUES (?, TRUE, ?, ?, ?, ?, ?, ?, TRUE)""", themeId, profileId,
				permanent ? "PERMANENT" : "TEMPORARY", duration, repeat, daily, cooldown);
		return key;
	}

	private String manifest() {
		return "{\"schemaVersion\":1,\"tokens\":{\"isLight\":false,\"bgTop\":\"FF000000\",\"bgBottom\":\"FF000000\","
				+ "\"key\":\"FF111111\",\"special\":\"FF222222\",\"pressed\":\"FF333333\",\"accent\":\"FF8E24AA\","
				+ "\"onAccent\":\"FFFFFFFF\",\"accentText\":\"FFCE93D8\",\"keyText\":\"FFFFFFFF\",\"specialText\":\"FFFFFFFF\","
				+ "\"hintText\":\"FFAAAAAA\",\"border\":\"00000000\",\"borderWidthDp\":0,\"shadow\":\"00000000\",\"shadowDyDp\":0,"
				+ "\"cornerRadiusDp\":6.0,\"stripBg\":\"FF000000\",\"stripText\":\"FFFFFFFF\",\"stripDivider\":\"FF222222\","
				+ "\"warn\":\"FFFFB74D\",\"popupBg\":\"FF111111\",\"popupText\":\"FFFFFFFF\",\"popupBorder\":\"FF333333\"}}";
	}

	private AuthenticatedUser user() {
		UUID id = jdbc.queryForObject("INSERT INTO users (account_type, account_status) VALUES ('REGISTERED', 'ACTIVE') "
				+ "RETURNING id", UUID.class);
		return new AuthenticatedUser(id, UUID.randomUUID(), null, AuthenticatedUser.REGISTERED);
	}

	private BigDecimal balance(AuthenticatedUser user) {
		return credits.balance(user.userId(), Instant.now()).exact();
	}

	private int count(String sql, Object... args) {
		Integer count = jdbc.queryForObject(sql, Integer.class, args);
		return count == null ? 0 : count;
	}
}
