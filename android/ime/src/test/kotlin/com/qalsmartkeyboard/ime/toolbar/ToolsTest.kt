package com.qalsmartkeyboard.ime.toolbar

import android.text.InputType as T
import android.view.inputmethod.EditorInfo as E
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.KeyLayoutChoice
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiTool
import com.qalsmartkeyboard.ime.ai.AiToolEntry
import com.qalsmartkeyboard.ime.ai.AiToolSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR 0035 / 0041: which tools each field offers (tiles and bar shortcuts) and what choosing one does. */
class ToolsTest {
    private fun profile(type: Int, options: Int = 0) = InputProfile.from(type, options, false, 0)
    private val text = profile(T.TYPE_CLASS_TEXT)

    /** A plain text field with AI attached, voice installed and the language & typing sheet available. */
    private val full = ToolContext(text, aiReady = true, voiceOffered = true, writingModes = true)

    private fun tools(c: ToolContext) = ToolSet.tiles(c).map { it.tool }

    @Test fun aTextFieldOffersEveryToolInTileOrder() {
        assertEquals(
            listOf(
                Tool.TRANSLATE, Tool.AI, Tool.CLIPBOARD, Tool.EMOJI, Tool.VOICE, Tool.WORD_ART,
                Tool.WRITING_MODE, Tool.CALCULATOR, Tool.UNIT_CONVERTER, Tool.CURRENCY, Tool.CALENDAR, Tool.QR, Tool.DRAW, Tool.STICKERS, Tool.LANGUAGES, Tool.THEME, Tool.PASSWORD_MANAGER, Tool.SETTINGS,
            ),
            tools(full),
        )
        assertTrue(ToolSet.tiles(full).none { it.locked })
    }

    @Test fun noWritingModeTileWhereTheLanguageSheetCannotOpen() {
        // U1.2: the tile opens the language & typing sheet, offered wherever the controller can switch languages.
        val c = full.copy(writingModes = false)
        assertFalse(Tool.WRITING_MODE in tools(c))
        assertTrue(Tool.LANGUAGES in tools(c))
    }

    @Test fun passwordFieldsOfferNoAiClipboardEmojiOrWordArt() {
        for (type in listOf(
            T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD,
            T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            T.TYPE_CLASS_NUMBER or T.TYPE_NUMBER_VARIATION_PASSWORD,
        )) {
            // The controller never offers AI there; voice is off in password fields (VoiceController.fieldAllowsVoice).
            // Visible and number passwords count as passwords only with a password hint (V2 M1).
            val c = ToolContext(InputProfile.from(type, 0, false, 0, fieldHints = "Password"))
            assertFalse("$type", c.clipboardAllowed)
            assertEquals("$type", listOf(Tool.LANGUAGES, Tool.THEME, Tool.PASSWORD_MANAGER, Tool.SETTINGS), tools(c))
            // ADR 0051: Passwords comes first in a password field, where the vault panel is needed.
            assertEquals("$type", listOf(Tool.PASSWORD_MANAGER, Tool.SETTINGS), ToolSet.shortcutCandidates(c).map { it.tool })
        }
    }

    @Test fun visibleAndNumberPasswordFieldsWithoutAPasswordHintDoNotPutPasswordsFirst() {
        // V2 M1: "Customer ID" or a PIN box that uses visiblePassword only to turn suggestions off.
        for ((type, hint) in listOf(
            (T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) to "Customer ID",
            (T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) to null,
            (T.TYPE_CLASS_NUMBER or T.TYPE_NUMBER_VARIATION_PASSWORD) to "PIN",
        )) {
            val p = InputProfile.from(type, 0, false, 0, fieldHints = hint)
            assertTrue("$type $hint", p.ambiguousPassword)
            val c = ToolContext(p)
            assertFalse("$type $hint: still private", c.clipboardAllowed || p.learnsWords)
            assertFalse("$type $hint", Tool.PASSWORD_MANAGER in ToolSet.shortcutCandidates(c).map { it.tool })
            assertTrue("$type $hint: the tile stays", Tool.PASSWORD_MANAGER in tools(c))
        }
        // A real password type never depends on its hint.
        assertFalse(profile(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD).ambiguousPassword)
        assertFalse(InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0, false, 0, "Enter pwd").ambiguousPassword)
    }

    @Test fun fieldsThatTakeALoginNameOfferPasswordsFirstToo() {
        val email = InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 0, false, 0)
        val named = InputProfile.from(T.TYPE_CLASS_TEXT, 0, false, 0, fieldHints = "Username")
        val userId = InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0, false, 0, fieldHints = "User ID")
        for (p in listOf(email, named, userId)) {
            assertTrue(p.looksLikeLogin)
            assertEquals(Tool.PASSWORD_MANAGER, ToolSet.shortcutCandidates(ToolContext(p)).first().tool)
        }
        // A web page's username box (Chrome, Samsung Internet): the browser gives no hint, only the web text type.
        val web = InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, E.IME_ACTION_NEXT, false, 0)
        assertTrue(web.looksLikeLogin)
        assertEquals(Tool.PASSWORD_MANAGER, ToolSet.shortcutCandidates(ToolContext(web)).first().tool)
        // A page's search box and a multi-line web box do not.
        assertFalse(InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, E.IME_ACTION_SEARCH, false, 0).looksLikeLogin)
        assertFalse(InputProfile.from(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or T.TYPE_TEXT_FLAG_MULTI_LINE, 0, false, 0).looksLikeLogin)
        // An ordinary text field, a search box and a raw key-event field do not.
        for (p in listOf(
            InputProfile.from(T.TYPE_CLASS_TEXT, 0, false, 0, fieldHints = "Write a message"),
            InputProfile.from(T.TYPE_CLASS_TEXT, 0, false, 0),
            InputProfile.from(T.TYPE_NULL, 0, false, 0, fieldHints = "username"),
        )) {
            assertFalse(p.looksLikeLogin)
            assertFalse(Tool.PASSWORD_MANAGER in ToolSet.shortcutCandidates(ToolContext(p)).map { it.tool })
        }
    }

    @Test fun emailUrlNumberAndPhoneFieldsKeepTheClipboardButNotAiOrEmoji() {
        for (type in listOf(
            T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_URI,
            T.TYPE_CLASS_NUMBER,
            T.TYPE_CLASS_PHONE,
        )) {
            val p = profile(type)
            assertFalse(p.allowsAi)
            val c = ToolContext(p, voiceOffered = true)
            assertEquals("$type", listOf(Tool.CLIPBOARD, Tool.VOICE, Tool.CALCULATOR, Tool.UNIT_CONVERTER, Tool.CURRENCY, Tool.CALENDAR, Tool.QR, Tool.DRAW, Tool.STICKERS, Tool.LANGUAGES, Tool.THEME, Tool.PASSWORD_MANAGER, Tool.SETTINGS), tools(c))
        }
    }

    @Test fun incognitoAndRawFieldsOfferNoClipboard() {
        assertFalse(ToolContext(profile(T.TYPE_CLASS_TEXT, E.IME_FLAG_NO_PERSONALIZED_LEARNING)).clipboardAllowed)
        assertFalse(ToolContext(profile(T.TYPE_NULL)).clipboardAllowed)
        assertTrue(ToolContext(text).clipboardAllowed)
    }

    @Test fun lockedAiToolsAreStillOfferedAndMarked() {
        val c = full.copy(aiBlocked = true)
        val tiles = ToolSet.tiles(c).associate { it.tool to it.locked }
        assertEquals(true, tiles[Tool.TRANSLATE])
        assertEquals(true, tiles[Tool.AI])
        assertEquals(false, tiles[Tool.CLIPBOARD])
        val plan = ToolSet.tiles(full.copy(aiLocked = true)).associate { it.tool to it.locked }
        assertEquals(true, plan[Tool.AI])
        assertEquals(false, plan[Tool.TRANSLATE])
        assertEquals(true, ToolSet.shortcutCandidates(full.copy(aiLocked = true)).first { it.tool == Tool.AI }.locked)
    }

    @Test fun shortcutsComeInPriorityOrderAndAllArePinned() {
        // The Figma bar (U1.1): the Write pill, Translate, Clipboard, Emoji, Settings. Theme is a Tools hub tile only; the
        // bar drops Emoji by itself below 380 dp, and scrolls sideways when what is left does not fit.
        assertEquals(
            listOf(Tool.AI, Tool.TRANSLATE, Tool.CLIPBOARD, Tool.EMOJI, Tool.SETTINGS),
            ToolSet.shortcutCandidates(full).map { it.tool },
        )
        // Voice is never a shortcut: the microphone has its own place.
        assertTrue(ToolSet.shortcutCandidates(full).none { it.tool == Tool.VOICE })
    }

    // ---------------------------------------------------------------- controller

    private class Host : ToolHost {
        val calls = ArrayList<String>()
        override fun openTranslate() { calls += "translate" }
        override fun runAiTool(tool: AiTool) { calls += "ai $tool" }
        override fun openEmoji() { calls += "emoji" }
        override fun startVoice() { calls += "voice" }
        override fun openWordArt() { calls += "wordart" }
        override fun switchLanguage(language: String) { calls += "language $language" }
        override fun openLanguages() { calls += "languages" }
        override fun openTheme() { calls += "theme" }
        override fun openSettings() { calls += "settings" }
        override fun closeOtherPanels() { calls += "closeOthers" }
        override fun applyLayout(choice: KeyLayoutChoice) { calls += "layout $choice" }
    }

    private class Rig(var context: ToolContext, var ai: List<AiToolEntry> = AiToolSet.tiles(AiAvailability())) {
        val host = Host()
        var changes = 0
        val c = ToolsController(host, { context }, { ai }) { changes++ }
    }

    @Test fun theToolsButtonOpensAndClosesThePanel() {
        val r = Rig(full)
        r.c.toggleTools()
        assertEquals(ToolPanel.TOOLS, r.c.panel)
        assertEquals(listOf("closeOthers"), r.host.calls) // voice, emoji, AI rows and panels close first
        r.c.toggleTools()
        assertEquals(ToolPanel.NONE, r.c.panel)
        assertEquals(2, r.changes)
        assertFalse(r.c.back())
    }

    // ---------------------------------------------------------------- the Layout panel (ADR 0043)

    @Test fun theLayoutTileFollowsWritingModeWhereTheLanguageHasLayouts() {
        val c = full.copy(layouts = true)
        assertEquals(
            listOf(
                Tool.TRANSLATE, Tool.AI, Tool.CLIPBOARD, Tool.EMOJI, Tool.VOICE, Tool.WORD_ART,
                Tool.WRITING_MODE, Tool.LAYOUT, Tool.CALCULATOR, Tool.UNIT_CONVERTER, Tool.CURRENCY, Tool.CALENDAR, Tool.QR, Tool.DRAW, Tool.STICKERS, Tool.LANGUAGES, Tool.THEME, Tool.PASSWORD_MANAGER, Tool.SETTINGS,
            ),
            tools(c),
        )
        assertFalse(Tool.LAYOUT in tools(full)) // Arabic: one layout, no tile
        assertFalse(Tool.LAYOUT in ToolSet.shortcutCandidates(c).map { it.tool }) // a tile, not a bar shortcut
    }

    @Test fun theLayoutTileOpensItsPanelAChoiceAppliesAndClosesBackChangesNothing() {
        val r = Rig(full.copy(layouts = true))
        r.c.toggleTools()
        r.c.activate(Tool.LAYOUT)
        assertEquals(ToolPanel.LAYOUT, r.c.panel)
        val dvorak = KeyLayoutChoice.Latin(LatinLayout.DVORAK)
        r.c.chooseLayout(dvorak)
        assertEquals(ToolPanel.NONE, r.c.panel)
        assertEquals("layout $dvorak", r.host.calls.last())
        // A stale choice after the panel closed does nothing.
        r.c.chooseLayout(dvorak)
        assertEquals(1, r.host.calls.count { it.startsWith("layout") })
        // Back from the panel: the keys, nothing applied.
        r.c.toggleTools()
        r.c.activate(Tool.LAYOUT)
        assertTrue(r.c.back())
        assertEquals(ToolPanel.NONE, r.c.panel)
        assertEquals(1, r.host.calls.count { it.startsWith("layout") })
        // Not offered (Arabic): the tile does nothing.
        val ar = Rig(full)
        ar.c.activate(Tool.LAYOUT)
        assertEquals(ToolPanel.NONE, ar.c.panel)
    }

    @Test fun backClosesAnOpenPanel() {
        val r = Rig(full)
        r.c.toggleTools()
        assertTrue(r.c.back())
        assertEquals(ToolPanel.NONE, r.c.panel)
    }

    @Test fun eachTileClosesThePanelAndOpensItsTool() {
        val expected = mapOf(
            Tool.TRANSLATE to "translate", Tool.EMOJI to "emoji",
            Tool.VOICE to "voice", Tool.WORD_ART to "wordart", Tool.LANGUAGES to "languages",
            Tool.THEME to "theme", Tool.SETTINGS to "settings",
        )
        for ((tool, call) in expected) {
            val r = Rig(full)
            r.c.toggleTools()
            r.c.activate(tool)
            assertEquals("$tool", ToolPanel.NONE, r.c.panel)
            assertEquals("$tool", call, r.host.calls.last())
        }
    }

    @Test fun theWritingModeTileAndTheGlobeOpenTheLanguageSheet() {
        // U1.2: the Writing mode tile and the globe's long press open the same sheet in place of the keys.
        val r = Rig(full)
        r.c.toggleTools()
        r.c.activate(Tool.WRITING_MODE)
        assertEquals(ToolPanel.LANGUAGE, r.c.panel)
        assertTrue(r.c.back())
        r.host.calls.clear()
        r.c.openLanguageSheet()
        assertEquals(ToolPanel.LANGUAGE, r.c.panel)
        assertEquals(listOf("closeOthers"), r.host.calls) // other panels close (and the composition is committed) first
        // A row switches and closes the sheet; a stale tap afterwards does nothing.
        r.c.chooseLanguage("om")
        assertEquals(ToolPanel.NONE, r.c.panel)
        r.c.chooseLanguage("en")
        assertEquals(listOf("closeOthers", "language om"), r.host.calls)
        // "Manage" closes the sheet and opens the app's Languages page.
        r.c.openLanguageSheet()
        r.c.manageLanguages()
        assertEquals(ToolPanel.NONE, r.c.panel)
        assertEquals("languages", r.host.calls.last())
        // Where the sheet is not offered (a password field) neither opens it.
        val p = Rig(ToolContext(profile(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD)))
        p.c.openLanguageSheet()
        assertEquals(ToolPanel.NONE, p.c.panel)
    }

    @Test fun thePasswordsTileOpensTheVaultPanelInPasswordFieldsToo() {
        // ADR 0051: the vault panel replaces the keys; the app opens only from its "Open vault".
        for (c in listOf(full, ToolContext(profile(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD)))) {
            val r = Rig(c)
            r.c.toggleTools()
            r.c.activate(Tool.PASSWORD_MANAGER)
            assertEquals(ToolPanel.PASSWORDS, r.c.panel)
            r.c.close()
            r.c.openPasswords() // reopened by itself after an unlock or a filled login
            assertEquals(ToolPanel.PASSWORDS, r.c.panel)
            assertTrue(r.c.back())
            assertEquals(ToolPanel.NONE, r.c.panel)
        }
    }

    @Test fun theClipboardTileSwitchesToTheClipboardPanel() {
        val r = Rig(full)
        r.c.toggleTools()
        r.c.activate(Tool.CLIPBOARD)
        assertEquals(ToolPanel.CLIPBOARD, r.c.panel)
        r.c.toggleTools() // the bar's back arrow
        assertEquals(ToolPanel.NONE, r.c.panel)
        // The shortcut opens it straight from the keys.
        r.c.activate(Tool.CLIPBOARD)
        assertEquals(ToolPanel.CLIPBOARD, r.c.panel)
    }

    @Test fun aToolTheFieldDoesNotOfferDoesNothing() {
        val r = Rig(ToolContext(profile(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD)))
        for (t in listOf(Tool.TRANSLATE, Tool.AI, Tool.CLIPBOARD, Tool.EMOJI, Tool.WORD_ART, Tool.VOICE, Tool.WRITING_MODE, Tool.CALCULATOR, Tool.UNIT_CONVERTER, Tool.CURRENCY, Tool.CALENDAR, Tool.QR, Tool.DRAW, Tool.STICKERS)) {
            r.c.activate(t)
        }
        r.c.openClipboard()
        assertTrue("no AI tools where AI is not offered", r.c.aiTools().isEmpty())
        assertTrue(r.host.calls.toString(), r.host.calls.isEmpty())
        assertEquals(ToolPanel.NONE, r.c.panel)
        r.c.activate(Tool.SETTINGS)
        assertEquals(listOf("settings"), r.host.calls)
    }

    @Test fun lockedToolsStillOpenSoTheyCanSayWhy() {
        val r = Rig(full.copy(aiBlocked = true, aiLocked = true))
        r.c.activate(Tool.TRANSLATE)
        r.c.activate(Tool.AI)
        assertEquals(listOf("translate", "closeOthers"), r.host.calls)
        assertEquals(ToolPanel.AI, r.c.panel)
    }

    // ---------------------------------------------------------------- the AI tools grid (ADR 0041)

    @Test fun theAiEntryOpensTheAiToolsGridFromTheBarOrTheToolsPanel() {
        val r = Rig(full)
        r.c.activate(Tool.AI) // the bar's shortcut
        assertEquals(ToolPanel.AI, r.c.panel)
        assertEquals(listOf("closeOthers"), r.host.calls) // voice, emoji, translate and the AI panels close first
        assertTrue(r.c.back()) // the system Back: back to the keys
        assertEquals(ToolPanel.NONE, r.c.panel)
        r.c.toggleTools()
        r.c.activate(Tool.AI) // the tools panel's tile switches to the AI grid
        assertEquals(ToolPanel.AI, r.c.panel)
        r.c.toggleTools() // the bar's back arrow
        assertEquals(ToolPanel.NONE, r.c.panel)
    }

    @Test fun anAiTileClosesTheGridAndRunsItsTool() {
        for (tool in AiTool.entries) {
            val r = Rig(full)
            r.c.activate(Tool.AI)
            r.c.activateAi(tool)
            assertEquals("$tool", ToolPanel.NONE, r.c.panel)
            assertEquals("$tool", "ai $tool", r.host.calls.last())
        }
    }

    @Test fun aStaleAiTileTapDoesNothing() {
        val r = Rig(full)
        r.c.activateAi(AiTool.GRAMMAR) // the grid is not open
        r.c.activate(Tool.AI)
        r.ai = r.ai.filter { it.tool != AiTool.EMAIL }
        r.c.activateAi(AiTool.EMAIL) // not offered any more
        assertEquals(ToolPanel.AI, r.c.panel)
        r.context = ToolContext(profile(T.TYPE_CLASS_TEXT or T.TYPE_TEXT_VARIATION_PASSWORD)) // the field changed
        r.c.activateAi(AiTool.GRAMMAR)
        assertEquals(listOf("closeOthers"), r.host.calls)
    }
}
