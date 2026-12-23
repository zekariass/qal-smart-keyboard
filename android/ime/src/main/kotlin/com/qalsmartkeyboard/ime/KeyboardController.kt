package com.qalsmartkeyboard.ime

import com.qalsmartkeyboard.ime.emoji.EmojiController
import com.qalsmartkeyboard.ime.emoji.EmojiExecutor
import com.qalsmartkeyboard.ime.emoji.EmojiHost
import com.qalsmartkeyboard.ime.emoji.EmojiLoader
import com.qalsmartkeyboard.ime.emoji.EmojiStore
import com.qalsmartkeyboard.ime.userdict.WordLearner
import com.qalsmartkeyboard.ime.userdict.WordLearningSink

enum class ShiftState { OFF, ONCE, LOCKED }

/**
 * A text field outside the host editor that the keys type into: a field of an AI panel (ADR 0031), with the same
 * redirect as the emoji search and Word Art. Nothing typed there reaches the host field or the personal dictionary.
 */
interface FieldTyping {
    val sink: TextSink

    /** Enter adds a line break (multi-line fields) instead of ending the typing. */
    val newlineOnEnter: Boolean

    /** Typing ends (Enter on a one-line field, the emoji key): the open composition was already committed into [sink]. */
    fun done()

    /**
     * Enter on a one-line field ([newlineOnEnter] false), after the open composition was committed into [sink]. Ends the
     * typing by default; the translate box (ADR 0037) translates instead.
     */
    fun submit() = done()
}

/**
 * Keyboard state machine: current page, shift, language and layout, candidates and key handling.
 * Every key goes through the [composer] (the Rust core once loaded) and the resulting update through
 * the [TextSink]. Contains no View code and never logs or stores typed text (rule N2).
 *
 * Switching (A1.4, SD 7.1): the globe taps to the next enabled language and long-presses to open the language & typing
 * sheet (U1.2, [onLanguageSheet], [languageRows]); the space bar long-press picks a language; the ABC key toggles
 * between Latin passthrough and the language's last native layout. am/ti also have writing modes
 * (Fidel, Phonetic, English = ABC; [writingModeOptions]), chosen on the sheet's mode chip ([selectInputMode]) and
 * remembered per language. Every switch first commits the open composition as it is, so no text is lost or typed twice.
 */
class KeyboardController(
    private val sink: TextSink,
    /** The languages the user enabled, in switching order (A1.5's settings store supplies this). */
    private val languages: EnabledLanguages = DefaultEnabledLanguages,
    /** Remembered layouts, numeral style, haptics, key height (A1.5). */
    val prefs: ModePreferences = InMemoryModePreferences(),
    /** Where learned and explicitly added words go (A1.8). */
    private val dictionary: WordLearningSink = WordLearningSink.None,
    /** Emoji panel (ADR 0028): its local recents store, its lazy data loader (null: no panel) and where it loads. */
    emojiStore: EmojiStore = EmojiStore.None,
    emojiLoader: EmojiLoader? = null,
    emojiExecutor: EmojiExecutor = EmojiExecutor.Inline,
    /** Puts text on the clipboard for Word Art's Copy (the service owns the ClipboardManager); false: not possible. */
    private val clipboard: (String) -> Boolean = { false },
    private val onChanged: () -> Unit,
) {
    private val learner = WordLearner(dictionary)

    /**
     * The emoji panel. While it is searching, the composer's output goes to its query instead of the host field
     * ([apply]), and nothing typed there is learned.
     */
    val emoji: EmojiController = EmojiController(
        object : EmojiHost {
            override fun commitComposition() = send(ComposerKey.Commit)
            override fun resetComposition() {
                composer.reset()
                learner.reset()
                candidates = emptyList()
                composing = false
                pendingSeries = null
            }
            override fun commitToField(text: String) {
                sink.apply(ComposerUpdate(commit = text))
                learner.reset() // an emoji ends the word
            }
            override val language: String get() = this@KeyboardController.language
            override fun selectedText(): String? = sink.selectedText()
            override fun copyToClipboard(text: String): Boolean = clipboard(text)
        },
        emojiStore, emojiLoader, emojiExecutor,
    ) { onChanged() }

    /** While it answers a [FieldTyping], the keys type into that AI panel field instead of the host (set by the service). */
    var fieldTyping: () -> FieldTyping? = { null }

    var profile: InputProfile = InputProfile.DEFAULT
        private set
    var page: Page = Page.LETTERS
        private set
    var shift: ShiftState = ShiftState.OFF
        private set

    /** The engine. Replaced once by the service when the core and its packs are loaded. */
    var composer: Composer = PassthroughComposer()
        set(value) {
            field = value
            gridCache.clear()
            orderRows.clear()
            pendingSeries = null
            cachedLayout = null
            sentOptions = null
            applyMode()
            onChanged()
        }

    /**
     * Swaps the engine behind the keys while the keyboard may be in use (a pack reload, A2.3). An open composition is
     * first committed by the old composer, so the next key cannot overwrite it.
     */
    fun replaceComposer(next: Composer) {
        if (composing) commitComposition()
        composer.reset()
        composer = next
    }

    /** The language being typed (first run: the first enabled language). */
    var language: String = languages.enabled().firstOrNull() ?: "en"
        private set

    /** The layout the user picked inside [language]; ABC is the one-tap toggle (am/ti: the English writing mode). */
    private var kind: LayoutKind = startKind(language)

    /** The user switched language or layout in this keyboard session (the first settings load then leaves the choice alone). */
    private var userSwitched = false

    /**
     * The layout a language opens on before its data is known: the saved writing mode (am/ti), else
     * the last native layout, else the language's input-mode setting, else its first native layout.
     */
    private fun startKind(lang: String): LayoutKind =
        prefs.writingMode(lang) ?: prefs.lastNative(lang) ?: prefs.preferredKind(lang)
            ?: LanguageCatalog.nativeKinds(lang).firstOrNull() ?: LayoutKind.ABC

    /** The layout a switch to [lang] lands on: its saved writing mode if usable, else its last native layout. */
    private fun landingKind(lang: String): LayoutKind =
        prefs.writingMode(lang)?.takeIf { it == LayoutKind.ABC || composer.supports(TypingMode(lang, it)) }
            ?: nativeToReturnTo(lang) ?: LayoutKind.ABC

    /**
     * The user's mode, falling back to ABC while its data is not loaded (before the core is ready,
     * or when a pack was rejected). Fields that must stay Latin use [effectiveMode].
     */
    val mode: TypingMode
        get() = TypingMode(language, kind).let { if (composer.supports(it)) it else TypingMode.abc(language) }

    /** The mode in force for the current field: transliteration is never forced (SD 6.2, 7). */
    val effectiveMode: TypingMode
        get() = if (profile.allowsTransliteration) mode else TypingMode.abc(language)

    /** Candidates of the last update, for the strip. */
    var candidates: List<Suggestion> = emptyList()
        private set

    /** Index in [candidates] of the correction a Space will apply (ADR 0039; the strip marks it), or -1. */
    var autocorrectIndex: Int = -1
        private set

    /** The strip's left and right slots are mirrored (Arabic is written right to left, ADR 0039). */
    val candidatesRtl: Boolean
        get() = effectiveMode.kind == LayoutKind.ARABIC

    /** A composition (e.g. a pending Fidel consonant) is open: the vowel-order keys are live. */
    var composing: Boolean = false
        private set(value) {
            field = value
            if (!value) composingShown = ""
        }

    /** The text the composition shows in the field now (what a Backspace takes a character from); empty when none is open. */
    private var composingShown: String = ""

    /**
     * U5.7: the character a Backspace pressed now removes, for TalkBack to say ("Deleted ቀ"); null when there is none or when
     * it must not be said. Never in a password field (a spoken secret would be heard by anyone near), a field without a text model, or a keyboard text box that keeps its own text. Read from the open composition,
     * else from one character before the cursor; the caller asks only while an accessibility service is on, and the
     * character is spoken, never logged or stored (N2).
     */
    fun charBeforeBackspace(): String? {
        if (profile.kind == FieldKind.PASSWORD || profile.noTextModel || profile.ambiguousPassword) return null
        if (emoji.redirect != null || fieldTyping() != null) return null
        val text = if (composingShown.isNotEmpty()) composingShown else sink.textAroundCursor(GRAPHEME_TAIL, 0)?.first.orEmpty()
        if (text.isEmpty()) return null
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(text)
        val end = it.last()
        val start = it.previous()
        if (start == java.text.BreakIterator.DONE || start >= end) return null
        return text.substring(start, end).takeIf { g -> g.isNotBlank() || g == " " }
    }

    /**
     * The consonant family (`FidelKey.series_id`) whose default form is the pending composition of the
     * two-key Fidel layout, or null. It drives the vowel-order row and the selected-consonant highlight.
     */
    var pendingSeries: String? = null
        private set

    private val orderRows = HashMap<String, FidelOrderRow?>()

    private fun orderRow(): FidelOrderRow? {
        val lang = effectiveMode.language
        return if (orderRows.containsKey(lang)) orderRows[lang] else (grid(lang)?.let { FidelOrderRow(it) }).also { orderRows[lang] = it }
    }

    /** The face of the vowel-order [key] in the current state (family forms while a consonant is pending, else neutral). */
    fun orderFace(key: Key): OrderFace =
        orderRow()?.face(pendingSeries, key.order) ?: OrderFace(key.order, key.label, active = false)

    /**
     * The forms of the pending consonant's family for the bar's Fidel row (U1.1); empty while no consonant is pending.
     * Derived from the same [FidelOrderRow] as the vowel-order keys.
     */
    fun fidelBarForms(): List<OrderFace> = pendingSeries?.let { orderRow()?.forms(it) } ?: emptyList()

    /** The order of the form shown as the composition right now (highlighted in the bar's Fidel row), or -1. */
    fun fidelBarCurrentOrder(): Int = if (pendingSeries != null) orderRow()?.defaultOrder ?: -1 else -1

    /**
     * A form of the bar's Fidel row was tapped: the same as the vowel-order key of that [order] (the core commits the
     * pending consonant's form of that order). Ignored while no consonant is pending or the family has no such order.
     */
    fun chooseFidelOrder(order: Int) {
        val series = pendingSeries ?: return
        if (orderRow()?.face(series, order)?.active == true) send(ComposerKey.FidelVowel(order))
    }

    /** [key] is the consonant key of the pending family (drawn highlighted, spoken as selected). */
    fun isSelectedConsonant(key: Key): Boolean = key.kind == KeyKind.FIDEL_CONSONANT && key.text == pendingSeries

    /** Key press previews apply: the setting is on and the field is not a password field (never echo what is typed there). */
    val keyPreviewsActive: Boolean
        get() = prefs.keyPreviewEnabled && profile.kind != FieldKind.PASSWORD

    /**
     * The strip is shown where the language offers suggestions (am/ti Phonetic, Afaan Oromoo Qubee: [LanguageCatalog.offersSuggestions]),
     * never in password fields, and not when the user turned the language's suggestions off.
     */
    val showCandidateStrip: Boolean
        get() = LanguageCatalog.offersSuggestions(effectiveMode) && profile.kind != FieldKind.PASSWORD && prefs.showCandidates(language)

    /**
     * What the composer may predict in this field (ADR 0039). Suggestions where the strip applies and the field allows
     * them (never passwords, e-mail, URLs, `NO_SUGGESTIONS`); next-word predictions and autocorrection only while the keys
     * type into the host field (not the emoji search or an AI panel field), autocorrection per the language's setting and
     * never in name, address or filter fields.
     */
    private fun predictionSettings(): PredictionSettings {
        val m = effectiveMode
        val suggestions = showCandidateStrip && profile.suggestionsAllowed
        if (!suggestions) return PredictionSettings.OFF
        val host = emoji.redirect == null && fieldTyping() == null
        return PredictionSettings(
            suggestions = true,
            nextWord = host && prefs.nextWordPredictions,
            autocorrect = host && profile.autoCorrectAllowed && prefs.autocorrect(m.language),
        )
    }

    private var sentOptions: PredictionSettings? = null

    /** Tells the composer the field's prediction options when they changed (cheap: compared before the call). */
    private fun syncPredictionOptions() {
        val o = predictionSettings()
        if (o != sentOptions) {
            sentOptions = o
            composer.setPredictionOptions(o)
        }
    }

    /**
     * Gives the composer the text around the cursor after a move it did not see (field start, mode switch, a tap in the
     * text), so the strip predicts the next word there (ADR 0039). Never in fields without suggestions (passwords).
     */
    private fun refreshCursorContext() {
        syncPredictionOptions()
        if (sentOptions?.suggestions != true || emoji.redirect != null || fieldTyping() != null) return
        val (before, after) = sink.textAroundCursor(CONTEXT_BEFORE, CONTEXT_AFTER) ?: return
        apply(composer.setCursorContext(before, after))
    }

    /** The active profile or layout is DRAFT data (not yet verified by native speakers). */
    val candidatesAreDraft: Boolean
        get() = composer.isDraft(effectiveMode)

    // The values below are read on every key (the bar and the keys re-check them): each is rebuilt only when what it
    // is derived from changes.
    private class Spoken(val mode: TypingMode, val latin: LatinLayout, val labels: KeyboardLabels, val text: String)

    private class ModeOptions(val composer: Composer, val language: String, val allowed: Boolean, val list: List<LayoutKind>)

    private class LayoutChoices(val composer: Composer, val mode: TypingMode, val several: Boolean)

    private class Available(val composer: Composer, val enabled: List<String>, val list: List<String>)

    private var spoken: Spoken? = null
    private var modeOptions: ModeOptions? = null
    private var layoutChoices: LayoutChoices? = null
    private var available: Available? = null

    /** Spoken form of the current language and layout, announced to accessibility services on a switch. */
    val modeDescription: String
        get() {
            val m = effectiveMode
            val latin = prefs.latinLayout(m.language)
            val labels = KeyboardLabels.current
            spoken?.takeIf { it.mode == m && it.latin == latin && it.labels === labels }?.let { return it.text }
            val text = LanguageCatalog.spokenModeDescription(m, latin)
            spoken = Spoken(m, latin, labels, text)
            return text
        }

    /**
     * The writing modes the selector offers in this field (am/ti: Fidel, Phonetic, English; only
     * those whose data is loaded). Empty = no selector: om/en, fields that stay Latin (password,
     * email, ...) and while the core is loading.
     */
    val writingModeOptions: List<LayoutKind>
        get() {
            val allowed = profile.allowsTransliteration
            modeOptions?.takeIf { it.composer === composer && it.language == language && it.allowed == allowed }?.let { return it.list }
            val all = if (!allowed) {
                emptyList()
            } else {
                LanguageCatalog.writingModes(language).filter { it == LayoutKind.ABC || composer.supports(TypingMode(language, it)) }
            }
            val list = if (all.size >= 2) all else emptyList()
            modeOptions = ModeOptions(composer, language, allowed, list)
            return list
        }

    /** The Layout panel has something to choose between here ([layoutOptions] has two or more entries). */
    val hasLayoutChoices: Boolean
        get() {
            val m = effectiveMode
            layoutChoices?.takeIf { it.composer === composer && it.mode == m }?.let { return it.several }
            val several = layoutOptions().size >= 2
            layoutChoices = LayoutChoices(composer, m, several)
            return several
        }

    /** The active writing mode (what the selector shows as selected). */
    val writingMode: LayoutKind
        get() = effectiveMode.kind

    /** The mode indicator for the space bar (SD 7.1), e.g. `አማ · ABC→አ`. */
    val indicator: String
        get() {
            val m = effectiveMode
            return LanguageCatalog.indicator(m, if (m.isAbc) nativeToReturnTo() else null, prefs.latinLayout(m.language))
        }

    /**
     * The settings changed (A1.5): drop cached layouts, and if the current language was disabled
     * move to the first available one. Safe to call at any time.
     */
    private var settled = false

    /** The UI language's labels were (re)loaded ([KeyboardLabels]): key descriptions and the space bar are built again. */
    fun onLabelsChanged() {
        cachedLayout = null
    }

    fun onPreferencesChanged() {
        cachedLayout = null
        val all = availableLanguages()
        val first = languages.enabled().firstOrNull()
        // The first settings load decides the starting language and its saved writing mode (the
        // controller may have been built from the defaults); later edits only move away from a disabled one,
        // or apply a layout the user picked in the app for the current language (ADR 0044).
        val firstLoad = !settled && !userSwitched
        val moveToFirst = firstLoad && first != null && first != language
        settled = true
        if (moveToFirst && first != null) {
            send(ComposerKey.Commit)
            language = first
            kind = startKind(first)
            afterSwitch()
        } else if (all.isNotEmpty() && language !in all && language !in languages.enabled()) {
            send(ComposerKey.Commit)
            language = all.first()
            kind = landingKind(language)
            afterSwitch()
        } else if (firstLoad && startKind(language) != kind) {
            send(ComposerKey.Commit)
            kind = startKind(language)
            afterSwitch()
        } else if (pickedInApp()) {
            send(ComposerKey.Commit)
            kind = startKind(language)
            afterSwitch()
        }
        settingsStarts[language] = startKind(language)
        sentOptions = null // the prediction settings may have changed
        syncPredictionOptions()
        onChanged()
    }

    private val gridCache = HashMap<String, FidelGrid?>()

    private fun grid(lang: String): FidelGrid? =
        if (gridCache.containsKey(lang)) gridCache[lang] else composer.fidelGrid(lang).also { gridCache[lang] = it }

    /** A phone held sideways ([KeyboardMetrics.isShortLandscape]): the letter layouts leave out the number row. */
    var compactHeight: () -> Boolean = { false }

    private data class LayoutKey(
        val page: Page, val profile: InputProfile, val mode: TypingMode, val langs: List<String>,
        val ethiopicNumerals: Boolean, val heightScale: Float,
        val latin: LatinLayout, val fidel: FidelVariant, val numberRow: Boolean, val numeralsFlipped: Boolean,
    )

    /**
     * U1.4: the ፩፪ key of the Amharic / Tigrinya symbols pages was pressed: their digit row types the opposite of the
     * numeral style setting (Ethiopic numerals with Western hints, or the other way round). Kept while the keyboard
     * stays in the field; the next field starts as the setting says.
     */
    var numeralsFlipped: Boolean = false
        private set


    private var cachedLayout: Pair<LayoutKey, KeyboardLayout>? = null

    val layout: KeyboardLayout
        get() {
            val m = effectiveMode
            val latin = prefs.latinLayout(m.language)
            val fidel = prefs.fidelVariant(m.language)
            val numberRow = prefs.numberRow && !compactHeight()
            val key = LayoutKey(page, profile, m, availableLanguages(), prefs.ethiopicNumerals, prefs.keyHeightScale, latin, fidel, numberRow, numeralsFlipped)
            cachedLayout?.takeIf { it.first == key }?.let { return it.second }
            val hints = if (m.kind == LayoutKind.PHONETIC) composer.phoneticHints(m.language) else null
            val grid = grid(m.language)?.let { KeyLayouts.apply(it, fidel) }
            val ctx = LayoutContext(
                m, grid, indicator, languagePicker(), prefs.ethiopicNumerals, hints,
                latinLayout = latin, numberRow = numberRow, numeralsFlipped = numeralsFlipped,
            )
            val base = Layouts.forPage(page, profile, ctx)
            val scaled = KeyboardLayout(base.page, base.rows, base.rowHeightDp * prefs.keyHeightScale)
            return scaled.also { cachedLayout = key to it }
        }

    fun startField(newProfile: InputProfile) {
        emoji.close()
        profile = newProfile
        page = Layouts.startPage(newProfile)
        numeralsFlipped = false
        shift = ShiftState.OFF
        applyMode()
        refreshAutoCapital()
        onChanged()
    }

    /** Commits the open composition as typed (the AI toolbar needs final text in the editor before it reads it). */
    fun commitComposition() {
        send(ComposerKey.Commit)
        onChanged()
    }

    /**
     * Voice typing (ADR 0029): commits recognised [text] to the field, after finishing the open composition as typed.
     * The text goes straight to the sink, never through the composer or the word learner: dictated words are not
     * learned into the personal dictionary (privacy, and recognition errors would poison it), and they end the word.
     */
    fun commitVoiceText(text: String) {
        send(ComposerKey.Commit)
        if (text.isNotEmpty()) sink.apply(ComposerUpdate(commit = text))
        learner.reset()
        refreshAutoCapital()
        onChanged()
    }

    /**
     * The clipboard panel (ADR 0035): pastes [text] into the field like dictated text, after finishing the open
     * composition as typed; pasted words are not learned into the personal dictionary.
     */
    fun pasteText(text: String) = commitVoiceText(text)

    /** The field's auto-capitalisation would capitalise a letter at the cursor now (voice typing capitalises English there). */
    fun wantsCapitalAtCursor(): Boolean = profile.capsFlags != 0 && sink.wantsAutoCapital(profile.capsFlags)

    /**
     * A value from the password vault went into the field outside the keys ([SecretCommitter], ADR 0051): the word
     * learner forgets the open word and the word before it, the candidates go, and no text around the cursor is read for
     * predictions, so the value is never learned or suggested from.
     */
    fun onSecretCommitted() {
        composer.reset()
        learner.reset()
        candidates = emptyList()
        autocorrectIndex = -1
        composing = false
        pendingSeries = null
        refreshAutoCapital()
        onChanged()
    }

    /** The composition was given up (field change, cursor moved, keyboard hidden). */
    fun onCompositionAbandoned() {
        composer.reset()
        learner.reset()
        candidates = emptyList()
        autocorrectIndex = -1
        composing = false
        pendingSeries = null
        refreshCursorContext()
        refreshAutoCapital()
        onChanged()
    }

    fun refreshAutoCapital() {
        if (shift == ShiftState.LOCKED || page != Page.LETTERS) return
        // Phonetic schemes give capitals their own meaning (SERA-style), so only Latin passthrough
        // layouts (ABC, Qubee, English) auto-capitalise.
        val m = effectiveMode
        val wants = m.kind.latin && !m.phonetic && profile.capsFlags != 0 && emoji.redirect == null && fieldTyping() == null &&
            sink.wantsAutoCapital(profile.capsFlags)
        shift = if (wants) ShiftState.ONCE else ShiftState.OFF
    }

    /** T8.12: a key or a candidate edited the field through the composer (the host dismisses the dictation strip). */
    var onTyped: () -> Unit = {}

    fun onKey(key: Key) {
        when (key.kind) {
            KeyKind.CHAR -> {
                if (key.isSpacer) return
                val upper = shift != ShiftState.OFF && page == Page.LETTERS
                send(ComposerKey.Text(if (upper) key.text.uppercase() else key.text))
                if (shift == ShiftState.ONCE) shift = ShiftState.OFF
                refreshAutoCapital()
            }
            KeyKind.FIDEL_CONSONANT -> {
                send(ComposerKey.FidelConsonant(key.text))
                // The core now shows this family's default form as the composition; an unknown id leaves none open.
                pendingSeries = if (composing) key.text else null
            }
            KeyKind.FIDEL_VOWEL -> if (pendingSeries != null && orderFace(key).active) send(ComposerKey.FidelVowel(key.order))
            KeyKind.SPACE -> { send(ComposerKey.Space); refreshAutoCapital() }
            KeyKind.BACKSPACE -> { send(ComposerKey.Backspace); refreshAutoCapital() }
            KeyKind.ENTER -> if (fieldTyping() != null) {
                val f = fieldTyping()
                if (f != null && f.newlineOnEnter) send(ComposerKey.Enter) else { send(ComposerKey.Commit); f?.submit() }
            } else if (emoji.typingWordArt) { send(ComposerKey.Commit); emoji.endWordArtTyping() } else if (emoji.searching) send(ComposerKey.Commit) else {
                when (val a = profile.enterAction) {
                    EnterAction.Newline -> send(ComposerKey.Enter)
                    EnterAction.EnterKey -> { send(ComposerKey.Commit); sink.sendEnterKey() }
                    is EnterAction.Editor -> { send(ComposerKey.Commit); sink.performEditorAction(a.actionId) }
                }
                refreshAutoCapital()
            }
            KeyKind.SHIFT -> shift = when (shift) {
                ShiftState.OFF -> ShiftState.ONCE
                ShiftState.ONCE -> ShiftState.LOCKED
                ShiftState.LOCKED -> ShiftState.OFF
            }
            KeyKind.EMOJI -> pressEmojiKey()
            KeyKind.GLOBE -> { nextLanguage(); return }
            KeyKind.ABC_TOGGLE -> { toggleAbc(); return }
            KeyKind.TO_SYMBOLS -> page = Page.SYMBOLS
            KeyKind.TO_SYMBOLS_2 -> page = Page.SYMBOLS_2
            KeyKind.TO_LETTERS -> { page = Page.LETTERS; refreshAutoCapital() }
            KeyKind.NUMERAL_TOGGLE -> numeralsFlipped = !numeralsFlipped
        }
        onChanged()
    }

    /**
     * The emoji action (a dedicated emoji key, or the comma's long-press): while an AI panel field is
     * typed it ends the typing, while the search or Word Art's field is open it closes them, else the
     * panel opens (in fields that allow emoji).
     */
    private fun pressEmojiKey() {
        if (fieldTyping() != null) { send(ComposerKey.Commit); fieldTyping()?.done() }
        else if (emoji.searching) emoji.closeSearch()
        else if (emoji.typingWordArt) emoji.endWordArtTyping()
        else emoji.open(profile.allowsEmoji)
    }

    /** A tap on candidate [index] of the strip. */
    fun selectCandidate(index: Int) {
        if (index !in candidates.indices) return
        syncPredictionOptions()
        apply(composer.selectCandidate(index))
        refreshAutoCapital()
        onChanged()
    }

    /**
     * Long-press on candidate [index]: adds its text to the personal dictionary of the current
     * language (A1.8). False (nothing added) in fields that do not learn, or if the text is not an
     * acceptable word of the language.
     */
    fun addCandidateToDictionary(index: Int): Boolean {
        val text = candidates.getOrNull(index)?.text ?: return false
        val m = effectiveMode
        if (!profile.learnsWords || !WordLearner.isLearnable(m.language, text)) return false
        return dictionary.add(m.language, text)
    }

    // ------------------------------------------------------------------ language and layout switching

    /** Enabled languages that have at least one layout whose data is loaded, in switching order. */
    fun availableLanguages(): List<String> {
        val enabled = languages.enabled()
        available?.takeIf { it.composer === composer && it.enabled == enabled }?.let { return it.list }
        val list = enabled.filter { l -> LanguageCatalog.nativeKinds(l).any { composer.supports(TypingMode(l, it)) } }
        available = Available(composer, enabled.toList(), list)
        return list
    }

    /** The space-bar language picker: one entry per available language. */
    fun languagePicker(): List<PopupItem> = availableLanguages().map {
        PopupItem(
            LanguageCatalog.displayName(it),
            language = it,
            description = KeyboardLabels.current.pickerSwitchTo.format(LanguageCatalog.spokenName(it)),
            selected = it == language,
        )
    }

    private fun nativeToReturnTo(lang: String = language): LayoutKind? =
        prefs.lastNative(lang)?.takeIf { composer.supports(TypingMode(lang, it)) }
            ?: prefs.preferredKind(lang)?.takeIf { composer.supports(TypingMode(lang, it)) }
            ?: LanguageCatalog.nativeKinds(lang).firstOrNull { composer.supports(TypingMode(lang, it)) }

    /** Ends the open composition (committed as it is) before the mode changes: nothing is lost or typed twice. */
    private fun finishComposition() {
        send(ComposerKey.Commit)
    }

    private fun setKind(newKind: LayoutKind) {
        val stored = startKind(language)
        kind = newKind
        userSwitched = true
        if (newKind != LayoutKind.ABC) prefs.setLastNative(language, newKind)
        // am/ti remember the selected writing mode, English (ABC) included; om keeps ABC temporary.
        if (newKind in LanguageCatalog.writingModes(language)) prefs.setWritingMode(language, newKind)
        if (stored != newKind) {
            ownWrites += language to newKind // its echo is ours, not a pick in the app
            if (ownWrites.size > 8) ownWrites.removeAt(0)
        }
    }

    /** The layout the settings gave each language when the keyboard last looked ([pickedInApp]). */
    private val settingsStarts = HashMap<String, LayoutKind>()

    /** Layouts this keyboard saved itself ([setKind]) whose settings echo has not been seen yet. */
    private val ownWrites = ArrayList<Pair<String, LayoutKind>>()

    /**
     * ADR 0044: the settings now give the current language another layout than at the last change, and it is neither the
     * one in force nor the echo of a switch made on this keyboard: the user picked it in the app (the language page or
     * onboarding, `KeyboardSettings.withLanguageMode`), so the keyboard follows at once instead of at the next restart.
     */
    private fun pickedInApp(): Boolean {
        val now = startKind(language)
        val own = ownWrites.indexOf(language to now)
        if (own >= 0) {
            repeat(own + 1) { ownWrites.removeAt(0) }
            return false
        }
        val before = settingsStarts[language] ?: return false
        return before != now && now != kind
    }

    private fun afterSwitch() {
        emoji.onLanguageChanged()
        page = Page.LETTERS
        shift = ShiftState.OFF
        applyMode()
        refreshAutoCapital()
    }

    /** Switches to [lang] (a no-op if it is not available), landing on its saved writing mode or last native layout. */
    fun switchLanguage(lang: String) {
        if (!profile.allowsTransliteration || lang == language || lang !in availableLanguages()) return
        finishComposition()
        language = lang
        userSwitched = true
        kind = landingKind(lang)
        settingsStarts[lang] = startKind(lang)
        afterSwitch()
        onChanged()
    }

    /** Globe tap: the next available language. */
    fun nextLanguage() {
        val all = availableLanguages()
        if (all.isEmpty()) return
        switchLanguage(all[(all.indexOf(language) + 1) % all.size])
    }

    /**
     * Cycles the current language's layouts (SD 7.1), ending on ABC (not in Arabic, ADR 0034). The globe's long press did
     * this until U1.2; it now opens the language & typing sheet ([onLanguageSheet]).
     */
    fun cycleLayout() {
        if (!profile.allowsTransliteration) return
        val abc = if (LanguageCatalog.hasAbcLayout(language)) listOf(LayoutKind.ABC) else emptyList()
        val kinds = LanguageCatalog.nativeKinds(language).filter { composer.supports(TypingMode(language, it)) } + abc
        if (kinds.size < 2) return
        finishComposition()
        setKind(kinds[(kinds.indexOf(mode.kind) + 1) % kinds.size])
        afterSwitch()
        onChanged()
    }

    /**
     * The writing-mode selector picked [newKind] (am/ti). The open composition is committed first;
     * the choice is remembered for the language. A mode that is not offered is ignored.
     */
    fun selectWritingMode(newKind: LayoutKind) {
        if (newKind !in writingModeOptions || newKind == mode.kind) return
        finishComposition()
        setKind(newKind)
        afterSwitch()
        onChanged()
    }

    /**
     * One-tap ABC toggle (SD 7.1): passthrough <-> the language's last native layout. In am/ti this is
     * the English writing mode and back to the last of Fidel/Phonetic.
     */
    fun toggleAbc() {
        if (!profile.allowsTransliteration) return
        if (!mode.isAbc && !LanguageCatalog.hasAbcLayout(language)) return // Arabic has no ABC layout (ADR 0034)
        if (mode.isAbc) {
            val back = nativeToReturnTo() ?: return
            finishComposition()
            setKind(back)
        } else {
            finishComposition()
            setKind(LayoutKind.ABC)
        }
        afterSwitch()
        onChanged()
    }

    /**
     * The key layouts the Layout panel offers for the current language and writing mode (ADR 0043): the Fidel grid's
     * variants while Fidel is typed (when the layout pack allows both), else the Latin arrangements (every Latin
     * layout: Phonetic, Qubee, English, ABC). Empty for Arabic: it has one layout.
     */
    fun layoutOptions(): List<LayoutOption> {
        val m = effectiveMode
        return when {
            m.kind == LayoutKind.FIDEL -> {
                val current = prefs.fidelVariant(m.language)
                KeyLayouts.fidelVariants(grid(m.language)).map { LayoutOption(KeyLayoutChoice.Fidel(it), it == current) }
            }
            m.kind.latin && KeyLayouts.hasLatinLayouts(m.language) -> {
                val current = prefs.latinLayout(m.language)
                LatinLayout.entries.map { LayoutOption(KeyLayoutChoice.Latin(it), it == current) }
            }
            else -> emptyList()
        }
    }

    /**
     * The Layout panel picked [choice] (ADR 0043): it is saved for the language and the keys are rebuilt at once. An open
     * composition is committed as it stands first (as on a writing-mode switch), so the field text is never lost or
     * typed twice. A choice the panel does not offer now (a stale tap) is ignored; the current one changes nothing.
     */
    fun selectLayout(choice: KeyLayoutChoice) {
        val option = layoutOptions().firstOrNull { it.choice == choice } ?: return
        if (option.selected) return
        finishComposition()
        when (choice) {
            is KeyLayoutChoice.Latin -> prefs.setLatinLayout(language, choice.layout)
            is KeyLayoutChoice.Fidel -> prefs.setFidelVariant(language, choice.variant)
        }
        cachedLayout = null
        page = Page.LETTERS
        shift = ShiftState.OFF
        applyMode()
        refreshAutoCapital()
        onChanged()
    }

    /**
     * The Layout & size panel's number-row switch (U2.8): saved through the settings store (the value Keys & layout writes),
     * the keys are rebuilt at once. An open composition is left as it is: only the key rows change.
     */
    fun setNumberRow(on: Boolean) {
        if (prefs.numberRow == on) return
        prefs.setNumberRow(on)
        cachedLayout = null
        onChanged()
    }

    /** The Layout & size panel's key-height slider (U2.8), in percent: saved like the app's slider, the keys resize at once. */
    fun setKeyHeightPercent(percent: Int) {
        val before = prefs.keyHeightScale
        prefs.setKeyHeightPercent(percent)
        if (prefs.keyHeightScale == before) return
        cachedLayout = null
        onChanged()
    }

    /** A long-press action key was held: the globe opens the language & typing sheet (U1.2), the comma the emoji panel. */
    fun onLongPress(key: Key) {
        when (key.longAction) {
            LongAction.LANGUAGE_SHEET -> onLanguageSheet()
            LongAction.EMOJI -> { pressEmojiKey(); onChanged() }
            null -> {}
        }
    }

    /** A popup choice was picked: a language of the picker, or text committed as typed. */
    fun onPopupSelected(item: PopupItem) {
        val lang = item.language
        if (lang != null) {
            switchLanguage(lang)
            return
        }
        send(ComposerKey.Text(item.text))
        refreshAutoCapital()
        onChanged()
    }

    // ------------------------------------------------------------------ the language & typing sheet (U1.2)

    /** The globe was long-pressed: the host opens the language & typing sheet in place of the keys. */
    var onLanguageSheet: () -> Unit = {}

    /** The sheet can open here: a field where languages can be switched (the globe's fields), with a language loaded. */
    val languageSheetOffered: Boolean
        get() = profile.allowsTransliteration && availableLanguages().isNotEmpty()

    /**
     * The sheet's rows: one per available language in switching order, the one being typed marked current. Read when the
     * sheet renders, never on the key path.
     */
    fun languageRows(): List<LanguageRow> = availableLanguages().map { l ->
        LanguageRow(l, l == language, inputMode(l), inputModes(l), prefs.latinLayout(l), prefs.autocorrect(l))
    }

    /**
     * The input modes the chip of [lang]'s row offers. am/ti: Phonetic, the Fidel grid (once per way of typing it the
     * layout pack allows: two-key and long-press) and English (ABC). Other languages: the layouts [cycleLayout] goes
     * through, i.e. the native layout and the temporary ABC (om: Qubee and ABC; en: QWERTY and ABC; Arabic has none).
     * Only those whose data is loaded. Empty (no chip) in fields that stay Latin and when fewer than two are available.
     */
    fun inputModes(lang: String): List<InputModeChoice> {
        if (!profile.allowsTransliteration) return emptyList()
        if (!LanguageCatalog.isEthiopic(lang)) {
            val abc = if (LanguageCatalog.hasAbcLayout(lang)) listOf(InputModeChoice(LayoutKind.ABC)) else emptyList()
            val list = LanguageCatalog.nativeKinds(lang).filter { composer.supports(TypingMode(lang, it)) }.map { InputModeChoice(it) } + abc
            return if (list.size >= 2) list else emptyList()
        }
        val list = ArrayList<InputModeChoice>(4)
        for (k in LanguageCatalog.writingModes(lang)) {
            if (k != LayoutKind.ABC && !composer.supports(TypingMode(lang, k))) continue
            val variants = if (k == LayoutKind.FIDEL) KeyLayouts.fidelVariants(grid(lang)) else emptyList()
            if (variants.isEmpty()) list += InputModeChoice(k) else variants.forEach { list += InputModeChoice(k, it) }
        }
        return if (list.size >= 2) list else emptyList()
    }

    /**
     * How [lang] types now: the mode in force for the current language, else the one a switch to it lands on (its saved
     * writing mode or last native layout). The Fidel grid names its way of typing when the pack offers two.
     */
    fun inputMode(lang: String): InputModeChoice {
        val kind = if (lang == language) effectiveMode.kind else landingKind(lang)
        val variant = if (kind == LayoutKind.FIDEL && KeyLayouts.fidelVariants(grid(lang)).isNotEmpty()) prefs.fidelVariant(lang) else null
        return InputModeChoice(kind, variant)
    }

    /**
     * The sheet's chip picked [choice] for [lang]. For the current language this is a writing-mode switch: the open
     * composition is committed as it stands (a pending Fidel consonant becomes its default form, a phonetic word its
     * transliteration), then the mode and the Fidel way of typing are saved and the composer starts afresh in the new
     * mode ([afterSwitch]), exactly like [selectWritingMode] and [selectLayout]. For another am/ti language only its saved
     * choice changes; a switch to it lands there. The other languages' ABC is temporary (never saved, as with
     * [cycleLayout]), so their chip first switches to the language ([switchLanguage]) and then applies the layout there.
     * A choice the chip does not offer, or the one in force, is ignored.
     */
    fun selectInputMode(lang: String, choice: InputModeChoice) {
        if (choice !in inputModes(lang) || choice == inputMode(lang)) return
        if (lang != language && !LanguageCatalog.isEthiopic(lang)) {
            switchLanguage(lang)
            if (lang != language || choice == inputMode(lang)) return
        }
        if (lang != language) {
            choice.variant?.let { prefs.setFidelVariant(lang, it) }
            if (choice.kind != LayoutKind.ABC) prefs.setLastNative(lang, choice.kind)
            prefs.setWritingMode(lang, choice.kind)
            onChanged()
            return
        }
        finishComposition()
        choice.variant?.let { prefs.setFidelVariant(lang, it) }
        if (choice.kind != mode.kind) setKind(choice.kind)
        cachedLayout = null
        afterSwitch()
        onChanged()
    }

    /**
     * A tap on [lang]'s mode chip: the next of its [inputModes], in order (am/ti: after English comes Phonetic again).
     * The other languages go through [cycleLayout] itself (native layout ⇄ ABC), after a switch to the language when it is
     * not the current one.
     */
    fun cycleInputMode(lang: String) {
        val modes = inputModes(lang)
        if (modes.isEmpty()) return
        if (!LanguageCatalog.isEthiopic(lang)) {
            if (lang != language) switchLanguage(lang)
            if (lang == language) cycleLayout()
            return
        }
        selectInputMode(lang, modes[(modes.indexOf(inputMode(lang)) + 1) % modes.size])
    }

    private fun applyMode() {
        learner.reset()
        candidates = emptyList()
        autocorrectIndex = -1
        composing = false
        pendingSeries = null
        val m = effectiveMode
        if (!composer.setMode(m)) composer.setMode(TypingMode.abc(m.language))
        refreshCursorContext()
    }

    private fun send(key: ComposerKey) {
        syncPredictionOptions()
        apply(composer.onKey(key))
    }

    private fun apply(update: ComposerUpdate) {
        // While the emoji search or the Word Art text field is open the keys type into it, not into the host field, and nothing is learned.
        // An AI panel field (ADR 0031) takes the keys the same way.
        val redirect = emoji.redirect ?: fieldTyping()?.sink
        val searching = redirect != null
        (redirect ?: sink).apply(update)
        onTyped()
        val m = effectiveMode
        // A Latin word typed in ABC is not an Amharic or Tigrinya word (SD 7.4: learn per language and script). Languages
        // without a core dictionary (Arabic, ADR 0034) learn nothing: no word would ever be suggested back.
        val learns = profile.learnsWords && prefs.learnWords && LanguageCatalog.learnsWords(m.language) && !(m.isAbc && LanguageCatalog.isEthiopic(m.language))
        learner.observe(update, m.language, !searching && learns)
        candidates = update.candidates
        autocorrectIndex = update.autocorrectIndex.takeIf { it in update.candidates.indices } ?: -1
        composing = update.composing.isNotEmpty()
        composingShown = update.composing
        // Anything that commits or cancels the composition (space, another consonant's commit, backspace, an order key,
        // a mode switch) ends the family selection; the consonant branch of [onKey] sets it again.
        if (!composing) pendingSeries = null
    }

    private companion object {
        /** Text read around the cursor for the word context (ADR 0039): a tail before it, one character after. */
        const val CONTEXT_BEFORE = 96
        const val CONTEXT_AFTER = 1

        /** UTF-16 units read before the cursor to find the last character (a Fidel syllable with a flag or ZWJ sequence fits). */
        const val GRAPHEME_TAIL = 16
    }
}
