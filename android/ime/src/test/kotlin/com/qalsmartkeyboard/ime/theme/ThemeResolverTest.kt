package com.qalsmartkeyboard.ime.theme

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which theme is drawn for a stored choice and the entitlement: the gating rules. */
class ThemeResolverTest {
    @After fun reset() = ThemeAccessHolder.resetForTest()

    private fun resolve(id: String?, dark: Boolean = false, access: PremiumThemeAccess = PremiumThemeAccess.ALLOWED) =
        ThemeResolver.resolve(id, dark, access)

    @Test fun systemFollowsTheDeviceMode() {
        assertSame(ThemeCatalog.classicLight, resolve("system", dark = false).theme)
        assertSame(ThemeCatalog.classicDark, resolve("system", dark = true).theme)
        assertFalse(resolve("system").lockedFallback)
    }

    @Test fun unknownIdsFallBackToSystem() {
        assertSame(ThemeCatalog.classicDark, resolve("neon_future", dark = true).theme)
        assertSame(ThemeCatalog.classicLight, resolve(null, dark = false).theme)
        assertFalse(resolve("neon_future").lockedFallback)
    }

    @Test fun freeThemesNeverNeedTheEntitlement() {
        for (t in ThemeCatalog.free) {
            for (a in PremiumThemeAccess.entries) {
                val r = resolve(t.id, access = a)
                assertSame(t.id, t, r.theme)
                assertFalse(r.lockedFallback)
            }
        }
    }

    @Test fun entitledShowsThePremiumAndRewardedAdThemes() {
        for (t in ThemeCatalog.premium + ThemeCatalog.rewardedAd) {
            val r = resolve(t.id, access = PremiumThemeAccess.ALLOWED)
            assertSame(t, r.theme)
            assertFalse(r.lockedFallback)
        }
    }

    @Test fun aChosenThemeIsDrawnAsChosenWhateverTheEntitlement() {
        // The ad or the premium account pays for the change, not for the drawing: once a theme is stored it
        // stays on the keyboard, so the resolver never falls back for a known id.
        for (a in PremiumThemeAccess.entries) {
            for (t in ThemeCatalog.all) {
                val r = resolve(t.id, dark = !t.isLight, access = a)
                assertSame("${t.id} / $a", t, r.theme)
                assertFalse(r.lockedFallback)
                assertEquals(t.id, r.requestedId)
            }
        }
    }

    @Test fun aValidCustomSpecResolvesToTheUsersTheme() {
        val spec = CustomThemeSpec(0xFF102030.toInt(), 0xFF203040.toInt(), 0xFF405060.toInt(), 0xFFFFCC00.toInt())
        val r = ThemeResolver.resolve(CustomTheme.ID, false, PremiumThemeAccess.SIGNED_OUT, null, spec.encode())
        assertEquals(CustomTheme.ID, r.theme.id)
        assertEquals(spec.bgTop, r.theme.bgTop)
        assertEquals(spec.accent, r.theme.accent)
        assertFalse(r.lockedFallback) // drawn as chosen: the entitlement prices the change in the picker, never the drawing
        assertEquals(CustomTheme.ID, r.requestedId)
    }

    @Test fun customWithoutASpecResolvesToTheDefaultDesign() {
        // What the gallery's custom card shows before the first customization, incl. on a device that only
        // received the id through sync: never the Classic fallback.
        for (spec in listOf(null, "", "garbage")) {
            val r = ThemeResolver.resolve(CustomTheme.ID, false, PremiumThemeAccess.ALLOWED, null, spec)
            assertEquals("spec: $spec", CustomTheme.ID, r.theme.id)
            assertEquals("spec: $spec", CustomTheme.DEFAULT_SPEC.bgTop, r.theme.bgTop)
            assertFalse(r.lockedFallback)
        }
    }

    @Test fun holderBuildsThePortOnceAndNeedsAFactory() {
        assertNull(ThemeAccessHolder.create())
        var built = 0
        val port = object : ThemeAccess {
            override val premium = PremiumThemeAccess.ALLOWED
            override fun addListener(listener: () -> Unit) = AutoCloseable { }
        }
        ThemeAccessHolder.factory = { built++; port }
        assertSame(port, ThemeAccessHolder.create())
        assertSame(port, ThemeAccessHolder.create())
        assertEquals(1, built)
    }
}
