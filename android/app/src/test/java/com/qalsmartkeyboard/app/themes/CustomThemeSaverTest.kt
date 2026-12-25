package com.qalsmartkeyboard.app.themes

import android.app.Application
import android.graphics.Bitmap
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.ime.theme.CustomKeyStyle
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeBackgrounds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Save and apply for the custom theme (U-R1): the price by user and design, the verified-reward gate, and the write order. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class CustomThemeSaverTest {
    @get:Rule val folder = TemporaryFolder()

    private val spec = CustomTheme.DEFAULT_SPEC
    private val encoded = spec.encode()

    // ---------------------------------------------------------------- the price

    @Test fun aNewDesignCostsOneAdForEveryoneButPremium() {
        val changed = spec.copy(key = 0xFF123456.toInt())
        for (access in PremiumThemeAccess.entries) {
            val expected = access != PremiumThemeAccess.ALLOWED
            assertEquals("$access", expected, CustomThemeSaver.costsAd(access, CustomTheme.ID, encoded, changed))
        }
    }

    @Test fun makingCustomTheAppliedThemeCostsAnAdEvenWithTheSameDesign() {
        assertTrue(CustomThemeSaver.costsAd(PremiumThemeAccess.NOT_ON_PLAN, "classic_light", encoded, spec))
    }

    @Test fun reSavingTheIdenticalAppliedDesignIsFree() {
        assertFalse(CustomThemeSaver.costsAd(PremiumThemeAccess.NOT_ON_PLAN, CustomTheme.ID, encoded, spec))
    }

    @Test fun aNewKeyStyleOrPhotoIsAChange() {
        assertTrue(CustomThemeSaver.costsAd(PremiumThemeAccess.NOT_ON_PLAN, CustomTheme.ID, encoded, spec.copy(keyStyle = CustomKeyStyle.OUTLINE)))
        assertTrue(CustomThemeSaver.costsAd(PremiumThemeAccess.NOT_ON_PLAN, CustomTheme.ID, encoded, spec.copy(photoId = 5)))
    }

    @Test fun premiumNeverPaysAnAd() {
        assertFalse(CustomThemeSaver.costsAd(PremiumThemeAccess.ALLOWED, "classic_light", "", spec.copy(photoId = 9)))
    }

    // ---------------------------------------------------------------- the verified-reward gate

    @Test fun onlyAVerifiedRewardForTheCustomThemeReleasesTheSave() {
        assertEquals(encoded, CustomThemeSaver.verifiedSpec(RewardedThemeState(unlockedThemeId = CustomTheme.ID), encoded))
        // Every other state of the ad flow stores nothing.
        val notVerified = listOf(
            RewardedThemeState(),
            RewardedThemeState(busy = true, message = "AD_LOADING"),
            RewardedThemeState(busy = true, message = "VERIFYING"),
            RewardedThemeState(error = "AD_UNAVAILABLE"),
            RewardedThemeState(error = "AD_CLOSED_EARLY"),
            RewardedThemeState(error = "REWARD_FAILED"),
            RewardedThemeState(message = "VERIFICATION_PENDING"),
            RewardedThemeState(message = "REWARDED"), // the message alone is not the unlock
            RewardedThemeState(unlockedThemeId = "meskel"), // a reward for another theme
        )
        for (state in notVerified) assertNull("$state", CustomThemeSaver.verifiedSpec(state, encoded))
        assertNull(CustomThemeSaver.verifiedSpec(RewardedThemeState(unlockedThemeId = CustomTheme.ID), null)) // nothing was pending
    }

    // ---------------------------------------------------------------- the write

    private class Store : CustomThemeStore {
        val saved = ArrayList<String>()
        override suspend fun save(encodedSpec: String) { saved += encodedSpec }
    }

    @Test fun aSaveWithoutAPhotoWritesTheSpec() = runBlocking {
        val store = Store()
        val saver = CustomThemeSaver(CustomThemePhotoFiles(folder.newFolder("d"), folder.newFolder("s")), store)
        assertTrue(saver.save(encoded))
        assertEquals(listOf(encoded), store.saved)
    }

    @Test fun aSaveWithAPhotoInstallsThePictureBeforeTheSpec() = runBlocking {
        val stored = folder.newFolder("s")
        val photos = CustomThemePhotoFiles(folder.newFolder("d"), stored)
        val id = photos.saveDraft(Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888))
        val store = object : CustomThemeStore {
            var pictureThereWhenSaved = false
            override suspend fun save(encodedSpec: String) { pictureThereWhenSaved = ThemeBackgrounds.file(stored, id).isFile }
        }
        assertTrue(CustomThemeSaver(photos, store).save(spec.copy(photoId = id).encode()))
        assertTrue("the keyboard must never read a spec whose picture is missing", store.pictureThereWhenSaved)
    }

    @Test fun aMissingPhotoStoresNothing() = runBlocking {
        val store = Store()
        val saver = CustomThemeSaver(CustomThemePhotoFiles(folder.newFolder("d"), folder.newFolder("s")), store)
        assertFalse(saver.save(spec.copy(photoId = 4242).encode()))
        assertTrue(store.saved.isEmpty())
    }
}
