package com.qalsmartkeyboard.ime

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Rect
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import com.qalsmartkeyboard.ime.CandidateStripView.Target
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiShimmerView
import com.qalsmartkeyboard.ime.ai.AiToolSet
import com.qalsmartkeyboard.ime.ai.AiToolbarController
import com.qalsmartkeyboard.ime.ai.AiToolbarView
import com.qalsmartkeyboard.ime.ai.AiToolsPanelView
import com.qalsmartkeyboard.ime.ai.EditorAiAccess
import com.qalsmartkeyboard.ime.ai.FakeAiActions
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.Motion
import com.qalsmartkeyboard.ime.toolbar.Tool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * U5.7, Figma `36:948` (Accessibility & TalkBack): what the keyboard says to TalkBack for every element of the board, how
 * explore by touch behaves, the touch targets, and "Remove animations". The tests read the real accessibility node tree of
 * the bar ([CandidateStripView]) and of the keys ([KeyboardSurface]) through their node providers, as a service does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class AccessibilityPassTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density
    private val widthPx = (411 * d).toInt()
    private val button = "android.widget.Button"

    @Before fun load() = KeyboardLabels.load(ctx)

    @After fun reset() {
        KeyboardLabels.reset()
        animationScale(1f)
    }

    // ------------------------------------------------------------------ the keys

    /** The system's animator duration scale ("Remove animations" = 0), set the way the framework does at start-up. */
    private fun animationScale(scale: Float) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    private val hints: Map<String, PhoneticHints> by lazy { CoreComposer.deriveHints(CoreTestEnv.freshEngine()) }

    private inner class Keys(
        lang: String = "am",
        kind: LayoutKind = LayoutKind.PHONETIC,
        type: Int = InputType.TYPE_CLASS_TEXT,
        imeOptions: Int = 0,
        width: Int = widthPx,
        setMode: Boolean = true,
    ) {
        val s = CoreTestEnv.Session(type = type, imeOptions = imeOptions).also {
            it.c.composer = CoreComposer(CoreTestEnv.engine, hints)
            if (setMode) it.mode(TypingMode(lang, kind))
        }
        val surface = KeyboardSurface(ctx).also { it.controller = s.c }
        val root = FrameLayout(ctx)

        init {
            root.addView(surface, ViewGroup.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
            surface.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            surface.layout(0, 0, surface.measuredWidth, surface.measuredHeight)
        }

        val provider: AccessibilityNodeProvider get() = surface.accessibilityNodeProvider!!

        /** The virtual node ids and their nodes, as TalkBack walks them. */
        fun nodes(): List<Pair<Int, AccessibilityNodeInfo>> =
            (0 until 120).mapNotNull { id -> provider.createAccessibilityNodeInfo(id)?.let { id to it } }.filter { !it.second.contentDescription.isNullOrEmpty() }

        fun node(spoken: String) = nodes().first { it.second.contentDescription.toString() == spoken }
        fun nodeOf(kind: KeyKind) = nodes().first { (_, n) -> n.contentDescription.toString() == surface.spokenFor(s.key(kind)) }
        fun click(id: Int) = provider.performAction(id, AccessibilityNodeInfo.ACTION_CLICK, null)
    }

    private fun AccessibilityNodeInfo.actionLabel(id: Int) = actionList.firstOrNull { it.id == id }?.label?.toString()

    @Test fun aPhoneticLetterSaysTheFidelItBuilds() {
        // Figma: "q, starts ቀ" (what the engine's phonetic profile says a press of q builds; nothing is hard-coded).
        val k = Keys("am", LayoutKind.PHONETIC)
        val h = hints.getValue("am")
        assertTrue("q builds an Ethiopic character", h.lower('q').isNotEmpty())
        val (_, q) = k.node("q, starts ${h.lower('q')}")
        assertEquals(button, q.className)
        assertTrue(q.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK })
        // Shift: the capital letter and the character the shifted key builds.
        k.s.tap(k.s.key(KeyKind.SHIFT))
        k.surface.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        k.surface.layout(0, 0, k.surface.measuredWidth, k.surface.measuredHeight)
        val capital = h.upper('q').ifEmpty { null }
        if (capital != null) k.node("Q, starts $capital") else assertTrue(k.nodes().any { it.second.contentDescription.toString() == "Q" })
        // The other languages and layouts say the plain letter.
        val en = Keys("en", LayoutKind.ENGLISH)
        assertTrue(en.nodes().any { it.second.contentDescription.toString() == "q" })
        val tiFidel = Keys("am", LayoutKind.ABC)
        assertTrue(tiFidel.nodes().none { it.second.contentDescription.toString().contains("starts") })
    }

    @Test fun everyLetterOfThePhoneticKeyboardThatBuildsAFidelSaysSo() {
        val k = Keys("am", LayoutKind.PHONETIC)
        val h = hints.getValue("am")
        val said = k.nodes().map { it.second.contentDescription.toString() }
        for (c in PhoneticHints.LETTERS) {
            if (h.lower(c).isNotEmpty()) assertTrue("$c", "$c, starts ${h.lower(c)}" in said)
        }
    }

    @Test fun spaceNamesTheLanguageAndTheGlobeSaysWhatItSwitchesAndHowToOpenTheList() {
        // Figma: "Space, Amharic"; "Switch language, Amharic, phonetic" (the mode is the app's own phrase for it).
        val k = Keys("am", LayoutKind.PHONETIC)
        assertNotNull(k.node("Space, Amharic"))
        val (globeId, globe) = k.node("Switch language, Amharic, phonetic Latin keys")
        assertEquals(button, globe.className)
        // Long-press: the language & input-mode list, offered as a named action.
        assertEquals("Language and typing", globe.actionLabel(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        var sheets = 0
        k.s.c.onLanguageSheet = { sheets++ }
        assertTrue(k.provider.performAction(globeId, AccessibilityNodeInfo.ACTION_LONG_CLICK, null))
        assertEquals(1, sheets)
        // Another language and mode: both parts follow.
        val en = Keys("en", LayoutKind.ENGLISH)
        assertNotNull(en.node("Space, English"))
        assertNotNull(en.node("Switch language, English, QWERTY"))
    }

    @Test fun backspaceIsDeleteAndSaysWhatItRemoved() {
        val k = Keys("en", LayoutKind.ENGLISH)
        val manager = ctx.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(k.root)
        k.s.type("hi")
        val (id, delete) = k.node("Delete")
        assertEquals(button, delete.className)
        val start = sent(manager)
        assertTrue(k.click(id))
        assertEquals("h", k.s.ed.text.toString())
        assertEquals(listOf("Deleted i"), announcements(manager, start))
        // Holding repeats: each repeat says the next character.
        assertTrue(k.click(id))
        assertEquals("", k.s.ed.text.toString())
        assertEquals(listOf("Deleted i", "Deleted h"), announcements(manager, start))
    }

    @Test fun backspaceNeverSaysAnythingInAPasswordField() {
        val k = Keys("en", LayoutKind.ENGLISH, type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, setMode = false)
        val manager = ctx.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(k.root)
        k.s.type("hunter2")
        val start = sent(manager)
        assertTrue(k.click(k.node("Delete").first))
        assertEquals("hunter", k.s.ed.text.toString())
        assertTrue(announcements(manager, start).isEmpty())
    }

    /** What was announced since [from] (the manager keeps every event it was sent, and the list cannot be cleared). */
    private fun announcements(m: AccessibilityManager, from: Int = 0): List<String> =
        shadowOf(m).sentAccessibilityEvents.drop(from).filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }.map { it.text.joinToString("") }

    private fun sent(m: AccessibilityManager) = shadowOf(m).sentAccessibilityEvents.size

    @Test fun enterIsTheFieldsActionAndFallsBackToEnter() {
        fun enter(action: Int, type: Int = InputType.TYPE_CLASS_TEXT): String {
            val k = Keys("en", LayoutKind.ENGLISH, type = type, imeOptions = action)
            return k.surface.spokenFor(k.s.key(KeyKind.ENTER))
        }
        assertEquals("Send", enter(EditorInfo.IME_ACTION_SEND))
        assertEquals("Search", enter(EditorInfo.IME_ACTION_SEARCH))
        assertEquals("Next", enter(EditorInfo.IME_ACTION_NEXT))
        assertEquals("Done", enter(EditorInfo.IME_ACTION_DONE))
        assertEquals("Go", enter(EditorInfo.IME_ACTION_GO))
        assertEquals("Previous", enter(EditorInfo.IME_ACTION_PREVIOUS))
        assertEquals("Enter", enter(EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals("Enter", enter(EditorInfo.IME_ACTION_NONE))
        assertEquals("Enter", enter(EditorInfo.IME_ACTION_UNSPECIFIED, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        // The node in the tree says the same, as a Button.
        val k = Keys("en", LayoutKind.ENGLISH, imeOptions = EditorInfo.IME_ACTION_SEND)
        assertEquals(button, k.node("Send").second.className)
    }

    @Test fun eachLongPressChoiceIsANamedActionThatTypesIt() {
        // Figma: "long-press reads each form". A key with a popup (here the period's marks) offers every choice as an action.
        val k = Keys("am", LayoutKind.PHONETIC)
        val key = k.s.c.layout.rows.flatten().first { it.popup.size >= 3 && it.kind == KeyKind.CHAR && it.text == "።" }
        val (id, node) = k.nodeOf(key)
        for ((i, item) in key.popup.take(3).withIndex()) {
            assertEquals("Type ${item.description}", node.actionLabel(KeyActions.POPUP_BASE + i))
        }
        k.s.ed.text.setLength(0)
        val item = key.popup[1]
        assertTrue(k.provider.performAction(id, KeyActions.POPUP_BASE + 1, null))
        assertEquals(item.text, k.s.ed.text.toString().trim())
        // An unknown action id does nothing.
        assertFalse(k.provider.performAction(id, KeyActions.POPUP_BASE + 99, null))
    }

    private fun Keys.nodeOf(key: Key) = nodes().first { (_, n) -> n.contentDescription.toString() == surface.spokenFor(key) }

    @Test fun exploringByTouchTypesOnLiftNotOnTouch() {
        // With TalkBack on, a finger sliding over the keys only reads them (hover); the character is typed once, by the
        // click TalkBack performs when the finger lifts (touch typing) or on a double tap. Nothing types while exploring.
        val k = Keys("en", LayoutKind.ENGLISH)
        val manager = ctx.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
        val (qId, q) = k.node("q")
        val r = Rect()
        q.getBoundsInParent(r)
        val now = SystemClock.uptimeMillis()
        fun hover(action: Int, x: Float, y: Float) = k.surface.dispatchGenericMotionEvent(MotionEvent.obtain(now, now, action, x, y, 0).also { it.source = android.view.InputDevice.SOURCE_TOUCHSCREEN })
        hover(MotionEvent.ACTION_HOVER_ENTER, r.exactCenterX(), r.exactCenterY())
        hover(MotionEvent.ACTION_HOVER_MOVE, r.exactCenterX() + 3f, r.exactCenterY())
        hover(MotionEvent.ACTION_HOVER_EXIT, r.exactCenterX() + 3f, r.exactCenterY())
        assertEquals("exploring types nothing", "", k.s.ed.text.toString())
        assertTrue(k.click(qId))
        assertEquals("one lift, one character", "q", k.s.ed.text.toString())
        // A tap that lands in the gap between two keys reaches the nearest key (the node under the finger is that key).
        val (_, w) = k.node("w")
        val rw = Rect()
        w.getBoundsInParent(rw)
        val gapX = (r.right + rw.left) / 2f
        assertEquals(k.surface.keyAt(gapX, r.exactCenterY())?.let { k.surface.spokenFor(it) } in listOf("q", "w"), true)
    }

    @Test fun everyKeyHasATouchAreaOfAtLeast48dpHighAndTheGapsBelongToAKey() {
        val k = Keys("en", LayoutKind.ENGLISH)
        val rect = Rect()
        val letters = k.nodes().filter { it.second.contentDescription.toString().length == 1 && it.second.contentDescription.toString()[0].isLetter() }
        assertTrue(letters.size >= 26)
        for ((_, n) in letters) {
            n.getBoundsInParent(rect)
            assertTrue("${n.contentDescription}: ${rect.height() / d} dp", rect.height() >= (48 * d).toInt() - 1)
        }
        // A point in the gap between two neighbouring letters is a key, not nothing.
        val (_, a) = letters.first { it.second.contentDescription.toString() == "a" }
        val (_, s) = letters.first { it.second.contentDescription.toString() == "s" }
        val ra = Rect().also { a.getBoundsInParent(it) }
        val rs = Rect().also { s.getBoundsInParent(it) }
        assertNotNull(k.surface.keyAt((ra.right + rs.left) / 2f, ra.exactCenterY()))
        // The vertical gap between two rows too.
        val rowGapY = (ra.bottom + rect.top) / 2f
        assertNotNull(k.surface.keyAt(ra.exactCenterX(), ra.bottom + 2f * d))
        assertTrue(rowGapY > 0)
    }

    // ------------------------------------------------------------------ the bar

    private inner class Bar(widthDp: Int = 411) {
        val w = (widthDp * d).toInt()
        val strip = CandidateStripView(ctx)
        val ai = AiToolbarView(ctx)
        val controller = AiToolbarController(FakeAiActions(), EditorAiAccess(InputConnectionAdapter { FakeEditor("Hello") }) {}, { it() }, {}, onChanged = { ai.render() })
        val bar = KeyboardBar(ctx, strip, ai)
        val root = FrameLayout(ctx)

        init {
            ai.controller = controller
            controller.onFieldStarted(InputProfile.DEFAULT, "com.example.chat")
            root.addView(bar)
            layout()
        }

        fun layout() {
            bar.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
        }

        val provider: AccessibilityNodeProvider get() = strip.accessibilityNodeProvider!!
        fun node(t: Target): AccessibilityNodeInfo = provider.createAccessibilityNodeInfo(strip.idOf(t))!!
        fun said(t: Target) = node(t).contentDescription.toString()
    }

    @Test fun theBarButtonsAreNamedAsInTheBoard() {
        val b = Bar()
        b.strip.micShown = true
        b.layout()
        assertEquals("Write with AI", b.said(Target.Shortcut(Tool.AI)))
        assertEquals("Keyboard settings", b.said(Target.Shortcut(Tool.SETTINGS)))
        assertEquals("Voice typing", b.said(Target.Mic))
        for (t in listOf(Target.Shortcut(Tool.AI), Target.Shortcut(Tool.SETTINGS), Target.Mic)) assertEquals("$t", button, b.node(t).className)
    }

    @Test fun suggestionsReadTheirPlaceAndAutocorrectSaysSo() {
        val b = Bar()
        b.strip.show(
            listOf(
                Suggestion("selam", SuggestionKind.TRANSLITERATION), Suggestion("ሰላም", SuggestionKind.COMPLETION), Suggestion("ሰላማ", SuggestionKind.COMPLETION),
            ),
        )
        b.layout()
        val said = b.strip.slots().filter { it.target is Target.Candidate }.map { b.said(it.target) }
        assertEquals(3, said.size)
        assertTrue(said[0], said[0].startsWith("Suggestion 1 of 3, "))
        assertTrue(said[1], said[1].startsWith("Suggestion 2 of 3, ") && said[1].contains("will be inserted with space"))
        assertTrue(said[2], said[2].startsWith("Suggestion 3 of 3, "))
        // The correction a Space will apply says so.
        b.strip.show(
            listOf(Suggestion("selam", SuggestionKind.TRANSLITERATION), Suggestion("ሰላም", SuggestionKind.COMPLETION), Suggestion("ሰላማ", SuggestionKind.COMPLETION)),
            autocorrect = 1,
        )
        b.layout()
        val corrected = b.strip.slots().filter { it.target is Target.Candidate }.map { b.said(it.target) }
        assertTrue(corrected.toString(), corrected.any { it.startsWith("Suggestion 2 of 3, ") && it.contains("auto-correction") })
    }

    @Test fun aSingleSuggestionIsOneOfOne() {
        val b = Bar()
        b.strip.show(listOf(Suggestion("ሰላም", SuggestionKind.COMPLETION)))
        b.layout()
        val said = b.strip.slots().filter { it.target is Target.Candidate }.map { b.said(it.target) }
        assertEquals(1, said.size)
        assertTrue(said[0], said[0].startsWith("Suggestion 1 of 1, ሰላም"))
    }

    @Test fun stoppingVoiceTypingIsAnnounced() {
        val manager = ctx.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true)
        val b = Bar()
        b.strip.micShown = true
        b.layout()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(b.root)
        b.strip.micActive = true
        assertEquals("opening is the panel's own status", emptyList<String>(), announcements(manager))
        b.strip.micActive = false
        assertEquals(listOf("Stopped"), announcements(manager))
    }

    @Test fun openingTheAiToolsIsAnnounced() {
        val manager = ctx.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true)
        val grid = AiToolsPanelView(ctx).also {
            it.heightProvider = { (260 * d).toInt() }
            it.tiles = { AiToolSet.tiles(AiAvailability()) }
            it.render()
        }
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(grid)
        grid.announceOpened()
        assertEquals(listOf("AI tools open"), announcements(manager))
    }

    @Test fun everyBarButtonIsAtLeast48dpHighAndWideWhereTheBarHasRoom() {
        for (dp in listOf(360, 393, 411, 480, 600)) {
            val b = Bar(dp)
            b.strip.micShown = true
            b.layout()
            val slots = b.strip.slots()
            assertTrue("$dp dp: ${slots.map { it.target }}", slots.size >= 6)
            for (s in slots) {
                assertTrue("$dp dp ${s.target} is ${s.hit.height() / d} dp high", s.hit.height() >= 48 * d - 1)
                assertTrue("$dp dp ${s.target} is ${s.hit.width() / d} dp wide", s.hit.width() >= 48 * d - 1)
            }
        }
    }

    // ------------------------------------------------------------------ remove animations

    @Test fun removeAnimationsTurnsOffThePanelSlideAndTheShimmer() {
        val view = View(ctx)
        animationScale(1f)
        assertTrue(Motion.enabled(ctx))
        Motion.reveal(view, fromYPx = 8f)
        assertEquals("the slide starts from its offset", 8f, view.translationY, 0f)
        assertEquals(0f, view.alpha, 0f)
        animationScale(0f)
        assertFalse(Motion.enabled(ctx))
        Motion.reveal(view, fromYPx = 8f, fromXPx = 5f)
        assertEquals(0f, view.translationY, 0f)
        assertEquals(0f, view.translationX, 0f)
        assertEquals(1f, view.alpha, 0f)
        // The AI shimmer stands still.
        val shimmer = AiShimmerView(ctx, ThemeCatalog.classic(true))
        val host = FrameLayout(ctx)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(host)
        host.addView(shimmer)
        assertFalse("shimmer runs with animations off", shimmer.animating)
        host.removeAllViews()
        animationScale(1f)
        val running = AiShimmerView(ctx, ThemeCatalog.classic(true))
        host.addView(running)
        assertTrue("shimmer runs with animations on", running.animating)
    }
}
