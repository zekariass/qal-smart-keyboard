package com.qalsmartkeyboard.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U5.5 (Figma `38:657`, TB2): the split keyboard drawn and touched on 960, 1280 and 1400 dp wide tablets held sideways. The
 * halves sit at the screen's sides inside 20 dp margins, the rows keep the tablet's height, the middle is empty; a tap at a
 * key's centre types it, a tap in a gap of a half types the nearest key of that half (no dead zones), a tap in the central gap
 * types nothing; both space keys type a space; long-press popups stay on screen; TalkBack reads the left half, then the right.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "sw800dp-w1280dp-h800dp-land-xhdpi")
class SplitSurfaceTest {
    @After fun resetLabels() = KeyboardLabels.reset()

    private val ctx = RuntimeEnvironment.getApplication()
    private val d get() = ctx.resources.displayMetrics.density

    private class Sink : TextSink {
        val text = StringBuilder()
        override fun apply(update: ComposerUpdate) {
            repeat(update.deleteBefore) { if (text.isNotEmpty()) text.setLength(text.length - 1) }
            text.append(update.commit)
        }
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private class Prefs(private val digits: Boolean) : InMemoryModePreferences() {
        override val numberRow: Boolean get() = digits
    }

    private inner class Keys(numberRow: Boolean = true, inputType: Int = InputType.TYPE_CLASS_TEXT) {
        val sink = Sink()
        val controller = KeyboardController(sink, { listOf("en") }, Prefs(numberRow)) {}.also {
            KeyboardLabels.load(ctx)
            it.startField(InputProfile.from(inputType, 0, false, 0))
        }
        val surface = KeyboardSurface(ctx).also {
            it.controller = controller
            it.split = true
        }
        val widthDp = ctx.resources.configuration.screenWidthDp
        val w = (widthDp * d).toInt()

        init {
            surface.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            surface.layout(0, 0, surface.measuredWidth, surface.measuredHeight)
            surface.draw(Canvas(Bitmap.createBitmap(w, maxOf(1, surface.measuredHeight), Bitmap.Config.ARGB_8888)))
        }

        val placed get() = surface.placedKeys()
        val halves get() = surface.placedHalves()

        fun half(h: SplitHalf): List<Pair<Key, RectF>> = placed.zip(halves).filter { it.second.second == h }.map { it.first }

        private val t0 = SystemClock.uptimeMillis()

        fun tap(x: Float, y: Float) {
            surface.dispatchTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, x, y, 0))
            surface.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 30, MotionEvent.ACTION_UP, x, y, 0))
        }
    }

    // ------------------------------------------------------------------ geometry at 960, 1280 and 1400 dp

    private fun checkGeometry() {
        val k = Keys()
        val cfg = ctx.resources.configuration
        val left = k.half(SplitHalf.LEFT)
        val right = k.half(SplitHalf.RIGHT)
        assertEquals("every key is in a half", k.placed.size, left.size + right.size)
        // Rows: the tablet's landscape pitch (52 dp keys + 8 dp gap at most), fitted so the bar and keys stay within 40 % of
        // the height (U5.5b), never below the 40 dp-key pitch of 48 dp.
        val rows = 5
        val pitch = minOf(60f, maxOf(48f, (cfg.screenHeightDp * 0.40f - 48f - 8f) / rows))
        assertEquals(rows * pitch + 6f, k.surface.measuredHeight / d, 0.1f)
        for ((_, r) in k.placed) assertEquals(pitch - 8f, r.height() / d, 0.05f)
        val margin = 20f * d
        val tops = k.placed.map { it.second.top }.distinct().sorted()
        assertEquals(rows, tops.size)
        var widest = 0f
        for (top in tops) {
            val l = left.filter { it.second.top == top }.sortedBy { it.second.left }
            val r = right.filter { it.second.top == top }.sortedBy { it.second.left }
            assertEquals("${k.widthDp}: left half at the margin", margin, l.first().second.left, 0.5f)
            assertEquals("${k.widthDp}: right half at the margin", k.w - margin, r.last().second.right, 0.5f)
            for (half in listOf(l, r)) half.zipWithNext().forEach { (a, b) -> assertEquals(KeyboardMetrics.KEY_GAP_DP * d, b.second.left - a.second.right, 0.5f) }
            widest = maxOf(widest, l.last().second.right - l.first().second.left, r.last().second.right - r.first().second.left)
        }
        assertEquals("${k.widthDp}: the widest half-row", SplitKeyboard.halfWidthDp(k.widthDp.toFloat(), 20f) * d, widest, 1f)
        // One key unit: every single-width key is as wide as every other, in both halves.
        val unitKeys = k.placed.filter { it.first.weight == 1f && it.first.kind == KeyKind.CHAR }.map { it.second.width() }
        assertTrue(unitKeys.max() - unitKeys.min() < 0.5f)
        // The middle is empty and at least 48 dp wide.
        val leftEdge = left.maxOf { it.second.right }
        val rightEdge = right.minOf { it.second.left }
        assertTrue("${k.widthDp}: gap ${(rightEdge - leftEdge) / d} dp", rightEdge - leftEdge >= SplitKeyboard.MIN_GAP_DP * d)
        assertTrue(k.placed.none { (_, r) -> r.right > leftEdge && r.left < rightEdge })
    }

    @Test @Config(qualifiers = "sw600dp-w960dp-h600dp-land-xhdpi")
    fun geometryAt960dp() = checkGeometry()

    @Test fun geometryAt1280dp() {
        checkGeometry()
        // The frame's numbers: a 384 dp half (30 % of 1280), letter keys about 64 dp wide with its 6 dp gap, 66.5 dp with 4 dp.
        val k = Keys()
        val q = k.placed.first { it.first.label == "q" }.second
        assertEquals(66.5f, q.width() / d, 1f)
        assertEquals(384f, SplitKeyboard.halfWidthDp(1280f, 20f), 0.01f)
    }

    @Test @Config(qualifiers = "sw840dp-w1400dp-h840dp-land-xhdpi")
    fun geometryAt1400dp() {
        checkGeometry()
        assertEquals(SplitKeyboard.MAX_HALF_DP, SplitKeyboard.halfWidthDp(1400f, 20f), 0.01f)
    }

    @Test fun theHalfWidthRuleIsClampedAndKeepsTheMiddleOpen() {
        assertEquals(288f, SplitKeyboard.halfWidthDp(960f, 20f), 0.01f)
        assertEquals(SplitKeyboard.MIN_HALF_DP, SplitKeyboard.halfWidthDp(900f, 20f), 0.01f)
        assertEquals(SplitKeyboard.MAX_HALF_DP, SplitKeyboard.halfWidthDp(2000f, 20f), 0.01f)
        // A narrow sideways screen: the halves give way to the 48 dp middle.
        assertEquals((600f - 40f - 48f) / 2, SplitKeyboard.halfWidthDp(600f, 20f), 0.01f)
    }

    // ------------------------------------------------------------------ touches

    @Test fun aTapAtEachKeysCentreHitsThatKey() {
        val k = Keys()
        for ((key, r) in k.placed) assertSame("${key.label} ${key.kind}", key, k.surface.keyAt(r.centerX(), r.centerY()))
    }

    @Test fun everyPointOfAHalfHitsAKeyOfThatHalfAndTheMiddleHitsNone() {
        val k = Keys()
        val left = k.half(SplitHalf.LEFT)
        val right = k.half(SplitHalf.RIGHT)
        val leftKeys = left.map { it.first }.toSet()
        val rightKeys = right.map { it.first }.toSet()
        val leftEnd = left.maxOf { it.second.right } + KeyboardMetrics.KEY_GAP_DP / 2 * d
        val rightStart = right.minOf { it.second.left } - KeyboardMetrics.KEY_GAP_DP / 2 * d
        val step = 3f * d
        var y = 0.5f
        var checked = 0
        while (y < k.surface.height) {
            var x = 0.5f
            while (x < k.w) {
                val hit = k.surface.keyAt(x, y)
                when {
                    x < leftEnd - 1f -> assertTrue("($x, $y) left", hit != null && hit in leftKeys)
                    x > rightStart + 1f -> assertTrue("($x, $y) right", hit != null && hit in rightKeys)
                    x > leftEnd + 1f && x < rightStart - 1f -> assertNull("($x, $y) middle", hit)
                }
                checked++
                x += step
            }
            y += step
        }
        assertTrue(checked > 1000)
        // A gap inside a half (between q and w, beside the first key of a shorter half-row) goes to the nearest key of that half.
        val q = left.first { it.first.label == "q" }.second
        val w = left.first { it.first.label == "w" }.second
        assertEquals("q", k.surface.keyAt(q.right + 1f, q.centerY())!!.label)
        assertEquals("w", k.surface.keyAt(w.left - 1f, w.centerY())!!.label)
        val h = right.first { it.first.label == "h" }.second
        assertEquals("h", k.surface.keyAt(h.left - 2f * d, h.centerY())!!.label)
    }

    @Test fun tapsTypeInBothHalvesBothSpacesWorkAndTheMiddleTypesNothing() {
        val k = Keys()
        fun centre(label: String) = k.placed.first { it.first.label == label }.second
        k.tap(k.w / 2f, k.surface.height / 2f)
        k.tap(k.w / 2f, centre("q").centerY())
        assertEquals("", k.sink.text.toString())
        k.tap(centre("q").centerX(), centre("q").centerY())
        k.tap(centre("p").centerX(), centre("p").centerY())
        val spaces = k.placed.filter { it.first.kind == KeyKind.SPACE }
        assertEquals(2, spaces.size)
        for ((_, r) in spaces) k.tap(r.centerX(), r.centerY())
        assertEquals("qp  ", k.sink.text.toString())
    }

    @Test fun aLongPressAtEitherOuterEdgeKeepsThePopupOnScreen() {
        val k = Keys(numberRow = false) // the top row's keys carry the digits on a long press
        val field = KeyboardSurface::class.java.getDeclaredField("popupRect").apply { isAccessible = true }
        val fire = KeyboardSurface::class.java.getDeclaredMethod("fireLongPress").apply { isAccessible = true }
        val t0 = SystemClock.uptimeMillis()
        for (label in listOf("q", "p")) {
            val r = k.placed.first { it.first.label == label }.second
            k.surface.dispatchTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, r.centerX(), r.centerY(), 0))
            // The surface is not in a window here, so its posted long press would wait for one: fire it as the timer would.
            fire.invoke(k.surface)
            val popup = field.get(k.surface) as RectF
            assertTrue("$label popup $popup", popup.width() > 0f && popup.left >= 0f && popup.right <= k.w)
            k.surface.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 900, MotionEvent.ACTION_UP, r.centerX(), r.centerY(), 0))
        }
        // Releasing on the preselected digit typed it.
        assertEquals("10", k.sink.text.toString())
    }

    // ------------------------------------------------------------------ pages, TalkBack

    @Test fun theSymbolsPagesSplitAndTheDialPadStaysWhole() {
        val k = Keys()
        k.controller.onKey(k.controller.layout.rows.flatten().first { it.kind == KeyKind.TO_SYMBOLS })
        k.surface.onLayoutChanged()
        assertEquals(Page.SYMBOLS, k.controller.layout.page)
        assertTrue(k.halves.all { it.second != null })
        assertEquals(2, k.placed.count { it.first.kind == KeyKind.SPACE })
        val pad = Keys(inputType = InputType.TYPE_CLASS_NUMBER)
        assertEquals(Page.NUMBER, pad.controller.layout.page)
        assertTrue(pad.halves.all { it.second == null })
        assertNotNull(pad.surface.keyAt(pad.w / 2f, pad.surface.height / 2f))
    }

    @Test fun talkBackReadsTheLeftHalfThenTheRightAndBothSpacesAreSpace() {
        val k = Keys()
        val order = k.halves.map { it.second }
        val firstRight = order.indexOf(SplitHalf.RIGHT)
        assertTrue(firstRight > 0)
        assertTrue(order.take(firstRight).all { it == SplitHalf.LEFT } && order.drop(firstRight).all { it == SplitHalf.RIGHT })
        // Row by row inside each half.
        val leftTops = k.half(SplitHalf.LEFT).map { it.second.top }
        assertEquals(leftTops.sorted(), leftTops)
        val spoken = k.placed.filter { it.first.kind == KeyKind.SPACE }.map { k.surface.spokenFor(it.first) }
        assertEquals(2, spoken.size)
        assertTrue(spoken.toString(), spoken.all { it.startsWith(ctx.getString(R.string.kb_key_space)) })
    }

    @Test fun joiningAndSplittingAgainKeepsWhatIsTyped() {
        val k = Keys()
        fun tapLabel(label: String) = k.placed.first { it.first.label == label }.second.let { k.tap(it.centerX(), it.centerY()) }
        tapLabel("h")
        k.surface.split = false
        k.surface.layout(0, 0, k.surface.measuredWidth, k.surface.measuredHeight)
        assertTrue(k.halves.all { it.second == null })
        tapLabel("i")
        k.surface.split = true
        assertTrue(k.halves.all { it.second != null })
        assertEquals("hi", k.sink.text.toString())
    }

    @Test fun theKeyAreaSplitsTheKeysOnlyInSplitMode() {
        val k = Keys()
        val area = KeyAreaView(ctx, k.surface)
        for ((mode, split) in listOf(KeyboardMode.FULL to false, KeyboardMode.SPLIT to true, KeyboardMode.ONE_HANDED to false, KeyboardMode.FLOATING to false)) {
            area.shape = KeyboardShape(mode)
            assertEquals("$mode", split, k.surface.split)
        }
        // Split has no rail: the keys take the whole key area.
        area.shape = KeyboardShape(KeyboardMode.SPLIT)
        area.measure(View.MeasureSpec.makeMeasureSpec(k.w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        area.layout(0, 0, area.measuredWidth, area.measuredHeight)
        assertEquals(k.w, area.keys.width)
        assertEquals(View.GONE, area.switchButton.visibility)
    }
}
