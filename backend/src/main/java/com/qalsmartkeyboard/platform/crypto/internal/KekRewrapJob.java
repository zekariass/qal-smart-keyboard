package com.qalsmartkeyboard.platform.crypto.internal;

import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap;
import com.qalsmartkeyboard.platform.crypto.internal.UserDataKeyStore.WrappedRow;
import com.qalsmartkeyboard.platform.crypto.kms.Aes256Gcm;
import com.qalsmartkeyboard.platform.crypto.kms.KeyManagementService;
import com.qalsmartkeyboard.platform.crypto.kms.WrappedKey;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * {@link DataKeyRewrap} (ADR 0005 amendment 2026-12-30, "Re-wrap job").
 *
 * <ul>
 * <li><b>Primary version.</b> A run first wraps a dummy all-zero key under a probe context and takes the key version
 * the KMS reports: that is the version new wraps use. No extra KMS permission is needed (Cloud KMS reports the version
 * in every encrypt answer). If the KMS cannot tell, the run stops without touching a row.</li>
 * <li><b>Rows.</b> Non-destroyed {@code user_data_keys} rows whose {@code kms_key_version} is not that version (an
 * unknown version counts as old), in batches of {@code batch-size} by row id (keyset paging, so a failed row is not
 * tried again in the same run), with {@code batch-pause} between batches.</li>
 * <li><b>One row.</b> Outside any transaction: unwrap the DEK under the row's KEK and context
 * ({@code wrapContext(userId, keyVersion)}, the same AAD as before), wrap it again under the active KEK with the same
 * context, and unwrap the new blob to check it opens to the same DEK. Then one short transaction takes the user's
 * advisory lock (as key creation and shredding do) and replaces the wrapped key only if the row still holds the old
 * one and is not destroyed. A row changed meanwhile (shredded, re-wrapped by another run) is skipped, never
 * overwritten. DEK copies are wiped. The cache of unwrapped DEKs needs no change: the DEK is the same.</li>
 * <li><b>One run at a time.</b> A run holds a session-level PostgreSQL advisory lock ({@link RunLock}) for its
 * duration, so a scheduled run, an admin start and another instance never overlap; and even if they did, the
 * optimistic check keeps every row correct. Idempotent: a second run finds nothing to do.</li>
 * <li><b>Logs and metrics.</b> Never key material, wrapped bytes or user ids; a failed row is logged with its row id
 * ({@code user_data_keys.id}) and the exception type. Counters {@code qal.crypto.rewrap.rows{outcome=rewrapped|skipped|failed}},
 * {@code qal.crypto.rewrap.runs{outcome}}, timer {@code qal.crypto.rewrap.run}; every finished run logs one status line
 * with the rows still on other versions.</li>
 * </ul>
 */
final class KekRewrapJob implements DataKeyRewrap, AutoCloseable {

	/** Context of the probe wrap; never the context of a real data key ({@code purpose} differs). */
	static final Map<String, String> PROBE_CONTEXT = Map.of("purpose", "qal.kek-version-probe");

	private static final Logger log = LoggerFactory.getLogger(KekRewrapJob.class);
	private static final UUID FIRST = new UUID(0L, 0L);

	/** The cluster-wide "one run at a time" lock. */
	interface RunLock {

		/** Runs {@code body} while holding the lock; {@code false} (body not run) when someone else holds it. */
		boolean tryRun(Runnable body);

		/** Whether someone holds the lock right now. */
		boolean isHeld();
	}

	private enum RowOutcome {
		REWRAPPED, SKIPPED, FAILED
	}

	private final UserDataKeyStore store;
	private final KeyManagementService kms;
	private final TransactionTemplate rowTransaction;
	private final RunLock lock;
	private final int batchSize;
	private final Duration batchPause;
	private final MeterRegistry meters;
	private final AtomicBoolean localRun = new AtomicBoolean();
	private final ExecutorService executor;
	private volatile boolean closed;

	KekRewrapJob(UserDataKeyStore store, KeyManagementService kms, PlatformTransactionManager transactionManager,
			RunLock lock, int batchSize, Duration batchPause, MeterRegistry meters) {
		if (batchSize < 1) {
			throw new IllegalArgumentException("batchSize must be positive");
		}
		this.store = Objects.requireNonNull(store, "store");
		this.kms = Objects.requireNonNull(kms, "kms");
		this.rowTransaction = new TransactionTemplate(transactionManager);
		this.rowTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.lock = Objects.requireNonNull(lock, "lock");
		this.batchSize = batchSize;
		this.batchPause = batchPause == null || batchPause.isNegative() ? Duration.ZERO : batchPause;
		this.meters = meters;
		this.executor = Executors.newSingleThreadExecutor(r -> {
			Thread thread = new Thread(r, "qal-kek-rewrap");
			thread.setDaemon(true);
			return thread;
		});
	}

	@Override
	public StartOutcome start() {
		if (closed || !localRun.compareAndSet(false, true)) {
			return StartOutcome.ALREADY_RUNNING;
		}
		try {
			if (lock.isHeld()) {
				localRun.set(false);
				return StartOutcome.ALREADY_RUNNING;
			}
			executor.execute(() -> {
				try {
					runClaimed();
				}
				catch (RuntimeException e) {
					log.error("KEK re-wrap run failed ({})", e.getClass().getName());
				}
				finally {
					localRun.set(false);
				}
			});
			return StartOutcome.STARTED;
		}
		catch (RuntimeException e) {
			localRun.set(false);
			if (e instanceof RejectedExecutionException) {
				return StartOutcome.ALREADY_RUNNING;
			}
			throw e;
		}
	}

	@Override
	public RunResult runNow() {
		if (!localRun.compareAndSet(false, true)) {
			return alreadyRunning();
		}
		try {
			return runClaimed();
		}
		finally {
			localRun.set(false);
		}
	}

	@Override
	public Wrapping wrapping() {
		Map<String, Long> counts = store.countByKeyVersion();
		String primary = null;
		try {
			primary = primaryKeyVersion();
		}
		catch (RuntimeException e) {
			log.warn("KEK re-wrap status: the KMS could not be asked for its primary key version ({})",
					e.getClass().getSimpleName());
		}
		List<VersionCount> versions = new ArrayList<>();
		long other = 0;
		for (Map.Entry<String, Long> e : counts.entrySet()) {
			boolean isPrimary = primary != null && primary.equals(e.getKey());
			versions.add(new VersionCount(e.getKey(), e.getValue(), isPrimary));
			if (!isPrimary) {
				other += e.getValue();
			}
		}
		versions.sort(Comparator.comparing((VersionCount v) -> !v.primary())
				.thenComparing(VersionCount::keyVersion, Comparator.nullsFirst(Comparator.naturalOrder())));
		return new Wrapping(primary, List.copyOf(versions), primary == null ? null : other,
				localRun.get() || lock.isHeld());
	}

	/** Stops the background thread; a run in progress ends after its current row. */
	@Override
	public void close() {
		closed = true;
		executor.shutdownNow();
		try {
			executor.awaitTermination(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private RunResult runClaimed() {
		long started = System.nanoTime();
		AtomicReference<RunResult> result = new AtomicReference<>();
		boolean ran = lock.tryRun(() -> result.set(runLocked()));
		RunResult outcome = ran ? result.get() : alreadyRunning();
		if (!ran) {
			log.info("KEK re-wrap: another run holds the lock; nothing done");
		}
		if (meters != null) {
			meters.counter("qal.crypto.rewrap.runs", "outcome", outcome.outcome().name().toLowerCase(Locale.ROOT))
					.increment();
			meters.timer("qal.crypto.rewrap.run").record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
		}
		return outcome;
	}

	private static RunResult alreadyRunning() {
		return new RunResult(Outcome.ALREADY_RUNNING, null, 0, 0, 0, null);
	}

	private RunResult runLocked() {
		String primary;
		try {
			primary = primaryKeyVersion();
		}
		catch (RuntimeException e) {
			log.error("KEK re-wrap: the KMS could not be asked for its primary key version ({}); nothing re-wrapped",
					e.getClass().getSimpleName());
			return new RunResult(Outcome.FAILED, null, 0, 0, 0, null);
		}
		if (primary == null) {
			log.error("KEK re-wrap: the KMS does not report key versions; nothing re-wrapped");
			return new RunResult(Outcome.FAILED, null, 0, 0, 0, null);
		}
		int rewrapped = 0;
		int skipped = 0;
		int failed = 0;
		boolean stopped = false;
		UUID after = FIRST;
		batches: while (true) {
			List<WrappedRow> batch = store.findNotWrappedUnder(primary, after, batchSize);
			for (WrappedRow row : batch) {
				if (closed || Thread.currentThread().isInterrupted()) {
					stopped = true;
					break batches;
				}
				switch (rewrap(row)) {
					case REWRAPPED -> rewrapped++;
					case SKIPPED -> skipped++;
					case FAILED -> failed++;
				}
				after = row.id();
			}
			if (batch.size() < batchSize) {
				break;
			}
			if (!pause()) {
				stopped = true;
				break;
			}
		}
		count("rewrapped", rewrapped);
		count("skipped", skipped);
		count("failed", failed);
		long remaining = store.countByKeyVersion().entrySet().stream().filter(e -> !primary.equals(e.getKey()))
				.mapToLong(Map.Entry::getValue).sum();
		Outcome outcome = stopped ? Outcome.STOPPED : Outcome.COMPLETED;
		log.info("KEK re-wrap {}: primary key version {}; {} data key(s) re-wrapped, {} skipped (changed meanwhile), "
				+ "{} failed; {} data key(s) still on other key versions", outcome == Outcome.STOPPED ? "stopped" : "finished",
				primary, rewrapped, skipped, failed, remaining);
		return new RunResult(outcome, primary, rewrapped, skipped, failed, remaining);
	}

	/** The key version the KMS uses for new wraps now: wraps a dummy key and keeps only the reported version. */
	private String primaryKeyVersion() {
		byte[] dummy = new byte[Aes256Gcm.KEY_BYTES];
		return kms.wrap(dummy, PROBE_CONTEXT).keyVersion();
	}

	private RowOutcome rewrap(WrappedRow row) {
		Map<String, String> context = EnvelopeEncryptionService.wrapContext(row.userId(), row.keyVersion());
		byte[] dek = null;
		byte[] check = null;
		try {
			dek = kms.unwrap(row.wrapped(), context);
			if (dek.length != Aes256Gcm.KEY_BYTES) {
				log.warn("KEK re-wrap of data key row {} failed (unwrapped key has the wrong length)", row.id());
				return RowOutcome.FAILED;
			}
			WrappedKey replacement = kms.wrap(dek, context);
			check = kms.unwrap(replacement, context);
			if (!MessageDigest.isEqual(dek, check)) {
				log.warn("KEK re-wrap of data key row {} failed (the new wrap does not open to the same key)", row.id());
				return RowOutcome.FAILED;
			}
			Boolean changed = rowTransaction.execute(tx -> {
				store.lockUser(row.userId());
				return store.replaceWrapped(row.id(), row.wrapped(), replacement);
			});
			return Boolean.TRUE.equals(changed) ? RowOutcome.REWRAPPED : RowOutcome.SKIPPED;
		}
		catch (RuntimeException e) {
			log.warn("KEK re-wrap of data key row {} failed ({})", row.id(), e.getClass().getSimpleName());
			return RowOutcome.FAILED;
		}
		finally {
			if (dek != null) {
				Arrays.fill(dek, (byte) 0);
			}
			if (check != null) {
				Arrays.fill(check, (byte) 0);
			}
		}
	}

	/** Waits {@code batchPause}; {@code false} if interrupted (shutdown). */
	private boolean pause() {
		if (batchPause.isZero()) {
			return !closed;
		}
		try {
			Thread.sleep(batchPause);
			return !closed;
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private void count(String outcome, int rows) {
		if (meters != null && rows > 0) {
			meters.counter("qal.crypto.rewrap.rows", "outcome", outcome).increment(rows);
		}
	}
}
