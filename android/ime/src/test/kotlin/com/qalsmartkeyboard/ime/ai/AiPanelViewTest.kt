package com.qalsmartkeyboard.ime.ai

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.text.InputType
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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

/** The AI panels' views (ADR 0031) on a small phone: what each step shows, roles and labels, the clipboard rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class AiPanelViewTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    private inner class H(selection: String? = null, clip: ClipAvailability = ClipAvailability.NONE, clipText: String? = null, field: String = "") {
        val actions = FakeAiActions()
        val editor = FakeAiEditor(selection, field)
        val clipboard = FakeClipboard(clip, clipText)
        val view = AiPanelView(ctx)
        val links = ArrayList<AiLink>()
        val applied = ArrayList<AiApplied>()
        val ws = AiWorkspace(
            actions, editor, clipboard, AiLanguagePrefs.InMemory(), post = { it() },
            keyboardLanguage = { "am" }, translateDefault = { "en" }, onChanged = { view.render() },
        )

        init {
            view.workspace = ws
            view.heightProvider = { (260 * d).toInt() }
            view.onLink = { links += it }
            view.onApplied = { applied += it }
        }

        fun layout(): View {
            view.measure(View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            return view
        }

        fun texts(): List<String> = all(view).filterIsInstance<TextView>().map { it.text.toString() }
        fun click(text: String) = all(view).filterIsInstance<TextView>().first { it.text.toString() == text }.performClick()
        fun clickFooter(text: String) = view.footerRow!!.let { r -> (0 until r.childCount).map { r.getChildAt(it) as TextView }.first { it.text.toString() == text } }.performClick()
        fun footer(): List<String> = view.footerRow?.let { r -> (0 until r.childCount).map { (r.getChildAt(it) as TextView).text.toString() } }.orEmpty()
    }

    private fun all(v: View): List<View> = if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)

    @Test fun assistOpensAtTheKeyboardHeightWithTheSelectionAndNineActions() {
        val h = H(selection = "ሰላም ነው")
        h.ws.openAssist()
        assertEquals((260 * d).toInt(), h.layout().measuredHeight)
        val t = h.texts()
        assertTrue(t.contains("AI Assist"))
        assertTrue(t.contains("Selected text"))
        assertTrue(t.contains("ሰላም ነው"))
        for (a in listOf("Translate", "Explain", "Fix grammar", "Rewrite", "Make professional", "Simplify", "Reply", "Summarise", "Format")) {
            assertTrue("chip $a", t.contains(a))
        }
        assertEquals(listOf("Translate to English"), h.footer())
    }

    @Test fun aPinnedActionHidesTheActionListAndNamesThePanelAfterIt() {
        val h = H(field = "A long message that needs a summary.")
        h.ws.openAssist(AiAssistAction.SUMMARIZE)
        // The field text was captured and the action is already working: one tap from grid to result.
        assertTrue(h.ws.assist.step is AiAssistStep.Working)
        assertTrue(h.texts().contains("Summarise"))
        h.actions.answer(0, FakeAiActions.ok("the summary"))
        val t = h.texts()
        assertTrue(t.contains("the summary"))
        assertFalse("no action list when the tile already chose", t.contains("Fix grammar"))
        assertFalse(t.contains("Translate"))
        // Back to the inputs (Edit): the action list is still not offered — the grid is that choice.
        h.clickFooter("Edit")
        val c = h.texts()
        assertFalse("compose without the action list", c.contains("Fix grammar"))
        assertFalse(c.contains("Explain"))
        assertTrue("the text is kept for adjustments", c.contains("A long message that needs a summary."))
    }

    @Test fun aPinnedActionOnAnEmptyFieldOffersPasteAndTypeButNoActionList() {
        val h = H()
        h.ws.openAssist(AiAssistAction.EXPLAIN)
        val t = h.texts()
        assertTrue(t.contains("Type it"))
        assertFalse(t.contains("Fix grammar"))
        assertTrue("nothing auto-sent on an empty field", h.actions.submitted.isEmpty())
    }

    @Test fun replyShowsTheStanceAsADropdownRowAndFormatTheShapeChips() {
        val h = H(selection = "Can you come?")
        h.ws.openAssist()
        h.click("Reply")
        var t = h.texts()
        assertTrue(t.contains("Reply stance"))
        assertTrue("the active stance shows as one dropdown chip", t.contains("Agree  ▾"))
        for (i in listOf("Disagree politely", "Ask to clarify", "Accept invitation", "Decline politely", "Thank them", "Varied")) {
            assertFalse("the other stances stay out of the way until asked: $i", t.contains(i))
        }
        // Opening the dropdown lists every stance plus Varied, the active one checked.
        h.click("Agree  ▾")
        t = h.texts()
        for (i in listOf("Disagree politely", "Ask to clarify", "Accept invitation", "Decline politely", "Thank them", "Varied")) {
            assertTrue("the open picker offers $i", t.contains(i))
        }
        // Picking one collapses the list back into the dropdown chip.
        h.click("Decline politely")
        t = h.texts()
        assertTrue(t.contains("Decline politely  ▾"))
        assertFalse(t.contains("Agree  ▾"))
        assertFalse("the picker closed on the choice", t.contains("Ask to clarify"))
        h.click("Format")
        t = h.texts()
        assertTrue(t.contains("Shape into"))
        for (f in listOf("Bullet points", "Numbered list", "Paragraphs", "Report", "Meeting notes")) {
            assertTrue("format $f", t.contains(f))
        }
        assertEquals(listOf("Format text"), h.footer())
    }

    @Test fun thePasteChipShowsOnlyForTextAndASensitiveClipSaysSo() {
        val none = H()
        none.ws.openAssist()
        assertFalse(none.texts().contains("Paste from clipboard"))
        assertTrue(none.texts().contains("Type it"))

        val text = H(clip = ClipAvailability.TEXT, clipText = "copied words")
        text.ws.openAssist()
        assertTrue(text.texts().contains("Paste from clipboard"))
        assertEquals(0, text.clipboard.contentReads)
        text.click("Paste from clipboard")
        assertTrue(text.texts().contains("copied words"))
        assertTrue(text.texts().contains("From clipboard"))

        val sensitive = H(clip = ClipAvailability.SENSITIVE, clipText = "secret")
        sensitive.ws.openAssist()
        assertFalse(sensitive.texts().contains("Paste from clipboard"))
        assertTrue(sensitive.texts().any { it.startsWith("Copied item is marked sensitive") })
    }

    @Test fun grammarExplainsWhyItsOutputLanguageIsFixed() {
        val h = H(selection = "x")
        h.ws.openAssist()
        h.click("Fix grammar")
        assertTrue(h.texts().contains("Grammar keeps the language of the text."))
        assertEquals(listOf("Fix grammar"), h.footer())
    }

    @Test fun workingShowsCancelAndResultShowsReplaceInsertCopyRegenerate() {
        val h = H(selection = "teh cat")
        h.ws.openAssist()
        h.click("Rewrite")
        h.clickFooter("Rewrite") // the Run button
        assertTrue(h.ws.assist.step is AiAssistStep.Working)
        assertEquals(listOf("Cancel"), h.footer())
        h.actions.answer(0, FakeAiActions.ok("the cat"))
        assertEquals(listOf("Replace text", "Insert at cursor", "Copy", "Regenerate", "Edit"), h.footer())
        assertTrue(h.texts().contains("the cat"))
        h.clickFooter("Replace text")
        assertEquals(listOf(AiApplied.REPLACED), h.applied)
    }

    @Test fun aLockedActionIsMarkedAndOffersThePlans() {
        val h = H(selection = "x")
        h.actions.availability = AiAvailability(entitled = setOf(AiTaskKind.TRANSLATE))
        h.ws.openAssist()
        val reply = all(h.view).filterIsInstance<TextView>().first { it.text.toString() == "Reply" }
        assertEquals("Reply, Premium", reply.contentDescription.toString())
        reply.performClick()
        assertEquals(listOf("Premium: unlock Reply"), h.footer())
        h.clickFooter("Premium: unlock Reply")
        assertTrue(h.actions.submitted.isEmpty())
        assertEquals(listOf("See plans", "Edit"), h.footer())
        h.clickFooter("See plans")
        assertEquals(listOf(AiLink.UPGRADE), h.links)
    }

    @Test fun buttonsAndChipsHaveTheButtonRoleAndTouchTargets() {
        val h = H(selection = "x")
        h.ws.openAssist()
        h.layout()
        val run = all(h.view).filterIsInstance<TextView>().first { it.text.toString() == "Translate to English" }
        assertEquals(Button::class.java.name, run.createAccessibilityNodeInfo().className)
        assertTrue(run.minHeight >= (48 * d).toInt())
        val chip = all(h.view).filterIsInstance<TextView>().first { it.text.toString() == "Explain" }
        assertTrue(chip.minHeight >= (40 * d).toInt())
        assertTrue(chip.createAccessibilityNodeInfo().isCheckable)
    }

    @Test fun theActionChipsWrapInsideThePanelWidthAt360Dp() {
        val h = H(selection = "x")
        h.ws.openAssist()
        h.layout()
        // The nine action chips sit in one WrapRow: at 360 dp they take more than one line and none is
        // cut off or hidden behind horizontal scrolling.
        val row = all(h.view).filterIsInstance<WrapRow>().first { row ->
            (0 until row.childCount).any { (row.getChildAt(it) as? TextView)?.text?.toString() == "Format" }
        }
        val tops = (0 until row.childCount).map { row.getChildAt(it).top }.toSet()
        assertTrue("the chips wrap onto further lines: $tops", tops.size > 1)
        assertEquals("every chip fully visible", row.childCount, row.fullyVisible().size)
        assertEquals("all nine actions in the row", 9, row.childCount)
    }

    @Test fun emailComposeThenPreviewWithSubjectPlaceholdersAndInsert() {
        val h = H()
        h.ws.openEmail()
        val t = h.texts()
        // The collapsed compose: the modes and lengths inline, the document kind, tone and language one chip each.
        for (s in listOf("New", "Reply", "Improve", "What do you want to say?", "Short", "E-mail  ▾", "Professional  ▾", "English  ▾")) assertTrue(s, t.contains(s))
        assertFalse("the document kinds stay collapsed", t.contains("Cover letter"))
        assertFalse("the tones stay collapsed", t.contains("Persuasive"))
        assertFalse("the languages stay collapsed", t.contains("Amharic"))
        assertEquals(listOf("Generate email"), h.footer())
        h.clickFooter("Generate email")
        assertTrue(h.texts().contains("Say what the e-mail should say."))
        h.ws.email.instructions.set("ask for Friday off")
        h.clickFooter("Generate email")
        assertTrue(h.texts().contains("Writing your e-mail…"))
        assertTrue(h.texts().contains("This can take up to 30 seconds."))
        h.actions.answer(0, AiOutcome.Success(AiResult("Dear [name],\nI would like Friday off.", subject = "Day off on [date]")))
        val body = all(h.view).filterIsInstance<TextView>().first { it.text.toString().startsWith("Dear [name]") }
        val spans = (body.text as Spanned).getSpans(0, body.text.length, BackgroundColorSpan::class.java)
        assertEquals("the placeholder is highlighted", 1, spans.size)
        assertTrue(h.texts().contains("Fill in before sending: [date], [name]"))
        assertTrue(h.texts().contains("Copy subject"))
        assertEquals(listOf("Insert at cursor", "Copy", "Regenerate", "Edit text", "Edit"), h.footer())
        h.click("Copy subject")
        assertEquals(listOf("Day off on [date]"), h.clipboard.copies)
        h.clickFooter("Insert at cursor")
        assertEquals(listOf("Dear [name],\nI would like Friday off."), h.editor.inserted)
        assertEquals(listOf(AiApplied.INSERTED), h.applied)
    }

    @Test fun emailOptionPickersOpenTheirChoicesAndCloseOnAChoice() {
        val h = H()
        h.ws.openEmail()
        h.layout()
        // The three length chips are the one inline row; everything else is collapsed behind its picker chip.
        val rows = all(h.view).filterIsInstance<WrapRow>()
        val lengthRow = rows.first { row -> (0 until row.childCount).any { (row.getChildAt(it) as? TextView)?.text?.toString() == "Medium" } }
        assertEquals(3, lengthRow.childCount)
        assertEquals(lengthRow.childCount, lengthRow.fullyVisible().size)
        // Opening the language picker shows the five languages in one wrap row, every one fully visible.
        h.click("English  ▾")
        h.layout()
        val languageRow = all(h.view).filterIsInstance<WrapRow>().first { row ->
            (0 until row.childCount).count { (row.getChildAt(it) as? TextView)?.text?.toString()?.isNotEmpty() == true } == 5
        }
        assertEquals(languageRow.childCount, languageRow.fullyVisible().size)
        // Picking one chooses it, closes the picker and the picker chip names it.
        val amharic = (0 until languageRow.childCount).map { languageRow.getChildAt(it) as TextView }.first { it.text.toString() != "English" }
        val picked = amharic.text.toString()
        amharic.performClick()
        assertEquals(null, h.ws.email.picker)
        assertTrue(h.texts().contains("$picked  ▾"))
        // The tone picker lists every tone with the chosen one's explanation.
        h.click("Professional  ▾")
        val t = h.texts()
        assertTrue(t.contains("Persuasive"))
        assertTrue(t.contains("Clear and businesslike: work, clients, applications."))
        h.click("Persuasive")
        assertTrue(h.texts().contains("Persuasive  ▾"))
    }

    @Test fun openFullEditorHandsTheInputsOverInMemory() {
        val h = H()
        h.ws.openEmail()
        h.ws.email.instructions.set("hand me over")
        val open = all(h.view).first { it.contentDescription?.toString() == "Open full editor" }
        open.performClick()
        assertEquals(listOf(AiLink.EMAIL_WRITER), h.links)
        assertEquals("hand me over", AiEmailHandoff.take()?.instructions)
    }

    @Test fun everyFailureHasAMessageAndLinkedOnesALabel() {
        val failures = listOf(
            AiFailure.Offline, AiFailure.Timeout, AiFailure.Busy(), AiFailure.QuotaExceeded(null, true), AiFailure.RateLimited(5),
            AiFailure.NotEntitled, AiFailure.OnDeviceOnly, AiFailure.ConsentRequired(null), AiFailure.GuardrailFailed,
            AiFailure.ContentRejected, AiFailure.LanguageUnsupported, AiFailure.SignInRequired, AiFailure.AccountBlocked,
            AiFailure.UpdateRequired, AiFailure.ServiceUnavailable, AiFailure.InputTooLong("originalEmail"), AiFailure.Invalid("outputLanguage"),
            AiFailure.Invalid(null), AiFailure.Other, AiFailure.NothingToProcess, AiFailure.TooLong,
        )
        val messages = failures.map { AiMessages.failure(ctx, it) }
        assertTrue(messages.all { it.isNotBlank() })
        assertEquals(failures.size - 0, messages.size)
        assertEquals("The e-mail you received is too long for this action. Shorten it and try again.", AiMessages.failure(ctx, AiFailure.InputTooLong("originalEmail")))
        assertTrue(AiMessages.failure(ctx, AiFailure.Invalid("outputLanguage")).contains("Same as text"))
        for (f in failures) f.link?.let { assertTrue(AiMessages.link(ctx, it).isNotBlank()) }
        assertEquals("See plans", AiMessages.link(ctx, AiFailure.NotEntitled.link!!))
    }

    @Test fun quotaLinksFollowWhatTheServerOffered() {
        val both = AiFailure.QuotaExceeded(null, canUpgrade = true, canBuyCredits = true)
        assertEquals(AiLink.UPGRADE, both.link)
        assertEquals(AiLink.BUY_CREDITS, both.extraLink)
        val creditsOnly = AiFailure.QuotaExceeded(null, canUpgrade = false, canBuyCredits = true)
        assertEquals(AiLink.BUY_CREDITS, creditsOnly.link)
        assertNull(creditsOnly.extraLink)
        val plansOnly = AiFailure.QuotaExceeded(null, canUpgrade = true)
        assertEquals(AiLink.UPGRADE, plansOnly.link)
        assertNull(plansOnly.extraLink)
        // Nothing offered (a guest, or nothing on sale yet): the plans screen is still the way on.
        assertEquals(AiLink.UPGRADE, AiFailure.QuotaExceeded(null, canUpgrade = false).link)
        assertNull(AiFailure.QuotaExceeded(null, canUpgrade = false).extraLink)
        assertEquals("Buy credits", AiMessages.link(ctx, AiLink.BUY_CREDITS))
        assertTrue(AiMessages.failure(ctx, both).contains("Upgrade or buy credits"))
        assertTrue(AiMessages.failure(ctx, creditsOnly).contains("Buy credits for more"))
    }

    @Test fun theToolsGridShowsTheCreditBalanceBesideTheAllowance() {
        val quota = mapOf(AiTaskKind.TRANSLATE to AiQuotaHint(12, 20, AiPeriod.DAILY, null))
        assertEquals("Translate: 12 of 20 left today · AI credits: 120", AiMessages.gridNotice(ctx, AiAvailability(quota = quota, creditBalance = 120)))
        assertEquals("Translate: 12 of 20 left today", AiMessages.gridNotice(ctx, AiAvailability(quota = quota, creditBalance = 0)))
        assertEquals("AI credits: 5", AiMessages.gridNotice(ctx, AiAvailability(creditBalance = 5)))
        assertNull(AiMessages.gridNotice(ctx, AiAvailability()))
    }

    @Test fun theToolsGridHidesAZeroLimitAllowanceSinceCreditsAreTheQuota() {
        // credit-only guests: the plan grants nothing (limit 0), so "0 of 0 left" is noise — credits carry the notice
        val quota = mapOf(AiTaskKind.TRANSLATE to AiQuotaHint(0, 0, AiPeriod.DAILY, null))
        assertEquals("AI credits: 5", AiMessages.gridNotice(ctx, AiAvailability(quota = quota, creditBalance = 5)))
        assertNull(AiMessages.gridNotice(ctx, AiAvailability(quota = quota, creditBalance = 0)))
        // an exhausted real allowance (limit above 0) still says so: "0 of 10 left" is meaningful
        val spent = mapOf(AiTaskKind.TRANSLATE to AiQuotaHint(0, 10, AiPeriod.DAILY, null))
        assertEquals("Translate: 0 of 10 left today", AiMessages.gridNotice(ctx, AiAvailability(quota = spent)))
    }

    @Test fun theSystemClipboardHonoursTheSensitiveFlagAndReadsOnlyOnRequest() {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = SystemAiClipboard(ctx)
        cm.setPrimaryClip(ClipData.newPlainText("", "hello"))
        assertEquals(ClipAvailability.TEXT, clip.availability())
        assertEquals("hello", clip.readText())
        val secret = ClipData.newPlainText("", "123456")
        secret.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        cm.setPrimaryClip(secret)
        assertEquals(ClipAvailability.SENSITIVE, clip.availability())
        assertNull(clip.readText())
        assertTrue(clip.copy("result"))
        assertEquals(ClipAvailability.TEXT, clip.availability())
        assertNotNull(cm.primaryClip)
    }

    @Test fun emailBodyFieldsAreRecognisedConservatively() {
        val body = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        assertTrue(AiEmailHints.looksLikeEmailBody("com.google.android.gm", body, null))
        assertFalse(AiEmailHints.looksLikeEmailBody("com.google.android.gm", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT, null))
        assertFalse(AiEmailHints.looksLikeEmailBody("com.google.android.gm", InputType.TYPE_CLASS_TEXT, null))
        assertFalse(AiEmailHints.looksLikeEmailBody("com.whatsapp", body, "Message"))
        assertTrue(AiEmailHints.looksLikeEmailBody("com.example.crm", body, "Compose email"))
    }
}
