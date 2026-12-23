package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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

/**
 * U2.4: the redesigned clipboard panel's layout (Figma `19:846`) with 0, 1 and 20 clips: the note and Clear all, the
 * pinned section, two columns of cards with their age, the empty states, 48 dp targets and TalkBack actions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ClipboardPanelLayoutTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()
    private val keysPx = (284 * d).toInt()

    private var now = 10_000_000L
    private val history = ClipboardHistory { now }

    private fun panel(on: Boolean = true, current: String? = null, theme: com.qalsmartkeyboard.ime.theme.KeyboardTheme? = null): ClipboardPanelView {
        lateinit var p: ClipboardPanelView
        p = ClipboardPanelView(ctx).also {
            if (theme != null) it.theme = theme
            it.heightProvider = { keysPx }
            it.historyOn = { on }
            it.entries = { if (on) history.items() else listOfNotNull(current?.let { c -> Clip(0, c, 0) }) }
            it.now = { now }
            it.isPinned = { c -> history.isPinned(c.id) }
            it.onTogglePin = { c -> history.togglePin(c.id) }
            it.onDelete = { c -> history.remove(c.id); p.render() }
            it.onClearAll = { history.clear(); p.render() }
            it.render()
            it.layoutOut()
        }
        return p
    }

    private fun View.layoutOut() {
        measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun View.drawOnce() = draw(Canvas(Bitmap.createBitmap(maxOf(1, width), maxOf(1, height), Bitmap.Config.ARGB_8888)))

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun View.leftIn(root: View): Int {
        var x = 0
        var v: View = this
        while (v !== root) { x += v.left; v = v.parent as View }
        return x
    }

    private fun View.topIn(root: View): Int {
        var y = 0
        var v: View = this
        while (v !== root) { y += v.top; v = v.parent as View }
        return y
    }

    // ---- 0 clips ---------------------------------------------------------------------------------------------------

    @Test fun noClipsShowsTheEmptyStateWithTheRealRetentionAndNoButtonOrCards() {
        val p = panel()
        assertEquals(keysPx, p.measuredHeight)
        assertTrue(p.shown.isEmpty())
        val all = texts(p)
        assertTrue("Nothing copied yet" in all)
        // The hour in the words comes from the code's own retention, so they cannot drift apart.
        assertEquals(60L * 60_000, ClipboardHistory.TTL_MS)
        assertTrue("states the retention and that pins are kept", "Things you copy show up here for 1 hour. Pin the ones you want to keep." in all)
        assertEquals(ToolIcon.CLIPBOARD, p.emptyState.icon)
        assertNull("no button", p.emptyState.primaryButton)
        assertNull(p.emptyState.secondaryButton)
        assertEquals(View.VISIBLE, p.emptyState.parent.let { (it as View).visibility })
        assertNull(p.clearAllButton)
        assertNull(p.noteText)
        assertNull(p.cardFor(1))
        p.drawOnce()
    }

    @Test fun withTheHistoryOffTheEmptyStateSaysSoAndMakesNoPromise() {
        val p = panel(on = false)
        val all = texts(p)
        assertTrue("Clipboard history is off" in all)
        assertTrue("no rules are promised for a history that is off", all.none { it.contains("Kept for 1 hour") || it.contains("kept for 1 hour") || it.contains("show up here") })
        assertNull(p.emptyState.bodyView)
        assertNull(p.clearAllButton)
    }

    @Test fun withTheHistoryOffTheCurrentClipHasNoNoteNoAgeNoPinNoDelete() {
        val p = panel(on = false, current = "current")
        assertEquals(listOf("current"), p.shown.map { it.text })
        assertNull(p.noteText)
        assertNull(p.metaFor(0))
        assertNull(p.deleteFor(0))
        assertNull(p.clearAllButton)
        assertFalse(p.cardFor(0)!!.isLongClickable)
    }

    // ---- 1 clip ----------------------------------------------------------------------------------------------------

    @Test fun oneClipIsAHalfWidthCardWithTheNoteTheAgeAndClearAll() {
        history.add("Meeting moved to 3 pm")
        now += 2 * 60_000L
        val p = panel()
        val clip = history.items().single()
        assertEquals("Kept for 1 hour, up to 20 items. Passwords are never kept.", p.noteText.toString())
        val clear = p.clearAllButton as TextView
        assertEquals("Clear all", clear.text.toString())
        assertTrue("Clear all is a 48 dp target", clear.height >= (48 * d).toInt() - 1)
        val card = p.cardFor(clip.id)!!
        assertEquals("2 min ago", p.metaFor(clip.id).toString())
        assertTrue("one card takes one column, not the width", card.width < widthPx * 0.6f)
        assertTrue(card.height >= (64 * d).toInt() - 1)
        assertEquals("Paste Meeting moved to 3 pm", card.contentDescription.toString())
        assertEquals(ctx.getString(com.qalsmartkeyboard.ime.R.string.clip_delete_item), p.deleteFor(clip.id)!!.contentDescription.toString())
        assertTrue("the × is at least 40 dp", p.deleteFor(clip.id)!!.height >= (40 * d).toInt() - 1)
        p.drawOnce()
    }

    @Test fun theAgeReadsJustNowUnderAMinute() {
        history.add("fresh")
        now += 30_000L
        val p = panel()
        assertEquals("Just now", p.metaFor(history.items().single().id).toString())
    }

    // ---- 20 clips --------------------------------------------------------------------------------------------------

    @Test fun twentyClipsFillTwoColumnsAndScrollInsideTheKeyAreaHeight() {
        repeat(20) {
            history.add("Clip number $it with a reasonably long line of text that wraps")
            now += 60_000L
        }
        val p = panel()
        assertEquals(20, p.shown.size)
        assertEquals("the panel keeps the key area's height", keysPx, p.measuredHeight)
        val cards = p.shown.map { p.cardFor(it.id)!! }
        assertEquals(20, cards.size)
        // Two columns: the first two are side by side (the same top), the third starts a new row; the widths are equal.
        assertEquals(cards[0].topIn(p), cards[1].topIn(p))
        assertTrue(cards[0].leftIn(p) < cards[1].leftIn(p))
        assertTrue(cards[2].topIn(p) > cards[0].topIn(p))
        assertEquals(cards[0].width.toFloat(), cards[1].width.toFloat(), 2f)
        assertEquals(cards[0].leftIn(p), cards[2].leftIn(p))
        // The newest clip is first and carries the smallest age.
        assertEquals("Clip number 19 with a reasonably long line of text that wraps", p.shown.first().text)
        assertEquals("1 min ago", p.metaFor(p.shown.first().id).toString())
        // The content is taller than the panel (it scrolls), and every card is a labelled button of at least 64 dp.
        val scroll = generateSequence(cards[0].parent) { it.parent }.first { it is android.widget.ScrollView } as android.widget.ScrollView
        assertTrue("20 cards scroll", scroll.getChildAt(0).height > scroll.height)
        for (c in cards) {
            assertTrue(c.height >= (64 * d).toInt() - 1)
            assertTrue(c.contentDescription.toString().startsWith("Paste Clip number"))
        }
        // The × of each card is its own labelled target.
        assertEquals(20, p.shown.count { p.deleteFor(it.id) != null })
        p.drawOnce()
    }

    // ---- pinned section --------------------------------------------------------------------------------------------

    @Test fun aPinnedClipSitsAboveTheRecentOnesInAFullWidthCard() {
        history.add("Bole Road, Mega Building, 3rd floor, office 304")
        now += 1_000L
        history.add("other one")
        now += 1_000L
        history.add("newest")
        val pinned = history.items().first { it.text.startsWith("Bole") }
        assertTrue(history.pin(pinned.id))
        val p = panel()
        assertEquals(listOf(pinned.id), p.shownPinned.map { it.id })
        val card = p.cardFor(pinned.id)!!
        assertEquals("Pinned · tap to paste", p.metaFor(pinned.id).toString())
        assertTrue("a pinned card spans the width", card.width > widthPx * 0.9f)
        assertEquals("Paste Bole Road, Mega Building, 3rd floor, office 304, pinned", card.contentDescription.toString())
        val newest = p.cardFor(history.items().first { it.text == "newest" }.id)!!
        assertTrue("the pinned section comes first", card.topIn(p) < newest.topIn(p))
    }

    @Test fun aLongPressPinsAndUnpinsAndTalkBackHasTheSameAction() {
        history.add("keep me")
        val clip = history.items().single()
        val p = panel()
        val card = p.cardFor(clip.id)!!
        assertTrue(card.isLongClickable)
        card.performLongClick()
        assertTrue(history.isPinned(clip.id))
        assertEquals("Pinned · tap to paste", p.metaFor(clip.id).toString())
        val node = p.cardFor(clip.id)!!.createAccessibilityNodeInfo()
        val labels = node.actionList.mapNotNull { it.label?.toString() }
        assertTrue("TalkBack offers Unpin", "Unpin" in labels)
        p.cardFor(clip.id)!!.performLongClick()
        assertFalse(history.isPinned(clip.id))
        val labelsAfter = p.cardFor(clip.id)!!.createAccessibilityNodeInfo().actionList.mapNotNull { it.label?.toString() }
        assertTrue("Pin" in labelsAfter)
    }

    @Test fun aPinnedClipOutlivesTheHourOnTheScreenAndShowsNoAge() {
        history.add("stays")
        val clip = history.items().single()
        history.pin(clip.id)
        history.add("goes")
        now += ClipboardHistory.TTL_MS + 1
        val p = panel()
        assertEquals(listOf("stays"), p.shown.map { it.text })
        assertEquals("Pinned · tap to paste", p.metaFor(clip.id).toString())
    }

    @Test fun aLinkGetsALinkGlyphAndPlainTextDoesNot() {
        history.add("https://example.com/q4")
        history.add("two words")
        val p = panel()
        // The glyph is decorative (hidden from TalkBack); the link is a plain card that still pastes the whole text.
        val link = p.cardFor(history.items().first { it.text.startsWith("https") }.id)!!
        assertEquals("Paste https://example.com/q4", link.contentDescription.toString())
        val plain = p.cardFor(history.items().first { it.text == "two words" }.id)!!
        // A card's first child is its text row: [glyph] text ×.
        val rowOf = { v: View -> (v as ViewGroup).getChildAt(0) as ViewGroup }
        assertEquals("a link card has a glyph before its text", rowOf(plain).childCount + 1, rowOf(link).childCount)
    }

    // ---- themes, text size -----------------------------------------------------------------------------------------

    @Test fun everyCardAndTheEmptyStateDrawInEveryTheme() {
        repeat(3) { history.add("clip $it"); now += 1_000L }
        history.pin(history.items().last().id)
        for (theme in ThemeCatalog.all) {
            val full = panel(theme = theme)
            full.drawOnce()
            history.clear()
            val empty = panel(theme = theme)
            empty.drawOnce()
            repeat(3) { history.add("clip $it"); now += 1_000L }
            history.pin(history.items().last().id)
        }
    }

    @Test @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", fontScale = 2f)
    fun atTwoHundredPercentTextTheNoteAndClearAllStayAndCardsStillPaste() {
        history.add("Meeting moved to 3 pm")
        val p = panel()
        assertNotNull(p.clearAllButton)
        assertTrue((p.clearAllButton as TextView).width > 0)
        assertEquals(keysPx, p.measuredHeight)
        val card = p.cardFor(history.items().single().id)!!
        assertTrue(card.width > 0 && card.height > 0)
    }
}
