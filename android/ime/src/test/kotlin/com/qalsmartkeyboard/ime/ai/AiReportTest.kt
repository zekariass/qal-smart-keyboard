package com.qalsmartkeyboard.ime.ai

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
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
 * "Report" on an AI answer (Google Play, AI-Generated Content): the state of the sheet, and that every keyboard surface
 * that shows an answer (quick actions, AI Assist, e-mail, chat, translate) offers it and sends the request's id with the
 * chosen reason.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class AiReportTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val actions = FakeAiActions()

    private fun all(v: View): List<View> = if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)
    private fun texts(v: View) = all(v).filterIsInstance<TextView>().map { it.text.toString() }
    private fun click(v: View, text: String) = assertTrue("clicked $text", all(v).filterIsInstance<TextView>().first { it.text.toString() == text }.performClick())
    private fun reportButtons(v: View) = all(v).filter { it.tag == REPORT_TAG }

    private var shown: String? = "r1"
    private var changes = 0
    private val reporter = AiReporter(actions, { it() }, { changes++ }) { it == shown }

    // ------------------------------------------------------------------ the state

    @Test fun aReasonIsSentOnceWithTheRequestIdAndThanks() {
        reporter.open("r1")
        assertEquals(AiReportSheet("r1", AiReportStage.CHOOSING), reporter.sheet)
        reporter.send(AiReportReason.OFFENSIVE)
        reporter.send(AiReportReason.OTHER) // already on its way
        assertEquals(AiReportStage.SENDING, reporter.sheet?.stage)
        assertEquals(1, actions.reports.size)
        assertEquals("r1", actions.reports[0].requestId)
        assertEquals(AiReportReason.OFFENSIVE, actions.reports[0].reason)
        actions.reports[0].onDone(true)
        assertEquals(AiReportStage.SENT, reporter.sheet?.stage)
        assertTrue(reporter.isReported("r1"))
        assertTrue(reporter.dismiss())
        reporter.open("r1")
        assertNull("a reported answer is not reported again", reporter.sheet)
    }

    @Test fun aFailureIsShownAndNothingIsSentAgainByItself() {
        reporter.open("r1")
        reporter.send(AiReportReason.WRONG)
        actions.reports[0].onDone(false)
        assertEquals(AiReportStage.FAILED, reporter.sheet?.stage)
        assertFalse(reporter.isReported("r1"))
        assertEquals("nothing is queued or retried", 1, actions.reports.size)
        reporter.send(AiReportReason.WRONG) // the user's own second try
        assertEquals(2, actions.reports.size)
    }

    @Test fun aPortThatCannotReportSaysSo() {
        val bare = object : AiActions by actions {
            override fun report(requestId: String, reason: AiReportReason, onDone: (Boolean) -> Unit) = throw IllegalStateException("broken")
        }
        val r = AiReporter(bare, { it() }, {}) { true }
        r.open("r1")
        r.send(AiReportReason.OTHER)
        assertEquals(AiReportStage.FAILED, r.sheet?.stage)
    }

    @Test fun theSheetOfAnAnswerNoLongerShownIsNeitherDrawnNorInTheWayOfBack() {
        reporter.open("r1")
        shown = "r2"
        assertNull(reporter.sheet)
        assertFalse(reporter.dismiss())
        reporter.send(AiReportReason.OTHER)
        assertTrue(actions.reports.isEmpty())
    }

    @Test fun aLateAnswerOfADismissedSheetStillMarksTheAnswerReported() {
        reporter.open("r1")
        reporter.send(AiReportReason.OTHER)
        reporter.dismiss()
        actions.reports[0].onDone(true)
        assertNull(reporter.sheet)
        assertTrue(reporter.isReported("r1"))
    }

    // ------------------------------------------------------------------ the surfaces

    private val reasons = listOf("Offensive or harmful", "Wrong or misleading", "Other")

    private fun assist(): Pair<AiWorkspace, AiPanelView> {
        val view = AiPanelView(ctx)
        val ws = AiWorkspace(
            actions, FakeAiEditor("some text"), FakeClipboard(), AiLanguagePrefs.InMemory(), post = { it() },
            keyboardLanguage = { "en" }, translateDefault = { "am" }, onChanged = { view.render() },
        )
        view.workspace = ws
        return ws to view
    }

    @Test fun assistResultHasReportAndShowsTheReasonsInPlaceOfTheResult() {
        val (ws, view) = assist()
        ws.openAssist(AiAssistAction.SUMMARIZE)
        actions.answer(0, FakeAiActions.named("the summary"))
        assertEquals(1, reportButtons(view).size)
        reportButtons(view).single().performClick()
        assertTrue(texts(view).containsAll(reasons))
        assertNull("no Replace or Insert under the sheet", view.footerRow)
        click(view, "Wrong or misleading")
        assertEquals("req-1", actions.reports.single().requestId)
        assertEquals(AiReportReason.WRONG, actions.reports.single().reason)
        actions.reports.single().onDone(true)
        assertTrue(texts(view).contains("Thanks, reported"))
        click(view, "Close")
        assertTrue(texts(view).contains("the summary"))
        assertTrue(texts(view).contains("Reported"))
    }

    @Test fun backClosesTheReportSheetBeforeThePanel() {
        val (ws, view) = assist()
        ws.openAssist(AiAssistAction.SUMMARIZE)
        actions.answer(0, FakeAiActions.named("the summary"))
        reportButtons(view).single().performClick()
        assertTrue(ws.back())
        assertTrue(texts(view).contains("the summary"))
        assertFalse(ws.back())
    }

    @Test fun anAnswerWithoutARequestIdHasNoReport() {
        val (ws, view) = assist()
        ws.openAssist(AiAssistAction.SUMMARIZE)
        actions.answer(0, FakeAiActions.ok("the summary"))
        assertTrue(reportButtons(view).isEmpty())
    }

    @Test fun theEmailPreviewHasReport() {
        val (ws, view) = assist()
        ws.openEmail()
        ws.email.setMode(AiEmailMode.NEW)
        ws.email.instructions.set("Ask for leave on Friday")
        ws.email.generate()
        actions.answer(actions.submitted.lastIndex, FakeAiActions.named("Dear Sir"))
        reportButtons(view).single().performClick()
        click(view, "Offensive or harmful")
        actions.reports.single().onDone(false)
        assertTrue(texts(view).contains("Couldn't send the report. Check your connection and try again."))
        assertTrue("the reasons stay for another try", texts(view).containsAll(reasons))
    }

    @Test fun everyReplyOfTheChatHasReport() {
        val view = ChatPanelView(ctx)
        val ws = AiWorkspace(
            actions, FakeAiEditor(), FakeClipboard(), AiLanguagePrefs.InMemory(), post = { it() },
            keyboardLanguage = { "en" }, translateDefault = { "am" }, onChanged = { view.render() },
        )
        view.controller = ws.chat
        ws.openChat()
        for ((i, q) in listOf("one", "two").withIndex()) {
            ws.chat.input.set(q)
            ws.chat.send()
            actions.answer(i, FakeAiActions.named("answer $q", "req-$q"))
        }
        assertEquals(2, reportButtons(view).size)
        reportButtons(view).first().performClick()
        click(view, "Other")
        assertEquals("req-one", actions.reports.single().requestId)
        assertEquals(AiReportReason.OTHER, actions.reports.single().reason)
        actions.reports.single().onDone(true)
        assertTrue(texts(view).contains("Thanks, reported"))
        assertTrue(ws.back())
        assertFalse(texts(view).contains("Thanks, reported"))
    }

    @Test fun theQuickActionReviewHasReport() {
        val ed = FakeEditor("Hello. How are you")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, ed.text.length, ed.text.length) }
        val view = AiToolbarView(ctx)
        val c = AiToolbarController(actions, EditorAiAccess(adapter) {}, { it() }, {}, onChanged = { view.render() })
        view.controller = c
        c.onFieldStarted(InputProfile.DEFAULT, "x")
        c.run(AiQuickAction.REWRITE)
        actions.answer(0, FakeAiActions.named("How are you doing"))
        reportButtons(view).single().performClick()
        assertTrue(texts(view).containsAll(reasons))
        assertNull(view.buttonRow())
        click(view, "Cancel")
        assertNotNull(view.buttonRow())
        assertTrue(actions.reports.isEmpty())
    }

    @Test fun theTranslationCardHasReport() {
        val ed = FakeEditor("ሰላም")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, ed.text.length, ed.text.length) }
        val view = TranslatePanelView(ctx)
        val c = TranslateController(
            actions = actions,
            editor = EditorAiAccess(adapter) { adapter.finishComposition() },
            post = { it() },
            copyToClipboard = {},
            keyboardLanguage = { "am" },
            clipboard = FakeClipboard(),
            onChanged = { view.render() },
        )
        view.controller = c
        view.haptics = { false }
        c.onFieldStarted(InputProfile.DEFAULT, "x")
        c.open()
        c.translate()
        actions.answer(0, FakeAiActions.named("Hello"))
        reportButtons(view).single().performClick()
        assertTrue(texts(view).containsAll(reasons))
        click(view, "Offensive or harmful")
        assertEquals("req-1", actions.reports.single().requestId)
        assertTrue(c.back())
        assertEquals("Hello", view.resultView?.text.toString())
    }
}
