package com.qalsmartkeyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U1.4: the long-press popup's geometry (Figma "3 · Long-press — fidel family"): a raised panel of 38 x 46 dp cells with 6 dp
 * inside, 58 dp tall for one row; shifted (never clipped) at the left and right screen edges and always over its key.
 */
class PopupGeometryTest {
    private val d = 2.75f // an xxhdpi phone
    private val area = 394f * d
    private val keyW = 34f * d
    private val keyTop = 200f * d

    private fun panel(keyLeft: Float, count: Int = 8, cols: Int = 8, widest: Float = 20f * d, areaWidth: Float = area) =
        PopupGeometry.panel(count, cols, widest, keyLeft, keyLeft + keyW, keyTop, areaWidth, d)

    @Test fun aFidelFamilyIsOneRowOfCellsAndFiftyEightDpTall() {
        val p = panel(180f * d)
        assertEquals(8, p.cols)
        assertEquals(1, p.rows)
        assertEquals(38f * d, p.cellW, 0.01f)
        assertEquals(46f * d, p.cellH, 0.01f)
        assertEquals(6f * d, p.pad, 0.01f)
        assertEquals("58 dp tall", 58f * d, p.height, 0.01f)
        assertEquals(38f * d * 8 + 12f * d, p.width, 0.01f)
    }

    @Test fun inTheMiddleThePanelIsCentredOverTheKeyAndSitsFourDpAboveIt() {
        val keyLeft = 180f * d
        val p = panel(keyLeft)
        assertEquals(keyLeft + keyW / 2, p.left + p.width / 2, 0.01f)
        assertEquals(keyTop - 4f * d, p.bottom, 0.01f)
    }

    @Test fun atTheLeftEdgeThePanelShiftsRightAndIsNeverClipped() {
        val p = panel(0f)
        assertTrue("left ${p.left}", p.left >= 0f)
        assertEquals(4f * d, p.left, 0.01f)
        assertTrue("still over its key", p.left <= keyW && p.right >= 0f)
        assertEquals(8, p.cols)
    }

    @Test fun atTheRightEdgeThePanelShiftsLeftAndIsNeverClipped() {
        val keyLeft = area - keyW
        val p = panel(keyLeft)
        assertTrue("right ${p.right} <= $area", p.right <= area)
        assertEquals(area - 4f * d, p.right, 0.01f)
        assertTrue("still over its key", p.left <= keyLeft + keyW && p.right >= keyLeft)
        assertEquals(8, p.cols)
    }

    @Test fun everyKeyAcrossTheRowKeepsThePanelOnScreenAndOverTheKey() {
        var left = 0f
        while (left + keyW <= area) {
            for (n in listOf(2, 5, 8)) {
                val p = panel(left, count = n, cols = n)
                assertTrue("left $left n=$n: ${p.left}", p.left >= 0f && p.right <= area)
                assertTrue("over the key at $left n=$n", p.left <= left + keyW && p.right >= left)
            }
            left += 7f * d
        }
    }

    @Test fun aFamilyTooWideForTheScreenWrapsIntoRowsInsteadOfClipping() {
        val narrow = 320f * d // a small phone
        val p = PopupGeometry.panel(12, 12, 20f * d, 150f * d, 150f * d + keyW, keyTop, narrow, d)
        assertTrue("fewer columns than asked: ${p.cols}", p.cols < 12)
        assertEquals(Math.ceil(12 / p.cols.toDouble()).toInt(), p.rows)
        assertTrue(p.left >= 0f && p.right <= narrow)
    }

    @Test fun fidelColumnsAreOneRowUpToEightThenBalanced() {
        assertEquals(1, PopupGeometry.fidelColumns(1))
        assertEquals(7, PopupGeometry.fidelColumns(7))
        assertEquals(8, PopupGeometry.fidelColumns(8))
        assertEquals(5, PopupGeometry.fidelColumns(9))
        assertEquals(6, PopupGeometry.fidelColumns(12))
        assertEquals(1, PopupGeometry.fidelColumns(0))
    }

    @Test fun aWideLabelWidensTheCellsAndAOneColumnListKeepsItsRows() {
        val wide = panel(180f * d, count = 3, cols = 3, widest = 60f * d)
        assertEquals(72f * d, wide.cellW, 0.01f)
        val list = PopupGeometry.panel(4, 1, 50f * d, 100f * d, 100f * d + keyW, keyTop, area, d)
        assertEquals(1, list.cols)
        assertEquals(4, list.rows)
        assertEquals(120f * d, list.cellW, 0.01f)
        assertEquals(44f * d, list.cellH, 0.01f)
    }

    @Test fun theCellUnderTheFingerIsFoundIncludingThePaddingAndTheOutside() {
        val p = panel(180f * d)
        for (i in 0 until 8) {
            val x = p.left + p.pad + (i + 0.5f) * p.cellW
            assertEquals(i, p.indexAt(x, p.top + p.height / 2, 8))
        }
        // The padding belongs to the nearest cell; outside the panel is nothing.
        assertEquals(0, p.indexAt(p.left + 1f, p.top + 1f, 8))
        assertEquals(7, p.indexAt(p.right - 1f, p.bottom - 1f, 8))
        assertEquals(-1, p.indexAt(p.left - 1f, p.top + 10f, 8))
        assertEquals(-1, p.indexAt(p.left + 10f, p.bottom + 1f, 8))
        // 9 forms in 5 columns: the last row has four cells; the fifth slot is empty.
        val two = PopupGeometry.panel(9, 5, 20f * d, 180f * d, 180f * d + keyW, keyTop, area, d)
        val lastRowY = two.bottom - two.pad - 1f
        assertEquals(5, two.indexAt(two.left + two.pad + 0.5f * two.cellW, lastRowY, 9))
        assertEquals(8, two.indexAt(two.left + two.pad + 3.5f * two.cellW, lastRowY, 9))
        assertEquals(-1, two.indexAt(two.left + two.pad + 4.5f * two.cellW, lastRowY, 9))
    }
}
