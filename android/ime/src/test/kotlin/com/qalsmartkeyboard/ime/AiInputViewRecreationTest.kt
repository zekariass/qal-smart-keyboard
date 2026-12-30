package com.qalsmartkeyboard.ime

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.ai.AiEmailField
import com.qalsmartkeyboard.ime.ai.AiEmailStep
import com.qalsmartkeyboard.ime.ai.AiPanelView
import com.qalsmartkeyboard.ime.ai.AiScreen
import com.qalsmartkeyboard.ime.ai.AiToolHost
import com.qalsmartkeyboard.ime.ai.AiWorkspace
import com.qalsmartkeyboard.ime.ai.FakeAiActions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * ADR 0052 decision 5 at the service level: a new input view in the same field (rotation, a dark-mode switch, the app
 * language) keeps the AI task that was open, its text and its running request; another field still drops them.
 * Synthetic text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class AiInputViewRecreationTest {
    @After fun reset() = AiActionsHolder.resetForTest()

    @Suppress("UNCHECKED_CAST")
    private fun <T> KeyboardImeService.field(name: String): T? {
        val f = KeyboardImeService::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(this) as T?
    }

    private fun mailField(pkg: String = "com.example.mail", id: Int = 0x7f0a0042, hint: String = "Message") = EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        packageName = pkg
        fieldId = id
        hintText = hint
    }

    /** A service with the AI client attached, typing in [info], with Write Email open on a running request. */
    private fun serviceWithARunningEmail(actions: FakeAiActions, info: EditorInfo): Pair<KeyboardImeService, AiWorkspace> {
        AiActionsHolder.factory = { actions }
        val s = Robolectric.buildService(KeyboardImeService::class.java).create().get()
        s.onCreateInputView()
        for (i in 0 until 100) { // the AI attach runs on a background thread and posts back
            shadowOf(s.mainLooper).idle()
            if (s.field<Any>("aiToolbar") != null) break
            Thread.sleep(50)
        }
        assertNotNull("the AI client attached", s.field<Any>("aiToolbar"))
        s.onStartInput(info, false)
        s.field<AiToolHost>("aiToolHost")!!.openEmail()
        val ws = s.field<AiWorkspace>("aiWorkspace")!!
        ws.email.instructions.set("Thank the team for Friday")
        ws.email.generate()
        shadowOf(s.mainLooper).idle()
        assertTrue("the request runs", ws.email.busy)
        return s to ws
    }

    @Test fun rotationKeepsTheOpenEmailItsTextAndItsRunningRequest() {
        val actions = FakeAiActions()
        val info = mailField()
        val (s, ws) = serviceWithARunningEmail(actions, info)
        s.onCreateInputView() // rotation or dark mode: the same service, a new input view
        s.onStartInput(info, true) // the framework starts the same field again
        shadowOf(s.mainLooper).idle()
        assertSame(ws, s.field<AiWorkspace>("aiWorkspace"))
        assertEquals(AiScreen.EMAIL, ws.screen)
        assertEquals("Thank the team for Friday", ws.email.instructions.text)
        assertFalse("the running request is not cancelled", actions.submitted.single().cancelled)
        assertTrue(ws.email.busy)
        val panel = s.field<AiPanelView>("aiPanelView")
        assertNotNull("the panel is built again in the new view", panel)
        assertSame(s.field<View>("column"), panel!!.parent)
        assertEquals(View.VISIBLE, panel.visibility)
        // The answer of the request that kept running lands in the panel.
        actions.answer(0, FakeAiActions.ok("Dear team, thank you for Friday."))
        shadowOf(s.mainLooper).idle()
        assertEquals(AiEmailStep.Preview, ws.email.step)
        assertEquals("Dear team, thank you for Friday.", ws.email.body.text)
    }

    /** The same field started again while a word is open in an AI box: the word stays, the next key goes after it. */
    @Test fun aRestartOfTheSameFieldKeepsTheOpenWordOfAnAiBox() {
        val actions = FakeAiActions()
        AiActionsHolder.factory = { actions }
        val s = Robolectric.buildService(KeyboardImeService::class.java).create().get()
        s.onCreateInputView()
        for (i in 0 until 100) {
            shadowOf(s.mainLooper).idle()
            // The word lists load on a background thread; until then keys commit directly and no word is left open.
            if (s.field<Any>("aiToolbar") != null && s.field<Any>("engine") != null) break
            Thread.sleep(50)
        }
        val info = mailField()
        s.onStartInput(info, false)
        s.field<AiToolHost>("aiToolHost")!!.openEmail()
        val ws = s.field<AiWorkspace>("aiWorkspace")!!
        ws.email.startTyping(AiEmailField.INSTRUCTIONS)
        val controller = s.field<Lazy<KeyboardController>>("controller\$delegate")!!.value
        fun tapLetter(i: Int) = controller.onKey(controller.layout.rows.flatten().filter { it.kind == KeyKind.CHAR && it.isLetter }[i])
        tapLetter(0)
        tapLetter(1)
        val typed = ws.email.instructions.text
        assertTrue("a word is open in the box", typed.isNotEmpty() && ws.email.instructions.buffer.isComposing)
        s.onStartInput(info, true) // the app restarts its input in the same field
        shadowOf(s.mainLooper).idle()
        assertTrue("still typing in the box", ws.typing)
        tapLetter(2)
        val after = ws.email.instructions.text
        assertTrue("'$after' keeps '$typed'", after.startsWith(typed) && after.length > typed.length)
    }

    private fun texts(v: View): List<String> = when (v) {
        is android.widget.TextView -> listOf(v.text.toString())
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** A discard (another field) ends the session: no text of it stays in the hidden panels' views. */
    @Test fun aDiscardLeavesNoTextInTheHiddenPanels() {
        val actions = FakeAiActions()
        val (s, ws) = serviceWithARunningEmail(actions, mailField())
        val panel = s.field<AiPanelView>("aiPanelView")!!
        assertTrue("the panel quotes the instructions", texts(panel).any { "Thank the team for Friday" in it })
        // The chat, opened and answered, then left for the e-mail: its view keeps the transcript while hidden.
        s.field<AiToolHost>("aiToolHost")!!.openChat()
        ws.chat.input.set("Private question")
        ws.chat.send()
        shadowOf(s.mainLooper).idle()
        actions.answer(1, FakeAiActions.ok("Private answer"))
        shadowOf(s.mainLooper).idle()
        val chat = s.field<com.qalsmartkeyboard.ime.ai.ChatPanelView>("chatPanelView")!!
        assertTrue("the chat shows the answer", texts(chat).any { "Private answer" in it })
        s.onStartInput(mailField(pkg = "com.example.chat", id = 0x7f0a0077, hint = "Type a message"), false)
        shadowOf(s.mainLooper).idle()
        assertEquals(AiScreen.CLOSED, ws.screen)
        val left = texts(panel) + texts(chat)
        assertTrue("left: $left", left.none { "Thank the team" in it || "Private" in it })
    }

    @Test fun anotherFieldAfterANewInputViewStillDropsTheTask() {
        val actions = FakeAiActions()
        val (s, ws) = serviceWithARunningEmail(actions, mailField())
        s.onCreateInputView()
        s.onStartInput(mailField(pkg = "com.example.chat", id = 0x7f0a0077, hint = "Type a message"), false)
        shadowOf(s.mainLooper).idle()
        assertEquals(AiScreen.CLOSED, ws.screen)
        assertTrue("the text never follows into another field", ws.email.instructions.isBlank)
        assertTrue("the running request is cancelled", actions.submitted.single().cancelled)
    }
}
