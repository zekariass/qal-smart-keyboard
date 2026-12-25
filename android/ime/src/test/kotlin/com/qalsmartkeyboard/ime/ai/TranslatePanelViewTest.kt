package com.qalsmartkeyboard.ime.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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

/**
 * Translate mode above the keys (U2.2, Figma `19:541`): the language row, the card's states (idle, working, result,
 * out of date, copied message, errors, blocked), the controls' roles and names, the wide layout, every theme.
 */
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
        val copies = ArrayList<String>()
        var closed = 0
        val c = TranslateController(
            actions = actions,
            editor = EditorAiAccess(adapter) { adapter.finishComposition() },
            post = { it() },
            copyToClipboard = { copies += it },
            keyboardLanguage = { keyboard },
            clipboard = clip,
            onChanged = {
                view.render()
                list.render()
            },
        )

        init {
            view.controller = c
            list.controller = c
            view.onLink = { links += it }
            view.onClose = { closed++; c.close() }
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

        fun layout(width: Int = widthPx): Int {
            view.forceLayout()
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            val bmp = Bitmap.createBitmap(width, maxOf(1, view.measuredHeight), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            return view.measuredHeight
        }

        fun texts(v: View = view): List<TextView> = when (v) {
            is TextView -> if (v.visibility == View.VISIBLE) listOf(v) else emptyList()
            is ViewGroup -> if (v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
            else -> emptyList()
        }

        /** The card's visible texts. */
        fun card() = texts(view.cardView).map { it.text.toString() }
        fun button(label: String): TextView = texts(view.cardView).first { it.text.toString() == label }

        fun typeInField(text: String) {
            ed.commitText(text)
            ed.deliver(adapter)
            c.onFieldChanged()
        }
    }

    private val button = Button::class.java.name

    private fun roleOf(v: View) = v.createAccessibilityNodeInfo().className

    @Test fun theRowShowsCloseBothSidesAndSwapAsNamedButtons() {
        val h = H(keyboard = "am").open()
        assertEquals("Close translation", h.view.closeButtonView.contentDescription.toString())
        assertEquals("Translate from Detect · Amharic. Change", h.view.sourceChipView.contentDescription.toString())
        assertEquals("Translate into English. Change", h.view.destinationChipView.contentDescription.toString())
        assertEquals("Swap languages", h.view.swapButtonView.contentDescription.toString())
        for (v in listOf(h.view.closeButtonView, h.view.sourceChipView, h.view.destinationChipView, h.view.swapButtonView, h.view.translateButtonView!!)) {
            assertEquals(button, roleOf(v))
            assertTrue(v.isClickable)
            assertTrue("48 dp targets", v.height >= (44 * d).toInt())
        }
        // The frame: "DETECT" over the language in its own script, and the destination's own name.
        assertEquals("DETECT", h.view.sourceCaptionView.text.toString())
        assertEquals("አማርኛ", h.view.sourceNameView.text.toString())
        assertEquals("English", h.view.destinationNameView.text.toString())
        assertTrue(h.actions.submitted.isEmpty())
    }

    @Test fun theIdleCardHintsAndTranslatesOnlyOnTheTap() {
        val h = H("ሰላም ነህ").open()
        assertTrue(h.card().contains("Type your message, then tap Translate."))
        val t = h.view.translateButtonView!!
        assertEquals("Translate", t.text.toString())
        assertEquals("Translate to Amharic", t.contentDescription.toString())
        assertTrue(t.isEnabled)
        assertTrue(h.actions.submitted.isEmpty())
        t.performClick()
        assertEquals("ሰላም ነህ", h.actions.submitted.single().request.text)
        h.layout()
        assertTrue(h.card().contains("Translating to Amharic…"))
        assertTrue(h.card().contains("Cancel"))
    }

    @Test fun theResultShowsTheDestinationTheTranslationAndReplace() {
        val h = H("ሰላም ነህ? ነገ እንገናኝ", keyboard = "am").open()
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, AiOutcome.Success(AiResult("Hi, how are you? See you tomorrow", language = "en", sourceLanguage = "am")))
        h.layout()
        assertEquals("ENGLISH", h.view.cardLabelView!!.text.toString())
        assertEquals("Hi, how are you? See you tomorrow", h.view.resultView!!.text.toString())
        assertFalse(h.view.resultRtl)
        // After a result the source chip says what the server detected.
        assertEquals("DETECTED", h.view.sourceCaptionView.text.toString())
        val replace = h.view.replaceButtonView!!
        assertEquals("Replace", replace.text.toString())
        assertEquals(button, roleOf(replace))
        replace.performClick()
        assertEquals(listOf(AiApplied.REPLACED), h.applied)
        assertEquals("Hi, how are you? See you tomorrow", h.ed.text.toString())
        h.layout()
        assertNotNull("the card is idle again, translate mode stays", h.view.translateButtonView)
        assertTrue(h.c.isOpen)
    }

    @Test fun anEditAfterTheTapShowsOutOfDateWithTranslateAgainAndNoReplace() {
        val h = H("Hello").open()
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, FakeAiActions.ok("ሰላም"))
        h.typeInField(" there")
        h.layout()
        assertEquals("AMHARIC · OUT OF DATE", h.view.cardLabelView!!.text.toString())
        assertNull("no Replace over newer text", h.view.replaceButtonView)
        val again = h.view.translateButtonView!!
        assertEquals("Translate again", again.text.toString())
        again.performClick()
        assertEquals("Hello there", h.actions.submitted.last().request.text)
        assertEquals("Hello there", h.ed.text.toString())
    }

    @Test fun aReplaceRefusedBecauseTheFieldChangedShowsOutOfDate() {
        val h = H("Hello").open()
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, FakeAiActions.ok("ሰላም"))
        h.layout()
        h.ed.text.replace(0, 5, "Help!") // no report reached the keyboard
        h.view.replaceButtonView!!.performClick()
        assertEquals(listOf(AiApplied.ORIGINAL_CHANGED), h.applied)
        assertEquals("Help!", h.ed.text.toString())
        h.layout()
        assertTrue(h.view.cardLabelView!!.text.toString().endsWith("OUT OF DATE"))
    }

    @Test fun alternativesAreCheckableChipsAndNotesShow() {
        val h = H("Send it").open()
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, AiOutcome.Success(AiResult("main", listOf(AiAlternative("to a woman", "alt-f")), notes = listOf("A note"))))
        h.layout()
        val chip = h.button("to a woman")
        assertTrue(chip.createAccessibilityNodeInfo().isCheckable)
        chip.performClick()
        h.layout()
        assertEquals("alt-f", h.view.resultView!!.text.toString())
        assertTrue(h.card().contains("A note"))
    }

    @Test fun aLongMessageSaysOnlyItsStartWasTranslated() {
        val h = H("word ".repeat(1200).trim()).open()
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, FakeAiActions.ok("ቃል"))
        h.layout()
        assertTrue(h.card().contains("Only the first 5,000 characters were translated."))
    }

    @Test fun arabicResultsAreRightToLeft() {
        val h = H("Hello").open()
        h.c.chooseDestination(AiLanguages.plain("ar"))
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, AiOutcome.Success(AiResult("مرحبا", language = "ar")))
        h.layout()
        // The view is not attached here, so its resolved text direction stays the default: the flag set with it is checked.
        assertTrue(h.view.resultRtl)
        assertEquals("ARABIC", h.view.cardLabelView!!.text.toString())
    }

    @Test fun anEmptyFieldSaysTypeAMessageFirst() {
        val h = H("").open()
        h.view.translateButtonView!!.performClick()
        h.layout()
        assertTrue(h.card().contains("Type a message first, then tap Translate."))
        assertTrue(h.actions.submitted.isEmpty())
        assertNotNull(h.view.translateButtonView)
    }

    @Test fun errorsShowTheMessageTheLinkAndRetryWhereItHelps() {
        val h = H("Hello").open()
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, FakeAiActions.fail(AiFailure.Timeout))
        h.layout()
        assertTrue(h.card().contains("That took too long. Try again."))
        h.button("Retry").performClick()
        assertEquals(h.actions.submitted[0].request.requestId, h.actions.submitted[1].request.requestId)
        h.actions.answer(1, FakeAiActions.fail(AiFailure.QuotaExceeded(null, true)))
        h.layout()
        assertFalse("no Retry for a used-up allowance", h.card().contains("Retry"))
        h.button("See plans").performClick()
        assertEquals(listOf(AiLink.UPGRADE), h.links)
    }

    @Test fun signedOutIsOneLineWithItsLinkBeforeAnythingIsSent() {
        val a = FakeAiActions().apply { availability = AiAvailability(block = AiBlock.SIGNED_OUT) }
        val h = H("Hello", actions = a).open()
        assertEquals(listOf("Try AI free — no account needed", "Try now"), h.card())
        assertNull("no Translate while signed out", h.view.translateButtonView)
        h.button("Try now").performClick()
        assertEquals(listOf(AiLink.SIGN_IN), h.links)
        assertTrue(a.submitted.isEmpty())
        assertEquals(0, h.ed.calls.count { it.startsWith("get") })
    }

    @Test fun theCardButtonKeepsItsSidePaddingSoTheLabelDoesNotTouchThePillEnds() {
        val a = FakeAiActions().apply { availability = AiAvailability(block = AiBlock.SIGNED_OUT) }
        val b = H("Hello", actions = a).open().button("Try now")
        val d = b.resources.displayMetrics.density
        // A plain InsetDrawable background used to replace this padding with its (zero) side insets.
        assertEquals((16 * d).toInt(), b.paddingLeft)
        assertEquals((16 * d).toInt(), b.paddingRight)
    }

    @Test fun offlineSaysSoAndStillOffersTranslate() {
        val a = FakeAiActions().apply { availability = AiAvailability(block = AiBlock.OFFLINE) }
        val h = H("Hello", actions = a).open()
        assertTrue(h.card().contains("Offline"))
        assertTrue(h.view.translateButtonView!!.isEnabled)
    }

    @Test fun closeUsesItsCallbackAndClearDropsTheResultViews() {
        val h = H("Hello").open()
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, FakeAiActions.ok("ሰላም"))
        h.layout()
        assertNotNull(h.view.resultView)
        h.view.closeButtonView.performClick()
        assertEquals(1, h.closed)
        assertFalse(h.c.isOpen)
        h.view.render()
        assertNull(h.view.resultView)
        assertEquals(0, h.view.cardView.childCount)
    }

    @Test fun theCopiedMessageChipTranslatesTheClipAndOffersCopy() {
        val h = H(clip = FakeClipboard(ClipAvailability.TEXT, "Are you coming?")).open()
        val chip = h.view.pasteChip!!
        assertEquals("Paste the copied message and translate it", chip.contentDescription.toString())
        assertTrue("touch target is at least 48dp", chip.minimumHeight >= (48 * d).toInt())
        assertEquals(button, roleOf(chip))
        assertEquals("the content is not read until the tap", 0, h.clip.contentReads)
        assertNotNull("Translate stays next to it", h.view.translateButtonView)
        chip.performClick()
        assertEquals(1, h.clip.contentReads)
        assertEquals("Are you coming?", h.actions.submitted.last().request.text)
        h.actions.answer(0, FakeAiActions.ok("ትመጽእዶ?"))
        h.layout()
        assertEquals("AMHARIC · COPIED MESSAGE", h.view.cardLabelView!!.text.toString())
        assertNull("a copied message is not replaced", h.view.replaceButtonView)
        h.view.copyButtonView!!.performClick()
        assertEquals(listOf("ትመጽእዶ?"), h.copies)
        h.layout()
        assertEquals("Copied", h.view.copyButtonView!!.text.toString())
    }

    @Test fun aSensitiveClipShowsTheHintAndNoChip() {
        val h = H(clip = FakeClipboard(ClipAvailability.SENSITIVE, "123456")).open()
        assertNull(h.view.pasteChip)
        assertTrue(h.card().contains("Copied item is marked sensitive, so it is not offered here."))
        assertEquals(0, h.clip.contentReads)
    }

    @Test fun theRowAndTheCardShareOneLineOnAWideWindow() {
        val h = H("Hello").open()
        val narrow = h.layout()
        assertFalse(h.view.isWide)
        val wide = h.layout((720 * d).toInt())
        assertTrue(h.view.isWide)
        assertTrue("one row shorter: $wide < $narrow", wide < narrow)
        val t = h.view.translateButtonView!!
        assertEquals(View.VISIBLE, t.visibility)
        assertTrue(t.width > 0)
    }

    @Test fun theViewStaysCompactAboveTheKeys() {
        val h = H("Hello").open()
        val idle = h.layout()
        assertTrue("idle row + card: $idle px", idle <= (140 * d).toInt())
        h.view.translateButtonView!!.performClick()
        h.actions.answer(0, FakeAiActions.ok("ሰላም ".repeat(200)))
        val long = h.layout()
        assertTrue("a long result scrolls in the card: $long px", long <= (200 * d).toInt())
    }

    @Test fun theSourceListHasDetectAndTheLanguagesByNameWithTheCurrentChecked() {
        val h = H(keyboard = "am").open()
        h.view.sourceChipView.performClick()
        assertEquals(TranslatePicker.SOURCE, h.c.picker)
        assertEquals(
            listOf("Detect language" to true, "Afaan Oromoo" to false, "Amharic" to false, "Arabic" to false, "English" to false, "Tigrinya" to false),
            h.list.rows,
        )
        assertEquals("ትግርኛ", h.list.nameView("Tigrinya")!!.text.toString())
        h.list.rowView("Tigrinya")!!.performClick()
        assertEquals(TranslatePicker.NONE, h.c.picker)
        assertEquals("ti", h.c.direction.manualSource)
    }

    @Test fun everyThemeDrawsEveryState() {
        for (theme in ThemeCatalog.all) {
            val h = H("abc").open()
            h.view.theme = theme
            h.list.theme = theme
            h.layout()
            h.view.translateButtonView!!.performClick()
            h.layout()
            h.actions.answer(0, FakeAiActions.ok("ሰላም"))
            h.layout()
            assertNotNull(theme.id, h.view.replaceButtonView)
            h.typeInField("d")
            h.layout()
            assertNotNull(theme.id, h.view.translateButtonView)
        }
    }
}
