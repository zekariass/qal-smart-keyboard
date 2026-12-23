package com.qalsmartkeyboard.ime

import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.WindowManager
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import androidx.annotation.RequiresApi
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import android.widget.Toast
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.qalsmartkeyboard.ime.emoji.EmojiController
import com.qalsmartkeyboard.ime.emoji.EmojiExecutor
import com.qalsmartkeyboard.ime.emoji.EmojiHubView
import com.qalsmartkeyboard.ime.emoji.EmojiLoader
import com.qalsmartkeyboard.ime.emoji.EmojiMode
import com.qalsmartkeyboard.ime.emoji.EmojiTab
import com.qalsmartkeyboard.ime.emoji.EmojiPanelView
import com.qalsmartkeyboard.ime.emoji.EmojiSearchBar
import com.qalsmartkeyboard.ime.emoji.FileGlyphCache
import com.qalsmartkeyboard.ime.emoji.SettingsEmojiStore
import com.qalsmartkeyboard.ime.wordart.WordArtBar
import com.qalsmartkeyboard.ime.wordart.WordArtPanelView
import com.qalsmartkeyboard.ime.ai.AiActions
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.ai.AiBlock
import com.qalsmartkeyboard.ime.ai.AiFieldIdentity
import com.qalsmartkeyboard.ime.ai.AutoGuestHolder
import com.qalsmartkeyboard.ime.ai.AutoGuestProvider
import com.qalsmartkeyboard.ime.ai.AiApplied
import com.qalsmartkeyboard.ime.ai.AiEmailHints
import com.qalsmartkeyboard.ime.ai.AiFieldBar
import com.qalsmartkeyboard.ime.ai.AiLanguagePrefs
import com.qalsmartkeyboard.ime.ai.AiLanguages
import com.qalsmartkeyboard.ime.ai.AiLink
import com.qalsmartkeyboard.ime.ai.AiPanel
import com.qalsmartkeyboard.ime.ai.AiPanelView
import com.qalsmartkeyboard.ime.ai.AiScreen
import com.qalsmartkeyboard.ime.ai.ChatPanelView
import com.qalsmartkeyboard.ime.ai.AiWorkspace
import com.qalsmartkeyboard.ime.ai.SystemAiClipboard
import com.qalsmartkeyboard.ime.ai.AiToolbarController
import com.qalsmartkeyboard.ime.ai.AiToolbarView
import com.qalsmartkeyboard.ime.ai.EditorAiAccess
import com.qalsmartkeyboard.ime.ai.TranslateController
import com.qalsmartkeyboard.ime.ai.TranslateFieldBar
import com.qalsmartkeyboard.ime.ai.TranslateLanguagesView
import com.qalsmartkeyboard.ime.ai.TranslationLanguages
import com.qalsmartkeyboard.ime.ai.TranslatePanelView
import com.qalsmartkeyboard.ime.ai.TranslatePicker
import com.qalsmartkeyboard.ime.ai.forEditor
import com.qalsmartkeyboard.ime.editor.EditorBuffer
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import com.qalsmartkeyboard.ime.theme.ResolvedTheme
import com.qalsmartkeyboard.ime.theme.ThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeAccessHolder
import com.qalsmartkeyboard.ime.theme.ThemeResolver
import com.qalsmartkeyboard.ime.userdict.UserDictionary
import com.qalsmartkeyboard.ime.voice.DictatedEdit
import com.qalsmartkeyboard.ime.voice.DictationFollowUp
import com.qalsmartkeyboard.ime.voice.OwnEditWindow
import com.qalsmartkeyboard.ime.voice.DictationFollowUpView
import com.qalsmartkeyboard.ime.voice.PlatformVoiceProvider
import com.qalsmartkeyboard.ime.voice.VoiceController
import com.qalsmartkeyboard.ime.voice.VoiceHost
import com.qalsmartkeyboard.ime.voice.VoiceIntents
import com.qalsmartkeyboard.ime.voice.VoicePanelView
import com.qalsmartkeyboard.ime.voice.VoicePrefs
import com.qalsmartkeyboard.ime.voice.RoutedVoiceHost
import com.qalsmartkeyboard.ime.voice.VoiceTarget
import com.qalsmartkeyboard.ime.packs.PackRuntime
import com.qalsmartkeyboard.ime.toolbar.Clip
import com.qalsmartkeyboard.ime.toolbar.ClipboardHistory
import com.qalsmartkeyboard.ime.toolbar.ClipboardPanelView
import com.qalsmartkeyboard.ime.toolbar.Motion
import com.qalsmartkeyboard.ime.toolbar.SystemClipboardSource
import com.qalsmartkeyboard.ime.toolbar.Tool
import com.qalsmartkeyboard.ime.toolbar.ToolContext
import com.qalsmartkeyboard.ime.toolbar.ToolHost
import com.qalsmartkeyboard.ime.toolbar.CalculatorPanelView
import com.qalsmartkeyboard.ime.toolbar.CalendarPanelView
import com.qalsmartkeyboard.ime.toolbar.ConverterPanelView
import com.qalsmartkeyboard.ime.toolbar.LanguageSheetView
import com.qalsmartkeyboard.ime.toolbar.LayoutPanelView
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import com.qalsmartkeyboard.ime.toolbar.QrFieldBar
import com.qalsmartkeyboard.ime.toolbar.QrPanelView
import com.qalsmartkeyboard.ime.toolbar.DrawPanelView
import com.qalsmartkeyboard.ime.toolbar.DrawFieldBar
import com.qalsmartkeyboard.ime.toolbar.StickerFieldBar
import com.qalsmartkeyboard.ime.toolbar.StickerPanelView
import com.qalsmartkeyboard.ime.toolbar.VaultFieldBar
import com.qalsmartkeyboard.ime.toolbar.VaultPanelView
import com.qalsmartkeyboard.ime.vault.VaultEditor
import com.qalsmartkeyboard.ime.vault.VaultFillHost
import com.qalsmartkeyboard.ime.vault.VaultFillPortHolder
import com.qalsmartkeyboard.ime.vault.VaultPanelController
import com.qalsmartkeyboard.ime.vault.keepsKeys
import com.qalsmartkeyboard.ime.sticker.PackAccess
import com.qalsmartkeyboard.ime.sticker.StickerHit
import com.qalsmartkeyboard.ime.sticker.StickerRef
import com.qalsmartkeyboard.ime.sticker.StickerScreen
import com.qalsmartkeyboard.ime.sticker.StickerController
import com.qalsmartkeyboard.ime.sticker.StickerSource
import com.qalsmartkeyboard.ime.sticker.StickerStore
import com.qalsmartkeyboard.ime.sticker.WebpStickerExporter
import com.qalsmartkeyboard.ime.draw.DrawController
import com.qalsmartkeyboard.ime.draw.DrawingStore
import com.qalsmartkeyboard.ime.draw.PngDrawingExporter
import com.qalsmartkeyboard.ime.share.SystemImageShare
import com.qalsmartkeyboard.ime.utilities.CalculatorController
import com.qalsmartkeyboard.ime.utilities.CalendarController
import com.qalsmartkeyboard.ime.utilities.ConverterController
import com.qalsmartkeyboard.ime.utilities.ConverterMode
import com.qalsmartkeyboard.ime.utilities.FileFxSnapshotStore
import com.qalsmartkeyboard.ime.utilities.FxRateSourceHolder
import com.qalsmartkeyboard.ime.utilities.FxSnapshotCache
import com.qalsmartkeyboard.ime.utilities.QrController
import com.qalsmartkeyboard.ime.toolbar.ToolPanel
import com.qalsmartkeyboard.ime.toolbar.ToolsController
import com.qalsmartkeyboard.ime.toolbar.ToolsPanelView
import com.qalsmartkeyboard.ime.ai.AiAssistAction
import com.qalsmartkeyboard.ime.ai.AiQuickAction
import com.qalsmartkeyboard.ime.ai.AiTool
import com.qalsmartkeyboard.ime.ai.AiToolHost
import com.qalsmartkeyboard.ime.ai.AiToolSet
import com.qalsmartkeyboard.ime.ai.AiToolsPanelView
import com.qalsmartkeyboard.ime.packs.PackStorage
import java.util.concurrent.atomic.AtomicBoolean
import com.qalsmartkeyboard.ime.packs.installedProfiles
import kotlinx.coroutines.runBlocking
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.data.SettingsSnapshot
import uniffi.qal_keyboard_core.KeyboardEngine

/**
 * IME lifecycle and EditorInfo inspection (SD 6.2 `KeyboardImeService`). Keys go through the Rust
 * core ([CoreComposer]) and reach the editor through [InputConnectionAdapter]. Typed text is only
 * ever passed to the InputConnection and the candidate strip; it is never logged, stored or sent
 * anywhere (rules N1, N2). Words committed in fields that allow learning ([InputProfile.learnsWords])
 * go to the local encrypted [UserDictionary] (A1.8); it never touches the network.
 */
class KeyboardImeService : InputMethodService() {
    private var surface: KeyboardSurface? = null

    /** U2.9: the keys and, in one-handed mode, the rail beside them; what the column holds in the keys' place. */
    private var keyArea: KeyAreaView? = null

    /** U2.10: the floating card's handle row (the column's last child, shown only while floating) and the input view's root. */
    private var handleRow: FloatingHandleRow? = null
    private var stack: OverlayStack? = null
    private var strip: CandidateStripView? = null
    private var bar: KeyboardBar? = null
    private var monetisationBanner: MonetisationBannerView? = null
    private var emojiPanel: EmojiPanelView? = null
    private var emojiHub: EmojiHubView? = null
    private var emojiSearch: EmojiSearchBar? = null
    private var wordArtPanel: WordArtPanelView? = null
    private var wordArtBar: WordArtBar? = null
    private var voicePanel: VoicePanelView? = null
    private var toolsPanel: ToolsPanelView? = null
    private var layoutPanel: LayoutPanelView? = null
    private var languageSheet: LanguageSheetView? = null
    private var calcPanel: CalculatorPanelView? = null
    private var converterPanel: ConverterPanelView? = null
    private var calendarPanel: CalendarPanelView? = null
    private var qrPanel: QrPanelView? = null
    private var drawPanel: DrawPanelView? = null
    private var stickerPanel: StickerPanelView? = null
    private var stickerFieldBar: StickerFieldBar? = null
    private var qrFieldBar: QrFieldBar? = null
    private var drawFieldBar: DrawFieldBar? = null
    private var aiToolsPanel: AiToolsPanelView? = null
    private var clipPanel: ClipboardPanelView? = null
    private var vaultPanel: VaultPanelView? = null
    private var vaultFieldBar: VaultFieldBar? = null
    private var seenToolPanel = ToolPanel.NONE
    private var seenEmojiMode = EmojiMode.CLOSED

    /** U2.5: the sticker maker's session (its list read, its plan state asked) is open from the first visit of the Stickers tab until the panel closes. */
    private var stickerSession = false
    private var seenStickerTyping = false
    private var engine: KeyboardEngine? = null
    private var runtime: PackRuntime? = null
    private var loaded: PackRuntime.Loaded? = null
    @Volatile private var seenReloadToken: String? = null
    private val reloading = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    /** Hands a loaded engine to the main thread. Not [main]: [onDestroy] drops that queue, and an engine must be closed. */
    private val engineHandover = Handler(Looper.getMainLooper())
    private var destroyed = false

    private val editorOps = object : EditorOps {
        private val ic: InputConnection? get() = currentInputConnection
        override fun beginBatchEdit() { ic?.beginBatchEdit() }
        override fun endBatchEdit() { ic?.endBatchEdit() }
        override fun getTextBeforeCursor(n: Int): CharSequence? = ic?.getTextBeforeCursor(n, 0)
        override fun getTextAfterCursor(n: Int): CharSequence? = ic?.getTextAfterCursor(n, 0)
        override fun deleteSurroundingText(beforeLength: Int) = ic?.deleteSurroundingText(beforeLength, 0) ?: false
        override fun commitText(text: String) = ic?.commitText(text, 1) ?: false
        override fun setComposingText(text: String) = ic?.setComposingText(text, 1) ?: false
        override fun finishComposingText() = ic?.finishComposingText() ?: false
        override fun sendKey(keyCode: Int) {
            val c = ic ?: return
            c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        override fun performEditorAction(actionId: Int) { ic?.performEditorAction(actionId) }
        override fun getSelectedText(): CharSequence? = ic?.getSelectedText(0)
        override fun setSelection(start: Int, end: Int) = ic?.setSelection(start, end) ?: false
        override fun getAllText(maxChars: Int): CharSequence? {
            val c = ic ?: return null
            val x = c.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = maxChars }, 0) ?: return null
            return wholeFieldText(x.text, x.startOffset, x.selectionStart, x.selectionEnd, { c.getTextBeforeCursor(it, 0) }, { c.getTextAfterCursor(it, 0) })
        }
        override fun getCursorCapsMode(reqModes: Int): Int {
            val type = currentInputEditorInfo?.inputType ?: return 0
            return if (type == InputType.TYPE_NULL) 0 else ic?.getCursorCapsMode(reqModes) ?: 0
        }
    }

    // Themes: the stored choice (settings snapshot) resolved against the premium entitlement (a port the app injects).
    @Volatile private var themeAccess: ThemeAccess? = null
    private var themeAccessHandle: AutoCloseable? = null
    private var remoteThemeHandle: AutoCloseable? = null
    private var overlayView: PopupOverlay? = null

    /** The theme being drawn right now (premium choices fall back to a free theme without the entitlement). */
    var resolvedTheme: ResolvedTheme = ThemeResolver.resolve(null, false, PremiumThemeAccess.NEEDS_CHECK)
        private set

    /** True when the drawn theme is a light one (navigation bar icon appearance follows it). */
    val isLightTheme: Boolean get() = resolvedTheme.theme.isLight

    /**
     * Resolves the chosen theme and hands it to the views; the next draw uses it (no restart). Main thread. Cheap:
     * it reads the cached settings snapshot and the in-memory entitlement answer, never the disk or the network.
     */
    private fun applyTheme() {
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val access = themeAccess?.premium ?: PremiumThemeAccess.NEEDS_CHECK
        val resolved = ThemeResolver.resolve(snapshot.current.theme, dark, access, themeAccess, snapshot.current.customTheme)
        resolvedTheme = resolved
        val t = resolved.theme
        surface?.theme = t
        keyArea?.theme = t
        handleRow?.theme = t
        column?.theme = t
        strip?.theme = t
        monetisationBanner?.theme = t
        overlayView?.theme = t
        emojiPanel?.theme = t
        emojiHub?.theme = t
        emojiSearch?.theme = t
        wordArtPanel?.theme = t
        wordArtBar?.theme = t
        voicePanel?.theme = t
        followUpStrip?.theme = t
        toolsPanel?.theme = t
        layoutPanel?.theme = t
        languageSheet?.theme = t
        calcPanel?.theme = t
        converterPanel?.theme = t
        calendarPanel?.theme = t
        qrPanel?.theme = t
        drawPanel?.theme = t
        stickerPanel?.theme = t
        stickerFieldBar?.theme = t
        drawFieldBar?.theme = t
        qrFieldBar?.theme = t
        aiToolsPanel?.theme = t
        clipPanel?.theme = t
        vaultPanel?.theme = t
        vaultFieldBar?.theme = t
        bar?.inlineRow?.setBackgroundColor(t.stripBg)
        aiView?.theme = t
        aiPanelView?.theme = t
        aiFieldBar?.theme = t
        translatePanel?.theme = t
        translateLanguages?.theme = t
        translateFieldBar?.theme = t
    }

    private fun attachThemeAccessInBackground() {
        Thread({
            val access = try {
                ThemeAccessHolder.create()
            } catch (e: Exception) {
                Log.w(TAG, "theme access unavailable: ${e.javaClass.simpleName}")
                null
            }
            if (access != null) {
                main.post {
                    themeAccess = access
                    themeAccessHandle?.close()
                    themeAccessHandle = access.addListener { main.post { applyTheme() } }
                    applyTheme()
                }
            }
        }, "qal-theme-access").start()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyTheme() // "System" follows the device's dark mode
    }

    private val adapter = InputConnectionAdapter { if (currentInputConnection != null) editorOps else null }
    // Settings (A1.5): a cached snapshot (defaults until the first load), updated off the main thread.
    private val snapshot by lazy { SettingsSnapshot(SettingsRepository.get(applicationContext)) }
    private val settingsPrefs by lazy {
        SettingsPreferences(
            { snapshot.current },
            saveLastMode = { lang, mode -> snapshot.launchUpdate { it.copy(lastModes = it.lastModes + (lang to mode)) } },
            saveWritingMode = { lang, mode -> snapshot.launchUpdate { it.copy(writingModes = it.writingModes + (lang to mode)) } },
            saveSettings = { transform -> snapshot.launchUpdate(transform) },
        )
    }
    private val userDictionary by lazy { UserDictionary.get(applicationContext) }

    /**
     * U2.9: the keyboard's shape (full width, one-handed and its side, floating, U5.5 split on tablets held sideways),
     * remembered per orientation in the settings.
     */
    private val shapes by lazy {
        KeyboardShapes(
            settingsPrefs,
            landscape = { resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE },
            tablet = { KeyboardShapes.isTablet(resources.configuration.smallestScreenWidthDp) },
        )
    }
    private val controller by lazy {
        KeyboardController(
            adapter, settingsPrefs, settingsPrefs, userDictionary,
            SettingsEmojiStore({ snapshot.current }, { change -> snapshot.launchUpdate(change) }), emojiLoader, emojiExecutor,
            clipboard = ::copyToClipboard,
        ) { refreshViews() }.also {
            it.onTyped = ::onFieldTyped
            it.onLanguageSheet = { tools.openLanguageSheet() } // U1.2: the globe's long press
            it.compactHeight = { with(resources.configuration) { KeyboardMetrics.isShortLandscape(screenWidthDp, screenHeightDp) } }
        }
    }

    /**
     * Word Art's Copy (ADR 0030): a plain-text clip. It is deliberately not marked sensitive (the user will paste it into
     * other apps); on Android 13+ the system shows its own "Copied" confirmation, and the panel shows a short one too.
     */
    private fun copyToClipboard(text: String): Boolean = try {
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Word Art", text))
        true
    } catch (e: RuntimeException) {
        false
    }

    // Emoji panel (ADR 0028): nothing here touches the disk or the font until the panel is first opened. The loader parses
    // the bundled assets and asks `Paint.hasGlyph` on a worker thread; the answer is cached per system build.
    private val emojiLoader by lazy {
        val appContext = applicationContext
        val probe by lazy { android.graphics.Paint() }
        EmojiLoader(
            source = { name -> try { appContext.assets.open("emoji/$name") } catch (e: java.io.IOException) { null } },
            supported = { probe.hasGlyph(it) },
            cache = FileGlyphCache(java.io.File(appContext.cacheDir, "emoji-glyphs.txt"), "${Build.FINGERPRINT}|1"),
        )
    }
    private val emojiExecutor = object : EmojiExecutor {
        override fun <T> run(work: () -> T, done: (T) -> Unit) {
            Thread({
                val result = work()
                main.post { done(result) }
            }, "qal-emoji").start()
        }
    }

    // Voice typing (ADR 0029): the platform's speech service over IPC, only on a mic tap while the keyboard is shown.
    // The installed services are read off the main thread ([refreshVoiceInBackground]); until then there is no mic.
    // Recognised text is never logged or stored (N2).
    private val voiceProvider by lazy { PlatformVoiceProvider(applicationContext) }
    @Volatile private var voiceNoticeSeen = false
    private val voicePrefs = object : VoicePrefs {
        override val enabled: Boolean get() = snapshot.current.voiceTypingEnabled
        override fun chosen(keyboardLanguage: String): String? = snapshot.current.voiceLanguages[keyboardLanguage]
        override fun choose(keyboardLanguage: String, tag: String) {
            if (snapshot.current.voiceLanguages[keyboardLanguage] == tag) return
            snapshot.launchUpdate { it.copy(voiceLanguages = it.voiceLanguages + (keyboardLanguage to tag)) }
        }
        override val noticeShown: Boolean get() = voiceNoticeSeen || snapshot.current.voiceNoticeShown
        override fun noticeSeen() {
            voiceNoticeSeen = true
            snapshot.launchUpdate { it.copy(voiceNoticeShown = true) }
        }
        override val followUps: Boolean get() = snapshot.current.voiceFollowUps
        override val insertLanguage: String? get() = snapshot.current.voiceInsertLanguage
        override fun chooseInsertLanguage(language: String?) {
            if (snapshot.current.voiceInsertLanguage == language) return
            snapshot.launchUpdate { it.copy(voiceInsertLanguage = language) }
        }
    }
    private val fieldVoiceHost = object : VoiceHost {
        override val keyboardLanguage: String get() = controller.language
        override fun hasPermission(): Boolean =
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        override fun requestPermission() {
            try {
                startActivity(VoiceIntents.permission(packageName))
            } catch (e: RuntimeException) {
                Log.w(TAG, "cannot open the microphone permission screen: ${e.javaClass.simpleName}")
            }
        }
        override fun beforeVoice() {
            controller.commitComposition()
            tools.close()
            controller.emoji.close()
            parkAi() // the voice panel takes the key area: the AI task keeps its state (ADR 0052)
        }
        override fun textBeforeCursor(): CharSequence? = adapter.editorOps()?.getTextBeforeCursor(VOICE_CONTEXT_CHARS)
        override fun wantsCapital(): Boolean = controller.wantsCapitalAtCursor()
        override fun commitVoiceText(text: String) = ownEdit { controller.commitVoiceText(text) }

        // T8.12 (ADR 0049 D3): straight through the input connection (like the AI toolbar's Replace), never the composer or learner.
        override fun replaceDictated(expected: String, replacement: String): Boolean {
            val ed = adapter.editorOps() ?: return false
            return ownEdit {
                DictatedEdit.replace(ed, expected, replacement).also { if (it) adapter.editedExternally() }
            }
        }
    }

    // T8.12: our own edits (a dictation commit, a follow-up's replace) must not dismiss the follow-up strip. [editingOwn] covers
    // the synchronous key path; [ownEdits] the editor's late `onUpdateSelection` echo.
    private var editingOwn = false
    private val ownEdits = OwnEditWindow({ android.os.SystemClock.uptimeMillis() })
    private inline fun <T> ownEdit(block: () -> T): T {
        editingOwn = true
        try {
            return block()
        } finally {
            editingOwn = false
            ownEdits.mark()
        }
    }

    /** A key or candidate typed into the field (not our own edit): the follow-up strip goes away. */
    private fun onFieldTyped() {
        if (!editingOwn) voice.onEditorChanged()
    }

    private val followUpTimeout = Runnable {
        voice.onFollowUpTimeout()
    }
    private var timedFollowUp: DictationFollowUp? = null

    /** Arms the 20 s auto-dismiss when a follow-up (or a new phase of it) appears; cancels it when there is none. */
    private fun syncFollowUpTimer() {
        val fu = voice.followUp
        if (fu === timedFollowUp) return
        timedFollowUp = fu
        main.removeCallbacks(followUpTimeout)
        if (fu != null) main.postDelayed(followUpTimeout, FOLLOW_UP_TIMEOUT_MS)
    }

    // The strip's place (ADR 0049 D2): directly above the keys, gone unless there is a follow-up and the keys are on screen.
    private var followUpStrip: DictationFollowUpView? = null
    private var followUpRender: (() -> Unit)? = null

    // ADR 0038: dictation into the keyboard's own fields (the translate box, an AI panel field, Word Art's text) uses the
    // same controller, recogniser and permission flow; only the target changes. Before listening, the composition is
    // finished into that field and its panel stays open.
    private val voiceHost = RoutedVoiceHost(fieldVoiceHost) {
        controller.commitComposition()
        tools.close()
    }
    private val voice: VoiceController by lazy {
        VoiceController(
            voiceHost, voiceProvider, voicePrefs,
            ai = { aiActions },
            packageName = { currentInputEditorInfo?.packageName },
            runOnMain = { block -> if (Looper.myLooper() === Looper.getMainLooper()) block() else main.post(block) },
            aiAllowed = { controller.profile.allowsAi },
        ) {
            if (!voice.isOpen) voiceHost.target = null
            refreshViews()
        }
    }

    /**
     * The microphone of one of the keyboard's own fields: dictation into [buffer] at its cursor starts; tapped again while
     * it listens for that field, it stops and inserts. Without the microphone permission the app's permission screen
     * opens instead (ADR 0029), and nothing stays routed.
     */
    private fun startFieldVoice(buffer: EditorBuffer) {
        if (voice.isOpen) {
            if (voiceHost.target?.buffer === buffer) {
                voice.onMicTapped()
                return
            }
            voice.cancel()
        }
        voiceHost.target = VoiceTarget(buffer)
        voice.onMicTapped()
        if (!voice.isOpen) voiceHost.target = null
        refreshViews()
    }

    /** The bar's microphone: in translate mode it dictates into the box (the keys type there too), else into the app's field. */
    private fun onBarMic() {
        val tr = translate
        if (!voice.isOpen && tr != null && tr.isOpen && tr.picker == TranslatePicker.NONE) {
            tr.startTyping() // the box is dictated into; the keys and the compact strip come up with it
            startFieldVoice(tr.input.buffer)
            return
        }
        if (!voice.isOpen) voiceHost.target = null
        voice.onMicTapped()
    }

    /** [b] is still a field on screen that the keys type into (else dictation into it is cancelled). */
    private fun fieldOnScreen(b: EditorBuffer): Boolean {
        val tr = translate
        if (tr != null && tr.isOpen && tr.typing && tr.picker == TranslatePicker.NONE && tr.input.buffer === b) return true
        if (aiWorkspace?.typingField?.buffer === b) return true
        if (stickersOrNull?.typingField?.buffer === b) return true
        if (tools.panel == ToolPanel.QR && qrCode.typing && qrCode.sourceField.buffer === b) return true
        if (drawCreated && tools.panel == ToolPanel.DRAW && draw.typing && draw.textField.buffer === b) return true
        return controller.emoji.typingWordArt && controller.emoji.wordArt.buffer === b
    }

    /** Dictation is running into [b]. */
    private fun dictatingInto(b: EditorBuffer?): Boolean = b != null && voice.isOpen && voiceHost.target?.buffer === b

    // T8.3 utilities (ADR 0048): free, deterministic, on-device. The currency converter reads only the cached rates
    // snapshot; no source is wired yet ([FxSnapshotCache] defaults to the disabled source), so it says "rates unavailable".
    // The snapshot is kept in a small private file and refreshed from the backend (at most hourly) in the background when
    // the Currency tab opens; the source comes from the app through FxRateSourceHolder and stays disabled without one.
    private val fxStore by lazy { FileFxSnapshotStore(java.io.File(noBackupFilesDir, "fx-rates.json")) }
    private val fxExecutor = lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "fx-rates").apply { isDaemon = true } } }
    private val fxThread by fxExecutor
    private val fxCache by lazy { FxSnapshotCache(store = fxStore, source = { FxRateSourceHolder.create().fetch() }) }
    private val calculator = CalculatorController(onChanged = { calcPanel?.refresh() })
    private val unitConverter = ConverterController(fx = { fxCache.current() }, onChanged = { })
    private val dateConverter = CalendarController(onChanged = { })
    private val qrCode = QrController(onChanged = { qrPanel?.refresh(); refreshViews() })

    // T8.4 Draw & Sketch (ADR 0048): free and on-device. The drawing lives in memory until the user saves it; saved
    // drawings and exported PNGs stay in the app-private files directory. The image goes to the host app through
    // commitContent when the field takes image/png, else the system share sheet.
    private val imageShare by lazy {
        SystemImageShare(
            this, SystemImageShare.authority(this),
            editorInfo = { currentInputEditorInfo },
            connection = { currentInputConnection },
        )
    }
    private val drawingStore by lazy { DrawingStore(java.io.File(filesDir, "drawings")) }
    private val drawThread by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "draw-thumbs").apply { isDaemon = true } } }
    private var drawCreated = false

    /**
     * The Draw panel was opened from the sticker maker's Drawing source ("Open Draw" / "New drawing"): Back and the bar's
     * back arrow return to the maker with the drawing, and the panel offers a "Use in sticker" action. Cleared when the
     * Draw panel is left anywhere else (the drawing itself stays in the session until [DrawController.discard]).
     */
    private var drawForSticker = false
    private val draw by lazy {
        // A text for the drawing is typed through the typing strip (like the sticker maker's), so a change also refreshes the
        // views (the strip, the keys). Closing the controller is silent, see DrawController.
        DrawController(drawingStore, PngDrawingExporter(), { imageShare }, onChanged = { drawPanel?.refresh(); refreshViews() }).also {
            drawCreated = true
            controller.fieldTyping = ::fieldTyping
        }
    }

    // T8.7 Sticker maker: personal stickers (512 px WebP) in the app-private files directory, made on the device and kept
    // there (R-8). Making is free; the bundled packs follow the plan's STICKER_MAKER feature (the cached plan state of the AI
    // client, [PackAccess]). The text is typed into the keyboard's own field; the host field is never read. Bitmap work runs
    // on its own thread, never the key path.
    private val stickerStore by lazy { StickerStore(java.io.File(filesDir, "stickers")) }
    private val stickerExecutor = lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "sticker-work").apply { isDaemon = true } } }
    private val stickerThread by stickerExecutor
    private var stickersOrNull: StickerController? = null
    private val stickers: StickerController
        get() = stickersOrNull ?: StickerController(
            stickerStore, WebpStickerExporter(), { imageShare },
            access = { PackAccess.of(aiToolbar?.availability) },
            drawing = { draw.session.snapshot() },
            openLink = ::openCompanion,
            background = { r -> stickerThread.execute(r) },
            post = { r -> main.post(r) },
            onChanged = { stickerPanel?.refresh(); refreshViews() },
        ).also {
            it.onInserted = { controller.emoji.close() }
            stickersOrNull = it
            controller.fieldTyping = ::fieldTyping
        }

    /** Insert from a utility panel: back to the keys, and the text goes into the field. */
    private fun insertFromUtility(text: String) {
        tools.close()
        controller.pasteText(text)
    }

    private fun copyFromUtility(text: String) {
        SystemAiClipboard(ui).copy(text)
    }

    /** The selection, else the text before the cursor: read only when the QR panel's "Use text in field" is tapped. */
    private fun fieldTextForQr(): String {
        controller.commitComposition()
        val selected = editorOps.getSelectedText()?.toString()?.takeIf { it.isNotEmpty() }
        return selected ?: editorOps.getTextBeforeCursor(QrController.MAX_SOURCE_CHARS)?.toString().orEmpty()
    }

    // Tools panel and clipboard panel (ADR 0035). The clipboard history lives in memory only and dies with the process.
    private val clipHistory = ClipboardHistory()
    private val clipSource by lazy {
        SystemClipboardSource(
            this, clipHistory,
            historyOn = { snapshot.current.clipboardHistoryEnabled },
            focusedField = { controller.profile },
            onChanged = { main.post { if (tools.panel == ToolPanel.CLIPBOARD) clipPanel?.render() } },
        )
    }

    /** The current clip read when the clipboard panel opened (shown even with the history off); dropped on close. */
    private var clipCurrent: String? = null

    // The vault panel (ADR 0051): logins as labels; a tap fills the focused field through the app's VaultFillPort. Labels are
    // read and values released on their own thread; a value goes into the field through [secretCommitter] only, at the
    // moment of the tap, and is overwritten right after. The keyboard window is secure while the panel is open.
    private val vaultExecutor = lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "vault-labels").apply { isDaemon = true } } }
    private val vaultThread by vaultExecutor
    private var vaultCreated = false
    private val secretCommitter by lazy {
        SecretCommitter(
            controller,
            commit = { text -> currentInputConnection?.commitText(text, 1) ?: false },
            afterCommit = { adapter.editedExternally() },
        )
    }

    /** The focused field as the vault panel identifies it; [profile] defaults to the controller's (the current field). */
    private fun vaultEditor(info: EditorInfo?, profile: InputProfile = controller.profile): VaultEditor? {
        val i = info ?: return null
        val pkg = i.packageName ?: return null
        return VaultEditor(pkg, i.fieldId, i.inputType, profile)
    }

    private val vaultHost = object : VaultFillHost {
        override fun currentEditor(): VaultEditor? = if (currentInputConnection == null) null else vaultEditor(currentInputEditorInfo)
        override fun commitSecret(text: CharArray): Boolean = secretCommitter.commit(text)
        override fun nextField() {
            currentInputConnection?.performEditorAction(EditorInfo.IME_ACTION_NEXT)
        }
        override fun closePanel() = tools.close()
    }

    private val vault: VaultPanelController by lazy {
        VaultPanelController(
            port = { VaultFillPortHolder.create() },
            host = vaultHost,
            background = { r ->
                try {
                    vaultThread.execute(r)
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    // The service is going away.
                }
            },
            post = { r -> main.post(r) },
            clock = { SystemClock.elapsedRealtime() },
            onChanged = {
                vaultPanel?.render(vault.state, vault.notice, vault.busy)
                if (vault.typing) vaultFieldBar?.render()
                refreshViews()
            },
        ).also {
            vaultCreated = true
            controller.fieldTyping = ::fieldTyping
        }
    }

    /** The keyboard window takes FLAG_SECURE while the vault panel is open (no screenshots, recordings or previews). */
    private var secureWindow = false

    private fun setSecureWindow(on: Boolean) {
        if (secureWindow == on) return
        val w = window?.window ?: return
        try {
            if (on) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            secureWindow = on
        } catch (e: RuntimeException) {
            Log.w(TAG, "secure window skipped: ${e.javaClass.simpleName}")
        }
    }

    // Inline autofill suggestions (ADR 0051, API 30+): chips of the person's autofill service in the bar's middle.
    private val inlineState = InlineRowState()

    private fun clearInline() {
        inlineState.clear()
        bar?.let {
            it.inlineRow.clear()
            it.showInline(false, voice.micVisible)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? = try {
        InlineSuggestionsSupport.request(this, resolvedTheme.theme)
    } catch (e: RuntimeException) {
        Log.w(TAG, "inline suggestions unavailable: ${e.javaClass.simpleName}")
        null
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean = try {
        showInlineSuggestions(response.inlineSuggestions)
    } catch (e: RuntimeException) {
        Log.w(TAG, "inline suggestions dropped: ${e.javaClass.simpleName}")
        clearInline()
        false
    }

    /**
     * A response replaces the chips shown. Each chip inflates asynchronously into a view the system draws for the service;
     * one that arrives after a newer response, a clear or a new input view is dropped. The keyboard never sees what a
     * chip fills.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun showInlineSuggestions(suggestions: List<InlineSuggestion>): Boolean {
        val row = bar?.inlineRow
        clearInline()
        if (row == null || destroyed || suggestions.isEmpty()) {
            refreshViews()
            return false
        }
        val gen = inlineState.onResponse(suggestions.size)
        val size = Size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        suggestions.forEachIndexed { position, suggestion ->
            val pinned = suggestion.info.isPinned
            try {
                suggestion.inflate(this, size, mainExecutor) { view ->
                    if (view != null && !destroyed && bar?.inlineRow === row && inlineState.onInflated(gen)) {
                        row.add(view, position, pinned)
                        refreshViews()
                    }
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "inline chip skipped: ${e.javaClass.simpleName}")
            }
        }
        refreshViews()
        return true
    }

    /** The field's tools without the AI part (the bar adds it). */
    private fun fieldToolContext() = ToolContext(
        profile = controller.profile,
        voiceOffered = voice.micVisible,
        writingModes = controller.languageSheetOffered,
        layouts = controller.hasLayoutChoices,
    )

    private val toolHost: ToolHost = object : ToolHost {
        override fun openTranslate() {
            val tr = translate ?: return
            aiOpenedFromGrid = false
            if (tr.isOpen) {
                parkAi() // the active shortcut tapped again: back to the keys, the box and the output are kept
                return
            }
            voice.cancel()
            controller.emoji.close()
            parkAi()
            tr.open()
            refreshViews()
        }
        override fun runAiTool(tool: AiTool) = tool.runOn(aiToolHost)
        override fun openAskAi() {
            aiOpenedFromGrid = false // opened from the hub: Back returns to the keys, not to the AI tools grid
            aiToolHost.openChat()
        }
        override fun openEmail() {
            aiOpenedFromGrid = false
            aiToolHost.openEmail()
        }
        override fun openEmoji() {
            voice.cancel()
            parkAi()
            controller.emoji.open(controller.profile.allowsEmoji)
            refreshViews()
        }
        override fun startVoice() {
            if (!voice.isOpen) {
                voiceHost.target = null
                voice.onMicTapped()
            }
        }
        override fun openLanguages() = openCompanion(AiLink.LANGUAGES)
        override fun openTheme() = openCompanion(AiLink.THEMES)
        override fun openSettings() = openCompanion(AiLink.SETTINGS)
        override fun openPasswordManager() = openCompanion(AiLink.PASSWORD_MANAGER)
        override fun applyLayout(choice: KeyLayoutChoice) {
            controller.selectLayout(choice)
            refreshViews()
        }
        override fun switchLanguage(language: String) {
            controller.switchLanguage(language)
            refreshViews()
        }
        override fun closeOtherPanels() {
            controller.commitComposition()
            voice.cancel()
            controller.emoji.close()
            parkAi()
        }
    }

    /** The AI tools grid's tiles (ADR 0041): the same flows as the retired AI row's chips and the AI panels. */
    private val aiToolHost: AiToolHost = object : AiToolHost {
        override fun openTranslate() {
            toolHost.openTranslate()
            aiOpenedFromGrid = true
        }
        override fun runQuick(action: AiQuickAction) {
            val ai = aiToolbar ?: return
            voice.cancel()
            controller.emoji.close()
            parkAi()
            aiOpenedFromGrid = true
            // A kept request of this action is shown again as it is (running, answered or failed); else a new one starts.
            if (ai.panel !is AiPanel.Closed && ai.activeAction == action) ai.unpark() else ai.run(action)
            refreshViews()
        }
        override fun openAssist(action: AiAssistAction?) = openAiPanel(email = false, action = action)
        override fun openEmail() = openAiPanel(email = true)
        override fun openChat() = openAiPanel(email = false, chat = true)
    }

    /** The field looks like an e-mail body (a mail app's compose field): Write Email is the AI tools' first tile. */
    private var aiEmailFirst = false

    private val tools: ToolsController by lazy {
        ToolsController(
            toolHost,
            { bar?.toolContext() ?: fieldToolContext() },
            // The cached plan state only: opening the grid makes no call of its own (ADR 0041).
            aiTiles = { aiToolbar?.let { AiToolSet.tiles(it.availability, aiEmailFirst, liveAiTools()) } ?: emptyList() },
        ) {
            if (tools.panel != ToolPanel.CLIPBOARD) clipCurrent = null
            refreshViews()
        }
    }

    /** Starts or stops remembering copies with the "Clipboard history" setting; turning it off forgets every clip. */
    private fun applyClipboardSetting() {
        if (snapshot.current.clipboardHistoryEnabled) {
            clipSource.start()
        } else {
            clipSource.stop()
            clipHistory.clear()
        }
    }

    /** The clipboard panel's clips: the history (the current clip joined it on open), or only the current clip when off. */
    private fun clipEntries(): List<Clip> =
        if (snapshot.current.clipboardHistoryEnabled) clipHistory.items()
        else listOfNotNull(clipCurrent?.let { Clip(0L, it, System.currentTimeMillis()) })

    /** A clip was tapped: back to the keys, and the clip goes into the field (the composition is finished first). */
    private fun pasteClip(c: Clip) {
        tools.close()
        controller.pasteText(c.text)
    }

    /** Re-reads which speech services are installed (a PackageManager query), then shows or hides the mic. */
    private fun refreshVoiceInBackground() {
        val provider = voiceProvider
        Thread({
            provider.refresh()
            main.post { refreshViews() }
        }, "qal-voice-services").start()
    }

    // AI toolbar (A2.5): built off the main thread (the app side opens Keystore-backed files), then
    // attached. Until then, or when the app registered none, the keyboard has no toolbar.
    private var aiView: AiToolbarView? = null
    private var aiToolbar: AiToolbarController? = null
    private var aiActions: AiActions? = null

    /** Re-renders an open AI panel when the account or the plan state changes (ADR 0035: sign-in in the app). */
    private var aiPanelsHandle: AutoCloseable? = null

    // Auto-guest (ADR 0041): when a signed-out user opens the AI grid, a guest session is created
    // automatically in the background so they can start immediately without opening the companion app.
    private var autoGuestProvider: AutoGuestProvider? = null
    private var autoGuestAttempted = false // reset only on service restart; one shot per service lifetime
    private var autoGuestPending = false   // true while the background creation is in flight

    // AI panels (ADR 0031): AI Assist and Write Email take the key area. The state and the views are created on the first
    // open, never on the keyboard's start-up path.
    private var aiWorkspace: AiWorkspace? = null
    private var aiPanelView: AiPanelView? = null
    private var chatPanelView: ChatPanelView? = null
    private var aiFieldBar: AiFieldBar? = null
    private var aiPanelDirty = false
    private var aiShownLanguage: String? = null
    private var column: KeyboardColumn? = null

    // Translate mode (ADR 0037): its state is created with the AI client; the panel above the bar and the language list in
    // place of the keys are built with the input view and stay hidden until opened.
    private var translate: TranslateController? = null
    private var translatePanel: TranslatePanelView? = null
    private var translateLanguages: TranslateLanguagesView? = null
    private var translateDirty = false
    private var seenTranslatePicker = TranslatePicker.NONE
    private var translateFieldBar: TranslateFieldBar? = null

    // ADR 0052: the AI task last shown when the keyboard was hidden comes back with it (same field, within the grace).
    private enum class AiSurface { NONE, QUICK, ASSIST, EMAIL, CHAT, TRANSLATE }
    private var aiResume = AiSurface.NONE
    private val aiGraceExpiry = Runnable { discardAi() }

    /** The task was opened from the AI tools grid: Back returns there (else to the keys). */
    private var aiOpenedFromGrid = false
    private var lastAiField: AiFieldIdentity? = null

    /** The direction memory, the preferred destination and the e-mail sender name: device-local settings (ADR 0031). */
    private val aiPrefs = object : AiLanguagePrefs {
        override val preferredTarget: String? get() = snapshot.current.aiPreferredTarget
        override fun lastTarget(source: String): String? = snapshot.current.aiTranslatePairs[source]
        override fun rememberTarget(source: String, destinationId: String) {
            val pairs = snapshot.current.aiTranslatePairs
            if (pairs[source] == destinationId && pairs.keys.lastOrNull() == source) return
            // Moved to the end: the order is the recency of the language lists (ADR 0040).
            snapshot.launchUpdate { it.copy(aiTranslatePairs = (it.aiTranslatePairs - source) + (source to destinationId)) }
        }
        override fun recentLanguages(): List<String> = AiLanguagePrefs.recentFrom(snapshot.current.aiTranslatePairs)
        override val senderName: String get() = snapshot.current.emailSenderName
        override fun rememberSenderName(name: String) {
            snapshot.launchUpdate { it.copy(emailSenderName = name) }
        }
    }

    /**
     * The Currency tab is showing: read the stored snapshot and, when one is due (hourly), fetch a newer one; never on the
     * main thread. The stored rates render the moment they are read in — the fetch can take seconds (a dead network the
     * whole call timeout), and the panel must not say "unavailable" while good rates sit on disk.
     */
    private fun refreshRatesInBackground() {
        fxThread.execute {
            try {
                fxStore.warm()
            } catch (e: Exception) {
                Log.w(TAG, "rates warm failed: ${e.javaClass.simpleName}")
            }
            main.post { converterPanel?.refresh() }
            try {
                fxCache.refreshIfDue()
            } catch (e: Exception) {
                Log.w(TAG, "rates refresh failed: ${e.javaClass.simpleName}")
            }
            main.post { converterPanel?.refresh() }
        }
    }

    /**
     * Auto-guest (ADR 0041): a signed-out user opening the AI tools gets a guest session silently, so the
     * free AI allowance starts without a trip to the companion app. One attempt per service lifetime; a
     * failure falls back to the "Try now" link. Returns true when an attempt started (the caller skips its
     * own render: the pending render happens here). Called when the grid opens and when the AI client
     * finishes attaching with the grid already open (the attach can lose the race on a cold start).
     */
    private fun maybeStartAutoGuest(): Boolean {
        if (autoGuestAttempted) return false
        val provider = autoGuestProvider ?: return false
        if (!provider.isAvailable) return false
        if (aiToolbar?.availability?.block != AiBlock.SIGNED_OUT) return false
        autoGuestAttempted = true
        autoGuestPending = true
        aiToolsPanel?.render() // "Starting free AI session…" while the attempt is in flight
        Thread({
            val ok = runBlocking { provider.tryStart() }
            main.post {
                autoGuestPending = false
                // Success: the session listener fires through aiPanelsHandle and re-renders by itself.
                // Failure: re-render now so the "Try now" fallback appears.
                if (!ok) {
                    Log.w(TAG, "auto-guest failed")
                    aiToolsPanel?.render()
                }
            }
        }, "qal-auto-guest").start()
        return true
    }

    private fun attachAiInBackground() {
        Thread({
            val actions = try {
                AiActionsHolder.create()
            } catch (e: Exception) {
                Log.w(TAG, "ai unavailable: ${e.javaClass.simpleName}")
                null
            }
            val guest = try {
                AutoGuestHolder.create()
            } catch (e: Exception) {
                Log.w(TAG, "auto-guest unavailable: ${e.javaClass.simpleName}")
                null
            }
            main.post { autoGuestProvider = guest }
            if (actions != null) {
                main.post {
                    if (aiToolbar != null) return@post
                    aiActions = actions
                    TranslationLanguages.current = actions.translationCatalog() // ADR 0040: the names the views show
                    val toolbar = AiToolbarController(
                        actions = actions,
                        editor = EditorAiAccess(adapter) { controller.commitComposition() },
                        post = { block -> main.post(block) },
                        copyToClipboard = ::copyResult,
                        onChanged = {
                            aiView?.render()
                            refreshViews() // the working/review panel replaces the keys in place
                            syncActiveTools() // the AI entry is active while the result panel is shown
                        },
                    )
                    aiToolbar = toolbar
                    val tr = TranslateController(
                        actions = actions,
                        editor = EditorAiAccess(adapter) { controller.commitComposition() },
                        post = { block -> main.post(block) },
                        copyToClipboard = ::copyResult,
                        keyboardLanguage = { controller.language },
                        clipboard = SystemAiClipboard(this),
                        prefs = aiPrefs,
                        refresh = { toolbar.onToolbarOpened() },
                        onChanged = {
                            translateDirty = true
                            refreshViews()
                        },
                        onInputChanged = {
                            translatePanel?.renderInput()
                            if (translateFieldBar?.visibility == View.VISIBLE) translateFieldBar?.render()
                        },
                    )
                    tr.onLeaveByKey = { toolHost.openEmoji() } // the emoji key leaves translate mode for the emoji panel
                    translate = tr
                    translatePanel?.controller = tr
                    translateLanguages?.controller = tr
                    controller.fieldTyping = ::fieldTyping
                    aiPanelsHandle = actions.addAvailabilityListener {
                        main.post {
                            val catalog = actions.translationCatalog()
                            if (catalog != TranslationLanguages.current) {
                                TranslationLanguages.current = catalog
                                if (translate?.isOpen == true) translateDirty = true
                            }
                            if (aiWorkspace?.isOpen == true) aiPanelDirty = true
                            if (translate?.isOpen == true) translateDirty = true
                            if (tools.panel == ToolPanel.AI) aiToolsPanel?.render() // the notice line and the locks
                            if (controller.emoji.mode == EmojiMode.STICKERS && stickersOrNull?.typing == null) stickerPanel?.refresh() // the packs' locks
                            // A verified purchase (or a spent credit) reaches the strip at once; premium hides it immediately.
                            if (bar?.visibility == View.VISIBLE && monetisationAllowed()) monetisationBanner?.bind(actions.availability)
                            if (aiPanelDirty || translateDirty) refreshViews()
                        }
                    }
                    aiView?.controller = toolbar
                    toolbar.onFieldStarted(controller.profile, currentInputEditorInfo?.packageName)
                    tr.onFieldStarted(controller.profile, currentInputEditorInfo?.packageName)
                    aiView?.render() // the bar shows the AI entry now (its height does not change)
                    // The grid may already be open (the user got there before the attach finished): the
                    // transition-time auto-guest trigger never ran, so try it now.
                    if (tools.panel == ToolPanel.AI) maybeStartAutoGuest()
                }
            }
        }, "qal-ai-attach").start()
    }

    /** The AI panels' state, created on the first open (null until the app registered the AI client). */
    private fun workspace(): AiWorkspace? {
        aiWorkspace?.let { return it }
        val actions = aiActions ?: return null
        val ws = AiWorkspace(
            actions = actions,
            editor = EditorAiAccess(adapter) { controller.commitComposition() },
            clipboard = SystemAiClipboard(this),
            prefs = aiPrefs,
            post = { block -> main.post(block) },
            keyboardLanguage = { controller.language },
            // AI Assist's Translate goes where the translate panel's direction points (one source of truth, ADR 0037).
            translateDefault = { translate?.destination?.language ?: AiLanguages.defaultTarget(controller.language) },
            // Ask AI (T8.5): the chat opens and reads the field only where AI is allowed (never in password or raw-key fields).
            chatFieldAllowed = { controller.profile.allowsAi },
            chatContinueText = { ui.getString(R.string.chat_continue_message) },
            onChanged = {
                aiPanelDirty = true
                refreshViews()
            },
        )
        aiWorkspace = ws
        controller.fieldTyping = ::fieldTyping
        return ws
    }

    /** The panel field the keys type into: the translate box while translate mode is on, else an AI panel field. */
    private fun fieldTyping(): FieldTyping? =
        translate?.fieldTyping() ?: aiWorkspace?.fieldTyping() ?: stickerFieldTyping() ?: when (tools.panel) {
            ToolPanel.DRAW -> if (drawCreated) draw.fieldTyping() else null
            ToolPanel.QR -> qrCode.fieldTyping()
            ToolPanel.PASSWORDS -> if (vaultCreated) vault.fieldTyping() else null
            else -> null
        }

    /** The sticker maker's text or caption field while the Stickers tab is up and the keys type into it (U2.5). */
    private fun stickerFieldTyping(): FieldTyping? = if (controller.emoji.mode == EmojiMode.STICKERS) stickersOrNull?.fieldTyping() else null

    /** Leaves translate mode: a running call is cancelled, the box's text (and an open composition in it) dropped. */
    private fun closeTranslate() {
        val tr = translate ?: return
        if (!tr.isOpen) return
        tr.close()
        controller.onCompositionAbandoned()
    }

    /**
     * What Replace or Insert did. A failure stays in the panel (it says why). Success closes translate (ADR 0052: the panel
     * takes the key area, so the user goes back to the keys to see the text and carry on; the box is already cleared).
     */
    private fun onTranslateApplied(applied: AiApplied) {
        if (applied == AiApplied.FAILED || applied == AiApplied.ORIGINAL_CHANGED) return
        closeTranslate()
        refreshViews()
    }

    /** Creates the translate box's compact typing strip above the keys on first use (like the AI panels' strip). */
    private fun ensureTranslateFieldBar() {
        if (translateFieldBar != null) return
        val col = column ?: return
        val keys = keyArea ?: return
        val tr = translate ?: return
        val strip = TranslateFieldBar(ui).also {
            it.controller = tr
            it.visibility = View.GONE
            it.onDone = {
                controller.commitComposition() // still routed to the box (or the search): the open composition goes in at its cursor
                when {
                    tr.searching -> tr.stopSearchTyping()
                    tr.input.isBlank -> tr.endTyping()
                    else -> tr.translate()
                }
            }
            it.onMic = { startFieldVoice(tr.input.buffer) }
            it.field.editor.beforeEdit = { controller.commitComposition() }
            it.field.editor.haptics = { controller.prefs.hapticsEnabled }
            it.field.clipboard = SystemAiClipboard(ui).forEditor()
            it.theme = resolvedTheme.theme
        }
        col.addView(strip, col.indexOfChild(keys), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        translateFieldBar = strip
    }

    /** Creates the panel and the typing strip and puts them in the keyboard column (first open only). */
    private fun ensureAiPanelViews(ws: AiWorkspace) {
        if (aiPanelView != null) return
        val col = column ?: return
        val keys = surface ?: return
        val area = keyArea ?: return
        val strip = AiFieldBar(ui).also {
            it.workspace = ws
            it.visibility = View.GONE
            it.onDone = {
                controller.commitComposition() // still routed to the field: the open composition goes in at its cursor
                ws.endTyping()
            }
            it.onMic = { ws.typingField?.buffer?.let(::startFieldVoice) }
            it.field.editor.beforeEdit = { controller.commitComposition() }
            it.field.editor.haptics = { controller.prefs.hapticsEnabled }
            it.field.clipboard = SystemAiClipboard(ui).forEditor()
            it.theme = resolvedTheme.theme
        }
        col.addView(strip, col.indexOfChild(area), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val panel = AiPanelView(ui).also {
            it.workspace = ws
            it.visibility = View.GONE
            it.heightProvider = { keys.preferredHeightPx() }
            it.onLink = ::openCompanion
            it.onBack = { handleAiBack() }
            it.onClose = { parkAi() }
            it.onApplied = ::onAiApplied
            it.theme = resolvedTheme.theme
        }
        col.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        // The Ask AI chat (T8.5) shares the AI panels' height and the typing strip above the keys.
        val chat = ChatPanelView(ui).also {
            it.controller = ws.chat
            it.visibility = View.GONE
            it.heightProvider = { keys.preferredHeightPx() }
            it.onLink = ::openCompanion
            it.onBack = { handleAiBack() }
            it.onClose = { parkAi() }
            it.onApplied = ::onAiApplied
            it.haptics = { controller.prefs.hapticsEnabled }
            it.beforeEdit = { controller.commitComposition() }
            it.clipboard = SystemAiClipboard(ui).forEditor()
            it.theme = resolvedTheme.theme
        }
        col.addView(chat, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        aiFieldBar = strip
        aiPanelView = panel
        chatPanelView = chat
    }

    /**
     * An AI tools tile (Assist, Email, or Reply / Explain / Summarise in Assist): the panel takes the key area; voice, emoji
     * and the quick actions' panel close first.
     */
    private fun openAiPanel(email: Boolean, action: AiAssistAction? = null, chat: Boolean = false) {
        val ws = workspace() ?: return
        voice.cancel()
        tools.close()
        controller.emoji.close()
        parkAi() // the quick result, translate and the other panel stay as they were (ADR 0052)
        aiToolbar?.onToolbarOpened() // the plan state behind the Premium marks (throttled, sends no text)
        ensureAiPanelViews(ws)
        if (chat) ws.openChat() else if (email) ws.openEmail() else ws.openAssist(action)
        aiPanelDirty = true
        refreshViews()
    }

    /** The AI tasks that hold a kept session: their grid tiles carry a dot, and a tap resumes them (ADR 0052). */
    private fun liveAiTools(): Set<AiTool> {
        val out = HashSet<AiTool>()
        if (translate?.hasSession == true) out += AiTool.TRANSLATE
        aiWorkspace?.let { ws ->
            if (ws.hasSession(AiScreen.EMAIL)) out += AiTool.EMAIL
            if (ws.hasSession(AiScreen.CHAT)) out += AiTool.CHAT
            val assists = ws.liveAssistActions // one session per Assist tile: each tile's dot is its own
            AiTool.entries.filterTo(out) { it.assist != null && it.assist in assists }
        }
        aiToolbar?.liveActions?.let { quick -> AiTool.entries.filterTo(out) { it.quick != null && it.quick in quick } }
        return out
    }

    /** The AI task shown in the key area now (the grid is a tool panel and not part of this). */
    private fun shownAiSurface(): AiSurface {
        if (aiToolbar?.showing == true) return AiSurface.QUICK
        if (translate?.isOpen == true) return AiSurface.TRANSLATE
        return when (aiWorkspace?.screen) {
            AiScreen.ASSIST -> AiSurface.ASSIST
            AiScreen.EMAIL -> AiSurface.EMAIL
            AiScreen.CHAT -> AiSurface.CHAT
            else -> AiSurface.NONE
        }
    }

    /**
     * ADR 0052: whatever AI task is shown leaves the key area (for the keys, another panel or another task) with its state
     * kept in memory: texts, the chosen action, tone and language, a result, a running request. Typing into a task's field
     * is finished first (the open composition goes into that field). Nothing is read, sent or cancelled.
     */
    private fun parkAi() {
        val ws = aiWorkspace
        if (ws != null && ws.isOpen) {
            if (ws.typing) controller.commitComposition()
            ws.park()
            aiPanelView?.reset()
        }
        val tr = translate
        if (tr != null && tr.isOpen) {
            if (tr.typing || tr.searching) controller.commitComposition()
            tr.park()
        }
        aiToolbar?.park()
    }

    /** Drops every AI task for good: calls are cancelled, texts forgotten (a new field, or the keyboard stayed hidden). */
    private fun discardAi() {
        main.removeCallbacks(aiGraceExpiry)
        aiResume = AiSurface.NONE
        val ws = aiWorkspace
        if (ws != null) {
            if (ws.typing) controller.onCompositionAbandoned()
            ws.discard()
            // The texts are gone for good: the hidden panels drop the views that showed them (not just their scroll).
            aiPanelView?.clear()
            chatPanelView?.clear()
        }
        translate?.let {
            if (it.typing || it.searching) controller.onCompositionAbandoned()
            it.discard()
        }
        aiToolbar?.discardAll()
        refreshViews()
    }

    /**
     * The back arrow or system Back at an AI task's top level (ADR 0052): the task is parked with its state, and the AI tools
     * it was opened from come back (else the keys). Nothing is lost on the way: a result, a draft, a running request stay.
     */
    private fun leaveAiTask() {
        val toGrid = aiOpenedFromGrid && aiToolbar != null && tools.aiTools().isNotEmpty()
        parkAi()
        if (toGrid) tools.activate(Tool.AI) else aiOpenedFromGrid = false
        refreshViews()
    }

    /** The translate panel's back arrow and system Back: a list or typing closes first, else the panel is left. */
    private fun handleTranslateBack() {
        val tr = translate ?: return
        if (tr.typing || tr.searching) controller.commitComposition()
        if (!tr.back()) leaveAiTask() else refreshViews()
    }

    /** Shows [surface] again (the keyboard came back to the field it was hidden from). */
    private fun resumeAi(surface: AiSurface) {
        when (surface) {
            AiSurface.NONE -> Unit
            AiSurface.QUICK -> aiToolbar?.unpark()
            AiSurface.TRANSLATE -> toolHost.openTranslate()
            AiSurface.ASSIST -> openAiPanel(email = false)
            AiSurface.EMAIL -> openAiPanel(email = true)
            AiSurface.CHAT -> openAiPanel(email = false, chat = true)
        }
        refreshViews()
    }

    /** Creates the sticker maker's typing strip above the keys on first use (the keyboard column is built without it). */
    private fun ensureStickerFieldBar() {
        if (stickerFieldBar != null) return
        val col = column ?: return
        val keys = keyArea ?: return
        val c = stickers
        val strip = StickerFieldBar(ui).also {
            it.controller = c
            it.visibility = View.GONE
            it.onDone = {
                controller.commitComposition() // still routed to the field: the open composition goes in at its cursor
                c.endTyping()
            }
            it.onMic = { c.typingField?.buffer?.let(::startFieldVoice) }
            it.field.editor.beforeEdit = { controller.commitComposition() }
            it.field.editor.haptics = { controller.prefs.hapticsEnabled }
            it.field.clipboard = SystemAiClipboard(ui).forEditor()
            it.theme = resolvedTheme.theme
        }
        col.addView(strip, col.indexOfChild(keys), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        stickerFieldBar = strip
    }

    /** Creates the QR panel's typing strip above the keys on first use (like the sticker maker's). */
    private fun ensureQrFieldBar() {
        if (qrFieldBar != null) return
        val col = column ?: return
        val keys = keyArea ?: return
        val strip = QrFieldBar(ui).also {
            it.controller = qrCode
            it.visibility = View.GONE
            it.onDone = {
                controller.commitComposition() // still routed to the field: the open composition goes in at its cursor
                qrCode.endTyping()
            }
            it.onMic = { startFieldVoice(qrCode.sourceField.buffer) }
            it.field.editor.beforeEdit = { controller.commitComposition() }
            it.field.editor.haptics = { controller.prefs.hapticsEnabled }
            it.field.clipboard = SystemAiClipboard(ui).forEditor()
            it.theme = resolvedTheme.theme
        }
        col.addView(strip, col.indexOfChild(keys), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        qrFieldBar = strip
    }

    /**
     * Creates the vault search's typing strip above the keys on first use. No microphone and no clipboard: only login names
     * are searched, in the app, and nothing typed here reaches the host field.
     */
    private fun ensureVaultFieldBar() {
        if (vaultFieldBar != null) return
        val col = column ?: return
        val keys = keyArea ?: return
        val strip = VaultFieldBar(ui).also {
            it.controller = vault
            it.visibility = View.GONE
            it.onDone = {
                controller.commitComposition() // routed to the search: the open composition goes into it
                vault.endTyping()
            }
            it.field.editor.beforeEdit = { controller.commitComposition() }
            it.field.editor.haptics = { controller.prefs.hapticsEnabled }
            it.theme = resolvedTheme.theme
        }
        col.addView(strip, col.indexOfChild(keys), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        vaultFieldBar = strip
    }

    /** Creates the Draw panel's typing strip above the keys on first use (like the sticker maker's). */
    private fun ensureDrawFieldBar() {
        if (drawFieldBar != null) return
        val col = column ?: return
        val keys = keyArea ?: return
        val strip = DrawFieldBar(ui).also {
            it.controller = draw
            it.visibility = View.GONE
            it.onDone = {
                controller.commitComposition() // still routed to the field: the open composition goes in at its cursor
                draw.endTyping()
            }
            it.onMic = { draw.textField.buffer.let(::startFieldVoice) }
            it.field.editor.beforeEdit = { controller.commitComposition() }
            it.field.editor.haptics = { controller.prefs.hapticsEnabled }
            it.field.clipboard = SystemAiClipboard(ui).forEditor()
            it.theme = resolvedTheme.theme
        }
        col.addView(strip, col.indexOfChild(keys), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        drawFieldBar = strip
    }

    /** The panels' back arrow and system Back: typing ends first, then a list; at the top level the task is parked (ADR 0052). */
    private fun handleAiBack() {
        val ws = aiWorkspace ?: return
        if (ws.typing) controller.commitComposition()
        if (!ws.back()) leaveAiTask() else refreshViews()
    }

    /** The shown panel's task is done (its result was applied): it closes for good and its texts are dropped. */
    private fun closeAiPanels() {
        val ws = aiWorkspace ?: return
        if (!ws.isOpen) return
        if (ws.typing) controller.onCompositionAbandoned()
        ws.close()
        aiPanelView?.clear() // hidden now: the views of the dropped texts go too; a later open renders anew
        chatPanelView?.clear()
        refreshViews()
    }

    private fun onAiApplied(applied: AiApplied) {
        when (applied) {
            AiApplied.FAILED, AiApplied.ORIGINAL_CHANGED -> return // the panel shows why and stays open (Insert and Copy remain)
            else -> Unit
        }
        closeAiPanels()
    }

    /** Copies the shown result on the user's Copy tap; marked sensitive so the clipboard preview hides it (API 33+). */
    private fun copyResult(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("", text)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        cm.setPrimaryClip(clip)
    }

    /**
     * Opens the companion app (sign-in, AI settings, plans, update, keyboard settings). It decides what to show from the
     * extra. SINGLE_TOP hands a running MainActivity the link in onNewIntent instead of CLEAR_TOP recreating it, which
     * destroyed a half-finished screen (R2-12).
     */
    private fun openCompanion(link: AiLink) {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        launch.putExtra(EXTRA_OPEN_LINK, link.name)
        try {
            startActivity(launch)
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot open the app: ${e.javaClass.simpleName}")
        }
    }

    override fun onCreate() {
        super.onCreate()
        attachAiInBackground()
        attachThemeAccessInBackground()
        remoteThemeHandle = RemoteThemeCatalog.addListener { main.post { applyTheme() } }
        refreshVoiceInBackground()
        adapter.onCompositionAbandoned = { controller.onCompositionAbandoned() }
        snapshot.onChange = {
            main.post {
                controller.onPreferencesChanged(); voice.onPreferencesChanged(); applyTheme(); applyClipboardSetting()
                strip?.micShown = voice.micVisible
            }
        }
        snapshot.start()
        applyClipboardSetting()
        AppLanguage.addListener(onAppLanguageChanged)
        loadCoreInBackground()
    }

    /**
     * Loads the native core and the packs off the main thread (SD 17.1: no disk I/O on the key
     * path). Until it is done the keyboard types ABC through [PassthroughComposer]. Also used to
     * reload after the app-side updater (A2.3) installed or rolled back a pack: the new engine
     * replaces the old one on the main thread and the old one is closed.
     */
    private fun loadCoreInBackground() {
        if (!reloading.compareAndSet(false, true)) return
        val appContext = applicationContext
        Thread({
            var created: KeyboardEngine? = null
            var createdLoad: PackRuntime.Loaded? = null
            var hints: Map<String, PhoneticHints> = emptyMap()
            try {
                val rt = runtime ?: PackStorage.create(appContext) { Log.w(TAG, it) }?.also { runtime = it }
                seenReloadToken = rt?.journal?.reloadToken()
                val l = try {
                    rt?.load()
                } catch (e: Exception) {
                    // Bad trust key, missing native library, ...: keep typing ABC. No content is logged.
                    Log.e(TAG, "core unavailable: ${e.javaClass.simpleName}")
                    null
                } catch (e: LinkageError) {
                    Log.e(TAG, "core unavailable: ${e.javaClass.simpleName}")
                    null
                }
                if (l != null) {
                    createdLoad = l
                    created = l.result.engine
                    // A1.5/A1.6 seam: retired profile codes in the settings fall back to the loaded
                    // profile (F14); the "profile changed" flag is `SettingsRepository.profileChanges`.
                    // We are on the loader thread, so blocking here is fine.
                    try {
                        runBlocking { SettingsRepository.get(appContext).applyInstalledProfiles(l.result.installedProfiles()) }
                    } catch (e: Exception) {
                        Log.w(TAG, "profile fallback skipped: ${e.javaClass.simpleName}")
                    }
                }
                // The personal dictionary is read after the packs (off the main thread) and handed to the engine.
                try {
                    userDictionary.load()
                    created?.let { userDictionary.attach(it) }
                } catch (e: Exception) {
                    Log.w(TAG, "user dictionary skipped: ${e.javaClass.simpleName}")
                }
                // Phonetic key hints: each letter typed alone into a fresh phonetic session of the new
                // engine, before it is handed to the main thread (no core call ever runs on the draw path).
                try {
                    created?.let { hints = CoreComposer.deriveHints(it) }
                } catch (e: Exception) {
                    Log.w(TAG, "key hints skipped: ${e.javaClass.simpleName}")
                }
            } finally {
                reloading.set(false)
            }
            val fresh = created
            val freshHints = hints
            if (fresh != null) engineHandover.post { installEngine(fresh, createdLoad, freshHints) }
        }, "qal-pack-loader").start()
    }

    /** Main thread: [fresh] takes over from the current engine; after [onDestroy] it is only closed. */
    internal fun installEngine(fresh: KeyboardEngine, load: PackRuntime.Loaded?, hints: Map<String, PhoneticHints>) {
        if (destroyed) {
            userDictionary.detach(fresh)
            fresh.close()
            return
        }
        val old = engine
        engine = fresh
        loaded = load
        controller.replaceComposer(CoreComposer(fresh, hints))
        if (old != null) {
            userDictionary.detach(old)
            old.close()
        }
        // The engine was built, probed (the key hints) and installed: a swapped-in pack did not crash this load.
        val rt = runtime
        if (rt != null && load != null && load.awaitingConfirmation.isNotEmpty()) {
            Thread({
                try {
                    rt.survived(load)
                } catch (e: java.io.IOException) {
                    Log.w(TAG, "pack journal not updated: ${e.javaClass.simpleName}")
                }
            }, "qal-pack-survived").start()
        }
    }

    /**
     * Called when the keyboard is shown. (1) A new update token from the app-side updater triggers a
     * reload. (2) The first time the keyboard is shown on an engine that holds a swapped-in pack,
     * the update counts as healthy (A2.3 health signal) and its `.prev` backup is dropped.
     */
    private fun checkPackUpdates() {
        val rt = runtime ?: return
        val current = loaded
        if (current != null && current.awaitingConfirmation.isNotEmpty() && engine != null) {
            loaded = PackRuntime.Loaded(current.result, emptyList())
            Thread({ rt.confirm(current) }, "qal-pack-confirm").start()
        }
        Thread({
            if (rt.journal.reloadToken() != seenReloadToken && !reloading.get()) loadCoreInBackground()
        }, "qal-pack-check").start()
    }

    override fun onDestroy() {
        destroyed = true
        AppLanguage.removeListener(onAppLanguageChanged)
        drawThread.shutdownNow()
        voice.cancel()
        main.removeCallbacks(followUpTimeout)
        clipSource.stop()
        clipHistory.clear()
        themeAccessHandle?.close()
        themeAccessHandle = null
        remoteThemeHandle?.close()
        remoteThemeHandle = null
        snapshot.stop()
        aiToolbar?.release()
        aiPanelsHandle?.close()
        aiPanelsHandle = null
        aiWorkspace?.discard()
        if (vaultCreated) vault.release()
        clearInline()
        engine?.let { userDictionary.detach(it) }
        userDictionary.flush()
        // InputMethodService.onDestroy() still calls onFinishInputView(), which resets the composer: the native engine
        // must outlive it (crash "KeyboardEngine object has already been destroyed", seen 3x on the owner's Samsung).
        super.onDestroy()
        engine?.close()
        engine = null
        // After super.onDestroy(): onFinishInputView() may still hand work to these.
        if (fxExecutor.isInitialized()) fxThread.shutdownNow()
        if (stickerExecutor.isInitialized()) stickerThread.shutdownNow()
        if (vaultExecutor.isInitialized()) vaultThread.shutdown() // a queued "finished" still ends the vault's grace window
        main.removeCallbacksAndMessages(null) // nothing queued runs against a destroyed service
    }

    // The keyboard is small; never take over the screen with the extract UI.
    override fun onEvaluateFullscreenMode(): Boolean = false

    /** Transparent, non-touchable space above the strip where long-press popups are drawn. */
    private var headroom: View? = null
    private var inputRoot: View? = null

    /**
     * The context the keyboard's views and toasts are built on: the app's UI language (ADR 0032), which may differ from
     * the service's own configuration below Android 13. Renewed on every [onCreateInputView].
     */
    private var ui: Context = this

    /** The app's UI language changed (the app's settings): new labels and views. Main thread. */
    private val onAppLanguageChanged: () -> Unit = {
        main.post { if (inputRoot != null) setInputView(onCreateInputView()) }
    }

    override fun onCreateInputView(): View {
        ui = AppLanguage.uiContext(this)
        KeyboardLabels.load(ui) // layout key descriptions and language names in the UI language
        controller.onLabelsChanged()
        val d = resources.displayMetrics.density
        val s = CandidateStripView(ui).also {
            it.onSelect = { i -> controller.selectCandidate(i) }
            it.onLongSelect = { i ->
                val added = controller.addCandidateToDictionary(i)
                Toast.makeText(ui, if (added) R.string.user_dictionary_added else R.string.user_dictionary_not_added, Toast.LENGTH_SHORT).show()
            }
            it.onPanelAction = { tools.manageLanguages() } // the language sheet's "Manage" (U1.2)
            it.onFidelForm = { order -> controller.chooseFidelOrder(order) }
            // The bar's left button: back from a translate language list, back from Draw to the sticker maker that opened
            // it, else the tools panel.
            it.onTools = {
                val tr = translate
                if (tr != null && tr.isOpen && tr.picker != TranslatePicker.NONE) tr.closePicker()
                else if (tools.panel == ToolPanel.DRAW && drawForSticker) returnToStickerMaker()
                else tools.toggleTools()
            }
            it.haptics = { controller.prefs.hapticsEnabled }
            strip = it
        }
        val ai = AiToolbarView(ui).also {
            it.controller = aiToolbar
            it.onLink = ::openCompanion
            it.onBack = { leaveAiTask() }
            it.onKeys = { parkAi() }
            it.heightProvider = { surface?.preferredHeightPx() ?: 0 }
            aiView = it
        }
        val translateView = TranslatePanelView(ui).also {
            it.controller = translate
            it.onLink = ::openCompanion
            it.heightProvider = { surface?.preferredHeightPx() ?: 0 } // ADR 0052: exactly the key area
            it.onBack = { handleTranslateBack() }
            it.onClose = { parkAi() }
            it.onApplied = ::onTranslateApplied
            it.haptics = { controller.prefs.hapticsEnabled }
            // ADR 0038: a tap or a selection in the box first finishes the composition into it, at the old cursor.
            it.beforeEdit = { controller.commitComposition() }
            it.clipboard = SystemAiClipboard(ui).forEditor()
            translatePanel = it
        }
        // The monetisation strip is a separate slim row directly above the tools bar; it is bound in refreshViews()
        // from the cached backend entitlement snapshot and never changes the tools bar's own fixed height.
        val monetisation = MonetisationBannerView(ui).also {
            it.onOpenPlans = { openCompanion(AiLink.UPGRADE) }
            monetisationBanner = it
        }
        // One bar above the keys: tools, pill, shortcuts (the "AI" entry opens the AI tools grid), candidates, mic.
        val b = KeyboardBar(ui, s, ai).also {
            it.fieldContext = ::fieldToolContext
            it.onTool = { t -> tools.activate(t) }
            bar = it
        }
        s.onMic = { onBarMic() }
        val overlay = PopupOverlay(ui).also { overlayView = it }
        val k = KeyboardSurface(ui).also {
            it.controller = controller
            it.overlay = overlay
            surface = it
        }
        // U2.9: the keys sit in the key area, with the one-handed rail beside them when that mode is on.
        val area = KeyAreaView(ui, k).also {
            it.shape = shapes.current
            it.haptics = { controller.prefs.hapticsEnabled }
            it.onSwitchSide = {
                shapes.switchSide()
                refreshViews()
            }
            it.onExpand = {
                shapes.expand()
                refreshViews()
            }
            keyArea = it
        }
        // U2.10: the floating card's handle row: drag to move, Full width to dock again; TalkBack moves it by actions.
        val handle = FloatingHandleRow(ui).also {
            it.visibility = View.GONE
            it.haptics = { controller.prefs.hapticsEnabled }
            it.onExpand = {
                shapes.expand()
                refreshViews()
            }
            it.onDragStart = { stack?.dragStart() }
            it.onDrag = { dx, dy -> stack?.dragBy(dx, dy) }
            it.onDragEnd = { stack?.dragEnd() }
            it.onNudge = { dx, dy -> stack?.nudge(dx, dy) == true }
            handleRow = it
        }
        val panel = EmojiPanelView(ui).also {
            it.controller = controller
            it.overlay = overlay
            emojiPanel = it
        }
        val search = EmojiSearchBar(ui).also {
            it.controller = controller
            it.visibility = View.GONE
            // A sticker of the search results: inserted like a tap on the Stickers tab; a locked pack opens that pack instead.
            it.onSticker = ::insertStickerHit
            it.stickersLocked = { stickersOrNull?.locked() ?: true }
            emojiSearch = it
        }
        val wordArt = WordArtPanelView(ui).also {
            it.controller = controller
            wordArtPanel = it
        }
        val wordArtStrip = WordArtBar(ui).also {
            it.controller = controller
            it.visibility = View.GONE
            it.onMic = { startFieldVoice(controller.emoji.wordArt.buffer) }
            it.field.editor.beforeEdit = { controller.commitComposition() }
            it.field.editor.haptics = { controller.prefs.hapticsEnabled }
            it.field.clipboard = SystemAiClipboard(ui).forEditor()
            wordArtBar = it
        }
        val voiceView = VoicePanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.controller = voice
            voicePanel = it
        }
        val toolsView = ToolsPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.sections = { tools.sections() }
            it.pinned = { widthDp -> tools.pinned(widthDp) }
            it.onTool = { t -> tools.activate(t) }
            it.haptics = { controller.prefs.hapticsEnabled }
            toolsPanel = it
        }
        val layoutView = LayoutPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.options = { controller.layoutOptions() }
            it.onChoose = { c -> tools.chooseLayout(c) }
            it.haptics = { controller.prefs.hapticsEnabled }
            // U2.8: the same values the app's Keys & layout page writes; the keys change at once, the panel stays open.
            it.numberRow = { controller.prefs.numberRow }
            it.onNumberRow = { on -> controller.setNumberRow(on) }
            it.keyHeightPercent = { Math.round(controller.prefs.keyHeightScale * 100f) }
            it.onKeyHeight = { percent -> controller.setKeyHeightPercent(percent) }
            // U2.9: Full width and One-handed (free for everyone, plan Q3); a new mode closes the panel to show it on the keys.
            // U5.5: Split is listed and can be chosen on a tablet held sideways.
            it.modeInForce = { shapes.current.mode }
            it.modeAvailable = { m -> shapes.available(m) }
            it.showSplit = { shapes.available(KeyboardMode.SPLIT) }
            it.onMode = { m ->
                if (shapes.choose(m)) {
                    tools.close()
                    refreshViews()
                }
            }
            layoutPanel = it
        }
        // U1.2: the language & typing sheet (globe long-press, the Writing mode tile). A chip tap changes the mode at once
        // (the composition was committed when the sheet opened) and the sheet stays open, showing the new mode.
        val languageView = LanguageSheetView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.rows = { controller.languageRows() }
            it.onChoose = { lang -> tools.chooseLanguage(lang) }
            it.onCycleMode = { lang -> controller.cycleInputMode(lang) }
            it.haptics = { controller.prefs.hapticsEnabled }
            languageSheet = it
        }
        val calcView = CalculatorPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.controller = calculator
            it.onInsert = ::insertFromUtility
            it.onCopy = ::copyFromUtility
            it.haptics = { controller.prefs.hapticsEnabled }
            calcPanel = it
        }
        val converterView = ConverterPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.controller = unitConverter
            it.cache = fxCache
            it.onCurrencyOpened = ::refreshRatesInBackground
            it.onInsert = ::insertFromUtility
            it.onCopy = ::copyFromUtility
            it.haptics = { controller.prefs.hapticsEnabled }
            converterPanel = it
        }
        val calendarView = CalendarPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.controller = dateConverter
            it.onInsert = ::insertFromUtility
            it.onCopy = ::copyFromUtility
            it.haptics = { controller.prefs.hapticsEnabled }
            calendarPanel = it
        }
        val qrView = QrPanelView(ui).also {
            it.visibility = View.GONE
            // Taller than the key area (the AI panels' height policy, ADR 0044): the content field, the quick fills,
            // the code and the three actions all fit without scrolling.
            it.heightProvider = { aiPanelHeightPx(k) }
            it.controller = qrCode
            it.fieldText = ::fieldTextForQr
            it.clipboardText = { SystemAiClipboard(ui).readText().orEmpty() }
            it.onCopy = ::copyFromUtility
            it.imageShare = imageShare
            it.imageFile = drawingStore.pngFile("_qr")
            it.onImageInserted = { tools.close() }
            it.haptics = { controller.prefs.hapticsEnabled }
            qrPanel = it
        }
        val drawView = DrawPanelView(ui).also {
            it.visibility = View.GONE
            // Taller than the AI panels: the canvas takes half again what that height would hold (device test
            // 2026-11-24: ~251dp left a clipped bottom row and a ~90dp canvas; 2026-11-27: the window stretches a bit).
            it.heightProvider = { drawPanelHeightPx(k) }
            it.controller = draw
            it.executor = drawThread
            it.mainPost = { r -> main.post(r) }
            it.onInserted = { tools.close() }
            it.forSticker = { drawForSticker }
            it.onUseInSticker = { returnToStickerMaker() }
            it.haptics = { controller.prefs.hapticsEnabled }
            drawPanel = it
        }
        val stickerView = StickerPanelView(ui).also {
            it.controller = stickers
            it.executor = stickerThread
            it.mainPost = { r -> main.post(r) }
            // The Drawing source: "Open Draw" keeps the canvas as it is, "New drawing" starts a blank one; the Draw panel
            // opens and its Back and "Use in sticker" return to the maker with the drawing.
            it.onOpenDraw = { fresh ->
                if (fresh) draw.newDrawing()
                drawForSticker = true
                tools.activate(Tool.DRAW)
            }
            it.haptics = { controller.prefs.hapticsEnabled }
            stickerPanel = it
        }
        // U2.5: the one Emoji · Stickers · Word Art panel. The three bodies take what the strip leaves of the key area.
        val hub = EmojiHubView(ui, panel, stickerView, wordArt).also {
            it.controller = controller
            it.heightProvider = { k.preferredHeightPx() }
            it.haptics = { controller.prefs.hapticsEnabled }
            it.visibility = View.GONE
            panel.heightProvider = it::bodyHeightPx
            stickerView.heightProvider = it::bodyHeightPx
            wordArt.heightProvider = it::bodyHeightPx
            emojiHub = it
        }
        val aiToolsView = AiToolsPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.tiles = { tools.aiTools() }
            it.availability = { aiToolbar?.availability }
            it.onTool = { t -> tools.activateAi(t) }
            // U2.1: the prompt line opened Ask AI; the keys come up under its message (nothing is sent until Send).
            it.onPrompt = {
                aiWorkspace?.let { ws -> if (ws.screen == AiScreen.CHAT && ws.chat.blocker == null) ws.chat.startTyping() }
            }
            // The offline state's Retry: a throttled plan refresh (no text), then the panel again.
            it.onRetry = {
                aiToolbar?.onToolbarOpened()
                aiToolsPanel?.render()
            }
            it.onLink = ::openCompanion
            // The signed-out state's "Not now" (U5.3): back to the keys, nothing else.
            it.onDismiss = { tools.close() }
            it.haptics = { controller.prefs.hapticsEnabled }
            it.autoGuestPending = { autoGuestPending }
            aiToolsPanel = it
        }
        val languagesView = TranslateLanguagesView(ui).also {
            it.controller = translate
            it.heightProvider = { k.preferredHeightPx() }
            it.haptics = { controller.prefs.hapticsEnabled }
            translateLanguages = it
        }
        seenTranslatePicker = TranslatePicker.NONE
        translateDirty = true
        val clipView = ClipboardPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.entries = ::clipEntries
            it.historyOn = { snapshot.current.clipboardHistoryEnabled }
            it.onPaste = ::pasteClip
            it.onDelete = { c -> clipHistory.remove(c.id); clipPanel?.render() }
            it.onClearAll = { clipHistory.clear(); clipPanel?.render() }
            it.isPinned = { c -> clipHistory.isPinned(c.id) }
            it.onTogglePin = { c -> clipHistory.togglePin(c.id) }
            it.haptics = { controller.prefs.hapticsEnabled }
            clipPanel = it
        }
        val vaultView = VaultPanelView(ui).also {
            it.visibility = View.GONE
            it.heightProvider = { k.preferredHeightPx() }
            it.onChoose = { label -> vault.choose(label) }
            it.onSearch = { vault.beginTyping() }
            it.onClearSearch = { vault.clearSearch() }
            it.onUnlock = { vault.unlock() }
            it.onShowAll = { vault.showAll() }
            it.onConfirm = { vault.confirmFill() }
            it.onCancelConfirm = { vault.cancelConfirm() }
            it.onUseKeys = { tools.close() }
            it.onOpenVault = { toolHost.openPasswordManager() }
            it.haptics = { controller.prefs.hapticsEnabled }
            vaultPanel = it
        }
        seenToolPanel = ToolPanel.NONE
        stickerSession = false // a new view: the Stickers tab is built again if the panel stands on it
        seenStickerTyping = false
        inlineState.clear() // the new bar starts without chips
        val space = View(ui).also { headroom = it }
        followUpStrip = DictationFollowUpView(ui).also {
            it.visibility = View.GONE
            it.controller = voice
            followUpRender = { it.render() }
        }
        // A new input view (rotation, dark mode, the app language): the AI panel views (if any) belonged to the old one and
        // are created again. The AI tasks themselves stay (ADR 0052 decision 5: the same field keeps everything, a running
        // request included); a field change still drops them in onStartInput.
        aiPanelView = null
        chatPanelView = null
        aiFieldBar = null
        translateFieldBar = null
        stickerFieldBar = null
        drawFieldBar = null
        qrFieldBar = null
        vaultFieldBar = null
        val column = KeyboardColumn(ui, space, (POPUP_HEADROOM_DP * d).toInt()) { k.backgroundFill }.also { this.column = it }.apply {
            addView(space, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (POPUP_HEADROOM_DP * d).toInt()))
            addView(monetisation, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(wordArtStrip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // The translate language list sits where the keys are; while the keys type into its search it is hidden (ADR 0052).
            addView(languagesView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // T8.12 (the strip's place, directly above the keys; GONE unless there is a follow-up; see the merge point above):
            followUpStrip?.let { addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
            // The vault panel sits above the keys: a strip over them while it has no login to list, the key area's replacement otherwise.
            addView(vaultView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(area, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(ai, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(hub, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(voiceView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(toolsView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(layoutView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(languageView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            for (v in listOf(calcView, converterView, calendarView, qrView, drawView)) {
                addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            addView(aiToolsView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // Translate takes the key area like the AI tools (ADR 0052), not a strip above the keys.
            addView(translateView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(clipView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // U2.10: last, under the keys or the panel in their place (TalkBack: bar, keys or panel, then the handle row).
            addView(handle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        // The AI panel that was shown (or its typing strip) comes back in the new view as it was.
        aiWorkspace?.takeIf { it.isOpen }?.let { ws ->
            ensureAiPanelViews(ws)
            aiPanelDirty = true
        }
        val root = OverlayStack(ui).apply {
            addView(column)
            addView(overlay)
            inputRoot = this
            stack = this
            onMoved = { position -> shapes.moveFloating(position) }
            applyTheme()
            ai.render()
            refreshViews()
        }
        // Edge-to-edge IME window (targetSdk 35+ on Android 15+): keep the keys clear of the
        // navigation bar (gesture or 3-button, bottom or side) and of landscape cutouts, while the
        // column keeps painting the keyboard background under them. The window's root insets are
        // read (the IME's own decor may consume or never forward them to the input view), and they
        // are zero where the system already shrinks the window above the bar (older releases), so
        // nothing is padded twice. Re-read on every insets dispatch and layout change (rotation,
        // navigation mode, density).
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            applyInsetPadding(v, column, ViewCompat.getRootWindowInsets(v) ?: insets)
            insets
        }
        // Also after every layout of the window (the IME's own navigation-bar strip is added and
        // sized by the system after the input view), only changing the padding when it differs.
        root.viewTreeObserver.addOnGlobalLayoutListener {
            ViewCompat.getRootWindowInsets(root)?.let { applyInsetPadding(root, column, it) }
        }
        styleNavigationBar(k)
        return root
    }

    /**
     * ADR 0044 (ADR 0052: no longer used by any AI surface, which take exactly the key area): the height of the taller
     * non-AI panels (QR, stickers, and the base of Draw): the key area plus a little more, the whole keyboard capped to a
     * share of the window ([KeyboardMetrics.aiPanelHeightPx]). Read on
     * every measure from stable values (the keys' layout height, the bar's fixed height, the inset padding already applied
     * to the column, the display size), never from the panel's own size: one height change per switch, no layout loop.
     */
    private fun aiPanelHeightPx(keys: KeyboardSurface): Int {
        val dm = ui.resources.displayMetrics
        val padding = column?.let { it.paddingTop + it.paddingBottom } ?: 0
        return KeyboardMetrics.aiPanelHeightInWindowPx(
            keys.preferredHeightPx(), dm.density, dm.widthPixels, dm.heightPixels, padding, monetisationStripPx(dm.density),
        )
    }

    /** The height the monetisation strip above the bar takes now (0 when hidden), for the panels' window caps. */
    private fun monetisationStripPx(density: Float): Int =
        if (monetisationBanner?.visibility == View.VISIBLE) (MonetisationBannerView.HEIGHT_DP * density).toInt() else 0

    /** The Draw panel's height: the AI height plus half again the canvas it would hold, capped by the draw window share. */
    /**
     * Back from Draw to the sticker maker that opened it ("Use in sticker", the bar's back arrow or system Back while
     * [drawForSticker]): the Sticker panel reopens straight into the maker's Drawing source, where the session's drawing is
     * the sticker's preview. [stickers.open] runs when the panel opens, then [StickerController.startMake] restores the maker.
     */
    private fun returnToStickerMaker() {
        if (!drawForSticker) return
        drawForSticker = false
        tools.close() // leaves Draw; the panel then stands on the Stickers tab, in the maker
        toolHost.openEmoji()
        controller.emoji.selectTab(EmojiTab.STICKERS)
        stickersOrNull?.startMake(StickerSource.DRAWING)
    }

    private fun drawPanelHeightPx(keys: KeyboardSurface): Int {
        val dm = ui.resources.displayMetrics
        val padding = column?.let { it.paddingTop + it.paddingBottom } ?: 0
        return KeyboardMetrics.drawPanelHeightInWindowPx(
            aiPanelHeightPx(keys), DrawPanelView.CHROME_DP, dm.density, dm.widthPixels, dm.heightPixels, padding,
            monetisationStripPx(dm.density),
        )
    }

    private fun applyInsetPadding(root: View, column: View, insets: WindowInsetsCompat) {
        val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
        val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
        val imeNav = imeNavBarHeight(root)
        // U2.10: the floating card stays inside the system bars, the cutouts and the IME's own navigation strip.
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        (root as? OverlayStack)?.safe = android.graphics.Rect(bars.left, bars.top, bars.right, maxOf(bars.bottom, imeNav))
        // The floating card has no inset padding: it is kept inside the bars instead.
        val p = if (shapes.current.isFloating) InsetPadding.NONE
        else KeyboardInsets.padding(
            intArrayOf(nav.left, nav.top, nav.right, nav.bottom),
            intArrayOf(cut.left, cut.top, cut.right, cut.bottom),
            imeNav,
            root.resources.displayMetrics.density,
        )
        if (column.paddingLeft != p.left || column.paddingRight != p.right || column.paddingBottom != p.bottom) {
            // Posted: changing padding inside a layout pass would be ignored until the next one.
            root.post { column.setPadding(p.left, 0, p.right, p.bottom) }
        }
    }

    /**
     * Height of the navigation-bar strip the system adds to the IME window (Android 13+, the
     * `NavigationBarFrame` with the IME back / switcher buttons), 0 when there is none or it is
     * hidden. Found among the window's own views, outside the input view.
     */
    private fun imeNavBarHeight(root: View): Int {
        val decor = window?.window?.decorView as? ViewGroup ?: return 0
        fun find(g: ViewGroup, depth: Int): Int {
            for (i in 0 until g.childCount) {
                val c = g.getChildAt(i)
                if (c === root || c.visibility != View.VISIBLE) continue
                if (c.javaClass.simpleName == "NavigationBarFrame") return c.height
                if (c is ViewGroup && depth < 3) find(c, depth + 1).let { if (it > 0) return it }
            }
            return 0
        }
        return find(decor, 0)
    }

    /**
     * Navigation bar under the keyboard: its icons follow the keyboard palette (`dark`), and on
     * releases where the bar is not transparent it takes the keyboard background, so the keyboard
     * looks continuous. API 24-25 have no light navigation icons, so a light keyboard keeps the
     * system bar colour there.
     */
    private fun styleNavigationBar(k: KeyboardSurface) {
        val w = window?.window ?: return
        val dark = k.isDark
        try {
            if (Build.VERSION.SDK_INT < 35 && (dark || Build.VERSION.SDK_INT >= 26)) {
                // U2.10: the floating card leaves the navigation bar to the app behind it.
                @Suppress("DEPRECATION")
                w.navigationBarColor = if (stack?.floating == true) android.graphics.Color.TRANSPARENT else k.backgroundFill
            }
            if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars = !dark
        } catch (e: RuntimeException) {
            Log.w(TAG, "navigation bar style skipped: ${e.javaClass.simpleName}")
        }
    }

    /**
     * The app only sees the part of the window below the headroom; the headroom does not take touches.
     *
     * U2.10 floating: the window spans the screen but the app keeps all of it: the content and visible insets are at the
     * window's bottom (zero content inset) and only the card takes touches (a region of its bounds); a touch anywhere else
     * goes to the app. Previews and long-press popups drawn outside the card need no region: they never take a touch of their
     * own (the finger that opened a popup stays with the window that got its down).
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val root = inputRoot ?: return
        val st = stack
        if (st != null && st.floating) {
            if (root.height <= 0) return
            val loc = IntArray(2)
            root.getLocationInWindow(loc)
            val bottom = loc[1] + root.height
            outInsets.contentTopInsets = bottom
            outInsets.visibleTopInsets = bottom
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            val card = st.cardRect()
            card.offset(loc[0], loc[1])
            outInsets.touchableRegion.set(card)
            return
        }
        val room = headroom ?: return
        val loc = IntArray(2)
        room.getLocationInWindow(loc)
        val top = KeyboardInsets.contentTop(root.height, loc[1], room.height) ?: return
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val info = attribute ?: return
        adapter.startSession(
            isTypeNull = info.inputType == InputType.TYPE_NULL,
            initialSelStart = info.initialSelStart,
            initialSelEnd = info.initialSelEnd,
        )
        // The composer starts over: a box the keys type into (an AI box kept on a restart of the same field) keeps its
        // open word as typed text, else the next key would replace that word.
        (controller.emoji.redirect ?: fieldTyping()?.sink)?.finishComposing()
        controller.composer.reset()
        val profile = InputProfile.from(
            info.inputType,
            info.imeOptions,
            hasCustomAction = info.actionLabel != null,
            customActionId = info.actionId,
            // The app's own description of the field (hint, label, name), never its text: tells a real visible password
            // from a field that only turns suggestions off (V2 M1).
            fieldHints = listOfNotNull(info.hintText, info.label, info.fieldName).joinToString(" "),
        )
        controller.startField(profile)
        voice.onFieldStarted(VoiceController.fieldAllowsVoice(profile, info.privateImeOptions), sameField = restarting)
        if (!restarting) voice.onEditorChanged() // T8.12: a new field; the follow-up strip goes away
        tools.close() // a new field: the tools, clipboard and AI tools panels start closed
        if (!restarting) clearInline() // another field's chips never stay
        // The vault panel opens again by itself for the field it was unlocked for, or for the password field that follows
        // a filled login (ADR 0051); nothing is filled without a tap.
        if (vaultCreated && vault.onFieldStarted(vaultEditor(info, profile))) tools.openPasswords()
        aiEmailFirst = profile.allowsAi && AiEmailHints.looksLikeEmailBody(info.packageName, info.inputType, info.hintText)
        // ADR 0052: the same field started again (the app restarted its input) keeps the AI tasks as they are. A new field:
        // the AI tasks and their texts never carry over, a running call is cancelled, and translate starts again from
        // Detect and the app's rule (ADR 0031).
        val aiField = AiFieldIdentity.of(info, profile)
        val sameField = restarting && aiField.provenSameAs(lastAiField)
        lastAiField = aiField
        if (!sameField) {
            discardAi()
            aiToolbar?.onFieldStarted(profile, info.packageName)
            translate?.onFieldStarted(profile, info.packageName)
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        surface?.let { styleNavigationBar(it) }
        checkPackUpdates()
        refreshVoiceInBackground() // a speech service may have been installed or removed
        applyTheme() // the entitlement token may have expired since the last time
        controller.refreshAutoCapital()
        clipHistory.prune()
        // ADR 0052: back to the same field soon after the keyboard was hidden: the AI task that was shown comes back as it was.
        main.removeCallbacks(aiGraceExpiry)
        val resume = aiResume
        aiResume = AiSurface.NONE
        if (resume != AiSurface.NONE && controller.profile.allowsAi) resumeAi(resume) else refreshViews()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        adapter.onSelectionUpdate(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // T8.12: a cursor or selection change that is not an echo of our own edit dismisses the follow-up strip.
        if ((newSelStart != oldSelStart || newSelEnd != oldSelEnd) && !editingOwn && !ownEdits.active()) voice.onEditorChanged()
    }

    /**
     * Back closes the voice picker, then voice typing; it steps out of the emoji search, then out of the panel, before
     * it dismisses the keyboard.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Voice typing is on top of everything (also while it dictates into a panel's field, which stays open).
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && voice.isOpen) {
            if (voice.pickerOpen) voice.closePicker() else voice.backToKeyboard()
            return true
        }
        // The sticker maker: Back leaves typing, then the maker, then a selection, before the panel itself closes.
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && controller.emoji.mode == EmojiMode.STICKERS) {
            val st = stickersOrNull
            if (st != null) {
                if (st.typing != null) controller.commitComposition()
                if (st.back()) return true
            }
        }
        // Draw: Back ends the typing of a text (it is placed), then the panel closes.
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && tools.panel == ToolPanel.DRAW && drawCreated && draw.typing) {
            controller.commitComposition()
            if (draw.back()) return true
        }
        // QR: Back ends the typing of the code's text, then the panel closes.
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && tools.panel == ToolPanel.QR && qrCode.typing) {
            controller.commitComposition()
            qrCode.endTyping()
            refreshViews()
            return true
        }
        // Vault panel: Back ends the typing of the search, then the panel closes.
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && tools.panel == ToolPanel.PASSWORDS && vaultCreated && vault.typing) {
            controller.commitComposition()
            vault.endTyping()
            return true
        }
        // Draw opened from the sticker maker: Back returns to the maker with the drawing (not to the keys).
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && tools.panel == ToolPanel.DRAW && drawForSticker) {
            returnToStickerMaker()
            return true
        }
        // The tools, clipboard and AI tools panels: Back returns to the keys.
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && tools.back()) return true
        // ADR 0052: an AI task in the key area. Back steps out of typing or a list first; at the task's top level it parks
        // the task (nothing is lost) and shows the AI tools it came from, else the keys.
        val tb = aiToolbar
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && tb != null && tb.showing) {
            leaveAiTask()
            return true
        }
        val tr = translate
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && tr != null && tr.isOpen) {
            handleTranslateBack()
            return true
        }
        val ws = aiWorkspace
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && ws != null && ws.isOpen) {
            handleAiBack()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && controller.emoji.back()) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // Keyboard hidden: the editor keeps the composition as plain text; voice typing never listens while hidden.
        val aiShown = shownAiSurface()
        // Text being typed into an AI field (not the host's) goes into that field first, so parking it keeps what was typed.
        if (aiWorkspace?.typing == true || translate?.fieldTyping() != null) controller.commitComposition()
        voice.onKeyboardHidden()
        voice.dismissFollowUp()
        adapter.finishComposition()
        controller.emoji.close()
        controller.onCompositionAbandoned()
        tools.close()
        clearInline()
        drawForSticker = false
        draw.discard() // an unsaved drawing is not kept once the keyboard is hidden
        drawPanel?.let { it.canvasView.session = draw.session; it.release() }
        stickersOrNull?.discard() // what was typed or chosen for a sticker is not kept
        stickerPanel?.release()
        stickerSession = false
        clipHistory.prune()
        // ADR 0052: the AI tasks are kept for a quick return (same field, a couple of minutes), their requests cancelled;
        // when the input session itself ends they are dropped now.
        if (finishingInput) {
            discardAi()
        } else {
            main.removeCallbacks(aiGraceExpiry)
            val shown = aiShown
            aiToolbar?.onKeyboardHidden()
            aiWorkspace?.onKeyboardHidden()
            translate?.let {
                it.onKeyboardHidden()
                it.park()
            }
            aiResume = if (shown != AiSurface.NONE && liveAiTools().isNotEmpty()) shown else AiSurface.NONE
            if (liveAiTools().isNotEmpty()) main.postDelayed(aiGraceExpiry, AI_GRACE_MS) else discardAi()
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        voice.cancel()
        adapter.finishComposition()
        controller.onCompositionAbandoned()
        userDictionary.saveSoon()
        super.onFinishInput()
    }

    /**
     * U2.10: the floating card or the docked keyboard, as the shape in force says. Floating: the column becomes the card (no
     * headroom, no inset padding), the stack spans the window and places it, the rows are [FloatingGeometry.ROW_FACTOR] of
     * their height and the handle row shows. Only views change: what is typed (composition, candidates) stays.
     */
    private fun applyFloating() {
        val shape = shapes.current
        val on = shape.isFloating
        val col = column ?: return
        val st = stack ?: return
        surface?.heightFactor = if (on) FloatingGeometry.ROW_FACTOR else 1f
        handleRow?.visibility = if (on) View.VISIBLE else View.GONE
        st.position = shape.floating
        if (col.floating == on && st.floating == on) return
        col.floating = on
        st.floating = on
        // The inset padding (none while floating) and the card's bounds follow at once.
        ViewCompat.getRootWindowInsets(st)?.let { applyInsetPadding(st, col, it) }
        if (on) col.setPadding(0, 0, 0, 0)
        surface?.let { styleNavigationBar(it) }
    }

    private fun refreshViews() {
        // Dictation into a field that left the screen (Done, Back, the panel closed, a language list) stops (ADR 0038).
        voiceHost.target?.let { t ->
            if (voice.isOpen && !fieldOnScreen(t.buffer)) {
                voice.cancel() // renders again
                return
            }
        }
        // The one bar (mode pill, AI entry, candidates, settings gear) is always shown so the keyboard
        // keeps one height; candidates and the DRAFT tag only where the strip applies (phonetic, not passwords).
        // AI panels (ADR 0031): a panel takes the key area at the same height; while one of its fields is typed into, the
        // keys are back and the field strip takes the bar's place (like Word Art).
        val ws = aiWorkspace
        // Quick actions: the working/review/failed panels take the key area in the keyboard's place.
        val aiQuickOpen = aiToolbar?.showing == true
        val aiPanelShown = ws?.showsPanel == true && aiPanelView != null
        val chatShown = aiPanelShown && ws?.screen == AiScreen.CHAT
        val aiTyping = ws?.typing == true && aiFieldBar != null
        val tr = translate
        val translateOpen = tr != null && tr.isOpen
        val picker = if (tr != null && translateOpen) tr.picker else TranslatePicker.NONE
        val picking = picker != TranslatePicker.NONE
        val searchingLanguages = picking && tr?.searching == true
        val translateTyping = translateOpen && !picking && tr?.typing == true
        val translateStrip = translateTyping || searchingLanguages
        val translateShown = translateOpen && !picking && !translateTyping
        // Emoji panel (ADR 0028, U2.5): one panel with three tabs. It takes the key area, or (search, Word Art's text, the
        // sticker maker's texts) the keys are back with a strip in the bar's place.
        val mode = controller.emoji.mode
        val inSearch = mode == EmojiMode.SEARCH
        val inWordArtTyping = mode == EmojiMode.WORD_ART_TYPING
        val inTabs = mode == EmojiMode.PANEL || mode == EmojiMode.STICKERS || mode == EmojiMode.WORD_ART
        // T8.7: the sticker maker's text or caption is typed with the keys back and its strip in the bar's place.
        val stickerTyping = mode == EmojiMode.STICKERS && stickersOrNull?.typing != null
        // T8.15: so is the text of a drawing.
        val drawTyping = tools.panel == ToolPanel.DRAW && drawCreated && draw.typing
        // And so is the QR code's text.
        val qrTyping = tools.panel == ToolPanel.QR && qrCode.typing
        // And so is the vault panel's search.
        val vaultTyping = tools.panel == ToolPanel.PASSWORDS && vaultCreated && vault.typing
        // The vault panel with no login to list is a strip over the keys: the keys stay, so a password can be typed by hand.
        val vaultStrip = tools.panel == ToolPanel.PASSWORDS && (!vaultCreated || vault.state.keepsKeys)
        strip?.let {
            it.visibility = View.VISIBLE
            // While an AI field is typed into the bar is hidden; its candidates would also close the AI row.
            val candidates = controller.showCandidateStrip && !aiTyping && !translateStrip && !stickerTyping && !drawTyping && !qrTyping && !vaultTyping
            it.show(
                if (candidates) controller.candidates else emptyList(),
                autocorrect = if (candidates) controller.autocorrectIndex else -1,
            )
            // U1.1: after a consonant of the two-key Fidel layout the bar shows that consonant's forms; Arabic mirrors the slots.
            val fidelBar = !aiTyping && !translateStrip && !stickerTyping && !drawTyping && !qrTyping && !vaultTyping
            it.rtl = controller.candidatesRtl
            it.showFidelForms(if (fidelBar) controller.fidelBarForms() else emptyList(), controller.fidelBarCurrentOrder())
        }
        // Voice typing (ADR 0029): its panel takes the key area at the same height; the bar's mic shows its state.
        val voiceOpen = voice.isOpen
        strip?.micShown = voice.micVisible
        strip?.micActive = voiceOpen
        voicePanel?.visibility = if (voiceOpen) View.VISIBLE else View.GONE
        if (voiceOpen) voicePanel?.render()
        // Tools, clipboard and AI tools panels (ADR 0035, 0041): they take the key area too; the bar shows a back arrow and
        // their title.
        val toolPanel = tools.panel
        toolsPanel?.visibility = if (toolPanel == ToolPanel.TOOLS) View.VISIBLE else View.GONE
        clipPanel?.visibility = if (toolPanel == ToolPanel.CLIPBOARD) View.VISIBLE else View.GONE
        aiToolsPanel?.visibility = if (toolPanel == ToolPanel.AI) View.VISIBLE else View.GONE
        layoutPanel?.visibility = if (toolPanel == ToolPanel.LAYOUT) View.VISIBLE else View.GONE
        languageSheet?.visibility = if (toolPanel == ToolPanel.LANGUAGE) View.VISIBLE else View.GONE
        calcPanel?.visibility = if (toolPanel == ToolPanel.CALCULATOR) View.VISIBLE else View.GONE
        converterPanel?.visibility = if (toolPanel == ToolPanel.CONVERTER) View.VISIBLE else View.GONE
        calendarPanel?.visibility = if (toolPanel == ToolPanel.CALENDAR) View.VISIBLE else View.GONE
        qrPanel?.visibility = if (toolPanel == ToolPanel.QR && !qrTyping) View.VISIBLE else View.GONE
        vaultPanel?.visibility = if (toolPanel == ToolPanel.PASSWORDS && !vaultTyping) View.VISIBLE else View.GONE
        setSecureWindow(toolPanel == ToolPanel.PASSWORDS)
        drawPanel?.let {
            val was = it.visibility == View.VISIBLE
            val show = toolPanel == ToolPanel.DRAW && !drawTyping
            it.visibility = if (show) View.VISIBLE else View.GONE
            if (show && !was && seenToolPanel == ToolPanel.DRAW) it.render() // back from typing: the text typed is on the canvas
        }
        if (toolPanel != seenToolPanel) {
            val leavingPanel = seenToolPanel
            // Before anything clear() or close() triggers: those fire the controllers' onChanged, which re-enters
            // this method — it must not see the old panel as still shown, or the closing would recurse without end.
            seenToolPanel = toolPanel
            if (leavingPanel == ToolPanel.QR) {
                if (qrCode.typing) controller.onCompositionAbandoned()
                qrCode.clear() // the text a code was made from is not kept
            }
            if (leavingPanel == ToolPanel.PASSWORDS && vaultCreated) {
                if (vault.typing) controller.onCompositionAbandoned()
                vault.close() // the labels and the search are dropped
            }
            if (leavingPanel == ToolPanel.DRAW) {
                drawPanel?.release() // bitmaps and thumbnails are freed with the panel
                if (drawCreated && draw.typing) controller.onCompositionAbandoned()
                if (drawCreated) draw.close() // a text being typed is dropped; the drawing stays
                drawForSticker = false // left anywhere but through "Use in sticker" or Back, which clear it themselves
            }
            val rise = 8f * resources.displayMetrics.density
            when (toolPanel) {
                ToolPanel.TOOLS -> toolsPanel?.let { it.render(); Motion.reveal(it, fromYPx = rise) }
                ToolPanel.LAYOUT -> layoutPanel?.let { it.render(); Motion.reveal(it, fromYPx = rise) }
                ToolPanel.LANGUAGE -> languageSheet?.let { it.render(); it.resetScroll(); Motion.reveal(it, fromYPx = rise) }
                ToolPanel.CALCULATOR -> calcPanel?.let { it.render(); Motion.reveal(it, fromYPx = rise) }
                ToolPanel.CONVERTER -> converterPanel?.let {
                    if (tools.converterOnCurrency) unitConverter.selectMode(ConverterMode.CURRENCY)
                    else if (unitConverter.mode == ConverterMode.CURRENCY) unitConverter.selectMode(ConverterMode.LENGTH)
                    it.render()
                    Motion.reveal(it, fromYPx = rise)
                }
                ToolPanel.CALENDAR -> calendarPanel?.let { dateConverter.useToday(); it.render(); Motion.reveal(it, fromYPx = rise) }
                ToolPanel.QR -> qrPanel?.let { it.render(); Motion.reveal(it, fromYPx = rise) }
                ToolPanel.DRAW -> drawPanel?.let { it.render(); Motion.reveal(it, fromYPx = rise) }
                ToolPanel.AI -> aiToolsPanel?.let {
                    // The user opened the AI tools: the cached plan state is rendered at once; a throttled background
                    // refresh may update it (ADR 0007 D40, as the AI row did). No text is read or sent.
                    aiToolbar?.onToolbarOpened()
                    it.resetScroll() // a fresh open starts at the top; re-renders keep the position
                    if (!maybeStartAutoGuest()) it.render()
                    Motion.reveal(it, fromYPx = rise)
                    it.announceOpened()
                }
                ToolPanel.CLIPBOARD -> clipPanel?.let {
                    clipCurrent = clipSource.currentText() // the user opened the panel: the current clip is read now
                    it.render()
                    Motion.reveal(it, fromYPx = rise)
                }
                ToolPanel.PASSWORDS -> vaultPanel?.let {
                    val field = vaultHost.currentEditor()
                    if (field == null) {
                        tools.close()
                    } else {
                        vault.open(field)
                        Motion.reveal(it, fromYPx = rise)
                    }
                }
                ToolPanel.NONE -> Unit
            }
        }
        // Translate (ADR 0037, 0052): its panel takes the key area; a language list takes it too. Typing into the box or into
        // a list's search brings the keys back under a compact strip in the bar's place, with the panel or list hidden, so
        // the keyboard keeps the typing keyboard's height.
        translatePanel?.let {
            val was = it.visibility == View.VISIBLE
            it.visibility = if (translateShown) View.VISIBLE else View.GONE
            if (translateShown && (translateDirty || !was)) {
                it.render()
                if (!was && seenTranslatePicker == TranslatePicker.NONE) it.reveal()
            } else if (!translateShown && translate?.let { tr -> tr.isOpen || tr.parked } != true) {
                it.clear() // closed or discarded while hidden: the result views of the dropped texts go too
            }
        }
        translateLanguages?.let {
            val show = picking && !searchingLanguages
            val was = it.visibility == View.VISIBLE
            it.visibility = if (show) View.VISIBLE else View.GONE
            if (show && (picker != seenTranslatePicker || translateDirty || !was)) it.render()
        }
        if (translateStrip) ensureTranslateFieldBar()
        translateFieldBar?.let {
            it.visibility = if (translateStrip) View.VISIBLE else View.GONE
            if (translateStrip) {
                it.render()
                it.micShown = voice.micVisible && !searchingLanguages
                it.micActive = !searchingLanguages && dictatingInto(tr?.input?.buffer)
            }
        }
        seenTranslatePicker = picker
        translateDirty = false
        if (toolPanel != ToolPanel.CALCULATOR) strip?.panelDetail = null
        strip?.panelTitle = when {
            toolPanel == ToolPanel.TOOLS -> ui.getString(R.string.tools_title)
            toolPanel == ToolPanel.CLIPBOARD -> ui.getString(R.string.tool_clipboard)
            toolPanel == ToolPanel.AI -> ui.getString(R.string.top_bar_write_with_ai)
            toolPanel == ToolPanel.LAYOUT -> ui.getString(R.string.layout_panel_title, LanguageCatalog.displayName(controller.language))
            toolPanel == ToolPanel.LANGUAGE -> ui.getString(R.string.lang_sheet_title)
            toolPanel == ToolPanel.CALCULATOR -> ui.getString(R.string.tool_calculator)
            toolPanel == ToolPanel.CONVERTER -> ui.getString(if (tools.converterOnCurrency) R.string.tool_currency else R.string.tool_unit_converter)
            toolPanel == ToolPanel.CALENDAR -> ui.getString(R.string.tool_calendar)
            toolPanel == ToolPanel.QR -> ui.getString(R.string.tool_qr)
            toolPanel == ToolPanel.DRAW -> ui.getString(R.string.tool_draw)
            toolPanel == ToolPanel.PASSWORDS -> ui.getString(R.string.tool_password_manager)
            picker == TranslatePicker.SOURCE -> ui.getString(R.string.translate_from_title)
            picker == TranslatePicker.DESTINATION -> ui.getString(R.string.translate_into_title)
            else -> null
        }
        strip?.panelAction = if (toolPanel == ToolPanel.LANGUAGE) ui.getString(R.string.lang_sheet_manage) else null
        syncActiveTools()
        bar?.sync() // the field's shortcuts (clipboard, emoji, voice) follow the field and the settings
        surface?.visibility = if ((inTabs && !stickerTyping) || voiceOpen || aiPanelShown || aiQuickOpen || (toolPanel != ToolPanel.NONE && !drawTyping && !qrTyping && !vaultTyping && !vaultStrip) || (picking && !searchingLanguages) || translateShown) View.GONE else View.VISIBLE
        // U2.9: a panel takes the whole key area, keys and one-handed rail, at full width; the keys come back in their shape.
        keyArea?.let {
            it.visibility = surface?.visibility ?: View.GONE
            it.shape = shapes.current
        }
        applyFloating()
        // T8.12: the follow-up strip sits above the keys and gives way to whatever panel hides them.
        syncFollowUpTimer()
        followUpStrip?.let {
            val show = voice.followUp != null && surface?.visibility == View.VISIBLE
            it.visibility = if (show) View.VISIBLE else View.GONE
            if (show) followUpRender?.invoke()
        }
        emojiHub?.let {
            it.visibility = if (inTabs && !stickerTyping) View.VISIBLE else View.GONE
            if (it.visibility == View.VISIBLE) it.sync()
        }
        val barShown = !(inSearch || inWordArtTyping || aiTyping || translateStrip || stickerTyping || drawTyping || qrTyping || vaultTyping)
        bar?.visibility = if (barShown) View.VISIBLE else View.GONE
        // Inline autofill chips (ADR 0051): in the bar's middle while it shows the keys' bar, not while a word is composed
        // (its candidates take the middle) or while a panel holds the key area or the bar.
        val panelHolds = toolPanel != ToolPanel.NONE || inTabs || voiceOpen || aiPanelShown || aiQuickOpen || translateOpen
        val composingWord = (controller.showCandidateStrip && controller.candidates.isNotEmpty()) || controller.fidelBarForms().isNotEmpty()
        bar?.showInline(inlineState.visible(panelOpen = panelHolds, composing = composingWord, barShown = barShown), voice.micVisible)
        // Directly above the tools bar, and only while that bar itself is present. No network is started here:
        // this renders the latest backend snapshot (kept fresh by sync, toolbar actions and purchase completion).
        monetisationBanner?.bind(if (barShown && monetisationAllowed()) aiToolbar?.availability else null)
        if (drawTyping) ensureDrawFieldBar()
        drawFieldBar?.let {
            it.visibility = if (drawTyping) View.VISIBLE else View.GONE
            if (drawTyping) {
                it.render()
                it.micShown = voice.micVisible
                it.micActive = dictatingInto(draw.textField.buffer)
            }
        }
        if (stickerTyping) ensureStickerFieldBar()
        stickerFieldBar?.let {
            it.visibility = if (stickerTyping) View.VISIBLE else View.GONE
            if (stickerTyping) {
                it.render()
                it.micShown = voice.micVisible
                it.micActive = dictatingInto(stickersOrNull?.typingField?.buffer)
            }
        }
        if (vaultTyping) ensureVaultFieldBar()
        vaultFieldBar?.let {
            it.visibility = if (vaultTyping) View.VISIBLE else View.GONE
            if (vaultTyping) it.render()
        }
        if (qrTyping) ensureQrFieldBar()
        qrFieldBar?.let {
            it.visibility = if (qrTyping) View.VISIBLE else View.GONE
            if (qrTyping) {
                it.render()
                it.micShown = voice.micVisible
                it.micActive = dictatingInto(qrCode.sourceField.buffer)
            }
        }
        aiFieldBar?.let {
            it.visibility = if (aiTyping) View.VISIBLE else View.GONE
            if (aiTyping) {
                it.render()
                it.micShown = voice.micVisible
                it.micActive = dictatingInto(ws?.typingField?.buffer)
            }
        }
        aiPanelView?.let {
            val shown = aiPanelShown && !chatShown
            val was = it.visibility == View.VISIBLE
            it.visibility = if (shown) View.VISIBLE else View.GONE
            if (shown && (aiPanelDirty || !was)) {
                it.render()
                if (!was) Motion.reveal(it, fromYPx = 8f * resources.displayMetrics.density) // instant with "Remove animations"
            }
        }
        chatPanelView?.let {
            val was = it.visibility == View.VISIBLE
            it.visibility = if (chatShown) View.VISIBLE else View.GONE
            if (chatShown && (aiPanelDirty || !was)) {
                it.render()
                if (!was) Motion.reveal(it, fromYPx = 8f * resources.displayMetrics.density)
            }
        }
        if (aiPanelShown) aiPanelDirty = false
        // The Detect source of the translation direction follows the keyboard language.
        if (aiShownLanguage != controller.language) {
            aiShownLanguage = controller.language
            translate?.onKeyboardLanguageChanged()
        }
        emojiSearch?.visibility = if (inSearch) View.VISIBLE else View.GONE
        wordArtBar?.visibility = if (inWordArtTyping) View.VISIBLE else View.GONE
        if (mode != seenEmojiMode) {
            val from = seenEmojiMode
            seenEmojiMode = mode // before anything below fires an onChanged that comes back here
            // A fresh opening starts the grid at its top (on whichever tab the panel opens); a tab shown again, or back from the
            // search, keeps its place.
            if (from == EmojiMode.CLOSED && inTabs) emojiPanel?.onOpened()
            when (mode) {
                EmojiMode.PANEL -> if (from != EmojiMode.CLOSED) emojiPanel?.onShownAgain()
                EmojiMode.STICKERS -> stickerPanel?.let {
                    if (!stickerSession) {
                        stickerSession = true
                        aiToolbar?.onToolbarOpened() // the plan state behind the packs' locks (throttled, sends no text)
                        stickers.open()
                        it.render()
                    } else {
                        it.onShown()
                    }
                }
                EmojiMode.CLOSED -> endStickerSession()
                else -> Unit
            }
        }
        if (stickerSession && mode == EmojiMode.STICKERS) {
            // Back from typing a maker text: the text typed shows in the preview.
            if (seenStickerTyping && !stickerTyping) stickerPanel?.render()
        }
        seenStickerTyping = stickerTyping
        if (mode == EmojiMode.PANEL) emojiPanel?.refresh()
        if (inSearch) emojiSearch?.render()
        if (mode == EmojiMode.WORD_ART) wordArtPanel?.refresh()
        if (inWordArtTyping) wordArtBar?.let {
            it.render()
            it.micShown = voice.micVisible
            it.micActive = dictatingInto(controller.emoji.wordArt.buffer)
        }
        surface?.onLayoutChanged()
    }

    /**
     * The panel closed (or the keyboard was hidden): the Stickers tab's thumbnails are freed and what was typed or chosen for a
     * sticker is dropped; the maker's choices stay on a trip to Draw ([drawForSticker]).
     */
    private fun endStickerSession() {
        if (!stickerSession) return
        stickerSession = false
        stickerPanel?.release()
        if (stickersOrNull?.typing != null) controller.onCompositionAbandoned()
        stickersOrNull?.close(keepMaker = drawForSticker)
    }

    /** A sticker found by the search strip: inserted like a tap on the Stickers tab; where the plan locks the packs, the pack opens instead. */
    private fun insertStickerHit(hit: StickerHit) {
        val st = stickersOrNull ?: return
        if (st.locked()) {
            // The pack's own page says why it is locked and has "See plans".
            controller.emoji.closeSearch()
            st.selectTab(hit.pack)
            return
        }
        st.insert(StickerRef.Pack(hit.pack, hit.sticker.id), ui.getString(R.string.sticker_insert_description), ui.getString(R.string.sticker_share_title))
    }

    /** The monetisation strip is offered in this field and orientation ([MonetisationBannerView.allowedIn]). */
    private fun monetisationAllowed(): Boolean = MonetisationBannerView.allowedIn(
        controller.profile,
        landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
    )

    /**
     * The shortcuts drawn active: their panel is open (emoji, an AI task or the quick actions' result, translate). The AI
     * entry carries a dot while a task holds a kept session that is not shown (ADR 0052).
     */
    private fun syncActiveTools() {
        val mode = controller.emoji.mode
        val ws = aiWorkspace
        val aiShown = ws?.isOpen == true || aiToolbar?.showing == true || tools.panel == ToolPanel.AI
        strip?.setActiveTools(
            buildSet {
                if (mode != EmojiMode.CLOSED) add(Tool.EMOJI)
                if (aiShown) add(Tool.AI)
                if (translate?.isOpen == true) add(Tool.TRANSLATE)
            },
        )
        strip?.setKeptTools(
            buildSet {
                if (!aiShown && liveAiTools().isNotEmpty()) add(Tool.AI)
                if (translate?.let { it.hasSession && !it.isOpen } == true) add(Tool.TRANSLATE)
            },
        )
    }

    companion object {
        private const val TAG = "QalIme"

        /** Intent extra on the launch intent of the companion app: the [AiLink] name to show. */
        const val EXTRA_OPEN_LINK = "com.qalsmartkeyboard.OPEN_LINK"
        private const val POPUP_HEADROOM_DP = 190f

        /** ADR 0052: how long the AI tasks' texts are kept after the keyboard is hidden (same field) before they are dropped. */
        private const val AI_GRACE_MS = 2L * 60_000

        /** Characters read before the cursor to space dictated text (never stored). */
        private const val VOICE_CONTEXT_CHARS = 4

        /** T8.12: a dictation follow-up strip goes away after this long without a change or tap (ADR 0049 D2). */
        private const val FOLLOW_UP_TIMEOUT_MS = 20_000L
    }
}
