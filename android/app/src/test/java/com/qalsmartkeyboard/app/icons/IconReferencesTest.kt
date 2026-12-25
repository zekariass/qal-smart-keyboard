package com.qalsmartkeyboard.app.icons

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U0.5: the app's `ic_settings_*` / `ic_pw_*` drawables were replaced by the keyboard module's `zk_ic_*` set where one
 * matched. No source or resource file may name a drawable that no longer exists, in the app or in `:ime`.
 */
class IconReferencesTest {
    private fun drawableNames(module: String) = File("$module/src/main/res").walkTopDown()
        .filter { it.isFile && it.parentFile.name.startsWith("drawable") }.map { it.nameWithoutExtension }.toSet()

    /** The file without its block comments (KDoc may name a drawable as an example). */
    private fun code(f: File) = f.readText().replace(Regex("""/\*[\s\S]*?\*/"""), "")

    private val appDrawables = drawableNames(".")
    private val imeDrawables = drawableNames("../ime")

    @Test
    fun everyDrawableReferenceInTheAppResolves() {
        val ref = Regex("""(\bImeR|\bcom\.qalsmartkeyboard\.ime\.R|\bR)\.drawable\.([a-z0-9_]+)|@drawable/([a-z0-9_]+)""")
        File("src/main").walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }.forEach { f ->
            for (m in ref.findAll(code(f))) {
                val owner = m.groupValues[1]
                val name = m.groupValues[2].ifEmpty { m.groupValues[3] }
                val known = if (owner.startsWith("Ime") || owner.startsWith("com.")) imeDrawables else appDrawables + imeDrawables
                assertTrue("${f.path} references drawable $name, which does not exist", name in known)
            }
        }
    }

    @Test
    fun theReplacedIconsAreGoneAndTheKeptOnesRemain() {
        val kept = setOf("ic_settings_build", "ic_settings_tune", "ic_pw_coins", "ic_pw_infinity", "ic_pw_layers", "ic_pw_play", "ic_pw_restore")
        val old = appDrawables.filter { it.startsWith("ic_settings_") || it.startsWith("ic_pw_") }.toSet()
        assertTrue("replaced icons are back or kept ones are gone: $old", old == kept)
        assertTrue(imeDrawables.count { it.startsWith("zk_ic_") } == 68)
    }
}
