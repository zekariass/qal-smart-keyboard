package com.qalsmartkeyboard.ime.ai

import android.text.InputType as T
import com.qalsmartkeyboard.ime.DefaultEnabledLanguages
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InMemoryModePreferences
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.KeyKind
import com.qalsmartkeyboard.ime.KeyboardController
import com.qalsmartkeyboard.ime.userdict.WordLearningSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Translate mode's state (U2.2 "tap to translate"): nothing read or sent without the tap, what one tap reads and sends,
 * Replace over exactly the sent range as one edit, out-of-date results, languages, the clipboard, errors and retries.
 */
class TranslateControllerTest {
    private class H(
        initial: String = "",
        val actions: FakeAiActions = FakeAiActions(),
        val prefs: AiLanguagePrefs = AiLanguagePrefs.InMemory(),
        var keyboard: String = "en",
        val clip: FakeClipboard = FakeClipboard(),
        profile: InputProfile = InputProfile.DEFAULT,
    ) {
        val ed = FakeEditor(initial)
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, initial.length, initial.length) }
        var changes = 0
        var refreshes = 0
        var commits = 0
        val clipboard = ArrayList<String>()
        private var n = 0
        val c = TranslateController(
            actions = actions,
            editor = EditorAiAccess(adapter) { commits++; adapter.finishComposition() },
            post = { it() },
            copyToClipboard = { clipboard += it },
            keyboardLanguage = { keyboard },
            clipboard = clip,
            prefs = prefs,
            refresh = { refreshes++ },
            newKey = { "key-${++n}" },
            onChanged = { changes++ },
        ).also { it.onFieldStarted(profile, "com.example.chat") }

        /** The person types into the app's field (as the keys do) and the editor reports it. */
        fun typeInField(text: String) {
            ed.commitText(text)
            report()
        }

        /** The editor reports its state (an `onUpdateSelection`). */
        fun report() {
            ed.deliver(adapter)
            c.onFieldChanged()
        }

        fun select(start: Int, end: Int) {
            ed.selStart = start
            ed.selEnd = end
            adapter.onSelectionUpdate(start, end, -1, -1)
        }

        fun sent() = actions.submitted.last().request
        fun result() = c.step as TranslateStep.Result
        fun failure() = (c.step as TranslateStep.Failed).failure
        fun reads() = ed.calls.count { it == "getSelectedText" || it == "getTextBeforeCursor" || it == "getTextAfterCursor" || it == "getAllText" }
        fun answer(text: String, i: Int = actions.submitted.size - 1) = actions.answer(i, FakeAiActions.ok(text))
    }

    private val mum = AiDestination("p1", "Mum", "am", isProfile = true, formality = "HONORIFIC")

    // ------------------------------------------------------------ nothing without the tap

    @Test fun openingReadsNothingFromTheFieldAndSendsNothing() {
        val h = H("ሰላም ነህ? ነገ እንገናኝ")
        h.select(0, 4)
        h.c.open()
        assertTrue(h.c.isOpen)
        assertEquals("not even the selection is read on open", 0, h.reads())
        assertTrue(h.actions.submitted.isEmpty())
        assertEquals("the plan state is refreshed (throttled by the toolbar)", 1, h.refreshes)
        assertTrue(h.c.step is TranslateStep.Idle)
        assertNull("the keys type into the app's field, not into the keyboard", h.c.fieldTyping())
    }

    @Test fun typingLanguagesAndSwapInTranslateModeSendNothingAndReadNothing() {
        val h = H("")
        h.c.open()
        h.typeInField("Hello ")
        h.typeInField("there")
        h.c.chooseDestination(AiLanguages.plain("ti"))
        h.c.swap()
        h.c.chooseSource(null)
        h.c.openPicker(TranslatePicker.DESTINATION)
        h.c.closePicker()
        h.c.onKeyboardLanguageChanged()
        assertTrue(h.actions.submitted.isEmpty())
        assertEquals("only a tap reads the field", 0, h.reads())
    }

    /** The real key path: with translate mode open the keys type into the app's field and no key sends anything. */
    @Test fun theKeysTypeIntoTheFieldAndNoKeySends() {
        val ed = FakeEditor("")
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, 0, 0) }
        val actions = FakeAiActions()
        lateinit var kc: KeyboardController
        val tc = TranslateController(actions, EditorAiAccess(adapter) { kc.commitComposition() }, { it() }, {}, { "en" })
        kc = KeyboardController(adapter, DefaultEnabledLanguages, InMemoryModePreferences(), WordLearningSink.None) {}
        kc.fieldTyping = { tc.fieldTyping() }
        adapter.onCompositionAbandoned = { kc.onCompositionAbandoned() }
        kc.startField(InputProfile.DEFAULT)
        tc.onFieldStarted(InputProfile.DEFAULT, "x")
        tc.open()
        val keys = kc.layout.rows.flatten()
        fun key(ch: Char) {
            kc.onKey(keys.first { it.kind == KeyKind.CHAR && it.text.equals(ch.toString(), ignoreCase = true) })
            ed.deliver(adapter)
            tc.onFieldChanged()
        }
        key('h')
        key('i')
        kc.onKey(keys.first { it.kind == KeyKind.SPACE })
        ed.deliver(adapter)
        key('y')
        key('o')
        assertTrue("typing never sends", actions.submitted.isEmpty())
        assertTrue("the field holds what the keys typed", ed.text.toString().lowercase().startsWith("hi "))
        // The tap: the word still being typed is finished first and is part of the message.
        tc.translate()
        assertEquals(1, actions.submitted.size)
        assertEquals(ed.text.toString().trim(), actions.submitted.single().request.text)
        assertEquals("", ed.composing)
        kc.onKey(keys.first { it.kind == KeyKind.ENTER })
        assertEquals("Enter is the app's (Send / new line), never a translate request", 1, actions.submitted.size)
    }

    // ------------------------------------------------------------ what one tap sends

    @Test fun aTapSendsTheWholeFieldOnceWithoutTheSpaceAround() {
        val h = H("  Hello there. How are you?  ")
        h.ed.selStart = 9 // the cursor in the middle: text after it is part of the message
        h.ed.selEnd = 9
        h.c.open()
        h.c.translate()
        assertEquals(1, h.actions.submitted.size)
        assertEquals("Hello there. How are you?", h.sent().text)
        assertEquals(AiTask.Translate(AiLanguages.plain("am"), null), h.sent().task)
        assertEquals("key-1", h.sent().requestId)
        assertTrue(h.c.step is TranslateStep.Working)
        h.c.translate() // one at a time
        assertEquals(1, h.actions.submitted.size)
        h.answer("ሰላም")
        assertEquals("ሰላም", h.result().shownText)
        assertEquals("nothing is written without Replace", "  Hello there. How are you?  ", h.ed.text.toString())
    }

    @Test fun aSelectionIsSentInsteadOfTheField() {
        val h = H("Keep this. Fix me please. After")
        h.select(11, 24)
        h.c.open()
        h.c.translate()
        assertEquals("Fix me please", h.sent().text)
        assertTrue((h.c.target as TranslateTarget.Field).selection)
    }

    @Test fun theOpenCompositionIsFinishedBeforeTheRead() {
        val h = H("Good morning")
        h.c.open()
        val before = h.commits
        h.c.translate()
        assertEquals("the word being typed is finished first", before + 1, h.commits)
    }

    @Test fun aLongMessageIsCappedAtTheLimitFromItsStartAndSaysSo() {
        val word = "word "
        val long = word.repeat(TranslateController.MAX_TEXT / word.length + 200).trim()
        val h = H(long) // the cursor at its end
        h.c.open()
        h.c.translate()
        val sent = h.sent().text
        assertTrue(sent.length <= TranslateController.MAX_TEXT)
        assertTrue("cut at a space near the limit", sent.length > TranslateController.MAX_TEXT * 9 / 10)
        assertFalse(sent.endsWith(" "))
        assertTrue("from the message's own start", long.startsWith(sent))
        assertTrue(h.c.target!!.capped)
        // Replace puts the translation over exactly the part that was sent; the rest stays.
        h.answer("T")
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("T" + long.substring(sent.length), h.ed.text.toString())
    }

    @Test fun aShortMessageIsNotCapped() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        assertFalse(h.c.target!!.capped)
    }

    @Test fun anEmptyFieldIsALocalFailureAndSendsNothing() {
        for (text in listOf("", "   \n ")) {
            val h = H(text)
            h.c.open()
            h.c.translate()
            assertEquals(AiFailure.NothingToProcess, h.failure())
            assertTrue(h.actions.submitted.isEmpty())
            // Type the message, then Translate again.
            h.typeInField("Hi")
            h.c.translate()
            assertEquals("Hi", h.sent().text)
        }
    }

    @Test fun anEditorThatDoesNotAnswerSendsNothing() {
        val h = H("Hello")
        h.ed.answersTextQueries = false
        h.c.open()
        h.c.translate()
        assertEquals(AiFailure.NothingToProcess, h.failure())
        assertTrue(h.actions.submitted.isEmpty())
    }

    // ------------------------------------------------------------ Replace

    @Test fun replaceIsOneUndoableEditOverExactlyTheSentRangeAndKeepsTranslateMode() {
        val h = H("ሰላም ነህ? ነገ እንገናኝ")
        h.c.open()
        h.c.translate()
        h.answer("Hi, how are you? See you tomorrow")
        val batches = h.ed.batchEdits
        val unbatched = h.ed.unbatchedChanges
        val writes = h.ed.calls.count { it == "commitText" }
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("Hi, how are you? See you tomorrow", h.ed.text.toString())
        assertEquals("one batch edit (one undo step)", batches + 1, h.ed.batchEdits)
        assertEquals("nothing written outside it", unbatched, h.ed.unbatchedChanges)
        assertEquals(writes + 1, h.ed.calls.count { it == "commitText" })
        assertTrue("nothing pressed the app's Send or Enter", h.ed.actions.isEmpty() && h.ed.keys.isEmpty())
        assertTrue("translate mode stays on", h.c.isOpen)
        assertTrue("the card is ready for the next message", h.c.step is TranslateStep.Idle)
        assertNull(h.c.target)
    }

    @Test fun replaceOfASelectionKeepsTheTextAroundIt() {
        val h = H("Keep this. Fix me please. After")
        h.select(11, 24)
        h.c.open()
        h.c.translate()
        h.answer("እባክህ አስተካክለኝ")
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("Keep this. እባክህ አስተካክለኝ. After", h.ed.text.toString())
    }

    @Test fun replaceStillFindsTheRangeAfterTheCursorMoved() {
        val h = H("  Hello there  ")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.ed.userMovesCursor(1) // a tap elsewhere: the text is the same
        h.report()
        assertFalse(h.c.outOfDate)
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("  ሰላም  ", h.ed.text.toString())
    }

    @Test fun anEditAfterTheTapMakesTheResultOutOfDateAndReplaceDoesNothing() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        assertTrue(h.c.canReplace)
        h.typeInField(" there")
        assertTrue(h.c.outOfDate)
        assertFalse(h.c.canReplace)
        val writes = h.ed.calls.count { it == "commitText" }
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("the newer text stays", "Hello there", h.ed.text.toString())
        assertEquals(writes, h.ed.calls.count { it == "commitText" })
        assertEquals("never re-sent by itself", 1, h.actions.submitted.size)
        // Translate again reads what the field holds now.
        h.c.translate()
        assertEquals("Hello there", h.sent().text)
        assertFalse(h.c.outOfDate)
    }

    @Test fun anEditWhileTheRequestRunsMarksTheResultOutOfDateWhenItArrives() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.typeInField("!")
        assertTrue(h.c.outOfDate)
        assertFalse("the request is not cancelled", h.actions.submitted.single().cancelled)
        h.answer("ሰላም")
        assertTrue(h.c.step is TranslateStep.Result)
        assertTrue(h.c.outOfDate)
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("Hello!", h.ed.text.toString())
        assertEquals(1, h.actions.submitted.size)
    }

    /** Without an onUpdateSelection (an editor that does not report), Replace still reads the range back and refuses. */
    @Test fun replaceReadsTheRangeBackEvenWithoutAReport() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.ed.text.replace(0, 5, "Help!") // the app changed it; no report reached the keyboard
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("Help!", h.ed.text.toString())
        assertTrue(h.c.outOfDate)
    }

    @Test fun theAppClearingTheFieldAfterSendMakesItOutOfDate() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.ed.text.setLength(0)
        h.ed.userMovesCursor(0)
        h.report()
        assertTrue(h.c.outOfDate)
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("", h.ed.text.toString())
    }

    @Test fun anEditorThatSelectsSomethingElseIsRefusedAndTheCursorGoesBack() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.ed.selectsShort = true
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("Hello", h.ed.text.toString())
        assertEquals(5, h.ed.selStart)
        assertEquals(5, h.ed.selEnd)
        assertTrue(h.c.outOfDate)
    }

    @Test fun cursorMovesDoNotMakeItOutOfDateAndReportsReadOnlyWhileAResultIsShown() {
        val h = H("Hello")
        h.c.open()
        h.ed.userMovesCursor(2)
        h.report()
        assertEquals("idle: nothing is read on a report", 0, h.reads())
        h.c.translate()
        h.answer("ሰላም")
        h.ed.userMovesCursor(1)
        h.report()
        assertFalse(h.c.outOfDate)
        h.typeInField("x")
        assertTrue(h.c.outOfDate)
        val reads = h.reads()
        h.typeInField("y")
        assertEquals("once out of date, reports read nothing", reads, h.reads())
    }

    // ------------------------------------------------------------ languages

    @Test fun theSourceStartsAtDetectWithTheKeyboardLanguageShown() {
        val h = H(keyboard = "am")
        h.c.open()
        assertTrue(h.c.direction.isAuto)
        assertEquals("Detect · Amharic", h.c.sourceLabel("Detect"))
        assertEquals("en", h.c.destination.language)
        h.keyboard = "ti"
        h.c.onKeyboardLanguageChanged()
        assertEquals("Detect · Tigrinya", h.c.sourceLabel("Detect"))
    }

    @Test fun pickedLanguagesAreSentAndRemembered() {
        val h = H("Akkam")
        h.c.open()
        h.c.openPicker(TranslatePicker.SOURCE)
        assertEquals(TranslatePicker.SOURCE, h.c.picker)
        h.c.chooseSource("om")
        assertEquals(TranslatePicker.NONE, h.c.picker)
        h.c.openPicker(TranslatePicker.DESTINATION)
        h.c.chooseDestination(mum)
        assertEquals(mapOf("om" to "p1"), (h.prefs as AiLanguagePrefs.InMemory).pairs)
        h.c.translate()
        assertEquals(AiTask.Translate(mum, "om"), h.sent().task)
    }

    @Test fun tappingTheOpenSideAgainClosesItsListAndBackStepsOut() {
        val h = H()
        h.c.open()
        h.c.openPicker(TranslatePicker.DESTINATION)
        h.c.openPicker(TranslatePicker.DESTINATION)
        assertEquals(TranslatePicker.NONE, h.c.picker)
        h.c.openPicker(TranslatePicker.SOURCE)
        h.c.startSearch()
        assertTrue(h.c.fieldTyping() != null)
        assertTrue(h.c.back())
        assertFalse(h.c.searching)
        assertTrue(h.c.back())
        assertEquals(TranslatePicker.NONE, h.c.picker)
        assertFalse("translate mode itself: the service parks it", h.c.back())
        assertTrue(h.c.isOpen)
    }

    @Test fun swapTurnsTheDirectionAroundAndRemembersIt() {
        val h = H("Hello", keyboard = "am")
        h.c.open()
        h.c.swap()
        assertEquals("en", h.c.direction.source)
        assertEquals("am", h.c.destination.language)
        assertEquals("lang:am", (h.prefs as AiLanguagePrefs.InMemory).pairs["en"])
        h.c.translate()
        assertEquals(AiTask.Translate(AiLanguages.plain("am"), "en"), h.sent().task)
    }

    @Test fun swapAfterADetectedSourceUsesTheDetectedLanguageAndMarksTheResultOutOfDate() {
        val h = H("ሰላም ነህ", keyboard = "en")
        h.c.open()
        h.c.translate()
        assertEquals(AiTask.Translate(AiLanguages.plain("am"), null), h.sent().task)
        h.actions.answer(0, AiOutcome.Success(AiResult("ሰላም", language = "am", sourceLanguage = "ti")))
        assertEquals("ti", h.c.detected)
        assertEquals("Detect · Tigrinya", h.c.sourceLabel("Detect"))
        h.c.swap()
        assertEquals("the destination becomes the source", "am", h.c.direction.source)
        assertEquals("the detected source becomes the destination", "ti", h.c.destination.language)
        assertTrue(h.c.step is TranslateStep.Result)
        assertTrue("a new direction makes the result out of date", h.c.outOfDate)
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
        assertEquals("ሰላም ነህ", h.ed.text.toString())
        assertEquals(1, h.actions.submitted.size)
    }

    @Test fun aNewDestinationOrSourceMarksTheResultOutOfDate() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.c.chooseDestination(AiLanguages.plain("ti"))
        assertTrue(h.c.outOfDate)
        assertFalse(h.c.canReplace)
        h.c.translate()
        assertEquals(AiLanguages.plain("ti"), (h.sent().task as AiTask.Translate).destination)
        h.answer("ሰላም")
        assertFalse(h.c.outOfDate)
        h.c.chooseSource("en")
        assertTrue(h.c.outOfDate)
    }

    @Test fun anAppRuleIsTheDefaultDestination() {
        val a = FakeAiActions().apply { appRule = { pkg -> if (pkg == "com.example.chat") mum else null } }
        val h = H(actions = a)
        assertEquals("Mum", h.c.destination.label)
        h.c.onFieldStarted(InputProfile.DEFAULT, "com.other")
        assertEquals("Amharic", h.c.destination.label)
    }

    @Test fun theResultKeepsTheServersLanguageForItsDirection() {
        val h = H("Hello")
        h.c.open()
        h.c.chooseDestination(AiLanguages.plain("ar"))
        h.c.translate()
        h.actions.answer(0, AiOutcome.Success(AiResult("مرحبا", language = "ar")))
        assertEquals("ar", h.result().language)
        assertTrue(AiLanguages.isRtl(h.result().language))
    }

    @Test fun alternativesCanBePickedAndTheChosenOneReplaces() {
        val h = H("Send it")
        h.c.open()
        h.c.translate()
        h.actions.answer(0, FakeAiActions.ok("main", AiAlternative("to a woman", "alt-f")))
        h.c.selectAlternative(0)
        assertEquals("alt-f", h.result().shownText)
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("alt-f", h.ed.text.toString())
    }

    // ------------------------------------------------------------ closing, parking, fields

    @Test fun closeDropsTheResultAndCancelsTheCall() {
        val h = H("Good morning")
        h.c.open()
        h.c.translate()
        h.c.close()
        assertFalse(h.c.isOpen)
        assertTrue(h.actions.submitted.single().cancelled)
        assertNull(h.c.target)
        h.answer("late")
        assertTrue(h.c.step is TranslateStep.Idle)
        h.c.open()
        assertTrue("opens fresh", h.c.step is TranslateStep.Idle)
        assertFalse(h.c.hasSession)
    }

    @Test fun closeAfterAResultForgetsIt() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.c.close()
        assertTrue(h.c.step is TranslateStep.Idle)
        assertNull(h.c.target)
        assertFalse(h.c.parked)
        assertFalse(h.c.hasSession)
    }

    @Test fun sensitiveAndNoAiFieldsNeverOpenIt() {
        val profiles = listOf(
            InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD, 0, false, 0),
            InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_WEB_PASSWORD, 0, false, 0),
            InputProfile.from(T.TYPE_CLASS_NUMBER or T.TYPE_NUMBER_VARIATION_PASSWORD, 0, false, 0),
            // A "hidden" password field: a visible-password field the app names as a password.
            InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0, false, 0, "Password"),
            // Incognito (no personalised learning): AI is off.
            InputProfile.from(T.TYPE_CLASS_TEXT, android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, false, 0),
            InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 0, false, 0),
        )
        for (p in profiles) {
            val h = H("secret", profile = p, clip = FakeClipboard(ClipAvailability.TEXT, "x"))
            assertFalse(p.allowsAi)
            h.c.open()
            assertFalse(h.c.isOpen)
            h.c.translate()
            h.c.pasteCopiedMessage()
            assertTrue(h.actions.submitted.isEmpty())
            assertEquals(0, h.reads())
            assertEquals(0, h.refreshes)
            assertEquals(0, h.clip.descriptionReads)
        }
    }

    @Test fun aNewFieldClosesTranslateAndRestartsTheDirection() {
        val h = H("x")
        h.c.open()
        h.c.chooseSource("am")
        h.c.translate()
        h.c.onFieldStarted(InputProfile.DEFAULT, "com.other")
        assertFalse(h.c.isOpen)
        assertTrue(h.c.direction.isAuto)
        assertTrue(h.actions.submitted.single().cancelled)
        h.answer("late")
        assertTrue("a late answer never lands", h.c.step is TranslateStep.Idle)
    }

    @Test fun parkingKeepsTheResultAndOpenResumesWithoutSending() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.c.park()
        assertFalse(h.c.isOpen)
        assertTrue(h.c.parked)
        assertTrue(h.c.hasSession)
        h.c.open()
        assertTrue(h.c.isOpen)
        assertEquals("ሰላም", h.result().shownText)
        assertEquals(1, h.actions.submitted.size)
        assertEquals(AiApplied.REPLACED, h.c.replace())
        assertEquals("ሰላም", h.ed.text.toString())
    }

    @Test fun anEditWhileParkedIsSeenOnReturn() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.c.park()
        h.ed.commitText(" 😀") // the emoji panel typed into the field; no report reached translate
        h.c.open()
        assertTrue(h.c.outOfDate)
        assertEquals(AiApplied.ORIGINAL_CHANGED, h.c.replace())
    }

    @Test fun parkingWithNothingToKeepJustCloses() {
        val h = H()
        h.c.open()
        h.c.park()
        assertFalse(h.c.parked)
        assertFalse(h.c.isOpen)
    }

    @Test fun aRequestKeepsRunningWhileParkedAndHidingTheKeyboardCancelsIt() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.c.park()
        assertFalse(h.actions.submitted.single().cancelled)
        h.c.open()
        assertTrue(h.c.step is TranslateStep.Working)
        h.c.onKeyboardHidden()
        assertTrue(h.actions.submitted.single().cancelled)
        assertTrue(h.c.step is TranslateStep.Idle)
    }

    // ------------------------------------------------------------ cancel, errors, retry

    @Test fun cancelAbortsAndTheCardIsIdleAgain() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.c.cancel()
        assertTrue(h.actions.submitted.single().cancelled)
        assertTrue(h.c.step is TranslateStep.Idle)
        h.answer("late")
        assertTrue(h.c.step is TranslateStep.Idle)
    }

    @Test fun retryAfterANetworkErrorReusesTheKeyAndText() {
        for (f in listOf(AiFailure.Timeout, AiFailure.Offline, AiFailure.Busy())) {
            val h = H("Hello")
            h.c.open()
            h.c.translate()
            h.actions.answer(0, FakeAiActions.fail(f))
            assertSame(f, h.failure())
            h.c.retry()
            val a = h.actions.submitted[0].request
            val b = h.actions.submitted[1].request
            assertEquals(a.requestId, b.requestId)
            assertEquals("Hello", b.text)
            assertEquals(a.task, b.task)
        }
    }

    @Test fun retryAfterTheFieldChangedReadsItAgainWithANewKey() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        h.typeInField(" there")
        h.c.retry()
        assertEquals("Hello there", h.sent().text)
        assertNotEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
    }

    @Test fun retryAfterOtherFailuresUsesANewKey() {
        for (f in listOf(AiFailure.ServiceUnavailable, AiFailure.GuardrailFailed)) {
            val h = H("Hello")
            h.c.open()
            h.c.translate()
            h.actions.answer(0, FakeAiActions.fail(f))
            h.c.retry()
            assertNotEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        }
    }

    @Test fun aRetryBlockedOfflineKeepsTheKeyDecisionOfTheSentRequest() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.actions.answer(0, FakeAiActions.fail(AiFailure.ServiceUnavailable))
        h.actions.availability = AiAvailability(block = AiBlock.OFFLINE)
        h.c.retry()
        assertEquals(AiFailure.Offline, h.failure())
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

    @Test fun everyServerFailureIsShownAndKeepsTheFieldUntouched() {
        val failures = listOf(
            AiFailure.QuotaExceeded(1_800_000_000_000, true), AiFailure.RateLimited(30), AiFailure.NotEntitled, AiFailure.OnDeviceOnly,
            AiFailure.ConsentRequired("AI_PROCESSING"), AiFailure.GuardrailFailed, AiFailure.ContentRejected, AiFailure.LanguageUnsupported,
            AiFailure.SignInRequired, AiFailure.AccountBlocked, AiFailure.UpdateRequired, AiFailure.ServiceUnavailable, AiFailure.Other,
        )
        for (f in failures) {
            val h = H("Field")
            h.c.open()
            h.c.translate()
            h.actions.answer(0, FakeAiActions.fail(f))
            assertSame(f, h.failure())
            assertEquals("Field", h.ed.text.toString())
        }
    }

    @Test fun blockedStatesShowBeforeAnythingIsReadOrSent() {
        val cases = mapOf(
            AiBlock.OFFLINE to AiFailure.Offline,
            AiBlock.SIGNED_OUT to AiFailure.SignInRequired,
            AiBlock.UPDATE_REQUIRED to AiFailure.UpdateRequired,
        )
        for ((block, failure) in cases) {
            val a = FakeAiActions().apply { availability = AiAvailability(block = block) }
            val h = H("Hello", actions = a)
            h.c.open()
            assertEquals(failure, h.c.blocker)
            assertEquals("offline may be retried", block == AiBlock.OFFLINE, h.c.canTranslate)
            h.c.translate()
            assertEquals(failure, h.failure())
            assertTrue(a.submitted.isEmpty())
            assertEquals("a blocked tap reads nothing", 0, h.reads())
            a.availability = AiAvailability()
            h.c.retry()
            assertEquals(1, a.submitted.size)
        }
    }

    @Test fun aPlanWithoutTranslationShowsTheUpgradeLinkAndSendsNothing() {
        val a = FakeAiActions().apply { availability = AiAvailability(entitled = setOf(AiTaskKind.GRAMMAR)) }
        val h = H("Hello", actions = a)
        h.c.open()
        assertEquals(AiFailure.NotEntitled, h.c.blocker)
        assertEquals(AiLink.UPGRADE, h.c.blocker!!.link)
        assertFalse(h.c.canTranslate)
        h.c.translate()
        assertEquals(AiFailure.NotEntitled, h.failure())
        assertTrue(a.submitted.isEmpty())
    }

    @Test fun eachTapIsOneRequestOfOneTranslateAction() {
        val h = H("Hello")
        h.c.open()
        h.c.translate()
        h.answer("ሰላም")
        h.typeInField("!")
        h.c.translate()
        h.answer("ሰላም!")
        assertEquals(2, h.actions.submitted.size)
        assertTrue(h.actions.submitted.all { it.request.task is AiTask.Translate })
        assertNotEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
    }

    // ------------------------------------------------------------ the copied message (T8.13)

    @Test fun theClipboardIsProbedByDescriptionOnOpenAndReadOnlyOnTheTap() {
        val h = H(clip = FakeClipboard(ClipAvailability.TEXT, "ሰላም ነህ"))
        h.c.open()
        assertEquals(ClipAvailability.TEXT, h.c.clip)
        assertEquals(0, h.clip.contentReads)
        h.c.pasteCopiedMessage()
        assertEquals(1, h.clip.contentReads)
        assertEquals("ሰላም ነህ", h.sent().text)
        assertEquals("the field is not read for a copied message", 0, h.reads())
        h.answer("Hi")
        assertTrue(h.result().target is TranslateTarget.Clipboard)
        assertFalse("a copied message is copied, never replaced", h.c.canReplace)
        assertEquals(AiApplied.FAILED, h.c.replace())
        h.c.copy()
        assertEquals(listOf("Hi"), h.clipboard)
        assertEquals(AiNotice.COPIED, h.c.notice)
        // Typing a reply does not make it out of date.
        h.typeInField("ok")
        assertFalse(h.c.outOfDate)
        h.c.dismissResult()
        assertTrue(h.c.step is TranslateStep.Idle)
    }

    @Test fun aSensitiveOrEmptyClipIsNeverRead() {
        for (state in listOf(ClipAvailability.SENSITIVE, ClipAvailability.NONE)) {
            val h = H(clip = FakeClipboard(state, "x"))
            h.c.open()
            h.c.pasteCopiedMessage()
            assertEquals(0, h.clip.contentReads)
            assertTrue(h.actions.submitted.isEmpty())
        }
    }

    @Test fun aClipThatTurnedEmptyReadsNothingAndProbesAgain() {
        val clip = FakeClipboard(ClipAvailability.TEXT, null)
        val h = H(clip = clip)
        h.c.open()
        h.c.pasteCopiedMessage()
        assertTrue(h.actions.submitted.isEmpty())
        clip.state = ClipAvailability.NONE
        h.c.pasteCopiedMessage()
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun pastingWhileOfflineShowsTheBlockerAndReadsNothing() {
        val a = FakeAiActions().apply { availability = AiAvailability(block = AiBlock.OFFLINE) }
        val h = H(actions = a, clip = FakeClipboard(ClipAvailability.TEXT, "x"))
        h.c.open()
        h.c.pasteCopiedMessage()
        assertEquals(AiFailure.Offline, h.failure())
        assertEquals(0, h.clip.contentReads)
        assertTrue(a.submitted.isEmpty())
    }

    @Test fun aLongCopiedMessageIsCapped() {
        val h = H(clip = FakeClipboard(ClipAvailability.TEXT, "x".repeat(TranslateController.MAX_TEXT + 50)))
        h.c.open()
        h.c.pasteCopiedMessage()
        assertEquals(TranslateController.MAX_TEXT, h.sent().text.length)
        assertTrue(h.c.target!!.capped)
    }
}
