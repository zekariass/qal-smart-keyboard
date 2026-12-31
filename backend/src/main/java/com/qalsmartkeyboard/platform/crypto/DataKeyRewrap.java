package com.qalsmartkeyboard.platform.crypto;

import java.util.List;

/**
 * The KEK re-wrap job (ADR 0005 amendment 2026-12-30, "Re-wrap job"): wraps every non-destroyed user data key again
 * under the key-encryption key's current primary version, so that an old KEK version (Google Cloud KMS rotates by
 * adding versions) can be disabled once no data key needs it. Only the wrapped DEK changes: the DEK itself, and so
 * every {@code *_ciphertext} value sealed with it, stays as it is.
 *
 * <p>At most one run at a time across all instances. Runs on its own thread, never on the db-scheduler thread.
 */
public interface DataKeyRewrap {

	/** What {@link #start} did. */
	enum StartOutcome {
		/** A run started in the background on this instance. */
		STARTED,
		/** A run is going on already, here or on another instance; nothing was started. */
		ALREADY_RUNNING
	}

	/** How a run ended. */
	enum Outcome {
		/** Every row that was not on the primary version at the start was tried once. */
		COMPLETED,
		/** Another run held the lock; this one did nothing. */
		ALREADY_RUNNING,
		/** The KMS could not tell its primary key version (unreachable, or it does not report versions). */
		FAILED,
		/** The application shut down during the run; the next run carries on. */
		STOPPED
	}

	/**
	 * One run.
	 *
	 * @param primaryKeyVersion the KEK version new wraps used when the run started, or {@code null}
	 * @param rewrapped         rows wrapped again
	 * @param skipped           rows changed by someone else meanwhile (shredded, rotated, re-wrapped): left alone
	 * @param failed            rows the KMS could not unwrap or wrap again: unchanged, tried again next run
	 * @param remaining         non-destroyed rows still not on {@code primaryKeyVersion} after the run, or {@code null}
	 *                          when the run did not get that far
	 */
	record RunResult(Outcome outcome, String primaryKeyVersion, int rewrapped, int skipped, int failed,
			Long remaining) {
	}

	/**
	 * Non-destroyed data keys per KEK version.
	 *
	 * @param keyVersion the version, or {@code null} for rows whose version was never recorded
	 * @param primary    whether it is the version new wraps use now
	 */
	record VersionCount(String keyVersion, long rows, boolean primary) {
	}

	/**
	 * Where the data keys stand.
	 *
	 * @param primaryKeyVersion   the KEK version new wraps use now, or {@code null} when the KMS could not be asked
	 * @param versions            rows per version, the primary first
	 * @param rowsOnOtherVersions rows not on the primary version (what a run still has to do), or {@code null} with
	 *                            {@code primaryKeyVersion}
	 * @param running             whether a run is going on, on any instance
	 */
	record Wrapping(String primaryKeyVersion, List<VersionCount> versions, Long rowsOnOtherVersions,
			boolean running) {
	}

	/** Starts a run in the background, unless one is going on somewhere already. */
	StartOutcome start();

	/** Runs once in the calling thread (the background run and tests use this) and returns what it did. */
	RunResult runNow();

	/** Counts the rows per KEK version and asks the KMS for its primary version (one wrap of a dummy key). */
	Wrapping wrapping();
}
