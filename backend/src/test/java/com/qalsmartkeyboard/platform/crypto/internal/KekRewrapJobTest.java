package com.qalsmartkeyboard.platform.crypto.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.Outcome;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.RunResult;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.StartOutcome;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.VersionCount;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.Wrapping;
import com.qalsmartkeyboard.platform.crypto.EncryptedValue;
import com.qalsmartkeyboard.platform.crypto.EncryptionContext;
import com.qalsmartkeyboard.platform.crypto.internal.UserDataKeyStore.KeyRecord;
import com.qalsmartkeyboard.platform.crypto.internal.UserDataKeyStore.KeyStatus;
import com.qalsmartkeyboard.platform.crypto.kms.CloudKeyManagementService;
import com.qalsmartkeyboard.platform.crypto.kms.WrappedKey;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** The KEK re-wrap job's batching, optimistic check and failure handling (ADR 0005 amendment 2026-12-30). */
class KekRewrapJobTest {

	private static final String KEY = "projects/p/locations/l/keyRings/r/cryptoKeys/user-dek";
	private static final String V1 = VersionedFakeCloudKms.versionName(KEY, 1);
	private static final String V2 = VersionedFakeCloudKms.versionName(KEY, 2);
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String SECRET = "ሰላም secret text";

	private final InMemoryUserDataKeyStore store = new InMemoryUserDataKeyStore();
	private final VersionedFakeCloudKms cloud = new VersionedFakeCloudKms();
	private final CloudKeyManagementService kms = new CloudKeyManagementService(cloud, KEY);
	/** No DEK cache, so every decrypt really unwraps through the KMS. */
	private final EnvelopeEncryptionService encryption = new EnvelopeEncryptionService(store, kms,
			new DataKeyCache(0, Duration.ZERO, InstantSource.system()), new NoOpTransactionManager(), RANDOM);
	private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
	private final TestLock lock = new TestLock();
	private final List<KekRewrapJob> jobs = new ArrayList<>();

	/** An in-process lock: tryRun fails while {@code heldElsewhere}. */
	static final class TestLock implements KekRewrapJob.RunLock {
		volatile boolean heldElsewhere;
		volatile boolean running;

		@Override
		public boolean tryRun(Runnable body) {
			if (heldElsewhere || running) {
				return false;
			}
			running = true;
			try {
				body.run();
			}
			finally {
				running = false;
			}
			return true;
		}

		@Override
		public boolean isHeld() {
			return heldElsewhere || running;
		}
	}

	private record Sealed(UUID user, EncryptionContext context, EncryptedValue value) {
	}

	@AfterEach
	void closeJobs() {
		jobs.forEach(KekRewrapJob::close);
	}

	private KekRewrapJob job(int batchSize) {
		KekRewrapJob job = new KekRewrapJob(store, kms, new NoOpTransactionManager(), lock, batchSize, Duration.ZERO,
				meters);
		jobs.add(job);
		return job;
	}

	private Sealed seal(UUID user) {
		EncryptionContext context = EncryptionContext.of("user_destination_profiles", "label_ciphertext",
				UUID.randomUUID());
		return new Sealed(user, context, encryption.encryptString(user, context, SECRET));
	}

	/** {@code users} users with one sealed value each; the first also has a rotated key and a value under it. */
	private List<Sealed> sealUnderV1(int users) {
		List<Sealed> sealed = new ArrayList<>();
		for (int i = 0; i < users; i++) {
			UUID user = store.newUser();
			sealed.add(seal(user));
			if (i == 0) {
				encryption.rotateKey(user);
				sealed.add(seal(user));
			}
		}
		return sealed;
	}

	private void rotateKek() {
		cloud.setPrimary(cloud.addVersion());
	}

	private Map<UUID, List<KeyRecord>> rows(List<Sealed> sealed) {
		Map<UUID, List<KeyRecord>> rows = new LinkedHashMap<>();
		sealed.forEach(s -> rows.put(s.user(), store.findAll(s.user())));
		return rows;
	}

	private double counter(String outcome) {
		var counter = meters.find("qal.crypto.rewrap.rows").tag("outcome", outcome).counter();
		return counter == null ? 0 : counter.count();
	}

	@Test
	void rewrapsEveryRowInBatchesAndTheDataStillOpensWithTheOldVersionDisabled() {
		List<Sealed> sealed = sealUnderV1(5); // 6 key rows: the first user has versions 1 (ROTATED) and 2 (ACTIVE)
		assertThat(store.countByKeyVersion()).containsExactly(Map.entry(V1, 6L));
		rotateKek();

		RunResult result = job(2).runNow();

		assertThat(result).isEqualTo(new RunResult(Outcome.COMPLETED, V2, 6, 0, 0, 0L));
		assertThat(store.countByKeyVersion()).containsExactly(Map.entry(V2, 6L));
		rows(sealed).values().forEach(keys -> keys.forEach(k -> {
			assertThat(k.wrapped().kmsKeyId()).isEqualTo(KEY);
			assertThat(k.wrapped().keyVersion()).isEqualTo(V2);
		}));
		// statuses are untouched: the rotated key is still ROTATED
		assertThat(store.findAll(sealed.get(0).user())).extracting(KeyRecord::status)
				.containsExactly(KeyStatus.ROTATED, KeyStatus.ACTIVE);

		cloud.disable(1);
		for (Sealed s : sealed) {
			assertThat(encryption.decryptString(s.user(), s.context(), s.value().ciphertext())).isEqualTo(SECRET);
		}
		assertThat(counter("rewrapped")).isEqualTo(6);
		assertThat(meters.find("qal.crypto.rewrap.runs").tag("outcome", "completed").counter().count()).isEqualTo(1);
	}

	@Test
	void aSecondRunDoesNothing() {
		sealUnderV1(3);
		rotateKek();
		KekRewrapJob job = job(100);
		assertThat(job.runNow().rewrapped()).isEqualTo(4);
		int decrypts = cloud.decrypts.get();
		int encrypts = cloud.encrypts.get();

		RunResult again = job.runNow();

		assertThat(again).isEqualTo(new RunResult(Outcome.COMPLETED, V2, 0, 0, 0, 0L));
		assertThat(cloud.decrypts.get()).as("no row was unwrapped").isEqualTo(decrypts);
		assertThat(cloud.encrypts.get()).as("only the probe").isEqualTo(encrypts + 1);
		assertThat(store.replacements.get()).isEqualTo(4);
	}

	@Test
	void aDestroyedKeyIsNeverTouched() {
		List<Sealed> sealed = sealUnderV1(2);
		UUID shredded = sealed.get(sealed.size() - 1).user();
		encryption.cryptoShred(shredded);
		rotateKek();

		RunResult result = job(100).runNow();

		assertThat(result.rewrapped()).isEqualTo(2);
		assertThat(store.findAll(shredded)).singleElement().satisfies(k -> {
			assertThat(k.status()).isEqualTo(KeyStatus.DESTROYED);
			assertThat(k.wrapped()).isNull();
		});
		assertThat(store.countByKeyVersion()).containsExactly(Map.entry(V2, 2L));
	}

	@Test
	void aRowChangedMeanwhileIsSkippedNotOverwritten() {
		List<Sealed> sealed = sealUnderV1(3);
		UUID victim = sealed.get(sealed.size() - 1).user();
		rotateKek();
		KeyRecord before = store.findAll(victim).get(0);
		WrappedKey concurrent = new WrappedKey(KEY, new byte[] { 9, 9, 9 }, "someone-else");
		// another writer replaces the victim's wrapped key while the job is between its read and its update
		cloud.onDecrypt = context -> {
			if (victim.toString().equals(context.get("userId"))) {
				store.replace(victim, new KeyRecord(before.keyVersion(), before.status(), concurrent));
			}
		};

		RunResult result = job(100).runNow();

		assertThat(result.rewrapped()).isEqualTo(3);
		assertThat(result.skipped()).isEqualTo(1);
		assertThat(result.failed()).isZero();
		assertThat(store.findAll(victim).get(0).wrapped()).isEqualTo(concurrent);
		assertThat(counter("skipped")).isEqualTo(1);
	}

	@Test
	void aShredDuringTheRunIsKept() {
		List<Sealed> sealed = sealUnderV1(2);
		UUID victim = sealed.get(sealed.size() - 1).user();
		rotateKek();
		cloud.onDecrypt = context -> {
			if (victim.toString().equals(context.get("userId"))) {
				cloud.onDecrypt = c -> {
				};
				encryption.cryptoShred(victim);
			}
		};

		RunResult result = job(100).runNow();

		assertThat(result.skipped()).isEqualTo(1);
		assertThat(store.findAll(victim)).singleElement().satisfies(k -> {
			assertThat(k.status()).isEqualTo(KeyStatus.DESTROYED);
			assertThat(k.wrapped()).isNull();
		});
	}

	@Test
	void aFailingRowIsCountedTriedOncePerRunAndMovedByALaterRun() {
		List<Sealed> sealed = sealUnderV1(4);
		UUID failing = sealed.get(sealed.size() - 1).user();
		rotateKek();
		int[] failingUnwraps = { 0 };
		cloud.failDecrypt = context -> {
			boolean match = failing.toString().equals(context.get("userId"));
			if (match) {
				failingUnwraps[0]++;
			}
			return match;
		};
		KekRewrapJob job = job(1); // one row per batch: keyset paging must step past the failing row
		KeyRecord before = store.findAll(failing).get(0);

		RunResult first = job.runNow();

		assertThat(first).isEqualTo(new RunResult(Outcome.COMPLETED, V2, 4, 0, 1, 1L));
		assertThat(failingUnwraps[0]).isEqualTo(1);
		assertThat(store.findAll(failing).get(0)).isEqualTo(before);
		assertThat(counter("failed")).isEqualTo(1);

		cloud.failDecrypt = context -> false;
		assertThat(job.runNow()).isEqualTo(new RunResult(Outcome.COMPLETED, V2, 1, 0, 0, 0L));
	}

	@Test
	void aNewWrapThatDoesNotOpenToTheSameKeyIsNeverStored() {
		List<Sealed> sealed = sealUnderV1(2);
		rotateKek();
		Map<UUID, List<KeyRecord>> before = rows(sealed);
		cloud.sealWrongPlaintext = true;

		RunResult result = job(100).runNow();

		assertThat(result.rewrapped()).isZero();
		assertThat(result.failed()).isEqualTo(3);
		assertThat(rows(sealed)).isEqualTo(before);
	}

	@Test
	void aKmsThatDoesNotReportVersionsStopsTheRunBeforeAnyRow() {
		sealUnderV1(2);
		rotateKek();
		cloud.reportVersions = false;
		int decrypts = cloud.decrypts.get();

		RunResult result = job(100).runNow();

		assertThat(result.outcome()).isEqualTo(Outcome.FAILED);
		assertThat(cloud.decrypts.get()).isEqualTo(decrypts);
		assertThat(store.replacements.get()).isZero();
		assertThat(meters.find("qal.crypto.rewrap.runs").tag("outcome", "failed").counter().count()).isEqualTo(1);
	}

	@Test
	void aRunHeldElsewhereDoesNothing() {
		sealUnderV1(1);
		rotateKek();
		lock.heldElsewhere = true;
		KekRewrapJob job = job(100);

		assertThat(job.runNow().outcome()).isEqualTo(Outcome.ALREADY_RUNNING);
		assertThat(job.start()).isEqualTo(StartOutcome.ALREADY_RUNNING);
		assertThat(job.wrapping().running()).isTrue();
		assertThat(store.replacements.get()).isZero();
	}

	@Test
	void startRunsInTheBackgroundOnceAtATime() throws InterruptedException {
		sealUnderV1(3);
		rotateKek();
		CountDownLatch inRun = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		cloud.onDecrypt = context -> {
			inRun.countDown();
			try {
				release.await(5, TimeUnit.SECONDS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		};
		KekRewrapJob job = job(100);

		assertThat(job.start()).isEqualTo(StartOutcome.STARTED);
		assertThat(inRun.await(5, TimeUnit.SECONDS)).isTrue();
		assertThat(job.start()).isEqualTo(StartOutcome.ALREADY_RUNNING);
		assertThat(job.runNow().outcome()).isEqualTo(Outcome.ALREADY_RUNNING);
		assertThat(job.wrapping().running()).isTrue();
		release.countDown();

		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (job.wrapping().running() && System.nanoTime() < deadline) {
			Thread.sleep(20);
		}
		Wrapping after = job.wrapping();
		assertThat(after.running()).isFalse();
		assertThat(after.rowsOnOtherVersions()).isZero();
	}

	@Test
	void wrappingCountsRowsPerVersionPrimaryFirst() {
		sealUnderV1(2); // 3 rows on v1
		rotateKek();
		UUID late = store.newUser();
		seal(late); // 1 row on v2
		store.replace(late, new KeyRecord(1, KeyStatus.ACTIVE,
				new WrappedKey(KEY, store.findAll(late).get(0).wrapped().ciphertext(), null))); // version not recorded

		Wrapping wrapping = job(100).wrapping();

		assertThat(wrapping.primaryKeyVersion()).isEqualTo(V2);
		assertThat(wrapping.versions()).containsExactly(new VersionCount(null, 1, false),
				new VersionCount(V1, 3, false));
		assertThat(wrapping.rowsOnOtherVersions()).isEqualTo(4);
		assertThat(wrapping.running()).isFalse();

		// an unknown version counts as old: the run moves that row too
		assertThat(job(100).runNow().rewrapped()).isEqualTo(4);
		assertThat(job(100).wrapping().versions()).containsExactly(new VersionCount(V2, 4, true));
	}

	@Test
	void wrappingWithoutTheKmsStillCounts() {
		sealUnderV1(1);
		cloud.reportVersions = false;

		Wrapping wrapping = job(100).wrapping();

		assertThat(wrapping.primaryKeyVersion()).isNull();
		assertThat(wrapping.rowsOnOtherVersions()).isNull();
		assertThat(wrapping.versions()).containsExactly(new VersionCount(V1, 2, false));
	}

	@Test
	void neitherKeysNorUserIdsAreLogged() {
		List<Sealed> sealed = sealUnderV1(2);
		UUID failing = sealed.get(0).user();
		rotateKek();
		cloud.failDecrypt = context -> failing.toString().equals(context.get("userId"));
		List<String> secrets = new ArrayList<>();
		sealed.forEach(s -> {
			secrets.add(s.user().toString());
			store.findAll(s.user())
					.forEach(k -> secrets.add(HexFormat.of().formatHex(k.wrapped().ciphertext()).substring(0, 16)));
		});

		try (CapturedLogs logs = new CapturedLogs()) {
			RunResult result = job(100).runNow();
			assertThat(result.failed()).isEqualTo(2);
			assertThat(logs.texts()).anyMatch(t -> t.contains("KEK re-wrap finished"));
			for (String text : logs.texts()) {
				for (String secret : secrets) {
					assertThat(text).doesNotContain(secret);
				}
			}
		}
	}
}
