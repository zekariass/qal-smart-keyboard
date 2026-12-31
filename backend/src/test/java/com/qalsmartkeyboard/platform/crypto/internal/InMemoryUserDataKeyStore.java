package com.qalsmartkeyboard.platform.crypto.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import com.qalsmartkeyboard.platform.crypto.kms.WrappedKey;

/** Unit-test store mirroring the V1 guards: FK to users, unique version, one ACTIVE per user. */
final class InMemoryUserDataKeyStore implements UserDataKeyStore {

	private final Set<UUID> users = new HashSet<>();
	private final Map<UUID, TreeMap<Integer, KeyRecord>> keys = new HashMap<>();
	/** Row id per (user, version), like user_data_keys.id. */
	private final Map<String, UUID> rowIds = new HashMap<>();
	/** PostgreSQL's uuid order (unsigned bytes); {@link UUID#compareTo} compares signed longs. */
	static final Comparator<UUID> UUID_ORDER = (a, b) -> {
		int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
		return high != 0 ? high : Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
	};
	/** Successful {@link #replaceWrapped} calls. */
	final AtomicInteger replacements = new AtomicInteger();

	private synchronized UUID rowId(UUID userId, int keyVersion) {
		return rowIds.computeIfAbsent(userId + ":" + keyVersion, k -> UUID.randomUUID());
	}

	synchronized UUID newUser() {
		UUID id = UUID.randomUUID();
		users.add(id);
		return id;
	}

	/** Direct row edit, like an attacker or operator with database write access. */
	synchronized void replace(UUID userId, KeyRecord record) {
		keys.get(userId).put(record.keyVersion(), record);
	}

	@Override
	public synchronized List<KeyRecord> findAll(UUID userId) {
		return new ArrayList<>(keys.getOrDefault(userId, new TreeMap<>()).values());
	}

	@Override
	public synchronized Optional<KeyRecord> find(UUID userId, int keyVersion) {
		return Optional.ofNullable(keys.getOrDefault(userId, new TreeMap<>()).get(keyVersion));
	}

	@Override
	public void lockUser(UUID userId) {
		// single-threaded unit tests; the PostgreSQL advisory lock is covered by EnvelopeEncryptionIT
	}

	@Override
	public synchronized void insertActive(UUID userId, int keyVersion, WrappedKey wrapped) {
		if (!users.contains(userId)) {
			throw new DataIntegrityViolationException("fk_user");
		}
		TreeMap<Integer, KeyRecord> rows = keys.computeIfAbsent(userId, u -> new TreeMap<>());
		if (rows.containsKey(keyVersion)
				|| rows.values().stream().anyMatch(r -> r.status() == KeyStatus.ACTIVE)) {
			throw new DuplicateKeyException("ux_user_data_keys");
		}
		rows.put(keyVersion, new KeyRecord(keyVersion, KeyStatus.ACTIVE, wrapped));
		rowId(userId, keyVersion);
	}

	@Override
	public synchronized int markActiveRotated(UUID userId) {
		return update(userId, KeyStatus.ACTIVE, KeyStatus.ROTATED);
	}

	@Override
	public synchronized int destroyAll(UUID userId) {
		return update(userId, null, KeyStatus.DESTROYED);
	}

	@Override
	public synchronized int insertShredMarker(UUID userId) {
		if (!users.contains(userId)) {
			return 0;
		}
		keys.computeIfAbsent(userId, u -> new TreeMap<>()).put(1, new KeyRecord(1, KeyStatus.DESTROYED, null));
		rowId(userId, 1);
		return 1;
	}

	@Override
	public synchronized List<WrappedRow> findNotWrappedUnder(String keyVersion, UUID afterId, int limit) {
		List<WrappedRow> rows = new ArrayList<>();
		keys.forEach((userId, versions) -> versions.values().forEach(r -> {
			UUID id = rowId(userId, r.keyVersion());
			if (r.status() != KeyStatus.DESTROYED && !keyVersion.equals(r.wrapped().keyVersion())
					&& UUID_ORDER.compare(id, afterId) > 0) {
				rows.add(new WrappedRow(id, userId, r.keyVersion(), r.wrapped()));
			}
		}));
		rows.sort(Comparator.comparing(WrappedRow::id, UUID_ORDER));
		return new ArrayList<>(rows.subList(0, Math.min(limit, rows.size())));
	}

	@Override
	public synchronized boolean replaceWrapped(UUID rowId, WrappedKey expected, WrappedKey replacement) {
		for (Map.Entry<UUID, TreeMap<Integer, KeyRecord>> user : keys.entrySet()) {
			for (Map.Entry<Integer, KeyRecord> e : user.getValue().entrySet()) {
				KeyRecord r = e.getValue();
				if (!rowId(user.getKey(), r.keyVersion()).equals(rowId)) {
					continue;
				}
				if (r.status() == KeyStatus.DESTROYED || !r.wrapped().kmsKeyId().equals(expected.kmsKeyId())
						|| !Arrays.equals(r.wrapped().ciphertext(), expected.ciphertext())) {
					return false;
				}
				e.setValue(new KeyRecord(r.keyVersion(), r.status(), replacement));
				replacements.incrementAndGet();
				return true;
			}
		}
		return false;
	}

	@Override
	public synchronized Map<String, Long> countByKeyVersion() {
		Map<String, Long> counts = new TreeMap<>(Comparator.nullsFirst(Comparator.naturalOrder()));
		keys.values().forEach(versions -> versions.values().stream().filter(r -> r.status() != KeyStatus.DESTROYED)
				.forEach(r -> counts.merge(r.wrapped().keyVersion(), 1L, Long::sum)));
		return counts;
	}

	private int update(UUID userId, KeyStatus from, KeyStatus to) {
		int count = 0;
		for (Map.Entry<Integer, KeyRecord> e : keys.getOrDefault(userId, new TreeMap<>()).entrySet()) {
			KeyRecord r = e.getValue();
			boolean matches = from == null ? r.status() != KeyStatus.DESTROYED : r.status() == from;
			if (matches) {
				e.setValue(new KeyRecord(r.keyVersion(), to, to == KeyStatus.DESTROYED ? null : r.wrapped()));
				count++;
			}
		}
		return count;
	}
}
