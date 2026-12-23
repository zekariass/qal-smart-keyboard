package com.qalsmartkeyboard.ime.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.qalsmartkeyboard.ime.ComposerUpdate
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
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

/** The translate panel and its language list (ADR 0037): what each state shows, the controls' roles and names, every theme. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class TranslatePanelViewTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (360 * d).toInt()

    private inner class H(initial: String = "", val actions: FakeAiActions = FakeAiActions(), keyboard: String = "en", val clip: FakeClipboard = FakeClipboard()) {
        val ed = FakeEditor(initial)
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, initial.length, initial.length) }
        val view = TranslatePanelView(ctx)
        val list = TranslateLanguagesView(ctx)
        val links = ArrayList<AiLink>()
        val applied = ArrayList<AiApplied>()
        var closed = 0
        var backs = 0
        val c = TranslateController(
            actions = actions,
            editor = EditorAiAccess(adapter) { adapter.finishComposition() },
            post = { it() },
            copyToClipboard = {},
            keyboardLanguage = { keyboard },
            clipboard = clip,
            onChanged = {
                view.render()
                list.render()
            },
            onInputChanged = { view.renderInput() },
        )

        init {
            view.controller = c
            list.controller = c
            view.onLink = { links += it }
            view.onClose = { closed++ }
            view.onBack = { backs++ }
            view.onApplied = { applied += it }
            view.haptics = { false }
            list.haptics = { false }
            c.onFieldStarted(InputProfile.DEFAULT, "com.example.chat")
        }

        fun open(): H {
            c.open()
            view.visibility = View.VISIBLE
            layout()
            return this
        }

        fun type(t: String) = c.input.sink.apply(ComposerUpdate(commit = t))

        fun layout(): Int {
            view.forceLayout()
            view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            val bmp = Bitmap.createBitmap(widthPx, maxOf(1, view.measuredHeight), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            return view.measuredHeight
        }

        fun texts(v: View = view): List<TextView> = when (v) {
            is TextView -> if (v.visibility == View.VISIBLE) listOf(v) else emptyList()
            is ViewGroup -> if (v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
            else -> emptyList()
        }
        fun outputTexts() = texts(view.outputView).map { it.text.toString() }

        /** The body's output and the fixed footer (ADR 0052: the state's primary actions sit there). */
        fun shown() = (texts(view.outputView) + texts(view.footerView)).map { it.text.toString() }
        fun button(label: String): TextView = (texts(view.outputView) + texts(view.footerView)).first { it.text.toString() == label }
    }

    private val button = Button::class.java.name

    private fun roleOf(v: View) = v.createAccessibilityNodeInfo().className

    @Test fun theHeaderShowsBothSidesAndEveryControlIsANamedButton() {
        val h = H(keyboard = "am").open()
        assertEquals("Translate from Detect · Amharic. Change", h.view.sourceChipView.contentDescription.toString())
        assertEquals("Translate into English. Change", h.view.destinationChipView.contentDescription.toString())
        assertEquals("Swap languages", h.view.swapButtonView.contentDescription.toString())
        assertEquals("Translation settings", h.view.settingsButtonView.contentDescription.toString())
        assertEquals("Back to keyboard", h.view.closeButtonView.contentDescription.toString())
        assertEquals("Back", h.view.backButtonView.contentDescription.toString())
        for (v in listOf(h.view.sourceChipView, h.view.destinationChipView, h.view.swapButtonView, h.view.settingsButtonView, h.view.closeButtonView, h.view.backButtonView, h.view.translateButtonView)) {
            assertEquals(button, roleOf(v))
            assertTrue(v.isClickable)
        }
        // Visible labels: the Detect caption and the two languages.
        val shown = h.texts().map { it.text.toString() }
        assertTrue(shown.containsAll(listOf("Detect", "Amharic", "English")))
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun theBoxShowsTheHintThenTheTextWithAClearButton() {
        val h = H("Hello there. How are you").open()
        assertEquals("Type to translate", h.view.inputEditor.hint.toString())
        assertEquals("", h.view.inputEditor.buffer!!.text)
        assertEquals(View.GONE, h.view.clearButtonView.visibility)
        assertEquals("the last sentence is offered while empty", View.VISIBLE, h.view.sentenceChipView.visibility)
        assertFalse(h.view.translateButtonView.isEnabled)
        h.type("Selam")
        assertEquals("Selam", h.view.inputEditor.buffer!!.text)
        assertEquals("the caret follows the typing", 5, h.view.inputEditor.buffer!!.cursor)
        assertEquals("Text to translate: Selam", h.view.inputEditor.contentDescription.toString())
        assertEquals(View.VISIBLE, h.view.clearButtonView.visibility)
        assertEquals(View.GONE, h.view.sentenceChipView.visibility)
        assertTrue(h.view.translateButtonView.isEnabled)
        assertEquals("Translate to Amharic", h.view.translateButtonView.contentDescription.toString())
        h.view.clearButtonView.performClick()
        assertEquals("", h.c.input.text)
        assertEquals("", h.view.inputEditor.buffer!!.text)
    }

    @Test fun useLastSentenceFillsTheBoxAndLabelsIt() {
        val h = H("One. Two three").open()
        h.view.sentenceChipView.performClick()
        assertEquals("Two three", h.c.input.text)
        assertEquals("Last sentence", h.view.inputLabelView.text.toString())
        assertEquals(View.VISIBLE, h.view.inputLabelView.visibility)
    }

    @Test fun aDiscardWhileHiddenDropsTheResultViewsOnClear() {
        val h = H("Hi").open()
        h.type("Good morning")
        h.view.translateButtonView.performClick()
        h.actions.answer(0, AiOutcome.Success(AiResult("እንደምን አደርክ", sourceLanguage = "en")))
        h.layout()
        assertNotNull(h.view.resultView)
        h.view.visibility = View.GONE
        h.c.discard() // no render: the service clears the hidden panel itself
        assertTrue("the hidden panel still holds the old result until cleared", h.outputTexts().contains("እንደምን አደርክ"))
        h.view.clear()
        assertNull(h.view.resultView)
        assertFalse("nothing of the dropped text stays in the views", h.outputTexts().contains("እንደምን አደርክ"))
    }

    @Test fun translateShowsWorkingThenTheResultWithCopyReplaceAndInsert() {
        val h = H("Hi").open()
        h.type("Good morning")
        h.view.translateButtonView.performClick()
        assertTrue(h.c.step is TranslateStep.Working)
        assertTrue("Cancel is the footer's one action", h.shown().contains("Cancel"))
        assertTrue(h.outputTexts().contains("Translating to Amharic…"))
        h.actions.answer(0, AiOutcome.Success(AiResult("እንደምን አደርክ", sourceLanguage = "en")))
        h.layout()
        assertEquals("እንደምን አደርክ", h.view.resultView!!.text.toString())
        assertTrue(h.shown().containsAll(listOf("English → Amharic", "Copy", "Replace", "Insert")))
        assertFalse("typed text has no field source to replace", h.button("Replace").isEnabled)
        h.button("Copy").performClick()
        assertTrue("Copy turns into Copied", h.shown().contains("Copied"))
        h.button("Insert").performClick()
        assertEquals(listOf(AiApplied.INSERTED), h.applied)
        assertEquals("Hi እንደምን አደርክ", h.ed.text.toString())
        assertNull("the output is cleared for the next one", h.view.resultView)
    }

    @Test fun aDetectResultWithoutAReportedSourceDoesNotGuessTheKeyboardLanguage() {
        val h = H().open()
        h.type("Can you join us for dinner?")
        h.view.translateButtonView.performClick()
        h.actions.answer(0, AiOutcome.Success(AiResult("ንራት ምሳና ክትሳተፍ ትኽእልዶ?")))
        h.layout()
        assertTrue(h.outputTexts().contains("Detect language → Amharic"))
    }

    @Test fun cancelReturnsToTheBox() {
        val h = H().open()
        h.type("Hello")
        h.view.translateButtonView.performClick()
        h.button("Cancel").performClick()
        assertTrue(h.actions.submitted.single().cancelled)
        assertTrue(h.outputTexts().isEmpty())
        assertEquals("Hello", h.c.input.text)
    }

    @Test fun aSelectionOffersReplaceAlongsideInsert() {
        val h = H("abc def")
        h.ed.selStart = 4
        h.ed.selEnd = 7
        h.open()
        assertEquals("Selected text", h.view.inputLabelView.text.toString())
        h.view.translateButtonView.performClick()
        h.actions.answer(0, FakeAiActions.ok("DEF"))
        assertTrue(h.button("Replace").isEnabled)
        h.button("Replace").performClick()
        assertEquals(listOf(AiApplied.REPLACED), h.applied)
        assertEquals("abc DEF", h.ed.text.toString())
    }

    @Test fun aTapInTheBoxBringsTheKeysUpAndSendingBringsThePanelBack() {
        val h = H().open()
        assertFalse("the panel is shown first", h.c.typing)
        h.view.inputEditor.performClick()
        assertTrue("a tap in the box brings the keys up under the compact strip", h.c.typing)
        h.type("Hello")
        h.view.translateButtonView.performClick()
        assertFalse("sent: the panel shows the output", h.c.typing)
        h.actions.answer(0, FakeAiActions.ok("ሰላም"))
        assertTrue(h.shown().contains("Insert"))
    }

    @Test fun arabicResultsAreRightToLeft() {
        val h = H().open()
        h.c.chooseDestination(AiLanguages.plain("ar"))
        h.type("Hello")
        h.view.translateButtonView.performClick()
        h.actions.answer(0, AiOutcome.Success(AiResult("مرحبا", language = "ar")))
        assertTrue(h.view.resultRtl)
        h.c.chooseDestination(AiLanguages.plain("am"))
        h.view.translateButtonView.performClick()
        h.actions.answer(1, FakeAiActions.ok("ሰላም"))
        assertFalse(h.view.resultRtl)
    }

    @Test fun errorsShowTheMessageTheLinkAndRetryWhereItHelps() {
        val h = H().open()
        h.type("Hello")
        h.view.translateButtonView.performClick()
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        assertTrue(h.outputTexts().contains("That took too long. Try again."))
        h.button("Retry").performClick()
        assertEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        h.actions.answer(1, FakeAiActions.fail(AiFailure.QuotaExceeded(null, true)))
        assertFalse("no Retry for a used-up allowance", h.shown().contains("Retry"))
        h.button("See plans").performClick()
        assertEquals(listOf(AiLink.UPGRADE), h.links)
    }

    @Test fun aUsedUpAllowanceOffersSeePlansAndBuyCreditsAndCreditsAloneOffersOnlyBuyCredits() {
        val h = H().open()
        h.type("Hello")
        h.view.translateButtonView.performClick()
        h.actions.answer(0, FakeAiActions.fail(AiFailure.QuotaExceeded(null, canUpgrade = true, canBuyCredits = true)))
        assertTrue(h.shown().contains("See plans"))
        h.button("Buy credits").performClick()
        h.button("See plans").performClick()
        assertEquals(listOf(AiLink.BUY_CREDITS, AiLink.UPGRADE), h.links)

        h.view.translateButtonView.performClick()
        h.actions.answer(1, FakeAiActions.fail(AiFailure.QuotaExceeded(null, canUpgrade = false, canBuyCredits = true)))
        assertFalse(h.shown().contains("See plans"))
        h.button("Buy credits").performClick()
        assertEquals(AiLink.BUY_CREDITS, h.links.last())
    }

    @Test fun signedOutIsOneLineWithItsLinkBeforeAnythingIsSent() {
        val a = FakeAiActions().apply { availability = AiAvailability(block = AiBlock.SIGNED_OUT) }
        val h = H(actions = a).open()
        assertEquals(listOf("Try AI free — no account needed", "Try now"), h.outputTexts())
        h.button("Try now").performClick()
        assertEquals(listOf(AiLink.SIGN_IN), h.links)
        h.type("Hello")
        assertFalse(h.view.translateButtonView.isEnabled)
        assertTrue(a.submitted.isEmpty())
    }

    @Test fun settingsBackAndTheKeyboardButtonUseTheirCallbacks() {
        val h = H().open()
        h.view.settingsButtonView.performClick()
        assertEquals(listOf(AiLink.TRANSLATION), h.links)
        h.view.closeButtonView.performClick()
        assertEquals("the keyboard button goes to the keys", 1, h.closed)
        h.view.backButtonView.performClick()
        assertEquals("the back arrow goes back to the AI tools", 1, h.backs)
    }

    @Test fun theSourceListHasDetectAndSelfNamesWithTheCurrentChecked() {
        val h = H(keyboard = "am").open()
        h.view.sourceChipView.performClick()
        assertEquals(TranslatePicker.SOURCE, h.c.picker)
        assertEquals(
            listOf("Detect language" to true, "አማርኛ" to false, "ትግርኛ" to false, "Afaan Oromoo" to false, "English" to false, "العربية" to false),
            h.list.rows,
        )
        val row = h.list.rowView("ትግርኛ")!!
        val info = row.createAccessibilityNodeInfo()
        assertEquals(button, info.className)
        assertTrue(info.isCheckable)
        assertFalse(info.isChecked)
        assertEquals("Tigrinya", row.contentDescription.toString())
        row.performClick()
        assertEquals(TranslatePicker.NONE, h.c.picker)
        assertEquals("ti", h.c.direction.manualSource)
    }

    @Test fun theDestinationListEndsWithProfiles() {
        val h = H(keyboard = "en").open()
        h.view.destinationChipView.performClick()
        assertEquals(listOf("አማርኛ", "ትግርኛ", "Afaan Oromoo", "العربية", "Mum"), h.list.rows.map { it.first })
        assertTrue(h.list.rows.first().second)
        h.list.rowView("Mum")!!.performClick()
        assertEquals("Mum", h.c.destination.label)
    }

    @Test fun thePanelIsExactlyTheKeyAreaInEveryState() {
        val keys = (250 * d).toInt()
        val h = H().open()
        h.view.heightProvider = { keys }
        assertEquals("idle", keys, h.layout())
        h.type("A long text ".repeat(40))
        assertEquals("a long box", keys, h.layout())
        h.view.translateButtonView.performClick()
        assertEquals("working", keys, h.layout())
        h.actions.answer(0, FakeAiActions.ok("ረጅም ጽሑፍ ".repeat(80), AiAlternative("formal", "x")))
        assertEquals("a long result scrolls inside the panel", keys, h.layout())
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout)) // a late answer after the result is ignored
        h.c.translate()
        h.actions.answer(1, FakeAiActions.fail(AiFailure.Timeout))
        assertEquals("an error", keys, h.layout())
    }

    @Test fun theFooterKeepsThePrimaryActionsWhileTheBodyScrolls() {
        val keys = (250 * d).toInt()
        val h = H().open()
        h.view.heightProvider = { keys }
        h.type("Hello")
        h.view.translateButtonView.performClick()
        h.actions.answer(0, FakeAiActions.ok("ረጅም ጽሑፍ ".repeat(200)))
        h.layout()
        val footer = h.view.footerView
        assertTrue("the footer is inside the panel", footer.bottom <= h.view.measuredHeight && footer.height >= (48 * d).toInt())
        assertEquals(listOf("Copy", "Replace", "Insert"), h.texts(footer).map { it.text.toString() })
        for (b in h.texts(footer)) assertTrue("${b.text} is a 48 dp target", b.minHeight >= (48 * d).toInt())
    }

    @Test fun everyThemeDrawsEveryState() {
        for (theme in ThemeCatalog.all) {
            val h = H("abc").open()
            h.view.theme = theme
            h.list.theme = theme
            h.layout()
            h.type("Hello")
            h.view.translateButtonView.performClick()
            h.layout()
            h.actions.answer(0, FakeAiActions.ok("ሰላም"))
            h.layout()
            h.c.openPicker(TranslatePicker.DESTINATION)
            h.list.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            h.list.layout(0, 0, h.list.measuredWidth, h.list.measuredHeight)
            h.list.draw(Canvas(Bitmap.createBitmap(widthPx, h.list.measuredHeight, Bitmap.Config.ARGB_8888)))
            assertNotNull(theme.id, h.list.rowView("አማርኛ"))
        }
    }

    // ------------------------------------------------------------ T8.13 paste copied message

    @Test fun thePasteChipIsOfferedOnlyForATextClipWhileTheBoxIsEmpty() {
        val h = H(clip = FakeClipboard(ClipAvailability.TEXT, "Are you coming?")).open()
        val chip = h.view.pasteChip!!
        assertEquals("Paste the copied message and translate it", chip.contentDescription.toString())
        assertTrue("touch target is at least 48dp", chip.minimumHeight >= (48 * d).toInt())
        assertEquals(button, roleOf(chip))
        assertEquals("the content is not read until the tap", 0, h.clip.contentReads)
        h.type("x")
        assertNull("hidden once the box has text", h.view.pasteChip)
        h.c.clearInput()
        assertNotNull("back after clearing", h.view.pasteChip)
    }

    @Test fun theTapFillsTheBoxAndStartsTheTranslation() {
        val h = H(clip = FakeClipboard(ClipAvailability.TEXT, "Are you coming?")).open()
        h.view.pasteChip!!.performClick()
        assertEquals(1, h.clip.contentReads)
        assertEquals("Are you coming?", h.c.input.text)
        assertEquals("Are you coming?", h.actions.submitted.last().request.text)
        assertNull(h.view.pasteChip)
    }

    @Test fun aSensitiveClipShowsTheHintAndNoChip() {
        val h = H(clip = FakeClipboard(ClipAvailability.SENSITIVE, "123456")).open()
        assertNull(h.view.pasteChip)
        assertTrue(h.texts().any { it.text.toString() == "Copied item is marked sensitive, so it is not offered here." })
        assertEquals(0, h.clip.contentReads)
    }

    @Test fun anEmptyClipboardShowsNothing() {
        val h = H().open()
        assertNull(h.view.pasteChip)
        assertFalse(h.texts().any { it.text.toString().contains("sensitive") })
    }
}
