package com.qalsmartkeyboard.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.text.InputType
import android.view.View
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U5.5 (Figma `38:331`, TB1): a tablet held upright keeps the phone's layout with 60 dp keys and 24 dp side margins, and the
 * keyboard (bar and keys) stays under 40 % of the screen height, the rows shrinking when a layout would not fit. Held
 * sideways the full-width keyboard has 52 dp keys and 20 dp margins. Phones do not change (KeyboardLandscapeTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "sw800dp-w800dp-h1280dp-port-xhdpi")
class TabletKeyboardTest {
    @After fun resetLabels() = KeyboardLabels.reset()

    private val ctx = RuntimeEnvironment.getApplication()
    private val d get() = ctx.resources.displayMetrics.density

    private class Sink : TextSink {
        override fun apply(update: ComposerUpdate) {}
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private class Prefs(private val digits: Boolean, private val scale: Float) : InMemoryModePreferences() {
        override val numberRow: Boolean get() = digits
        override val keyHeightScale: Float get() = scale
    }

    private inner class Keys(numberRow: Boolean = true, scale: Float = 1f) {
        val controller = KeyboardController(Sink(), { listOf("en") }, Prefs(numberRow, scale)) {}.also {
            KeyboardLabels.load(ctx)
            it.startField(InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0))
        }
        val surface = KeyboardSurface(ctx).also { it.controller = controller }
        val cfg = ctx.resources.configuration
        val w = (cfg.screenWidthDp * d).toInt()

        init {
            surface.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            surface.layout(0, 0, surface.measuredWidth, surface.measuredHeight)
            surface.draw(Canvas(Bitmap.createBitmap(w, maxOf(1, surface.measuredHeight), Bitmap.Config.ARGB_8888)))
        }

        fun rows(): List<List<Pair<Key, RectF>>> = surface.placedKeys().groupBy { it.second.top }.toSortedMap().values.toList()

        /** Bar and keys, dp. */
        fun keyboardDp(): Float = KeyboardMetrics.barHeightDp(cfg.screenWidthDp, cfg.screenHeightDp) + surface.measuredHeight / d
    }

    private fun checkMargins(k: Keys, sideDp: Float) {
        for (row in k.rows()) {
            assertEquals(sideDp * d, row.first().second.left, 0.5f)
            assertEquals(k.w - sideDp * d, row.last().second.right, 0.5f)
        }
    }

    @Test fun a10InchTabletHeldUprightHas60DpKeysAnd24DpMarginsUnder40Percent() {
        val k = Keys()
        assertEquals(5, k.rows().size)
        for (row in k.rows()) for ((key, r) in row) if (!key.isSpacer) assertEquals(60f, r.height() / d, 0.05f)
        checkMargins(k, 24f)
        assertEquals(48f, KeyboardMetrics.barHeightDp(800, 1280), 0f)
        assertTrue("${k.keyboardDp()} dp", k.keyboardDp() < 0.40f * 1280)
        // The same layout as the phone: the keys share the row by weight.
        for (row in k.rows()) {
            val total = row.sumOf { it.first.weight.toDouble() }.toFloat()
            val unit = (k.w - 2 * (24f - KeyboardMetrics.KEY_GAP_DP / 2) * d) / total
            for ((key, r) in row) assertEquals(unit * key.weight - KeyboardMetrics.KEY_GAP_DP * d, r.width(), 0.5f)
        }
    }

    @Test @Config(qualifiers = "sw600dp-w600dp-h960dp-port-xhdpi")
    fun aSmallTabletShrinksTheRowsToStayUnder40Percent() {
        val k = Keys()
        assertEquals(5, k.rows().size)
        assertTrue("${k.keyboardDp()} dp", k.keyboardDp() < 0.40f * 960)
        val keyDp = k.rows().first().first().second.height() / d
        assertTrue("$keyDp dp", keyDp < 60f && keyDp > 50f)
        checkMargins(k, 24f)
        // Without the number row the four rows fit at 60 dp.
        val four = Keys(numberRow = false)
        assertEquals(4, four.rows().size)
        for (row in four.rows()) for ((key, r) in row) if (!key.isSpacer) assertEquals(60f, r.height() / d, 0.05f)
        assertTrue(four.keyboardDp() < 0.40f * 960)
    }

    @Test fun theKeyHeightSettingScalesTheTabletRows() {
        assertEquals(68f * 0.8f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP * 0.8f, 0.8f, 5, 800, 1280, 800), 0.01f)
        assertEquals(68f * 1.3f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP * 1.3f, 1.3f, 5, 800, 1280, 800), 0.01f)
        val tall = Keys(scale = 1.3f)
        assertEquals(68f * 1.3f - 8f, tall.rows().first().first().second.height() / d, 0.1f)
    }

    @Test fun theTabletRuleUsesTheSmallestWidth() {
        assertTrue(KeyboardMetrics.isTablet(600, 960, 552)) // a 600 dp tablet held sideways: its height is under 600 with the bars
        assertFalse(KeyboardMetrics.isTablet(411, 891, 411))
        assertTrue(KeyboardMetrics.isTablet(0, 1280, 800))
        assertFalse(KeyboardMetrics.isTablet(0, 914, 411))
        // That tablet's five landscape rows would fit under 40 % only at 33 dp pitch: the floor (40 dp keys) holds them at 48 dp.
        assertEquals(KeyboardMetrics.TABLET_LANDSCAPE_MIN_ROW_DP, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 960, 552, 600), 0.01f)
    }

    @Test fun oneHandedAndFloatingKeepTheNarrowEdge() {
        val k = Keys()
        val area = KeyAreaView(ctx, k.surface)
        area.shape = KeyboardShape(KeyboardMode.ONE_HANDED)
        area.measure(View.MeasureSpec.makeMeasureSpec(k.w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        area.layout(0, 0, area.measuredWidth, area.measuredHeight)
        for (row in k.rows()) assertEquals(3f * d + KeyboardMetrics.KEY_GAP_DP / 2 * d, row.first().second.left, 0.5f)
        area.shape = KeyboardShape(KeyboardMode.FULL)
        area.measure(View.MeasureSpec.makeMeasureSpec(k.w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        area.layout(0, 0, area.measuredWidth, area.measuredHeight)
        checkMargins(k, 24f)
    }

    @Test @Config(qualifiers = "sw800dp-w1280dp-h800dp-land-xhdpi")
    fun heldSidewaysAtFullWidthTheNumberRowKeysAre44_8DpWith20DpMargins() {
        // U5.5b: five rows fitted so the bar and keys stay within 40 % of 800 dp (pitch 52.8 dp, keys 44.8 dp).
        val k = Keys()
        for (row in k.rows()) for ((key, r) in row) if (!key.isSpacer) assertEquals(44.8f, r.height() / d, 0.05f)
        checkMargins(k, 20f)
        assertTrue("${k.keyboardDp()} dp", k.keyboardDp() <= 0.40f * 800)
    }

    @Test @Config(qualifiers = "sw800dp-w1280dp-h800dp-land-xhdpi")
    fun heldSidewaysWithoutTheNumberRowTheKeysKeepTheirTop52Dp() {
        val k = Keys(numberRow = false)
        assertEquals(4, k.rows().size)
        for (row in k.rows()) for ((key, r) in row) if (!key.isSpacer) assertEquals(52f, r.height() / d, 0.05f)
        assertTrue("${k.keyboardDp()} dp", k.keyboardDp() <= 0.40f * 800)
    }

    @Test fun theLandscapeTabletBudgetIs40PercentWithAFloorAndTheOldCeiling() {
        val bar = 48f
        for ((w, h) in listOf(1280 to 800, 1440 to 900, 1366 to 1024, 1280 to 720, 960 to 600)) {
            for (rows in 4..6) {
                val pitch = KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, rows, w, h, minOf(w, h))
                assertTrue("$w x $h x $rows rows: pitch $pitch above the 52 dp keys", pitch <= 60.001f)
                assertTrue("$w x $h x $rows rows: pitch $pitch below the 40 dp keys", pitch >= 47.99f)
                if (pitch > 48.01f) assertTrue("$w x $h x $rows rows: ${bar + rows * pitch} of $h", bar + rows * pitch + 6f <= 0.40f * h + 0.01f)
            }
        }
        // 1440 x 900: 360 - 56 = 304 dp for 5 rows is 60.8 per row, so the ceiling of 52 dp keys holds.
        assertEquals(60f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 1440, 900, 900), 0.01f)
        // Floor on a short window; six rows on 1280 x 800 (an Ethiopic layout with an extra row) keep 40 dp keys.
        assertEquals(48f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 1280, 600, 600), 0.01f)
        assertEquals(48f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 6, 1280, 800, 800), 0.01f)
        // The key-height setting scales the fitted pitch, as everywhere else.
        assertEquals(52.8f * 1.3f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP * 1.3f, 1.3f, 5, 1280, 800, 800), 0.01f)
        assertEquals(52.8f * 0.8f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP * 0.8f, 0.8f, 5, 1280, 800, 800), 0.01f)
    }

    @Test fun phoneLandscapeAndTabletPortraitNumbersAreUnchangedByU55b() {
        // Phone landscape (U5.4): 46 dp pitch, held to 55 % for many rows.
        assertEquals(46f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 4, 914, 411, 411), 0.001f)
        assertEquals(411 * 0.55f / 5, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 914, 411, 411), 0.001f)
        assertEquals(360 * 0.55f / 6, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 6, 640, 360, 360), 0.001f)
        // Tablet portrait (U5.5): 68 dp pitch; 5 rows on 800 x 1280 fit, on 600 x 960 shrink to (384 - 48 - 8) / 5.
        assertEquals(68f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 800, 1280, 800), 0.001f)
        assertEquals((960 * 0.40f - 48f - 8f) / 5, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 600, 960, 600), 0.001f)
        // A wide non-tablet screen (landscape factor and 42 % share) and phone portrait.
        assertEquals(42f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 960, 540, 540), 0.001f)
        assertEquals(56f, KeyboardMetrics.rowHeightDp(KeyboardMetrics.ROW_DP, 1f, 5, 411, 914, 411), 0.001f)
    }
}
