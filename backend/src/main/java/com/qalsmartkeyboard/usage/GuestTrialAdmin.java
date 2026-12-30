package com.qalsmartkeyboard.usage;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.administration.AdminAccess;
import com.qalsmartkeyboard.administration.AuditTrail;
import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ApiFieldError;

/**
 * The guest trial numbers in the admin console ({@code getGuestTrialSettings}, {@code replaceGuestTrialSettings}; ADR
 * 0008 amendment 2026-12-30). {@code billing:read} to read, {@code prices:edit} to change (FINANCE, SUPER_ADMIN): free
 * credits cost money like prices do. A change is one transaction with optimistic concurrency on the row's revision and
 * is audited ({@code GUEST_TRIAL_SETTINGS_UPDATE}, the numbers before and after). It applies from the next grant: lots
 * already granted today keep their amount.
 */
class GuestTrialAdmin {

	static final String PERMISSION_READ = "billing:read";
	static final String PERMISSION_EDIT = "prices:edit";
	static final String ACTION = "GUEST_TRIAL_SETTINGS_UPDATE";
	static final String ENTITY = "guest_trial_settings";

	static final BigDecimal MAX_DAILY_CREDITS = new BigDecimal("1000");
	static final BigDecimal MAX_POOL_CREDITS = new BigDecimal("10000000");
	static final int MAX_PER_CONNECTION = 100_000;

	/** {@code GuestTrialSettings} of the contract. */
	record SettingsDto(BigDecimal verifiedDailyCredits, BigDecimal basicDailyCredits, int basicGuestsPerConnectionPerDay,
			BigDecimal dailyPoolCredits, int revision, Instant updatedAt, LocalDate poolDay,
			BigDecimal poolGrantedCredits, String marketTimeZone) {
	}

	/** {@code GuestTrialSettingsUpdate} of the contract. */
	record SettingsUpdate(Integer expectedRevision, BigDecimal verifiedDailyCredits, BigDecimal basicDailyCredits,
			Integer basicGuestsPerConnectionPerDay, BigDecimal dailyPoolCredits) {
	}

	private final GuestTrialSettings settings;
	private final GuestCreditPool pool;
	private final TransactionTemplate transactions;
	private final AdminAccess admin;
	private final AuditTrail audit;
	private final UsageProperties properties;
	private final Clock clock;

	GuestTrialAdmin(GuestTrialSettings settings, GuestCreditPool pool, TransactionTemplate transactions,
			AdminAccess admin, AuditTrail audit, UsageProperties properties, Clock clock) {
		this.settings = settings;
		this.pool = pool;
		this.transactions = transactions;
		this.admin = admin;
		this.audit = audit;
		this.properties = properties;
		this.clock = clock;
	}

	SettingsDto get(AuthenticatedUser user) {
		admin.require(user, PERMISSION_READ, "GUEST_TRIAL_SETTINGS_READ", ENTITY, "global");
		return dto(settings.current());
	}

	SettingsDto replace(AuthenticatedUser user, SettingsUpdate body) {
		AdminAccess.Actor actor = admin.require(user, PERMISSION_EDIT, ACTION, ENTITY, "global");
		validate(body);
		return transactions.execute(status -> {
			GuestTrialSettings.Values before = settings.lockForUpdate();
			if (before.revision() != body.expectedRevision()) {
				throw new ApiException(ApiErrorCode.REVISION_CONFLICT, HttpStatus.CONFLICT,
						"The guest trial settings changed since they were read.", List.of(),
						Map.of("currentRevision", before.revision()));
			}
			GuestTrialSettings.Values after = settings.update(body.verifiedDailyCredits(), body.basicDailyCredits(),
					body.basicGuestsPerConnectionPerDay(), body.dailyPoolCredits(), actor.userId(), clock.instant());
			Map<String, Object> meta = new LinkedHashMap<>();
			meta.put("previousRevision", before.revision());
			meta.put("before", numbers(before));
			meta.put("after", numbers(after));
			audit.record(new AuditTrail.Entry(actor.userId(), null, ACTION, ENTITY, "global",
					AuditTrail.Outcome.SUCCESS, meta));
			return dto(after);
		});
	}

	private SettingsDto dto(GuestTrialSettings.Values v) {
		LocalDate today = LocalDate.ofInstant(clock.instant(), properties.zone());
		return new SettingsDto(v.verifiedDailyCredits().stripTrailingZeros(), v.basicDailyCredits().stripTrailingZeros(),
				v.basicGuestsPerConnection(), v.dailyPoolCredits().stripTrailingZeros(), v.revision(), v.updatedAt(),
				today, pool.granted(today).stripTrailingZeros(), properties.zone().getId());
	}

	private static Map<String, Object> numbers(GuestTrialSettings.Values v) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("verifiedDailyCredits", v.verifiedDailyCredits().stripTrailingZeros().toPlainString());
		m.put("basicDailyCredits", v.basicDailyCredits().stripTrailingZeros().toPlainString());
		m.put("basicGuestsPerConnectionPerDay", v.basicGuestsPerConnection());
		m.put("dailyPoolCredits", v.dailyPoolCredits().stripTrailingZeros().toPlainString());
		return m;
	}

	private static void validate(SettingsUpdate body) {
		if (body.expectedRevision() == null || body.expectedRevision() < 0) {
			throw invalid("expectedRevision", "REQUIRED", "The revision last read.");
		}
		credits("verifiedDailyCredits", body.verifiedDailyCredits(), MAX_DAILY_CREDITS);
		credits("basicDailyCredits", body.basicDailyCredits(), MAX_DAILY_CREDITS);
		credits("dailyPoolCredits", body.dailyPoolCredits(), MAX_POOL_CREDITS);
		Integer perConnection = body.basicGuestsPerConnectionPerDay();
		if (perConnection == null || perConnection < 1 || perConnection > MAX_PER_CONNECTION) {
			throw invalid("basicGuestsPerConnectionPerDay", "OUT_OF_RANGE", "A whole number from 1 to "
					+ MAX_PER_CONNECTION + ".");
		}
	}

	private static void credits(String field, BigDecimal value, BigDecimal max) {
		if (value == null || value.signum() < 0 || value.compareTo(max) > 0) {
			throw invalid(field, "OUT_OF_RANGE", "From 0 to " + max.toPlainString() + " credits.");
		}
		if (value.stripTrailingZeros().scale() > 6) {
			throw invalid(field, "TOO_PRECISE", "At most 6 decimal places.");
		}
	}

	private static ApiException invalid(String field, String code, String message) {
		return new ApiException(ApiErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, null,
				List.of(new ApiFieldError(field, code, message)), Map.of());
	}
}
