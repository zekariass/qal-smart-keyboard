package com.qalsmartkeyboard.passwordmanager;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.KdfParameters;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultCreate;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultCryptoUpdate;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultDevice;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultDevicePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultDeviceRegister;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntry;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryBatch;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryBatchResult;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryChangePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryMutation;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryPut;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryResult;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultExport;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultMetadata;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ApiFieldError;

import tools.jackson.databind.json.JsonMapper;

/**
 * Zero-knowledge vault storage and synchronisation. The service validates envelope shapes and sync revisions only;
 * it never sees a master password, a key or plaintext credential data.
 */
@Component
class PasswordVaultService {

	private static final String METADATA_COLUMNS = """
			id, vault_status, kdf_algorithm, kdf_version, kdf_salt, kdf_parameters, wrapped_dek_nonce,
			wrapped_dek_ciphertext, recovery_wrapped_dek_nonce, recovery_wrapped_dek_ciphertext, crypto_version,
			revision, created_at, updated_at
			""";
	private static final String ENTRY_COLUMNS = """
			entry_id, nonce, ciphertext, crypto_version, revision, created_at, updated_at, deleted_at
			""";
	private static final String DEVICE_COLUMNS = """
			id, device_id, device_name, platform, status, last_sync_revision, last_sync_at, registered_at, revoked_at
			""";

	private final JdbcClient jdbc;
	private final TransactionTemplate transactions;
	private final PasswordManagerProperties properties;
	private final JsonMapper json;
	private final Clock clock;

	PasswordVaultService(JdbcClient jdbc, TransactionTemplate transactions, PasswordManagerProperties properties,
			JsonMapper json, ObjectProvider<Clock> clock) {
		this.jdbc = jdbc;
		this.transactions = transactions;
		this.properties = properties;
		this.json = json;
		this.clock = clock.getIfAvailable(Clock::systemUTC);
	}

	// -------------------------------------------------------------------------------------------- vault metadata

	PasswordVaultMetadata create(UUID userId, PasswordVaultCreate in) {
		CryptoMaterial crypto = validate(in.kdfAlgorithm(), in.kdfVersion(), in.kdfSalt(), in.kdfParameters(),
				in.wrappedDekNonce(), in.wrappedDekCiphertext(), in.recoveryWrappedDekNonce(),
				in.recoveryWrappedDekCiphertext(), in.cryptoVersion());
		if (in.vaultId() == null) {
			throw invalid("vaultId", "REQUIRED", "vaultId is required.");
		}
		return transactions.execute(status -> {
			if (activeVaultId(userId).isPresent()) {
				throw conflict(0, "The account already has a password vault.");
			}
			Instant now = now();
			jdbc.sql("""
					INSERT INTO password_vaults (id, user_id, kdf_algorithm, kdf_version, kdf_salt, kdf_parameters,
					    wrapped_dek_nonce, wrapped_dek_ciphertext, recovery_wrapped_dek_nonce,
					    recovery_wrapped_dek_ciphertext, crypto_version, revision, created_at, updated_at)
					VALUES (:id, :user, :ka, :kv, :salt, :params::jsonb, :wn, :wc, :rn, :rc, :cv, 0, :now, :now)
					""").param("id", in.vaultId()).param("user", userId).param("ka", crypto.algorithm())
					.param("kv", crypto.kdfVersion()).param("salt", crypto.salt()).param("params", crypto.parametersJson())
					.param("wn", crypto.wrappedNonce()).param("wc", crypto.wrappedCiphertext())
					.param("rn", crypto.recoveryNonce()).param("rc", crypto.recoveryCiphertext())
					.param("cv", crypto.cryptoVersion()).param("now", ts(now)).update();
			audit(userId, in.vaultId(), null, "VAULT_CREATED", Map.of());
			return metadata(userId);
		});
	}

	PasswordVaultMetadata metadata(UUID userId) {
		UUID vaultId = activeVaultId(userId).orElseThrow(PasswordVaultService::notFound);
		return jdbc.sql("SELECT " + METADATA_COLUMNS + " FROM password_vaults WHERE id = :vault")
				.param("vault", vaultId).query((rs, n) -> metadata(rs, n)).single();
	}

	PasswordVaultMetadata updateCrypto(UUID userId, PasswordVaultCryptoUpdate in) {
		CryptoMaterial crypto = validate(in.kdfAlgorithm(), in.kdfVersion(), in.kdfSalt(), in.kdfParameters(),
				in.wrappedDekNonce(), in.wrappedDekCiphertext(), in.recoveryWrappedDekNonce(),
				in.recoveryWrappedDekCiphertext(), in.cryptoVersion());
		return transactions.execute(status -> {
			VaultHead head = lockActiveVault(userId);
			if (in.expectedRevision() != null && in.expectedRevision() != head.revision()) {
				throw conflict(head.revision(), "The vault changed since it was read.");
			}
			Instant now = now();
			jdbc.sql("""
					UPDATE password_vaults SET kdf_algorithm = :ka, kdf_version = :kv, kdf_salt = :salt,
					       kdf_parameters = :params::jsonb, wrapped_dek_nonce = :wn, wrapped_dek_ciphertext = :wc,
					       recovery_wrapped_dek_nonce = :rn, recovery_wrapped_dek_ciphertext = :rc,
					       crypto_version = :cv, updated_at = :now
					WHERE id = :vault
					""").param("ka", crypto.algorithm()).param("kv", crypto.kdfVersion()).param("salt", crypto.salt())
					.param("params", crypto.parametersJson()).param("wn", crypto.wrappedNonce())
					.param("wc", crypto.wrappedCiphertext()).param("rn", crypto.recoveryNonce())
					.param("rc", crypto.recoveryCiphertext()).param("cv", crypto.cryptoVersion()).param("now", ts(now))
					.param("vault", head.vaultId()).update();
			audit(userId, head.vaultId(), null, "VAULT_CRYPTO_UPDATED", Map.of());
			return metadata(userId);
		});
	}

	void deleteVault(UUID userId) {
		transactions.executeWithoutResult(status -> {
			VaultHead head = lockActiveVault(userId);
			audit(userId, head.vaultId(), null, "VAULT_DELETED", Map.of("revision", head.revision()));
			jdbc.sql("DELETE FROM password_vaults WHERE id = :vault").param("vault", head.vaultId()).update();
		});
	}

	PasswordVaultExport export(UUID userId) {
		UUID vaultId = activeVaultId(userId).orElseThrow(PasswordVaultService::notFound);
		List<PasswordVaultEntry> entries = jdbc.sql("SELECT " + ENTRY_COLUMNS + " FROM password_vault_entries "
				+ "WHERE vault_id = :vault AND deleted_at IS NULL ORDER BY entry_id").param("vault", vaultId)
				.query(this::entry).list();
		audit(userId, vaultId, null, "VAULT_EXPORTED", Map.of("entryCount", entries.size()));
		return new PasswordVaultExport(metadata(userId), entries, now());
	}

	// -------------------------------------------------------------------------------------------- devices

	PasswordVaultDevice registerDevice(UUID userId, PasswordVaultDeviceRegister in) {
		validateDeviceRegistration(in);
		return transactions.execute(status -> {
			VaultHead head = lockActiveVault(userId);
			Instant now = now();
			PasswordVaultDevice existing = deviceByDeviceId(head.vaultId(), in.deviceId());
			if (existing != null) {
				// Revocation is final for that device id: registering again must not silently re-activate a revoked
				// (possibly stolen) device. A client that proves the master password enrols under a new device id.
				if (!"ACTIVE".equals(existing.status())) {
					throw new ApiException(ApiErrorCode.FORBIDDEN, HttpStatus.FORBIDDEN,
							"This device has been revoked for vault synchronisation.");
				}
				jdbc.sql("""
						UPDATE password_vault_devices SET device_name = :name, platform = :platform
						WHERE vault_id = :vault AND device_id = :device
						""").param("name", in.deviceName().trim()).param("platform", in.platform())
						.param("vault", head.vaultId()).param("device", in.deviceId()).update();
			}
			else {
				jdbc.sql("""
						INSERT INTO password_vault_devices (vault_id, user_id, device_id, device_name, platform, registered_at)
						VALUES (:vault, :user, :device, :name, :platform, :now)
						""").param("vault", head.vaultId()).param("user", userId).param("device", in.deviceId())
						.param("name", in.deviceName().trim()).param("platform", in.platform()).param("now", ts(now)).update();
			}
			audit(userId, head.vaultId(), in.deviceId(), "DEVICE_REGISTERED", Map.of());
			return deviceByDeviceId(head.vaultId(), in.deviceId());
		});
	}

	PasswordVaultDevicePage devices(UUID userId) {
		UUID vaultId = activeVaultId(userId).orElseThrow(PasswordVaultService::notFound);
		return new PasswordVaultDevicePage(jdbc.sql("SELECT " + DEVICE_COLUMNS + " FROM password_vault_devices "
				+ "WHERE vault_id = :vault ORDER BY registered_at, id").param("vault", vaultId).query(this::device).list());
	}

	PasswordVaultDevice revokeDevice(UUID userId, UUID deviceId) {
		return transactions.execute(status -> {
			VaultHead head = lockActiveVault(userId);
			PasswordVaultDevice existing = deviceByDeviceId(head.vaultId(), deviceId);
			if (existing == null) {
				throw notFound();
			}
			if ("ACTIVE".equals(existing.status())) {
				jdbc.sql("""
						UPDATE password_vault_devices SET status = 'REVOKED', revoked_at = :now
						WHERE vault_id = :vault AND device_id = :device
						""").param("now", ts(now())).param("vault", head.vaultId()).param("device", deviceId).update();
				audit(userId, head.vaultId(), deviceId, "DEVICE_REVOKED", Map.of());
			}
			return deviceByDeviceId(head.vaultId(), deviceId);
		});
	}

	// -------------------------------------------------------------------------------------------- entries

	PasswordVaultEntry getEntry(UUID userId, UUID deviceId, UUID entryId) {
		VaultHead head = activeVault(userId);
		requireActiveDevice(head, deviceId);
		PasswordVaultEntry entry = entryRow(head.vaultId(), entryId);
		if (entry == null || Boolean.TRUE.equals(entry.deleted())) {
			throw notFound();
		}
		return entry;
	}

	PasswordVaultEntry putEntry(UUID userId, UUID entryId, PasswordVaultEntryPut in) {
		PasswordVaultEntryMutation mutation = new PasswordVaultEntryMutation(entryId, in.baseRevision(), in.nonce(),
				in.ciphertext(), in.cryptoVersion(), false);
		PasswordVaultEntryBatchResult result = mutate(userId,
				new PasswordVaultEntryBatch(in.deviceId(), List.of(mutation)));
		return entryRow(activeVaultId(userId).orElseThrow(PasswordVaultService::notFound), entryId);
	}

	void deleteEntry(UUID userId, UUID deviceId, UUID entryId, long baseRevision) {
		mutate(userId, new PasswordVaultEntryBatch(deviceId,
				List.of(new PasswordVaultEntryMutation(entryId, baseRevision, null, null, 1, true))));
	}

	PasswordVaultEntryBatchResult mutate(UUID userId, PasswordVaultEntryBatch in) {
		if (in.deviceId() == null) {
			throw invalid("deviceId", "REQUIRED", "deviceId is required.");
		}
		if (in.mutations() == null || in.mutations().isEmpty()
				|| in.mutations().size() > properties.maxBatchMutations()) {
			throw invalid("mutations", "SIZE", "mutations must contain between 1 and the server maximum.");
		}
		return transactions.execute(status -> {
			VaultHead head = lockActiveVault(userId);
			requireActiveDevice(head, in.deviceId());
			List<PasswordVaultEntryResult> results = new ArrayList<>();
			long revision = head.revision();
			for (PasswordVaultEntryMutation mutation : in.mutations()) {
				MutationResult applied = applyMutation(head.vaultId(), mutation, revision);
				revision = applied.vaultRevision();
				results.add(applied.result());
			}
			long finalRevision = revision;
			jdbc.sql("""
					UPDATE password_vault_devices SET last_sync_revision = :revision, last_sync_at = :now
					WHERE vault_id = :vault AND device_id = :device
					""").param("revision", finalRevision).param("now", ts(now())).param("vault", head.vaultId())
					.param("device", in.deviceId()).update();
			audit(userId, head.vaultId(), in.deviceId(), "ENTRIES_MUTATED", Map.of("mutationCount", in.mutations().size()));
			return new PasswordVaultEntryBatchResult(finalRevision, List.copyOf(results));
		});
	}

	PasswordVaultEntryChangePage changes(UUID userId, UUID deviceId, long sinceRevision, Integer requestedLimit) {
		if (sinceRevision < 0) {
			throw invalid("sinceRevision", "MIN", "sinceRevision must be zero or greater.");
		}
		int limit = requestedLimit == null ? properties.syncPageSize()
				: Math.min(requestedLimit, properties.syncPageSize());
		if (limit < 1) {
			throw invalid("limit", "MIN", "limit must be positive.");
		}
		VaultHead head = activeVault(userId);
		requireActiveDevice(head, deviceId);
		List<PasswordVaultEntry> rows = jdbc.sql("SELECT " + ENTRY_COLUMNS + " FROM password_vault_entries "
				+ "WHERE vault_id = :vault AND revision > :since ORDER BY revision LIMIT " + (limit + 1))
				.param("vault", head.vaultId()).param("since", sinceRevision).query(this::entry).list();
		boolean hasMore = rows.size() > limit;
		if (hasMore) {
			rows = rows.subList(0, limit);
		}
		long seen = rows.stream().mapToLong(PasswordVaultEntry::revision).max().orElse(sinceRevision);
		jdbc.sql("""
				UPDATE password_vault_devices SET last_sync_revision = GREATEST(last_sync_revision, :seen), last_sync_at = :now
				WHERE vault_id = :vault AND device_id = :device
				""").param("seen", seen).param("now", ts(now())).param("vault", head.vaultId()).param("device", deviceId)
				.update();
		return new PasswordVaultEntryChangePage(List.copyOf(rows), head.revision(), hasMore);
	}

	private record MutationResult(PasswordVaultEntryResult result, long vaultRevision) {
	}

	private MutationResult applyMutation(UUID vaultId, PasswordVaultEntryMutation in, long currentRevision) {
		if (in.entryId() == null || in.baseRevision() == null || in.baseRevision() < 0) {
			throw invalid("entryId", "INVALID", "Every mutation needs an entryId and a non-negative baseRevision.");
		}
		boolean delete = Boolean.TRUE.equals(in.deleted());
		byte[] nonce = null;
		byte[] ciphertext = null;
		if (!delete) {
			nonce = base64(in.nonce(), "nonce", 12);
			ciphertext = base64Variable(in.ciphertext(), "ciphertext", 17, properties.maxEntryBytes());
			if (in.cryptoVersion() == null || in.cryptoVersion() != 1) {
				throw invalid("cryptoVersion", "UNSUPPORTED", "Only cryptoVersion 1 is supported.");
			}
		}
		EntryRow existing = rawEntry(vaultId, in.entryId());
		if (existing == null) {
			if (in.baseRevision() != 0) {
				throw conflict(0, "The entry changed since it was read.");
			}
			if (delete) {
				return new MutationResult(new PasswordVaultEntryResult(in.entryId(), 0L, "UNCHANGED"), currentRevision);
			}
			long revision = bumpVaultRevision(vaultId, currentRevision);
			Instant now = now();
			jdbc.sql("""
					INSERT INTO password_vault_entries (vault_id, entry_id, nonce, ciphertext, crypto_version, revision,
					       created_at, updated_at)
					VALUES (:vault, :entry, :nonce, :cipher, 1, :revision, :now, :now)
					""").param("vault", vaultId).param("entry", in.entryId()).param("nonce", nonce)
					.param("cipher", ciphertext).param("revision", revision).param("now", ts(now)).update();
			return new MutationResult(new PasswordVaultEntryResult(in.entryId(), revision, "APPLIED"), revision);
		}

		if (!delete && existing.deletedAt() == null && existing.cryptoVersion() == 1
				&& java.util.Arrays.equals(existing.nonce(), nonce) && java.util.Arrays.equals(existing.ciphertext(), ciphertext)) {
			return new MutationResult(new PasswordVaultEntryResult(in.entryId(), existing.revision(), "UNCHANGED"), currentRevision);
		}
		if (delete && existing.deletedAt() != null) {
			return new MutationResult(new PasswordVaultEntryResult(in.entryId(), existing.revision(), "UNCHANGED"), currentRevision);
		}
		if (in.baseRevision() != existing.revision()) {
			throw conflict(existing.revision(), "The entry changed since it was read.");
		}
		long revision = bumpVaultRevision(vaultId, currentRevision);
		Instant now = now();
		if (delete) {
			jdbc.sql("""
					UPDATE password_vault_entries SET nonce = NULL, ciphertext = NULL, revision = :revision,
					       updated_at = :now, deleted_at = :now
					WHERE vault_id = :vault AND entry_id = :entry
					""").param("revision", revision).param("now", ts(now)).param("vault", vaultId)
					.param("entry", in.entryId()).update();
		}
		else {
			jdbc.sql("""
					UPDATE password_vault_entries SET nonce = :nonce, ciphertext = :cipher, crypto_version = 1,
					       revision = :revision, updated_at = :now, deleted_at = NULL
					WHERE vault_id = :vault AND entry_id = :entry
					""").param("nonce", nonce).param("cipher", ciphertext).param("revision", revision).param("now", ts(now))
					.param("vault", vaultId).param("entry", in.entryId()).update();
		}
		return new MutationResult(new PasswordVaultEntryResult(in.entryId(), revision, "APPLIED"), revision);
	}

	private long bumpVaultRevision(UUID vaultId, long current) {
		long revision = current + 1;
		int changed = jdbc.sql("UPDATE password_vaults SET revision = :revision, updated_at = :now WHERE id = :vault")
				.param("revision", revision).param("now", ts(now())).param("vault", vaultId).update();
		if (changed != 1) {
			throw new IllegalStateException("vault revision update failed");
		}
		return revision;
	}

	// -------------------------------------------------------------------------------------------- rows and validation

	private java.util.Optional<UUID> activeVaultId(UUID userId) {
		return jdbc.sql("SELECT id FROM password_vaults WHERE user_id = :user AND vault_status = 'ACTIVE'")
				.param("user", userId).query(UUID.class).optional();
	}

	private VaultHead activeVault(UUID userId) {
		UUID id = activeVaultId(userId).orElseThrow(PasswordVaultService::notFound);
		return jdbc.sql("SELECT id, revision FROM password_vaults WHERE id = :vault").param("vault", id)
				.query((rs, n) -> new VaultHead(rs.getObject("id", UUID.class), rs.getLong("revision"))).single();
	}

	private VaultHead lockActiveVault(UUID userId) {
		UUID id = activeVaultId(userId).orElseThrow(PasswordVaultService::notFound);
		return jdbc.sql("SELECT id, revision FROM password_vaults WHERE id = :vault FOR UPDATE").param("vault", id)
				.query((rs, n) -> new VaultHead(rs.getObject("id", UUID.class), rs.getLong("revision"))).single();
	}

	private record VaultHead(UUID vaultId, long revision) {
	}

	private void requireActiveDevice(VaultHead head, UUID deviceId) {
		if (deviceId == null) {
			throw invalid("deviceId", "REQUIRED", "deviceId is required.");
		}
		String status = jdbc.sql("SELECT status FROM password_vault_devices WHERE vault_id = :vault AND device_id = :device")
				.param("vault", head.vaultId()).param("device", deviceId).query(String.class).optional()
				.orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN, HttpStatus.FORBIDDEN,
						"This device is not registered for vault synchronisation."));
		if (!"ACTIVE".equals(status)) {
			throw new ApiException(ApiErrorCode.FORBIDDEN, HttpStatus.FORBIDDEN,
					"This device has been revoked for vault synchronisation.");
		}
	}

	private PasswordVaultEntry entryRow(UUID vaultId, UUID entryId) {
		return jdbc.sql("SELECT " + ENTRY_COLUMNS + " FROM password_vault_entries WHERE vault_id = :vault AND entry_id = :entry")
				.param("vault", vaultId).param("entry", entryId).query(this::entry).optional().orElse(null);
	}

	private EntryRow rawEntry(UUID vaultId, UUID entryId) {
		return jdbc.sql("SELECT nonce, ciphertext, crypto_version, revision, deleted_at FROM password_vault_entries "
				+ "WHERE vault_id = :vault AND entry_id = :entry").param("vault", vaultId).param("entry", entryId)
				.query((rs, n) -> new EntryRow(rs.getBytes("nonce"), rs.getBytes("ciphertext"), rs.getInt("crypto_version"),
						rs.getLong("revision"), instant(rs, "deleted_at")))
				.optional().orElse(null);
	}

	private record EntryRow(byte[] nonce, byte[] ciphertext, int cryptoVersion, long revision, Instant deletedAt) {
	}

	private PasswordVaultDevice deviceByDeviceId(UUID vaultId, UUID deviceId) {
		return jdbc.sql("SELECT " + DEVICE_COLUMNS + " FROM password_vault_devices WHERE vault_id = :vault AND device_id = :device")
				.param("vault", vaultId).param("device", deviceId).query(this::device).optional().orElse(null);
	}

	private PasswordVaultMetadata metadata(ResultSet rs, int n) throws SQLException {
		KdfParameters params;
		try {
			params = json.readValue(rs.getString("kdf_parameters"), KdfParameters.class);
		}
		catch (Exception e) {
			throw new SQLException("invalid stored kdf parameters", e);
		}
		return new PasswordVaultMetadata(rs.getObject("id", UUID.class), rs.getString("vault_status"),
				rs.getString("kdf_algorithm"), rs.getInt("kdf_version"), b64(rs.getBytes("kdf_salt")), params,
				b64(rs.getBytes("wrapped_dek_nonce")), b64(rs.getBytes("wrapped_dek_ciphertext")),
				b64(rs.getBytes("recovery_wrapped_dek_nonce")), b64(rs.getBytes("recovery_wrapped_dek_ciphertext")),
				rs.getInt("crypto_version"), rs.getLong("revision"), instant(rs, "created_at"), instant(rs, "updated_at"));
	}

	private PasswordVaultEntry entry(ResultSet rs, int n) throws SQLException {
		Instant deleted = instant(rs, "deleted_at");
		return new PasswordVaultEntry(rs.getObject("entry_id", UUID.class), rs.getLong("revision"), b64(rs.getBytes("nonce")),
				b64(rs.getBytes("ciphertext")), rs.getInt("crypto_version"), deleted != null, instant(rs, "created_at"),
				instant(rs, "updated_at"), deleted);
	}

	private PasswordVaultDevice device(ResultSet rs, int n) throws SQLException {
		return new PasswordVaultDevice(rs.getObject("id", UUID.class), rs.getObject("device_id", UUID.class),
				rs.getString("device_name"), rs.getString("platform"), rs.getString("status"),
				rs.getLong("last_sync_revision"), instant(rs, "last_sync_at"), instant(rs, "registered_at"),
				instant(rs, "revoked_at"));
	}

	private record CryptoMaterial(String algorithm, int kdfVersion, byte[] salt, String parametersJson, byte[] wrappedNonce,
			byte[] wrappedCiphertext, byte[] recoveryNonce, byte[] recoveryCiphertext, int cryptoVersion) {
	}

	private CryptoMaterial validate(String algorithm, Integer kdfVersion, String salt, KdfParameters params,
			String wrappedNonce, String wrappedCiphertext, String recoveryNonce, String recoveryCiphertext,
			Integer cryptoVersion) {
		if (!"ARGON2ID".equals(algorithm) || kdfVersion == null || kdfVersion != 1 || cryptoVersion == null
				|| cryptoVersion != 1) {
			throw invalid("kdfAlgorithm", "UNSUPPORTED", "Only ARGON2ID KDF version 1 and cryptoVersion 1 are supported.");
		}
		if (params == null || params.memoryKiB() == null || params.memoryKiB() < 8192 || params.memoryKiB() > 1048576
				|| params.iterations() == null || params.iterations() < 1 || params.iterations() > 20
				|| params.parallelism() == null || params.parallelism() < 1 || params.parallelism() > 8) {
			throw invalid("kdfParameters", "INVALID", "Argon2id parameters are outside the supported bounds.");
		}
		try {
			return new CryptoMaterial(algorithm, kdfVersion, base64Variable(salt, "kdfSalt", 16, 64), json.writeValueAsString(params),
					base64(wrappedNonce, "wrappedDekNonce", 12), base64(wrappedCiphertext, "wrappedDekCiphertext", 48),
					base64(recoveryNonce, "recoveryWrappedDekNonce", 12),
					base64(recoveryCiphertext, "recoveryWrappedDekCiphertext", 48), cryptoVersion);
		}
		catch (Exception e) {
			if (e instanceof ApiException api) {
				throw api;
			}
			throw invalid("kdfParameters", "INVALID", "Argon2id parameters are invalid.");
		}
	}

	private static void validateDeviceRegistration(PasswordVaultDeviceRegister in) {
		if (in.deviceId() == null || in.deviceName() == null || in.deviceName().isBlank() || in.deviceName().length() > 120
				|| !"ANDROID".equals(in.platform())) {
			throw invalid("deviceName", "INVALID", "A device id, a 1-120 character device name and platform ANDROID are required.");
		}
	}

	private void audit(UUID userId, UUID vaultId, UUID deviceId, String type, Map<String, ?> metadata) {
		try {
			jdbc.sql("""
					INSERT INTO password_vault_audit_events (vault_id, user_id, device_id, event_type, metadata)
					VALUES (:vault, :user, :device, :type, :metadata::jsonb)
					""").param("vault", vaultId).param("user", userId).param("device", deviceId).param("type", type)
					.param("metadata", json.writeValueAsString(metadata)).update();
		}
		catch (Exception e) {
			throw new IllegalStateException("password vault audit write failed", e);
		}
	}

	private static byte[] base64(String value, String field, int exactLength) {
		byte[] decoded = base64Variable(value, field, exactLength, exactLength);
		return decoded;
	}

	private static byte[] base64Variable(String value, String field, int min, int max) {
		if (value == null) {
			throw invalid(field, "REQUIRED", field + " is required.");
		}
		try {
			byte[] decoded = Base64.getDecoder().decode(value.getBytes(StandardCharsets.US_ASCII));
			if (decoded.length < min || decoded.length > max || !Base64.getEncoder().encodeToString(decoded).equals(value)) {
				throw new IllegalArgumentException();
			}
			return decoded;
		}
		catch (IllegalArgumentException e) {
			throw invalid(field, "INVALID", field + " must be canonical base64 of the documented byte length.");
		}
	}

	private static String b64(byte[] bytes) {
		return bytes == null ? null : Base64.getEncoder().encodeToString(bytes);
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		Timestamp ts = rs.getTimestamp(column);
		return ts == null ? null : ts.toInstant();
	}

	private static Timestamp ts(Instant instant) {
		return Timestamp.from(instant);
	}

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	static ApiException invalid(String field, String code, String message) {
		return new ApiException(ApiErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, message,
				List.of(new ApiFieldError(field, code, message)), Map.of());
	}

	static ApiException conflict(long currentRevision, String detail) {
		return new ApiException(ApiErrorCode.REVISION_CONFLICT, HttpStatus.CONFLICT, detail, List.of(),
				Map.of("currentRevision", currentRevision));
	}

	static ApiException notFound() {
		return new ApiException(ApiErrorCode.NOT_FOUND, HttpStatus.NOT_FOUND, null);
	}
}
