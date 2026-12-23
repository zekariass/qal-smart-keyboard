package com.qalsmartkeyboard.ime.voice

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.voice.FakeVoiceProvider.Companion.online
import java.util.Locale
import org.junit.After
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
 * U2.6 (Figma `20:759`): what the voice panel shows in each state (idle, listening, result, error), its TalkBack roles and
 * labels, the 48 dp targets, every theme, and the steady ring with "Remove animations". The behaviour (recognition, language
 * choice, permission flow, the chain, metering) is covered by the controller tests and [VoicePanelViewTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class VoicePanelStatesTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()
    private val keysPx = (250 * d).toInt()

    @After fun restoreAnimations() = animatorScale(1f)

    /** The animator duration scale the system sets ("Remove animations" sets 0); a hidden static of ValueAnimator. */
    private fun animatorScale(scale: Float) {
        android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    private inner class H(lang: String = "am") {
        val provider = FakeVoiceProvider(languages = mutableMapOf("default" to online("am-ET", "en-US", "fr-FR")))
        val c = VoiceController(FakeVoiceHost(lang), provider, VoicePrefs.InMemory(), deviceLocale = { Locale.US }) { panel.render() }
        val panel: VoicePanelView = VoicePanelView(ctx).also {
            it.heightProvider = { keysPx }
            it.controller = c
        }

        fun layout(): Int {
            panel.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
            return panel.measuredHeight
        }

        val listener get() = provider.last.listener!!
        fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)
    }

    private fun role(v: View): String {
        val info = android.view.accessibility.AccessibilityNodeInfo.obtain()
        v.onInitializeAccessibilityNodeInfo(info)
        return info.className.toString()
    }

    // ------------------------------------------------------------------ the states

    @Test fun idleOffersTheMicrophoneAndNothingElse() {
        val h = H()
        h.c.onMicTapped()
        h.c.openPicker()
        h.c.closePicker()
        assertEquals(VoiceState.Ready, h.c.state)
        h.layout()
        assertEquals(h.s(R.string.voice_ready), h.panel.status.text.toString())
        assertEquals(VoicePanelView.MainButton.Mode.MIC, h.panel.button.mode)
        assertEquals(h.s(R.string.voice_start), h.panel.button.contentDescription)
        assertEquals(View.GONE, h.panel.transcript.visibility)
        assertEquals(View.GONE, h.panel.retry.visibility)
        assertEquals(View.VISIBLE, h.panel.chip.visibility)
        assertEquals(View.GONE, h.panel.insertChip.visibility)
    }

    @Test fun listeningShowsTheStatusThePreviewWithItsNewestWordDimmedAndTheStopButton() {
        val h = H()
        h.c.onMicTapped()
        h.listener.onReady()
        assertEquals(h.s(R.string.voice_listening), h.panel.status.text.toString())
        assertEquals(View.GONE, h.panel.transcript.visibility)
        h.listener.onPartial("ከምሽቱ 1 ሰዓት ላይ እመጣለሁ፣ ትንሽ")
        h.layout()
        assertEquals(h.s(R.string.voice_listening_short), h.panel.status.text.toString())
        assertEquals("ከምሽቱ 1 ሰዓት ላይ እመጣለሁ፣ ትንሽ", h.panel.transcript.text.toString())
        val spanned = h.panel.transcript.text as Spanned
        val dim = spanned.getSpans(0, spanned.length, ForegroundColorSpan::class.java).single()
        assertEquals(h.panel.theme.hintText, dim.foregroundColor)
        assertEquals("ትንሽ", spanned.substring(spanned.getSpanStart(dim), spanned.getSpanEnd(dim)))
        assertEquals(VoicePanelView.MainButton.Mode.STOP, h.panel.button.mode)
        assertEquals(h.s(R.string.voice_stop), h.panel.button.contentDescription)
        // One word alone is not split (nothing to compare it with).
        h.listener.onPartial("ሰላም")
        assertFalse(h.panel.transcript.text is Spanned && (h.panel.transcript.text as Spanned).getSpans(0, 3, ForegroundColorSpan::class.java).isNotEmpty())
    }

    @Test fun theResultStaysReadableWhileTheFinalTextIsWorkedOut() {
        val h = H()
        h.c.onMicTapped()
        h.listener.onReady()
        h.listener.onPartial("ሰላም እንዴት ነህ")
        h.panel.button.performClick()
        h.layout()
        assertEquals(h.s(R.string.voice_processing), h.panel.status.text.toString())
        assertEquals("ሰላም እንዴት ነህ", h.panel.transcript.text.toString())
        assertFalse("nothing is dimmed once the text is final", h.panel.transcript.text is Spanned && (h.panel.transcript.text as Spanned).getSpans(0, 5, ForegroundColorSpan::class.java).isNotEmpty())
        assertEquals(VoicePanelView.MainButton.Mode.BUSY, h.panel.button.mode)
        assertFalse(h.panel.button.isEnabled)
        assertEquals(h.s(R.string.voice_processing), h.panel.button.contentDescription)
    }

    @Test fun anErrorIsToldInTheCautionColourWithTryAgain() {
        val h = H()
        h.c.onMicTapped()
        h.listener.onReady()
        h.listener.onError(VoiceErrorKind.AUDIO)
        h.layout()
        assertEquals(VoicePanelView.errorText(ctx, VoiceErrorKind.AUDIO, h.c.currentTag), h.panel.status.text.toString())
        assertEquals(h.panel.theme.warn, h.panel.status.currentTextColor)
        assertEquals(View.VISIBLE, h.panel.retry.visibility)
        assertEquals(h.s(R.string.voice_retry), h.panel.retry.text.toString())
        assertEquals(VoicePanelView.MainButton.Mode.MIC, h.panel.button.mode)
        assertEquals(h.s(R.string.voice_retry), h.panel.button.contentDescription)
        h.panel.retry.performClick()
        assertEquals(h.s(R.string.voice_preparing), h.panel.status.text.toString())
        // No speech service at all: nothing to retry.
        h.listener.onError(VoiceErrorKind.UNAVAILABLE)
        assertEquals(View.GONE, h.panel.retry.visibility)
    }

    @Test fun theChipsNameTheLanguageInItsOwnScriptAndOtherLanguagesByTheirName() {
        val h = H()
        assertEquals("አማርኛ", h.panel.chip.text.toString())
        assertNotNull(h.panel.chip.compoundDrawables[0]) // the globe
        h.c.onMicTapped()
        h.c.openPicker()
        h.c.showMore(true)
        h.c.selectLanguage("fr-FR")
        assertTrue(h.panel.chip.text.toString(), h.panel.chip.text.toString().startsWith("French"))
        h.c.openPicker()
        h.c.selectLanguage("en-US")
        assertEquals("English", h.panel.chip.text.toString())
    }

    @Test fun theHeaderKeepsBothChipsInsideTheRowAndTheSpacerOnlyWhenOneChipIsShown() {
        val ins = object : VoicePanelView.InsertLanguageSource {
            override val choices = listOf(com.qalsmartkeyboard.ime.ai.AiDestination("en", "English", "en"), com.qalsmartkeyboard.ime.ai.AiDestination("am", "Amharic", "am"))
            override var current: String? = "en"
            override val translating = false
            override fun choose(language: String?) {}
        }
        val h = H()
        h.layout()
        val lone = h.panel.chip.width
        assertTrue(lone in 1 until widthPx / 2)
        h.panel.insertSource = ins
        h.panel.render()
        h.layout()
        assertTrue(h.panel.insertChip.width > 0 && h.panel.chip.width > 0)
        assertTrue(h.panel.insertChip.right <= h.panel.width)
    }

    // ------------------------------------------------------------------ TalkBack and targets

    @Test fun everyControlHasTheButtonRoleADescriptionAndATargetOfAtLeast48dp() {
        val h = H()
        h.c.onMicTapped()
        h.listener.onError(VoiceErrorKind.NO_MATCH)
        h.panel.insertSource = object : VoicePanelView.InsertLanguageSource {
            override val choices = listOf(com.qalsmartkeyboard.ime.ai.AiDestination("en", "English", "en"))
            override val current: String? = null
            override val translating = false
            override fun choose(language: String?) {}
        }
        h.panel.render()
        h.layout()
        val controls = listOf<View>(h.panel.back, h.panel.chip, h.panel.insertChip, h.panel.button, h.panel.retry)
        for (v in controls) {
            assertEquals(Button::class.java.name, role(v))
            assertTrue(v.isClickable && v.isFocusable)
            assertFalse(v.contentDescription.isNullOrBlank() && (v as? TextView)?.text.isNullOrBlank())
            assertTrue("${v.javaClass.simpleName} ${(v as? TextView)?.text} ${v.width}x${v.height}", v.height >= (48 * d).toInt() && v.width >= (48 * d).toInt())
        }
        assertEquals(h.s(R.string.voice_back), h.panel.back.contentDescription)
        assertEquals(ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE, ViewCompat.getAccessibilityLiveRegion(h.panel.status))
        assertNull("the privacy note is read as text, not as a control", h.panel.notice.contentDescription)
    }

    @Test fun thePickerRowsKeepTheirButtonRoleAnd48dpHeight() {
        val h = H()
        h.c.onMicTapped()
        h.panel.chip.performClick()
        h.layout()
        val rows = (1 until h.panel.pickerList.childCount).map { h.panel.pickerList.getChildAt(it) as TextView }
        assertTrue(rows.isNotEmpty())
        for (r in rows) {
            assertEquals(Button::class.java.name, role(r))
            assertTrue(r.minHeight >= (48 * d).toInt())
        }
    }

    @Test fun theKeyAreaHeightAndTheContentSurviveALargeFont() {
        val big = android.content.res.Configuration(ctx.resources.configuration).apply { fontScale = 2f }
        val scaled = ctx.createConfigurationContext(big)
        val h = H()
        val panel = VoicePanelView(scaled).also {
            it.heightProvider = { keysPx }
            it.controller = h.c
        }
        h.c.onMicTapped()
        h.listener.onReady()
        h.listener.onPartial("ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም ሰላም")
        panel.render()
        panel.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        assertEquals(keysPx, panel.measuredHeight)
        // The body scrolls when it does not fit: it is inside a scroll container.
        var p = panel.button.parent
        var scrolls = false
        while (p is ViewGroup) {
            if (p is android.widget.ScrollView) scrolls = true
            p = p.parent
        }
        assertTrue(scrolls)
    }

    // ------------------------------------------------------------------ themes

    @Test fun everyThemeDrawsEveryState() {
        for (theme in ThemeCatalog.all) {
            val h = H()
            h.panel.theme = theme
            val states = listOf<() -> Unit>(
                {},
                { h.c.onMicTapped() },
                { h.listener.onReady(); h.listener.onPartial("ሰላም እንዴት ነህ") },
                { h.listener.onLevel(0.9f) },
                { h.panel.button.performClick() },
                { h.c.onMicTapped(); h.listener.onError(VoiceErrorKind.NETWORK) },
            )
            for (st in states) {
                st()
                h.panel.render()
                h.layout()
                h.panel.draw(Canvas(Bitmap.createBitmap(widthPx, h.panel.measuredHeight, Bitmap.Config.ARGB_8888)))
            }
        }
    }

    // ------------------------------------------------------------------ Remove animations

    @Test fun theRingFollowsTheVoiceWithAnimationsAndStandsStillWithRemoveAnimations() {
        val on = H()
        on.c.onMicTapped()
        on.listener.onReady()
        on.listener.onLevel(0.9f)
        assertTrue("follows the level", on.panel.button.shownLevel > 0.5f)

        animatorScale(0f)
        val off = H()
        off.c.onMicTapped()
        off.listener.onReady()
        off.listener.onLevel(0.9f)
        assertEquals("static with Remove animations", 0f, off.panel.button.shownLevel, 0f)
        off.layout()
        off.panel.draw(Canvas(Bitmap.createBitmap(widthPx, off.panel.measuredHeight, Bitmap.Config.ARGB_8888))) // still drawn, at a steady size
        assertEquals(VoicePanelView.MainButton.Mode.STOP, off.panel.button.mode)
    }
}
