package com.qalsmartkeyboard.ime.toolbar

import com.qalsmartkeyboard.ime.FieldKind
import com.qalsmartkeyboard.ime.InputProfile
import com.qalsmartkeyboard.ime.KeyLayoutChoice
import com.qalsmartkeyboard.ime.ai.AiTool
import com.qalsmartkeyboard.ime.ai.AiToolEntry

/**
 * The keyboard's tools (ADR 0035). Each is a tile of the tools panel (U1.3: four named groups, [ToolGroup]); the first few that fit are also pinned to the
 * idle bar as shortcuts ([ToolSet.shortcuts]). [AI] is the one AI entry (ADR 0041): the "AI" mark opens the AI tools grid
 * ([ToolPanel.AI]) in place of the keys, where AI Assist, Write Email and the quick actions are tiles.
 *
 * A new tool (a keyboard-layout tile, ...) is one enum value, a label ([toolLabel]), a place in [ToolSet] and a branch in
 * [ToolsController.activate].
 */
enum class Tool(val icon: ToolIcon) {
    TRANSLATE(ToolIcon.TRANSLATE),
    AI(ToolIcon.AI),
    CLIPBOARD(ToolIcon.CLIPBOARD),

    /**
     * U2.5: the one Emoji · Stickers · Word Art panel ([com.qalsmartkeyboard.ime.emoji.EmojiTab]); it opens on the tab used last.
     * Stickers and Word Art are no tools of their own any more ([ToolPins.migrate] maps an old saved name to this one).
     */
    EMOJI(ToolIcon.EMOJI),
    VOICE(ToolIcon.MIC),

    /** U1.3: the Ask AI chat (T8.5) as a hub tile; the same task as the AI tools grid's [AiTool.CHAT]. */
    ASK_AI(ToolIcon.CHAT),

    /** U1.3: Write Email as a hub tile; the same task as the AI tools grid's [AiTool.EMAIL]. */
    EMAIL(ToolIcon.EMAIL),

    /** The language & typing sheet (U1.2, [ToolPanel.LANGUAGE]): the same sheet the globe's long press opens. */
    WRITING_MODE(ToolIcon.WRITING_MODE),

    /** ADR 0043: the key layouts of the current language ([ToolPanel.LAYOUT]). */
    LAYOUT(ToolIcon.LAYOUT),

    /** T8.3 deterministic utilities (ADR 0048): free, unmetered, on-device; each opens a panel in place of the keys. */
    CALCULATOR(ToolIcon.CALCULATOR),
    UNIT_CONVERTER(ToolIcon.UNITS),

    /** The converter panel on its Currency tab (offline rates snapshot only). */
    CURRENCY(ToolIcon.CURRENCY),
    CALENDAR(ToolIcon.CALENDAR),
    QR(ToolIcon.QR),

    /** T8.4 Draw & Sketch (ADR 0048): free, on-device; the canvas takes the key area ([ToolPanel.DRAW]). */
    DRAW(ToolIcon.DRAW),

    LANGUAGES(ToolIcon.LANGUAGES),
    THEME(ToolIcon.THEME),

    /**
     * The Zekey password manager (ADR 0051): the vault panel ([ToolPanel.PASSWORDS]) in place of the keys, which fills the
     * focused field from the vault; it also opens the app. Offered in every field, password fields first among them.
     */
    PASSWORD_MANAGER(ToolIcon.LOCK),
    SETTINGS(ToolIcon.SETTINGS),
}

/**
 * Saved bar pins and shortcuts name a [Tool] by its enum name. U2.5 folded two tools into [Tool.EMOJI]: a saved `STICKERS`
 * or `WORD_ART` now means the one Emoji panel. An unknown name is dropped (never a crash), and a pin that maps to a tool
 * already pinned is kept once, at its first place.
 */
object ToolPins {
    private val RENAMED = mapOf("STICKERS" to Tool.EMOJI, "WORD_ART" to Tool.EMOJI)

    /** The tool saved as [name]: the current one, the tool a removed one became, or null (not a tool any more). */
    fun migrateName(name: String): Tool? = RENAMED[name] ?: Tool.entries.firstOrNull { it.name == name }

    /** [names] as saved, migrated, without unknown names and without repeats, in order. */
    fun migrate(names: List<String>): List<Tool> = names.mapNotNull { migrateName(it) }.distinct()
}

/**
 * One tile or shortcut: [locked] = the cached plan state says it needs sign-in, an update or a plan (ADR 0031). [pro] = the
 * cached plan state says the plan does not include it (a subset of [locked]: the hub shows the gold crown for it, and the
 * lock only for a tool that is locked for another reason).
 */
data class ToolEntry(val tool: Tool, val locked: Boolean = false, val pro: Boolean = false)

/**
 * The four groups of the Tools hub (U1.3, Figma "6 · Tools hub"), in display order. Every [Tool] belongs to exactly one
 * ([group]): the `when` is exhaustive, so a new tool cannot be added without a place in the hub.
 */
enum class ToolGroup { WRITE, INSERT, UTILITIES, KEYBOARD }

/** The hub group of this tool. No tool is hidden from the hub: a tool is absent only where the field does not offer it. */
val Tool.group: ToolGroup
    get() = when (this) {
        Tool.AI, Tool.TRANSLATE, Tool.ASK_AI, Tool.VOICE, Tool.EMAIL -> ToolGroup.WRITE
        Tool.EMOJI, Tool.CLIPBOARD, Tool.DRAW -> ToolGroup.INSERT
        Tool.CALCULATOR, Tool.UNIT_CONVERTER, Tool.CURRENCY, Tool.CALENDAR, Tool.QR -> ToolGroup.UTILITIES
        Tool.PASSWORD_MANAGER, Tool.LANGUAGES, Tool.WRITING_MODE, Tool.LAYOUT, Tool.THEME, Tool.SETTINGS -> ToolGroup.KEYBOARD
    }

/**
 * What decides which tools a field offers. Read from state the keyboard already holds (the field's `EditorInfo`
 * profile, the attached AI client's cached plan state, the voice and writing-mode state); nothing here reads text or
 * touches the network.
 */
data class ToolContext(
    val profile: InputProfile,
    /** The AI client is attached and AI is allowed in this field ([com.qalsmartkeyboard.ime.ai.AiToolbarController.visible]). */
    val aiReady: Boolean = false,
    /** Signed out, update needed or offline: the AI tools open, but show why they cannot run. */
    val aiBlocked: Boolean = false,
    /** The cached plan excludes translation / every AI tool (unknown never locks). */
    val translateLocked: Boolean = false,
    val aiLocked: Boolean = false,
    /** The cached plan excludes the Ask AI chat / Write Email (unknown never locks). */
    val chatLocked: Boolean = false,
    val emailLocked: Boolean = false,
    /** The microphone is offered (setting on, a speech service installed, the field allows it). */
    val voiceOffered: Boolean = false,
    /**
     * The language & typing sheet can open (U1.2, [com.qalsmartkeyboard.ime.KeyboardController.languageSheetOffered]): a
     * field where languages can be switched, with a language loaded. It offers the Writing mode tile.
     */
    val writingModes: Boolean = false,
    /** The emoji panel can open (its data is bundled; false only before the service wired it). */
    val emojiReady: Boolean = true,
    /** ADR 0043: the current language offers at least two key layouts here (Latin arrangements, Fidel variants). */
    val layouts: Boolean = false,
) {
    /**
     * Clipboard: every field except passwords, fields that ask for no personalised learning (incognito) and raw
     * key-event fields. Its history is the user's own copied text, so it stays out of the places where the keyboard
     * must not show or remember anything.
     */
    val clipboardAllowed: Boolean
        get() = profile.kind != FieldKind.PASSWORD && profile.learningAllowed && !profile.noTextModel

    /**
     * T8.3 utilities (calculator, converters, calendar, QR): every field that takes committed text except passwords and raw
     * key-event fields. They never read the field on their own and are never plan-gated (R-8, ADR 0048).
     */
    val utilitiesAllowed: Boolean
        get() = profile.kind != FieldKind.PASSWORD && !profile.noTextModel
}

object ToolSet {
    /**
     * The Tools hub's sections (U1.3): WRITE, INSERT, UTILITIES, KEYBOARD & PRIVACY, each in tile order; a group with no tool
     * in this field is left out (no header). Every tool of the enum has a place ([group]); one is missing only where the
     * field does not offer it.
     */
    fun sections(c: ToolContext): List<Pair<ToolGroup, List<ToolEntry>>> {
        val write = buildList {
            if (c.aiReady) add(ToolEntry(Tool.AI, c.aiBlocked || c.aiLocked, c.aiLocked))
            if (c.aiReady) add(ToolEntry(Tool.TRANSLATE, c.aiBlocked || c.translateLocked, c.translateLocked))
            if (c.aiReady) add(ToolEntry(Tool.ASK_AI, c.aiBlocked || c.chatLocked, c.chatLocked))
            if (c.voiceOffered) add(ToolEntry(Tool.VOICE))
            if (c.aiReady) add(ToolEntry(Tool.EMAIL, c.aiBlocked || c.emailLocked, c.emailLocked))
        }
        val insert = buildList {
            if (c.profile.allowsEmoji && c.emojiReady) add(ToolEntry(Tool.EMOJI))
            if (c.clipboardAllowed) add(ToolEntry(Tool.CLIPBOARD))
            if (c.utilitiesAllowed) add(ToolEntry(Tool.DRAW))
        }
        val utilities = buildList {
            if (c.utilitiesAllowed) {
                add(ToolEntry(Tool.CALCULATOR))
                add(ToolEntry(Tool.UNIT_CONVERTER))
                add(ToolEntry(Tool.CURRENCY))
                add(ToolEntry(Tool.CALENDAR))
                add(ToolEntry(Tool.QR))
            }
        }
        val keyboard = buildList {
            add(ToolEntry(Tool.PASSWORD_MANAGER))
            add(ToolEntry(Tool.LANGUAGES))
            if (c.writingModes) add(ToolEntry(Tool.WRITING_MODE))
            if (c.layouts) add(ToolEntry(Tool.LAYOUT))
            add(ToolEntry(Tool.THEME))
            add(ToolEntry(Tool.SETTINGS))
        }
        return listOf(ToolGroup.WRITE to write, ToolGroup.INSERT to insert, ToolGroup.UTILITIES to utilities, ToolGroup.KEYBOARD to keyboard)
            .filter { it.second.isNotEmpty() }
    }

    /** The tools panel's tiles in order: [sections] flattened. */
    fun tiles(c: ToolContext): List<ToolEntry> = sections(c).flatMap { it.second }

    /**
     * The tools the idle bar pins in this field: its [shortcutCandidates] (minus Emoji on a bar narrower than
     * [com.qalsmartkeyboard.ime.CandidateStripView.EMOJI_MIN_WIDTH_DP], where the bar drops it) and the microphone at its
     * right end when voice is offered. The hub marks these tiles with the pin.
     */
    fun pinned(c: ToolContext, barWidthDp: Float = Float.MAX_VALUE): Set<Tool> = buildSet {
        shortcutCandidates(c).forEach { if (it.tool != Tool.EMOJI || barWidthDp >= com.qalsmartkeyboard.ime.CandidateStripView.EMOJI_MIN_WIDTH_DP) add(it.tool) }
        if (c.voiceOffered) add(Tool.VOICE)
    }

    /**
     * The bar's pinned shortcuts in the order of the Figma bar (U1.1): the Write pill (the AI entry), Translate,
     * Clipboard, Emoji, Settings. Theme is no longer on the bar (it is a Tools hub tile). Voice is not here: the
     * microphone has its own place at the bar's right end, and the Tools button its own at the left. In a password field
     * and in a field that takes a login name (e-mail, "username") Passwords comes first (ADR 0051): that is where the
     * vault is needed. Not in a visible-password or number-password field without a password hint (V2 M1): apps use
     * those for user ids and codes. The bar itself drops Emoji below [com.qalsmartkeyboard.ime.CandidateStripView.EMOJI_MIN_WIDTH_DP].
     */
    fun shortcutCandidates(c: ToolContext): List<ToolEntry> = buildList {
        if ((c.profile.kind == FieldKind.PASSWORD && !c.profile.ambiguousPassword) || c.profile.looksLikeLogin) add(ToolEntry(Tool.PASSWORD_MANAGER))
        if (c.aiReady) {
            add(ToolEntry(Tool.AI, c.aiBlocked || c.aiLocked, c.aiLocked))
            add(ToolEntry(Tool.TRANSLATE, c.aiBlocked || c.translateLocked, c.translateLocked))
        }
        if (c.clipboardAllowed) add(ToolEntry(Tool.CLIPBOARD))
        if (c.profile.allowsEmoji && c.emojiReady) add(ToolEntry(Tool.EMOJI))
        add(ToolEntry(Tool.SETTINGS))
    }
}

/** What the keyboard does when a tool is chosen (implemented by the service; faked in tests). */
interface ToolHost {
    /**
     * Translate mode (ADR 0037): the translate panel above the bar, the keys typing into its box. When it is already
     * open (the active Translate shortcut tapped again) it closes, like Gboard's.
     */
    fun openTranslate()

    /** A tile of the AI tools grid was chosen (the grid has closed): run it ([AiTool.runOn]). */
    fun runAiTool(tool: AiTool)
    fun openEmoji()

    /** U1.3: the hub's Ask AI tile: the chat in place of the keys (the tools panel has closed). */
    fun openAskAi() {}

    /** U1.3: the hub's Write Email tile: the e-mail writer in place of the keys (the tools panel has closed). */
    fun openEmail() {}
    fun startVoice()

    /** The settings' Languages page in the companion app (the Languages tile, the language sheet's "Manage"). */
    fun openLanguages()
    fun openTheme()
    fun openSettings()

    /** The vault panel's "Open vault": the Zekey password manager in the companion app. */
    fun openPasswordManager() {}

    /**
     * ADR 0043: the Layout panel picked [choice]: apply and save it for the current language (the panel has closed; any
     * open composition was committed when the tools panel opened).
     */
    fun applyLayout(choice: KeyLayoutChoice) {}

    /**
     * U1.2: a row of the language & typing sheet was tapped: switch to [language] (the sheet has closed; any open
     * composition was committed when it opened).
     */
    fun switchLanguage(language: String) {}

    /** A tool panel (tools, clipboard, AI tools) is about to open: voice, emoji, translate and the AI panels close first. */
    fun closeOtherPanels()
}

/**
 * Which tool panel replaces the key area: the tools grid, the clipboard, the AI tools grid (ADR 0041), the current
 * language's key layouts (ADR 0043), the language & typing sheet (U1.2), or one of the T8.3 utilities (calculator, unit and currency converter, calendar, QR), Draw & Sketch (T8.4)
 * and the vault panel (ADR 0051). The Sticker maker (T8.7) and Word Art are tabs of the emoji panel (U2.5), not tool panels.
 */
enum class ToolPanel { NONE, TOOLS, CLIPBOARD, AI, LAYOUT, LANGUAGE, CALCULATOR, CONVERTER, CALENDAR, QR, DRAW, PASSWORDS }

/**
 * The tools, clipboard and AI tools panels' open state, free of Views (JVM-tested). Only one is open at a time; any
 * tool chosen from a grid closes it first, so the tool opens in place of the keys or the bar as it does elsewhere.
 */
class ToolsController(
    private val host: ToolHost,
    private val context: () -> ToolContext,
    /** The AI tools grid's tiles for the focused field. */
    private val aiTiles: () -> List<AiToolEntry> = { emptyList() },
    private val onChanged: () -> Unit = {},
) {
    var panel: ToolPanel = ToolPanel.NONE
        private set

    val isOpen: Boolean get() = panel != ToolPanel.NONE

    /** True when the converter panel was opened by the Currency tile (it then shows its Currency tab). */
    var converterOnCurrency: Boolean = false
        private set

    /** The tiles for the focused field. */
    fun tiles(): List<ToolEntry> = ToolSet.tiles(context())

    /** The hub's sections for the focused field (U1.3). */
    fun sections(): List<Pair<ToolGroup, List<ToolEntry>>> = ToolSet.sections(context())

    /** The tools the bar pins in the focused field, for the hub's pin marker; [barWidthDp] decides Emoji. */
    fun pinned(barWidthDp: Float): Set<Tool> = ToolSet.pinned(context(), barWidthDp)

    /** The AI tools grid's tiles; none where the field does not offer AI (passwords, incognito, ...). */
    fun aiTools(): List<AiToolEntry> = if (context().aiReady) aiTiles() else emptyList()

    /** The bar's tools button: opens the tools panel, or closes whichever panel is open. */
    fun toggleTools() {
        if (isOpen) close() else open(ToolPanel.TOOLS)
    }

    /** The clipboard shortcut or tile. Ignored where the field does not allow it. */
    fun openClipboard() {
        if (!context().clipboardAllowed) return
        open(ToolPanel.CLIPBOARD)
    }

    private fun open(p: ToolPanel) {
        if (panel == p) return
        host.closeOtherPanels()
        panel = p
        onChanged()
    }

    /**
     * The vault panel opens again by itself (ADR 0051): after Zekey's unlock screen closed, or on the password field that
     * follows a filled login. Like a tap on the Passwords tile.
     */
    fun openPasswords() = activate(Tool.PASSWORD_MANAGER)

    /** Back to the keys (the bar's back arrow, a new field, the keyboard hidden). */
    fun close() {
        if (panel == ToolPanel.NONE) return
        panel = ToolPanel.NONE
        onChanged()
    }

    /** The system Back: closes an open panel; false when none was open. */
    fun back(): Boolean {
        if (!isOpen) return false
        close()
        return true
    }

    /**
     * A tile or shortcut was tapped. A tool the field does not offer (a stale tap after a field change) does nothing.
     * Locked tools still open: their panel or row shows why they cannot run and the link to fix it.
     */
    fun activate(tool: Tool) {
        val c = context()
        val offered = tiles().any { it.tool == tool } || ToolSet.shortcutCandidates(c).any { it.tool == tool }
        if (!offered) return
        when (tool) {
            Tool.CLIPBOARD -> {
                openClipboard()
                return
            }
            Tool.AI -> {
                open(ToolPanel.AI)
                return
            }
            Tool.LAYOUT -> {
                open(ToolPanel.LAYOUT)
                return
            }
            Tool.WRITING_MODE -> {
                open(ToolPanel.LANGUAGE)
                return
            }
            Tool.CALCULATOR -> {
                open(ToolPanel.CALCULATOR)
                return
            }
            Tool.UNIT_CONVERTER, Tool.CURRENCY -> {
                converterOnCurrency = tool == Tool.CURRENCY
                open(ToolPanel.CONVERTER)
                return
            }
            Tool.CALENDAR -> {
                open(ToolPanel.CALENDAR)
                return
            }
            Tool.QR -> {
                open(ToolPanel.QR)
                return
            }
            Tool.DRAW -> {
                open(ToolPanel.DRAW)
                return
            }
            Tool.PASSWORD_MANAGER -> {
                open(ToolPanel.PASSWORDS)
                return
            }
            else -> Unit
        }
        close()
        when (tool) {
            Tool.TRANSLATE -> host.openTranslate()
            Tool.EMOJI -> host.openEmoji()
            Tool.VOICE -> host.startVoice()
            Tool.ASK_AI -> host.openAskAi()
            Tool.EMAIL -> host.openEmail()
            Tool.LANGUAGES -> host.openLanguages()
            Tool.THEME -> host.openTheme()
            Tool.SETTINGS -> host.openSettings()
            Tool.CLIPBOARD, Tool.AI, Tool.LAYOUT, Tool.WRITING_MODE, Tool.CALCULATOR, Tool.UNIT_CONVERTER, Tool.CURRENCY, Tool.CALENDAR, Tool.QR, Tool.DRAW,
            Tool.PASSWORD_MANAGER -> Unit
        }
    }

    /**
     * ADR 0043: a layout of the Layout panel was chosen: the panel closes (back to the keys, now in that layout) and the
     * host applies it. A stale tap (the panel has closed) does nothing; Back leaves the layout as it was.
     */
    fun chooseLayout(choice: KeyLayoutChoice) {
        if (panel != ToolPanel.LAYOUT) return
        close()
        host.applyLayout(choice)
    }

    /**
     * The globe's long press (U1.2): the language & typing sheet in place of the keys, like the Writing mode tile. Nothing
     * where the field does not offer it.
     */
    fun openLanguageSheet() = activate(Tool.WRITING_MODE)

    /**
     * A language row of the sheet was tapped: the sheet closes (back to the keys) and the host switches to [language]
     * (the current one: nothing changes). A stale tap (the sheet has closed) does nothing.
     */
    fun chooseLanguage(language: String) {
        if (panel != ToolPanel.LANGUAGE) return
        close()
        host.switchLanguage(language)
    }

    /** The sheet's "Manage": the sheet closes and the companion app opens on its Languages page. */
    fun manageLanguages() {
        if (panel != ToolPanel.LANGUAGE) return
        close()
        host.openLanguages()
    }

    /**
     * A tile of the AI tools grid was tapped: the grid closes (back to the keys, where a quick action's result panel opens
     * above the bar) and the tool runs; Assist, Email and Translate open their panels. A stale tap (the grid has closed,
     * the field no longer offers AI) does nothing.
     */
    fun activateAi(tool: AiTool) {
        if (panel != ToolPanel.AI) return
        if (aiTools().none { it.tool == tool }) return
        close()
        host.runAiTool(tool)
    }
}
