package com.qalsmartkeyboard.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * ADR 0008 amendment 2026-12-30, the credit side of the guest trial tiers: the daily grant by tier, nothing on the
 * creation day of a guest over the per-connection limit, the daily pool (exhaustion, no overshoot under concurrent
 * grants, the daily reset, a replay that gives its charge back), registered users untouched, and the job pre-funding
 * VERIFIED guests only.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.entitlements.cache-ttl=0s" })
@Testcontainers
@Import(GuestTrialGrantIT.Fixtures.class)
class GuestTrialGrantIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	static final AtomicReference<Instant> NOW = new AtomicReference<>();
	static final ZoneId MARKET = ZoneId.of("Africa/Addis_Ababa");

	@TestConfiguration(proxyBeanMethods = false)
	static class Fixtures {

		@Bean
		@Primary
		Clock guestTrialTestClock() {
			return new Clock() {
				@Override
				public ZoneId getZone() {
					return ZoneOffset.UTC;
				}

				@Override
				public Clock withZone(ZoneId zone) {
					return this;
				}

				@Override
				public Instant instant() {
					Instant fixed = NOW.get();
					return fixed != null ? fixed : Instant.now();
				}
			};
		}
	}

	@Autowired
	DailyCreditGrant grant;
	@Autowired
	JdbcCredits wallet;
	@Autowired
	Metering metering;
	@Autowired
	JdbcTemplate jdbc;

	/** The guests this test made: the database is shared by the tests of this class. */
	final List<UUID> made = new ArrayList<>();

	@BeforeEach
	void defaults() {
		made.clear();
		settings(5, 2, 10, 2000);
		jdbc.update("DELETE FROM guest_trial_pool_days");
	}

	@AfterEach
	void realTime() {
		NOW.set(null);
	}

	void settings(double verified, double basic, int perConnection, double pool) {
		jdbc.update("""
				UPDATE guest_trial_settings SET verified_daily_credits = ?, basic_daily_credits = ?,
				    basic_guests_per_connection = ?, daily_pool_credits = ? WHERE id = 1""", BigDecimal.valueOf(verified),
				BigDecimal.valueOf(basic), perConnection, BigDecimal.valueOf(pool));
	}

	UUID guest(String tier, boolean connectionLimited) {
		Instant created = NOW.get() != null ? NOW.get() : Instant.now();
		UUID id = jdbc.queryForObject("""
				INSERT INTO users (account_type, account_status, guest_trial_tier, guest_trial_connection_limited,
				                   created_at)
				VALUES ('GUEST', 'ACTIVE', ?, ?, ?) RETURNING id""", UUID.class, tier, connectionLimited,
				Timestamp.from(created));
		made.add(id);
		return id;
	}

	BigDecimal balance(UUID user) {
		return wallet.balance(user, NOW.get()).exact();
	}

	BigDecimal poolGranted(LocalDate day) {
		return jdbc.query("SELECT granted_credits FROM guest_trial_pool_days WHERE pool_day = ?",
				(rs, i) -> rs.getBigDecimal(1), day).stream().findFirst().orElse(BigDecimal.ZERO);
	}

	/** Daily-grant lots of the given market day held by the guests this test made. */
	BigDecimal grantedLots(LocalDate day) {
		Timestamp expiry = Timestamp.from(day.plusDays(1).atStartOfDay(MARKET).toInstant());
		BigDecimal sum = BigDecimal.ZERO;
		for (UUID user : made) {
			sum = sum.add(jdbc.queryForObject("""
					SELECT COALESCE(sum(l.initial_units), 0) FROM ai_credit_lots l
					JOIN ai_credit_accounts a ON a.id = l.credit_account_id
					WHERE a.user_id = ? AND l.lot_source = 'GRANT' AND l.expires_at = ?""", BigDecimal.class,
					user, expiry));
		}
		return sum;
	}

	// ---------------------------------------------------------------- tiers

	@Test
	void theGrantFollowsTheTierAndAGuestFromBeforeTheTiersCountsAsVerified() {
		NOW.set(Instant.parse("2026-12-30T09:00:00Z"));
		UUID verified = guest("VERIFIED", false);
		UUID basic = guest("BASIC", false);
		UUID legacy = guest(null, false);

		assertThat(grant.ensureToday(verified)).isTrue();
		assertThat(grant.ensureToday(basic)).isTrue();
		assertThat(grant.ensureToday(legacy)).isTrue();
		assertThat(grant.ensureToday(basic)).as("once per market day").isFalse();
		assertThat(balance(verified)).isEqualByComparingTo("5");
		assertThat(balance(basic)).isEqualByComparingTo("2");
		assertThat(balance(legacy)).isEqualByComparingTo("5");
		assertThat(poolGranted(LocalDate.of(2026, 12, 30))).isEqualByComparingTo("12");

		// the owner's change applies to the next grant, not to lots already granted
		settings(4, 1, 10, 2000);
		UUID later = guest("BASIC", false);
		assertThat(grant.ensureToday(later)).isTrue();
		assertThat(balance(later)).isEqualByComparingTo("1");
		assertThat(balance(basic)).isEqualByComparingTo("2");

		// a tier with 0 credits gets nothing and charges nothing
		settings(5, 0, 10, 2000);
		UUID none = guest("BASIC", false);
		assertThat(grant.ensureToday(none)).isFalse();
		assertThat(balance(none)).isEqualByComparingTo("0");
		assertThat(poolGranted(LocalDate.of(2026, 12, 30))).isEqualByComparingTo("13");
	}

	@Test
	void aGuestOverThePerConnectionLimitGetsNothingOnItsFirstMarketDayAndTheBasicGrantFromTheNextDay() {
		NOW.set(Instant.parse("2026-12-30T20:30:00Z")); // 23:30 in Addis Ababa
		UUID limited = guest("BASIC", true);
		assertThat(grant.ensureToday(limited)).isFalse();
		assertThat(balance(limited)).isEqualByComparingTo("0");
		// the app's normal "out of credits" path: the metered request is refused with QUOTA_EXCEEDED
		assertThatThrownBy(() -> metering.reserve(limited, "TONE_ADJUST", 1, UUID.randomUUID().toString()))
				.isInstanceOf(QuotaExceededException.class);

		NOW.set(Instant.parse("2026-12-30T21:30:00Z")); // 00:30 the next market day
		assertThat(grant.ensureToday(limited)).isTrue();
		assertThat(balance(limited)).isEqualByComparingTo("2");
	}

	// ---------------------------------------------------------------- the daily pool

	@Test
	void anEmptyPoolStopsGuestGrantsForTheDayButNeverRegisteredUsersAndResetsTheNextMarketDay() {
		NOW.set(Instant.parse("2026-12-30T09:00:00Z"));
		settings(5, 2, 10, 8);
		UUID a = guest("VERIFIED", false);
		UUID b = guest("BASIC", false);
		UUID c = guest("BASIC", false);
		UUID d = guest("VERIFIED", false);
		assertThat(grant.ensureToday(a)).isTrue(); // 5
		assertThat(grant.ensureToday(b)).isTrue(); // 7
		assertThat(grant.ensureToday(d)).as("5 more would pass 8").isFalse();
		assertThat(grant.ensureToday(c)).as("1 left is less than 2").isFalse();
		assertThat(poolGranted(LocalDate.of(2026, 12, 30))).isEqualByComparingTo("7");
		assertThat(balance(c)).isEqualByComparingTo("0");
		assertThatThrownBy(() -> metering.reserve(c, "TONE_ADJUST", 1, UUID.randomUUID().toString()))
				.isInstanceOf(QuotaExceededException.class);

		// a registered user with credits is not affected by the guest pool
		UUID registered = jdbc.queryForObject(
				"INSERT INTO users (account_type, account_status) VALUES ('REGISTERED', 'ACTIVE') RETURNING id",
				UUID.class);
		wallet.grant(registered, new BigDecimal("3"), CreditSource.GRANT, UUID.randomUUID().toString(), null);
		assertThat(metering.reserve(registered, "TONE_ADJUST", 1, UUID.randomUUID().toString()).creditUnits())
				.isEqualTo(1);

		// the owner raises the pool: the rest of the day's guests are funded on their next request
		settings(5, 2, 10, 20);
		assertThat(grant.ensureToday(c)).isTrue();
		assertThat(balance(c)).isEqualByComparingTo("2");

		// the next market day starts a new pool
		settings(5, 2, 10, 8);
		NOW.set(Instant.parse("2026-12-31T09:00:00Z"));
		assertThat(grant.ensureToday(d)).isTrue();
		assertThat(poolGranted(LocalDate.of(2026, 12, 31))).isEqualByComparingTo("5");
		assertThat(poolGranted(LocalDate.of(2026, 12, 30))).isEqualByComparingTo("9");

		// a pool of 0 means guests get no free credits at all
		settings(5, 2, 10, 0);
		assertThat(grant.ensureToday(b)).isFalse();
	}

	@Test
	void concurrentGrantsNeverPassThePoolAndAConcurrentReplayIsChargedOnce() throws Exception {
		NOW.set(Instant.parse("2026-12-30T09:00:00Z"));
		LocalDate day = LocalDate.of(2026, 12, 30);
		settings(5, 2, 10, 20);
		List<UUID> guests = new ArrayList<>();
		for (int i = 0; i < 30; i++) {
			guests.add(guest("BASIC", false));
		}
		List<Boolean> outcomes = parallel(guests.size(), i -> grant.ensureToday(guests.get(i)));
		assertThat(outcomes.stream().filter(Boolean::booleanValue)).hasSize(10);
		assertThat(poolGranted(day)).isEqualByComparingTo("20");
		assertThat(grantedLots(day)).isEqualByComparingTo("20");

		// one guest, many first requests at once: one lot, one charge
		settings(5, 2, 10, 1000);
		UUID one = guest("BASIC", false);
		List<Boolean> same = parallel(8, i -> grant.ensureToday(one));
		assertThat(same.stream().filter(Boolean::booleanValue)).hasSize(1);
		assertThat(balance(one)).isEqualByComparingTo("2");
		assertThat(poolGranted(day)).isEqualByComparingTo("22");
		assertThat(grantedLots(day)).isEqualByComparingTo("22");
	}

	// ---------------------------------------------------------------- the job

	@Test
	void theJobPreFundsRecentlyActiveVerifiedGuestsOnlyAndChargesThePool() {
		NOW.set(Instant.parse("2026-12-30T09:00:00Z"));
		UUID verified = guest("VERIFIED", false);
		UUID basic = guest("BASIC", false);
		for (UUID u : List.of(verified, basic)) {
			jdbc.update("""
					INSERT INTO user_sessions (user_id, token_family_id, refresh_token_hash, created_at, expires_at)
					VALUES (?, ?, ?, ?, ?)""", u, UUID.randomUUID(),
					(UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""),
					Timestamp.from(NOW.get().minus(Duration.ofHours(1))),
					Timestamp.from(NOW.get().plus(Duration.ofDays(30))));
		}
		grant.grantDue();
		assertThat(balance(verified)).isEqualByComparingTo("5");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_credit_accounts WHERE user_id = ?", Integer.class,
				basic)).as("BASIC guests are funded when they use AI").isZero();
		assertThat(poolGranted(LocalDate.of(2026, 12, 30))).isEqualByComparingTo("5");
	}

	// ---------------------------------------------------------------- helpers

	interface Task {
		Boolean run(int i);
	}

	static List<Boolean> parallel(int n, Task task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(n);
		try {
			CountDownLatch start = new CountDownLatch(1);
			List<Future<Boolean>> futures = new ArrayList<>();
			for (int i = 0; i < n; i++) {
				int index = i;
				futures.add(pool.submit(() -> {
					start.await();
					return task.run(index);
				}));
			}
			start.countDown();
			List<Boolean> results = new ArrayList<>();
			for (Future<Boolean> f : futures) {
				results.add(f.get(60, TimeUnit.SECONDS));
			}
			return results;
		}
		finally {
			pool.shutdownNow();
		}
	}
}
