package com.qalsmartkeyboard.platform.crypto.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

import com.qalsmartkeyboard.platform.crypto.kms.WrappedKey;

/** {@code user_data_keys} through {@link JdbcClient}; joins the caller's Spring transaction. */
final class JdbcUserDataKeyStore implements UserDataKeyStore {

	/** kms_key_id of a shred marker row (NOT NULL column; the row never had a wrapped key). */
	static final String SHRED_MARKER_KMS_KEY_ID = "none:shredded";

	private static final String COLUMNS = "key_version, key_status, kms_key_id, kms_key_version, wrapped_dek";

	private final JdbcClient jdbc;

	JdbcUserDataKeyStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<KeyRecord> findAll(UUID userId) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM user_data_keys WHERE user_id = :userId ORDER BY key_version")
				.param("userId", userId)
				.query(JdbcUserDataKeyStore::map)
				.list();
	}

	@Override
	public Optional<KeyRecord> find(UUID userId, int keyVersion) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM user_data_keys WHERE user_id = :userId AND key_version = :v")
				.param("userId", userId)
				.param("v", keyVersion)
				.query(JdbcUserDataKeyStore::map)
				.optional();
	}

	@Override
	public void lockUser(UUID userId) {
		// Transaction-scoped advisory lock; avoids locking identity's users row (no cross-module table writes).
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:k, 0))")
				.param("k", "qal.user_data_keys:" + userId)
				.query((rs, n) -> 1)
				.list();
	}

	@Override
	public void insertActive(UUID userId, int keyVersion, WrappedKey wrapped) {
		jdbc.sql("""
				INSERT INTO user_data_keys (user_id, key_version, wrapped_dek, kms_key_id, kms_key_version, key_status)
				VALUES (:userId, :v, :wrapped, :kmsKeyId, :kmsKeyVersion, 'ACTIVE')""")
				.param("userId", userId)
				.param("v", keyVersion)
				.param("wrapped", wrapped.ciphertext())
				.param("kmsKeyId", wrapped.kmsKeyId())
				.param("kmsKeyVersion", wrapped.keyVersion())
				.update();
	}

	@Override
	public int markActiveRotated(UUID userId) {
		return jdbc.sql("""
				UPDATE user_data_keys SET key_status = 'ROTATED', rotated_at = now()
				WHERE user_id = :userId AND key_status = 'ACTIVE'""")
				.param("userId", userId)
				.update();
	}

	@Override
	public int destroyAll(UUID userId) {
		return jdbc.sql("""
				UPDATE user_data_keys SET key_status = 'DESTROYED', wrapped_dek = NULL, destroyed_at = now()
				WHERE user_id = :userId AND key_status <> 'DESTROYED'""")
				.param("userId", userId)
				.update();
	}

	@Override
	public int insertShredMarker(UUID userId) {
		// The EXISTS check only mirrors the FK (user_data_keys.user_id -> users.id) so that shredding an
		// already-deleted user is a no-op instead of an FK error that would abort the caller's transaction.
		return jdbc.sql("""
				INSERT INTO user_data_keys (user_id, key_version, wrapped_dek, kms_key_id, key_status, destroyed_at)
				SELECT :userId, 1, NULL, :marker, 'DESTROYED', now()
				WHERE EXISTS (SELECT 1 FROM users WHERE id = :userId)""")
				.param("userId", userId)
				.param("marker", SHRED_MARKER_KMS_KEY_ID)
				.update();
	}

	@Override
	public List<WrappedRow> findNotWrappedUnder(String keyVersion, UUID afterId, int limit) {
		return jdbc.sql("""
				SELECT id, user_id, key_version, kms_key_id, kms_key_version, wrapped_dek FROM user_data_keys
				WHERE key_status <> 'DESTROYED' AND kms_key_version IS DISTINCT FROM :version AND id > :after
				ORDER BY id LIMIT :limit""")
				.param("version", keyVersion)
				.param("after", afterId)
				.param("limit", limit)
				.query((rs, n) -> new WrappedRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
						rs.getInt("key_version"), new WrappedKey(rs.getString("kms_key_id"), rs.getBytes("wrapped_dek"),
								rs.getString("kms_key_version"))))
				.list();
	}

	@Override
	public boolean replaceWrapped(UUID rowId, WrappedKey expected, WrappedKey replacement) {
		return jdbc.sql("""
				UPDATE user_data_keys SET wrapped_dek = :wrapped, kms_key_id = :kmsKeyId, kms_key_version = :kmsKeyVersion,
				    updated_at = now()
				WHERE id = :id AND key_status <> 'DESTROYED' AND wrapped_dek = :expectedWrapped
				  AND kms_key_id = :expectedKmsKeyId""")
				.param("wrapped", replacement.ciphertext())
				.param("kmsKeyId", replacement.kmsKeyId())
				.param("kmsKeyVersion", replacement.keyVersion())
				.param("id", rowId)
				.param("expectedWrapped", expected.ciphertext())
				.param("expectedKmsKeyId", expected.kmsKeyId())
				.update() == 1;
	}

	@Override
	public Map<String, Long> countByKeyVersion() {
		Map<String, Long> counts = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT kms_key_version, count(*) AS n FROM user_data_keys WHERE key_status <> 'DESTROYED'
				GROUP BY kms_key_version ORDER BY kms_key_version NULLS FIRST""")
				.query((rs, n) -> counts.put(rs.getString("kms_key_version"), rs.getLong("n")))
				.list();
		return counts;
	}

	private static KeyRecord map(ResultSet rs, int rowNum) throws SQLException {
		KeyStatus status = KeyStatus.valueOf(rs.getString("key_status"));
		byte[] wrapped = rs.getBytes("wrapped_dek");
		return new KeyRecord(rs.getInt("key_version"), status, wrapped == null ? null
				: new WrappedKey(rs.getString("kms_key_id"), wrapped, rs.getString("kms_key_version")));
	}
}
