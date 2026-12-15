package com.qalsmartkeyboard.app.themes

import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun onlyTheClassicsAndSystemAreFreeForEveryone() = runBlocking {
        for (id in listOf(ThemeCatalog.SYSTEM_ID, ThemeCatalog.CLASSIC_LIGHT_ID, ThemeCatalog.CLASSIC_DARK_ID)) {
            assertTrue("$id must be free", ThemePickerModel.isFree(id))
            for (access in PremiumThemeAccess.entries) {
                assertTrue(model.canApply(id, access))
                assertEquals(ApplyResult.APPLIED, model.apply(id, access))
            }
        }
        assertFalse(ThemePickerModel.isFree("forest_green"))
        assertFalse(ThemePickerModel.isFree("custom"))
    }

    @Test fun everyOtherThemeChangeNeedsAnAdWithoutPremium() = runBlocking {
        for (id in listOf("forest_green", "aurora", "twilight", "custom")) {
            for (access in listOf(PremiumThemeAccess.SIGNED_OUT, PremiumThemeAccess.NOT_ON_PLAN, PremiumThemeAccess.NEEDS_CHECK)) {
                assertTrue("$id must be ad-gated for $access", ThemePickerModel.isAdGated(id, access))
                assertFalse(model.canApply(id, access))
                assertEquals(ApplyResult.NEEDS_AD, model.apply(id, access))
            }
        }
        assertTrue("nothing is stored while the ad is owed", store.saved.isEmpty())
    }

    @Test fun premiumNeverWatchesAds() = runBlocking {
        for (id in listOf("forest_green", "aurora", "twilight", "custom")) {
            assertFalse(ThemePickerModel.isAdGated(id, PremiumThemeAccess.ALLOWED))
            assertTrue(model.canApply(id, PremiumThemeAccess.ALLOWED))
            assertEquals(ApplyResult.APPLIED, model.apply(id, PremiumThemeAccess.ALLOWED))
        }
        assertEquals(listOf("forest_green", "aurora", "twilight", "custom"), store.saved)
    }

    @Test fun aVerifiedRewardPaysForExactlyOneChange() = runBlocking {
        // The rewarded flow applies with rewarded = true after the backend verifies: the gate is satisfied
        // for that one apply, not owned forever — the next change is ad-gated again.
        assertEquals(ApplyResult.APPLIED, model.apply("midnight", PremiumThemeAccess.NOT_ON_PLAN, rewarded = true))
        assertEquals(listOf("midnight"), store.saved)
        assertEquals(ApplyResult.NEEDS_AD, model.apply("midnight", PremiumThemeAccess.NOT_ON_PLAN, rewarded = false))
        assertEquals(ApplyResult.NEEDS_AD, model.apply("forest_green", PremiumThemeAccess.NOT_ON_PLAN))
        assertEquals(1, store.saved.size)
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
}
