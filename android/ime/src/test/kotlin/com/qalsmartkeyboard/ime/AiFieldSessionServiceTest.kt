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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * ADR 0052 decision 5 and its 2026-12-15 amendment, at the service level (the review's finding 20: these were only
 * covered on the controllers): which restarts keep the AI tasks, the 2 minute grace period after the keyboard hides, and
 * the height of the whole keyboard while an AI field is typed into. Synthetic text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class AiFieldSessionServiceTest {
    @After fun reset() = AiActionsHolder.resetForTest()

    @Suppress("UNCHECKED_CAST")
    private fun <T> KeyboardImeService.field(name: String): T? {
        val f = KeyboardImeService::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(this) as T?
    }

    private fun mailField(
        pkg: String = "com.example.mail",
        id: Int = 0x7f0a0042,
        hint: String = "Message",
        type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
    ) = EditorInfo().apply {
        inputType = type
        packageName = pkg
        fieldId = id
        hintText = hint
    }

    private val actions = FakeAiActions()

    /** A service with the AI client attached and the keyboard shown in [info]. */
    private fun service(info: EditorInfo): KeyboardImeService {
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
        s.onStartInputView(info, false)
        shadowOf(s.mainLooper).idle()
        return s
    }

    /** Write Email open in [s] with its instructions typed and the request sent; [answered]: the e-mail came back. */
    private fun email(s: KeyboardImeService, answered: Boolean): AiWorkspace {
        s.field<AiToolHost>("aiToolHost")!!.openEmail()
        val ws = s.field<AiWorkspace>("aiWorkspace")!!
        ws.email.instructions.set("Thank the team for Friday")
        ws.email.generate()
        shadowOf(s.mainLooper).idle()
        assertTrue("the request runs", ws.email.busy)
        if (answered) {
            actions.answer(0, FakeAiActions.ok("Dear team, thank you for Friday."))
            shadowOf(s.mainLooper).idle()
            assertEquals(AiEmailStep.Preview, ws.email.step)
        }
        return ws
    }

    private fun assertDropped(ws: AiWorkspace) {
        assertEquals(AiScreen.CLOSED, ws.screen)
        assertTrue("the text never follows: '${ws.email.instructions.text}'", ws.email.instructions.isBlank)
        assertTrue("the result is gone", ws.email.body.isBlank)
    }

    // ------------------------------------------------------------------ restarts (sameField)

    @Test fun theProvenSameFieldRestartedKeepsTheTaskAndItsRequest() {
        val info = mailField()
        val s = service(info)
        val ws = email(s, answered = false)
        s.onStartInput(mailField(), true) // the app set its text: the same field starts again
        shadowOf(s.mainLooper).idle()
        assertEquals(AiScreen.EMAIL, ws.screen)
        assertEquals("Thank the team for Friday", ws.email.instructions.text)
        assertFalse("the running request goes on", actions.submitted.single().cancelled)
    }

    @Test fun aRestartIntoAnotherFieldOfTheSameAppDropsTheTask() {
        val s = service(mailField())
        val ws = email(s, answered = false)
        // Same app, same input type, restarted: but another field (its own id and hint).
        s.onStartInput(mailField(id = 0x7f0a0043, hint = "Subject"), true)
        shadowOf(s.mainLooper).idle()
        assertDropped(ws)
        assertTrue("the running request is cancelled", actions.submitted.single().cancelled)
    }

    @Test fun aRestartOfABrowserBoxAlwaysDropsTheTask() {
        // A web page: one view and one id for every box of every page, so even a restart that looks the same is not proof.
        val web = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        val s = service(mailField(pkg = "com.example.browser", id = 0x7f0a0010, hint = "", type = web))
        val ws = email(s, answered = true)
        s.onStartInput(mailField(pkg = "com.example.browser", id = 0x7f0a0010, hint = "", type = web), true)
        shadowOf(s.mainLooper).idle()
        assertDropped(ws)
    }

    @Test fun aRestartOfAFieldWithAGeneratedIdAndNoHintDropsTheTask() {
        // A generated id (no package byte) without a hint or label cannot tell one field from another (Compose, Flutter).
        val s = service(mailField(id = 17, hint = ""))
        val ws = email(s, answered = true)
        s.onStartInput(mailField(id = 17, hint = ""), true)
        shadowOf(s.mainLooper).idle()
        assertDropped(ws)
    }

    // ------------------------------------------------------------------ hidden and back (grace period)

    @Test fun hidingCancelsTheRunningRequestButKeepsItsText() {
        val s = service(mailField())
        val ws = email(s, answered = false)
        s.onFinishInputView(false)
        shadowOf(s.mainLooper).idle()
        assertTrue("hiding cancels the request (ADR 0007)", actions.submitted.single().cancelled)
        assertEquals("Thank the team for Friday", ws.email.instructions.text)
    }

    @Test fun aQuickReturnBringsTheTaskBackAsItWas() {
        val info = mailField()
        val s = service(info)
        val ws = email(s, answered = true)
        s.onFinishInputView(false)
        shadowOf(s.mainLooper).idleFor(Duration.ofSeconds(119)) // just inside the 2 minutes
        assertEquals("Dear team, thank you for Friday.", ws.email.body.text)
        s.onStartInputView(info, true)
        shadowOf(s.mainLooper).idle()
        assertEquals(AiScreen.EMAIL, ws.screen)
        assertEquals(AiEmailStep.Preview, ws.email.step)
        assertEquals("Dear team, thank you for Friday.", ws.email.body.text)
        assertEquals("the panel is shown again", View.VISIBLE, s.field<AiPanelView>("aiPanelView")!!.visibility)
        // The grace timer was stopped by the return: staying on screen longer drops nothing.
        shadowOf(s.mainLooper).idleFor(Duration.ofMinutes(3))
        assertEquals("Dear team, thank you for Friday.", ws.email.body.text)
    }

    @Test fun hiddenForTwoMinutesTheTaskIsDropped() {
        val info = mailField()
        val s = service(info)
        val ws = email(s, answered = true)
        s.onFinishInputView(false)
        shadowOf(s.mainLooper).idleFor(Duration.ofMinutes(2).plusSeconds(1))
        assertDropped(ws)
        s.onStartInputView(info, true)
        shadowOf(s.mainLooper).idle()
        assertEquals("the keys come back, not the panel", AiScreen.CLOSED, ws.screen)
        assertEquals(View.GONE, s.field<AiPanelView>("aiPanelView")!!.visibility)
    }

    @Test fun theEndOfTheInputSessionDropsTheTaskAtOnce() {
        val s = service(mailField())
        val ws = email(s, answered = true)
        s.onFinishInputView(true)
        shadowOf(s.mainLooper).idle()
        assertDropped(ws)
    }

    // ------------------------------------------------------------------ height of the whole keyboard

    private fun KeyboardImeService.columnHeight(): Int {
        val col = field<View>("column")!!
        val width = resources.displayMetrics.widthPixels
        col.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return col.measuredHeight
    }

    /**
     * ADR 0052 decisions 1 and 3, measured on the real column: an AI panel in the key area leaves the keyboard exactly as
     * tall as typing; typing into one of its fields adds the compact strip, at most one bar height (the bar stays).
     */
    @Test fun anAiPanelNeverMakesTheKeyboardTallerAndItsTypingStripAddsAtMostTheBar() {
        val s = service(mailField())
        val typing = s.columnHeight()
        val bar = s.field<View>("strip")!!.let {
            it.measure(View.MeasureSpec.makeMeasureSpec(s.resources.displayMetrics.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            it.measuredHeight
        }
        assertTrue(bar > 0)
        s.field<AiToolHost>("aiToolHost")!!.openEmail()
        shadowOf(s.mainLooper).idle()
        val ws = s.field<AiWorkspace>("aiWorkspace")!!
        assertEquals(AiScreen.EMAIL, ws.screen)
        assertEquals("the panel in the key area", typing, s.columnHeight())
        ws.email.startTyping(AiEmailField.INSTRUCTIONS)
        shadowOf(s.mainLooper).idle()
        assertTrue(ws.typing)
        val aiTyping = s.columnHeight()
        assertTrue("typing into the AI field: $aiTyping px vs $typing px typing, bar $bar px", aiTyping <= typing + bar)
    }
}
