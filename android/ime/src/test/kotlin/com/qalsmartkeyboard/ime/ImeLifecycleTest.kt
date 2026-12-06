package com.qalsmartkeyboard.ime

import android.view.View
import com.qalsmartkeyboard.ime.toolbar.QrFieldBar
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.ToolsController
import com.qalsmartkeyboard.ime.utilities.QrController
import java.util.concurrent.ExecutorService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The service across a recreated input view, a pack reload while typing, and its end. Synthetic text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ImeLifecycleTest {
    @Suppress("UNCHECKED_CAST")
    private fun <T> KeyboardImeService.field(name: String): T {
        val f = KeyboardImeService::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(this) as T
    }

    private fun service() = Robolectric.buildService(KeyboardImeService::class.java).create()

    private fun KeyboardImeService.writeQrText(): QrFieldBar {
        field<Lazy<ToolsController>>("tools\$delegate").value.activate(Tool.QR)
        field<QrController>("qrCode").beginTyping()
        shadowOf(mainLooper).idle()
        return field("qrFieldBar")
    }

    @Test fun theQrTypingStripFollowsARecreatedInputView() {
        val s = service().get()
        val first = s.onCreateInputView()
        val old = s.writeQrText()
        assertSame(s.field<View>("column"), old.parent)
        val second = s.onCreateInputView() // rotation, dark mode, app language: the same service instance
        assertNotSame(first, second)
        val strip = s.writeQrText()
        assertNotNull(strip)
        assertSame(s.field<View>("column"), strip.parent)
        assertEquals(View.VISIBLE, strip.visibility)
    }

    @Test fun anEngineThatArrivesAfterDestroyIsClosedAndNotInstalled() {
        val controller = service()
        val s = controller.get()
        controller.destroy()
        val late = CoreTestEnv.freshEngine()
        s.installEngine(late, null, emptyMap())
        assertNull(s.field<Any?>("engine"))
        assertThrows(IllegalStateException::class.java) { late.reset() }
    }

    @Test fun destroyShutsDownTheWorkerThreads() {
        val controller = service()
        val s = controller.get()
        val workers = listOf("fxExecutor", "stickerExecutor").map { s.field<Lazy<ExecutorService>>(it).value }
        controller.destroy()
        assertTrue(workers.all { it.isShutdown })
    }

    @Test fun aPackReloadWhileAWordIsComposingKeepsTheWord() {
        val s = CoreTestEnv.Session(languages = { listOf("en") })
        s.c.switchLanguage("en")
        fun tap(text: String) = s.tap(Key(KeyKind.CHAR, text, text))
        "hel".forEach { tap(it.toString()) }
        assertEquals("hel", s.ed.composing)
        s.c.replaceComposer(CoreComposer(CoreTestEnv.freshEngine()))
        s.ed.deliver(s.adapter)
        tap("l")
        assertEquals("hell", s.ed.text.toString())
        assertEquals("l", s.ed.composing)
    }

    @Test fun whatIsReadOnEveryKeyIsBuiltOnlyWhenItChanges() {
        val s = CoreTestEnv.Session(languages = { listOf("am", "en") })
        s.c.switchLanguage("am")
        val modes = s.c.writingModeOptions
        val available = s.c.availableLanguages()
        val spoken = s.c.modeDescription
        assertTrue(modes.isNotEmpty())
        assertSame(modes, s.c.writingModeOptions)
        assertSame(available, s.c.availableLanguages())
        assertSame(spoken, s.c.modeDescription)
        assertEquals(s.c.layoutOptions().size >= 2, s.c.hasLayoutChoices)
        s.c.switchLanguage("en")
        assertTrue(s.c.writingModeOptions.isEmpty())
        assertNotSame(spoken, s.c.modeDescription)
        assertEquals(s.c.layoutOptions().size >= 2, s.c.hasLayoutChoices)
    }
}
