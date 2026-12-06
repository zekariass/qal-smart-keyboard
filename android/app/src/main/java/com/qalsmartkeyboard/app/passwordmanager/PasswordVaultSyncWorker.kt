package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * One vault synchronisation in the background (R1-08): uploads queued ciphertext and downloads other devices' changes,
 * whether or not the vault is unlocked. Requested after every local write and unlock; runs when a network is available
 * and retries transient failures with exponential backoff. Logs nothing (no entry ids, no hosts).
 */
class PasswordVaultSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val state = PasswordVaultRepositoryProvider.get(applicationContext).syncNow()
        // While changes wait in the queue, a periodic run keeps trying after the one-off job has given up (V1 L4), so a
        // queued password is not left on this phone alone until the next write or unlock.
        val manager = WorkManager.getInstance(applicationContext)
        if (keepPeriodic(state)) {
            manager.enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PasswordVaultSyncWorker>(PERIODIC_HOURS, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .addTag(PERIODIC_NAME)
                    .build(),
            )
        } else {
            manager.cancelUniqueWork(PERIODIC_NAME)
        }
        val periodic = tags.contains(PERIODIC_NAME)
        return if (!periodic && shouldRetry(state.lastError, runAttemptCount)) Result.retry() else Result.success()
    }

    companion object {
        const val NAME = "password-vault-sync"
        const val PERIODIC_NAME = "password-vault-sync-periodic"
        const val PERIODIC_HOURS = 1L
        const val MAX_ATTEMPTS = 6

        /** Offline and server trouble are transient; everything else waits for the next request. */
        internal fun shouldRetry(error: VaultSyncError?, attempt: Int): Boolean =
            attempt < MAX_ATTEMPTS && (error == VaultSyncError.OFFLINE || error == VaultSyncError.SERVER_UNAVAILABLE)

        /**
         * The periodic run stays while changes are queued and the server could take them later (offline, unwell, or a
         * problem a later run may not have); it ends when the queue is empty or the server no longer holds this vault.
         */
        internal fun keepPeriodic(state: VaultSyncState): Boolean =
            state.pendingCount > 0 && !state.readOnly && state.lastError != VaultSyncError.SIGNED_OUT

        /**
         * Enqueues a run. A short delay merges bursts of writes (an import, several quick edits); REPLACE keeps one job,
         * and an interrupted run is harmless (uploads are idempotent and every local merge is one atomic write).
         */
        fun request(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<PasswordVaultSyncWorker>()
                    .setInitialDelay(1, TimeUnit.SECONDS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build(),
            )
        }
    }
}
