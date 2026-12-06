package com.qalsmartkeyboard.passwordmanager;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.identity.ExportRows;
import com.qalsmartkeyboard.identity.ExportWriter;
import com.qalsmartkeyboard.identity.UserDeletionParticipant;
import com.qalsmartkeyboard.identity.UserExportParticipant;

/**
 * Privacy lifecycle of the password manager. Account deletion removes every vault row at once, soft-deleted ones included
 * (devices and entries cascade), and their security-audit rows. Export includes the vault metadata and entries exactly as
 * stored, so also those of a deleted vault that still awaits its purge: client-side ciphertext as base64, never plaintext
 * (the server cannot decrypt it) and never master-password or key material.
 */
@Component
class PasswordManagerLifecycle implements UserDeletionParticipant, UserExportParticipant {

	private static final Logger log = LoggerFactory.getLogger(PasswordManagerLifecycle.class);

	private final JdbcClient jdbc;

	PasswordManagerLifecycle(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public int deletionOrder() {
		return UserDeletionParticipant.PASSWORD_MANAGER;
	}

	@Override
	public int purgeUser(UUID userId, Instant now) {
		int audit = jdbc.sql("DELETE FROM password_vault_audit_events WHERE user_id = :u").param("u", userId).update();
		int vaults = jdbc.sql("DELETE FROM password_vaults WHERE user_id = :u").param("u", userId).update();
		log.info("Account deletion {}: {} password vaults and {} vault audit events deleted", userId, vaults, audit);
		return vaults + audit;
	}

	@Override
	public int exportOrder() {
		return UserExportParticipant.PASSWORD_MANAGER;
	}

	@Override
	public void exportUser(UUID userId, ExportWriter out) {
		out.section("passwordVault", "Password vault sync metadata",
				"Zero-knowledge vault metadata. Binary fields are standard base64; they are KDF salts/parameters and wrapped keys, not plaintext keys. A DELETED vault is kept for a limited time before it is purged.",
				ExportRows.query(jdbc, """
						SELECT id AS vault_id, vault_status, kdf_algorithm, kdf_version, kdf_salt, kdf_parameters,
						       wrapped_dek_nonce, wrapped_dek_ciphertext, recovery_wrapped_dek_nonce,
						       recovery_wrapped_dek_ciphertext, crypto_version, revision, crypto_revision, created_at, updated_at,
						       deleted_at
						FROM password_vaults WHERE user_id = :u ORDER BY created_at
						""", Map.of("u", userId), row -> encode(row,
						List.of("kdfSalt", "wrappedDekNonce", "wrappedDekCiphertext", "recoveryWrappedDekNonce",
								"recoveryWrappedDekCiphertext"))));
		out.section("passwordVaultEntries", "Encrypted password vault entries",
				"Encrypted entries exactly as synchronised. nonce/ciphertext are standard base64 client ciphertext; the server cannot decrypt them. Tombstones are included.",
				ExportRows.query(jdbc, """
						SELECT e.vault_id, e.entry_id, e.nonce, e.ciphertext, e.crypto_version, e.revision,
						       e.created_at, e.updated_at, e.deleted_at
						FROM password_vault_entries e JOIN password_vaults v ON v.id = e.vault_id
						WHERE v.user_id = :u ORDER BY e.vault_id, e.entry_id
						""", Map.of("u", userId), row -> encode(row, List.of("nonce", "ciphertext"))));
		out.section("passwordVaultDevices", "Password vault devices",
				"Installations registered for encrypted vault synchronisation.",
				ExportRows.query(jdbc, """
						SELECT d.vault_id, d.device_id, d.device_name, d.platform, d.status, d.last_sync_revision,
						       d.last_sync_at, d.registered_at, d.revoked_at
						FROM password_vault_devices d WHERE d.user_id = :u ORDER BY d.registered_at
						""", Map.of("u", userId)));
	}

	private static Map<String, Object> encode(Map<String, Object> row, List<String> fields) {
		for (String field : fields) {
			Object value = row.get(field);
			if (value instanceof byte[] bytes) {
				row.put(field, Base64.getEncoder().encodeToString(bytes));
			}
		}
		return row;
	}
}
