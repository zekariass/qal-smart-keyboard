package com.qalsmartkeyboard.ime.toolbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.qalsmartkeyboard.ime.ai.AiAssistAction
import com.qalsmartkeyboard.ime.ai.AiIcons
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The icon set (ADR 0053, U0.5): every [ToolIcon] (so every [Tool] and every [AiIcons] entry) is either one of the
 * `zk_ic_*` vector drawables or an explicitly kept hand-built glyph, the drawables exist, they take the caller's colour,
 * and no source file points at a drawable that is gone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real pixels: the tint test reads them back
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class ToolIconsTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val resDir = File("src/main/res/drawable")

    @Test
    fun everyIconIsInExactlyOneOfTheVectorMapAndTheKeptList() {
        for (icon in ToolIcon.entries) {
            val vector = icon in ToolIcons.VECTORS
            val legacy = icon in ToolIcons.LEGACY
            assertTrue("$icon is in neither ToolIcons.VECTORS nor ToolIcons.LEGACY", vector || legacy)
            assertFalse("$icon is in both ToolIcons.VECTORS and ToolIcons.LEGACY", vector && legacy)
        }
    }

    @Test
    fun everyToolAndAiIconResolvesToAGlyph() {
        for (tool in Tool.entries) assertTrue("${tool.name} has no glyph", tool.icon in ToolIcons.VECTORS || tool.icon in ToolIcons.LEGACY)
        val ai = listOf(
            AiIcons.TRANSLATE, AiIcons.EXPLAIN, AiIcons.GRAMMAR, AiIcons.REWRITE, AiIcons.PROFESSIONAL, AiIcons.SIMPLIFY, AiIcons.REPLY,
            AiIcons.SUMMARIZE, AiIcons.FORMAT, AiIcons.PASTE, AiIcons.COPY, AiIcons.EMAIL, AiIcons.REFRESH, AiIcons.BACK, AiIcons.SWAP,
            AiIcons.INSERT, AiIcons.CLOSE, AiIcons.OPEN, AiIcons.LOCK, AiIcons.ASSIST, AiIcons.EDIT, AiIcons.KEYBOARD, AiIcons.CHECK,
        ) + AiAssistAction.entries.map { AiIcons.of(it) }
        for (icon in ai) assertTrue("$icon has no glyph", icon in ToolIcons.VECTORS || icon in ToolIcons.LEGACY)
    }

    @Test
    fun everyMappedDrawableIsAZkIconFileInTheImeModule() {
        for ((icon, id) in ToolIcons.VECTORS) {
            val name = ctx.resources.getResourceEntryName(id)
            assertTrue("$icon maps to $name, not a zk_ic_ drawable", name.startsWith("zk_ic_"))
            assertTrue("$name.xml is missing from ${resDir.absolutePath}", File(resDir, "$name.xml").isFile)
        }
    }

    @Test
    fun everyZkIconFileIsAValidLucideVectorOnA24Grid() {
        val files = resDir.listFiles { f -> f.name.startsWith("zk_ic_") && f.name.endsWith(".xml") }!!
        assertEquals("the set has 68 icons", 68, files.size)
        for (f in files) {
            val text = f.readText()
            assertTrue("${f.name}: 24 dp viewport", text.contains("android:viewportWidth=\"24\"") && text.contains("android:viewportHeight=\"24\""))
            assertTrue("${f.name}: licence header", text.contains("Paths from Lucide (ISC licence)"))
            assertTrue("${f.name}: a path", text.contains("android:pathData="))
        }
    }

    @Test
    fun everyIconDrawsInTheCallersColourAndNothingElse() {
        val size = 96
        val color = Color.rgb(0x6B, 0x3F, 0xE6)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (icon in ToolIcon.entries) {
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            ToolIcons.draw(ctx, Canvas(bitmap), icon, size / 2f, size / 2f, size.toFloat(), color, paint)
            var opaque = 0
            var visible = 0
            var sample = 0
            for (y in 0 until size) for (x in 0 until size) {
                val p = bitmap.getPixel(x, y)
                if (Color.alpha(p) > 0) { visible++; sample = p }
                if (Color.alpha(p) == 255) {
                    opaque++
                    // Native rendering may round one channel by a step when it un-premultiplies.
                    val off = maxOf(
                        Math.abs(Color.red(p) - Color.red(color)), Math.abs(Color.green(p) - Color.green(color)), Math.abs(Color.blue(p) - Color.blue(color)),
                    )
                    assertTrue("$icon: a solid pixel is not the tint colour (off by $off)", off <= 2)
                }
            }
            assertTrue("$icon drew nothing (visible=$visible, last=${Integer.toHexString(sample)})", opaque > 20)
        }
    }

    @Test
    fun vectorsReadTheirOwnStrokeWeightAndStayInsideTheGrid() {
        for (icon in ToolIcons.VECTORS.keys) {
            val b = ToolIcons.outline(ctx, icon)
            assertFalse("$icon parsed to nothing", b.isEmpty)
            assertTrue("$icon leaves the 24 grid: $b", b.left >= -0.1f && b.top >= -0.1f && b.right <= 24.1f && b.bottom <= 24.1f)
        }
    }

    @Test
    fun noImeSourceNamesADrawableThatDoesNotExist() {
        val drawables = File("src/main/res").walkTopDown().filter { it.isFile && it.parentFile.name.startsWith("drawable") }
            .map { it.nameWithoutExtension }.toSet()
        val ref = Regex("""\bR\.drawable\.([a-z0-9_]+)|@drawable/([a-z0-9_]+)""")
        File("src/main").walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }.forEach { f ->
            for (m in ref.findAll(f.readText().replace(Regex("""/\*[\s\S]*?\*/"""), ""))) {
                val name = m.groupValues[1].ifEmpty { m.groupValues[2] }
                assertTrue("${f.path} references drawable $name, which does not exist", name in drawables)
            }
        }
    }
}
