package com.qalsmartkeyboard.ime.ai

import android.text.InputType as T
import android.view.inputmethod.EditorInfo as E
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AiToolbarControllerTest {
    private class H(initial: String = "", val actions: FakeAiActions = FakeAiActions()) {
        val ed = FakeEditor(initial)
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, initial.length, initial.length) }
        var changes = 0
        var now = 1_000_000L
        val clipboard = ArrayList<String>()
        private var n = 0
        val c = AiToolbarController(
            actions = actions,
            editor = EditorAiAccess(adapter) { adapter.finishComposition() },
            post = { it() },
            copyToClipboard = { clipboard += it },
            newKey = { "key-${++n}" },
            onChanged = { changes++ },
            clock = { now },
        ).also { it.onFieldStarted(InputProfile.DEFAULT, "com.example.chat") }

        val panel get() = c.panel
        fun review() = c.panel as AiPanel.Review
        fun failed() = (c.panel as AiPanel.Failed).failure
    }

    // ------------------------------------------------------------ flow

    @Test fun replacingTheWholeFieldNeedsNoSelectAllAction() {
        // Jetpack Compose fields select everything on the "select all" action and still answer false.
        val h = H("Hello. How are you")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Hi, how are you?"))
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("Hi, how are you?", h.ed.text.toString())
        assertEquals("nothing stays selected", h.ed.selStart, h.ed.selEnd)
    }

    @Test fun aRefusedWholeFieldReplacePutsTheCursorBack() {
        val h = H("Hello. How are you")
        h.ed.selectsShort = true
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Hi, how are you?"))
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("the draft is untouched", "Hello. How are you", h.ed.text.toString())
        assertNull("the draft is not left selected: the next key would overwrite it", h.ed.getSelectedText())
        assertEquals(18, h.ed.selEnd)
    }

    @Test fun rewriteTheWholeFieldThenReplace() {
        val h = H("Hello. How are you")
        h.c.run(AiQuickAction.REWRITE)
        assertTrue(h.panel is AiPanel.Working)
        val sent = h.actions.submitted.single().request
        // The field's whole text is the input, read automatically at tap time: not the sentence before the cursor.
        assertEquals("Hello. How are you", sent.text)
        assertEquals(AiTask.Rewrite(null), sent.task)
        assertEquals("key-1", sent.requestId)
        // Typing continues while the request is in flight: nothing blocks, no second call.
        h.ed.commitText("?")
        assertEquals(1, h.actions.submitted.size)

        h.actions.answer(0, FakeAiActions.ok("እንዴት ነህ"))
        assertEquals("Hello. How are you", h.review().original)
        assertEquals("እንዴት ነህ", h.review().shownText)
        assertEquals("Hello. How are you?", h.ed.text.toString()) // nothing inserted yet

        // The text changed after the request ("?" typed): Replace changes nothing and never inserts next to the original
        // (AI-02); the panel stays for Insert or Copy.
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("Hello. How are you?", h.ed.text.toString())
        assertTrue(h.panel is AiPanel.Review)
        assertEquals(AiApplied.INSERTED, h.c.insert())
        assertEquals("Hello. How are you? እንዴት ነህ", h.ed.text.toString())
        assertTrue(h.panel is AiPanel.Closed)
    }

    @Test fun anUnchangedFieldIsReplacedWholesale() {
        val h = H("fix this draft please")
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals("fix this draft please", h.actions.submitted.single().request.text)
        h.actions.answer(0, FakeAiActions.ok("Fix this draft, please."))
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("Fix this draft, please.", h.ed.text.toString())
        assertEquals(23, h.ed.selStart) // the cursor lands at the end of the replacement
    }

    @Test fun anOversizedFieldIsRefusedLocallyEvenWithoutASelection() {
        val h = H("x".repeat(AiTextTarget.MAX_CHARS + 1)) // no selection: the whole field overflows
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals(AiFailure.TooLong, h.failed())
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun replaceAcrossSeveralSentencesRewritesThemAll() {
        val h = H("One. Two three")
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals("One. Two three", h.actions.submitted.single().request.text) // both sentences, not the last one
        h.actions.answer(0, FakeAiActions.ok("One. Two, three."))
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("One. Two, three.", h.ed.text.toString())
    }

    @Test fun selectionWinsOverTheFieldAndIsReplaced() {
        val h = H("Keep this. Fix me please. After")
        h.ed.selStart = 11
        h.ed.selEnd = 24
        h.c.run(AiQuickAction.REWRITE)
        assertEquals("Fix me please", h.actions.submitted.single().request.text)
        h.actions.answer(0, FakeAiActions.ok("Please fix me"))
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("Keep this. Please fix me. After", h.ed.text.toString())
    }

    @Test fun insertKeepsTheOriginalAndAddsASpace() {
        val h = H("Good morning")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("እንደምን አደርክ"))
        assertEquals(AiApplied.INSERTED, h.c.insert())
        assertEquals("Good morning እንደምን አደርክ", h.ed.text.toString())
    }

    /** The connection died before the tap: Insert and Replace say so and keep the (charged) result on screen. */
    @Test fun anEditTheEditorRefusesIsNotReportedAppliedAndTheResultStays() {
        val h = H("Good morning")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("እንደምን አደርክ"))
        h.ed.acceptsEdits = false
        assertEquals(AiApplied.FAILED, h.c.insert())
        assertEquals("እንደምን አደርክ", h.review().shownText)
        assertTrue(h.c.replace() != AiApplied.REPLACED)
        assertEquals("the result is still shown", "እንደምን አደርክ", h.review().shownText)
        assertEquals("Good morning", h.ed.text.toString())
        h.ed.acceptsEdits = true
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("እንደምን አደርክ", h.ed.text.toString())
    }

    /** Each edit of [EditorAiAccess] answers false when the editor does not take it. */
    @Test fun everyEditorAccessEditReportsARefusedCommit() {
        val ed = FakeEditor("one two")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, 7, 7) }
        val access = EditorAiAccess(adapter) {}
        ed.acceptsEdits = false
        assertFalse(access.insertAtCursor("x"))
        assertFalse(access.replaceBeforeCursor("two", "2"))
        assertFalse(access.replaceAll("one two", "1 2"))
        ed.selStart = 4
        adapter.onSelectionUpdate(4, 7, -1, -1)
        assertFalse(access.replaceSelection("two", "2"))
        assertEquals("one two", ed.text.toString())
    }

    @Test fun insertAfterASelectionCollapsesItFirst() {
        val h = H("abc def ghi")
        h.ed.selStart = 4
        h.ed.selEnd = 7
        h.adapter.onSelectionUpdate(4, 7, -1, -1)
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.ok("DEF"))
        h.c.insert()
        assertEquals("abc def DEF ghi", h.ed.text.toString())
    }

    @Test fun alternativesCanBePickedAndCopied() {
        val h = H("Send it")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("main", AiAlternative("to a woman", "alt-f")))
        h.c.selectAlternative(0)
        assertEquals("alt-f", h.review().shownText)
        h.c.copy()
        assertEquals(listOf("alt-f"), h.clipboard)
        h.c.replace()
        assertEquals("alt-f", h.ed.text.toString())
    }

    @Test fun nothingIsInsertedWithoutTheUser() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.ok("Hello!"))
        assertEquals("Hello", h.ed.text.toString())
        assertFalse(h.ed.calls.any { it.startsWith("commitText") || it.startsWith("deleteSurrounding") })
        assertTrue(h.ed.actions.isEmpty() && h.ed.keys.isEmpty()) // nothing pressed Send/Enter
    }

    @Test fun toneTilesAreToneAdjustAndSimplifyIsARewriteMode() {
        val tones = mapOf(
            AiQuickAction.PROFESSIONAL to AiTone.PROFESSIONAL, AiQuickAction.FRIENDLY to AiTone.FRIENDLY,
            AiQuickAction.POLITE to AiTone.POLITE, AiQuickAction.CONCISE to AiTone.CONCISE,
            AiQuickAction.APOLOGETIC to AiTone.APOLOGETIC, AiQuickAction.HONORIFIC to AiTone.HONORIFIC,
        )
        for ((action, tone) in tones) {
            val h = H("send the report")
            h.c.run(action)
            val task = h.actions.submitted.single().request.task
            assertEquals(AiTask.Rewrite(tone), task)
            assertEquals(AiTaskKind.TONE, task.kind)
        }
        val h = H("send the report")
        h.c.run(AiQuickAction.SIMPLIFY)
        assertEquals(AiTask.Simplify(), h.actions.submitted.single().request.task)
        assertEquals("send the report", h.actions.submitted.single().request.text)
    }

    @Test fun theOpenCompositionIsPartOfTheTextBeforeTheCursor() {
        val h = H("")
        h.ed.setComposingText("selam")
        h.adapter.onSelectionUpdate(5, 5, 0, 5)
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals("selam", h.actions.submitted.single().request.text)
    }

    // ------------------------------------------------------------ in flight, cancel, retry

    @Test fun aSecondTapWhileInFlightIsIgnored() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.c.run(AiQuickAction.REWRITE)
        assertEquals(1, h.actions.submitted.size)
        assertTrue(h.c.inFlight)
    }

    @Test fun cancelAbortsTheCallAndDropsTheLateAnswer() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.c.cancel()
        assertTrue(h.actions.submitted.single().cancelled)
        assertTrue(h.panel is AiPanel.Closed)
        h.actions.answer(0, FakeAiActions.ok("late"))
        assertTrue(h.panel is AiPanel.Closed)
        assertFalse(h.c.inFlight)
    }

    @Test fun retryAfterANetworkErrorReusesTheKeyAndText() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        assertEquals(AiFailure.Timeout, h.failed())
        h.c.retry() // the field still reads the same: the first request may have arrived, so the key is kept
        val a = h.actions.submitted[0].request
        val b = h.actions.submitted[1].request
        assertEquals(a.requestId, b.requestId)
        assertEquals("Hello", b.text)
        h.actions.answer(1, FakeAiActions.ok("ሰላም"))
        assertEquals("ሰላም", h.review().shownText)
    }

    /** AI-20: the same key replays the first request, so a field edited meanwhile starts a new request with the current text. */
    @Test fun retryAfterTheFieldWasEditedReadsItAgainWithANewKey() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        h.ed.commitText(" changed")
        h.c.retry()
        val a = h.actions.submitted[0].request
        val b = h.actions.submitted[1].request
        assertNotEquals(a.requestId, b.requestId)
        assertEquals("Hello changed", b.text)
        h.actions.answer(1, FakeAiActions.ok("ሰላም"))
        assertEquals("Hello changed", h.review().original)
    }

    /** AI-06: "another result" from the review changes the prompt (variation), cycling 1..20, so it is not the same answer again. */
    @Test fun retryFromTheReviewAsksForTheNextVariation() {
        val h = H("Hello there")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Hi there"))
        h.c.retry()
        assertEquals(AiTask.Rewrite(null, variation = 1), h.actions.submitted[1].request.task)
        assertNotEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        h.actions.answer(1, FakeAiActions.ok("Hello"))
        h.c.retry()
        assertEquals(AiTask.Rewrite(null, variation = 2), h.actions.submitted[2].request.task)
        assertEquals(1, AiEmailRules.nextVariation(AiEmailRules.MAX_VARIATION))
        assertEquals(AiTask.Simplify(null, 1), AiTask.Simplify(null, 0).withNextVariation())
        assertEquals(AiTask.Grammar, AiTask.Grammar.withNextVariation()) // nothing to vary
    }

    /** AI-11: a rate limit with Retry-After holds Retry back until the server's time has passed; the panel shows the seconds left. */
    @Test fun retryWaitsForRetryAfter() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.RateLimited(30)))
        h.c.retry()
        assertEquals(1, h.actions.submitted.size)
        assertEquals(AiFailure.RateLimited(30), h.failed())
        h.now += 12_000
        h.c.retry()
        assertEquals(1, h.actions.submitted.size)
        assertEquals(AiFailure.RateLimited(18), h.failed())
        h.now += 18_000
        h.c.retry()
        assertEquals(2, h.actions.submitted.size)
        assertNotEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
    }

    /** AI-16: the first words of a field the user did not select are shown while the request runs. */
    @Test fun aRequestOnTheWholeFieldCarriesAUsingCue() {
        val h = H("Dear Sam, I wanted to ask whether the report is ready for review before Friday afternoon.")
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals("Dear Sam, I wanted to ask whether the…", h.c.sourceCue)
        h.c.cancel()
        assertNull(h.c.sourceCue)
        assertEquals("Hello world", AiTextTarget.cue("  Hello   world \n "))
    }

    @Test fun retryAfterOtherFailuresAndAnotherResultUseANewKey() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.GuardrailFailed))
        h.c.retry()
        assertNotEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        h.actions.answer(1, FakeAiActions.ok("Hello."))
        h.c.retry() // "another result" from the review
        assertNotEquals(h.actions.submitted[1].request.requestId, h.actions.submitted[2].request.requestId)
    }

    /** A server-answered failure is replayed for the same key (ADR 0007 D25): a retry is a new attempt. */
    @Test fun retryAfterServiceUnavailableUsesANewKey() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.ServiceUnavailable))
        h.c.retry()
        assertNotEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
    }

    /** A lost answer, then the server's replayed failure: the next retry rotates the key and can succeed. */
    @Test fun aReplayedFailureAfterALostAnswerRotatesTheKey() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        h.c.retry()
        h.actions.answer(1, FakeAiActions.fail(AiFailure.ServiceUnavailable))
        h.c.retry()
        val keys = h.actions.submitted.map { it.request.requestId }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[1], keys[2])
    }

    /** "Another result" while offline, then Retry online: the next variation goes out with a new key, not the old answer's key. */
    @Test fun anotherResultBlockedOfflineThenRetrySendsTheNextVariation() {
        val h = H("Hello there")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Hi there"))
        h.actions.availability = AiAvailability(block = AiBlock.OFFLINE)
        h.c.retry() // "another result"
        assertEquals("nothing is sent offline", 1, h.actions.submitted.size)
        assertEquals(AiFailure.Offline, h.failed())
        h.actions.availability = AiAvailability()
        h.c.retry()
        assertEquals(2, h.actions.submitted.size)
        assertNotEquals("the answered key would replay the same text", h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        assertEquals(AiTask.Rewrite(null, variation = 1), h.actions.submitted[1].request.task)
    }

    /** A Retry blocked offline keeps the key decision of the failure the server gave: an answered failure gets a new key. */
    @Test fun aRetryBlockedOfflineKeepsTheKeyDecisionOfTheSentRequest() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(0, FakeAiActions.fail(AiFailure.ServiceUnavailable))
        h.actions.availability = AiAvailability(block = AiBlock.OFFLINE)
        h.c.retry()
        assertEquals(1, h.actions.submitted.size)
        h.actions.availability = AiAvailability()
        h.c.retry()
        assertNotEquals("the server would replay its failure", h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        h.actions.answer(1, FakeAiActions.fail(AiFailure.Timeout))
        h.actions.availability = AiAvailability(block = AiBlock.OFFLINE)
        h.c.retry()
        h.actions.availability = AiAvailability()
        h.c.retry()
        assertEquals("an unanswered request keeps its key", h.actions.submitted[1].request.requestId, h.actions.submitted[2].request.requestId)
    }

    @Test fun busyAndUnansweredRequestsRetrySameKey() {
        for (f in listOf(AiFailure.Busy(), AiFailure.Timeout, AiFailure.Unreachable, AiFailure.Offline)) {
            val h = H("Hello")
            h.c.run(AiQuickAction.GRAMMAR)
            h.actions.answer(0, FakeAiActions.fail(f))
            h.c.retry()
            assertEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        }
    }

    @Test fun anAnswerThatArrivesSynchronouslyIsHandled() {
        val a = FakeAiActions().apply { autoAnswer = FakeAiActions.ok("done") }
        val h = H("Hello", a)
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals("done", h.review().shownText)
        assertFalse(h.c.inFlight)
    }

    // ------------------------------------------------------------ explicit action only, field rules

    @Test fun anAnswerForAnEarlierFieldNeverLandsInTheNextOne() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.c.onFieldStarted(InputProfile.DEFAULT, "other.app")
        assertTrue(h.actions.submitted.single().cancelled)
        h.actions.answer(0, FakeAiActions.ok("late"))
        assertTrue(h.panel is AiPanel.Closed)
    }

    @Test fun hidingTheKeyboardCancelsAndForgets() {
        val h = H("Hello")
        h.c.run(AiQuickAction.GRAMMAR)
        h.c.onKeyboardHidden()
        assertTrue(h.actions.submitted.single().cancelled)
        assertTrue(h.panel is AiPanel.Closed)
    }

    @Test fun toolbarIsHiddenInSensitiveFields() {
        fun visible(type: Int, options: Int = 0) =
            H().also { it.c.onFieldStarted(InputProfile.from(type, options, false, 0), "x") }.c.visible
        assertTrue(visible(T.TYPE_CLASS_TEXT))
        assertTrue(visible(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_FLAG_MULTI_LINE))
        assertFalse(visible(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD))
        assertFalse(visible(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertFalse(visible(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertFalse(visible(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_URI))
        assertFalse(visible(T.TYPE_CLASS_NUMBER))
        assertFalse(visible(T.TYPE_CLASS_NUMBER or T.TYPE_NUMBER_VARIATION_PASSWORD))
        assertFalse(visible(T.TYPE_CLASS_PHONE))
        assertFalse(visible(T.TYPE_CLASS_DATETIME))
        assertFalse(visible(T.TYPE_NULL))
        assertFalse(visible(T.TYPE_CLASS_TEXT, E.IME_FLAG_NO_PERSONALIZED_LEARNING)) // incognito
    }

    @Test fun aHiddenToolbarNeverCallsAnything() {
        val h = H("secret")
        h.c.onFieldStarted(InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD, 0, false, 0), "x")
        h.c.run(AiQuickAction.GRAMMAR)
        h.c.run(AiQuickAction.FRIENDLY)
        assertTrue(h.actions.submitted.isEmpty())
        assertEquals(0, h.actions.refreshCount)
        assertFalse(h.ed.calls.any { it == "getTextBeforeCursor" || it == "getSelectedText" })
    }

    @Test fun nothingReadsTheEditorUntilATap() {
        val h = H("Some text")
        h.c.onFieldStarted(InputProfile.DEFAULT, "x")
        h.c.onToolbarOpened() // the AI tools grid opened: plan state only
        assertFalse(h.ed.calls.any { it == "getTextBeforeCursor" || it == "getSelectedText" })
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun translateIsNotAQuickAction() {
        // ADR 0037 / 0041: translation is the translate panel's; the quick actions are transforms only.
        assertTrue(AiQuickAction.entries.none { it.task is AiTask.Translate })
        assertTrue(AiQuickAction.entries.all { it.task.kind in setOf(AiTaskKind.GRAMMAR, AiTaskKind.REWRITE, AiTaskKind.TONE) })
    }

    // ------------------------------------------------------------ graceful states

    @Test fun offlineSignedOutAndUpdateStatesMakeNoCall() {
        val cases = mapOf(
            AiBlock.OFFLINE to AiFailure.Offline,
            AiBlock.SIGNED_OUT to AiFailure.SignInRequired,
            AiBlock.UPDATE_REQUIRED to AiFailure.UpdateRequired,
        )
        for ((block, failure) in cases) {
            val a = FakeAiActions().apply { availability = AiAvailability(block = block) }
            val h = H("Hello", a)
            h.c.run(AiQuickAction.GRAMMAR)
            assertEquals(failure, h.failed())
            assertTrue(a.submitted.isEmpty())
            assertFalse(h.ed.calls.any { it == "getTextBeforeCursor" }) // nothing even read
        }
    }

    @Test fun goingOnlineAgainLetsRetryThrough() {
        val a = FakeAiActions().apply { availability = AiAvailability(block = AiBlock.OFFLINE) }
        val h = H("Hello", a)
        h.c.run(AiQuickAction.GRAMMAR)
        a.availability = AiAvailability()
        h.c.retry()
        assertEquals(1, a.submitted.size)
    }

    @Test fun everyServerFailureIsShownAndKeepsTheEditorUntouched() {
        val failures = listOf(
            AiFailure.QuotaExceeded(1_800_000_000_000, true), AiFailure.RateLimited(30), AiFailure.NotEntitled, AiFailure.OnDeviceOnly,
            AiFailure.ConsentRequired("AI_PROCESSING"), AiFailure.GuardrailFailed, AiFailure.ContentRejected, AiFailure.LanguageUnsupported,
            AiFailure.SignInRequired, AiFailure.AccountBlocked, AiFailure.UpdateRequired, AiFailure.ServiceUnavailable, AiFailure.Other,
            AiFailure.Busy(), AiFailure.Timeout, AiFailure.Offline,
        )
        for (f in failures) {
            val h = H("Hello")
            h.c.run(AiQuickAction.REWRITE)
            h.actions.answer(0, FakeAiActions.fail(f))
            assertSame(f, h.failed())
            assertEquals("Hello", h.ed.text.toString())
        }
    }

    @Test fun failuresPointToTheRightPlace() {
        assertEquals(AiLink.UPGRADE, AiFailure.NotEntitled.link)
        assertEquals(AiLink.UPGRADE, AiFailure.QuotaExceeded(null, true).link)
        assertEquals(AiLink.UPGRADE, AiFailure.QuotaExceeded(null, false).link) // nothing offered: the plans screen still
        assertEquals(AiLink.AI_SETTINGS, AiFailure.OnDeviceOnly.link)
        assertEquals(AiLink.AI_SETTINGS, AiFailure.ConsentRequired(null).link)
        assertEquals(AiLink.SIGN_IN, AiFailure.SignInRequired.link)
        assertEquals(AiLink.UPDATE_APP, AiFailure.UpdateRequired.link)
        assertNull(AiFailure.GuardrailFailed.link)
    }

    @Test fun emptyAndOversizedTargetsAreLocalFailures() {
        val h = H("")
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals(AiFailure.NothingToProcess, h.failed())
        val big = H("x".repeat(AiTextTarget.MAX_CHARS + 1))
        big.ed.selStart = 0
        big.ed.selEnd = AiTextTarget.MAX_CHARS + 1
        big.c.run(AiQuickAction.GRAMMAR)
        assertEquals(AiFailure.TooLong, big.failed())
        assertTrue(h.actions.submitted.isEmpty() && big.actions.submitted.isEmpty())
    }

    @Test fun availabilityListenerRepaints() {
        val h = H("x")
        val before = h.changes
        h.actions.fireAvailabilityChanged()
        assertEquals(before + 1, h.changes)
    }

    @Test fun showingAndHidingTheKeyboardNeverRefreshes() {
        val h = H("secret words")
        repeat(25) {
            h.c.onFieldStarted(InputProfile.DEFAULT, "com.example.chat") // the keyboard appears in a field
            h.c.onKeyboardHidden()
        }
        assertEquals(0, h.actions.refreshCount)
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun openingTheToolbarRefreshesOncePerCacheWindow() {
        val h = H("secret words")
        h.c.onToolbarOpened()
        h.c.onToolbarOpened()
        h.c.run(AiQuickAction.GRAMMAR)
        h.c.onFieldStarted(InputProfile.DEFAULT, "com.other") // another field: still inside the window
        h.c.onToolbarOpened()
        assertEquals(1, h.actions.refreshCount)
        h.now += AiToolbarController.REFRESH_WINDOW_MS
        h.c.onToolbarOpened()
        assertEquals(2, h.actions.refreshCount)
    }

    @Test fun aLockedActionShowsTheUpgradeLinkAndSendsNothing() {
        val h = H("Hello there")
        h.actions.availability = AiAvailability(entitled = setOf(AiTaskKind.TRANSLATE, AiTaskKind.GRAMMAR, AiTaskKind.REWRITE))
        h.c.run(AiQuickAction.POLITE) // a tone is TONE_ADJUST, not in this plan
        assertEquals(AiFailure.NotEntitled, h.failed())
        assertEquals(AiLink.UPGRADE, h.failed().link)
        assertTrue(h.actions.submitted.isEmpty())
    }

    // ------------------------------------------------------------ ADR 0052: park and resume

    @Test fun parkingKeepsTheRequestAndTheReviewForTheReturn() {
        val h = H("Hello. How are you")
        h.c.run(AiQuickAction.REWRITE)
        assertTrue(h.c.showing)
        h.c.park()
        assertFalse("not shown while parked", h.c.showing)
        assertTrue("a running request is kept", h.panel is AiPanel.Working)
        assertFalse(h.actions.submitted[0].cancelled)
        assertEquals(AiQuickAction.REWRITE, h.c.activeAction)
        h.actions.answer(0, FakeAiActions.ok("እንዴት ነህ"))
        h.c.unpark()
        assertTrue(h.c.showing)
        assertEquals("እንዴት ነህ", h.review().shownText)
    }

    @Test fun tappingAnActionWhileItsRequestRunsShowsItAgainInsteadOfSendingTwice() {
        val h = H("Hello. How are you")
        h.c.run(AiQuickAction.REWRITE)
        h.c.park()
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals("no second call while one runs", 1, h.actions.submitted.size)
        assertTrue(h.c.showing)
    }

    @Test fun hidingTheKeyboardCancelsARunningRequestButParksAnAnswer() {
        val h = H("Hello. How are you")
        h.c.run(AiQuickAction.REWRITE)
        h.c.onKeyboardHidden()
        assertTrue(h.actions.submitted[0].cancelled)
        assertTrue(h.panel is AiPanel.Closed)
        h.c.run(AiQuickAction.GRAMMAR)
        h.actions.answer(1, FakeAiActions.ok("Hello. How are you?"))
        h.c.onKeyboardHidden()
        assertFalse("an answer waiting for review is parked, not shown over the keys", h.c.showing)
        assertTrue(h.panel is AiPanel.Review)
        h.c.unpark()
        assertTrue(h.c.showing)
    }

    /** An answered (charged) result of one tile is put aside, not dropped, when another tile runs; its tile brings it back. */
    @Test fun anotherTileKeepsTheAnsweredRequestAndItsTapBringsItBack() {
        val h = H("Hello. How are you")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("Hi. How are you?"))
        h.c.park()
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals(2, h.actions.submitted.size)
        assertEquals(setOf(AiQuickAction.REWRITE, AiQuickAction.GRAMMAR), h.c.liveActions)
        h.actions.answer(1, FakeAiActions.ok("Hello. How are you?"))
        h.c.park()
        h.c.run(AiQuickAction.REWRITE)
        assertEquals("nothing is sent again", 2, h.actions.submitted.size)
        assertTrue(h.c.showing)
        assertEquals(AiQuickAction.REWRITE, h.c.activeAction)
        assertEquals("Hi. How are you?", h.review().shownText)
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("Hi. How are you?", h.ed.text.toString())
        assertEquals("applying one result keeps the other", setOf(AiQuickAction.GRAMMAR), h.c.liveActions)
        h.c.onFieldStarted(InputProfile.DEFAULT, "other.app")
        assertTrue("a new field drops every kept request", h.c.liveActions.isEmpty())
    }

    @Test fun aNewFieldDropsTheParkedRequestAndRendersTheDrop() {
        val h = H("Hello. How are you")
        h.c.run(AiQuickAction.REWRITE)
        h.actions.answer(0, FakeAiActions.ok("x"))
        val before = h.changes
        h.c.onFieldStarted(InputProfile.DEFAULT, "other.app")
        assertTrue(h.panel is AiPanel.Closed)
        assertFalse(h.c.parked)
        assertTrue("the dropped card is cleared from the screen (it used to stay)", h.changes > before)
    }

    /** AI-02: an editor that cannot prove its whole text is worked on as the sentence before the cursor, and only that is replaced. */
    @Test fun anUnprovenFieldIsTheSentenceAndReplaceNeverDuplicatesIt() {
        val h = H("First line. teh sentence")
        h.ed.reportsWholeField = false
        h.c.run(AiQuickAction.GRAMMAR)
        assertEquals("teh sentence", h.actions.submitted.single().request.text)
        assertEquals("the Using cue names it", "teh sentence", h.c.sourceCue)
        h.actions.answer(0, FakeAiActions.ok("the sentence"))
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("First line. the sentence", h.ed.text.toString())

        val moved = H("First line. teh sentence")
        moved.ed.reportsWholeField = false
        moved.c.run(AiQuickAction.GRAMMAR)
        moved.actions.answer(0, FakeAiActions.ok("the sentence"))
        moved.ed.commitText(" now")
        assertEquals(AiApplied.ORIGINAL_CHANGED, moved.c.replace())
        assertEquals("First line. teh sentence now", moved.ed.text.toString()) // nothing inserted next to the original
        assertTrue(moved.panel is AiPanel.Review)
    }
}
