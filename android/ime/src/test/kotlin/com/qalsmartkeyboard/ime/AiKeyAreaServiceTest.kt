package com.qalsmartkeyboard.ime

import android.view.View
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.ai.AiPanelView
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

    @Suppress("UNCHECKED_CAST")
    private fun <T> KeyboardImeService.field(name: String): T? {
        val f = KeyboardImeService::class.java.getDeclaredField(name)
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
        val keys = s.field<KeyboardSurface>("surface")!!
        val keyArea = keys.preferredHeightPx()
        assertTrue(keyArea > 0)
        val heights = linkedMapOf<String, Int>()
        s.field<AiToolbarView>("aiView")?.let { heights["quick actions"] = it.heightProvider() }
        s.field<AiToolsPanelView>("aiToolsPanel")?.let { heights["tools grid"] = it.heightProvider() }
        s.field<AiPanelView>("aiPanelView")?.let { heights["assist / email"] = it.heightProvider() }
        s.field<ChatPanelView>("chatPanelView")?.let { heights["chat"] = it.heightProvider() }
        assertTrue("the views exist: $heights", heights.size >= 2)
        for ((name, h) in heights) assertEquals(name, keyArea, h)
        // U2.3: the language picker brings its own header, so it takes the bar's place too.
        val bar = with(s.resources.configuration) { Math.round(KeyboardMetrics.barHeightDp(screenWidthDp, screenHeightDp) * s.resources.displayMetrics.density) }
        assertEquals("translate languages", keyArea + bar, s.field<TranslateLanguagesView>("translateLanguages")!!.heightProvider())
    }
}
