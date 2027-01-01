package com.qalsmartkeyboard.ime

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import kotlin.math.abs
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
 * U2.9 one-handed mode (Figma `20:1484`): the key area's geometry at 360, 411 and 600 dp, the rail and its buttons, hit-testing
 * in the shifted keys, popups kept on screen, TalkBack names and order, RTL, and the shape remembered per orientation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class OneHandedTest {
    @After fun resetLabels() = KeyboardLabels.reset()

    private val ctx get() = RuntimeEnvironment.getApplication()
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

    /** Passthrough with the Arabic layout available (the real core is covered by ArabicKeyboardTest). */
    private class ArabicComposer : Composer by PassthroughComposer() {
        override fun supports(mode: TypingMode) = mode.kind == LayoutKind.ABC || mode.kind == LayoutKind.ARABIC && mode.language == "ar"
        override fun setMode(mode: TypingMode) = supports(mode)
    }

    private val sink = Sink()

    private fun controller(language: String = "en"): KeyboardController {
        KeyboardLabels.load(ctx)
        val c = KeyboardController(sink, { listOf(language) }) {}
        if (language == "ar") c.composer = ArabicComposer()
        c.startField(InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0))
        return c
    }

    private fun area(shape: KeyboardShape, language: String = "en"): KeyAreaView {
        val c = controller(language)
        return KeyAreaView(ctx, KeyboardSurface(ctx).also { it.controller = c }).also { it.shape = shape }
    }

    private fun KeyAreaView.measureAndLayout(widthPx: Int): KeyAreaView {
        measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
        return this
    }

    private fun View.bounds() = Rect(left, top, right, bottom)

    private val right = KeyboardShape(KeyboardMode.ONE_HANDED, OneHandedSide.RIGHT)
    private val left = KeyboardShape(KeyboardMode.ONE_HANDED, OneHandedSide.LEFT)

    // ------------------------------------------------------------------ the frame itself

    @Test fun atTheFramesSizeThePartsAreWhereTheDesignDrawsThem() {
        // 20:1484 at 1 px per dp: 410 x 230 below the bar, keys 346 on the right, rail 64, buttons 44 at x 10, y 63 and 123.
        val g = OneHandedGeometry.layout(410, 230, right, 1f)
        assertEquals(Rect(64, 0, 410, 230), g.keys)
        assertEquals(Rect(0, 0, 64, 230), g.rail)
        assertEquals(Rect(10, 63, 54, 107), g.switchButton)
        assertEquals(Rect(10, 123, 54, 167), g.expandButton)
        val l = OneHandedGeometry.layout(410, 230, left, 1f)
        assertEquals(Rect(0, 0, 346, 230), l.keys)
        assertEquals(Rect(346, 0, 410, 230), l.rail)
        assertEquals(Rect(356, 63, 400, 107), l.switchButton)
        assertEquals(Rect(356, 123, 400, 167), l.expandButton)
        // Full width: the keys fill it, no rail.
        val f = OneHandedGeometry.layout(410, 230, KeyboardShape.DEFAULT, 1f)
        assertEquals(Rect(0, 0, 410, 230), f.keys)
        assertTrue(f.rail.isEmpty)
    }

    @Test fun aNarrowKeyboardStillGetsARailWideEnoughForTheButtons() {
        val g = OneHandedGeometry.layout(200, 230, right, 1f)
        assertEquals(OneHandedGeometry.MIN_RAIL_DP.roundToInt(), g.rail.width())
        assertTrue(g.rail.contains(g.switchButton) && g.rail.contains(g.expandButton))
    }

    // ------------------------------------------------------------------ geometry at 360, 411 and 600 dp

    /** The real key area at the screen width: keys about 84 %, docked; rail and buttons; row heights and keys in bounds. */
    private fun checkGeometry(widthDp: Int) {
        val w = (widthDp * d).roundToInt()
        val full = area(KeyboardShape.DEFAULT).measureAndLayout(w)
        val fullKeyHeight = full.keys.measuredHeight
        assertEquals(w, full.keys.width)
        assertEquals(full.keys.preferredHeightPx(), full.measuredHeight)
        assertEquals(View.GONE, full.switchButton.visibility)
        assertEquals(View.GONE, full.expandButton.visibility)
        for (shape in listOf(right, left)) {
            val a = area(shape).measureAndLayout(w)
            val keys = a.keys.bounds()
            val expectedKeys = (w * 346f / 410f).roundToInt()
            assertEquals("$widthDp dp $shape keys width", expectedKeys, keys.width())
            assertEquals("$widthDp dp: about 84 %", 0.844f, keys.width() / w.toFloat(), 0.005f)
            // Same height as full width: the rows keep their height.
            assertEquals(fullKeyHeight, keys.height())
            assertEquals(fullKeyHeight, a.measuredHeight)
            assertEquals(a.keys.preferredHeightPx(), a.measuredHeight)
            val rail = a.geometry.rail
            assertEquals(w - expectedKeys, rail.width())
            if (shape.side == OneHandedSide.RIGHT) {
                assertEquals(w, keys.right)
                assertEquals(Rect(0, 0, w - expectedKeys, a.height), rail)
            } else {
                assertEquals(0, keys.left)
                assertEquals(Rect(expectedKeys, 0, w, a.height), rail)
            }
            // The buttons: 44 dp circles centred across the rail, 16 dp apart, the pair centred in the height.
            val sw = a.geometry.switchButton
            val ex = a.geometry.expandButton
            val b = (44 * d).roundToInt()
            assertEquals(b, sw.width())
            assertEquals(b, ex.height())
            assertTrue(abs(sw.centerX() - rail.centerX()) <= 1)
            assertEquals(sw.centerX(), ex.centerX())
            assertEquals((16 * d).roundToInt(), ex.top - sw.bottom)
            assertTrue(abs((sw.top + ex.bottom) / 2 - a.height / 2) <= 1)
            // Their views: visible, inside the rail, touch targets at least 48 dp tall and the circle inside.
            for ((v, circle) in listOf(a.switchButton to sw, a.expandButton to ex)) {
                assertEquals(View.VISIBLE, v.visibility)
                val r = v.bounds()
                assertTrue("$r in $rail", rail.contains(r))
                assertTrue(r.contains(circle))
                assertTrue(r.height() >= (48 * d).toInt())
            }
            // Every key lies inside the narrowed keys; none crosses into the rail.
            for (k in a.keys.controller!!.layout.rows.flatten().filter { !it.isSpacer }) {
                val kr = a.keys.keyBounds { it === k }!!
                assertTrue("$k $kr", kr.left >= 0f && kr.right <= keys.width() && kr.top >= 0f && kr.bottom <= keys.height())
            }
            // It draws.
            a.draw(Canvas(Bitmap.createBitmap(w, a.measuredHeight, Bitmap.Config.ARGB_8888)))
        }
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun geometryAt360dp() = checkGeometry(360)

    @Test fun geometryAt411dp() = checkGeometry(411)

    @Test @Config(qualifiers = "w600dp-h960dp-xhdpi")
    fun geometryAt600dp() = checkGeometry(600)

    @Test fun everyThemeDrawsTheRail() {
        val w = (411 * d).roundToInt()
        for (t in ThemeCatalog.all) {
            val a = area(right).also { it.theme = t }.measureAndLayout(w)
            a.draw(Canvas(Bitmap.createBitmap(w, a.measuredHeight, Bitmap.Config.ARGB_8888)))
        }
    }

    // ------------------------------------------------------------------ touches

    private val down = SystemClock.uptimeMillis()

    private fun tap(v: View, x: Float, y: Float) {
        v.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        v.dispatchTouchEvent(MotionEvent.obtain(down, down + 30, MotionEvent.ACTION_UP, x, y, 0))
    }

    /** A tap at a key's centre in the key area's coordinates (the keys are shifted by the rail on the left). */
    private fun tapKey(a: KeyAreaView, which: (Key) -> Boolean) {
        val r: RectF = a.keys.keyBounds(which)!!
        tap(a, a.keys.left + r.centerX(), a.keys.top + r.centerY())
    }

    @Test fun aTapAtAKeysCentreTypesThatKeyWithTheKeysDockedEitherSide() {
        val w = (411 * d).roundToInt()
        for (shape in listOf(right, left, KeyboardShape.DEFAULT)) {
            sink.text.setLength(0)
            val a = area(shape).measureAndLayout(w)
            if (shape.side == OneHandedSide.RIGHT && shape.oneHanded) assertTrue(a.keys.left > 0)
            for (letter in listOf("q", "p", "a", "l", "z", "m")) tapKey(a) { it.kind == KeyKind.CHAR && it.text == letter }
            assertEquals("$shape", "qpalzm", sink.text.toString())
        }
    }

    @Test fun theRailButtonsSwitchAndExpandAndTheRailItselfTypesNothing() {
        val a = attached(area(right)) // a click is posted: it runs only in a window
        var switched = 0
        var expanded = 0
        a.onSwitchSide = { switched++ }
        a.onExpand = { expanded++ }
        tap(a, a.geometry.switchButton.exactCenterX(), a.geometry.switchButton.exactCenterY())
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(1, switched)
        tap(a, a.geometry.expandButton.exactCenterX(), a.geometry.expandButton.exactCenterY())
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(1, expanded)
        // The empty rail above the buttons is the keyboard's: no key is typed, nothing else happens.
        tap(a, a.geometry.rail.exactCenterX(), 2f * d)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals("", sink.text.toString())
        assertEquals(1, switched)
        assertEquals(1, expanded)
    }

    @Test fun anArabicLayoutRendersTypesAndDocksOnThePhysicalSideInRtl() {
        val w = (411 * d).roundToInt()
        for (shape in listOf(right, left)) {
            sink.text.setLength(0)
            val a = area(shape, language = "ar")
            a.layoutDirection = View.LAYOUT_DIRECTION_RTL
            a.keys.layoutDirection = View.LAYOUT_DIRECTION_RTL
            a.measureAndLayout(w)
            assertEquals(TypingMode("ar", LayoutKind.ARABIC), a.keys.controller!!.effectiveMode)
            // The side is physical: RTL does not flip it.
            if (shape.side == OneHandedSide.RIGHT) assertEquals(w, a.keys.right) else assertEquals(0, a.keys.left)
            a.draw(Canvas(Bitmap.createBitmap(w, a.measuredHeight, Bitmap.Config.ARGB_8888)))
            tapKey(a) { it.kind == KeyKind.CHAR && it.text == "ب" }
            assertEquals("ب", sink.text.toString())
        }
    }

    // ------------------------------------------------------------------ popups stay on screen

    @Test fun previewsAndLongPressPopupsOfTheEdgeKeysStayOnScreen() {
        val w = (411 * d).roundToInt()
        for (shape in listOf(right, left)) {
            val a = area(shape).measureAndLayout(w)
            val rows = a.keys.controller!!.layout.rows
            val edgeKeys = rows.flatMap { row -> listOfNotNull(row.firstOrNull { !it.isSpacer }, row.lastOrNull { !it.isSpacer }) }
            for (k in edgeKeys) {
                val r = a.keys.keyBounds { it === k }!!
                val dx = a.keys.left.toFloat()
                // The preview bubble: clamped into the full-width overlay.
                val pw = KeyPreview.width(r.width(), 40f * d)
                val at = KeyPreview.place(r.left + dx, r.right + dx, r.top, pw, 56f * d, 8f * d, w.toFloat(), 0f)
                assertTrue("$k preview ${at.left}", at.left >= 0f && at.left + pw <= w)
                // A long-press panel of five items: kept inside the keys, so inside the screen once shifted.
                val p = PopupGeometry.panel(5, 5, 20f * d, r.left, r.right, r.top, a.keys.width.toFloat(), d)
                assertTrue("$k popup ${p.left}..${p.right}", p.left + dx >= 0f && p.right + dx <= w)
            }
        }
    }

    // ------------------------------------------------------------------ TalkBack

    private fun attached(a: KeyAreaView): KeyAreaView {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        act.setContentView(FrameLayout(act).apply { addView(a, FrameLayout.LayoutParams((411 * d).roundToInt(), FrameLayout.LayoutParams.WRAP_CONTENT)) })
        a.measureAndLayout((411 * d).roundToInt())
        return a
    }

    private fun info(v: View): AccessibilityNodeInfo = v.createAccessibilityNodeInfo()

    @Test fun theRailButtonsAreNamedButtonsAndComeAfterTheKeysOnTheRightBeforeThemOnTheLeft() {
        val a = attached(area(right))
        assertEquals("Move keyboard to the left side", a.switchButton.contentDescription)
        assertEquals("Full-width keyboard", a.expandButton.contentDescription)
        assertEquals("android.widget.Button", info(a.switchButton).className)
        assertTrue(info(a.switchButton).isClickable)
        assertTrue(a.switchButton.isImportantForAccessibility)
        fun order(): List<View> = ArrayList<View>().also { a.addChildrenForAccessibility(it) }
        fun children(): List<View> = (0 until a.childCount).map { a.getChildAt(it) }
        // Keys docked right: the rail is on the left and comes first (bar, rail, keys).
        assertEquals(listOf(a.switchButton, a.expandButton, a.keys), children())
        assertEquals(listOf(a.switchButton, a.expandButton, a.keys), order())
        a.shape = left
        a.measureAndLayout((411 * d).roundToInt())
        // Keys docked left: the rail is on the right and comes after them (bar, keys, rail).
        assertEquals("Move keyboard to the right side", a.switchButton.contentDescription)
        assertEquals(listOf(a.keys, a.switchButton, a.expandButton), children())
        assertEquals(listOf(a.keys, a.switchButton, a.expandButton), order())
        // Full width: the rail is not there for TalkBack either.
        a.shape = KeyboardShape.DEFAULT
        a.measureAndLayout((411 * d).roundToInt())
        assertEquals(listOf(a.keys), order())
    }

    @Test fun everyUiLanguageHasTheRailStrings() {
        val ids = listOf(
            R.string.one_handed_move_left, R.string.one_handed_move_right, R.string.one_handed_full_width,
            R.string.one_handed_on_left, R.string.one_handed_on_right,
        )
        for (tag in listOf("en", "am", "ti", "om")) {
            val conf = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
            val c = ctx.createConfigurationContext(conf)
            for (id in ids) assertFalse("$tag $id", c.getString(id).isBlank())
            if (tag != "en") assertFalse(tag, c.getString(R.string.one_handed_full_width) == "Full-width keyboard")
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

    @Test fun oneHandedDocksRightByDefaultAndEachOrientationRemembersItsOwnShape() {
        val s = Store()
        // No choice made yet (U5.5): full width on a phone, docked right when one-handed comes.
        assertEquals(KeyboardShape(KeyboardMode.FULL, OneHandedSide.RIGHT, auto = true), s.shapes.current)
        assertTrue(s.shapes.choose(KeyboardMode.ONE_HANDED))
        // In force at once, saved through the settings store a moment later.
        assertEquals(right, s.shapes.current)
        s.flush()
        assertEquals("ONE_HANDED", s.settings.keyboardModePortrait)
        assertEquals("RIGHT", s.settings.oneHandedSidePortrait)
        assertEquals("AUTO", s.settings.keyboardModeLandscape)
        // Landscape is its own: still full width.
        s.landscape = true
        assertEquals(KeyboardShape.DEFAULT, s.shapes.current)
        s.shapes.choose(KeyboardMode.ONE_HANDED)
        s.shapes.switchSide()
        s.flush()
        assertEquals(left, s.shapes.current)
        assertEquals("LEFT", s.settings.oneHandedSideLandscape)
        s.landscape = false
        assertEquals(right, s.shapes.current)
    }

    @Test fun switchFlipsTheSideAndExpandReturnsToFullWidthKeepingTheSideForNextTime() {
        val s = Store()
        s.shapes.choose(KeyboardMode.ONE_HANDED)
        s.shapes.switchSide()
        assertEquals(left, s.shapes.current)
        s.shapes.switchSide()
        assertEquals(right, s.shapes.current)
        s.shapes.switchSide()
        s.shapes.expand()
        assertEquals(KeyboardShape(KeyboardMode.FULL, OneHandedSide.LEFT), s.shapes.current)
        s.flush()
        assertEquals("FULL", s.settings.keyboardModePortrait)
        assertEquals("LEFT", s.settings.oneHandedSidePortrait)
        // Switching while full width does nothing; One-handed comes back on the left, the side last used.
        s.shapes.switchSide()
        assertEquals(KeyboardShape(KeyboardMode.FULL, OneHandedSide.LEFT), s.shapes.current)
        s.shapes.choose(KeyboardMode.ONE_HANDED)
        assertEquals(left, s.shapes.current)
    }

    @Test fun modesNotBuiltYetAreRefusedAndAStoredOneShowsFullWidth() {
        // Split exists only on a tablet held sideways (U5.5): on a phone a stored one is full width and choosing it is refused.
        val s = Store(KeyboardSettings.DEFAULT.copy(keyboardModePortrait = "SPLIT"))
        assertEquals(KeyboardMode.FULL, s.shapes.current.mode)
        assertFalse(s.shapes.choose(KeyboardMode.SPLIT))
        assertTrue(s.saves.isEmpty())
        // Bad stored values are cleaned by the settings model.
        val bad = KeyboardSettings.DEFAULT.copy(keyboardModeLandscape = "SIDEWAYS", oneHandedSideLandscape = "UP").sanitized()
        assertEquals("AUTO", bad.keyboardModeLandscape)
        assertEquals("RIGHT", bad.oneHandedSideLandscape)
    }

    /** U5.5: quick changes are all in flight; an earlier one landing first never shows over the newest. */
    @Test fun quickChangesKeepTheNewestInForceWhileTheStoreCatchesUp() {
        val s = Store()
        s.shapes.choose(KeyboardMode.ONE_HANDED)
        s.shapes.choose(KeyboardMode.FLOATING)
        s.shapes.choose(KeyboardMode.FULL)
        assertEquals(KeyboardMode.FULL, s.shapes.current.mode)
        for (save in s.saves.toList()) {
            s.settings = save(s.settings)
            assertEquals(KeyboardMode.FULL, s.shapes.current.mode)
        }
        s.saves.clear()
        assertEquals("FULL", s.settings.keyboardModePortrait)
    }

    /** Going back to the stored shape while a write is in flight: that older write never shows over it, nor ends on disk. */
    @Test fun goingBackToTheStoredShapeKeepsItWhileAnOlderWriteLands() {
        val s = Store()
        s.shapes.choose(KeyboardMode.FLOATING)
        s.flush()
        s.shapes.choose(KeyboardMode.ONE_HANDED)
        s.shapes.choose(KeyboardMode.FLOATING) // the same as the store holds, with One-handed still in flight
        assertEquals(KeyboardMode.FLOATING, s.shapes.current.mode)
        for (save in s.saves.toList()) {
            s.settings = save(s.settings)
            assertEquals(KeyboardMode.FLOATING, s.shapes.current.mode)
        }
        s.saves.clear()
        assertEquals("FLOATING", s.settings.keyboardModePortrait)
        assertEquals(KeyboardMode.FLOATING, s.shapes.current.mode)
    }

    /** The store may run quick writes in any order (a thread pool): the newest is in force throughout and ends on disk. */
    @Test fun writesRunningInAnyOrderLeaveTheNewestShape() {
        val s = Store()
        s.shapes.choose(KeyboardMode.ONE_HANDED)
        s.shapes.choose(KeyboardMode.FLOATING)
        s.shapes.choose(KeyboardMode.FULL)
        for (save in s.saves.reversed()) {
            s.settings = save(s.settings)
            assertEquals(KeyboardMode.FULL, s.shapes.current.mode)
        }
        s.saves.clear()
        assertEquals("FULL", s.settings.keyboardModePortrait)
        assertEquals(KeyboardMode.FULL, s.shapes.current.mode)
    }

    @Test fun theAppChangingTheStoredShapeWinsOverAPendingKeyboardWrite() {
        val s = Store()
        s.shapes.choose(KeyboardMode.ONE_HANDED) // pending, not yet stored
        s.settings = s.settings.copy(keyboardModePortrait = "FULL", oneHandedSidePortrait = "LEFT") // the app wrote meanwhile
        assertEquals(KeyboardShape(KeyboardMode.FULL, OneHandedSide.LEFT), s.shapes.current)
    }
}
