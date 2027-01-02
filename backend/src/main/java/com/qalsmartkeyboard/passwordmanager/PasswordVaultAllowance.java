package com.qalsmartkeyboard.passwordmanager;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.entitlements.EntitlementResolver;

/**
 * How many vault entries an account may hold ({@code password_vault_settings}, V46): no limit with
 * {@code PASSWORD_VAULT_UNLIMITED} (Premium), else the owner's free limit. Read on every use, so a change in the admin
 * console ({@link PasswordVaultSettingsAdmin}) applies at once.
 */
@Component
class PasswordVaultAllowance {

	static final String UNLIMITED_FEATURE = "PASSWORD_VAULT_UNLIMITED";

	/** The V46 default, used only if the row is missing (it never is after the migration). */
	static final int DEFAULT_FREE_ENTRY_LIMIT = 3;

	/** One snapshot of the row. */
	record Settings(int freeEntryLimit, int revision, Instant updatedAt) {
	}

	private final JdbcClient jdbc;
	private final EntitlementResolver entitlements;

	PasswordVaultAllowance(JdbcClient jdbc, EntitlementResolver entitlements) {
		this.jdbc = jdbc;
		this.entitlements = entitlements;
	}

	/** The most entries the account may hold, or null for no limit. */
	Integer entryLimit(UUID userId) {
		return entitlements.resolve(userId).isAllowed(UNLIMITED_FEATURE) ? null : settings().freeEntryLimit();
	}

	Settings settings() {
		return read(false);
	}

	/** The row, locked for update (the caller's transaction). */
	Settings lockForUpdate() {
		return read(true);
	}

	private Settings read(boolean lock) {
		return jdbc.sql("SELECT free_entry_limit, revision, updated_at FROM password_vault_settings WHERE id = 1"
				+ (lock ? " FOR UPDATE" : ""))
				.query((rs, i) -> new Settings(rs.getInt(1), rs.getInt(2), rs.getTimestamp(3).toInstant())).optional()
				.orElse(new Settings(DEFAULT_FREE_ENTRY_LIMIT, 1, null));
	}

	/** Replaces the limit and bumps the revision; returns the new snapshot. */
	Settings update(int freeEntryLimit, UUID by, Instant now) {
		jdbc.sql("""
				INSERT INTO password_vault_settings AS s (id, free_entry_limit, revision, updated_by_user_id, updated_at)
				VALUES (1, :limit, 2, :by, :now)
				ON CONFLICT (id) DO UPDATE SET free_entry_limit = EXCLUDED.free_entry_limit, revision = s.revision + 1,
				    updated_by_user_id = EXCLUDED.updated_by_user_id, updated_at = EXCLUDED.updated_at
				""").param("limit", freeEntryLimit).param("by", by).param("now", Timestamp.from(now)).update();
		return settings();
	}
}
