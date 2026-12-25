package com.qalsmartkeyboard.ime.voice

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.voice.FakeVoiceProvider.Companion.online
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

/** U5.3 (Figma `35:605`): the voice panel without the microphone permission is the keyboard's empty state with Allow. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class VoicePermissionStateTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()

    private inner class H(keysDp: Float = 240f) {
        val keysPx = (keysDp * d).toInt()
        val host = FakeVoiceHost("en").also { it.permission = false }
        val provider = FakeVoiceProvider(languages = mutableMapOf("default" to online("am-ET", "en-US")))
        val c: VoiceController = VoiceController(host, provider, VoicePrefs.InMemory(), deviceLocale = { Locale.US }) { panel.render() }
        val panel: VoicePanelView = VoicePanelView(ctx).also {
            it.heightProvider = { keysPx }
            it.controller = c
        }

        fun layout(): Int {
            panel.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
            return panel.measuredHeight
        }
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun withoutThePermissionThePanelIsTheAllowState() {
        val h = H()
        h.c.onMicTapped()
        val h2 = h.layout()
        assertEquals("the key area's height, as in every other state", h.keysPx, h2)
        val s = h.panel.permissionState
        assertEquals(View.VISIBLE, (s.parent.parent as View).visibility)
        assertEquals(ToolIcon.MIC, s.icon)
        assertEquals("Allow the microphone", s.titleView!!.text.toString())
        assertEquals(
            "Zekey listens only while the voice panel is open and never keeps your voice. Your phone's speech service turns it into text.",
            s.bodyView!!.text.toString(),
        )
        assertEquals("Allow", s.primaryButton!!.text.toString())
        assertNull("one next step", s.secondaryButton)
        assertTrue(s.primaryButton!!.height >= (48 * d).toInt() - 1)
        // The mic button and the language chips give way to it; the way back to the keys stays.
        assertEquals(View.INVISIBLE, h.panel.bodyView.visibility)
        assertEquals(View.GONE, h.panel.chip.visibility)
        assertEquals(View.VISIBLE, h.panel.back.visibility)
    }

    @Test fun allowIsWiredToTheExistingPermissionPath() {
        val h = H()
        h.c.onMicTapped()
        h.layout()
        assertEquals(0, h.host.permissionRequests)
        h.panel.permissionState.primaryButton!!.performClick()
        assertEquals("opens the app's microphone-permission screen", 1, h.host.permissionRequests)
        assertTrue(h.provider.inputs.isEmpty())
        // Back to the keys closes the panel without asking.
        h.panel.back.performClick()
        assertFalse(h.c.isOpen)
        assertEquals(1, h.host.permissionRequests)
    }

    @Test fun onceThePermissionIsGrantedTheNormalPanelComesBack() {
        val h = H()
        h.c.onMicTapped()
        h.layout()
        h.host.permission = true
        h.panel.permissionState.primaryButton!!.performClick()
        assertEquals(VoiceState.Preparing, h.c.state)
        assertEquals(View.GONE, (h.panel.permissionState.parent.parent as View).visibility)
        assertEquals(View.VISIBLE, h.panel.bodyView.visibility)
        assertEquals(View.VISIBLE, h.panel.chip.visibility)
    }

    @Test fun aShortLandscapeKeyAreaLaysItOutAsAStripAndEveryThemeDraws() {
        val h = H(keysDp = 170f)
        h.c.onMicTapped()
        h.layout()
        assertNotNull(h.panel.permissionState.primaryButton)
        assertTrue("the strip fits the short key area without scrolling", h.panel.permissionState.height <= h.keysPx)
        for (t in ThemeCatalog.all) {
            h.panel.theme = t
            h.layout()
            h.panel.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(maxOf(1, h.panel.width), maxOf(1, h.panel.height), android.graphics.Bitmap.Config.ARGB_8888)))
        }
        assertTrue(texts(h.panel).contains(ctx.getString(R.string.empty_voice_title)))
    }
}
