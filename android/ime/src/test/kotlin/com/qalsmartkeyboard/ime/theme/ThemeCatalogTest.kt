package com.qalsmartkeyboard.ime.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeCatalogTest {
    private val freeNames = listOf("Classic Light", "Classic Dark", "Minimal White", "Midnight", "Forest Green", "Ocean Blue", "Lavender", "Soft Pink")
    private val premiumNames = listOf("Premium Purple", "AMOLED Black", "Emerald", "Sunset", "Aurora", "Elegant Gold", "Modern Gradient")

    @Test fun idsAreUniqueShortAndWellFormed() {
        val ids = ThemeCatalog.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (id in ids) {
            assertTrue(id, id.length in 1..ThemeCatalog.MAX_ID_LENGTH)
            assertTrue(id, Regex("[a-z][a-z0-9_]*").matches(id))
        }
        assertTrue(ThemeCatalog.SYSTEM_ID !in ids)
        assertEquals(ThemeCatalog.all.map { it.name }.toSet().size, ThemeCatalog.all.size)
    }

    @Test fun requiredThemesArePresentInTheirTier() {
        assertEquals(freeNames, ThemeCatalog.free.map { it.name }.take(freeNames.size))
        assertTrue(ThemeCatalog.free.all { it.tier == ThemeTier.FREE && !it.isPremium })
        val premium = ThemeCatalog.premium.map { it.name }
        assertTrue(premium.containsAll(premiumNames))
        assertTrue("3 to 5 more premium themes", premium.size - premiumNames.size in 3..5)
        assertTrue(ThemeCatalog.premium.all { it.isPremium })
        assertEquals(ThemeCatalog.all.size, ThemeCatalog.free.size + ThemeCatalog.premium.size)
    }

    /** ADR 0042: the ids and tiers released before the theme gallery never change (a saved id must keep resolving). */
    @Test fun existingThemesKeepTheirIdsAndTiers() {
        val freeIds = listOf("classic_light", "classic_dark", "minimal_white", "midnight", "forest_green", "ocean_blue", "lavender", "soft_pink")
        val premiumIds = listOf(
            "premium_purple", "amoled_black", "emerald", "sunset", "aurora", "elegant_gold", "modern_gradient",
            "graphite", "desert_sand", "deep_sea", "berry_dusk", "mint_frost",
        )
        for (id in freeIds) assertEquals(id, ThemeTier.FREE, ThemeCatalog.find(id)?.tier)
        for (id in premiumIds) assertEquals(id, ThemeTier.PREMIUM, ThemeCatalog.find(id)?.tier)
        assertEquals(freeIds + premiumIds, ThemeCatalog.all.map { it.id }.take(freeIds.size + premiumIds.size).let { all ->
            all.filter { it in freeIds } + all.filter { it in premiumIds }
        })
    }

    @Test fun newThemesAreFreeVariedAndAboutTwentyStrong() {
        // ADR 0042's original gallery batch; the gradient additions of the later batch come after it.
        val newOnes = ThemeCatalog.all.drop(20).take(20)
        assertEquals(20, newOnes.size)
        assertTrue(newOnes.all { it.tier == ThemeTier.FREE })
        assertTrue("at most 3 gradients", newOnes.count { it.isGradient } in 1..3)
        assertTrue("some borders", newOnes.count { it.hasBorder } >= 2)
        assertTrue(newOnes.any { it.isLight } && newOnes.any { !it.isLight })
        // Visibly different from each other: no two share both the background and the key fill.
        assertEquals(newOnes.size, newOnes.map { it.bgTop to it.key }.toSet().size)
        assertEquals(ThemeCatalog.all.size, ThemeCatalog.all.map { it.bgTop to it.key to it.accent }.toSet().size)
    }

    @Test fun theGradientAdditionsAreFreeAndVaried() {
        val additions = ThemeCatalog.all.drop(40)
        assertEquals(6, additions.size)
        assertTrue(additions.all { it.tier == ThemeTier.FREE && it.isGradient })
        assertTrue(additions.any { it.isLight } && additions.any { !it.isLight })
        assertEquals(additions.size, additions.map { it.bgTop to it.bgBottom }.toSet().size)
    }

    @Test fun everyThemeHasAnExplicitUiName() {
        for (t in ThemeCatalog.all) assertTrue(t.id, ThemeNames.RES.containsKey(t.id))
    }

    @Test fun lookupAndClassicFallback() {
        assertNull(ThemeCatalog.find("system"))
        assertNull(ThemeCatalog.find("nope"))
        assertNull(ThemeCatalog.find(null))
        assertSame(ThemeCatalog.classicLight, ThemeCatalog.find("classic_light"))
        assertSame(ThemeCatalog.classicDark, ThemeCatalog.find("classic_dark"))
        assertSame(ThemeCatalog.classicLight, ThemeCatalog.classic(true))
        assertSame(ThemeCatalog.classicDark, ThemeCatalog.classic(false))
        assertTrue(ThemeCatalog.classicLight.isLight && !ThemeCatalog.classicDark.isLight)
        assertNotNull(ThemeCatalog.find("amoled_black"))
    }

    /** U0.4: the two classics take the design-token palette (docs/specs/design-tokens-2026-12.md) and the violet accent. */
    @Test fun classicThemesTakeTheRedesignPaletteAndVioletAccent() {
        val l = ThemeCatalog.classicLight
        assertEquals(0xFFECEDF2.toInt(), l.bgTop)
        assertEquals(l.bgTop, l.bgBottom)
        assertEquals(0xFFFFFFFF.toInt(), l.key)
        assertEquals(0xFFD3D5DF.toInt(), l.special)
        assertEquals(0xFF6B3FE6.toInt(), l.accent)
        assertEquals(0xFFFFFFFF.toInt(), l.onAccent)
        assertEquals(0xFF6B3FE6.toInt(), l.accentText)
        assertEquals(0xFF1A1A20.toInt(), l.keyText)
        assertEquals(8f, l.cornerRadiusDp, 0f)
        val d = ThemeCatalog.classicDark
        assertEquals(0xFF121216.toInt(), d.bgTop)
        assertEquals(d.bgTop, d.bgBottom)
        assertEquals(0xFF2C2D37.toInt(), d.key)
        assertEquals(0xFF3E3F4B.toInt(), d.special)
        assertEquals(0xFF5B5D6D.toInt(), d.pressed)
        assertEquals(0xFF7F56F5.toInt(), d.accent)
        assertEquals(0xFFFFFFFF.toInt(), d.onAccent)
        assertEquals(0xFFF4F4F8.toInt(), d.keyText)
        assertEquals(8f, d.cornerRadiusDp, 0f)
        for (t in listOf(l, d)) {
            assertEquals(t.id, t.bgTop, t.stripBg)
            assertEquals(t.id, t.keyText, t.stripText)
            assertTrue(t.id, t.hasShadow && (t.shadow ushr 24) == 0xFF)
            assertEquals(t.id, ThemeTier.FREE, t.tier)
        }
        // The old green accents are gone from the classics.
        assertTrue(listOf(l, d).none { it.accent == 0xFF2E7D32.toInt() || it.accentText == 0xFF66BB6A.toInt() })
        // The dark accent label reads on the board too (WCAG 4.5:1), not only on keys.
        assertTrue(Wcag.contrast(d.accentText, d.bgTop) >= 4.5)
        assertTrue(Wcag.contrast(l.accentText, l.bgTop) >= 4.5)
    }

    /** U0.4: only the two classics changed. Every other theme keeps its own palette and the shared builder rules. */
    @Test fun otherThemesKeepTheirOwnPalettesAndBuilderRules() {
        val others = ThemeCatalog.all.filter { it.id != "classic_light" && it.id != "classic_dark" }
        for (t in others) {
            assertEquals(t.id, t.special, t.stripDivider)
            assertEquals(t.id, t.key, t.popupBg)
            assertEquals(t.id, t.keyText, t.popupText)
            assertEquals(t.id, t.pressed, t.popupBorder)
            if (t.hasShadow) assertEquals(t.id, 0x55, t.shadow ushr 24)
        }
        fun theme(id: String) = ThemeCatalog.find(id)!!
        assertEquals(0xFFFFFFFF.toInt(), theme("minimal_white").bgTop)
        assertEquals(0xFF202124.toInt(), theme("minimal_white").accent)
        assertEquals(8f, theme("minimal_white").cornerRadiusDp, 0f)
        assertEquals(0xFF0F1626.toInt(), theme("midnight").bgTop)
        assertEquals(0xFF5B8DEF.toInt(), theme("midnight").accent)
        assertEquals(7f, theme("midnight").cornerRadiusDp, 0f)
        assertEquals(0xFF15251B.toInt(), theme("forest_green").bgTop)
        assertEquals(0xFF43A047.toInt(), theme("forest_green").accent)
        assertEquals(0xFF5E35B1.toInt(), theme("lavender").accent)
        assertEquals(0xFF1565C0.toInt(), theme("ocean_blue").accent)
        assertEquals(0xFFE4F2D8.toInt(), theme("meadow").bgTop)
        assertEquals(0xFF3E6B1E.toInt(), theme("meadow").accent)
    }

    @Test fun shapesAreSane() {
        for (t in ThemeCatalog.all) {
            assertTrue(t.id, t.cornerRadiusDp in 4f..14f)
            assertEquals(t.id, t.hasBorder, t.borderWidthDp > 0f)
            assertEquals(t.id, t.hasShadow, t.shadowDyDp > 0f)
            assertEquals(t.id, 0xFF, t.bgTop ushr 24)
            assertEquals(t.id, 0xFF, t.key ushr 24)
        }
    }
}
