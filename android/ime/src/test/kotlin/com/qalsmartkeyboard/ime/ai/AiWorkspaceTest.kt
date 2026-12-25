package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.ComposerUpdate
import com.qalsmartkeyboard.ime.KeyKind
import com.qalsmartkeyboard.ime.KeyboardController
import com.qalsmartkeyboard.ime.LongAction
import com.qalsmartkeyboard.ime.TextSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AI panels' workspace and the keys typing into a panel field (the keyboard controller's redirect, ADR 0031). */
class AiWorkspaceTest {
    private class Host : TextSink {
        val out = StringBuilder()
        override fun apply(update: ComposerUpdate) {
            repeat(update.deleteBefore) { if (out.isNotEmpty()) out.setLength(out.length - 1) }
            out.append(update.commit)
        }
        override fun sendEnterKey() { out.append("<ENTER>") }
        override fun performEditorAction(actionId: Int) { out.append("<ACTION>") }
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private class H {
        val host = Host()
        val actions = FakeAiActions()
        var now = 1_000_000L
        val ws = AiWorkspace(
            actions, FakeAiEditor(), FakeClipboard(), AiLanguagePrefs.InMemory(), post = { it() },
            keyboardLanguage = { "en" }, translateDefault = { "am" }, clock = { now },
        )
        val kc = KeyboardController(host) {}.also { it.fieldTyping = { ws.fieldTyping() } }

        fun tap(label: String) = kc.onKey(kc.layout.rows.flatten().first { !it.isSpacer && (it.label == label || it.text == label) })
        fun tapKind(kind: KeyKind) = kc.onKey(kc.layout.rows.flatten().first { it.kind == kind })
    }

    @Test fun keysTypeIntoTheAssistTextBoxNotTheHostField() {
        val h = H()
        h.ws.openAssist()
        assertTrue(h.ws.showsPanel)
        h.ws.assist.startTyping(AiAssistField.SOURCE)
        assertTrue(h.ws.typing)
        assertFalse(h.ws.showsPanel)
        h.tap("h")
        h.tap("i")
        h.tapKind(KeyKind.ENTER) // a multi-line field: a line break
        h.tap("x")
        assertEquals("hi\nx", h.ws.assist.source.text)
        assertEquals("nothing reaches the host field", "", h.host.out.toString())
        h.tapKind(KeyKind.BACKSPACE)
        assertEquals("hi\n", h.ws.assist.source.text)
        h.kc.onLongPress(h.kc.layout.rows.flatten().first { it.longAction == LongAction.EMOJI }) // the comma's long-press ends typing, back to the panel
        assertFalse(h.ws.typing)
        assertTrue(h.ws.showsPanel)
        h.tap("z")
        assertEquals("after typing ends the keys type into the host again", "z", h.host.out.toString())
    }

    @Test fun enterEndsTypingInAOneLineField() {
        val h = H()
        h.ws.openEmail()
        h.ws.email.startTyping(AiEmailField.RECIPIENT)
        h.tap("a")
        h.tapKind(KeyKind.ENTER)
        assertEquals("a", h.ws.email.recipient.text)
        assertNull(h.ws.email.typing)
        assertEquals("", h.host.out.toString())
    }

    @Test fun backStepsOutOneLevelAtATime() {
        val h = H()
        h.ws.openAssist()
        h.ws.assist.startTyping(AiAssistField.SOURCE)
        h.tap("q")
        assertTrue(h.ws.back())
        assertFalse(h.ws.typing)
        h.ws.assist.run()
        h.actions.answer(0, FakeAiActions.ok("ቅ"))
        assertTrue(h.ws.assist.step is AiAssistStep.Result)
        assertFalse("the panel's own back is the service's: it parks the task (ADR 0052)", h.ws.back())
        assertTrue("the result is untouched", h.ws.assist.step is AiAssistStep.Result)
        h.ws.park()
        assertFalse(h.ws.isOpen)
        assertFalse(h.ws.back())
        h.ws.openAssist()
        assertTrue("coming back resumes the result", h.ws.assist.step is AiAssistStep.Result)
    }

    @Test fun openingOnePanelParksTheOtherWithItsTextsAndDiscardDropsThem() {
        val h = H()
        h.ws.openEmail()
        h.ws.email.instructions.set("private")
        h.ws.openAssist()
        assertEquals(AiScreen.ASSIST, h.ws.screen)
        assertEquals("the other task keeps its text in memory", "private", h.ws.email.instructions.text)
        assertTrue(h.ws.hasSession(AiScreen.EMAIL))
        assertTrue(h.ws.hasParkedSession)
        h.ws.openEmail()
        assertEquals("private", h.ws.email.instructions.text)
        h.ws.close()
        assertEquals(AiScreen.CLOSED, h.ws.screen)
        assertNull(h.ws.fieldTyping())
        h.ws.discard()
        assertTrue(h.ws.email.instructions.isBlank)
        assertFalse(h.ws.hasSession(AiScreen.EMAIL))
    }

    @Test fun aRunningCallSurvivesSwitchingTasksAndIsCancelledWhenTheKeyboardHides() {
        val h = H()
        h.ws.openAssist(AiAssistAction.REPLY)
        h.ws.assist.source.set("Are you coming?")
        h.ws.assist.run()
        assertTrue(h.ws.assist.busy)
        h.ws.openEmail()
        assertTrue("a pending request is not silently dropped", h.ws.assist.busy)
        assertFalse(h.actions.submitted[0].cancelled)
        h.ws.openAssist()
        assertTrue(h.ws.assist.busy)
        assertEquals(AiScreen.ASSIST, h.ws.onKeyboardHidden())
        assertFalse(h.ws.assist.busy)
        assertTrue(h.actions.submitted[0].cancelled)
        assertEquals("the text stays for a quick return", "Are you coming?", h.ws.assist.source.text)
    }

    // ------------------------------------------------------------ Ask AI chat (T8.5)

    @Test fun keysTypeIntoTheChatMessageAndEnterSendsIt() {
        val h = H()
        h.ws.openChat()
        assertEquals(AiScreen.CHAT, h.ws.screen)
        assertTrue(h.ws.showsPanel)
        h.ws.chat.startTyping()
        assertTrue(h.ws.typing)
        assertFalse(h.ws.typingMultiline)
        h.tap("h")
        h.tap("i")
        assertEquals("hi", h.ws.chat.input.text)
        assertEquals("nothing reaches the host field", "", h.host.out.toString())
        h.tapKind(KeyKind.ENTER) // Enter in the message sends it; the panel is back to show the answer
        assertEquals(1, h.actions.submitted.size)
        assertEquals(listOf("hi"), h.ws.chat.entries.map { it.text })
        assertFalse(h.ws.typing)
        assertTrue(h.ws.showsPanel)
        assertEquals("", h.host.out.toString())
        h.tap("z")
        assertEquals("after the typing ends the keys type into the host again", "z", h.host.out.toString())
    }

    @Test fun backStepsOutOfTheChatOneLevelAtATime() {
        val h = H()
        h.ws.openChat()
        h.ws.chat.startTyping()
        assertTrue(h.ws.back()) // typing -> the panel
        assertFalse(h.ws.typing)
        assertTrue(h.ws.isOpen)
        h.ws.chat.toggleLanguagePicker()
        assertTrue(h.ws.back()) // the language list closes
        assertFalse(h.ws.chat.languagePickerOpen)
        h.ws.chat.input.set("Hi")
        h.ws.chat.send()
        assertTrue(h.ws.chat.busy)
        assertFalse(h.ws.back()) // the service parks the chat; a running call keeps running
        h.ws.park()
        assertTrue("a pending request is kept running", h.ws.chat.busy)
        assertFalse(h.actions.submitted[0].cancelled)
        assertFalse(h.ws.isOpen)
        h.ws.openChat()
        assertTrue(h.ws.chat.busy)
        assertTrue(h.ws.chat.isOpen)
        h.ws.chat.cancel()
        assertTrue(h.actions.submitted[0].cancelled)
        h.ws.close()
        assertFalse(h.ws.isOpen)
        assertFalse(h.ws.chat.isOpen)
        assertFalse(h.ws.back())
    }

    @Test fun closingOrDiscardingTheWorkspaceDropsTheChat() {
        val h = H()
        h.ws.openChat()
        h.ws.chat.input.set("private")
        h.ws.chat.send()
        h.ws.close()
        assertEquals(AiScreen.CLOSED, h.ws.screen)
        assertTrue(h.actions.submitted[0].cancelled)
        assertTrue(h.ws.chat.entries.isEmpty())
        assertTrue(h.ws.chat.input.isBlank)
        h.ws.openChat()
        h.ws.chat.input.set("again")
        h.ws.chat.send()
        h.ws.discard() // a new field or the keyboard hiding
        assertEquals(AiScreen.CLOSED, h.ws.screen)
        assertTrue(h.ws.chat.entries.isEmpty())
        assertTrue(h.actions.submitted[1].cancelled)
    }

    @Test fun theChatDoesNotOpenWhereAiIsNotAllowedAndKeepsThePanelThatWas() {
        val actions = FakeAiActions()
        var allowed = true
        val ws = AiWorkspace(
            actions, FakeAiEditor(), FakeClipboard(), AiLanguagePrefs.InMemory(), post = { it() },
            keyboardLanguage = { "en" }, translateDefault = { "am" }, chatFieldAllowed = { allowed },
        )
        ws.openAssist()
        allowed = false
        ws.openChat()
        assertEquals("the chat did not open, the open panel stays", AiScreen.ASSIST, ws.screen)
        allowed = true
        ws.openChat()
        assertEquals(AiScreen.CHAT, ws.screen)
        assertFalse("the Assist texts were dropped", ws.assist.step is AiAssistStep.Working)
    }

    @Test fun theTextFieldCountsCodePointsAndDeletesGraphemes() {
        val f = AiTextField(3)
        f.sink.apply(ComposerUpdate(commit = "ሰላም"))
        assertEquals(3, f.length)
        assertFalse(f.overLimit)
        f.sink.apply(ComposerUpdate(commit = "👍🏽"))
        assertTrue(f.overLimit)
        f.sink.apply(ComposerUpdate(deleteBefore = 1))
        assertEquals("one backspace removes the whole emoji with its skin tone", "ሰላም", f.text)
        f.sink.apply(ComposerUpdate(composing = "ነ"))
        assertEquals("ሰላምነ", f.text)
        assertFalse(f.toString().contains("ሰ"))
    }

    // ------------------------------------------------------------ ADR 0052: switching never loses the task

    @Test fun assistKeepsItsActionTextAndResultAcrossTheKeysAndBack() {
        val h = H()
        h.ws.openAssist(AiAssistAction.REPLY)
        h.ws.assist.source.set("Are you coming tonight?")
        h.ws.assist.run()
        h.actions.answer(0, FakeAiActions.ok("Yes, see you."))
        h.ws.park() // to the keys
        assertFalse(h.ws.isOpen)
        assertTrue(h.ws.hasSession(AiScreen.ASSIST))
        h.ws.openAssist(AiAssistAction.REPLY)
        assertEquals("Are you coming tonight?", h.ws.assist.source.text)
        assertTrue(h.ws.assist.step is AiAssistStep.Result)
        // A different action starts that action instead of showing the wrong result.
        h.ws.park()
        h.ws.openAssist(AiAssistAction.EXPLAIN)
        assertEquals(AiAssistAction.EXPLAIN, h.ws.assist.action)
    }

    /**
     * Reply, Explain, Summarise and Format are tiles of one panel: opening another tile parks the first one's session with
     * its text and its running request instead of cancelling and clearing them; each tile's dot follows its own session.
     */
    @Test fun anotherAssistTileKeepsTheFirstTilesTextAndRunningRequest() {
        val h = H()
        h.ws.openAssist(AiAssistAction.REPLY)
        h.ws.assist.source.set("Are you coming tonight?")
        h.ws.assist.run()
        assertTrue(h.ws.assist.busy)
        h.ws.park() // back to the AI tools grid
        h.ws.openAssist(AiAssistAction.SUMMARIZE)
        assertEquals(AiAssistAction.SUMMARIZE, h.ws.assist.action)
        assertTrue("Summarise starts on its own text", h.ws.assist.source.isBlank)
        assertFalse("the reply request is not cancelled", h.actions.submitted[0].cancelled)
        assertEquals(setOf(AiAssistAction.REPLY, AiAssistAction.SUMMARIZE), h.ws.liveAssistActions)
        assertTrue("Reply is parked behind Summarise", h.ws.hasParkedSession)
        h.actions.answer(0, FakeAiActions.ok("Yes, see you there."))
        h.ws.park()
        h.ws.openAssist(AiAssistAction.REPLY)
        assertEquals("Are you coming tonight?", h.ws.assist.source.text)
        assertEquals("Yes, see you there.", (h.ws.assist.step as AiAssistStep.Result).shownText)
        assertEquals("nothing was sent again", 1, h.actions.submitted.size)
        h.ws.close() // the reply was applied: only that session ends
        assertEquals(setOf(AiAssistAction.SUMMARIZE), h.ws.liveAssistActions)
        h.ws.discard()
        assertTrue(h.ws.liveAssistActions.isEmpty())
        assertFalse(h.ws.hasSession(AiScreen.ASSIST))
    }

    @Test fun hidingTheKeyboardCancelsTheRunningRequestOfEveryAssistTile() {
        val h = H()
        h.ws.openAssist(AiAssistAction.REPLY)
        h.ws.assist.source.set("Are you coming tonight?")
        h.ws.assist.run()
        h.ws.openAssist(AiAssistAction.EXPLAIN)
        h.ws.assist.source.set("A long word")
        h.ws.assist.run()
        assertEquals(2, h.actions.submitted.size)
        h.ws.onKeyboardHidden()
        assertTrue(h.actions.submitted.all { it.cancelled })
        h.ws.openAssist(AiAssistAction.REPLY)
        assertEquals("the text stays for a quick return", "Are you coming tonight?", h.ws.assist.source.text)
    }

    @Test fun emailKeepsItsDraftToneAndRecipientWhileAnotherTaskIsOpen() {
        val h = H()
        h.ws.openEmail()
        h.ws.email.chooseTone(AiEmailTone.FRIENDLY)
        h.ws.email.instructions.set("Thank the team")
        h.ws.email.recipient.set("Dawit")
        h.ws.openChat()
        h.ws.chat.input.set("hello there")
        h.ws.openEmail()
        assertEquals(AiEmailTone.FRIENDLY, h.ws.email.tone)
        assertEquals("Thank the team", h.ws.email.instructions.text)
        assertEquals("Dawit", h.ws.email.recipient.text)
        h.ws.openChat()
        assertEquals("the chat message survived too", "hello there", h.ws.chat.input.text)
    }

    @Test fun anUntouchedTaskHasNothingToResume() {
        val h = H()
        h.ws.openEmail()
        h.ws.park()
        assertFalse(h.ws.hasSession(AiScreen.EMAIL))
        assertFalse(h.ws.hasParkedSession)
    }

    @Test fun parkingWhileTypingEndsTypingAndKeepsTheFieldsText() {
        val h = H()
        h.ws.openAssist()
        h.ws.assist.startTyping(AiAssistField.SOURCE)
        h.tap("q")
        assertTrue(h.ws.typing)
        h.ws.park()
        assertFalse(h.ws.typing)
        assertNull(h.ws.fieldTyping())
        h.tap("z")
        assertEquals("the keys type into the host again, the box is untouched", "z", h.host.out.toString())
        h.ws.openAssist()
        assertEquals("q", h.ws.assist.source.text)
    }

    @Test fun discardForgetsEveryParkedTask() {
        val h = H()
        h.ws.openEmail()
        h.ws.email.instructions.set("private")
        h.ws.openChat()
        h.ws.chat.input.set("secret")
        h.ws.park()
        h.ws.discard()
        assertFalse(h.ws.hasSession(AiScreen.EMAIL))
        assertFalse(h.ws.hasSession(AiScreen.CHAT))
        assertEquals("", h.ws.email.instructions.text)
        assertEquals("", h.ws.chat.input.text)
    }

    /** AI-10: every chat open and Send used to reload the destinations and re-render; now it is throttled like the toolbar's. */
    @Test fun theChatsRefreshIsThrottled() {
        val h = H()
        h.ws.openChat()
        h.ws.chat.input.set("one")
        h.ws.chat.send()
        h.actions.answer(0, FakeAiActions.ok("a"))
        h.ws.chat.input.set("two")
        h.ws.chat.send()
        assertEquals(1, h.actions.refreshCount)
        h.now += AiToolbarController.REFRESH_WINDOW_MS + 1
        h.actions.answer(1, FakeAiActions.ok("b"))
        h.ws.chat.input.set("three")
        h.ws.chat.send()
        assertEquals(2, h.actions.refreshCount)
    }
}
