package com.qalsmartkeyboard.passwordmanager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.platform.retention.RetentionAction;
import com.qalsmartkeyboard.platform.retention.RetentionParticipant;
import com.qalsmartkeyboard.platform.retention.RetentionRule;
import com.qalsmartkeyboard.platform.retention.RetentionSupport;

/**
 * Retention (ADR 0020) of the password manager: a vault its owner deleted is purged 30 days later, with its encrypted
 * entries and device rows (cascade). Only DELETED rows are ever touched. The security-audit rows stay until account
 * deletion ({@link PasswordManagerLifecycle}).
 */
@Component
class PasswordVaultRetention implements RetentionParticipant {

	static final String DELETED_VAULTS = "deleted-password-vaults";

	private final JdbcClient jdbc;

	PasswordVaultRetention(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public int order() {
		return 700;
	}

	@Override
	public List<RetentionRule> rules() {
		return List.of(new RetentionRule(DELETED_VAULTS, "passwordmanager", RetentionAction.DELETE, Duration.ofDays(30),
				"Zekey Password Manager: soft delete (V39)",
				"password_vaults with status DELETED, their entries and devices, counted from deleted_at"));
	}

	@Override
	public int purge(RetentionRule rule, Instant now, Instant cutoff, int limit) {
		if (!DELETED_VAULTS.equals(rule.code())) {
			throw new IllegalArgumentException("Not an executable password-manager rule: " + rule.code());
		}
		return RetentionSupport.deleteBatch(jdbc, "password_vaults", "id",
				"vault_status = 'DELETED' AND deleted_at < :cutoff", now, cutoff, limit);
	}
}
