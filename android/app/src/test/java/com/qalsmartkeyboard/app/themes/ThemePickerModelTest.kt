package com.qalsmartkeyboard.app.themes

import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import com.qalsmartkeyboard.ime.theme.RemoteThemeParser
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeTier
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The picker's rules on the JVM (Robolectric only for the remote manifest parser's `org.json`): who pays what for a theme change. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePickerModelTest {
    private class FakeStore : ThemeStore {
        val saved = ArrayList<String>()
        override suspend fun set(id: String) { saved += id }
    }

    private val store = FakeStore()
    private val model = ThemePickerModel(store)

    @Test fun previewNeverApplies() {
        model.showPreview("midnight")
        assertEquals("midnight", model.previewId)
        model.showPreview("aurora")
        model.showPreview(ThemeCatalog.SYSTEM_ID)
        model.closePreview()
        assertNull(model.previewId)
        assertTrue("preview must not write the setting", store.saved.isEmpty())
    }

    @Test fun unknownIdsCannotBePreviewedOrApplied() = runBlocking {
        model.showPreview("neon_future")
        assertNull(model.previewId)
        assertEquals(ApplyResult.UNKNOWN, model.apply("neon_future", PremiumThemeAccess.ALLOWED))
        assertTrue(store.saved.isEmpty())
        assertNull(ThemePickerModel(store, initialPreview = "neon_future").previewId)
        assertEquals("amoled_black", ThemePickerModel(store, initialPreview = "amoled_black").previewId)
    }

    private val unentitled = listOf(PremiumThemeAccess.SIGNED_OUT, PremiumThemeAccess.NOT_ON_PLAN, PremiumThemeAccess.NEEDS_CHECK)

    private val adThemeIds = listOf("twilight", "crimson_night", "espresso", "golden_hour", "arctic", "meadow")

    @After fun clearRemoteThemes() = RemoteThemeCatalog.clear()

    private fun remote(id: String, tier: String, rewardEnabled: Boolean = true) {
        val theme = RemoteThemeParser.parse(id, id, tier, MANIFEST, rewardPermanent = false, rewardDurationSeconds = 86_400, rewardEnabled = rewardEnabled)
            ?: error("test manifest rejected")
        RemoteThemeCatalog.replace(RemoteThemeCatalog.all.filter { it.id != id } + theme)
    }

    @Test fun everyFreeThemeAppliesWithoutAnAdForAnyAccount() = runBlocking {
        val free = listOf(ThemeCatalog.SYSTEM_ID) + ThemeCatalog.free.map { it.id }
        assertEquals("28 bundled themes are free (V38) plus System", 29, free.size)
        for (id in free) {
            assertTrue("$id must be free", ThemePickerModel.isFree(id))
            for (access in PremiumThemeAccess.entries) {
                assertFalse("$id / $access", ThemePickerModel.isAdGated(id, access))
                assertFalse("$id / $access", ThemePickerModel.isPremiumLocked(id, access))
                assertTrue("$id / $access", model.canApply(id, access))
                assertEquals("$id / $access", ApplyResult.APPLIED, model.apply(id, access))
            }
        }
        assertEquals(free.size * PremiumThemeAccess.entries.size, store.saved.size)
    }

    @Test fun theClassicsAreFreeEvenIfTheBackendSaysOtherwise() = runBlocking {
        remote(ThemeCatalog.CLASSIC_DARK_ID, "PREMIUM")
        remote(ThemeCatalog.CLASSIC_LIGHT_ID, "REWARDED_AD")
        for (id in listOf(ThemeCatalog.CLASSIC_LIGHT_ID, ThemeCatalog.CLASSIC_DARK_ID)) {
            for (access in unentitled) assertEquals(ApplyResult.APPLIED, model.apply(id, access))
        }
    }

    @Test fun everyBundledPremiumThemeNeedsPremiumNotAnAd() = runBlocking {
        val premium = ThemeCatalog.premium.map { it.id }
        assertEquals(12, premium.size)
        for (id in premium) {
            for (access in unentitled) {
                assertTrue("$id / $access", ThemePickerModel.isPremiumLocked(id, access))
                assertFalse("$id / $access is not an ad theme", ThemePickerModel.isAdGated(id, access))
                assertFalse(model.canApply(id, access))
                assertEquals("$id / $access", ApplyResult.NEEDS_PREMIUM, model.apply(id, access))
                assertEquals("an ad never pays for a Premium theme", ApplyResult.NEEDS_PREMIUM, model.apply(id, access, rewarded = true))
            }
        }
        assertTrue("nothing is stored while Premium is owed", store.saved.isEmpty())
    }

    @Test fun theSixGradientsAndTheCustomThemeNeedOneAd() = runBlocking {
        assertEquals(adThemeIds, ThemeCatalog.rewardedAd.map { it.id })
        for (id in adThemeIds + CustomTheme.ID) {
            for (access in unentitled) {
                assertTrue("$id / $access must be ad-gated", ThemePickerModel.isAdGated(id, access))
                assertFalse(ThemePickerModel.isPremiumLocked(id, access))
                assertFalse(model.canApply(id, access))
                assertEquals("$id / $access", ApplyResult.NEEDS_AD, model.apply(id, access))
            }
        }
        assertTrue("nothing is stored while the ad is owed", store.saved.isEmpty())
    }

    @Test fun premiumAppliesEveryThemeDirectlyAndNeverWatchesAds() = runBlocking {
        val ids = listOf("midnight", "aurora", "twilight", "meadow", CustomTheme.ID)
        for (id in ids) {
            assertFalse(ThemePickerModel.isAdGated(id, PremiumThemeAccess.ALLOWED))
            assertFalse(ThemePickerModel.isPremiumLocked(id, PremiumThemeAccess.ALLOWED))
            assertTrue(model.canApply(id, PremiumThemeAccess.ALLOWED))
            assertEquals(ApplyResult.APPLIED, model.apply(id, PremiumThemeAccess.ALLOWED))
        }
        assertEquals(ids, store.saved)
    }

    @Test fun aVerifiedRewardPaysForExactlyOneChange() = runBlocking {
        // The rewarded flow applies with rewarded = true after the backend verifies: the gate is satisfied
        // for that one apply, not owned forever — the next change is ad-gated again.
        assertEquals(ApplyResult.APPLIED, model.apply("twilight", PremiumThemeAccess.NOT_ON_PLAN, rewarded = true))
        assertEquals(listOf("twilight"), store.saved)
        assertEquals(ApplyResult.NEEDS_AD, model.apply("twilight", PremiumThemeAccess.NOT_ON_PLAN, rewarded = false))
        assertEquals(ApplyResult.NEEDS_AD, model.apply("meadow", PremiumThemeAccess.NOT_ON_PLAN))
        assertEquals(1, store.saved.size)
    }

    @Test fun aRemoteTierOverridesTheBundledOne() = runBlocking {
        // The operator makes a bundled free theme an ad theme, a Premium one free, and an ad one Premium.
        remote("midnight", "REWARDED_AD")
        remote("aurora", "FREE")
        remote("twilight", "PREMIUM")
        assertEquals(ThemeTier.REWARDED_AD, ThemePickerModel.tierOf("midnight"))
        assertEquals(ApplyResult.NEEDS_AD, model.apply("midnight", PremiumThemeAccess.NOT_ON_PLAN))
        assertEquals(ThemeTier.FREE, ThemePickerModel.tierOf("aurora"))
        assertEquals(ApplyResult.APPLIED, model.apply("aurora", PremiumThemeAccess.SIGNED_OUT))
        assertEquals(ThemeTier.PREMIUM, ThemePickerModel.tierOf("twilight"))
        assertEquals(ApplyResult.NEEDS_PREMIUM, model.apply("twilight", PremiumThemeAccess.NOT_ON_PLAN))
        assertEquals(listOf("aurora"), store.saved)
        RemoteThemeCatalog.clear()
        assertEquals(ThemeTier.FREE, ThemePickerModel.tierOf("midnight")) // the bundled tier again
        assertEquals(ThemeTier.PREMIUM, ThemePickerModel.tierOf("aurora"))
        assertEquals(ThemeTier.REWARDED_AD, ThemePickerModel.tierOf("twilight"))
    }

    @Test fun aThemeOnlyTheBackendKnowsFollowsItsRemoteTier() = runBlocking {
        remote("it_remote_free", "FREE")
        remote("it_remote_premium", "PREMIUM")
        remote("it_remote_ad", "REWARDED_AD")
        assertEquals(ApplyResult.APPLIED, model.apply("it_remote_free", PremiumThemeAccess.NOT_ON_PLAN))
        assertEquals(ApplyResult.NEEDS_PREMIUM, model.apply("it_remote_premium", PremiumThemeAccess.NOT_ON_PLAN))
        assertEquals(ApplyResult.NEEDS_AD, model.apply("it_remote_ad", PremiumThemeAccess.NOT_ON_PLAN))
    }

    @Test fun theCustomThemeIsAnAdThemeUnlessTheBackendSaysOtherwise() = runBlocking {
        assertEquals(ThemeTier.REWARDED_AD, ThemePickerModel.tierOf(CustomTheme.ID))
        remote(CustomTheme.ID, "FREE")
        assertEquals(ThemeTier.FREE, ThemePickerModel.tierOf(CustomTheme.ID))
        assertEquals(ApplyResult.APPLIED, model.apply(CustomTheme.ID, PremiumThemeAccess.SIGNED_OUT))
        remote(CustomTheme.ID, "PREMIUM")
        assertEquals(ApplyResult.NEEDS_PREMIUM, model.apply(CustomTheme.ID, PremiumThemeAccess.NOT_ON_PLAN))
        // A backend row keyed custom is a reward target only: it never becomes a card or the drawn design.
        assertFalse(ThemePickerModel.themes().any { it.id == CustomTheme.ID })
        assertNull(ThemePickerModel.findTheme(CustomTheme.ID))
    }

    @Test fun theEditorsApplyFollowsTheSameRule() {
        for (access in unentitled) {
            assertEquals(CustomApply.WATCH_AD, ThemePickerModel.customApplyAction(access, changesLook = true))
            assertEquals("re-applying the identical design changes nothing", CustomApply.SAVE, ThemePickerModel.customApplyAction(access, changesLook = false))
        }
        assertEquals(CustomApply.SAVE, ThemePickerModel.customApplyAction(PremiumThemeAccess.ALLOWED, changesLook = true))

        remote(CustomTheme.ID, "REWARDED_AD", rewardEnabled = false)
        assertEquals(CustomApply.AD_UNAVAILABLE, ThemePickerModel.customApplyAction(PremiumThemeAccess.NOT_ON_PLAN, changesLook = true))
        assertEquals("Premium never needs the ad", CustomApply.SAVE, ThemePickerModel.customApplyAction(PremiumThemeAccess.ALLOWED, changesLook = true))

        remote(CustomTheme.ID, "PREMIUM")
        assertEquals(CustomApply.UNLOCK, ThemePickerModel.customApplyAction(PremiumThemeAccess.SIGNED_OUT, changesLook = true))
        remote(CustomTheme.ID, "FREE")
        assertEquals(CustomApply.SAVE, ThemePickerModel.customApplyAction(PremiumThemeAccess.SIGNED_OUT, changesLook = true))
    }

    @Test fun anAdKnownToBeOffIsReportedOnlyFromABackendRow() {
        assertFalse("nothing is known without a backend row: the ad is attempted", ThemePickerModel.adKnownUnavailable("twilight"))
        remote("twilight", "REWARDED_AD", rewardEnabled = false)
        assertTrue(ThemePickerModel.adKnownUnavailable("twilight"))
        remote("twilight", "REWARDED_AD", rewardEnabled = true)
        assertFalse(ThemePickerModel.adKnownUnavailable("twilight"))
    }

    @Test fun theCustomCardNeedsNoSpecToPreview() {
        // Before the first customization the card shows the default design, exactly what the keyboard would draw.
        val card = ThemePickerModel.previewTheme("custom", systemDark = false)
        assertEquals("custom", card.id)
        assertEquals(CustomTheme.DEFAULT_SPEC.bgTop, card.bgTop)
        val spec = CustomThemeSpec(0xFF102030.toInt(), 0xFF102030.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt())
        val mine = CustomTheme.build(spec)
        assertSame(mine, ThemePickerModel.previewTheme("custom", systemDark = false, customTheme = mine))
        assertEquals(0xFFFFFFFF.toInt(), ThemePickerModel.previewTheme("custom", systemDark = false, customTheme = mine).key)
    }

    @Test fun systemPreviewFollowsTheDeviceMode() {
        assertSame(ThemeCatalog.classicLight, ThemePickerModel.previewTheme("system", systemDark = false))
        assertSame(ThemeCatalog.classicDark, ThemePickerModel.previewTheme("system", systemDark = true))
        assertSame(ThemeCatalog.find("midnight"), ThemePickerModel.previewTheme("midnight", systemDark = false))
    }

    private companion object {
        const val MANIFEST = """
            {"schemaVersion":1,"tokens":{
              "isLight":false,"bgTop":"FF112233","bgBottom":"FF102030","key":"FF334455","special":"FF223344","pressed":"FF556677",
              "accent":"FF778899","onAccent":"FFFFFFFF","accentText":"FF778899","keyText":"FFE0E0E0","specialText":"FFE0E0E0",
              "hintText":"FFAAAAAA","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":7,
              "stripBg":"FF112233","stripText":"FFE0E0E0","stripDivider":"FF223344","warn":"FFFFAA00","popupBg":"FF334455",
              "popupText":"FFFFFFFF","popupBorder":"FF556677"
            }}
        """
    }
}
