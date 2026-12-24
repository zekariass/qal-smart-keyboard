package com.qalsmartkeyboard.app.themes

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import com.qalsmartkeyboard.ime.theme.CustomTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The rewarded apply outside the screen (review fixes 1 and 2, U-R1): only the verified signal for the theme that was started
 * applies it, exactly once; a reward that could not be stored stays for one later change of the same theme.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class ThemeRewardHolderTest {
    @get:Rule val folder = TemporaryFolder()

    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val flow = FakeRewardFlow()
    private val themes = RecordingThemeStore()
    private val custom = RecordingCustomStore()

    private fun CoroutineScope.holder() = ThemeRewardHolder(this).also { it.attach(flow) }

    /** Waits for what the holder launched on the test's scope. */
    private suspend fun CoroutineScope.settle() = coroutineContext[Job]!!.children.toList().joinAll()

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

    // ---------------------------------------------------------------- the custom design (fix 2)

    private fun photos() = CustomThemePhotoFiles(folder.newFolder("draft"), folder.newFolder("stored"))
    private fun bitmap() = Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888)

    @Test fun thePendingDesignsPhotoSurvivesANewDraftAndIsInstalledByItsReward() = runBlocking {
        val files = photos()
        val holder = holder()
        val paidFor = files.saveDraft(bitmap())
        val spec = CustomTheme.DEFAULT_SPEC.copy(photoId = paidFor).encode()
        holder.start(activity, ThemeRewardTarget.Custom(spec, CustomThemeSaver(files, custom)))
        assertEquals(paidFor, holder.pendingPhotoId)

        // Another photo chosen meanwhile (the editor passes the pending id): the one being paid for stays.
        files.saveDraft(bitmap(), keep = holder.pendingPhotoId)
        files.discardDrafts(keep = holder.pendingPhotoId)
        assertNotNull(files.find(paidFor))

        flow.verify(CustomTheme.ID)
        holder.onVerified(CustomTheme.ID)
        assertEquals(listOf(spec), custom.saved)
        assertEquals(ThemeRewardOutcome.Applied(CustomTheme.ID), holder.outcome)
        assertEquals(0, holder.pendingPhotoId)
    }

    @Test fun aFailedInstallKeepsTheRewardForTheNextSaveOfTheCustomTheme() = runBlocking {
        val files = photos()
        val saver = CustomThemeSaver(files, custom)
        val holder = holder()
        val missing = CustomTheme.DEFAULT_SPEC.copy(photoId = 4242).encode()
        holder.start(activity, ThemeRewardTarget.Custom(missing, saver))
        flow.verify(CustomTheme.ID)
        holder.onVerified(CustomTheme.ID)
        assertTrue("nothing points at a missing photo", custom.saved.isEmpty())
        assertEquals(ThemeRewardOutcome.NotApplied(CustomTheme.ID), holder.outcome)
        assertTrue("the verified reward is not consumed", holder.hasUnusedReward(CustomTheme.ID))

        // The photo chosen again: saved without a new ad, which uses up the reward.
        val again = CustomTheme.DEFAULT_SPEC.copy(photoId = files.saveDraft(bitmap())).encode()
        holder.start(activity, ThemeRewardTarget.Custom(again, saver))
        settle()
        assertEquals(listOf(CustomTheme.ID), flow.shown)
        assertEquals(listOf(again), custom.saved)
        assertFalse(holder.hasUnusedReward(CustomTheme.ID))

        // The next change costs an ad again.
        holder.start(activity, ThemeRewardTarget.Custom(CustomTheme.DEFAULT_SPEC.encode(), saver))
        assertEquals(listOf(CustomTheme.ID, CustomTheme.ID), flow.shown)
        assertEquals(1, custom.saved.size)
    }

    @Test fun aKeptCustomRewardNeverPaysForAGalleryTheme() = runBlocking {
        val holder = holder()
        holder.start(activity, ThemeRewardTarget.Custom(CustomTheme.DEFAULT_SPEC.copy(photoId = 4242).encode(), CustomThemeSaver(photos(), custom)))
        flow.verify(CustomTheme.ID)
        holder.onVerified(CustomTheme.ID)
        assertTrue(holder.hasUnusedReward(CustomTheme.ID))

        holder.start(activity, gallery("aurora"))
        assertEquals("a gallery theme still plays its own ad", listOf(CustomTheme.ID, "aurora"), flow.shown)
        assertTrue(themes.stored.isEmpty())
        assertFalse(holder.hasUnusedReward("aurora"))
    }
}
