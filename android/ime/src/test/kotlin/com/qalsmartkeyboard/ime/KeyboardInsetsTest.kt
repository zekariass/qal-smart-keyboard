package com.qalsmartkeyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Inset and row-height rules of the input view (bottom row vs. navigation bar, landscape, densities). */
class KeyboardInsetsTest {
    private fun ltrb(l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = intArrayOf(l, t, r, b)

    /** The fixed gap under the bottom row at density 1 (8 px) and 2.625 (21 px). */
    private val gap1 = KeyboardInsets.bottomGapPx(1f)
    private val gapPixel = KeyboardInsets.bottomGapPx(2.625f)

    @Test fun bottomGapIsSmallFixedAndScalesWithDensity() {
        assertEquals(8, gap1)
        assertEquals(21, gapPixel)
        assertEquals(24, KeyboardInsets.bottomGapPx(3f))
        assertEquals(16, KeyboardInsets.bottomGapPx(2f))
        assertTrue("never zero", KeyboardInsets.bottomGapPx(0f) >= 1)
    }

    @Test fun gestureNavigationPadsTheBottomByTheBarHeightPlusTheGap() {
        // Pixel-class phone, gesture navigation, density 2.625: a 24dp handle area = 63px.
        assertEquals(InsetPadding(0, 0, 63 + gapPixel), KeyboardInsets.padding(nav = ltrb(b = 63), cutout = ltrb(), density = 2.625f))
    }

    @Test fun threeButtonNavigationPadsTheBottomInPortrait() {
        // 48dp bar at density 3.0 = 144px.
        assertEquals(InsetPadding(0, 0, 144 + 24), KeyboardInsets.padding(nav = ltrb(b = 144), cutout = ltrb(), density = 3f))
    }

    @Test fun threeButtonNavigationOnTheSideInLandscapePadsThatSide() {
        assertEquals(InsetPadding(0, 126, gap1), KeyboardInsets.padding(nav = ltrb(r = 126), cutout = ltrb()))
        assertEquals(InsetPadding(126, 0, gap1), KeyboardInsets.padding(nav = ltrb(l = 126), cutout = ltrb()))
    }

    @Test fun landscapeCutoutSidesArePaddedAndCombineWithTheBar() {
        // Notch on the left, gesture handle at the bottom.
        assertEquals(InsetPadding(90, 0, 50 + gap1), KeyboardInsets.padding(nav = ltrb(b = 50), cutout = ltrb(l = 90)))
        // Bar and cutout on the same side: the larger one wins (they overlap, they do not add up).
        assertEquals(InsetPadding(0, 130, gap1), KeyboardInsets.padding(nav = ltrb(r = 126), cutout = ltrb(r = 130)))
    }

    @Test fun theImesOwnNavigationStripIsClearedToo() {
        // Landscape phone, 3-button navigation: the system bar is on the right (the window already
        // ends before it, inset 0) but the IME back/switcher strip (48dp = 126px) is at the bottom.
        assertEquals(InsetPadding(0, 0, 126 + gapPixel), KeyboardInsets.padding(nav = ltrb(), cutout = ltrb(), imeNavBarPx = 126, density = 2.625f))
        // Portrait gesture navigation: the strip and the bar inset are the same area, not added up.
        assertEquals(InsetPadding(0, 0, 63 + gapPixel), KeyboardInsets.padding(nav = ltrb(b = 63), cutout = ltrb(), imeNavBarPx = 63, density = 2.625f))
    }

    @Test fun theGapIsTheSameWithGestureThreeButtonAndFittedNavigation() {
        // Whatever is under the keyboard, the bottom row keeps the same distance above it.
        val d = 2.625f
        for ((nav, strip) in listOf(63 to 0, 126 to 126, 0 to 126, 0 to 0)) {
            val p = KeyboardInsets.padding(nav = ltrb(b = nav), cutout = ltrb(), imeNavBarPx = strip, density = d)
            assertEquals("nav=$nav strip=$strip", maxOf(nav, strip) + gapPixel, p.bottom)
        }
    }

    @Test fun topInsetsNeverPadTheKeyboard() {
        // Portrait notch and status bar are at the top of the screen, far from the keyboard: only the gap.
        assertEquals(InsetPadding(0, 0, gap1), KeyboardInsets.padding(nav = ltrb(t = 80), cutout = ltrb(t = 120)))
    }

    @Test fun consumedInsetsOnOlderReleasesPadOnlyTheGap() {
        // API < 35 (or a decor that already fits the window): the dispatched insets are zero.
        assertEquals(InsetPadding(0, 0, gap1), KeyboardInsets.padding(nav = ltrb(), cutout = ltrb()))
    }

    @Test fun negativeValuesAreIgnored() {
        assertEquals(InsetPadding(0, 0, gap1), KeyboardInsets.padding(nav = ltrb(-5, -5, -5, -5), cutout = ltrb()))
    }

    @Test fun contentTopIsTheBottomOfTheHeadroomAndUnknownBeforeLayout() {
        assertEquals(1700, KeyboardInsets.contentTop(rootHeight = 1300, headroomTopInWindow = 1200, headroomHeight = 500))
        assertNull(KeyboardInsets.contentTop(rootHeight = 0, headroomTopInWindow = 0, headroomHeight = 500))
    }

    @Test fun headroomShrinksWhenTheWindowIsTooShortForItAndTheKeyboard() {
        // Portrait: room for the full 190dp headroom (density 2.625 = 499px).
        assertEquals(499, KeyboardInsets.headroomPx(499, availablePx = 2282, keyboardPx = 1000))
        // Landscape phone: 1080px window, 760px keyboard: only 320px left for popups.
        assertEquals(320, KeyboardInsets.headroomPx(499, availablePx = 1080, keyboardPx = 760))
        // Keyboard taller than the window: no headroom, never negative.
        assertEquals(0, KeyboardInsets.headroomPx(499, availablePx = 700, keyboardPx = 760))
    }

    // ---------------------------------------------------------------- row heights

    @Test fun portraitPhoneKeepsTheLayoutRowHeight() {
        assertEquals(50f, KeyboardMetrics.rowHeightDp(50f, 1f, 5, screenWidthDp = 411, screenHeightDp = 914), 0.01f)
        assertEquals(42f, KeyboardMetrics.rowHeightDp(42f, 1f, 7, 411, 914), 0.01f)
    }

    /** U0.4 (Dimensions): 48 dp keys, 8 dp between rows, 6 dp between keys, a 48 dp bar; the key-height setting scales from it. */
    @Test fun defaultGeometryFollowsTheDesignTokens() {
        assertEquals(48f, KeyboardMetrics.KEY_HEIGHT_DP, 0f)
        assertEquals(8f, KeyboardMetrics.ROW_GAP_DP, 0f)
        assertEquals(6f, KeyboardMetrics.KEY_GAP_DP, 0f)
        assertEquals(56f, KeyboardMetrics.ROW_DP, 0f)
        assertEquals(48f, CandidateStripView.HEIGHT_DP, 0f)
        assertEquals(KeyboardMetrics.ROW_DP, KeyboardLayout(Page.LETTERS, emptyList()).rowHeightDp, 0f)
        // On a roomy portrait phone the row height is the default, and the user's scale multiplies it.
        assertEquals(56f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 411, 914), 0.01f)
        assertEquals(56f * 1.3f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP * 1.3f, 1.3f, 5, 411, 914), 0.01f)
    }

    @Test fun landscapeRowsAreShorterAndFitTheScreen() {
        // A wide screen held sideways that is neither a phone (its own 38 dp rule, U5.4) nor a tablet (U5.5).
        val h = KeyboardMetrics.rowHeightDp(50f, 1f, 5, screenWidthDp = 960, screenHeightDp = 540)
        assertTrue("landscape row $h", h < 50f * KeyboardMetrics.LANDSCAPE_FACTOR + 0.01f)
        assertTrue("keys use at most their share of the height", h * 5 <= 540 * KeyboardMetrics.LANDSCAPE_SHARE + 0.01f)
        assertTrue(h >= KeyboardMetrics.MIN_ROW_DP)
    }

    /** U5.4 (Figma `35:792`): 38 dp keys (row pitch 38 + the 8 dp row gap) and a 40 dp bar on a phone held sideways. */
    @Test fun aPhoneHeldSidewaysGetsThirtyEightDpKeysAndAFortyDpBar() {
        assertTrue(KeyboardMetrics.isShortLandscape(914, 411))
        assertEquals(38f, KeyboardMetrics.SHORT_LANDSCAPE_KEY_DP, 0f)
        assertEquals(46f, KeyboardMetrics.SHORT_LANDSCAPE_ROW_DP, 0f)
        for ((w, h) in listOf(914 to 411, 891 to 411, 640 to 360, 800 to 360)) {
            // Four letter rows (no number row): the default row is 46 dp, whatever the layout's own height asked for before.
            assertEquals("$w x $h", 46f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 4, w, h), 0.01f)
            assertEquals("$w x $h", 40f, KeyboardMetrics.barHeightDp(w, h), 0.01f)
        }
        assertEquals(CandidateStripView.COMPACT_HEIGHT_DP, KeyboardMetrics.barHeightDp(914, 411), 0.01f)
        // The key-height setting scales the pitch from the 100 % value.
        assertEquals(46f * 1.3f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP * 1.3f, 1.3f, 4, 914, 411), 0.01f)
        assertEquals(46f * 0.8f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP * 0.8f, 0.8f, 4, 914, 411), 0.01f)
    }

    @Test fun aLayoutWithManyRowsShrinksToItsShareOfAShortLandscapeScreen() {
        // Six rows of 46 dp would take 276 of 360 dp; they are held to the share, never below the touch minimum.
        val h = KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 6, 640, 360)
        assertEquals(360 * KeyboardMetrics.SHORT_LANDSCAPE_SHARE / 6, h, 0.01f)
        assertTrue(h >= KeyboardMetrics.MIN_ROW_DP)
    }

    @Test fun portraitAndTabletsKeepTheFullSizeRowsAndBar() {
        for ((w, h) in listOf(411 to 914, 1280 to 800, 360 to 480)) {
            assertFalse("$w x $h", KeyboardMetrics.isShortLandscape(w, h))
            assertEquals(CandidateStripView.HEIGHT_DP, KeyboardMetrics.barHeightDp(w, h), 0.01f)
        }
        // U5.5: a tablet's landscape rows are at most 52 dp keys plus the row gap; a layout's own row height keeps its ratio.
        // U5.5b: with five rows the 1280 x 800 window fits them to 40 % with the bar: (320 - 48 - 8) / 5 = 52.8 dp pitch.
        assertEquals(52.8f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 1280, 800), 0.01f)
        assertEquals(60f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 4, 1280, 800), 0.01f)
        assertEquals(50f * 60f / 56f, KeyboardMetrics.rowHeightDp(50f, 1f, 4, 1280, 800), 0.01f)
    }

    @Test fun keyHeightSettingIsHonouredInBothOrientations() {
        for ((w, hgt) in listOf(411 to 914, 914 to 411)) {
            val normal = KeyboardMetrics.rowHeightDp(50f, 1f, 5, w, hgt)
            val tall = KeyboardMetrics.rowHeightDp(50f * 1.3f, 1.3f, 5, w, hgt)
            val short = KeyboardMetrics.rowHeightDp(50f * 0.8f, 0.8f, 5, w, hgt)
            assertEquals("$w x $hgt", normal * 1.3f, tall, 0.01f)
            assertTrue("$w x $hgt", short < normal)
        }
    }

    @Test fun smallScreensClampToTheMinimumTouchTarget() {
        assertEquals(KeyboardMetrics.MIN_ROW_DP, KeyboardMetrics.rowHeightDp(42f, 1f, 7, screenWidthDp = 640, screenHeightDp = 320), 0.01f)
    }

    @Test fun tallLayoutsOnShortPortraitScreensAreCapped() {
        // A 7-row layout at 50dp on a 560dp-high screen would take 63% of it.
        val h = KeyboardMetrics.rowHeightDp(50f, 1f, 7, screenWidthDp = 360, screenHeightDp = 560)
        assertTrue(h * 7 <= 560 * KeyboardMetrics.PORTRAIT_SHARE + 0.01f)
    }

    @Test fun theStripAboveTheBarCountsTowardsThePanelCaps() {
        // A short window where the cap binds: the 40 dp strip comes out of the panel, not on top of the keyboard.
        val keys = 300
        val without = KeyboardMetrics.aiPanelHeightInWindowPx(keys, 1f, 411, 700, 8)
        val with = KeyboardMetrics.aiPanelHeightInWindowPx(keys, 1f, 411, 700, 8, stripPx = 40)
        val cap = (700 * KeyboardMetrics.AI_PORTRAIT_WINDOW_SHARE).toInt()
        assertTrue(with + 40 + CandidateStripView.HEIGHT_DP.toInt() + 8 <= cap)
        assertTrue(with < without)
        val draw = KeyboardMetrics.drawPanelHeightInWindowPx(300, 100f, 1f, 411, 600, 8)
        val drawWith = KeyboardMetrics.drawPanelHeightInWindowPx(300, 100f, 1f, 411, 600, 8, stripPx = 40)
        assertEquals(draw - 40, drawWith)
    }
}
