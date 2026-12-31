package com.qalsmartkeyboard.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.text.InputType
import android.view.View
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U5.4 (Figma `35:792`): the keyboard on a phone held sideways. Keys are 38 dp (the key-height setting scales the row), the
 * bar 40 dp, the function keys keep their portrait width in dp and the letters take the rest; portrait does not change and
 * tablets have their own rows (U5.5). The metrics come from the current configuration, never from the view's construction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeyboardLandscapeTest {
    @After fun resetLabels() = KeyboardLabels.reset()

    private val ctx = RuntimeEnvironment.getApplication()
    private val d get() = ctx.resources.displayMetrics.density

    private class Sink : TextSink {
        override fun apply(update: ComposerUpdate) {}
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private class Scaled(private val scale: Float) : InMemoryModePreferences() {
        override val keyHeightScale: Float get() = scale
    }

    private inner class Keys(scale: Float = 1f, inputType: Int = InputType.TYPE_CLASS_TEXT) {
        val config = ctx.resources.configuration
        val controller = KeyboardController(Sink(), { listOf("en") }, Scaled(scale)) {}.also {
            // As the service does: read the live configuration.
            it.compactHeight = { KeyboardMetrics.isShortLandscape(ctx.resources.configuration.screenWidthDp, ctx.resources.configuration.screenHeightDp) }
            KeyboardLabels.load(ctx)
            it.startField(InputProfile.from(inputType, 0, false, 0))
        }
        val surface = KeyboardSurface(ctx).also { it.controller = controller }
        val widthDp = config.screenWidthDp

        fun layOut() {
            val w = (widthDp * d).toInt()
            surface.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            surface.layout(0, 0, surface.measuredWidth, surface.measuredHeight)
            surface.draw(Canvas(Bitmap.createBitmap(w, maxOf(1, surface.measuredHeight), Bitmap.Config.ARGB_8888)))
        }

        /** The placed keys per row (rows are told apart by their top). */
        fun rows(): List<List<Pair<Key, RectF>>> = surface.placedKeys().groupBy { it.second.top }.toSortedMap().values.toList()
    }

    private fun keys(scale: Float = 1f, inputType: Int = InputType.TYPE_CLASS_TEXT) = Keys(scale, inputType).also { it.layOut() }

    private fun RectF.widthDp() = width() / d
    private fun RectF.heightDp() = height() / d

    @Test fun portraitKeepsFortyEightDpKeysAndTheFullBar() {
        val k = keys()
        val rows = k.rows()
        assertEquals(5, rows.size) // number row on
        for (r in rows) for ((key, rect) in r) if (!key.isSpacer) assertEquals(48f, rect.heightDp(), 0.05f)
        assertEquals(48f, KeyboardMetrics.barHeightDp(k.config.screenWidthDp, k.config.screenHeightDp), 0f)
        assertEquals(5 * 56f + 6f, k.surface.measuredHeight / d, 0.1f)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun aPhoneHeldSidewaysHasThirtyEightDpKeysAndAFortyDpBar() {
        val k = keys()
        val rows = k.rows()
        assertEquals("number row left out", 4, rows.size)
        for (r in rows) for ((key, rect) in r) if (!key.isSpacer) assertEquals(38f, rect.heightDp(), 0.05f)
        assertEquals(4 * 46f + 6f, k.surface.measuredHeight / d, 0.1f)
        assertEquals(40f, KeyboardMetrics.barHeightDp(k.config.screenWidthDp, k.config.screenHeightDp), 0f)
        val strip = CandidateStripView(ctx)
        strip.measure(View.MeasureSpec.makeMeasureSpec((891 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        assertEquals(40f, strip.measuredHeight / d, 0.5f)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun theKeyHeightSettingScalesTheLandscapeRow() {
        for (scale in listOf(0.8f, 1f, 1.3f)) {
            val k = keys(scale)
            val pitch = (k.surface.measuredHeight / d - 6f) / k.rows().size
            assertEquals("scale $scale", 46f * scale, pitch, 0.1f)
        }
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun functionKeysKeepTheirPortraitWidthAndLettersGrow() {
        val land = keys().rows()
        assertEquals(411, ctx.resources.configuration.smallestScreenWidthDp)
        val edge = 3f * d
        val gap = KeyboardMetrics.KEY_GAP_DP * d
        // The shift row and the bottom row: shift, delete, ?123, comma, globe, period and Enter are function keys.
        for (row in land.takeLast(2)) {
            val total = row.sumOf { it.first.weight.toDouble() }.toFloat()
            for ((key, rect) in row) {
                // The width this key has in a 411 dp portrait row of the same keys.
                val portraitDp = ((411 * d - 2 * edge) * key.weight / total - gap) / d
                val function = !(key.isLetter || key.kind == KeyKind.SPACE || key.isSpacer)
                if (function) assertEquals("${key.kind} ${key.label}", portraitDp, rect.widthDp(), 0.05f)
                else assertTrue("${key.kind} ${key.label} ${rect.widthDp()} vs $portraitDp", rect.widthDp() > portraitDp * 1.5f)
            }
        }
        val kinds = land.takeLast(2).flatten().map { it.first.kind }.toSet()
        assertTrue(kinds.containsAll(listOf(KeyKind.SHIFT, KeyKind.BACKSPACE, KeyKind.TO_SYMBOLS, KeyKind.GLOBE, KeyKind.ENTER, KeyKind.SPACE)))
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun everyRowFillsTheWidthWithoutGapsOrOverlap() {
        for (inputType in listOf(InputType.TYPE_CLASS_TEXT, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)) {
            val k = keys(inputType = inputType)
            assertAllRowsFill(k, "type $inputType letters")
            k.controller.onKey(k.controller.layout.rows.flatten().first { it.kind == KeyKind.TO_SYMBOLS })
            k.layOut()
            assertAllRowsFill(k, "type $inputType symbols")
            k.controller.onKey(k.controller.layout.rows.flatten().first { it.kind == KeyKind.TO_SYMBOLS_2 })
            k.layOut()
            assertAllRowsFill(k, "type $inputType symbols 2")
        }
    }

    private fun assertAllRowsFill(k: Keys, what: String) {
        val edge = 3f * d
        val gap = KeyboardMetrics.KEY_GAP_DP * d
        for ((i, row) in k.rows().withIndex()) {
            assertEquals("$what row $i starts at the margin", edge + gap / 2, row.first().second.left, 0.5f)
            assertEquals("$what row $i ends at the margin", k.surface.measuredWidth - edge - gap / 2, row.last().second.right, 0.5f)
            row.zipWithNext().forEach { (a, b) -> assertEquals("$what row $i: gap between keys", gap, b.second.left - a.second.right, 0.5f) }
            assertTrue("$what row $i: no key narrower than 20 dp", row.all { it.first.isSpacer || it.second.widthDp() >= 20f })
        }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-xxhdpi")
    fun aTabletInLandscapeHasItsOwnRowsBarAndProportionalKeys() {
        assertEquals(800, ctx.resources.configuration.smallestScreenWidthDp)
        val k = keys()
        val rows = k.rows()
        assertEquals(5, rows.size)
        assertEquals(48f, KeyboardMetrics.barHeightDp(1280, 800), 0f)
        // U5.5 (TB2): full width too, and 20 dp side margins; U5.5b: five rows fitted to 40 % of 800 dp with the bar (52.8 dp pitch).
        assertEquals(5 * 52.8f + 6f, k.surface.measuredHeight / d, 0.1f)
        // Widths are the plain weight share of the row (no phone-landscape rule), function keys included.
        val side = (20f - KeyboardMetrics.KEY_GAP_DP / 2) * d
        for (row in rows) {
            val total = row.sumOf { it.first.weight.toDouble() }.toFloat()
            val unit = (k.surface.measuredWidth - 2 * side) / total
            for ((key, rect) in row) assertEquals(unit * key.weight - KeyboardMetrics.KEY_GAP_DP * d, rect.width(), 0.5f)
            assertEquals(20f * d, row.first().second.left, 0.5f)
        }
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun oneHandedModeKeepsTheLandscapeKeyAreaHeightAndItsRailFits() {
        val full = Keys().also { it.layOut() }
        val area = KeyAreaView(ctx, full.surface).also { it.shape = KeyboardShape(KeyboardMode.ONE_HANDED, OneHandedSide.RIGHT) }
        val w = (891 * d).toInt()
        area.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        area.layout(0, 0, area.measuredWidth, area.measuredHeight)
        // Same height as full width (4 rows of 38 dp keys), keys narrower, both rail buttons inside the rail and the area.
        assertEquals(4 * 46f + 6f, area.measuredHeight / d, 0.1f)
        assertTrue(area.keys.width < w)
        for (b in listOf(area.geometry.switchButton, area.geometry.expandButton)) {
            assertTrue(b.top >= 0 && b.bottom <= area.measuredHeight)
            assertTrue(b.left >= area.geometry.rail.left && b.right <= area.geometry.rail.right)
        }
        // The keys inside still fill their (narrower) width and keep 38 dp keys.
        val rows = full.rows()
        for (r in rows) for ((key, rect) in r) if (!key.isSpacer) assertEquals(38f, rect.heightDp(), 0.05f)
        assertEquals(area.keys.width.toFloat(), full.surface.width.toFloat(), 1f)
    }

    @Test fun theMetricsFollowTheCurrentConfigurationAcrossARotation() {
        // One surface, two configurations: it reads the live configuration for every layout, as it must across a rotation.
        val surface = KeyboardSurface(ctx)
        val controller = KeyboardController(Sink(), { listOf("en") }) {}.also {
            it.compactHeight = { KeyboardMetrics.isShortLandscape(ctx.resources.configuration.screenWidthDp, ctx.resources.configuration.screenHeightDp) }
            KeyboardLabels.load(ctx)
            it.startField(InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0))
        }
        surface.controller = controller
        fun heightDp(widthDp: Int): Float {
            surface.measure(View.MeasureSpec.makeMeasureSpec((widthDp * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            return surface.measuredHeight / d
        }
        assertEquals(5 * 56f + 6f, heightDp(411), 0.1f)
        RuntimeEnvironment.setQualifiers("w891dp-h411dp-land-xxhdpi")
        assertEquals(4 * 46f + 6f, heightDp(891), 0.1f)
        RuntimeEnvironment.setQualifiers("w411dp-h891dp-port-xxhdpi")
        assertEquals(5 * 56f + 6f, heightDp(411), 0.1f)
    }
}
