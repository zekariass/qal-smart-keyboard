package com.qalsmartkeyboard.platform.crypto.internal;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.qalsmartkeyboard.platform.crypto.kms.WrappedKey;

/** Persistence of {@code user_data_keys} rows. All writes require {@link #lockUser} in the same transaction. */
interface UserDataKeyStore {

	enum KeyStatus {
		ACTIVE, ROTATED, DESTROYED
	}

	/** One {@code user_data_keys} row; {@code wrapped} is {@code null} for a DESTROYED row. */
	record KeyRecord(int keyVersion, KeyStatus status, WrappedKey wrapped) {
	}

	/** A non-destroyed row as the KEK re-wrap job sees it: row id, owner, data key version and wrapped key. */
	record WrappedRow(UUID id, UUID userId, int keyVersion, WrappedKey wrapped) {
	}

	/** All rows of the user, ordered by key version. */
	List<KeyRecord> findAll(UUID userId);

	Optional<KeyRecord> find(UUID userId, int keyVersion);

	/** Serialises key creation, rotation and shredding per user until the transaction ends. */
	void lockUser(UUID userId);

	/**
	 * @throws org.springframework.dao.DuplicateKeyException if the version or a second ACTIVE key exists
	 * @throws org.springframework.dao.DataIntegrityViolationException if the user does not exist
	 */
	void insertActive(UUID userId, int keyVersion, WrappedKey wrapped);

	/** ACTIVE -> ROTATED; returns the number of rows changed. */
	int markActiveRotated(UUID userId);

	/** Every non-destroyed key -> DESTROYED, wrapped DEK erased; returns the number of rows changed. */
	int destroyAll(UUID userId);

	/**
	 * Records that a user without any key was shredded (a DESTROYED version-1 row), so no key can be created
	 * for it later. Does nothing if the user does not exist. Returns the number of rows inserted.
	 */
	int insertShredMarker(UUID userId);

	/**
	 * Up to {@code limit} non-destroyed rows whose {@code kms_key_version} is not {@code keyVersion} (an unknown,
	 * {@code NULL}, version counts as not), with a row id after {@code afterId}, ordered by row id (keyset paging).
	 */
	List<WrappedRow> findNotWrappedUnder(String keyVersion, UUID afterId, int limit);

	/**
	 * Replaces the wrapped key of row {@code rowId} only if the row is not destroyed and still holds {@code expected}
	 * (same KEK id and bytes): an optimistic check, so a concurrent change (a shred, another re-wrap) is never
	 * overwritten. Requires {@link #lockUser} of the row's user in the same transaction.
	 *
	 * @return whether the row changed
	 */
	boolean replaceWrapped(UUID rowId, WrappedKey expected, WrappedKey replacement);

	/** Non-destroyed rows per {@code kms_key_version}; the {@code null} key counts rows whose version is not known. */
	Map<String, Long> countByKeyVersion();
}
