package com.qalsmartkeyboard.passwordmanager;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.administration.AdminAccess;
import com.qalsmartkeyboard.administration.AuditTrail;
import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ApiFieldError;

/**
 * The free vault limit in the admin console ({@code getPasswordVaultSettings}, {@code replacePasswordVaultSettings}).
 * {@code billing:read} to read, {@code prices:edit} to change (FINANCE, SUPER_ADMIN): it decides what Premium sells. A
 * change is one transaction with optimistic concurrency on the row's revision and is audited with the limit before and
 * after. It applies to the next entry added; entries already saved are never touched.
 */
@RestController
class PasswordVaultSettingsAdmin {

	static final String PATH = "/admin/v1/password-manager/settings";
	static final String PERMISSION_READ = "billing:read";
	static final String PERMISSION_EDIT = "prices:edit";
	static final String ACTION = "PASSWORD_VAULT_SETTINGS_UPDATE";
	static final String ENTITY = "password_vault_settings";
	static final int MAX_FREE_ENTRY_LIMIT = 100_000;

	/** {@code PasswordVaultSettings} of the contract. */
	record SettingsDto(int freeEntryLimit, int revision, Instant updatedAt) {
	}

	/** {@code PasswordVaultSettingsUpdate} of the contract. */
	record SettingsUpdate(Integer expectedRevision, Integer freeEntryLimit) {
	}

	private final PasswordVaultAllowance allowance;
	private final TransactionTemplate transactions;
	private final AdminAccess admin;
	private final AuditTrail audit;
	private final Clock clock;

	PasswordVaultSettingsAdmin(PasswordVaultAllowance allowance, TransactionTemplate transactions, AdminAccess admin,
			AuditTrail audit, ObjectProvider<Clock> clock) {
		this.allowance = allowance;
		this.transactions = transactions;
		this.admin = admin;
		this.audit = audit;
		this.clock = clock.getIfAvailable(Clock::systemUTC);
	}

	@GetMapping(PATH)
	ResponseEntity<SettingsDto> get(@AuthenticationPrincipal AuthenticatedUser user) {
		admin.require(user, PERMISSION_READ, "PASSWORD_VAULT_SETTINGS_READ", ENTITY, "global");
		return ok(allowance.settings());
	}

	@PutMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<SettingsDto> replace(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody SettingsUpdate body) {
		AdminAccess.Actor actor = admin.require(user, PERMISSION_EDIT, ACTION, ENTITY, "global");
		if (body.expectedRevision() == null || body.expectedRevision() < 0) {
			throw invalid("expectedRevision", "REQUIRED", "The revision last read.");
		}
		if (body.freeEntryLimit() == null || body.freeEntryLimit() < 0 || body.freeEntryLimit() > MAX_FREE_ENTRY_LIMIT) {
			throw invalid("freeEntryLimit", "OUT_OF_RANGE", "A whole number from 0 to " + MAX_FREE_ENTRY_LIMIT + ".");
		}
		return ok(transactions.execute(status -> {
			PasswordVaultAllowance.Settings before = allowance.lockForUpdate();
			if (before.revision() != body.expectedRevision()) {
				throw new ApiException(ApiErrorCode.REVISION_CONFLICT, HttpStatus.CONFLICT,
						"The password vault settings changed since they were read.", List.of(),
						Map.of("currentRevision", before.revision()));
			}
			PasswordVaultAllowance.Settings after = allowance.update(body.freeEntryLimit(), actor.userId(), clock.instant());
			audit.record(new AuditTrail.Entry(actor.userId(), null, ACTION, ENTITY, "global", AuditTrail.Outcome.SUCCESS,
					Map.of("previousRevision", before.revision(), "before", Map.of("freeEntryLimit", before.freeEntryLimit()),
							"after", Map.of("freeEntryLimit", after.freeEntryLimit()))));
			return after;
		}));
	}

	private static ResponseEntity<SettingsDto> ok(PasswordVaultAllowance.Settings s) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(new SettingsDto(s.freeEntryLimit(), s.revision(), s.updatedAt()));
	}

	private static ApiException invalid(String field, String code, String message) {
		return new ApiException(ApiErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, null,
				List.of(new ApiFieldError(field, code, message)), Map.of());
	}
}
