package com.qalsmartkeyboard.passwordmanager;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;

/**
 * {@code qal.password-manager.*}: encrypted-vault sync and catalogue limits.
 *
 * @param enabled product switch; false answers 503 {@code PASSWORD_MANAGER_DISABLED} on the user password-manager APIs
 *            (stored rows are unaffected; never 404, which a client would read as "there is no vault")
 * @param maxEntryBytes largest ciphertext of one vault entry (default and maximum 64 KiB, the contract's bound)
 * @param maxBatchMutations mutations in one atomic batch (default 100)
 * @param syncPageSize maximum changes returned for one incremental-sync request (default 200, hard maximum 500)
 * @param vaultRateLimit vault API requests per user and window (default 600/hour)
 * @param catalogueRateLimit public catalogue requests per client address and minute (default 240)
 */
@ConfigurationProperties("qal.password-manager")
record PasswordManagerProperties(@DefaultValue("true") boolean enabled,
        @DefaultValue("65536") int maxEntryBytes, @DefaultValue("100") int maxBatchMutations,
        @DefaultValue("200") int syncPageSize, @DefaultValue("600") int vaultRateLimit,
        @DefaultValue("1h") Duration vaultRateLimitPeriod, @DefaultValue("240") int catalogueRateLimit) {

	PasswordManagerProperties {
		if (maxEntryBytes < 128 || maxEntryBytes > 65536) {
			throw new IllegalArgumentException("qal.password-manager.max-entry-bytes must be between 128 and 65536");
		}
		if (maxBatchMutations < 1 || maxBatchMutations > 500) {
			throw new IllegalArgumentException("qal.password-manager.max-batch-mutations must be between 1 and 500");
		}
		if (syncPageSize < 1 || syncPageSize > 500) {
			throw new IllegalArgumentException("qal.password-manager.sync-page-size must be between 1 and 500");
		}
		if (vaultRateLimit < 1 || catalogueRateLimit < 1) {
			throw new IllegalArgumentException("password-manager rate limits must be positive");
		}
		if (vaultRateLimitPeriod.compareTo(Duration.ofSeconds(1)) < 0) {
			throw new IllegalArgumentException("qal.password-manager.vault-rate-limit-period must be at least one second");
		}
	}

	/** The product switch of the user-facing APIs. */
	void requireEnabled() {
		if (!enabled) {
			throw new ApiException(ApiErrorCode.PASSWORD_MANAGER_DISABLED);
		}
	}
}
