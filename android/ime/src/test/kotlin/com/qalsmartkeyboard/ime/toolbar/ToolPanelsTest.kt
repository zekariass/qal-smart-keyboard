package com.qalsmartkeyboard.ime.toolbar

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.PersistableBundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** ADR 0035: the tools panel and the clipboard panel (tiles, clips, paste, delete, clear, accessibility, height). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ToolPanelsTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()
    private val keysPx = (250 * d).toInt()
    private val button = "android.widget.Button"

    private fun View.measureAndLayout() {
        measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun View.drawOnce() = draw(Canvas(Bitmap.createBitmap(maxOf(1, width), maxOf(1, height), Bitmap.Config.ARGB_8888)))

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    // ---------------------------------------------------------------- tools panel

    private fun toolsPanel(c: ToolContext, widthDp: Float = 411f): Pair<ToolsPanelView, MutableList<Tool>> {
        val picked = ArrayList<Tool>()
        val p = ToolsPanelView(ctx).also {
            it.heightProvider = { keysPx }
            it.sections = { ToolSet.sections(c) }
            it.pinned = { ToolSet.pinned(c, widthDp) }
            it.onTool = { t -> picked += t }
            it.render()
            it.measureAndLayout()
        }
        return p to picked
    }

    private val text = InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0)

    private val richField get() = ToolContext(text, aiReady = true, voiceOffered = true, writingModes = true, layouts = true)

    @Test fun theToolsPanelTakesTheKeyAreaHeightAndShowsLabelledTiles() {
        val (p, picked) = toolsPanel(richField)
        assertEquals("same height as the keys it replaces", keysPx, p.measuredHeight)
        val labels = texts(p)
        for (l in listOf("Write", "Translate", "Ask AI", "Voice typing", "Write Email", "Emoji", "Clipboard", "Draw", "Calculator", "Units", "Currency", "Calendar", "QR code", "Passwords", "Languages", "Writing mode", "Layout", "Theme", "Settings")) {
            assertTrue("$l in $labels", l in labels)
        }
        // Every Tool entry has a tile in a field that offers them all.
        assertEquals(Tool.entries.size, p.shown.size)
        assertEquals("Write with AI", p.tileFor(Tool.AI)!!.contentDescription.toString().substringBefore(", "))
        // Every tile is one Button node with its name; a tap reports the tool.
        val tile = p.tileFor(Tool.CALCULATOR)!!
        assertEquals(button, tile.createAccessibilityNodeInfo().className)
        assertEquals("Calculator", tile.contentDescription.toString())
        assertTrue(tile.performClick())
        assertEquals(listOf(Tool.CALCULATOR), picked)
        p.drawOnce()
    }

    @Test fun groupHeadersAreHeadingsInOrderAndTilesAreButtons() {
        val (p, _) = toolsPanel(richField)
        val headers = headers(p)
        assertEquals(listOf("Write", "Insert", "Utilities", "Keyboard & privacy"), headers.map { it.text.toString() })
        assertEquals(listOf(ToolGroup.WRITE, ToolGroup.INSERT, ToolGroup.UTILITIES, ToolGroup.KEYBOARD), p.shownGroups)
        for (h in headers) assertTrue("${h.text} is a heading", androidx.core.view.ViewCompat.isAccessibilityHeading(h))
        for (e in p.shown) assertEquals(button, p.tileFor(e.tool)!!.createAccessibilityNodeInfo().className)
    }

    @Test fun tilesAreFivePerRowAndAGroupNeverSharesARow() {
        val (p, _) = toolsPanel(richField)
        val rows = p.shown.map { it.tool }.let { tools -> tools.groupBy { it.group } }
        // Write, Insert and Utilities hold five tools each: exactly one row. Keyboard holds six: a row of five and one.
        val rowTops = p.shown.map { (p.tileFor(it.tool)!!.parent as View).top }.distinct()
        assertEquals(5, rows.getValue(ToolGroup.WRITE).size)
        assertEquals(5, rowTops.size)
        // Five tiles share a row at 411 dp: each is about a fifth of the panel wide.
        val first = p.tileFor(Tool.AI)!!
        val fifth = p.tileFor(Tool.EMAIL)!!
        assertEquals(first.parent, fifth.parent)
        assertTrue(first.width >= (411 * d / 5 - 8 * d).toInt() - 1)
        assertTrue("tile rows are about 74 dp tall", first.height >= (74 * d).toInt() && first.height <= (100 * d).toInt())
        val sixth = p.tileFor(Tool.EMOJI)!!
        assertTrue("a new group starts a new row", (sixth.parent as View).top > (first.parent as View).top)
    }

    @Test fun thePanelScrollsSoTheLastRowIsReachable() {
        val (p, _) = toolsPanel(richField)
        val scroll = p.getChildAt(0) as android.widget.ScrollView
        val content = scroll.getChildAt(0)
        assertTrue("content ${content.height} taller than the panel ${p.height}: it scrolls", content.height > p.height)
    }

    @Test fun writeAndTranslateAreTheGradientTilesWriteWithTheSparklesMark() {
        val (p, _) = toolsPanel(richField)
        val tile = p.tileFor(Tool.AI) as ViewGroup
        val icon = tile.getChildAt(0)
        p.drawOnce() // the gradient shader is built when the tile is sized
        assertNotNull(icon)
        assertEquals("Write", texts(tile).single())
        val gradientTiles = p.shown.map { it.tool }.filter { tool ->
            val t = p.tileFor(tool) as ViewGroup
            (t.getChildAt(0) as TileGridView.IconTile).let { it.isGradient }
        }
        assertEquals(listOf(Tool.AI, Tool.TRANSLATE), gradientTiles) // Translate stands out like Write (owner, 2026-12-25)
    }

    @Test fun thePinMarksTheBarsToolsAndSaysSoToTalkBack() {
        val (p, _) = toolsPanel(richField)
        val pinned = p.shown.map { it.tool }.filter { (p.tileFor(it)!!.getChildAt0() as TileGridView.IconTile).isPinned }.toSet()
        assertEquals(setOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS, Tool.VOICE), pinned)
        assertEquals("Clipboard, on the bar", p.tileFor(Tool.CLIPBOARD)!!.contentDescription.toString())
        assertEquals("Calculator", p.tileFor(Tool.CALCULATOR)!!.contentDescription.toString())
        // A narrow bar drops Emoji, and so does the pin.
        val (narrow, _) = toolsPanel(richField, widthDp = 360f)
        assertEquals("Emoji", narrow.tileFor(Tool.EMOJI)!!.contentDescription.toString())
        assertEquals("Emoji, on the bar", p.tileFor(Tool.EMOJI)!!.contentDescription.toString())
    }

    @Test fun theCrownShowsBeforeTheTapForPlanGatedToolsOnly() {
        val (p, picked) = toolsPanel(richField.copy(translateLocked = true, chatLocked = true))
        val crowned = p.shown.filter { it.pro }.map { it.tool }
        assertEquals(listOf(Tool.TRANSLATE, Tool.ASK_AI), crowned)
        for (t in crowned) assertTrue((p.tileFor(t)!!.getChildAt0() as TileGridView.IconTile).isPro)
        assertEquals("Translate, Pro, on the bar", p.tileFor(Tool.TRANSLATE)!!.contentDescription.toString())
        assertEquals("Ask AI, Pro", p.tileFor(Tool.ASK_AI)!!.contentDescription.toString())
        assertFalse((p.tileFor(Tool.CLIPBOARD)!!.getChildAt0() as TileGridView.IconTile).isPro)
        // Keep the current behaviour when tapped: a Pro tile still reports its tool (it opens and says why).
        assertTrue(p.tileFor(Tool.ASK_AI)!!.performClick())
        assertEquals(listOf(Tool.ASK_AI), picked)
        p.drawOnce()
    }

    @Test fun aToolLockedForAnotherReasonKeepsTheLockAndNoCrown() {
        val (p, _) = toolsPanel(ToolContext(text, aiReady = true, aiBlocked = true))
        assertEquals("Translate, locked, on the bar", p.tileFor(Tool.TRANSLATE)!!.contentDescription.toString())
        assertFalse((p.tileFor(Tool.TRANSLATE)!!.getChildAt0() as TileGridView.IconTile).isPro)
        assertEquals("Calculator", p.tileFor(Tool.CALCULATOR)!!.contentDescription.toString())
    }

    @Test fun aPasswordFieldsPanelOnlyHasTheKeyboardsOwnTools() {
        val password = InputProfile.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0, false, 0)
        val (p, _) = toolsPanel(ToolContext(password))
        assertEquals(listOf(Tool.PASSWORD_MANAGER, Tool.LANGUAGES, Tool.THEME, Tool.SETTINGS), p.shown.map { it.tool })
        assertEquals(listOf("Keyboard & privacy"), headers(p).map { it.text.toString() })
        assertNull(p.tileFor(Tool.CLIPBOARD))
    }

    private fun View.getChildAt0(): View = (this as ViewGroup).getChildAt(0)

    private fun headers(v: View): List<TextView> = when {
        v is TextView && v.isAllCaps -> listOf(v)
        v is ViewGroup -> (0 until v.childCount).flatMap { headers(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun everyThemeDrawsBothPanels() {
        val clips = ClipboardHistory().apply { add("hello"); add("ሰላም") }
        for (t in ThemeCatalog.all) {
            val (tp, _) = toolsPanel(richField.copy(aiBlocked = true))
            tp.theme = t
            tp.measureAndLayout()
            tp.drawOnce()
            val cp = clipPanel(clips).first
            cp.theme = t
            cp.measureAndLayout()
            cp.drawOnce()
        }
    }

    private fun findText(v: View, text: String): TextView? = when {
        v is TextView && v.text.toString() == text -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findText(v.getChildAt(it), text) }
        else -> null
    }

    // ---------------------------------------------------------------- clipboard panel

    private class Events {
        val pasted = ArrayList<String>()
    }

    private fun clipPanel(h: ClipboardHistory, on: Boolean = true, current: String? = null): Pair<ClipboardPanelView, Events> {
        val e = Events()
        lateinit var p: ClipboardPanelView
        p = ClipboardPanelView(ctx).also {
            it.heightProvider = { keysPx }
            it.historyOn = { on }
            it.entries = { if (on) h.items() else listOfNotNull(current?.let { c -> Clip(0, c, 0) }) }
            it.onPaste = { c -> e.pasted += c.text }
            it.onDelete = { c -> h.remove(c.id); p.render() }
            it.onClearAll = { h.clear(); p.render() }
            it.render()
            it.measureAndLayout()
        }
        return p to e
    }

    @Test fun clipsAreCardsThatPasteOnTap() {
        val h = ClipboardHistory().apply { add("first"); add("second") }
        val (p, e) = clipPanel(h)
        assertEquals(keysPx, p.measuredHeight)
        assertEquals(listOf("second", "first"), p.shown.map { it.text })
        val card = p.cardFor(h.items().first().id)!!
        assertEquals(button, card.createAccessibilityNodeInfo().className)
        assertEquals("Paste second", card.contentDescription.toString())
        card.performClick()
        assertEquals(listOf("second"), e.pasted)
        p.drawOnce()
    }

    @Test fun deleteAndClearAll() {
        val h = ClipboardHistory().apply { add("a"); add("b"); add("c") }
        val (p, _) = clipPanel(h)
        val b = h.items().first { it.text == "b" }
        val del = p.deleteFor(b.id)!!
        assertEquals("Delete from clipboard history", del.contentDescription.toString())
        assertEquals(button, del.createAccessibilityNodeInfo().className)
        del.performClick()
        assertEquals(listOf("c", "a"), p.shown.map { it.text })
        val clear = p.clearAllButton!!
        assertEquals("Clear all", (clear as TextView).text.toString())
        clear.performClick()
        assertTrue(h.isEmpty)
        assertTrue(p.shown.isEmpty())
        assertNull("no Clear all without clips", p.clearAllButton)
    }

    @Test fun anEmptyHistoryShowsOneShortLine() {
        val (p, _) = clipPanel(ClipboardHistory())
        assertTrue("Nothing copied yet" in texts(p))
    }

    @Test fun withTheHistoryOffOnlyTheCurrentClipIsOfferedWithoutDelete() {
        val h = ClipboardHistory().apply { add("kept before") }
        val (p, e) = clipPanel(h, on = false, current = "current")
        assertEquals(listOf("current"), p.shown.map { it.text })
        assertNull(p.deleteFor(0))
        assertNull(p.clearAllButton)
        p.cardFor(0)!!.performClick()
        assertEquals(listOf("current"), e.pasted)
        val (empty, _) = clipPanel(ClipboardHistory(), on = false)
        assertTrue("Clipboard history is off" in texts(empty))
    }

    @Test fun longClipsAreShortenedOnTheCardButPastedWhole() {
        val long = "x".repeat(2_000)
        val h = ClipboardHistory().apply { add(long) }
        val (p, e) = clipPanel(h)
        val card = p.cardFor(h.items().single().id)!!
        assertTrue(card.contentDescription.length < 400)
        card.performClick()
        assertEquals(long, e.pasted.single())
    }

    // ---------------------------------------------------------------- the system clipboard

    private val cm get() = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private class Source(ctx: Context, var on: Boolean = true, var field: InputProfile? = null) {
        val history = ClipboardHistory()
        var changes = 0
        val source = SystemClipboardSource(ctx, history, { on }, { field }) { changes++ }
    }

    private fun sensitiveClip(text: String) = ClipData.newPlainText("", text).also {
        it.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }

    @Test fun copiesAreRememberedWhileListening() {
        val s = Source(ctx, field = text)
        s.source.start()
        cm.setPrimaryClip(ClipData.newPlainText("", "copied text"))
        assertEquals(listOf("copied text"), s.history.items().map { it.text })
        assertEquals(1, s.changes)
        s.source.stop()
        cm.setPrimaryClip(ClipData.newPlainText("", "after stop"))
        assertEquals(listOf("copied text"), s.history.items().map { it.text })
    }

    @Test fun sensitiveClipsAreNeverRememberedOrOffered() {
        val s = Source(ctx, field = text)
        s.source.start()
        cm.setPrimaryClip(sensitiveClip("123456"))
        assertTrue(s.history.isEmpty)
        assertNull(s.source.currentText())
        s.source.stop()
    }

    @Test fun nothingIsRememberedFromAPasswordFieldOrWithTheHistoryOff() {
        val password = InputProfile.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0, false, 0)
        val s = Source(ctx, field = password)
        s.source.start()
        cm.setPrimaryClip(ClipData.newPlainText("", "hunter2"))
        assertTrue(s.history.isEmpty)
        s.field = text
        s.on = false
        cm.setPrimaryClip(ClipData.newPlainText("", "not kept"))
        assertTrue(s.history.isEmpty)
        // Opening the panel still offers the current clip (the user asked for it), without keeping it.
        assertEquals("not kept", s.source.currentText())
        assertTrue(s.history.isEmpty)
        s.source.stop()
    }

    @Test fun theCurrentClipJoinsTheHistoryWhenThePanelOpens() {
        cm.setPrimaryClip(ClipData.newPlainText("", "copied before the keyboard started"))
        val s = Source(ctx, field = text)
        assertEquals("copied before the keyboard started", s.source.currentText())
        assertEquals(listOf("copied before the keyboard started"), s.history.items().map { it.text })
    }

    @Test fun nonTextClipsAreIgnored() {
        val s = Source(ctx, field = text)
        s.source.start()
        cm.setPrimaryClip(ClipData("", arrayOf("image/png"), ClipData.Item(android.net.Uri.parse("content://x/1"))))
        assertTrue(s.history.isEmpty)
        assertNull(s.source.currentText())
        s.source.stop()
    }

    @Test fun noClipAtAllIsNull() {
        cm.clearPrimaryClip()
        assertNull(Source(ctx).source.currentText())
        assertNotNull(cm) // the shadow service exists; a missing one is handled the same way
        assertFalse(Source(ctx).history.items().isNotEmpty())
    }
}
