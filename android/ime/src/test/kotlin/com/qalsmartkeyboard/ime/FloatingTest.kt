package com.qalsmartkeyboard.ime

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U2.10 floating mode: the card's width rule at 320, 360, 411 and 600 dp and in landscape, the handle row, the bounds and the
 * clamping of drags past every edge (status and navigation bars included), positions stored as fractions that come back to the
 * same place and stay inside after a screen-size or key-height change, the card in a real stack (hit-testing, drag, TalkBack
 * moves), and the place remembered per orientation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class FloatingTest {
    @After fun resetLabels() = KeyboardLabels.reset()

    private val ctx get() = RuntimeEnvironment.getApplication()
    private val d get() = ctx.resources.displayMetrics.density

    // ------------------------------------------------------------------ the card's width

    /** At 1 px per dp: the card for a screen [screenDp] wide with no side bars. */
    private fun cardDp(screenDp: Int, usableDp: Int = screenDp) = FloatingGeometry.cardWidthPx(screenDp, usableDp, 1f)

    @Test fun theCardIs80PercentBetween300And420DpAndNeverWiderThanTheScreenLessSixteen() {
        assertEquals("320 dp: at least 300", 300, cardDp(320))
        assertEquals("360 dp: at least 300", 300, cardDp(360))
        assertEquals("411 dp: 80 %", 329, cardDp(411))
        assertEquals("600 dp: at most 420", 420, cardDp(600))
        assertEquals("landscape 891 dp: at most 420", 420, cardDp(891))
        // Narrower than 316 dp: the screen minus 16 dp wins over the 300 dp floor.
        assertEquals(284, cardDp(300))
        // Landscape with the navigation bar on the side: still inside the usable width.
        assertEquals(420, cardDp(891, 891 - 48))
        // A usable area much narrower than the screen (a wide cutout and bar): never wider than it less the edge gaps.
        assertEquals(300 - 8, cardDp(360, 300))
        // In px at the density in force.
        assertEquals((329 * d).roundToInt().toFloat(), FloatingGeometry.cardWidthPx((411 * d).roundToInt(), (411 * d).roundToInt(), d).toFloat(), 2f)
    }

    // ------------------------------------------------------------------ the handle row

    @Test fun theHandleRowHasACentredPillAndTheFullWidthButtonAtTheEnd() {
        val h = FloatingGeometry.handle(300, 36, 1f)
        assertEquals(Rect(132, 16, 168, 20), h.pill)
        assertEquals(Rect(252, 0, 300, 36), h.buttonTouch) // 48 wide, the whole row tall
        assertEquals(Rect(260, 2, 292, 34), h.button) // a 32 dp circle centred in it
        val rtl = FloatingGeometry.handle(300, 36, 1f, rtl = true)
        assertEquals(Rect(0, 0, 48, 36), rtl.buttonTouch)
        assertEquals(h.pill, rtl.pill)
    }

    // ------------------------------------------------------------------ bounds, drags and fractions

    /** A 411 x 891 window at 1 px per dp, status bar 24, navigation bar 48. */
    private val window = Rect(0, 0, 411, 891)
    private val bars = Rect(0, 24, 0, 48)
    private val bounds get() = FloatingGeometry.bounds(window.width(), window.height(), bars, 1f)

    @Test fun theBoundsKeepTheCardBelowTheStatusBarAboveTheNavigationBarAndInsideTheSides() {
        assertEquals(Rect(4, 28, 407, 839), bounds)
        // Landscape with the navigation bar on the right and a cutout on the left.
        assertEquals(Rect(36, 28, 891 - 48 - 4, 411 - 4), FloatingGeometry.bounds(891, 411, Rect(32, 24, 48, 0), 1f))
    }

    @Test fun byDefaultTheCardIsCentredAtTheBottomJustAboveTheNavigationBar() {
        val card = FloatingGeometry.place(bounds, 329, 300, FloatingPosition.DEFAULT)
        assertEquals(839, card.bottom)
        assertEquals(bounds.centerX().toFloat(), card.exactCenterX(), 1f)
        assertEquals(Rect(41, 539, 370, 839), card)
    }

    @Test fun dragsPastEveryEdgeAreClamped() {
        val b = bounds
        val w = 329
        val h = 300
        assertEquals(b.left, FloatingGeometry.clamp(b, w, h, -500, 100).x) // left edge
        assertEquals(b.right - w, FloatingGeometry.clamp(b, w, h, 5000, 100).x) // right edge
        assertEquals(b.top, FloatingGeometry.clamp(b, w, h, 50, -500).y) // under the status bar
        assertEquals(b.bottom - h, FloatingGeometry.clamp(b, w, h, 50, 5000).y) // above the navigation bar
        val corner = FloatingGeometry.clamp(b, w, h, -1, -1)
        assertEquals(b.left to b.top, corner.x to corner.y)
        // Inside: unchanged.
        val inside = FloatingGeometry.clamp(b, w, h, 40, 300)
        assertEquals(40 to 300, inside.x to inside.y)
    }

    @Test fun aStoredPlaceComesBackAndStaysInsideAfterAScreenOrKeyHeightChange() {
        val b = bounds
        val first = Rect(20, 100, 20 + 329, 100 + 300)
        val pos = FloatingGeometry.positionOf(b, 329, 300, first.left, first.top)
        assertTrue(pos.x in 0f..1f && pos.y in 0f..1f)
        // The same screen: the same place.
        assertEquals(first, FloatingGeometry.place(b, 329, 300, pos))
        // Every place a drag can reach comes back within a pixel.
        for (x in listOf(b.left, 50, b.right - 329)) for (y in listOf(b.top, 400, b.bottom - 300)) {
            val p = FloatingGeometry.positionOf(b, 329, 300, x, y)
            val back = FloatingGeometry.place(b, 329, 300, p)
            assertEquals(x.toFloat(), back.left.toFloat(), 1f)
            assertEquals(y.toFloat(), back.top.toFloat(), 1f)
        }
        // A smaller screen (360 x 640), a taller card (key height up), landscape: always inside the bounds there.
        for ((win, card) in listOf(Rect(0, 0, 360, 640) to (300 to 300), Rect(0, 0, 411, 891) to (329 to 420), Rect(0, 0, 891, 411) to (420 to 260))) {
            for (p in listOf(pos, FloatingPosition(0f, 0f), FloatingPosition(1f, 1f), FloatingPosition.DEFAULT)) {
                val bb = FloatingGeometry.bounds(win.width(), win.height(), bars, 1f)
                val r = FloatingGeometry.place(bb, card.first, card.second, p)
                assertTrue("$p $r in $bb", bb.contains(r))
            }
        }
    }

    @Test fun aCardTallerThanTheBoundsKeepsItsBottomInPlace() {
        val b = Rect(4, 28, 887, 407) // a landscape phone, 379 tall
        val r = FloatingGeometry.place(b, 420, 400, FloatingPosition(0.5f, 0f))
        assertEquals(b.bottom, r.bottom)
        assertEquals(b.bottom - 400, FloatingGeometry.clamp(b, 420, 400, 0, -999).y)
        assertEquals(1f, FloatingGeometry.positionOf(b, 420, 400, 0, 7).y, 0f)
    }

    @Test fun fractionsAreKeptBetweenZeroAndOne() {
        assertEquals(FloatingPosition(0f, 1f), FloatingPosition.of(-2f, 9f))
        assertEquals(FloatingPosition.DEFAULT, FloatingPosition.of(Float.NaN, Float.NaN))
    }

    // ------------------------------------------------------------------ the card in a stack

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

    private val sink = Sink()

    /** Passthrough with the Arabic layout available (as in OneHandedTest). */
    private class ArabicComposer : Composer by PassthroughComposer() {
        override fun supports(mode: TypingMode) = mode.kind == LayoutKind.ABC || mode.kind == LayoutKind.ARABIC && mode.language == "ar"
        override fun setMode(mode: TypingMode) = supports(mode)
    }

    /** The input view's parts as the service builds them: a stack, the column (card) with the keys and the handle row. */
    private inner class Card(language: String = "en") {
        private val labels = KeyboardLabels.load(ctx)
        val controller = KeyboardController(sink, { listOf(language) }) {}.also {
            if (language == "ar") it.composer = ArabicComposer()
            it.startField(InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0))
        }
        val keys = KeyboardSurface(ctx).also { it.controller = controller }
        val area = KeyAreaView(ctx, keys)
        val handle = FloatingHandleRow(ctx)
        val headroom = View(ctx)
        val column = KeyboardColumn(ctx, headroom, 0) { 0 }.apply {
            addView(headroom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0))
            addView(area, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(handle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val popups = PopupOverlay(ctx).also { keys.overlay = it }
        val stack = OverlayStack(ctx).apply {
            addView(column)
            addView(popups)
        }
        val moves = ArrayList<FloatingPosition>()
        val w = ctx.resources.displayMetrics.widthPixels
        val h = ctx.resources.displayMetrics.heightPixels

        init {
            column.floating = true
            keys.heightFactor = FloatingGeometry.ROW_FACTOR
            stack.floating = true
            stack.safe = Rect(0, (24 * d).roundToInt(), 0, (48 * d).roundToInt())
            stack.onMoved = { moves += it }
            handle.onDragStart = { stack.dragStart() }
            handle.onDrag = { dx, dy -> stack.dragBy(dx, dy) }
            handle.onDragEnd = { stack.dragEnd() }
            handle.onNudge = { dx, dy -> stack.nudge(dx, dy) }
            layout()
        }

        fun layout() {
            stack.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            stack.layout(0, 0, w, h)
        }

        fun card() = stack.cardRect()
    }

    private val t0 = SystemClock.uptimeMillis()

    private fun touch(v: View, action: Int, x: Float, y: Float, at: Long = 0) {
        v.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + at, action, x, y, 0))
    }

    @Test fun theStackSpansTheWindowAndPlacesTheCardCentredAtTheBottom() {
        val c = Card()
        assertEquals(c.w, c.stack.measuredWidth)
        assertEquals(c.h, c.stack.measuredHeight) // the whole height the window offers: the card can go anywhere
        val card = c.card()
        assertEquals(FloatingGeometry.cardWidthPx(c.w, c.w, d), card.width())
        assertTrue(c.stack.bounds().contains(card))
        assertEquals(c.stack.bounds().bottom, card.bottom)
        assertEquals(c.w / 2f, card.exactCenterX(), 2f)
        // The overlay covers the whole stack (popups around the card); the keys are the card's width, the rows 0.85 high.
        assertEquals(Rect(0, 0, c.w, c.h), Rect(c.popups.left, c.popups.top, c.popups.right, c.popups.bottom))
        assertEquals(card.width(), c.keys.width)
        val full = KeyboardSurface(ctx).also { it.controller = c.controller }.preferredHeightPx()
        assertEquals(full * FloatingGeometry.ROW_FACTOR, c.keys.preferredHeightPx().toFloat(), full * 0.02f)
        // The handle row below the keys, inside the card.
        assertEquals((FloatingGeometry.HANDLE_ROW_DP * d).roundToInt(), c.handle.height)
        assertEquals(c.area.bottom, c.handle.top)
        assertEquals(card.height(), c.handle.bottom)
        // It draws, with every theme (gradients and borders too).
        for (t in ThemeCatalog.all) {
            c.column.theme = t
            c.handle.theme = t
            c.keys.theme = t
            c.stack.draw(Canvas(Bitmap.createBitmap(c.w, c.h, Bitmap.Config.ARGB_8888)))
        }
    }

    /** U5.4 on top: a phone held sideways has a 46 dp row pitch; the floating card's rows are 0.85 of it (39.1 dp). */
    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun inPhoneLandscapeTheCardsRowsAre085OfTheLandscapePitch() {
        val c = Card()
        val rows = c.controller.layout.rows.size
        val docked = KeyboardSurface(ctx).also { it.controller = c.controller }.preferredHeightPx()
        val floating = c.keys.preferredHeightPx()
        val pitchDp = (docked - floating) / (rows * (1f - FloatingGeometry.ROW_FACTOR)) / d
        // 46 dp (fewer when a tall layout must fit 55 % of the 411 dp height).
        val expected = minOf(KeyboardMetrics.SHORT_LANDSCAPE_ROW_DP, 411 * KeyboardMetrics.SHORT_LANDSCAPE_SHARE / rows)
        assertEquals(expected, pitchDp, 0.5f)
        // The card: 420 dp, inside the short screen with the bars.
        val card = c.card()
        assertEquals((420 * d).roundToInt(), card.width())
        assertTrue(c.stack.bounds().contains(card))
    }

    @Test fun aTapAtAKeysCentreInTheFloatingCardTypesThatKey() {
        val c = Card()
        val card = c.card()
        for (letter in listOf("q", "p", "a", "l", "z", "m")) {
            val r = c.keys.keyBounds { it.kind == KeyKind.CHAR && it.text == letter }!!
            val x = card.left + c.area.left + c.keys.left + r.centerX()
            val y = card.top + c.area.top + c.keys.top + r.centerY()
            touch(c.stack, MotionEvent.ACTION_DOWN, x, y)
            touch(c.stack, MotionEvent.ACTION_UP, x, y, 30)
        }
        assertEquals("qpalzm", sink.text.toString())
    }

    @Test fun draggingTheHandleMovesTheCardKeepsItInsideAndReportsThePlaceOnce() {
        val c = Card()
        val start = c.card()
        val hx = start.left + c.handle.geometry.pill.exactCenterX()
        val hy = start.top + c.handle.top + c.handle.height / 2f
        touch(c.stack, MotionEvent.ACTION_DOWN, hx, hy)
        touch(c.stack, MotionEvent.ACTION_MOVE, hx - 30 * d, hy - 200 * d, 20)
        val moved = c.card()
        assertEquals(start.left - (30 * d).roundToInt(), moved.left)
        assertEquals(start.top - (200 * d).roundToInt(), moved.top)
        assertTrue(c.moves.isEmpty()) // nothing is saved while the finger moves
        // Far past the top-left corner: stops at the bounds (below the status bar).
        touch(c.stack, MotionEvent.ACTION_MOVE, hx - 5000, hy - 5000, 40)
        val b = c.stack.bounds()
        assertEquals(b.left, c.card().left)
        assertEquals(b.top, c.card().top)
        touch(c.stack, MotionEvent.ACTION_UP, hx - 5000, hy - 5000, 60)
        assertEquals(listOf(FloatingPosition(0f, 0f)), c.moves)
        // A layout pass keeps it there.
        c.layout()
        assertEquals(b.left, c.card().left)
        assertEquals(b.top, c.card().top)
        // Past the bottom-right corner: above the navigation bar, inside the right edge.
        val now = c.card()
        val gx = now.left + c.handle.geometry.pill.exactCenterX()
        val gy = now.top + c.handle.top + c.handle.height / 2f
        touch(c.stack, MotionEvent.ACTION_DOWN, gx, gy, 100)
        touch(c.stack, MotionEvent.ACTION_MOVE, gx + 9000, gy + 9000, 120)
        touch(c.stack, MotionEvent.ACTION_UP, gx + 9000, gy + 9000, 140)
        assertEquals(b.right, c.card().right)
        assertEquals(b.bottom, c.card().bottom)
        assertEquals(FloatingPosition(1f, 1f), c.moves.last())
        // No key was typed by the drags.
        assertEquals("", sink.text.toString())
    }

    @Test fun theFullWidthButtonDocksAndIsANamedButton() {
        val c = Card()
        var expanded = 0
        c.handle.onExpand = { expanded++ }
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        act.setContentView(FrameLayout(act).apply { addView(c.stack, FrameLayout.LayoutParams(c.w, c.h)) })
        c.layout()
        assertTrue(c.handle.expandButton.performClick())
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(1, expanded)
        val info = c.handle.expandButton.createAccessibilityNodeInfo()
        assertEquals("android.widget.Button", info.className)
        assertEquals("Full-width keyboard", c.handle.expandButton.contentDescription)
        // Its target: 48 dp wide at the end of the row, the whole row tall; the drawn circle 32 dp.
        val touch = c.handle.geometry.buttonTouch
        assertEquals((48 * d).roundToInt(), touch.width())
        assertEquals(c.handle.width, touch.right)
        assertEquals((32 * d).roundToInt(), c.handle.geometry.button.width())
    }

    private fun actions(v: View): List<AccessibilityNodeInfo.AccessibilityAction> = v.createAccessibilityNodeInfo().actionList

    private fun perform(v: View, label: String): Boolean {
        val a = actions(v).first { it.label?.toString() == label }
        return v.performAccessibilityAction(a.id, null)
    }

    @Test fun talkBackMovesTheCardByStepsAndStopsAtTheEdges() {
        val c = Card()
        assertEquals("Move keyboard", c.handle.contentDescription)
        assertTrue(c.handle.isFocusable)
        val labels = actions(c.handle).mapNotNull { it.label?.toString() }
        assertTrue(labels.toString(), labels.containsAll(listOf("Move up", "Move down", "Move left", "Move right")))
        val step = (FloatingGeometry.NUDGE_DP * d).roundToInt()
        val start = c.card()
        assertTrue(perform(c.handle, "Move up"))
        assertEquals(start.top - step, c.card().top)
        assertTrue(perform(c.handle, "Move left"))
        assertEquals(maxOf(c.stack.bounds().left, start.left - step), c.card().left) // the centred card has less room than a step
        assertEquals(2, c.moves.size) // each move is saved
        // Down to the bottom again, then once more: clamped, nothing moves.
        perform(c.handle, "Move down")
        val atBottom = c.card()
        assertEquals(c.stack.bounds().bottom, atBottom.bottom)
        val before = c.moves.size
        assertFalse(c.stack.nudge(0, step))
        perform(c.handle, "Move down")
        assertEquals(atBottom, c.card())
        assertEquals(before, c.moves.size)
        // Right many times: stops at the right edge.
        repeat(20) { perform(c.handle, "Move right") }
        assertEquals(c.stack.bounds().right, c.card().right)
    }

    @Test fun focusOrderIsTheKeysThenTheHandleRowThenItsButton() {
        val c = Card()
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        act.setContentView(FrameLayout(act).apply { addView(c.stack, FrameLayout.LayoutParams(c.w, c.h)) })
        c.layout()
        val order = ArrayList<View>().also { c.column.addChildrenForAccessibility(it) }
        assertTrue(order.toString(), c.handle in order)
        assertEquals(c.handle, order.last())
        assertTrue(order.indexOf(c.handle) > order.indexOfFirst { it === c.keys || it === c.area })
        val inRow = ArrayList<View>().also { c.handle.addChildrenForAccessibility(it) }
        assertEquals(listOf<View>(c.handle.expandButton), inRow)
    }

    @Test fun anArabicLayoutRendersAndTypesInTheCard() {
        val c = Card(language = "ar")
        assertEquals(TypingMode("ar", LayoutKind.ARABIC), c.controller.effectiveMode)
        c.stack.layoutDirection = View.LAYOUT_DIRECTION_RTL
        c.keys.layoutDirection = View.LAYOUT_DIRECTION_RTL
        c.layout()
        val card = c.card()
        // Positions are physical: RTL does not move the card.
        assertEquals(c.w / 2f, card.exactCenterX(), 2f)
        c.stack.draw(Canvas(Bitmap.createBitmap(c.w, c.h, Bitmap.Config.ARGB_8888)))
        val r = c.keys.keyBounds { it.kind == KeyKind.CHAR && it.text == "ب" }!!
        val x = card.left + c.area.left + c.keys.left + r.centerX()
        val y = card.top + c.area.top + c.keys.top + r.centerY()
        touch(c.stack, MotionEvent.ACTION_DOWN, x, y)
        touch(c.stack, MotionEvent.ACTION_UP, x, y, 30)
        assertEquals("ب", sink.text.toString())
    }

    @Test fun everyUiLanguageHasTheFloatingStrings() {
        val ids = listOf(
            R.string.floating_move_keyboard, R.string.floating_move_up, R.string.floating_move_down, R.string.floating_move_left,
            R.string.floating_move_right, R.string.floating_moved_up, R.string.floating_moved_down, R.string.floating_moved_left,
            R.string.floating_moved_right, R.string.floating_at_edge,
        )
        for (tag in listOf("en", "am", "ti", "om")) {
            val conf = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
            val lc = ctx.createConfigurationContext(conf)
            for (id in ids) assertFalse("$tag $id", lc.getString(id).isBlank())
            if (tag != "en") assertFalse(tag, lc.getString(R.string.floating_move_keyboard) == "Move keyboard")
        }
    }

    // ------------------------------------------------------------------ remembered per orientation

    private inner class Store(initial: KeyboardSettings = KeyboardSettings.DEFAULT) {
        var settings = initial
        val saves = ArrayList<(KeyboardSettings) -> KeyboardSettings>()
        val prefs = SettingsPreferences({ settings }, saveSettings = { saves += it })
        var landscape = false
        val shapes = KeyboardShapes(prefs) { landscape }

        fun flush() {
            saves.forEach { settings = it(settings) }
            saves.clear()
        }
    }

    @Test fun floatingIsBuiltAndEachOrientationRemembersItsModeAndPlace() {
        val s = Store()
        assertTrue(KeyboardMode.FLOATING in KeyboardShapes.BUILT)
        assertTrue(s.shapes.choose(KeyboardMode.FLOATING))
        assertTrue(s.shapes.current.isFloating)
        assertEquals(FloatingPosition.DEFAULT, s.shapes.current.floating)
        s.shapes.moveFloating(FloatingPosition(0.2f, 0.3f))
        s.flush()
        assertEquals("FLOATING", s.settings.keyboardModePortrait)
        assertEquals(0.2f, s.settings.floatingXPortrait, 0f)
        assertEquals(0.3f, s.settings.floatingYPortrait, 0f)
        // Landscape: its own, full width, the default place.
        s.landscape = true
        assertEquals(KeyboardMode.FULL, s.shapes.current.mode)
        assertEquals(FloatingPosition.DEFAULT, s.shapes.current.floating)
        assertEquals(0.5f, s.settings.floatingXLandscape, 0f)
        s.landscape = false
        assertEquals(KeyboardShape(KeyboardMode.FLOATING, OneHandedSide.RIGHT, FloatingPosition(0.2f, 0.3f)), s.shapes.current)
        // Full width keeps the place for next time; Floating comes back there.
        s.shapes.expand()
        s.flush()
        assertEquals("FULL", s.settings.keyboardModePortrait)
        assertEquals(0.2f, s.settings.floatingXPortrait, 0f)
        s.shapes.choose(KeyboardMode.FLOATING)
        assertEquals(FloatingPosition(0.2f, 0.3f), s.shapes.current.floating)
        // One-handed and floating keep their own: the side stays.
        s.shapes.choose(KeyboardMode.ONE_HANDED)
        assertEquals(OneHandedSide.RIGHT, s.shapes.current.side)
    }
}
