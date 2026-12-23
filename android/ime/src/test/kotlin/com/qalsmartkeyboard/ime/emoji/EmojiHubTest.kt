package com.qalsmartkeyboard.ime.emoji

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.InputType as T
import android.view.View
import android.widget.ScrollView
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.ComposerUpdate
import com.qalsmartkeyboard.ime.InMemoryModePreferences
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.KeyboardController
import com.qalsmartkeyboard.ime.TextSink
import com.qalsmartkeyboard.ime.sticker.FakeStickerExporter
import com.qalsmartkeyboard.ime.sticker.FakeStickerShare
import com.qalsmartkeyboard.ime.sticker.PackAccess
import com.qalsmartkeyboard.ime.sticker.StickerController
import com.qalsmartkeyboard.ime.sticker.StickerPackId
import com.qalsmartkeyboard.ime.sticker.StickerScreen
import com.qalsmartkeyboard.ime.sticker.StickerStore
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.StickerPanelView
import com.qalsmartkeyboard.ime.wordart.WordArtCategory
import com.qalsmartkeyboard.ime.wordart.WordArtPanelView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * U2.5: the one Emoji · Stickers · Word Art panel. The tab strip (tabs exposed as tabs, 48 dp), the body of the tab that is up,
 * each tab keeping its scroll position and Word Art its text while the tabs change, the search button and its text, and the
 * sticker maker taking the whole panel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class EmojiHubTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()
    private val heightPx = (284 * d).toInt()
    private lateinit var dir: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("emoji-hub").toFile()
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private class Host : TextSink {
        val out = StringBuilder()
        override fun apply(update: ComposerUpdate) { out.append(update.commit) }
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private inner class Rig(access: PackAccess = PackAccess.ALLOWED) {
        val host = Host()
        val controller = KeyboardController(host, prefs = InMemoryModePreferences(), emojiLoader = EmojiLoader(EmojiDataTest.assets)) {}
            .also { it.startField(InputProfile.from(T.TYPE_CLASS_TEXT, 0, false, 0)) }
        val stickers = StickerController(StickerStore(File(dir, "stickers")), FakeStickerExporter(), { FakeStickerShare() }, access = { access })
        val emojiBody = EmojiPanelView(ctx)
        val stickerBody = StickerPanelView(ctx)
        val wordArtBody = WordArtPanelView(ctx)
        val hub = EmojiHubView(ctx, emojiBody, stickerBody, wordArtBody)

        init {
            emojiBody.controller = controller
            wordArtBody.controller = controller
            stickerBody.controller = stickers
            hub.controller = controller
            hub.heightProvider = { heightPx }
            emojiBody.heightProvider = hub::bodyHeightPx
            stickerBody.heightProvider = hub::bodyHeightPx
            wordArtBody.heightProvider = hub::bodyHeightPx
            controller.emoji.open(true)
            layout()
            emojiBody.onOpened()
        }

        fun layout() {
            hub.sync()
            hub.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            hub.layout(0, 0, hub.measuredWidth, hub.measuredHeight)
        }

        /** What the service does on a change of tab: select it, show its body, and build the sticker maker the first time. */
        fun go(tab: EmojiTab) {
            val first = tab == EmojiTab.STICKERS && !stickersBuilt
            controller.emoji.selectTab(tab)
            layout()
            when (tab) {
                EmojiTab.EMOJI -> emojiBody.onShownAgain()
                EmojiTab.STICKERS -> if (first) { stickersBuilt = true; stickers.open(); stickerBody.render() } else stickerBody.onShown()
                EmojiTab.WORD_ART -> wordArtBody.refresh()
            }
            layout()
        }

        var stickersBuilt = false
        val stickerScroll: ScrollView get() = stickerBody.getChildAt(0) as ScrollView
    }

    // ------------------------------------------------------------------ the strip

    @Test fun theStripHasTheThreeTabsAsTabsWithTheSelectedOneMarked() {
        val r = Rig()
        for ((tab, label) in listOf(EmojiTab.EMOJI to "Emoji", EmojiTab.STICKERS to "Stickers", EmojiTab.WORD_ART to "Word Art")) {
            val v = r.hub.tabView(tab)
            assertEquals(label, v.text.toString())
            val info = AccessibilityNodeInfoCompat.wrap(v.createAccessibilityNodeInfo())
            assertEquals("a role of Tab", "Tab", info.roleDescription?.toString())
            assertEquals(label, (info.contentDescription ?: info.text)?.toString())
            assertTrue(v.isClickable && v.hasOnClickListeners())
            assertEquals("$tab selected", tab == EmojiTab.EMOJI, info.isSelected)
        }
        r.go(EmojiTab.STICKERS)
        assertEquals(listOf(false, true, false), EmojiTab.entries.map { AccessibilityNodeInfoCompat.wrap(r.hub.tabView(it).createAccessibilityNodeInfo()).isSelected })
        r.go(EmojiTab.WORD_ART)
        assertEquals(listOf(false, false, true), EmojiTab.entries.map { AccessibilityNodeInfoCompat.wrap(r.hub.tabView(it).createAccessibilityNodeInfo()).isSelected })
    }

    @Test fun everyTabAndTheSearchButtonIsAtLeast48DpToTouch() {
        val r = Rig()
        for (tab in EmojiTab.entries) {
            val v = r.hub.tabView(tab)
            assertTrue("$tab ${v.height}", v.height >= (48 * d).toInt())
            assertTrue("$tab ${v.width}", v.width >= (48 * d).toInt())
        }
        assertTrue(r.hub.searchView.width >= (48 * d).toInt())
        assertTrue(r.hub.searchView.height >= (48 * d).toInt())
        assertEquals((48 * d).toInt(), r.hub.stripView.height)
    }

    @Test fun aTapOnATabIsTheSameAsSelectingItAndTheHubTakesTheHeightItIsGiven() {
        val r = Rig()
        assertEquals(heightPx, r.hub.measuredHeight)
        assertTrue(r.hub.tabView(EmojiTab.STICKERS).performClick())
        assertEquals(EmojiMode.STICKERS, r.controller.emoji.mode)
        r.layout()
        assertEquals(View.VISIBLE, r.stickerBody.visibility)
        assertEquals(View.GONE, r.emojiBody.visibility)
        assertEquals(View.GONE, r.wordArtBody.visibility)
        assertEquals("the bodies share what the strip leaves", heightPx - (48 * d).toInt(), r.hub.bodyHeightPx())
        assertEquals(heightPx - (48 * d).toInt(), r.stickerBody.measuredHeight)
    }

    // ------------------------------------------------------------------ each tab keeps its place

    @Test fun theEmojiTabKeepsItsScrollPositionWhileTheOtherTabsAreUsed() {
        val r = Rig()
        r.emojiBody.scrollToForTest(900f * d)
        val before = r.emojiBody.scrollPosition
        assertTrue("scrolled: $before", before > 0f)
        r.go(EmojiTab.STICKERS)
        r.go(EmojiTab.WORD_ART)
        r.go(EmojiTab.EMOJI)
        assertEquals(before, r.emojiBody.scrollPosition, 0.5f)
    }

    @Test fun theStickersTabKeepsItsScrollPositionAndItsPackWhileTheOtherTabsAreUsed() {
        val r = Rig()
        r.go(EmojiTab.STICKERS)
        r.stickers.selectTab(StickerPackId.GREETINGS)
        r.stickerBody.render()
        r.layout()
        val y = (80 * d).toInt()
        r.stickerScroll.scrollTo(0, y)
        assertEquals("the pack's grid is taller than the panel", y, r.stickerScroll.scrollY)
        r.go(EmojiTab.WORD_ART)
        r.go(EmojiTab.EMOJI)
        r.go(EmojiTab.STICKERS)
        assertEquals(y, r.stickerScroll.scrollY)
        assertEquals(StickerPackId.GREETINGS, r.stickers.tab)
    }

    @Test fun wordArtKeepsItsTextAndCategoryWhileTheOtherTabsAreUsed() {
        val r = Rig()
        r.go(EmojiTab.WORD_ART)
        val w = r.controller.emoji.wordArt
        w.buffer.setText("Selam")
        w.selectCategory(WordArtCategory.LOVE)
        r.go(EmojiTab.EMOJI)
        r.go(EmojiTab.STICKERS)
        r.go(EmojiTab.WORD_ART)
        assertEquals("Selam", w.text)
        assertEquals(WordArtCategory.LOVE, w.category)
        assertEquals("Selam", r.wordArtBody.fieldView.buffer!!.text)
    }

    @Test fun aStickerChangeWhileTheTabIsHiddenShowsWhenItIsShownAgain() {
        val r = Rig()
        r.go(EmojiTab.STICKERS)
        r.go(EmojiTab.EMOJI)
        r.stickers.selectTab(StickerPackId.LOVE) // the controller changes while the tab is hidden
        r.stickerBody.refresh()
        r.go(EmojiTab.STICKERS)
        val labels = r.stickerBody.controls.map { it.contentDescription?.toString() }
        assertTrue(labels.toString(), labels.any { it?.contains("I love you") == true })
    }

    // ------------------------------------------------------------------ search

    @Test fun theSearchButtonOpensTheSearchOnEmojiAndStickersAndIsGoneOnWordArt() {
        val r = Rig()
        assertEquals("Search emoji", r.hub.searchView.contentDescription.toString())
        assertTrue(r.hub.searchView.performClick())
        assertEquals(EmojiMode.SEARCH, r.controller.emoji.mode)
        r.controller.emoji.closeSearch()
        r.go(EmojiTab.STICKERS)
        assertEquals("Search stickers", r.hub.searchView.contentDescription.toString())
        assertEquals(View.VISIBLE, r.hub.searchView.visibility)
        r.go(EmojiTab.WORD_ART)
        assertEquals(View.GONE, r.hub.searchView.visibility)
    }

    @Test fun theSearchTextSurvivesTabSwitchesAndTheButtonSaysSo() {
        val r = Rig()
        r.controller.emoji.openSearch()
        r.controller.emoji.querySink.apply(ComposerUpdate(commit = "love"))
        r.controller.emoji.closeSearch()
        r.layout()
        assertEquals("Search, current text: love", r.hub.searchView.contentDescription.toString())
        r.go(EmojiTab.WORD_ART)
        r.go(EmojiTab.STICKERS)
        assertEquals("love", r.controller.emoji.query)
        assertEquals("Search, current text: love", r.hub.searchView.contentDescription.toString())
        r.controller.emoji.openSearch()
        assertTrue(r.controller.emoji.stickerResults.isNotEmpty())
        r.controller.emoji.closeSearch()
        r.controller.emoji.close()
        r.controller.emoji.open(true)
        r.layout()
        assertEquals("closing the panel dropped it", "", r.controller.emoji.query)
        assertNotEquals("Search, current text: love", r.hub.searchView.contentDescription.toString())
    }

    // ------------------------------------------------------------------ the maker

    @Test fun theStickerMakerTakesTheWholePanelAndTheStripComesBack() {
        val r = Rig()
        r.go(EmojiTab.STICKERS)
        assertEquals(View.VISIBLE, r.hub.stripView.visibility)
        r.stickers.startMake()
        r.layout()
        assertEquals(StickerScreen.MAKE, r.stickers.screen)
        assertEquals(View.GONE, r.hub.stripView.visibility)
        assertEquals(heightPx, r.hub.bodyHeightPx())
        r.stickers.backToStrip()
        r.layout()
        assertEquals(View.VISIBLE, r.hub.stripView.visibility)
        assertEquals(heightPx - (48 * d).toInt(), r.hub.bodyHeightPx())
    }

    // ------------------------------------------------------------------ gating and themes

    @Test fun theLockedPacksStayListedWithTheirLockOnTheStickersTab() {
        val r = Rig(PackAccess.NOT_ON_PLAN)
        r.go(EmojiTab.STICKERS)
        val names = r.stickerBody.controls.map { it.contentDescription?.toString().orEmpty() }
        assertTrue(names.toString(), names.any { "locked" in it.lowercase() })
        assertTrue(r.stickers.locked())
    }

    @Test fun everyThemeDrawsTheHubOnEveryTabFromItsTokens() {
        val r = Rig()
        for (theme in ThemeCatalog.all) {
            r.hub.theme = theme
            r.emojiBody.theme = theme
            r.wordArtBody.theme = theme
            r.stickerBody.theme = theme
            for (tab in EmojiTab.entries) {
                r.go(tab)
                val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                r.hub.draw(Canvas(bmp))
                bmp.recycle()
                val selected = r.hub.tabView(tab)
                assertTrue("${theme.id}/$tab", selected.isSelected)
                assertEquals("${theme.id}: the selected label is the key text", theme.keyText, selected.currentTextColor)
                for (other in EmojiTab.entries.filter { it != tab }) {
                    assertEquals("${theme.id}: the others are the strip text", theme.stripText, r.hub.tabView(other).currentTextColor)
                }
            }
        }
        assertFalse(ThemeCatalog.all.isEmpty())
    }
}
