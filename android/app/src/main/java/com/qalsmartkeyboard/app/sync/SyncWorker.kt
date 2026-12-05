package com.qalsmartkeyboard.app.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.qalsmartkeyboard.app.ai.AiGraph
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.auth.AuthGraph
import com.qalsmartkeyboard.app.monetization.MonetizationApi
import com.qalsmartkeyboard.app.monetization.ThemeCatalogSync
import com.qalsmartkeyboard.sync.RunStatus
import com.qalsmartkeyboard.sync.SyncReport
import com.qalsmartkeyboard.sync.SyncRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One sync run (A2.4): see `SyncEngine`. Retries (WorkManager backoff, at most [MAX_ATTEMPTS]) only for
 * transient failures; the periodic request tries again later anyway. Logs counts and codes only.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val graph = SyncGraph.get(ctx)
        // The personal dictionary must be loaded (off the main thread) before sync reads or edits it.
        graph.dictionary.load()
        val guest = AuthGraph.get(ctx).repository.currentStatus() == AccountStatus.Guest
        val report = graph.engine.runOnce(SyncRequest(isGuest = guest))
        // Words received from the server are on disk before this process may be stopped: the sync snapshot already
        // counts them as local, and a word missing next time would be sent as a deletion.
        graph.dictionary.flush()
        Log.i(TAG, "sync ${report.status}")
        // Plan state and the entitlement token refresh here (and on a toolbar tap), never when the keyboard
        // appears (ADR 0007 D40). Metadata only; the manager throttles and does nothing when signed out.
        try {
            val ai = AiGraph.get(ctx)
            ai.actions.refreshNow()
            // Themes and the rewarded unlocks follow app start, sign-in and the periodic run, not only the theme picker.
            ThemeCatalogSync(ctx, MonetizationApi(ctx), ai.rewardedThemeStore).refresh()
        } catch (e: Exception) {
            Log.w(TAG, "ai refresh failed: ${e.javaClass.simpleName}")
        }
        if (shouldRetry(report, runAttemptCount)) Result.retry() else Result.success()
    }

    internal companion object {
        private const val TAG = "QalSync"
        const val MAX_ATTEMPTS = 3

        /**
         * Transient failures are tried again, and so is a request that met a run already going ([RunStatus.BUSY]): the
         * running one may have passed the step of the change that asked for this one.
         */
        fun shouldRetry(report: SyncReport, attempt: Int): Boolean =
            attempt < MAX_ATTEMPTS && (report.status == RunStatus.BUSY || (report.status == RunStatus.DONE && report.retryable))
    }
}
