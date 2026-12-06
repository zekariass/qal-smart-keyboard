package com.qalsmartkeyboard.ime

import android.view.View
import android.widget.TextView
import androidx.autofill.inline.UiVersions
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Inline autofill suggestions in the bar (ADR 0051): the keyboard's request, the row and its lifecycle rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class InlineSuggestionsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test @Config(sdk = [30])
    fun theRequestAsksForAFewChipsInTheKeyboardStyleOnAndroid11() = checkRequest()

    @Test fun theRequestAsksForAFewChipsInTheKeyboardStyle() = checkRequest()

    private fun checkRequest() {
        val theme = ThemeCatalog.classic(true)
        val request = InlineSuggestionsSupport.request(context, theme)
        assertEquals(InlineSuggestionsSupport.MAX_SUGGESTIONS, request.maxSuggestionCount)
        val spec = request.inlinePresentationSpecs.single()
        val d = context.resources.displayMetrics.density
        val h = (InlineSuggestionsSupport.CHIP_DP * d).toInt()
        assertEquals(h, spec.minSize.height)
        assertEquals(h, spec.maxSize.height)
        assertTrue(spec.minSize.width < spec.maxSize.width)
        // The v1 inline UI style, so any autofill service using androidx.autofill can draw its chips.
        assertTrue(UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1))
    }

    @Test fun eachResponseReplacesTheLastAndALateChipIsDropped() {
        val s = InlineRowState()
        val first = s.onResponse(2)
        assertTrue(s.onInflated(first))
        val second = s.onResponse(1)
        assertFalse(s.onInflated(first)) // inflated for the replaced response
        assertEquals(0, s.shown)
        assertTrue(s.onInflated(second))
        assertEquals(1, s.shown)
        s.clear() // a new field, the keyboard hidden, an empty response
        assertFalse(s.onInflated(second))
        assertEquals(0, s.shown)
    }

    @Test fun theRowGivesWayToComposingPanelsAndATypingStrip() {
        val s = InlineRowState()
        assertFalse(s.visible(panelOpen = false, composing = false, barShown = true)) // nothing inflated yet
        s.onInflated(s.onResponse(1))
        assertTrue(s.visible(panelOpen = false, composing = false, barShown = true))
        assertFalse(s.visible(panelOpen = false, composing = true, barShown = true))
        assertFalse(s.visible(panelOpen = true, composing = false, barShown = true))
        assertFalse(s.visible(panelOpen = false, composing = false, barShown = false))
    }

    @Test fun chipsLandInResponseOrderWithPinnedOnesAtTheEnd() {
        val row = InlineSuggestionRow(context)
        assertEquals(View.GONE, row.visibility)
        fun chip(t: String) = TextView(context).apply { text = t }
        row.add(chip("pinned"), 3, isPinned = true)
        row.add(chip("c"), 2, isPinned = false)
        row.add(chip("a"), 0, isPinned = false)
        row.add(chip("b"), 1, isPinned = false)
        assertEquals(listOf("a", "b", "c", "pinned"), row.chips.map { (it as TextView).text.toString() })
        assertEquals(4, row.chipCount)
        row.clear()
        assertEquals(0, row.chipCount)
    }

    @Test fun theBarHostsTheRowOverTheStripAndHidesTheStripsShortcuts() {
        val strip = CandidateStripView(context)
        val bar = KeyboardBar(context, strip, com.qalsmartkeyboard.ime.ai.AiToolbarView(context))
        bar.showInline(true, micShown = true)
        assertEquals(View.VISIBLE, bar.inlineRow.visibility)
        assertTrue(strip.inlineShown)
        bar.showInline(false, micShown = true)
        assertEquals(View.GONE, bar.inlineRow.visibility)
        assertFalse(strip.inlineShown)
    }
}
