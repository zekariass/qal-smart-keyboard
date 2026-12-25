package com.qalsmartkeyboard.ime.ai

import android.app.Activity
import android.content.Context
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.toolbar.KeyboardEmptyState
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * U2.1 "Write with AI" (Figma page 05): the quick actions' Working (B), Result (C) and full-panel states (E) on a small
 * phone, and the Write Email split of Replace text / Insert at cursor (finding #7). The Actions panel (A) is in
 * [AiToolsGridTest], the chat (D) in [ChatPanelViewTest], the landscape footer (finding #6) in [WriteWithAiLandscapeTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WriteWithAiTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    @Before fun clean() {
        AiResultPrefs.setShowChanges(ctx, false)
        AiRewardedCredits.offer = { null }
    }

    @After fun reset() {
        AiRewardedCredits.offer = { null }
        animatorScale(1f)
    }

    private inner class H(initial: String = "hey can we move the meeting to friday because i have a dentist thing") {
        val actions = FakeAiActions()
        val ed = FakeEditor(initial)
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, initial.length, initial.length) }
        val links = ArrayList<AiLink>()
        val view = AiToolbarView(ctx)
        val c = AiToolbarController(actions, EditorAiAccess(adapter) { adapter.finishComposition() }, { it() }, {}, onChanged = { view.render() })

        init {
            view.controller = c
            view.heightProvider = { (300 * d).toInt() }
            view.onLink = { links += it }
            c.onFieldStarted(InputProfile.DEFAULT, "com.example.chat")
        }

        fun layout(): View {
            view.measure(View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            return view
        }

        fun texts(): List<String> = all(view).filterIsInstance<TextView>().map { it.text.toString() }
        fun buttons(): List<TextView> = view.buttonRow()?.let { r -> (0 until r.childCount).map { r.getChildAt(it) as TextView } }.orEmpty()
        fun labels() = buttons().map { it.text.toString() }
        fun described(desc: String): View = all(view).first { it.contentDescription?.toString() == desc }
    }

    /** The animator duration scale the system sets ("Remove animations" sets 0); a hidden static of [ValueAnimator]. */
    private fun animatorScale(scale: Float) {
        android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    private fun all(v: View): List<View> = if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)

    private fun roleOf(v: View): String? {
        val info = AccessibilityNodeInfoCompat.obtain()
        ViewCompat.onInitializeAccessibilityNodeInfo(v, info)
        return info.className?.toString()
    }

    // ------------------------------------------------------------ B · working

    @Test fun workingSaysWhatItDoesQuotesTheTextAndOffersCancelThatIsNotCounted() {
        val h = H()
        h.c.run(AiQuickAction.CLARIFY)
        h.layout()
        val t = h.texts()
        assertTrue("the title says the action: $t", t.contains("Making it clearer…"))
        assertTrue("the original is quoted", t.any { it.contains("hey can we move the meeting to friday") })
        assertTrue("the cancel note", t.contains("Cancel anytime. If the answer isn't ready yet, it isn't counted."))
        assertNotNull("the AI shimmer stands in for the spinner", h.view.shimmer)
        assertFalse("no spinner", all(h.view).any { it is android.widget.ProgressBar })
        val cancel = h.view.cancelButton as TextView
        assertEquals("Cancel", cancel.text.toString())
        assertEquals(android.widget.Button::class.java.name, roleOf(cancel))
        assertTrue("Cancel is in the fixed footer", all(h.view.footerView!!).contains(cancel))
        cancel.performClick()
        assertTrue("one tap cancels the call", h.actions.submitted.single().cancelled)
        assertTrue(h.c.panel is AiPanel.Closed)
    }

    @Test fun theWorkingTitleNamesEveryKindOfAction() {
        val cases = mapOf(
            AiQuickAction.GRAMMAR to ctx.getString(R.string.ai_working_grammar),
            AiQuickAction.SHORTEN to "Making it shorter…",
            AiQuickAction.EXPAND to "Making it longer…",
            AiQuickAction.SIMPLIFY to "Making it simpler…",
            AiQuickAction.FRIENDLY to "Changing the tone to Friendly…",
        )
        for ((action, title) in cases) {
            val h = H()
            h.c.run(action)
            assertTrue("$action: ${h.texts()}", h.texts().contains(title))
        }
    }

    @Test fun theShimmerMovesWithAnimationsOnAndStandsStillWithRemoveAnimations() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val on = H()
        on.c.run(AiQuickAction.REWRITE)
        activity.setContentView(on.view)
        assertTrue("animated", on.view.shimmer!!.animating)
        on.c.cancel()

        animatorScale(0f) // the system's "Remove animations"
        val off = H()
        off.c.run(AiQuickAction.REWRITE)
        activity.setContentView(off.view)
        assertNotNull(off.view.shimmer)
        assertFalse("static with Remove animations", off.view.shimmer!!.animating)
    }

    // ------------------------------------------------------------ C · result

    @Test fun theResultHasThreeLabelledActionsAndAnotherVersionInTheHeader() {
        val h = H()
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Could we move the meeting to Friday? I have a dentist appointment."))
        h.layout()
        assertEquals(listOf("Replace text", "Insert at cursor", "Copy"), h.labels())
        h.buttons().forEach {
            assertEquals("${it.text} is a button", android.widget.Button::class.java.name, roleOf(it))
            assertTrue("${it.text} has its words: no icon-only pill", it.text.isNotBlank())
            assertTrue("${it.text} is 48 dp tall", it.height >= (48 * d).toInt())
        }
        assertTrue("Result is the default view", h.texts().contains("Result"))
        assertTrue(h.texts().contains("Show changes"))
        assertEquals("Could we move the meeting to Friday? I have a dentist appointment.", h.view.resultText!!.text.toString())
        // ↻ asks for a different version (the next variation), not the same answer again.
        h.described(ctx.getString(R.string.ai_regenerate)).performClick()
        assertEquals(2, h.actions.submitted.size)
        assertEquals(AiTask.Rewrite(null, variation = 1), h.actions.submitted[1].request.task)
    }

    @Test fun showChangesMarksRemovedAndAddedWordsIsSpokenAndIsRemembered() {
        val h = H("hey can we meet friday")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Could we meet Friday?"))
        all(h.view).filterIsInstance<TextView>().first { it.text.toString() == "Show changes" }.performClick()
        val text = h.view.resultText!!.text as Spanned
        val struck = text.getSpans(0, text.length, StrikethroughSpan::class.java).map { text.substring(text.getSpanStart(it), text.getSpanEnd(it)) }
        val added = text.getSpans(0, text.length, UnderlineSpan::class.java).map { text.substring(text.getSpanStart(it), text.getSpanEnd(it)) }
        assertTrue("removed words are struck through: $struck", struck.any { it.contains("hey can") } && struck.any { it.contains("friday") })
        assertTrue("added words are marked: $added", added.any { it.contains("Could") } && added.any { it.contains("Friday?") })
        val desc = h.view.resultText!!.contentDescription.toString()
        assertTrue("TalkBack hears the counts and the result: $desc", desc.startsWith("Changes:") && desc.endsWith("Could we meet Friday?"))
        assertTrue(AiResultPrefs.showChanges(ctx))

        // A new result opens on "Show changes" again: the choice is remembered on the device.
        val next = H("hey can we meet friday")
        next.c.run(AiQuickAction.REWRITE)
        next.actions.answer(0, FakeAiActions.ok("Could we meet Friday?"))
        assertTrue((next.view.resultText!!.text as Spanned).getSpans(0, next.view.resultText!!.text.length, StrikethroughSpan::class.java).isNotEmpty())
        // Back to Result: the plain text, and that is remembered too.
        all(next.view).filterIsInstance<TextView>().first { it.text.toString() == "Result" }.performClick()
        assertEquals("Could we meet Friday?", next.view.resultText!!.text.toString())
        assertEquals(0, (next.view.resultText!!.text as? Spanned)?.getSpans(0, 21, StrikethroughSpan::class.java)?.size ?: 0)
        assertFalse(AiResultPrefs.showChanges(ctx))
    }

    @Test fun backReturnsToTheChipsWithTheOriginalUntouched() {
        val h = H("hey can we meet friday")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Could we meet Friday?"))
        h.described(ctx.getString(R.string.ai_panel_back)).performClick()
        assertEquals("hey can we meet friday", h.ed.text.toString())
        assertFalse("the panel steps aside (parked for the return)", h.c.showing)
    }

    @Test fun replaceTextReplacesAndInsertAtCursorKeepsTheOriginal() {
        val h = H("hey can we meet friday")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Could we meet Friday?"))
        h.buttons().first { it.text.toString() == "Replace text" }.performClick()
        assertEquals("Could we meet Friday?", h.ed.text.toString())

        val i = H("hey can we meet friday")
        i.c.run(AiQuickAction.REWRITE)
        i.actions.answer(0, FakeAiActions.ok("Could we meet Friday?"))
        i.buttons().first { it.text.toString() == "Insert at cursor" }.performClick()
        assertTrue(i.ed.text.toString().startsWith("hey can we meet friday"))
        assertTrue(i.ed.text.toString().endsWith("Could we meet Friday?"))
    }

    // ------------------------------------------------------------ E · daily limit and the other full-panel states

    private val daily = AiAvailability(quota = mapOf(AiTaskKind.REWRITE to AiQuotaHint(0, 20, AiPeriod.DAILY, 1_900_000_000_000L)), planRank = 0)

    @Test fun theDailyLimitSaysSoInPlainWordsWithTheRefillAndGetPro() {
        val h = H()
        h.actions.availability = daily
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.QuotaExceeded(1_900_000_000_000L, canUpgrade = true)))
        h.layout()
        val t = h.texts()
        assertTrue(t.toString(), t.contains("You've used today's 20 AI actions"))
        assertTrue("the refill time and that typing still works: $t", t.any { it.startsWith("Your AI actions renew ") && it.contains("Typing") })
        assertEquals("no ad without a rewarded placement", listOf("Get Pro"), h.labels())
        h.buttons().single().performClick()
        assertEquals(listOf(AiLink.UPGRADE), h.links)
        assertEquals("the text is untouched", "hey can we move the meeting to friday because i have a dentist thing", h.ed.text.toString())
    }

    @Test fun theRewardedAdComesFirstOnlyWhenThePlacementIsOn() {
        AiRewardedCredits.offer = { AiRewardedCredits.Offer(5) }
        val h = H()
        h.actions.availability = daily
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.QuotaExceeded(null, canUpgrade = true, canBuyCredits = true)))
        assertEquals(listOf("Watch a short ad · +5 credits", "Get Pro", ctx.getString(R.string.ai_link_buy_credits)), h.labels())
        h.buttons().first().performClick()
        assertEquals(listOf(AiLink.EARN_CREDITS), h.links)
    }

    @Test fun signedOutOfflineAndUpdateShareTheLayoutWithOneActionEach() {
        val cases = listOf(
            AiFailure.UpdateRequired to (ctx.getString(R.string.ai_status_update) to ctx.getString(R.string.ai_link_update)),
        )
        for ((failure, copy) in cases) {
            val h = H()
            h.c.run(AiQuickAction.REWRITE)
            h.actions.answer(0, FakeAiActions.fail(failure))
            val title = all(h.view).filterIsInstance<TextView>().first { it.text.toString() == copy.first }
            assertTrue("$failure: the title is a heading", ViewCompat.isAccessibilityHeading(title))
            assertEquals("$failure: one action", listOf(copy.second), h.labels())
        }
    }

    private fun emptyState(h: H): KeyboardEmptyState = all(h.view).filterIsInstance<KeyboardEmptyState>().single()

    @Test fun signedOutIsTheEmptyStateWithSignInAndNotNowWhichClosesThePanel() {
        val h = H()
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.SignInRequired))
        val s = emptyState(h)
        assertEquals(ToolIcon.PERSON, s.icon)
        assertEquals("Sign in to use AI", s.titleView!!.text.toString())
        assertTrue(ViewCompat.isAccessibilityHeading(s.titleView!!))
        assertEquals("Sign in", s.primaryButton!!.text.toString())
        assertEquals("Not now", s.secondaryButton!!.text.toString())
        assertTrue("the buttons are in the view, not the footer", h.labels().isEmpty())
        s.primaryButton!!.performClick()
        assertEquals(listOf(AiLink.SIGN_IN), h.links)
        assertTrue(h.c.panel is AiPanel.Failed)
        s.secondaryButton!!.performClick()
        assertEquals("Not now closes the panel and opens nothing else", listOf(AiLink.SIGN_IN), h.links)
        assertFalse(h.c.panel is AiPanel.Failed)
    }

    @Test fun offlineIsTheEmptyStateAndTryAgainRunsTheSameRequestAgain() {
        val h = H()
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Offline))
        val s = emptyState(h)
        assertEquals(ToolIcon.REFRESH, s.icon)
        assertEquals("You're offline", s.titleView!!.text.toString())
        assertEquals("AI needs the internet. Your text is still in the field — try again when you're connected.", s.bodyView!!.text.toString())
        assertNull("one next step only", s.secondaryButton)
        assertEquals("Try again", s.primaryButton!!.text.toString())
        s.primaryButton!!.performClick()
        assertEquals("the same request went out again", 2, h.actions.submitted.size)
        assertEquals(h.actions.submitted[0].request.task.kind, h.actions.submitted[1].request.task.kind)
        assertEquals(h.actions.submitted[0].request.text, h.actions.submitted[1].request.text)
    }

    @Test fun otherFailuresKeepTheirMessageWithRetryAndClose() {
        val h = H()
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        assertEquals(listOf("Retry", "Close"), h.labels())
        assertTrue(h.texts().contains(AiMessages.failure(ctx, AiFailure.Timeout)))
    }

    // ------------------------------------------------------------ finding #7 · Write Email

    private inner class Mail(field: String) {
        val actions = FakeAiActions()
        val editor = FakeAiEditor(null, field)
        val view = AiPanelView(ctx)
        val ws = AiWorkspace(
            actions, editor, FakeClipboard(ClipAvailability.NONE, null), AiLanguagePrefs.InMemory(), post = { it() },
            keyboardLanguage = { "en" }, translateDefault = { "en" }, onChanged = { view.render() },
        )
        init {
            view.workspace = ws
            view.heightProvider = { (300 * d).toInt() }
        }
        fun footer(): List<TextView> = view.footerRow?.let { r -> (0 until r.childCount).map { r.getChildAt(it) as TextView } }.orEmpty()
        fun click(label: String) = footer().first { it.text.toString() == label }.performClick()
    }

    @Test fun anImprovedFieldDraftOffersReplaceTextAndInsertAtCursor() {
        val m = Mail("hi i want leave friday")
        m.ws.openEmail()
        assertEquals(AiEmailMode.IMPROVE, m.ws.email.mode)
        m.click(ctx.getString(R.string.ai_email_generate))
        m.actions.answer(0, AiOutcome.Success(AiResult("Dear manager, I would like Friday off.")))
        assertEquals(listOf("Replace text", "Insert at cursor", "Copy", "Regenerate", "Edit text", "Edit"), m.footer().map { it.text.toString() })
        m.click("Replace text")
        assertEquals("Dear manager, I would like Friday off.", m.editor.fieldText)
        assertTrue(m.editor.inserted.isEmpty())
    }

    @Test fun afterARefusedReplaceInsertAtCursorInserts() {
        val m = Mail("hi i want leave friday")
        m.ws.openEmail()
        m.click(ctx.getString(R.string.ai_email_generate))
        m.actions.answer(0, AiOutcome.Success(AiResult("Dear manager, I would like Friday off.")))
        // The user changed the field meanwhile: Replace is refused and nothing is changed.
        m.editor.fieldText = "hi i want leave friday and monday"
        m.click("Replace text")
        assertEquals(AiNotice.REPLACE_REFUSED, m.ws.email.notice)
        assertEquals("hi i want leave friday and monday", m.editor.fieldText)
        assertTrue(m.editor.inserted.isEmpty())
        // Insert at cursor really inserts now (it used to try to replace again).
        m.click("Insert at cursor")
        assertEquals(listOf("Dear manager, I would like Friday off."), m.editor.inserted)
        assertEquals("the field text is kept", "hi i want leave friday and monday", m.editor.fieldText)
        assertEquals(AiApplied.INSERTED, m.ws.email.insert(replace = false))
    }

    @Test fun aNewEmailOffersOnlyInsertAtCursor() {
        val m = Mail("")
        m.ws.openEmail()
        m.ws.email.instructions.set("ask for Friday off")
        m.click(ctx.getString(R.string.ai_email_generate))
        m.actions.answer(0, AiOutcome.Success(AiResult("Dear manager,")))
        assertFalse(m.ws.email.canReplace)
        assertEquals("Insert at cursor", m.footer().first().text.toString())
        assertNull(m.footer().firstOrNull { it.text.toString() == "Replace text" })
    }
}
