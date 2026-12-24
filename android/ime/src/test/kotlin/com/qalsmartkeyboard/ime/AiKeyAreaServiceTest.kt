package com.qalsmartkeyboard.ime

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.ai.AiPanelView
import com.qalsmartkeyboard.ime.ai.AiToolHost
import com.qalsmartkeyboard.ime.ai.AiToolbarView
import com.qalsmartkeyboard.ime.ai.AiToolsPanelView
import com.qalsmartkeyboard.ime.ai.ChatPanelView
import com.qalsmartkeyboard.ime.ai.FakeAiActions
import com.qalsmartkeyboard.ime.ai.TranslateLanguagesView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * ADR 0052 at the service level: every AI view the service builds takes its height from the key area
 * ([KeyboardSurface.preferredHeightPx]) and nothing else, so no AI task can make the keyboard taller than typing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class AiKeyAreaServiceTest {
    @After fun reset() = AiActionsHolder.resetForTest()

    /** The service's field [name], or null when it is unset or (a view the service no longer has) does not exist. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> KeyboardImeService.field(name: String): T? {
        val f = try {
            KeyboardImeService::class.java.getDeclaredField(name)
        } catch (e: NoSuchFieldException) {
            return null
        }
        f.isAccessible = true
        return f.get(this) as T?
    }

    @Test fun everyAiViewTakesExactlyTheKeyAreaHeight() {
        AiActionsHolder.factory = { FakeAiActions() }
        val s = Robolectric.buildService(KeyboardImeService::class.java).create().get()
        s.onCreateInputView()
        for (i in 0 until 100) { // the AI attach runs on a background thread and posts back
            shadowOf(s.mainLooper).idle()
            if (s.field<Any>("aiToolbar") != null) break
            Thread.sleep(50)
        }
        assertNotNull("the AI client attached", s.field<Any>("aiToolbar"))
        s.onStartInput(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            packageName = "com.example.notes"
            fieldId = 0x7f0a0042
        }, false)
        // The Assist / Email and Chat views are built on the first open of a task: open one so they exist.
        s.field<AiToolHost>("aiToolHost")!!.openEmail()
        shadowOf(s.mainLooper).idle()
        val keys = s.field<KeyboardSurface>("surface")!!
        val keyArea = keys.preferredHeightPx()
        assertTrue(keyArea > 0)
        val views = linkedMapOf<String, View?>(
            "quick actions" to s.field<AiToolbarView>("aiView"),
            "tools grid" to s.field<AiToolsPanelView>("aiToolsPanel"),
            "assist / email" to s.field<AiPanelView>("aiPanelView"),
            "chat" to s.field<ChatPanelView>("chatPanelView"),
        )
        for ((name, v) in views) assertNotNull("the $name view exists", v)
        val width = keys.resources.displayMetrics.widthPixels
        for ((name, v) in views) {
            val provided = when (v) {
                is AiToolbarView -> v.heightProvider()
                is AiToolsPanelView -> v.heightProvider()
                is AiPanelView -> v.heightProvider()
                is ChatPanelView -> v.heightProvider()
                else -> error("unexpected view $name")
            }
            assertEquals("$name: its height comes from the key area", keyArea, provided)
            // And the view really measures to it, whatever it holds.
            v!!.visibility = View.VISIBLE
            v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            assertEquals("$name measures to the key area", keyArea, v.measuredHeight)
        }
        // U2.2: translate mode sits above the keys at its own (wrap-content) height. U2.3: the language picker brings its
        // own header, so it takes the bar's place as well as the key area.
        val bar = with(s.resources.configuration) { Math.round(KeyboardMetrics.barHeightDp(screenWidthDp, screenHeightDp) * s.resources.displayMetrics.density) }
        val languages = s.field<TranslateLanguagesView>("translateLanguages")!!
        assertEquals("translate languages", keyArea + bar, languages.heightProvider())
        languages.visibility = View.VISIBLE
        languages.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        assertEquals("translate languages measure to the bar and the key area", keyArea + bar, languages.measuredHeight)
    }
}
