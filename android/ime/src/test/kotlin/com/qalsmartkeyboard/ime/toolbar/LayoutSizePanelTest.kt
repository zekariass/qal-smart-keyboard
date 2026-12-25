package com.qalsmartkeyboard.ime.toolbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.CoreTestEnv
import com.qalsmartkeyboard.ime.KeyKind
import com.qalsmartkeyboard.ime.KeyLayoutChoice
import com.qalsmartkeyboard.ime.KeyboardShapes
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.SettingsPreferences
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import java.util.Locale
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
 * U2.8 (Figma `20:1224`): the Layout & size panel with the real keyboard controller and settings adapter. Full width and (U2.9)
 * One-handed and Floating can be chosen; U5.5 Split is listed and can be chosen on a tablet held sideways only. The panel
 * reports a chosen mode ([LayoutPanelView.onMode]); the service applies it (`KeyboardShapesTest`, `OneHandedServiceTest`). Key height and the number row persist through
 * [SettingsPreferences], the same values the app's Keys & layout page writes. The layout choices themselves are in [LayoutPanelTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class LayoutSizePanelTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()
    private val keysPx = (250 * d).toInt()

    /** The keyboard as the service wires the panel: the settings store, the controller, and the panel's callbacks. */
    private inner class Rig(initial: KeyboardSettings = KeyboardSettings.DEFAULT) {
        var settings = initial
        val saves = ArrayList<(KeyboardSettings) -> KeyboardSettings>()
        val prefs = SettingsPreferences({ settings }, saveSettings = { saves += it })
        val s = CoreTestEnv.Session(languages = prefs, prefs = prefs)
        val modeCalls = ArrayList<KeyboardMode>()
        val heights = ArrayList<Int>()
        val panel = LayoutPanelView(ctx).also {
            it.heightProvider = { keysPx }
            it.options = { s.c.layoutOptions() }
            it.onChoose = { c -> s.c.selectLayout(c) }
            it.numberRow = { s.c.prefs.numberRow }
            it.onNumberRow = { on -> s.c.setNumberRow(on) }
            it.keyHeightPercent = { Math.round(s.c.prefs.keyHeightScale * 100f) }
            it.onKeyHeight = { p -> heights += p; s.c.setKeyHeightPercent(p) }
            it.onMode = { m -> modeCalls += m }
        }

        fun open(): Rig {
            panel.render()
            layout()
            return this
        }

        fun layout() {
            panel.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
            // The scroll view lays its content out on the next pass.
            panel.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
        }

        /** The store answers: the saved changes are applied (as the DataStore does a moment later). */
        fun flush() {
            saves.forEach { settings = it(settings) }
            saves.clear()
        }

        fun keyRows(): Int = s.c.layout.rows.size
        fun rowHeight(): Float = s.c.layout.rowHeightDp
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun info(v: View): AccessibilityNodeInfo = v.createAccessibilityNodeInfo()
    private fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)

    // ------------------------------------------------------------------ modes: Full width, One-handed (U2.9) and Floating (U2.10)

    @Test fun fullWidthOneHandedAndFloatingCanBeChosenAndAPhoneHasNoSoonNote() {
        val r = Rig().open()
        assertEquals(listOf(KeyboardMode.FULL, KeyboardMode.ONE_HANDED, KeyboardMode.FLOATING), r.panel.shownModes) // no Split on a phone
        assertEquals(KeyboardMode.FULL, r.panel.mode)
        val full = r.panel.modeCard(KeyboardMode.FULL)!!
        assertTrue(full.isEnabled && full.isClickable)
        assertTrue(info(full).isChecked)
        assertEquals("android.widget.RadioButton", info(full).className)
        val one = r.panel.modeCard(KeyboardMode.ONE_HANDED)!!
        assertTrue(one.isEnabled && one.isClickable)
        assertFalse(info(one).isChecked)
        assertEquals(s(R.string.layout_mode_one_handed), one.contentDescription.toString())
        val floating = r.panel.modeCard(KeyboardMode.FLOATING)!!
        assertTrue(floating.isEnabled && floating.isClickable)
        assertFalse(info(floating).isChecked)
        assertEquals("android.widget.RadioButton", info(floating).className)
        assertEquals(s(R.string.layout_mode_floating), floating.contentDescription.toString())
        val seen = texts(r.panel)
        // One-handed and Floating say "New"; nothing is "Soon" and there is no note on a phone.
        assertEquals(0, seen.count { it.equals(s(R.string.layout_badge_soon), ignoreCase = true) })
        assertEquals(2, seen.count { it.equals(s(R.string.layout_badge_new), ignoreCase = true) })
        assertFalse(seen.toString(), seen.any { it.contains("soon", ignoreCase = true) })
        assertNull("no Split card", r.panel.modeCard(KeyboardMode.SPLIT))
    }

    @Test fun byDefaultFullWidthOneHandedAndFloatingAreAvailableSplitIsNot() {
        val p = LayoutPanelView(ctx)
        assertTrue(p.modeAvailable(KeyboardMode.FULL))
        assertTrue(p.modeAvailable(KeyboardMode.ONE_HANDED))
        assertTrue(p.modeAvailable(KeyboardMode.FLOATING))
        assertFalse(p.modeAvailable(KeyboardMode.SPLIT))
    }

    @Test fun tappingFloatingSelectsItAndReportsItOnce() {
        val r = Rig().open()
        assertTrue(r.panel.modeCard(KeyboardMode.FLOATING)!!.performClick())
        assertEquals(KeyboardMode.FLOATING, r.panel.mode)
        assertEquals(listOf(KeyboardMode.FLOATING), r.modeCalls)
        assertTrue(info(r.panel.modeCard(KeyboardMode.FLOATING)!!).isChecked)
        assertFalse(info(r.panel.modeCard(KeyboardMode.FULL)!!).isChecked)
        assertTrue(r.saves.isEmpty())
    }

    @Test fun tappingOneHandedSelectsItAndReportsItOnce() {
        val r = Rig().open()
        val one = r.panel.modeCard(KeyboardMode.ONE_HANDED)!!
        assertTrue(one.performClick())
        assertEquals(KeyboardMode.ONE_HANDED, r.panel.mode)
        assertEquals(listOf(KeyboardMode.ONE_HANDED), r.modeCalls)
        // The cards follow: One-handed is checked, Full width is not.
        assertTrue(info(r.panel.modeCard(KeyboardMode.ONE_HANDED)!!).isChecked)
        assertFalse(info(r.panel.modeCard(KeyboardMode.FULL)!!).isChecked)
        // The selected card again changes nothing; Full width is reported.
        r.panel.modeCard(KeyboardMode.ONE_HANDED)!!.performClick()
        r.panel.modeCard(KeyboardMode.FULL)!!.performClick()
        assertEquals(listOf(KeyboardMode.ONE_HANDED, KeyboardMode.FULL), r.modeCalls)
        // The panel itself saves nothing (the service applies the mode) and the keys are as they were.
        assertTrue(r.saves.isEmpty())
    }

    @Test fun theCardInForceIsSelectedWhenThePanelOpens() {
        val r = Rig()
        r.panel.modeInForce = { KeyboardMode.ONE_HANDED }
        r.open()
        assertEquals(KeyboardMode.ONE_HANDED, r.panel.mode)
        assertTrue(info(r.panel.modeCard(KeyboardMode.ONE_HANDED)!!).isChecked)
        assertFalse(info(r.panel.modeCard(KeyboardMode.FULL)!!).isChecked)
        r.panel.modeInForce = { KeyboardMode.FULL }
        r.panel.render()
        assertTrue(info(r.panel.modeCard(KeyboardMode.FULL)!!).isChecked)
    }

    @Test fun splitIsListedAndChosenLikeTheOthersWhereItExists() {
        val r = Rig()
        r.panel.modeAvailable = { true }
        r.panel.showSplit = { true }
        r.open()
        assertEquals(listOf(KeyboardMode.FULL, KeyboardMode.ONE_HANDED, KeyboardMode.FLOATING, KeyboardMode.SPLIT), r.panel.shownModes)
        val split = r.panel.modeCard(KeyboardMode.SPLIT)!!
        assertTrue(split.isEnabled && split.isClickable)
        assertEquals(s(R.string.layout_mode_split), split.contentDescription.toString())
        // No "Soon" anywhere any more, and three "New" badges.
        val seen = texts(r.panel)
        assertFalse(seen.toString(), seen.any { it.contains("soon", ignoreCase = true) })
        assertEquals(3, seen.count { it.equals(s(R.string.layout_badge_new), ignoreCase = true) })
        assertTrue(split.performClick())
        assertEquals(listOf(KeyboardMode.SPLIT), r.modeCalls)
        assertTrue(info(r.panel.modeCard(KeyboardMode.SPLIT)!!).isChecked)
    }

    /** U5.5: the default decision is the configuration's: a tablet (smallest width 600 dp) held sideways. */
    @Test fun aPhoneHasNoSplitCard() {
        val p = LayoutPanelView(ctx)
        assertFalse(p.showSplit())
        assertFalse(p.modeAvailable(KeyboardMode.SPLIT))
    }

    @Test @Config(qualifiers = "sw800dp-w800dp-h1280dp-port")
    fun aTabletHeldUprightHasNoSplitCard() {
        val p = LayoutPanelView(ctx)
        assertFalse(p.showSplit())
        assertFalse(p.modeAvailable(KeyboardMode.SPLIT))
        assertTrue(p.modeAvailable(KeyboardMode.ONE_HANDED) && p.modeAvailable(KeyboardMode.FLOATING))
    }

    @Test @Config(qualifiers = "sw800dp-w1280dp-h800dp-land")
    fun aTabletHeldSidewaysListsSplitAndItCanBeChosen() {
        val p = LayoutPanelView(ctx)
        assertTrue(p.showSplit())
        assertTrue(p.modeAvailable(KeyboardMode.SPLIT))
        // One-handed and Floating stay available on tablets.
        assertTrue(p.modeAvailable(KeyboardMode.ONE_HANDED) && p.modeAvailable(KeyboardMode.FLOATING))
    }

    // ------------------------------------------------------------------ key height and number row persist

    @Test fun theNumberRowSwitchSavesThroughTheAdapterAndRebuildsTheKeys() {
        val r = Rig().open()
        val sw = r.panel.numberRowSwitch!!
        assertTrue(sw.isChecked)
        assertEquals("Number row", sw.text.toString())
        val rows = r.keyRows()
        sw.performClick() // off
        assertEquals(1, r.saves.size)
        assertEquals(rows - 1, r.keyRows()) // at once, before the store answers
        r.flush()
        assertFalse(r.settings.numberRow)
        assertEquals(rows - 1, r.keyRows())
        // The panel reads the value back when it opens again.
        assertFalse(r.open().panel.numberRowSwitch!!.isChecked)
        r.panel.numberRowSwitch!!.performClick() // on again
        r.flush()
        assertTrue(r.settings.numberRow)
        assertEquals(rows, r.keyRows())
        // A fresh keyboard session reads the stored value.
        assertTrue(Rig(r.settings).keyRows() == rows)
        assertEquals(rows - 1, Rig(r.settings.copy(numberRow = false)).keyRows())
    }

    @Test fun theKeyHeightSliderSavesPercentWithinTheAppsRangeThroughTheAdapter() {
        val r = Rig().open()
        val bar = r.panel.keyHeightSlider!!
        assertEquals(KeyboardSettings.KEY_HEIGHT_MAX - KeyboardSettings.KEY_HEIGHT_MIN, bar.max)
        assertEquals(KeyboardSettings.KEY_HEIGHT_DEFAULT - KeyboardSettings.KEY_HEIGHT_MIN, bar.progress)
        assertTrue(texts(r.panel).contains("100%"))
        val before = r.rowHeight()
        // An accessibility action (no finger) saves at once.
        assertTrue(bar.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 30f) }))
        assertEquals(listOf(110), r.heights)
        assertEquals(1, r.saves.size)
        assertTrue(texts(r.panel).contains("110%"))
        assertEquals(before * 1.1f, r.rowHeight(), 0.01f) // the keys resize at once
        r.flush()
        assertEquals(110, r.settings.keyHeightPercent)
        assertEquals(1.1f, SettingsPreferences({ r.settings }).keyHeightScale, 0.001f)
        // The panel reads it back, and TalkBack hears the percentage rather than a share of the range.
        val again = r.open().panel.keyHeightSlider!!
        assertEquals(30, again.progress)
        assertEquals("110%", androidx.core.view.ViewCompat.getStateDescription(again).toString())
        assertEquals(s(R.string.layout_key_height), again.contentDescription)
        // Out of range is clamped to the app's 130.
        r.s.c.setKeyHeightPercent(500)
        r.flush()
        assertEquals(KeyboardSettings.KEY_HEIGHT_MAX, r.settings.keyHeightPercent)
    }

    @Test fun aFingerOnTheSliderSavesOnlyWhenItLifts() {
        val r = Rig().open()
        val bar = r.panel.keyHeightSlider!!
        val track = bar.width - bar.paddingLeft - bar.paddingRight
        assertTrue(track > 0)
        fun x(fraction: Float) = bar.paddingLeft + track * fraction
        fun event(action: Int, x: Float, t: Long) = MotionEvent.obtain(0L, t, action, x, bar.height / 2f, 0)
        bar.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, x(0.5f), 0))
        bar.dispatchTouchEvent(event(MotionEvent.ACTION_MOVE, x(0.7f), 50))
        bar.dispatchTouchEvent(event(MotionEvent.ACTION_MOVE, x(1.0f), 100))
        assertTrue("nothing is saved while the finger is down: ${r.heights}", r.heights.isEmpty())
        assertTrue(r.saves.isEmpty())
        bar.dispatchTouchEvent(event(MotionEvent.ACTION_UP, x(1.0f), 150))
        assertEquals(listOf(KeyboardSettings.KEY_HEIGHT_MAX), r.heights)
        r.flush()
        assertEquals(KeyboardSettings.KEY_HEIGHT_MAX, r.settings.keyHeightPercent)
    }

    @Test fun theValuesAreTheOnesTheAppWrites() {
        val stored = KeyboardSettings.DEFAULT.copy(keyHeightPercent = 120, numberRow = false)
        val r = Rig(stored).open()
        assertEquals(120 - KeyboardSettings.KEY_HEIGHT_MIN, r.panel.keyHeightSlider!!.progress)
        assertFalse(r.panel.numberRowSwitch!!.isChecked)
        // What the panel writes is a plain copy of the same two fields.
        r.panel.numberRowSwitch!!.performClick()
        r.s.c.setKeyHeightPercent(90)
        val written = r.saves.fold(stored) { st, f -> f(st) }
        assertEquals(stored.copy(numberRow = true, keyHeightPercent = 90), written)
    }

    // ------------------------------------------------------------------ the layouts, TalkBack, targets, themes

    @Test fun theArrangementsAreChipsWithRadioRolesAndTheChosenOnesDescription() {
        val r = Rig().open()
        assertEquals(LatinLayout.entries.map { KeyLayoutChoice.Latin(it) }, r.panel.shown.map { it.choice })
        val seen = texts(r.panel)
        assertTrue(seen.toString(), s(R.string.layout_section_arrangement).let { a -> seen.any { it.equals(a, ignoreCase = true) } })
        for (name in listOf("QWERTY", "AZERTY", "QWERTZ", "Dvorak", "Colemak", "The usual layout")) assertTrue("$name in $seen", name in seen)
        val dvorak = r.panel.rowFor(KeyLayoutChoice.Latin(LatinLayout.DVORAK))!!
        assertEquals("android.widget.RadioButton", info(dvorak).className)
        assertTrue(dvorak.contentDescription.toString().startsWith("Dvorak, "))
        assertFalse(info(dvorak).isChecked)
        assertTrue(info(r.panel.rowFor(KeyLayoutChoice.Latin(LatinLayout.QWERTY))!!).isChecked)
        // A tap applies the layout.
        dvorak.performClick()
        assertEquals("',.pyfgcrl", r.s.c.layout.rows[1].filter { it.kind == KeyKind.CHAR && !it.isSpacer }.joinToString("") { it.text })
    }

    @Test fun everyTargetIsAtLeast48dpAndTheContentScrollsInTheKeyAreaHeight() {
        val r = Rig()
        r.panel.modeAvailable = { true }
        r.panel.showSplit = { true }
        r.open()
        assertEquals(keysPx, r.panel.measuredHeight)
        val min = (48 * d).toInt()
        val targets = r.panel.shownModes.map { r.panel.modeCard(it)!! } +
            r.panel.shown.map { r.panel.rowFor(it.choice)!! } +
            listOf<View>(r.panel.keyHeightSlider!!, r.panel.numberRowSwitch!!)
        for (v in targets) assertTrue("${v.javaClass.simpleName} ${(v as? TextView)?.text ?: v.tag} ${v.width}x${v.height}", v.height >= min && v.width >= min)
        // Taller than the key area: the panel scrolls.
        var p = r.panel.keyHeightSlider!!.parent
        var scrolls = false
        while (p is ViewGroup) {
            if (p is android.widget.ScrollView) scrolls = true
            p = p.parent
        }
        assertTrue(scrolls)
    }

    @Test fun everyThemeDrawsThePanelWithTheFlagOffAndOn() {
        for (theme in ThemeCatalog.all) {
            for (on in listOf(false, true)) {
                val r = Rig()
                r.panel.theme = theme
                r.panel.modeAvailable = { m -> on || m in KeyboardShapes.BUILT }
                r.panel.showSplit = { true }
                r.open()
                r.panel.draw(Canvas(Bitmap.createBitmap(widthPx, r.panel.measuredHeight, Bitmap.Config.ARGB_8888)))
            }
        }
    }

    @Test fun everyUiLanguageHasTheNewStrings() {
        val ids = listOf(
            R.string.layout_section_mode, R.string.layout_section_arrangement, R.string.layout_mode_full, R.string.layout_mode_one_handed,
            R.string.layout_mode_floating, R.string.layout_mode_split, R.string.layout_badge_new, R.string.layout_badge_soon,
            R.string.layout_key_height, R.string.layout_number_row,
        )
        for (tag in listOf("en", "am", "ti", "om")) {
            val conf = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            val c = ctx.createConfigurationContext(conf)
            for (id in ids) assertFalse("$tag $id", c.getString(id).isBlank())
            assertTrue(tag, c.getString(R.string.layout_mode_soon_desc, "X").contains("X"))
            assertEquals(tag, "110%", c.getString(R.string.layout_key_height_value, 110))
            if (tag != "en") assertFalse(tag, c.getString(R.string.layout_mode_full) == "Full width")
        }
    }
}
