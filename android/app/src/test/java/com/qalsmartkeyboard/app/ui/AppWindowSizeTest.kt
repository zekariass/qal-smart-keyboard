package com.qalsmartkeyboard.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The window size classes behind the tablet layouts (U5.6): the 600 and 840 dp breakpoints, and phones held sideways. */
class AppWindowSizeTest {
    private fun size(w: Int, h: Int) = AppWindowSize(w, h)

    @Test fun widthClassesFollowTheStandardBreakpoints() {
        assertEquals(AppWidthClass.COMPACT, size(360, 800).widthClass)
        assertEquals(AppWidthClass.COMPACT, size(599, 900).widthClass)
        assertEquals(AppWidthClass.MEDIUM, size(600, 900).widthClass)
        assertEquals(AppWidthClass.MEDIUM, size(839, 1000).widthClass)
        assertEquals(AppWidthClass.EXPANDED, size(840, 600).widthClass)
        assertEquals(AppWidthClass.EXPANDED, size(1280, 800).widthClass)
    }

    @Test fun thePhoneKeepsTheBottomBarAndOneColumn() {
        val phone = size(360, 800)
        assertFalse(phone.showsRail)
        assertFalse(phone.isTwoPane)
    }

    @Test fun mediumWidthsGetTheRailButNotTheTwoPaneLayouts() {
        val tabletPortrait = size(800, 1280)
        assertTrue(tabletPortrait.showsRail)
        assertFalse(tabletPortrait.isTwoPane)
    }

    @Test fun expandedWidthsGetTheRailAndTheTwoPaneLayouts() {
        val tabletLandscape = size(1280, 800)
        assertTrue(tabletLandscape.showsRail)
        assertTrue(tabletLandscape.isTwoPane)
    }

    @Test fun aPhoneHeldSidewaysIsNotATablet() {
        // 915 x 412 dp is expanded by width but only 412 dp tall: the phone's bottom bar and single column stay.
        val landscapePhone = size(915, 412)
        assertEquals(AppWidthClass.EXPANDED, landscapePhone.widthClass)
        assertFalse(landscapePhone.showsRail)
        assertFalse(landscapePhone.isTwoPane)
        assertFalse(size(700, 360).showsRail)
        assertTrue(size(840, AppWindowSize.TABLET_MIN_HEIGHT_DP).isTwoPane)
    }
}
