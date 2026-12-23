package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.qalsmartkeyboard.ime.CandidateStripView
import com.qalsmartkeyboard.ime.FakeEditor
import com.qalsmartkeyboard.ime.InputConnectionAdapter
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.KeyboardBar
import com.qalsmartkeyboard.ime.KeyboardController
import com.qalsmartkeyboard.ime.KeyboardSurface
import com.qalsmartkeyboard.ime.TextSink
import com.qalsmartkeyboard.ime.ComposerUpdate
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.KeyboardEmptyState
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.ToolContext
import com.qalsmartkeyboard.ime.toolbar.ToolHost
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolPanel
import com.qalsmartkeyboard.ime.toolbar.ToolsController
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
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/**
 * ADR 0041, U2.1: the Write with AI panel (the AI tools, chip rows since U2.1). Opened by the "AI" entry in place of the keys at their height, closed by Back; its tiles are
 * exactly the AI features that work (none where AI is not offered); locked tiles say so; signed out / offline / update is
 * one line with its action; a tile runs the same controller path as the retired AI row's chips and the AI panels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measurement for the labels
class AiToolsGridTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (360 * d).toInt()
    private val button = "android.widget.Button"

    private class Sink : TextSink {
        override fun apply(update: ComposerUpdate) {}
        override fun sendEnterKey() {}
        override fun performEditorAction(actionId: Int) {}
        override fun wantsAutoCapital(capsFlags: Int) = false
    }

    private fun View.measureAndLayout(w: Int = widthPx) {
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    /** [v]'s top in its root (the views are not attached to a window, so getLocationInWindow answers 0: walk the parents). */
    private fun topIn(v: View): Int {
        var y = 0
        var cur: View? = v
        while (cur != null) {
            y += cur.top - cur.scrollY
            cur = cur.parent as? View
        }
        return y
    }

    private fun localized(lang: String): Context =
        ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { setLocale(Locale(lang)) })

    /**
     * The service's composition of the AI tools in miniature: the bar's AI client state, the tools controller, the grid in
     * place of the keys, and an [AiToolHost] that runs the real quick-action controller and the real AI panels' state.
     */
    private inner class Rig(text: String = "Hello. How are you", val profile: InputProfile = InputProfile.DEFAULT, val ui: Context = ctx) {
        val actions = FakeAiActions()
        val ed = FakeEditor(text)
        val adapter = InputConnectionAdapter { ed }.also { it.startSession(false, text.length, text.length) }
        val editor = EditorAiAccess(adapter) { adapter.finishComposition() }
        val resultPanel = AiToolbarView(ui)
        val quick = AiToolbarController(actions, editor, { it() }, {}, onChanged = { resultPanel.render(); sync() })
        val workspace = AiWorkspace(actions, editor, FakeClipboard(), AiLanguagePrefs.InMemory(), { it() }, { "am" }, { "en" })
        val bar = KeyboardBar(ui, CandidateStripView(ui), resultPanel)
        val calls = ArrayList<String>()
        val links = ArrayList<AiLink>()
        var emailFirst = false

        val aiHost = object : AiToolHost {
            override fun openTranslate() { calls += "translate" }
            override fun runQuick(action: AiQuickAction) = quick.run(action)
            override fun openAssist(action: AiAssistAction?) = workspace.openAssist(action)
            override fun openEmail() = workspace.openEmail()
            override fun openChat() = workspace.openChat()
        }
        val host = object : ToolHost {
            override fun openTranslate() = aiHost.openTranslate()
            override fun runAiTool(tool: AiTool) = tool.runOn(aiHost)
            override fun openEmoji() {}
            override fun startVoice() {}
            override fun openLanguages() {}
            override fun openTheme() {}
            override fun openSettings() {}
            override fun closeOtherPanels() { calls += "closeOthers" }
        }
        val keys = KeyboardSurface(ui).also {
            it.controller = KeyboardController(Sink()) {}.apply { startField(InputProfile.from(InputType.TYPE_CLASS_TEXT, 0, false, 0)) }
        }
        val tools = ToolsController(host, { bar.toolContext() }, { AiToolSet.tiles(quick.availability, emailFirst) }) { sync() }
        val grid = AiToolsPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { keys.preferredHeightPx() }
            it.tiles = { tools.aiTools() }
            it.availability = { quick.availability }
            it.onTool = { t -> tools.activateAi(t) }
            it.onLink = { l -> links += l }
            it.haptics = { false }
        }
        val column = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            addView(resultPanel)
            addView(bar)
            addView(keys)
            addView(grid)
        }

        init {
            resultPanel.controller = quick
            bar.fieldContext = { ToolContext(profile) }
            quick.onFieldStarted(profile, "com.example.chat")
            bar.onTool = { t -> tools.activate(t) }
            sync()
        }

        /** What the service's refreshViews does for this panel. */
        fun sync() {
            val open = tools.panel == ToolPanel.AI
            if (open && grid.visibility != View.VISIBLE) {
                quick.onToolbarOpened()
                grid.render()
            }
            grid.visibility = if (open) View.VISIBLE else View.GONE
            keys.visibility = if (tools.panel == ToolPanel.NONE && quick.panel is AiPanel.Closed) View.VISIBLE else View.GONE
            bar.strip.panelTitle = if (open) ui.getString(com.qalsmartkeyboard.ime.R.string.top_bar_write_with_ai) else null
            column.measureAndLayout()
        }

        fun openFromBar() = bar.strip.activate(CandidateStripView.Target.Shortcut(Tool.AI))
        fun tile(t: AiTool): View = grid.tileFor(t)!!
        fun labelOf(t: AiTool): TextView = tile(t) as TextView
    }

    // ---------------------------------------------------------------- opening and closing

    @Test fun theAiEntryReplacesTheKeysAtTheirHeightAndBackReturns() {
        val r = Rig()
        val keysHeight = r.keys.measuredHeight
        assertTrue(keysHeight > 0)
        r.openFromBar()
        assertEquals(ToolPanel.AI, r.tools.panel)
        assertEquals(View.GONE, r.keys.visibility)
        assertEquals(View.VISIBLE, r.grid.visibility)
        assertEquals("the grid takes the key area's height", keysHeight, r.grid.measuredHeight)
        assertEquals("Write with AI", r.bar.strip.slots().first { it.target == CandidateStripView.Target.Title }.label)
        // Opening reads the cached plan state only: no text, no request (a throttled plan refresh, as the AI row did).
        assertTrue(r.actions.submitted.isEmpty())
        assertFalse(r.ed.calls.any { it == "getTextBeforeCursor" || it == "getSelectedText" })
        assertEquals(1, r.actions.refreshCount)
        // The system Back (and the bar's back arrow, which toggles) returns to the keys.
        assertTrue(r.tools.back())
        assertEquals(View.VISIBLE, r.keys.visibility)
        assertEquals(View.GONE, r.grid.visibility)
        r.openFromBar()
        r.tools.toggleTools()
        assertEquals(ToolPanel.NONE, r.tools.panel)
    }

    @Test fun theToolsPanelsAiTileOpensTheSameGrid() {
        val r = Rig()
        r.tools.toggleTools()
        assertTrue(r.tools.tiles().any { it.tool == Tool.AI })
        r.tools.activate(Tool.AI)
        assertEquals(ToolPanel.AI, r.tools.panel)
        assertEquals(View.VISIBLE, r.grid.visibility)
    }

    // ---------------------------------------------------------------- tiles

    @Test fun theActionsAreTheWorkingAiFeaturesInThreeRowsMostUsedFirst() {
        val r = Rig()
        r.openFromBar()
        assertEquals(
            listOf(
                AiTool.GRAMMAR, AiTool.SHORTEN, AiTool.CLARIFY, AiTool.SIMPLIFY, AiTool.REWRITE, AiTool.EXPAND,
                AiTool.PROFESSIONAL, AiTool.FRIENDLY, AiTool.POLITE, AiTool.HONORIFIC, AiTool.CONCISE,
                AiTool.CONFIDENT, AiTool.APOLOGETIC, AiTool.PERSUASIVE, AiTool.ROMANTIC, AiTool.FUNNY,
                AiTool.REPLY, AiTool.SUMMARIZE, AiTool.EXPLAIN, AiTool.TRANSLATE, AiTool.FORMAT, AiTool.EMAIL,
                AiTool.CHAT,
            ),
            r.grid.shown.map { it.tool },
        )
        // Every quick action is one served transform task; every Assist action one Assist action; nothing else.
        assertEquals(AiQuickAction.entries.toSet(), AiTool.entries.mapNotNull { it.quick }.toSet())
        assertEquals(
            setOf(AiAssistAction.REPLY, AiAssistAction.EXPLAIN, AiAssistAction.SUMMARIZE, AiAssistAction.FORMAT),
            AiTool.entries.mapNotNull { it.assist }.toSet(),
        )
        // Every action is reachable: a chip, or (Ask AI) the prompt line.
        for (t in AiTool.entries) assertNotNull("$t is reachable", r.grid.tileFor(t))
        // One row per section, in order: the Improve row above the Tone row above Understand & reply.
        fun rowTop(t: AiTool): Int = topIn(r.tile(t))
        assertEquals("one row", rowTop(AiTool.GRAMMAR), rowTop(AiTool.SHORTEN))
        assertTrue("the tones below", rowTop(AiTool.PROFESSIONAL) > rowTop(AiTool.GRAMMAR))
        assertTrue("understand & reply below", rowTop(AiTool.REPLY) > rowTop(AiTool.PROFESSIONAL))
        assertTrue("the prompt line last", rowTop(AiTool.CHAT) > rowTop(AiTool.REPLY))
        assertEquals("the tone row scrolls sideways", rowTop(AiTool.PROFESSIONAL), rowTop(AiTool.FUNNY))
        assertTrue(r.tile(AiTool.GRAMMAR).height >= (40 * d).toInt())
        // Labels and TalkBack names: a Button per chip; a tone says it rewrites.
        assertEquals("Fix grammar", r.labelOf(AiTool.GRAMMAR).text.toString())
        assertEquals("Friendly", r.labelOf(AiTool.FRIENDLY).text.toString())
        assertEquals("Rewrite, tone: Friendly", r.tile(AiTool.FRIENDLY).contentDescription.toString())
        assertEquals("Write Email", r.tile(AiTool.EMAIL).contentDescription.toString())
        assertEquals(button, r.tile(AiTool.GRAMMAR).createAccessibilityNodeInfo().className)
        assertNull("no usage row when nothing is known", r.grid.noticeView)
        assertNull("no full-panel state", r.grid.state)
    }

    @Test fun anEmailBodyPutsWriteEmailFirst() {
        val r = Rig()
        r.emailFirst = true
        r.openFromBar()
        assertEquals(AiTool.EMAIL, r.grid.shown.first().tool)
        assertEquals(AiTool.entries.size, r.grid.shown.size)
        // Write Email leads its row, and that row comes first.
        assertTrue(topIn(r.tile(AiTool.EMAIL)) < topIn(r.tile(AiTool.GRAMMAR)))
    }

    @Test fun noAiToolsWhereTheFieldDoesNotAllowAi() {
        val kinds = listOf(
            InputProfile.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0, false, 0),
            InputProfile.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, 0, false, 0),
            InputProfile.from(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, false, 0), // incognito
        )
        for (p in kinds) {
            val r = Rig(profile = p)
            assertFalse(r.bar.toolContext().aiReady)
            r.openFromBar()
            r.tools.activate(Tool.AI)
            assertEquals("$p", ToolPanel.NONE, r.tools.panel)
            assertTrue(r.tools.aiTools().isEmpty())
            assertTrue(r.tools.tiles().none { it.tool == Tool.AI || it.tool == Tool.TRANSLATE })
            assertTrue(r.actions.submitted.isEmpty())
        }
    }

    @Test fun lockedTilesComeFromTheCachedPlanAndStillRun() {
        val r = Rig()
        r.actions.availability = AiAvailability(entitled = setOf(AiTaskKind.TRANSLATE, AiTaskKind.GRAMMAR, AiTaskKind.REWRITE))
        r.openFromBar()
        val locked = r.grid.shown.filter { it.locked }.map { it.tool }.toSet()
        assertEquals(
            setOf(
                AiTool.EMAIL, AiTool.REPLY, AiTool.EXPLAIN, AiTool.SUMMARIZE, AiTool.FORMAT,
                AiTool.PROFESSIONAL, AiTool.FRIENDLY, AiTool.POLITE, AiTool.CONCISE, AiTool.APOLOGETIC, AiTool.HONORIFIC,
                AiTool.ROMANTIC, AiTool.CONFIDENT, AiTool.FUNNY, AiTool.PERSUASIVE, AiTool.CHAT,
            ),
            locked,
        )
        // The gold Pro crown, before the tap; TalkBack hears "Pro".
        assertEquals("Rewrite, tone: Friendly, Pro", r.tile(AiTool.FRIENDLY).contentDescription.toString())
        assertTrue((r.tile(AiTool.FRIENDLY) as TextView).compoundDrawables[2] is ProCrownDrawable)
        assertNull((r.tile(AiTool.GRAMMAR) as TextView).compoundDrawables[2])
        // A locked quick action still opens and says why (the upgrade link); nothing is sent.
        r.tile(AiTool.FRIENDLY).performClick()
        assertEquals(ToolPanel.NONE, r.tools.panel)
        assertEquals(AiFailure.NotEntitled, (r.quick.panel as AiPanel.Failed).failure)
        assertEquals(View.VISIBLE, r.resultPanel.visibility)
        assertTrue(r.actions.submitted.isEmpty())
        // Unknown plan state never locks.
        assertTrue(AiToolSet.tiles(AiAvailability()).none { it.locked })
    }

    // ---------------------------------------------------------------- Ask AI (T8.5)

    @Test fun askAiIsThePromptLineUnderTheRows() {
        val r = Rig()
        r.openFromBar()
        assertEquals(AiTool.CHAT, r.grid.shown.last().tool)
        assertEquals(com.qalsmartkeyboard.ime.toolbar.ToolIcon.CHAT, AiTool.CHAT.icon)
        val line = r.tile(AiTool.CHAT)
        assertEquals("Ask AI. Tell AI what to do…", line.contentDescription.toString())
        assertEquals(button, line.createAccessibilityNodeInfo().className)
        assertTrue("48 dp target", line.height >= (48 * d).toInt())
        assertFalse(r.grid.shown.first { it.tool == AiTool.CHAT }.locked)
        // A tap opens Ask AI and then asks for the keys under its message.
        var prompted = 0
        r.grid.onPrompt = { prompted++ }
        line.performClick()
        assertEquals(AiScreen.CHAT, r.workspace.screen)
        assertEquals(1, prompted)
    }

    @Test fun askAiOpensTheChatAndSendsAndReadsNothing() {
        val r = Rig()
        r.openFromBar()
        r.tile(AiTool.CHAT).performClick()
        assertEquals(AiScreen.CHAT, r.workspace.screen)
        assertTrue(r.workspace.chat.isOpen)
        assertTrue(r.workspace.showsPanel)
        assertTrue(r.actions.submitted.isEmpty())
        assertNull("the host field is not read by opening", r.workspace.chat.fieldText)
    }

    @Test fun askAiIsLockedOnlyByTheChatFeatureAndStillOpensToSayWhy() {
        val r = Rig()
        r.actions.availability = AiAvailability(entitled = AiTaskKind.entries.filter { it != AiTaskKind.CHAT }.toSet())
        r.openFromBar()
        assertTrue(r.grid.shown.first { it.tool == AiTool.CHAT }.locked)
        assertEquals("Ask AI. Tell AI what to do…, Pro", r.tile(AiTool.CHAT).contentDescription.toString())
        assertEquals(listOf(AiTool.CHAT), r.grid.shown.filter { it.locked }.map { it.tool })
        r.tile(AiTool.CHAT).performClick()
        assertEquals(AiFailure.NotEntitled, r.workspace.chat.blocker)
        assertTrue(AiTool.CHAT.lockedBy(AiAvailability(entitled = emptySet())))
        assertFalse(AiTool.CHAT.lockedBy(AiAvailability(entitled = setOf(AiTaskKind.CHAT))))
        assertFalse(AiTool.CHAT.lockedBy(AiAvailability()))
    }

    private fun buttonsOf(v: View): List<TextView> =
        if (v is ViewGroup) (0 until v.childCount).flatMap { buttonsOf(v.getChildAt(it)) }
        else listOfNotNull((v as? TextView)?.takeIf { it.isClickable })

    @Test fun signedOutIsAFullPanelStateWithSignInAndNotNow() {
        val r = Rig()
        r.actions.availability = AiAvailability(block = AiBlock.SIGNED_OUT)
        var dismissed = 0
        r.grid.onDismiss = { dismissed++ }
        r.openFromBar()
        assertEquals(AiStateCopy.Kind.SIGNED_OUT, r.grid.state?.kind)
        assertEquals("Sign in to use AI", r.grid.state?.title)
        assertEquals(
            "says what happened and what still works",
            "AI runs on Zekey's servers, so it needs an account. Typing, voice and everything else work without one.", r.grid.state?.body,
        )
        assertTrue("no chips under a state", r.grid.shown.isEmpty())
        val empty = r.grid.noticeView as KeyboardEmptyState
        assertEquals(ToolIcon.PERSON, empty.icon)
        val actions = buttonsOf(empty)
        assertEquals(listOf("Sign in", "Not now"), actions.map { it.text.toString() })
        assertEquals(button, actions.first().createAccessibilityNodeInfo().className)
        assertTrue(actions.all { it.height >= (48 * d).toInt() })
        actions[0].performClick()
        assertEquals(listOf(AiLink.SIGN_IN), r.links)
        assertEquals("Sign in does not close the panel", 0, dismissed)
        actions[1].performClick()
        assertEquals("Not now closes the panel and opens nothing", 1, dismissed)
        assertEquals(listOf(AiLink.SIGN_IN), r.links)
        // An action reached another way still answers with the sign-in state, sending nothing.
        r.quick.run(AiQuickAction.GRAMMAR)
        assertEquals(AiFailure.SignInRequired, (r.quick.panel as AiPanel.Failed).failure)
        assertTrue(r.actions.submitted.isEmpty())
    }

    @Test fun autoGuestPendingSaysSoWithNoAction() {
        val r = Rig()
        r.actions.availability = AiAvailability(block = AiBlock.SIGNED_OUT)
        r.grid.autoGuestPending = { true }
        r.openFromBar()
        assertEquals(AiStateCopy.Kind.GUEST_PENDING, r.grid.state?.kind)
        assertEquals("Starting free AI session…", r.grid.state?.title)
        assertTrue("no action while pending", buttonsOf(r.grid.noticeView!!).isEmpty())
    }

    @Test fun autoGuestFallbackShowsSignInWhenPendingIsFalse() {
        val r = Rig()
        r.actions.availability = AiAvailability(block = AiBlock.SIGNED_OUT)
        r.grid.autoGuestPending = { false }
        r.openFromBar()
        assertEquals("Sign in to use AI", r.grid.state?.title)
        assertEquals(2, buttonsOf(r.grid.noticeView!!).size)
    }

    @Test fun offlineAndUpdateAreFullPanelStatesWithRetryAndUpdate() {
        val off = Rig()
        off.actions.availability = AiAvailability(block = AiBlock.OFFLINE)
        var retried = 0
        off.grid.onRetry = { retried++ }
        off.openFromBar()
        assertEquals(AiStateCopy.Kind.OFFLINE, off.grid.state?.kind)
        assertEquals("You're offline", off.grid.state?.title)
        assertEquals("AI needs the internet. Your text is still in the field — try again when you're connected.", off.grid.state?.body)
        assertEquals(ToolIcon.REFRESH, (off.grid.noticeView as KeyboardEmptyState).icon)
        val retry = buttonsOf(off.grid.noticeView!!).single()
        assertEquals("Try again", retry.text.toString())
        retry.performClick()
        assertEquals(1, retried)
        val upd = Rig()
        upd.actions.availability = AiAvailability(block = AiBlock.UPDATE_REQUIRED)
        upd.openFromBar()
        val update = buttonsOf(upd.grid.noticeView!!).single()
        assertEquals("Update", update.text.toString())
        update.performClick()
        assertEquals(listOf(AiLink.UPDATE_APP), upd.links)
    }

    @Test fun aUsedUpDailyAllowanceOpensOnTheLimitStateWithGetProAndTheAdOnlyWhenOffered() {
        val reset = 4_000_000L
        val used = AiAvailability(quota = mapOf(AiTaskKind.REWRITE to AiQuotaHint(0, 20, AiPeriod.DAILY, reset)), planRank = 0)
        val r = Rig()
        r.actions.availability = used
        r.grid.clock = { reset - 60_000 }
        AiRewardedCredits.offer = { null }
        try {
            r.openFromBar()
            assertEquals(AiStateCopy.Kind.LIMIT, r.grid.state?.kind)
            assertEquals("You've used today's 20 AI actions", r.grid.state?.title)
            assertTrue("says when it renews and that typing is unaffected", r.grid.state!!.body!!.endsWith("Typing, suggestions and the rest of the keyboard keep working."))
            assertTrue(r.grid.state!!.body!!.startsWith("Your AI actions renew "))
            val noAd = buttonsOf(r.grid.noticeView!!)
            assertEquals("no placement: Get Pro only", listOf("Get Pro"), noAd.map { it.text.toString() })
            noAd.single().performClick()
            assertEquals(listOf(AiLink.UPGRADE), r.links)
            // The app reports the rewarded-credits placement on: the ad comes first.
            AiRewardedCredits.offer = { AiRewardedCredits.Offer(5) }
            r.grid.render()
            val withAd = buttonsOf(r.grid.noticeView!!)
            assertEquals(listOf("Watch a short ad · +5 credits", "Get Pro"), withAd.map { it.text.toString() })
            withAd.first().performClick()
            assertEquals(AiLink.EARN_CREDITS, r.links.last())
            assertTrue(r.actions.submitted.isEmpty())
        } finally {
            AiRewardedCredits.offer = { null }
        }
        // Credits left, the renewal passed, or nothing known: the chips, not the state.
        val credits = Rig().apply { actions.availability = used.copy(creditBalance = 3); grid.clock = { reset - 1 } }
        credits.openFromBar()
        assertNull(credits.grid.state)
        val renewed = Rig().apply { actions.availability = used; grid.clock = { reset + 1 } }
        renewed.openFromBar()
        assertNull(renewed.grid.state)
        assertFalse(AiUsage.exhausted(AiAvailability(), 0))
    }

    @Test fun theRemainingTranslationAllowanceIsAQuietLine() {
        val r = Rig()
        r.actions.availability = AiAvailability(quota = mapOf(AiTaskKind.TRANSLATE to AiQuotaHint(3, 10, AiPeriod.MONTHLY, null)))
        r.openFromBar()
        val line = r.grid.noticeView as ViewGroup
        assertEquals("3 left this month", (line.getChildAt(0) as TextView).text.toString())
        assertTrue("no action", buttonsOf(line).isEmpty())
        // The main daily allowance wins ("18 left today"), with the credit balance after it.
        val daily = Rig()
        daily.actions.availability = AiAvailability(
            quota = mapOf(
                AiTaskKind.TRANSLATE to AiQuotaHint(3, 10, AiPeriod.MONTHLY, null),
                AiTaskKind.REWRITE to AiQuotaHint(18, 20, AiPeriod.DAILY, null),
                AiTaskKind.GRAMMAR to AiQuotaHint(4, 5, AiPeriod.DAILY, null),
            ),
            creditBalance = 120,
        )
        daily.openFromBar()
        assertEquals("18 left today · AI credits: 120", ((daily.grid.noticeView as ViewGroup).getChildAt(0) as TextView).text.toString())
    }

    @Test fun aKnownFreePlanAddsASeePlansChipToTheAllowanceLine() {
        val r = Rig()
        r.actions.availability = AiAvailability(
            quota = mapOf(AiTaskKind.TRANSLATE to AiQuotaHint(3, 10, AiPeriod.MONTHLY, null)),
            planRank = 0,
        )
        r.openFromBar()
        val line = r.grid.noticeView as ViewGroup
        assertEquals("3 left this month", (line.getChildAt(0) as TextView).text.toString())
        val action = buttonsOf(line).single()
        assertEquals(button, action.createAccessibilityNodeInfo().className)
        action.performClick()
        assertEquals(listOf(AiLink.UPGRADE), r.links)
    }

    @Test fun aPremiumPlanKeepsTheAllowanceLineQuiet() {
        val r = Rig()
        r.actions.availability = AiAvailability(
            quota = mapOf(AiTaskKind.TRANSLATE to AiQuotaHint(3, 10, AiPeriod.MONTHLY, null)),
            planRank = 2,
        )
        r.openFromBar()
        assertTrue(buttonsOf(r.grid.noticeView!!).isEmpty())
    }

    // ---------------------------------------------------------------- running a tile

    @Test fun aQuickTileRunsInPlaceOfTheKeysOnTheWholeField() {
        val r = Rig("Hello. How are you")
        r.openFromBar()
        r.tile(AiTool.GRAMMAR).performClick()
        // The grid closes and the keys leave: the working panel takes the key area while the request runs.
        assertEquals(ToolPanel.NONE, r.tools.panel)
        assertEquals(View.GONE, r.keys.visibility)
        val sent = r.actions.submitted.single().request
        assertEquals(AiTask.Grammar, sent.task)
        // The field's whole text is the input, read automatically at tap time: both sentences, not the last one.
        assertEquals("Hello. How are you", sent.text)
        assertTrue(r.quick.panel is AiPanel.Working)
        assertEquals("the working panel shows in the key area", View.VISIBLE, r.resultPanel.visibility)
        r.actions.answer(0, FakeAiActions.ok("Hello. How are you?"))
        assertEquals(AiApplied.REPLACED, r.quick.replace())
        // The field was untouched in flight: the result replaces it wholesale.
        assertEquals("Hello. How are you?", r.ed.text.toString())
        // Applied: the panel closes and the keys are back.
        assertTrue(r.quick.panel is AiPanel.Closed)
        assertEquals(View.VISIBLE, r.keys.visibility)
        // A tone tile is TONE_ADJUST with its tone.
        r.openFromBar()
        r.tile(AiTool.HONORIFIC).performClick()
        assertEquals(AiTask.Rewrite(AiTone.HONORIFIC), r.actions.submitted[1].request.task)
    }

    @Test fun explainSummariseAndFormatOpenAssistPinnedAndRunOnTheCapturedFieldText() {
        for ((tool, action) in listOf(AiTool.EXPLAIN to AiAssistAction.EXPLAIN, AiTool.SUMMARIZE to AiAssistAction.SUMMARIZE, AiTool.FORMAT to AiAssistAction.FORMAT)) {
            val r = Rig()
            r.openFromBar()
            r.tile(tool).performClick()
            assertEquals(AiScreen.ASSIST, r.workspace.screen)
            assertEquals(action, r.workspace.assist.action)
            assertTrue("the action is pinned: the grid tile was the choice, no action list again", r.workspace.assist.actionPinned)
            // The field has text ("Hello. How are you"), captured on the tile tap: the action is already running.
            assertEquals(1, r.actions.submitted.size)
            assertEquals("Hello. How are you", r.actions.submitted.single().request.text)
            assertTrue(r.workspace.assist.step is AiAssistStep.Working)
        }
        // Reply is the exception: the field holds the user's own draft, not the message being answered — nothing is
        // captured and nothing sends until the received message arrives (paste / type) and Run is tapped.
        val reply = Rig()
        reply.openFromBar()
        reply.tile(AiTool.REPLY).performClick()
        assertEquals(AiScreen.ASSIST, reply.workspace.screen)
        assertEquals(AiAssistAction.REPLY, reply.workspace.assist.action)
        assertTrue(reply.workspace.assist.actionPinned)
        assertTrue("reply never answers the user's own draft", reply.actions.submitted.isEmpty())
        assertEquals(AiAssistStep.Compose, reply.workspace.assist.step)
        val r = Rig()
        r.openFromBar()
        r.tile(AiTool.EMAIL).performClick()
        assertEquals(AiScreen.EMAIL, r.workspace.screen)
        r.openFromBar()
        r.tile(AiTool.TRANSLATE).performClick()
        assertEquals("translate", r.calls.last())
        assertTrue(r.actions.submitted.isEmpty())
    }

    // ---------------------------------------------------------------- section headers

    @Test fun theGridIsSplitIntoThreeNamedSectionsInOrder() {
        val r = Rig()
        r.openFromBar()
        r.grid.measureAndLayout()
        // The section labels appear in reading order: fix text, understand & reply, change tone.
        val texts = mutableListOf<String>()
        fun collect(v: View) {
            if (v is TextView && v.isAllCaps) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(r.grid)
        assertEquals(listOf("Fix text", "Change tone", "Understand & reply"), texts)
    }

    @Test fun theSectionHeadersDoNotChangeTheTileOrder() {
        val r = Rig()
        r.openFromBar()
        assertEquals(
            listOf(
                AiTool.GRAMMAR, AiTool.SHORTEN, AiTool.CLARIFY, AiTool.SIMPLIFY, AiTool.REWRITE, AiTool.EXPAND,
                AiTool.PROFESSIONAL, AiTool.FRIENDLY, AiTool.POLITE, AiTool.HONORIFIC, AiTool.CONCISE,
                AiTool.CONFIDENT, AiTool.APOLOGETIC, AiTool.PERSUASIVE, AiTool.ROMANTIC, AiTool.FUNNY,
                AiTool.REPLY, AiTool.SUMMARIZE, AiTool.EXPLAIN, AiTool.TRANSLATE, AiTool.FORMAT, AiTool.EMAIL,
                AiTool.CHAT,
            ),
            r.grid.shown.map { it.tool },
        )
    }

    // ---------------------------------------------------------------- colours

    @Test fun everyChipDrawsInTheThemeKeyColoursWhateverItsRow() {
        for (theme in listOf(ThemeCatalog.classic(true), ThemeCatalog.classic(false))) {
            val r = Rig()
            r.grid.theme = theme
            r.openFromBar()
            for (tool in listOf(AiTool.TRANSLATE, AiTool.REPLY, AiTool.GRAMMAR, AiTool.PROFESSIONAL)) {
                val fill = (r.tile(tool).background as android.graphics.drawable.GradientDrawable).color!!.defaultColor
                assertEquals("$tool: the theme's key fill", theme.key, fill)
                assertEquals(theme.keyText, (r.tile(tool) as TextView).currentTextColor)
            }
        }
    }

    @Test fun theRowLabelsAreHeadingsInTheHintColour() {
        for (theme in listOf(ThemeCatalog.classic(true), ThemeCatalog.classic(false))) {
            val r = Rig()
            r.grid.theme = theme
            r.openFromBar()
            r.grid.measureAndLayout()
            val headers = mutableListOf<TextView>()
            fun collect(v: View) {
                if (v is TextView && v.isAllCaps) headers += v
                if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
            }
            collect(r.grid)
            assertEquals(3, headers.size)
            for (h in headers) {
                assertEquals(theme.hintText, h.currentTextColor)
                assertTrue("${h.text} is a heading", androidx.core.view.ViewCompat.isAccessibilityHeading(h))
            }
        }
    }

    // ---------------------------------------------------------------- every language and theme

    @Test fun chipLabelsAreOneUncutLineAt360dpInEveryUiLanguage() {
        for (lang in listOf("en", "am", "ti", "om")) {
            val ui = localized(lang)
            val r = Rig(ui = ui)
            r.openFromBar()
            r.grid.measureAndLayout()
            for (e in r.grid.shown.filter { it.tool != AiTool.CHAT }) {
                val label = r.labelOf(e.tool)
                assertNotNull(label.layout)
                assertEquals("$lang ${e.tool} '${label.text}' lines", 1, label.lineCount)
                assertEquals("$lang ${e.tool} '${label.text}' is not cut", 0, label.layout.getEllipsisCount(0))
            }
            assertEquals(ui.getString(com.qalsmartkeyboard.ime.R.string.top_bar_write_with_ai), r.bar.strip.slots().first { it.target == CandidateStripView.Target.Title }.label)
        }
    }

    @Test fun everyThemeDrawsTheGrid() {
        for (t in ThemeCatalog.all) {
            val r = Rig()
            r.actions.availability = AiAvailability(block = AiBlock.SIGNED_OUT, entitled = setOf(AiTaskKind.GRAMMAR))
            r.grid.theme = t
            r.openFromBar()
            r.grid.measureAndLayout()
            r.grid.draw(Canvas(Bitmap.createBitmap(widthPx, maxOf(1, r.grid.height), Bitmap.Config.ARGB_8888)))
        }
    }
}
