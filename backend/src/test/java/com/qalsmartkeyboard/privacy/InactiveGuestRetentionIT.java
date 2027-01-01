package com.qalsmartkeyboard.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.qalsmartkeyboard.platform.crypto.CryptoShreddedException;
import com.qalsmartkeyboard.platform.crypto.EncryptedValue;
import com.qalsmartkeyboard.platform.crypto.EncryptionContext;
import com.qalsmartkeyboard.platform.crypto.UserDataEncryption;
import com.qalsmartkeyboard.platform.retention.RetentionRule;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Rule {@code inactive-guest-accounts} (ADR 0020 D6) on PostgreSQL 18 with an injected clock: a guest unused for the
 * period goes the whole account deletion path (ADR 0015: data keys shredded, every module's personal rows gone, the
 * credit ledger and reward sessions kept on the anonymised id); a guest used inside the period, or exactly at the
 * cutoff, stays; a guest with a payment order, a store purchase, a subscription, purchased or adjusted credits stays; a
 * guest whose row another transaction holds (a sign-in merging it) is skipped; re-runs change nothing; the switch turns
 * the rule off; merged guests still go by {@code merged-guest-accounts}. The scheduled executor and the retention task
 * are off: the test drives both with its clock.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.privacy.deletion.executor-enabled=false",
		"qal.retention.enabled=false" })
@Testcontainers
class InactiveGuestRetentionIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");
	static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
	static final String RULE = InactiveGuestRetention.INACTIVE_GUESTS;

	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	JdbcClient client;
	@Autowired
	PlatformTransactionManager transactionManager;
	@Autowired
	RetentionPolicy policy;
	@Autowired
	RetentionProperties properties;
	@Autowired
	DeletionExecutor executor;
	@Autowired
	DeletionRequestService deletions;
	@Autowired
	UserDataEncryption encryption;

	// ------------------------------------------------------------------------------------------------ helpers

	RetentionJob.Result run() {
		RetentionJob.Result result = new RetentionJob(client, new TransactionTemplate(transactionManager), policy,
				properties, CLOCK, new SimpleMeterRegistry()).run();
		assertThat(result.failed()).isEmpty();
		assertThat(result.skipped()).isEmpty();
		return result;
	}

	Instant cutoff() {
		return NOW.minus(policy.rule(RULE).orElseThrow().period());
	}

	Instant outside() {
		return cutoff().minusSeconds(1);
	}

	static Timestamp ts(Instant i) {
		return i == null ? null : Timestamp.from(i);
	}

	int count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Integer.class, args);
	}

	String status(UUID user) {
		return jdbc.queryForObject("SELECT account_status FROM users WHERE id = ?", String.class, user);
	}

	int requests(UUID user) {
		return count("SELECT count(*) FROM user_deletion_requests WHERE user_id = ?", user);
	}

	static String hex64() {
		return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "").substring(0, 64);
	}

	/** An ACTIVE guest created (and last signed in) at {@code created}. */
	UUID guest(Instant created) {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, account_type, account_status, guest_trial_tier, last_login_at, created_at,"
				+ " updated_at) VALUES (?, 'GUEST', 'ACTIVE', 'VERIFIED', ?, ?, ?)", id, ts(created), ts(created),
				ts(created));
		return id;
	}

	UUID registered() {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, account_status) VALUES (?, 'ACTIVE')", id);
		return id;
	}

	/** A session row created at {@code created} and last presented at {@code lastUsed} (may be null). */
	UUID session(UUID user, Instant created, Instant lastUsed) {
		UUID id = UUID.randomUUID();
		Instant expires = (lastUsed == null ? created : lastUsed).plus(Duration.ofDays(60));
		jdbc.update("INSERT INTO user_sessions (id, user_id, token_family_id, refresh_token_hash, session_status,"
				+ " created_at, last_used_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id, user, UUID.randomUUID(),
				hex64(), expires.isBefore(NOW) ? "EXPIRED" : "ACTIVE", ts(created), ts(lastUsed), ts(expires));
		return id;
	}

	UUID creditAccount(UUID user) {
		return jdbc.queryForObject("INSERT INTO ai_credit_accounts (user_id, balance_units) VALUES (?, 5) RETURNING id",
				UUID.class, user);
	}

	UUID lot(UUID account, String source, UUID paymentOrder) {
		return jdbc.queryForObject("INSERT INTO ai_credit_lots (credit_account_id, lot_source, initial_units,"
				+ " remaining_units, payment_order_id) VALUES (?, ?, 5, 5, ?) RETURNING id", UUID.class, account, source,
				paymentOrder);
	}

	UUID price() {
		UUID product = jdbc.queryForObject("""
				INSERT INTO billing_products (product_code, product_type, plan_id, display_name, product_status)
				SELECT 'p-' || gen_random_uuid(), 'SUBSCRIPTION', id, 'Plus', 'ACTIVE' FROM subscription_plans
				WHERE plan_code = 'PREMIUM' RETURNING id""", UUID.class);
		return jdbc.queryForObject("""
				INSERT INTO billing_prices (billing_product_id, sales_channel, currency_code, amount_minor, billing_period,
				       renewal_model) VALUES (?, 'WEB', 'ETB', 29900, 'MONTHLY', 'MANUAL_RENEW') RETURNING id""", UUID.class,
				product);
	}

	UUID paymentOrder(UUID user) {
		UUID price = price();
		UUID product = jdbc.queryForObject("SELECT billing_product_id FROM billing_prices WHERE id = ?", UUID.class,
				price);
		return jdbc.queryForObject("""
				INSERT INTO payment_orders (order_reference, user_id, billing_product_id, billing_price_id, order_type,
				       sales_channel, market_country_code, currency_code, list_amount_minor, discount_minor, tax_minor,
				       amount_minor, order_status, idempotency_key, paid_at)
				VALUES (?, ?, ?, ?, 'SUBSCRIPTION_PURCHASE', 'WEB', 'ZZ', 'ETB', 29900, 0, 0, 29900, 'PAID', ?, now())
				RETURNING id""", UUID.class, "ORD-" + UUID.randomUUID().toString().substring(0, 8), user, product, price,
				"order-key-" + UUID.randomUUID());
	}

	void storePurchase(UUID user) {
		UUID price = price();
		UUID provider = jdbc.queryForObject("""
				INSERT INTO payment_providers (provider_code, display_name, provider_type, provider_status, is_active)
				VALUES (?, 'Store', 'APP_STORE', 'ACTIVE', TRUE) RETURNING id""", UUID.class,
				"st-" + UUID.randomUUID().toString().substring(0, 12));
		UUID mapping = jdbc.queryForObject("""
				INSERT INTO external_product_mappings (billing_price_id, provider_id, external_product_id)
				VALUES (?, ?, 'plus.monthly') RETURNING id""", UUID.class, price, provider);
		jdbc.update("""
				INSERT INTO store_purchases (user_id, provider_id, provider_type, external_product_mapping_id,
				       purchase_token_hash, purchase_token_ciphertext, original_transaction_id, environment, purchase_status,
				       purchased_at) VALUES (?, ?, 'APP_STORE', ?, ?, ?, 'orig-1', 'PRODUCTION', 'ACTIVE', now())""", user,
				provider, mapping, hex64(), new byte[] { 1, 2, 3 });
	}

	void subscription(UUID user) {
		jdbc.update("INSERT INTO user_subscriptions (user_id, plan_id, source_type, billing_mode, subscription_status,"
				+ " current_period_start, current_period_end, started_at) SELECT ?, id, 'ADMIN_GRANT', 'GRANT', 'ACTIVE', "
				+ "now(), now() + interval '30 days', now() FROM subscription_plans WHERE plan_code = 'PREMIUM' LIMIT 1",
				user);
	}

	/** A verified rewarded-theme session and the theme it unlocked: free-tier rows a guest may have. */
	UUID rewardedTheme(UUID user) {
		UUID theme = jdbc.queryForObject("SELECT id FROM themes WHERE theme_key = 'classic_light'", UUID.class);
		UUID adProfile = jdbc.queryForObject(
				"SELECT id FROM admob_ad_unit_profiles WHERE profile_code = 'GOOGLE_TEST_REWARDED'", UUID.class);
		UUID rewardSession = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO reward_sessions (id, verification_token_hash, user_id, placement_code, reward_type, theme_id,
				    theme_key, reward_permanent, ad_unit_profile_id, ad_unit_id, expected_reward_item, expected_reward_amount,
				    policy_snapshot, session_status, expires_at, verified_at, rewarded_at)
				VALUES (?, ?, ?, 'REWARDED_THEME', 'THEME', ?, 'classic_light', TRUE, ?, 'ca-app-pub-test/one', 'credits', 1,
				    '{}'::jsonb, 'REWARDED', now() + interval '10 minutes', now(), now())""", rewardSession, hex64(), user,
				theme, adProfile);
		jdbc.update("INSERT INTO user_theme_entitlements (user_id, theme_id, unlock_source, reward_session_id)"
				+ " VALUES (?, ?, 'REWARDED_AD', ?)", user, theme, rewardSession);
		return rewardSession;
	}

	// ------------------------------------------------------------------------------------------------ tests

	@Test
	void theRuleIsRegisteredWithNinetyDaysAndTheSetting() {
		RetentionRule rule = policy.rule(RULE).orElseThrow();
		assertThat(rule.period()).isEqualTo(Duration.ofDays(90));
		assertThat(rule.executable()).isTrue();
		assertThat(rule.ownerModule()).isEqualTo("privacy");
	}

	@Test
	void anIdleGuestGoesTheWholeAccountDeletionPath() {
		Instant old = outside().minus(Duration.ofDays(100));
		UUID guest = guest(old);
		session(guest, old, outside().minusSeconds(60)); // last presented just before the cutoff
		jdbc.update("INSERT INTO user_devices (user_id, installation_id, platform) VALUES (?, ?, 'ANDROID')", guest,
				UUID.randomUUID());
		UUID account = creditAccount(guest);
		lot(account, "GRANT", null);
		lot(account, "REWARDED_AD", null);
		lot(account, "REFUND", null);
		UUID rewardSession = rewardedTheme(guest);
		EncryptionContext context = EncryptionContext.of("user_history_items", "input_ciphertext", UUID.randomUUID());
		EncryptedValue sealed = encryption.encrypt(guest, context, "hello".getBytes(StandardCharsets.UTF_8));

		RetentionJob.Result result = run();

		assertThat(result.purged().get(RULE)).isPositive();
		assertThat(status(guest)).isEqualTo("DELETION_PENDING");
		assertThat(jdbc.queryForMap("SELECT request_status, requested_at, scheduled_purge_at FROM user_deletion_requests"
				+ " WHERE user_id = ?", guest)).containsEntry("request_status", "SCHEDULED")
				.containsEntry("scheduled_purge_at", ts(NOW)).containsEntry("requested_at", ts(NOW));

		assertThat(executor.runOnce(NOW)).isPositive();

		// the ADR 0015 path: closed, shredded, purged by every participant, anonymised
		assertThat(jdbc.queryForObject("SELECT request_status FROM user_deletion_requests WHERE user_id = ?",
				String.class, guest)).isEqualTo("COMPLETED");
		assertThat(status(guest)).isEqualTo("DELETED");
		assertThat(count("SELECT count(*) FROM user_data_keys WHERE user_id = ? AND key_status <> 'DESTROYED'", guest))
				.isZero();
		assertThatThrownBy(() -> encryption.decrypt(guest, context, sealed.ciphertext()))
				.isInstanceOf(CryptoShreddedException.class);
		for (String table : List.of("user_sessions", "user_devices", "user_theme_entitlements")) {
			assertThat(count("SELECT count(*) FROM " + table + " WHERE user_id = ?", guest)).as(table).isZero();
		}
		// kept pseudonymised like in every deletion: the credit ledger and the reward evidence
		assertThat(count("SELECT count(*) FROM ai_credit_lots WHERE credit_account_id = ?", account)).isEqualTo(3);
		assertThat(count("SELECT count(*) FROM reward_sessions WHERE id = ?", rewardSession)).isOne();
	}

	@Test
	void guestsUsedInsideThePeriodOrAtTheCutoffAreKept() {
		Instant old = outside().minus(Duration.ofDays(200));
		UUID recentlyUsed = guest(old);
		session(recentlyUsed, old, NOW.minus(Duration.ofDays(10)));
		UUID newSession = guest(old);
		session(newSession, cutoff().plusSeconds(1), null);
		UUID rotatedAtCutoff = guest(old);
		UUID s = session(rotatedAtCutoff, old, null);
		// a rotation at the cutoff: the family lives on (its successor expires 60 days later), so user-sessions keeps it
		jdbc.update("UPDATE user_sessions SET rotated_at = ?, expires_at = ? WHERE id = ?", ts(cutoff()),
				ts(cutoff().plus(Duration.ofDays(60))), s);
		// sessions already purged (shorter periods configured), but the device or the credit ledger saw it lately
		UUID deviceSeen = guest(old);
		jdbc.update("INSERT INTO user_devices (user_id, installation_id, platform, last_seen_at) VALUES (?, ?, 'ANDROID', ?)",
				deviceSeen, UUID.randomUUID(), ts(NOW.minus(Duration.ofDays(20))));
		UUID usedCredits = guest(old);
		UUID account = creditAccount(usedCredits);
		UUID grant = lot(account, "GRANT", null);
		jdbc.update("INSERT INTO ai_credit_transactions (credit_account_id, lot_id, transaction_type, delta_units,"
				+ " balance_after, created_at) VALUES (?, ?, 'CONSUMPTION', -1, 4, ?)", account, grant,
				ts(NOW.minus(Duration.ofDays(5))));
		// an expiry written lately by a sweep is not use
		UUID onlyExpired = guest(old);
		UUID expiredAccount = creditAccount(onlyExpired);
		UUID expiredLot = lot(expiredAccount, "GRANT", null);
		jdbc.update("INSERT INTO ai_credit_transactions (credit_account_id, lot_id, transaction_type, delta_units,"
				+ " balance_after, created_at) VALUES (?, ?, 'EXPIRY', -5, 0, ?)", expiredAccount, expiredLot,
				ts(NOW.minus(Duration.ofDays(1))));
		UUID youngNoSession = guest(cutoff().plusSeconds(1));
		UUID signedInLately = guest(old);
		jdbc.update("UPDATE users SET last_login_at = ? WHERE id = ?", ts(cutoff()), signedInLately);
		UUID registeredIdle = registered();
		jdbc.update("UPDATE users SET created_at = ?, last_login_at = ? WHERE id = ?", ts(old), ts(old), registeredIdle);

		run();

		Map<String, UUID> kept = Map.of("recentlyUsed", recentlyUsed, "newSession", newSession, "rotatedAtCutoff",
				rotatedAtCutoff, "youngNoSession", youngNoSession, "signedInLately", signedInLately, "registeredIdle",
				registeredIdle, "deviceSeen", deviceSeen, "usedCredits", usedCredits);
		kept.forEach((name, id) -> {
			assertThat(status(id)).as(name).isEqualTo("ACTIVE");
			assertThat(requests(id)).as(name).isZero();
		});
		assertThat(status(onlyExpired)).isEqualTo("DELETION_PENDING");
	}

	@Test
	void guestsWithPaymentsPurchasesSubscriptionsOrPaidCreditsAreNeverDeleted() {
		Instant old = outside().minus(Duration.ofDays(300));
		UUID withOrder = guest(old);
		paymentOrder(withOrder);
		UUID withStorePurchase = guest(old);
		storePurchase(withStorePurchase);
		UUID withSubscription = guest(old);
		subscription(withSubscription);
		UUID withPurchasedCredits = guest(old);
		lot(creditAccount(withPurchasedCredits), "PURCHASE", paymentOrder(registered()));
		UUID withAdjustedCredits = guest(old);
		lot(creditAccount(withAdjustedCredits), "ADJUSTMENT", null);
		UUID freeOnly = guest(old); // the control: same age, free credits only
		lot(creditAccount(freeOnly), "GRANT", null);

		run();

		for (UUID kept : List.of(withOrder, withStorePurchase, withSubscription, withPurchasedCredits,
				withAdjustedCredits)) {
			assertThat(status(kept)).isEqualTo("ACTIVE");
			assertThat(requests(kept)).isZero();
		}
		assertThat(status(freeOnly)).isEqualTo("DELETION_PENDING");
	}

	@Test
	void reRunsScheduleEachGuestOnceAndAfterTheDeletionChangeNothing() {
		Instant old = outside().minus(Duration.ofDays(30));
		UUID a = guest(old);
		UUID b = guest(old);

		run();
		run();

		assertThat(requests(a)).isOne();
		assertThat(requests(b)).isOne();
		executor.runOnce(NOW);
		assertThat(status(a)).isEqualTo("DELETED");

		run();
		executor.runOnce(NOW);

		assertThat(requests(a)).isOne();
		assertThat(requests(b)).isOne();
		assertThat(status(b)).isEqualTo("DELETED");
	}

	@Test
	void aGuestWhoseRowIsHeldByASignInIsSkippedNotWaitedFor() throws Exception {
		UUID held = guest(outside().minus(Duration.ofDays(30)));
		ExecutorService pool = Executors.newSingleThreadExecutor();
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try {
			Future<?> holder = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
				client.sql("SELECT id FROM users WHERE id = :id FOR NO KEY UPDATE").param("id", held).query().listOfRows();
				locked.countDown();
				try {
					release.await(60, TimeUnit.SECONDS);
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}));
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

			run();

			assertThat(requests(held)).isZero();
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			pool.shutdownNow();
		}
		run();
		assertThat(status(held)).isEqualTo("DELETION_PENDING");
	}

	@Test
	void theSwitchTurnsTheRuleOff() {
		UUID idle = guest(outside().minus(Duration.ofDays(30)));
		InactiveGuestRetention off = new InactiveGuestRetention(client, deletions, new InactiveGuestProperties(false));
		RetentionRule rule = policy.rule(RULE).orElseThrow();

		Integer rows = new TransactionTemplate(transactionManager)
				.execute(s -> off.purge(rule, NOW, cutoff(), properties.batchSize()));

		assertThat(rows).isZero();
		assertThat(status(idle)).isEqualTo("ACTIVE");
		assertThat(requests(idle)).isZero();
	}

	@Test
	void mergedGuestsAreStillDeletedByTheirOwnRule() {
		UUID target = registered();
		UUID merged = UUID.randomUUID();
		Instant old = NOW.minus(Duration.ofDays(400));
		jdbc.update("INSERT INTO users (id, account_type, account_status, merged_into_user_id, created_at, updated_at)"
				+ " VALUES (?, 'GUEST', 'MERGED', ?, ?, ?)", merged, target, ts(old), ts(old));
		UUID mergedRecently = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, account_type, account_status, merged_into_user_id, created_at, updated_at)"
				+ " VALUES (?, 'GUEST', 'MERGED', ?, ?, ?)", mergedRecently, target, ts(old), ts(NOW.minusSeconds(60)));

		RetentionJob.Result result = run();

		assertThat(result.purged().get("merged-guest-accounts")).isPositive();
		assertThat(count("SELECT count(*) FROM users WHERE id = ?", merged)).isZero();
		assertThat(status(mergedRecently)).isEqualTo("MERGED");
		assertThat(requests(mergedRecently)).isZero();
		assertThat(status(target)).isEqualTo("ACTIVE");
		assertThat(requests(target)).isZero();
	}
}
