package com.qalsmartkeyboard.app.themes

import android.app.Activity
import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The rewarded apply outside the screen (review fix 1, U-R1): only the verified signal for the theme that was started
 * applies it, exactly once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeRewardHolderTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val flow = FakeRewardFlow()
    private val themes = RecordingThemeStore()

    private fun CoroutineScope.holder() = ThemeRewardHolder(this).also { it.attach(flow) }

    private fun gallery(id: String) = ThemeRewardTarget.Gallery(id, themes)

    // ---------------------------------------------------------------- a gallery theme

    @Test fun aGalleryThemeIsStoredOnlyByItsVerifiedSignalAndOnlyOnce() = runBlocking {
        val holder = holder()
        holder.start(activity, gallery("aurora"))
        assertEquals(listOf("aurora"), flow.shown)
        assertTrue("watching the ad stores nothing", themes.stored.isEmpty())
        assertTrue(holder.busy)

        // A signal the flow's state does not confirm (still verifying) stores nothing.
        holder.onVerified("aurora")
        assertTrue(themes.stored.isEmpty())

        flow.verify("aurora")
        holder.onVerified("aurora")
        assertEquals(listOf("aurora"), themes.stored)
        assertEquals(ThemeRewardOutcome.Applied("aurora"), holder.outcome)
        assertFalse(holder.busy)

        // The same signal again (a late duplicate) never stores a second time.
        flow.verify("aurora")
        holder.onVerified("aurora")
        assertEquals(listOf("aurora"), themes.stored)
    }

    @Test fun aRewardForAnotherThemeNeverAppliesThePendingOne() = runBlocking {
        val holder = holder()
        holder.start(activity, gallery("aurora"))
        flow.verify("meskel")
        holder.onVerified("meskel")
        assertTrue(themes.stored.isEmpty())
        // Nor does a signal that names one theme while the state confirms another.
        flow.verify("aurora")
        holder.onVerified("meskel")
        assertTrue(themes.stored.isEmpty())
        assertNull(holder.outcome)
    }

    @Test fun whileAnAdRunsAnotherThemeCannotTakeItsPlace() = runBlocking {
        val holder = holder()
        holder.start(activity, gallery("aurora"))
        holder.start(activity, gallery("meskel"))
        assertEquals("the second theme plays no ad", listOf("aurora"), flow.shown)
        flow.verify("aurora")
        holder.onVerified("aurora")
        assertEquals("the reward pays for what it was started for", listOf("aurora"), themes.stored)
    }

    @Test fun nothingIsStoredWithoutAVerification() = runBlocking {
        val holder = holder()
        for (error in listOf("AD_UNAVAILABLE", "AD_CLOSED_EARLY", "AD_FAILED", "CONSENT_REQUIRED", "REWARD_FAILED", "REWARD_EXPIRED")) {
            holder.start(activity, gallery("aurora"))
            flow.end(error)
            holder.onVerified("aurora")
        }
        assertTrue(themes.stored.isEmpty())
    }

    @Test fun aVerifiedSignalWithNothingStartedStoresNothing() = runBlocking {
        val holder = holder()
        flow.verify("aurora")
        holder.onVerified("aurora")
        assertTrue(themes.stored.isEmpty())
        assertNull(holder.outcome)
    }

    @Test fun withoutAnActivityNoAdPlaysAndNothingIsPending() = runBlocking {
        val holder = holder()
        holder.start(null, gallery("aurora"))
        assertTrue(flow.shown.isEmpty())
        assertNull(holder.pending)
    }
}
