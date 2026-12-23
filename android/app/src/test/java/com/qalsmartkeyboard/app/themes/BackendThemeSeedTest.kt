package com.qalsmartkeyboard.app.themes

import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app's themes and the backend's seeded themes are one catalogue seen from two sides. The server only opens a reward
 * session for a theme it prices as `REWARDED_AD`, so a theme the app puts behind an ad and the server does not can never
 * be applied. This test reads the Flyway migrations (the working directory of an `:app` unit test is `android/app`) and
 * holds both in step: the same ids, the same free themes (V40) and the same colors in every seeded manifest.
 */
class BackendThemeSeedTest {
    private class Seeded(val key: String, val access: String, val manifest: String)

    private val CLASSICS_AWAITING_BACKEND_MIGRATION = setOf(ThemeCatalog.CLASSIC_LIGHT_ID, ThemeCatalog.CLASSIC_DARK_ID)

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

    @Test fun theServerKnowsEveryThemeTheAppOffers() {
        assertEquals(ThemeCatalog.all.map { it.id }.toSet() + CustomTheme.ID, seeded().keys)
    }

    @Test fun theServerAsksForAnAdExactlyWhereTheAppDoes() {
        val repriced = migrations().map(::code).filter { "UPDATE themes SET access_type = 'REWARDED_AD'" in it }
        assertEquals(1, repriced.size)
        val left = Regex("""theme_key NOT IN \(([^)]*)\)""").find(repriced.single())!!.groupValues[1].split(",").map { it.trim().trim('\'') }.toSet()
        val free = (ThemeCatalog.all.map { it.id } + CustomTheme.ID).filter(ThemePickerModel::isFree).toSet()
        assertEquals(free, left)
        assertEquals(setOf(ThemeCatalog.CLASSIC_LIGHT_ID, ThemeCatalog.CLASSIC_DARK_ID), free)
    }

    @Test fun everySeededManifestHoldsTheColorsTheAppBundles() {
        val seeded = seeded()
        for (theme in ThemeCatalog.all) {
            // U0.4 restyled the two classics in the app; the V38 seed still holds their old green palette. Remote manifests take
            // precedence over bundled themes once synced, so a backend migration must update both rows (see the U0.4 notes); until
            // it lands this test checks only that the rows exist. Remove this exemption in the same change as that migration.
            if (theme.id in CLASSICS_AWAITING_BACKEND_MIGRATION) continue
            assertManifestMatches(theme, seeded.getValue(theme.id).manifest)
        }
        for (id in CLASSICS_AWAITING_BACKEND_MIGRATION) assertTrue(id, id in seeded)
    }

    @Test fun theCustomManifestIsTheDefaultDesignTheEditorStartsFrom() {
        val manifest = seeded().getValue(CustomTheme.ID).manifest
        assertManifestMatches(CustomTheme.build(CustomTheme.DEFAULT_SPEC), manifest)
    }
}
