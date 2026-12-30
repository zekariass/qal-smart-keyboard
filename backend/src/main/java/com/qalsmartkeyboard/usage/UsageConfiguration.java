package com.qalsmartkeyboard.usage;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay;
import com.qalsmartkeyboard.administration.AdminAccess;
import com.qalsmartkeyboard.administration.AuditTrail;
import com.qalsmartkeyboard.entitlements.EntitlementResolver;

import io.micrometer.core.instrument.MeterRegistry;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(UsageProperties.class)
class UsageConfiguration {

	/** db-scheduler task name of the expiry sweeper. */
	static final String SWEEPER_TASK = "usage-reservation-sweeper";

	/** db-scheduler task name of the credit lot expiry job. */
	static final String CREDIT_EXPIRY_TASK = "usage-credit-expiry";

	/** db-scheduler task name of the daily free credit grant (V35). */
	static final String DAILY_GRANT_TASK = "usage-daily-credit-grant";

	/** Credit lots and ledger (B4.3): the {@link Credits} API and the metering engine's {@link CreditWallet}. */
	@Bean
	JdbcCredits credits(JdbcClient jdbc, PlatformTransactionManager transactionManager, UsageProperties properties,
			ObjectProvider<Clock> clock) {
		return new JdbcCredits(jdbc, new TransactionTemplate(transactionManager), clock.getIfAvailable(Clock::systemUTC),
				properties.creditExpiryBatchSize());
	}

	/**
	 * The free daily credit grant (V35): used lazily by metering and the read side (always on) and by the optional
	 * recurring pre-funding job below.
	 */
	@Bean
	DailyCreditGrant dailyCreditGrant(JdbcClient jdbc, Credits credits, GuestTrialSettings guestTrialSettings,
			PlatformTransactionManager transactionManager, UsageProperties properties, ObjectProvider<Clock> clock,
			ObjectProvider<MeterRegistry> meters) {
		return new DailyCreditGrant(jdbc, credits, guestTrialSettings, new GuestCreditPool(jdbc),
				new TransactionTemplate(transactionManager), properties, clock.getIfAvailable(Clock::systemUTC),
				meters.getIfAvailable());
	}

	/**
	 * The owner's guest trial numbers (V43, ADR 0008 amendment 2026-12-30); also the identity module's
	 * {@link com.qalsmartkeyboard.identity.GuestTrialLimits} port.
	 */
	@Bean
	GuestTrialSettings guestTrialSettings(JdbcClient jdbc) {
		return new GuestTrialSettings(jdbc);
	}

	/** {@code /admin/v1/guest-trial/settings}: the guest trial numbers in the admin console. */
	@Bean
	GuestTrialAdmin guestTrialAdmin(GuestTrialSettings settings, JdbcClient jdbc,
			PlatformTransactionManager transactionManager, AdminAccess admin, AuditTrail audit,
			UsageProperties properties, ObjectProvider<Clock> clock) {
		return new GuestTrialAdmin(settings, new GuestCreditPool(jdbc), new TransactionTemplate(transactionManager),
				admin, audit, properties, clock.getIfAvailable(Clock::systemUTC));
	}

	/** Read side: {@code /me/entitlements} and {@code /me/usage} (B4.5). */
	@Bean
	UsageReadService usageReadService(JdbcClient jdbc, EntitlementResolver entitlements, Credits credits,
			DailyCreditGrant dailyGrant, UsageProperties properties, ObjectProvider<Clock> clock) {
		return new UsageReadService(jdbc, entitlements, credits, dailyGrant, properties,
				clock.getIfAvailable(Clock::systemUTC));
	}

	/** {@code /me/credits} and {@code /me/credits/transactions} (T8.10). */
	@Bean
	CreditReadService creditReadService(JdbcClient jdbc, Credits credits, DailyCreditGrant dailyGrant,
			ObjectProvider<Clock> clock) {
		return new CreditReadService(jdbc, credits, dailyGrant, clock.getIfAvailable(Clock::systemUTC));
	}

	@Bean
	JdbcMetering metering(JdbcClient jdbc, PlatformTransactionManager transactionManager,
			EntitlementResolver entitlements, CreditWallet wallet, DailyCreditGrant dailyGrant,
			UsageProperties properties, ObjectProvider<Clock> clock, ObjectProvider<MeterRegistry> meters) {
		return new JdbcMetering(jdbc, new TransactionTemplate(transactionManager), entitlements, wallet, dailyGrant,
				properties, clock.getIfAvailable(Clock::systemUTC), meters.getIfAvailable());
	}

	/**
	 * Releases expired reservations (SD 15.3 step 6) on the platform's db-scheduler (B1.4): recurring tasks run on one
	 * instance at a time, and the sweep itself is idempotent ({@link JdbcMetering#releaseExpired()}).
	 */
	@Bean
	@ConditionalOnProperty(prefix = "qal.usage", name = "sweeper-enabled", havingValue = "true", matchIfMissing = true)
	RecurringTask<Void> usageReservationSweeper(JdbcMetering metering, UsageProperties properties) {
		return Tasks.recurring(SWEEPER_TASK, FixedDelay.of(properties.sweepInterval()))
				.execute((instance, context) -> metering.releaseExpired());
	}

	/**
	 * Expires credit lots past their end (SD 15.4 "a daily job expires lots") and writes EXPIRY ledger rows. Balances
	 * already ignore expired lots at the instant they end; the job only settles the books. Idempotent.
	 */
	@Bean
	@ConditionalOnProperty(prefix = "qal.usage", name = "credit-expiry-enabled", havingValue = "true",
			matchIfMissing = true)
	RecurringTask<Void> usageCreditExpiry(JdbcCredits credits, UsageProperties properties) {
		return Tasks.recurring(CREDIT_EXPIRY_TASK, FixedDelay.of(properties.creditExpiryInterval()))
				.execute((instance, context) -> credits.expireDue());
	}

	/**
	 * The free daily credit grant of the simplified model (V35): guests (and optionally registered users without a
	 * paid subscription) receive a small GRANT lot once per market day, expiring at day end. Idempotent per day, so
	 * the interval only controls how quickly after midnight (and after signup) the grant lands.
	 */
	@Bean
	@ConditionalOnProperty(prefix = "qal.usage", name = "daily-grant-enabled", havingValue = "true",
			matchIfMissing = true)
	RecurringTask<Void> usageDailyCreditGrant(DailyCreditGrant grant, UsageProperties properties) {
		return Tasks.recurring(DAILY_GRANT_TASK, FixedDelay.of(properties.dailyGrantInterval()))
				.execute((instance, context) -> grant.grantDue());
	}
}
