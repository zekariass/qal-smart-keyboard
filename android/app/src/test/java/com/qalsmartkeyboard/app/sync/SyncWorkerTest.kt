package com.qalsmartkeyboard.app.sync

import com.qalsmartkeyboard.sync.RunStatus
import com.qalsmartkeyboard.sync.SyncReport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerTest {
    /** A4-10: a request that meets a running sync is not dropped; it is tried again, a bounded number of times. */
    @Test fun aBusyRunIsRetried() {
        assertTrue(SyncWorker.shouldRetry(SyncReport(RunStatus.BUSY), 0))
        assertFalse(SyncWorker.shouldRetry(SyncReport(RunStatus.BUSY), SyncWorker.MAX_ATTEMPTS))
        assertFalse(SyncWorker.shouldRetry(SyncReport(RunStatus.DONE), 0))
        assertFalse(SyncWorker.shouldRetry(SyncReport(RunStatus.SIGNED_OUT), 0))
    }
}
