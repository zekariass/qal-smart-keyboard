package com.qalsmartkeyboard.app.themes

import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app's theme tiers and the backend's seeded themes are one catalogue seen from two sides: the server only opens
 * a reward session for a `REWARDED_AD` theme with a reward config, and prices Premium themes by `PREMIUM`. This test
 * reads the Flyway migrations (the working directory of an `:app` unit test is `android/app`) and holds the two in
 * step: the same ids per tier, and the same colors in every seeded manifest (V38 for the original 40 themes, V40 for
 * the six gradients and `custom`).
 */
class BackendThemeSeedTest {
    private class Seeded(val key: String, val access: String, val manifest: String)

    private val migrationDir = File("../../backend/src/main/resources/db/migration")

    private fun migrations(): List<File> {
        assertTrue("migrations not found at ${migrationDir.absolutePath}", migrationDir.isDirectory)
        return migrationDir.listFiles { f -> f.name.matches(Regex("V\\d+__.*\\.sql")) }!!
            .sortedBy { it.name.substringBefore("__").drop(1).toInt() }
    }

    /** The theme rows the migrations insert, last write wins (a later migration cannot insert the same key: ON CONFLICT DO NOTHING). */
    private fun seeded(): Map<String, Seeded> {
        val row = Regex("""\('([a-z][a-z0-9_]*)', '[^']*', (?:NULL|'[^']*'), '(\{.*?\})'::jsonb, \d+, '(FREE|PREMIUM|REWARDED_AD)', 'PUBLISHED'""")
        val out = LinkedHashMap<String, Seeded>()
        for (file in migrations()) {
            for (m in row.findAll(file.readText())) out.putIfAbsent(m.groupValues[1], Seeded(m.groupValues[1], m.groupValues[3], m.groupValues[2]))
        }
        return out
    }

    /** The migration's statements: its `--` comment lines (which may quote SQL) are not code. */
    private fun code(file: File): String = file.readLines().filter { !it.trimStart().startsWith("--") }.joinToString("\n")

    private fun argb(v: Int) = "%08X".format(v.toLong() and 0xFFFFFFFFL)

    private fun colorsOf(t: KeyboardTheme): Map<String, String> = linkedMapOf(
        "bgTop" to argb(t.bgTop), "bgBottom" to argb(t.bgBottom), "key" to argb(t.key), "special" to argb(t.special),
        "pressed" to argb(t.pressed), "accent" to argb(t.accent), "onAccent" to argb(t.onAccent), "accentText" to argb(t.accentText),
        "keyText" to argb(t.keyText), "specialText" to argb(t.specialText), "hintText" to argb(t.hintText), "border" to argb(t.border),
        "shadow" to argb(t.shadow), "stripBg" to argb(t.stripBg), "stripText" to argb(t.stripText), "stripDivider" to argb(t.stripDivider),
        "warn" to argb(t.warn), "popupBg" to argb(t.popupBg), "popupText" to argb(t.popupText), "popupBorder" to argb(t.popupBorder),
    )

    private fun assertManifestMatches(theme: KeyboardTheme, manifest: String) {
        val colors = Regex(""""(\w+)":"([0-9A-Fa-f]{8})"""").findAll(manifest).associate { it.groupValues[1] to it.groupValues[2].uppercase() }
        assertEquals("${theme.id}: color tokens", colorsOf(theme), colors.filterKeys { it in colorsOf(theme).keys })
        assertEquals("${theme.id}: isLight", theme.isLight, Regex(""""isLight":(true|false)""").find(manifest)!!.groupValues[1].toBoolean())
        val dims = Regex(""""(borderWidthDp|shadowDyDp|cornerRadiusDp)":([0-9.]+)""").findAll(manifest).associate { it.groupValues[1] to it.groupValues[2].toFloat() }
        assertEquals("${theme.id}: borderWidthDp", theme.borderWidthDp, dims.getValue("borderWidthDp"), 0f)
        assertEquals("${theme.id}: shadowDyDp", theme.shadowDyDp, dims.getValue("shadowDyDp"), 0f)
        assertEquals("${theme.id}: cornerRadiusDp", theme.cornerRadiusDp, dims.getValue("cornerRadiusDp"), 0f)
    }

    @Test fun theBackendSeedsTheSameIdsPerTierAsTheApp() {
        val seeded = seeded().values
        fun idsOf(access: String) = seeded.filter { it.access == access }.map { it.key }.toSet()
        assertEquals("FREE", ThemeCatalog.free.map { it.id }.toSet(), idsOf("FREE"))
        assertEquals("PREMIUM", ThemeCatalog.premium.map { it.id }.toSet(), idsOf("PREMIUM"))
        // `custom` is a reward target only (the user's own colors), not a catalogue card.
        assertEquals("REWARDED_AD", ThemeCatalog.rewardedAd.map { it.id }.toSet() + CustomTheme.ID, idsOf("REWARDED_AD"))
        assertEquals(ThemeCatalog.all.size + 1, seeded.size)
    }

    @Test fun theAppsTierOfEveryBundledThemeIsTheSeededAccessType() {
        val seeded = seeded()
        for (theme in ThemeCatalog.all) assertEquals(theme.id, theme.tier.name, seeded.getValue(theme.id).access)
        assertEquals(CustomTheme.DEFAULT_TIER.name, seeded.getValue(CustomTheme.ID).access)
    }

    @Test fun everySeededManifestHoldsTheColorsTheAppBundles() {
        val seeded = seeded()
        for (theme in ThemeCatalog.all) assertManifestMatches(theme, seeded.getValue(theme.id).manifest)
    }

    @Test fun theCustomManifestIsTheDefaultDesignTheEditorStartsFrom() {
        val manifest = seeded().getValue(CustomTheme.ID).manifest
        assertManifestMatches(CustomTheme.build(CustomTheme.DEFAULT_SPEC), manifest)
    }

    @Test fun everyRewardedThemeGetsARewardConfigThatShipsOff() {
        val adIds = ThemeCatalog.rewardedAd.map { it.id } + CustomTheme.ID
        val withConfig = migrations().map { code(it) }.filter { "INSERT INTO theme_reward_configs" in it }
        assertEquals("exactly one migration seeds the reward configs", 1, withConfig.size)
        val sql = withConfig.single()
        val listed = Regex("""theme_key IN \(([^)]*)\)""").find(sql)!!.groupValues[1].split(",").map { it.trim().trim('\'') }
        assertEquals(adIds, listed)
        // Off by default, no ad unit: real ad units are operator configuration (like every V38 advertising control).
        assertTrue(Regex("""SELECT id, FALSE, NULL::uuid, 'TEMPORARY', 86400, TRUE, 3, 0""").containsMatchIn(sql))
        assertFalse("no migration may enable a reward", Regex("""theme_reward_configs[^;]*enabled\s*=\s*TRUE""", RegexOption.IGNORE_CASE).containsMatchIn(sql))
    }

    @Test fun noMigrationRetiersASeededThemeBehindTheSeedsBack() {
        // The test reads INSERT rows only; an UPDATE of a theme's tier would make them stale.
        for (file in migrations()) {
            assertFalse(file.name, Regex("""UPDATE\s+themes\s+SET[^;]*access_type""", RegexOption.IGNORE_CASE).containsMatchIn(code(file)))
        }
    }
}
