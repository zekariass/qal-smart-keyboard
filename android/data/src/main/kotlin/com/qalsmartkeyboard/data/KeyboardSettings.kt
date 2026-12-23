package com.qalsmartkeyboard.data

/** Input modes of a typing language; names match the contract's `InputMode` enum (SD 7.1, 10.2). */
enum class InputMode { DIRECT_SCRIPT_LAYOUT, PHONETIC_LATIN_TO_NATIVE, LATIN_PASSTHROUGH }

/** Contract `TypingLanguage.conversionTrigger`. Stored and synced; the engine applies it in a later step. */
enum class ConversionTrigger { LIVE_COMPOSING, WORD_BOUNDARY, MANUAL }

/** Contract `TypingLanguage.unknownTokenBehavior`. Stored and synced; the engine applies it in a later step. */
enum class UnknownTokenBehavior { PRESERVE_LATIN, SUGGEST_ONLY }

/**
 * Contract preferences `numeralStyle`. It only affects Amharic and Tigrinya typed natively (Fidel or Phonetic, ADR 0043):
 * ETHIOPIC = the digit keys type ፩…፱ and ፲ (Western digits on long-press), WESTERN = they type 1…0. Number, phone and
 * date fields, English (ABC) and the other languages always type Western digits.
 */
enum class NumeralStyle { WESTERN, ETHIOPIC }

/**
 * Keyboard theme ids. The contract's `keyboardTheme` is a free string (max 40) and carries the id of a theme from
 * the IME's catalogue (`classic_light`, `midnight`, ...). `:data` does not know the catalogue (the IME depends on it,
 * not the other way round): it only keeps ids well formed and migrates the old enum names. The IME resolves an id it
 * does not know to the system theme.
 */
object ThemeIds {
    /** Follows the device's dark mode (Classic Light / Classic Dark). The default. */
    const val SYSTEM = "system"
    const val CLASSIC_LIGHT = "classic_light"
    const val CLASSIC_DARK = "classic_dark"

    const val MAX_LENGTH = 40
    private val WELL_FORMED = Regex("[a-z][a-z0-9_]{0,${MAX_LENGTH - 1}}")

    /** Old `ThemeMode` names (SYSTEM, LIGHT, DARK) become ids; a malformed value becomes [SYSTEM]. */
    fun normalize(raw: String?): String = when {
        raw == null -> SYSTEM
        raw == "SYSTEM" -> SYSTEM
        raw == "LIGHT" -> CLASSIC_LIGHT
        raw == "DARK" -> CLASSIC_DARK
        WELL_FORMED.matches(raw) -> raw
        else -> SYSTEM
    }
}

/** Language-pack release channel (A2.3); names match the contract's `ReleaseChannel`. STABLE unless a tester opts in. */
enum class PackChannel { STABLE, BETA, INTERNAL }

/** Static facts about the typing languages (SD 7.1, ADR 0034) that validation needs. */
object LanguageRules {
    /** Typing languages in their default order: the four launch languages, then Arabic (ADR 0034). */
    val KNOWN: List<String> = listOf("am", "ti", "om", "en", "ar")

    /**
     * Languages a user turns on themselves (ADR 0034): off on first run, and appended switched off to an existing
     * user's list (by [KeyboardSettings.sanitized]). The launch languages start on.
     */
    val OPT_IN: Set<String> = setOf("ar")

    fun isKnown(code: String) = code in KNOWN

    /**
     * Allowed modes; the first is the default (am/ti: phonetic QWERTY, Fidel one globe long-press away; ADR 0007).
     * Arabic has one mode, its letter layout. The contract stores it as LATIN_PASSTHROUGH, the name it gives every
     * mode that commits keys as they are (the backend allows only that for a non-Ge'ez language); the keyboard's
     * Arabic layout is chosen by the language, not by this value.
     */
    fun allowedModes(code: String): List<InputMode> = when (code) {
        "am", "ti" -> listOf(InputMode.PHONETIC_LATIN_TO_NATIVE, InputMode.DIRECT_SCRIPT_LAYOUT, InputMode.LATIN_PASSTHROUGH)
        "om", "en", "ar" -> listOf(InputMode.LATIN_PASSTHROUGH)
        else -> emptyList()
    }

    fun defaultMode(code: String): InputMode = allowedModes(code).firstOrNull() ?: InputMode.LATIN_PASSTHROUGH

    /**
     * Languages whose single layout suggests words while typing (ADR 0039): Afaan Oromoo (Qubee) and English (dictionary
     * words), Arabic (the user's own words). Their suggestion strip is switched by the same per-language
     * [TypingLanguageSetting.showTransliterationCandidates] as phonetic am/ti.
     */
    fun hasWordSuggestions(code: String) = code == "om" || code == "en" || code == "ar"
}

/**
 * One entry of the user's ordered typing-language list. Maps 1:1 to the contract's `TypingLanguage`
 * (`/me/typing-languages`, SD 10.2): [languageCode], [enabled], [inputMode],
 * [transliterationProfileCode], [conversionTrigger], [showTransliterationCandidates],
 * [unknownTokenBehavior]. `sortOrder` is the list position (see [KeyboardSettings.toSyncItems]) and
 * `isPrimary` the first enabled entry.
 *
 * A null [transliterationProfileCode] means "the newest active profile of this language".
 */
data class TypingLanguageSetting(
    val languageCode: String,
    val enabled: Boolean = true,
    val inputMode: InputMode = LanguageRules.defaultMode(languageCode),
    val transliterationProfileCode: String? = null,
    val conversionTrigger: ConversionTrigger = ConversionTrigger.LIVE_COMPOSING,
    val showTransliterationCandidates: Boolean = true,
    val unknownTokenBehavior: UnknownTokenBehavior = UnknownTokenBehavior.PRESERVE_LATIN,
)

/** Contract-shaped view of one language for the future A2.x sync (no JSON here). */
data class TypingLanguageSyncItem(
    val languageCode: String,
    val enabled: Boolean,
    val isPrimary: Boolean,
    val sortOrder: Int,
    val inputMode: InputMode,
    val transliterationProfileCode: String?,
    val conversionTrigger: ConversionTrigger,
    val showTransliterationCandidates: Boolean,
    val unknownTokenBehavior: UnknownTokenBehavior,
)

/**
 * All local keyboard settings. Always valid when built through [sanitized] (the repository does).
 * [languages] holds every known language, enabled or not, in the user's order, so a disabled
 * language keeps its place.
 */
data class KeyboardSettings(
    val languages: List<TypingLanguageSetting> = defaultLanguages(),
    /**
     * The style the user last picked; only in force when [numeralStyleChosen] (see [effectiveNumeralStyle]). Synced. On the
     * am/ti native layouts (ADR 0044) WESTERN = Western digits on the keys, Ethiopic numerals on long-press; ETHIOPIC = the
     * other way round.
     */
    val numeralStyle: NumeralStyle = NumeralStyle.WESTERN,
    /**
     * ADR 0043: the user picked [numeralStyle] themselves (the settings page, or another device through sync). Until then the
     * keyboard uses [DEFAULT_NUMERAL_STYLE]. Device-local. ADR 0044: files written before this key count as not chosen (a
     * stored ETHIOPIC there meant "Ethiopic on long-press", which is today's WESTERN default).
     */
    val numeralStyleChosen: Boolean = false,
    /** Id of the chosen keyboard theme ([ThemeIds]); stored under `theme`, synced as `keyboardTheme`. */
    val theme: String = ThemeIds.SYSTEM,
    /**
     * The user's own theme colors for the `custom` theme id, as the IME's opaque spec string (`v1,` plus four
     * lowercase 8-digit hex colors: background top and bottom, key fill, accent). `:data` only keeps it well
     * formed; the IME turns it into a theme. Empty = never customized. Device-local, not synced: another device
     * that receives the `custom` id through sync without a spec falls back to the system theme.
     */
    val customTheme: String = "",
    /** Contract `hapticsEnabled`. */
    val hapticsEnabled: Boolean = true,
    /** Key press preview bubble above the pressed key (never shown in password fields). Device-local. */
    val keyPreviewEnabled: Boolean = true,
    /** Key height as a percentage of the default row height. */
    val keyHeightPercent: Int = KEY_HEIGHT_DEFAULT,
    /** Last-used native layout per language, as the IME's `LayoutKind` name (the IME interprets it). */
    val lastModes: Map<String, String> = emptyMap(),
    /**
     * The writing mode the user last selected per language (am/ti: Fidel, Phonetic or English), as the
     * IME's `LayoutKind` name (`ABC` is the English writing mode). Unlike [lastModes] it may be `ABC`,
     * so the keyboard reopens in the mode the user left. A missing entry (settings saved before this
     * field existed) falls back to [lastModes], then to the language's input mode. Device-local.
     */
    val writingModes: Map<String, String> = emptyMap(),
    /** A2.3: allow language-pack updates on a metered connection. Default off (SD: Wi-Fi-only by default). Local only. */
    val packUpdatesOnMobileData: Boolean = false,
    /** A2.3: channel asked of `GET /language-resources`. Local only. */
    val packChannel: PackChannel = PackChannel.STABLE,
    /**
     * ADR 0024 (ADR 0007 D47): send content-free crash reports. On by default because reports carry no typed text;
     * the privacy dashboard turns it off. Local only, not synced, and "Reset to defaults" keeps it.
     */
    val crashReports: Boolean = true,
    /** Emoji panel: recently used emoji, newest first (at most [EMOJI_RECENT_MAX]). Device-local: never synced, never logged. */
    val recentEmoji: List<String> = emptyList(),
    /** Emoji panel: the skin-tone form last chosen per base emoji (base to variant). Device-local. */
    val emojiTones: Map<String, String> = emptyMap(),
    /** U2.5: the tab of the Emoji / Stickers / Word Art panel the person used last (`EMOJI`, `STICKERS` or `WORD_ART`); the panel opens on it. Device-local. */
    val emojiPanelTab: String = EMOJI_TAB_DEFAULT,
    /** Voice typing (ADR 0029): the microphone in the keyboard bar. On by default. Device-local, not synced. */
    val voiceTypingEnabled: Boolean = true,
    /**
     * Voice typing: the recognition language (a BCP-47 tag, e.g. `ti-ER`) the user last chose per keyboard language.
     * A missing entry means the keyboard language's default tag. Device-local, never synced.
     */
    val voiceLanguages: Map<String, String> = emptyMap(),
    /** Voice typing: the one-time "your phone's speech service turns voice into text" note was shown. Device-local. */
    val voiceNoticeShown: Boolean = false,
    /**
     * Voice typing (ADR 0049 D6): offer "Fix grammar" / "Translate" in the suggestion strip after a dictation. On by
     * default; only meaningful while [voiceTypingEnabled]. Device-local, not synced.
     */
    val voiceFollowUps: Boolean = true,
    /**
     * Voice typing (ADR 0049 D4): the translation-catalogue language dictation is inserted in (a catalogue code: lowercase primary
     * tag of 2-3 letters, optional subtags, e.g. `en`, `fil`, `zh-CN`), or null to insert it as spoken. Not restricted to the keyboard languages. Device-local.
     */
    val voiceInsertLanguage: String? = null,
    /**
     * AI translation (ADR 0031): the preferred destination language (a translation language of the catalogue, ADR 0040:
     * am, ti, om, en, ar or any other the server offers), or null for the automatic default (English for am/ti/om text,
     * Amharic for English text). Device-local, not synced.
     */
    val aiPreferredTarget: String? = null,
    /** AI translation: the destination last picked per source language (source code to destination id). Device-local. */
    val aiTranslatePairs: Map<String, String> = emptyMap(),
    /** Write Email with AI: the name the user signs e-mails with (remembered on this device only, never synced). */
    val emailSenderName: String = "",
    /**
     * Clipboard panel (ADR 0035): remember text copied while the keyboard runs (in memory only, at most 20 clips, each for
     * an hour, never persisted). On by default; off = the panel offers only the current clip. Device-local, not synced.
     */
    val clipboardHistoryEnabled: Boolean = true,
    /** ADR 0039: next-word predictions after a word (bigram pack + the user's own word pairs). On by default. Device-local. */
    val nextWordPredictions: Boolean = true,
    /** ADR 0039: autocorrection while typing English (Space applies a confident correction, Backspace undoes). On by default. */
    val autocorrectEnglish: Boolean = true,
    /**
     * ADR 0039: autocorrection while typing Afaan Oromoo. **Off** by default until the om lexicon (a ~90-word DRAFT seed) is
     * reviewed: with so few words most real words would be "corrected". Device-local.
     */
    val autocorrectOromo: Boolean = false,
    /** ADR 0039: learn new words from typing into the personal dictionary (never in password or incognito fields). On by default. */
    val learnWords: Boolean = true,
    /** ADR 0043: the digit row above the letters (Gboard's "Number row"). On by default. Device-local. */
    val numberRow: Boolean = true,
    /**
     * ADR 0043: the Latin key arrangement per language, as the IME's `LatinLayout` name (`AZERTY`, `DVORAK`, ...). A missing
     * entry is QWERTY. It applies to all the language's Latin layouts (Phonetic, Qubee, English, ABC). Device-local.
     */
    val latinLayouts: Map<String, String> = emptyMap(),
    /** ADR 0043: how the Fidel grid is typed per language (am/ti), as the IME's `FidelVariant` name. Missing = two-key. Device-local. */
    val fidelLayouts: Map<String, String> = emptyMap(),
    /**
     * U2.9: the keyboard's shape in portrait and in landscape, each remembered on its own, as the IME's `KeyboardMode` name
     * ([KEYBOARD_MODES]: `FULL`, `ONE_HANDED`, `FLOATING`, `SPLIT`) or `AUTO` (U5.5, the default): no choice made, so the
     * keyboard uses the device's default (split on a tablet held sideways, full width everywhere else). Device-local, not synced.
     */
    val keyboardModePortrait: String = KEYBOARD_MODE_DEFAULT,
    val keyboardModeLandscape: String = KEYBOARD_MODE_DEFAULT,
    /**
     * U2.9: the side the one-handed keyboard docks to in portrait and in landscape (`LEFT` or `RIGHT`), kept while the keyboard
     * is full width so one-handed comes back on the side last used. Right by default: most people are right-handed. Device-local.
     */
    val oneHandedSidePortrait: String = ONE_HANDED_SIDE_DEFAULT,
    val oneHandedSideLandscape: String = ONE_HANDED_SIDE_DEFAULT,
    /**
     * U2.10: where the floating keyboard sits in portrait and in landscape, as fractions (0..1) of the free space left and
     * right of it ([floatingXPortrait]) and above and below it ([floatingYPortrait]) inside the usable screen: resolution
     * independent, so another screen size or key height still lands inside. Centred at the bottom by default. Device-local.
     */
    val floatingXPortrait: Float = FLOATING_X_DEFAULT,
    val floatingYPortrait: Float = FLOATING_Y_DEFAULT,
    val floatingXLandscape: Float = FLOATING_X_DEFAULT,
    val floatingYLandscape: Float = FLOATING_Y_DEFAULT,
) {
    /** Enabled language codes in the user's order. */
    val enabledLanguages: List<String> get() = languages.filter { it.enabled }.map { it.languageCode }

    fun language(code: String): TypingLanguageSetting? = languages.firstOrNull { it.languageCode == code }

    val keyHeightScale: Float get() = keyHeightPercent / 100f

    /**
     * ADR 0044: the input mode [code] opens in on the keyboard, the same order the IME resolves it in: the writing mode last
     * picked on the keyboard (am/ti: Fidel, Phonetic or English = ABC), else its last native layout there, else the
     * language's setting ([TypingLanguageSetting.inputMode], Phonetic by default). The app shows and edits this value, so
     * what it says is what the keyboard does. Null for an unknown language.
     */
    fun modeInForce(code: String): InputMode? {
        val l = language(code) ?: return null
        val allowed = LanguageRules.allowedModes(code)
        if (allowed.size < 2) return l.inputMode
        fun of(kind: String?, abc: Boolean) = when (kind) {
            "FIDEL" -> InputMode.DIRECT_SCRIPT_LAYOUT
            "PHONETIC" -> InputMode.PHONETIC_LATIN_TO_NATIVE
            "ABC" -> if (abc) InputMode.LATIN_PASSTHROUGH else null
            else -> null
        }?.takeIf { it in allowed }
        return of(writingModes[code], abc = true) ?: of(lastModes[code], abc = false) ?: l.inputMode
    }

    /**
     * ADR 0044: the user picked [mode] for [code] in the app (the language page or onboarding). It becomes the language's
     * setting and replaces what the keyboard remembered (its writing mode and last native layout), so the keyboard opens
     * in it; English (Latin) in am/ti is the keyboard's ABC writing mode. A mode the language does not have changes nothing.
     */
    fun withLanguageMode(code: String, mode: InputMode): KeyboardSettings {
        if (language(code) == null || mode !in LanguageRules.allowedModes(code)) return this
        val multi = LanguageRules.allowedModes(code).size > 1
        return copy(
            languages = languages.map { if (it.languageCode == code) it.copy(inputMode = mode) else it },
            lastModes = lastModes - code,
            writingModes = if (multi && mode == InputMode.LATIN_PASSTHROUGH) writingModes + (code to "ABC") else writingModes - code,
        )
    }

    /** The numeral style in force (ADR 0043 / 0044): the user's choice, else the default (Western first). */
    val effectiveNumeralStyle: NumeralStyle get() = if (numeralStyleChosen) numeralStyle else DEFAULT_NUMERAL_STYLE

    /** The list as `/me/typing-languages` items (sortOrder 10, 20, ...; primary = first enabled). */
    fun toSyncItems(): List<TypingLanguageSyncItem> {
        val primary = languages.firstOrNull { it.enabled }?.languageCode
        return languages.mapIndexed { i, l ->
            TypingLanguageSyncItem(
                l.languageCode, l.enabled, l.languageCode == primary, (i + 1) * 10, l.inputMode,
                l.transliterationProfileCode.takeIf { l.inputMode == InputMode.PHONETIC_LATIN_TO_NATIVE },
                l.conversionTrigger, l.showTransliterationCandidates, l.unknownTokenBehavior,
            )
        }
    }

    /**
     * Returns a valid copy: unknown or duplicate languages dropped, missing known languages appended
     * (disabled), modes the language cannot use reset to its default, profile codes kept only for
     * phonetic mode and only when well formed, at least one language enabled, key height clamped.
     * It never consults which profiles exist: that is [ProfileResolver]'s job (F14: a retired
     * profile must not block editing or reordering).
     */
    fun sanitized(): KeyboardSettings {
        val seen = HashSet<String>()
        val cleaned = languages.mapNotNull { l ->
            if (!LanguageRules.isKnown(l.languageCode) || !seen.add(l.languageCode)) return@mapNotNull null
            val mode = if (l.inputMode in LanguageRules.allowedModes(l.languageCode)) l.inputMode else LanguageRules.defaultMode(l.languageCode)
            l.copy(
                inputMode = mode,
                transliterationProfileCode = l.transliterationProfileCode?.takeIf {
                    mode == InputMode.PHONETIC_LATIN_TO_NATIVE && PROFILE_CODE.matches(it)
                },
            )
        }.toMutableList()
        for (code in LanguageRules.KNOWN) if (seen.add(code)) cleaned += TypingLanguageSetting(code, enabled = false)
        if (cleaned.none { it.enabled }) {
            val first = cleaned.indexOfFirst { it.languageCode == LanguageRules.KNOWN.first() }.takeIf { it >= 0 } ?: 0
            cleaned[first] = cleaned[first].copy(enabled = true)
        }
        return copy(
            languages = cleaned,
            theme = ThemeIds.normalize(theme),
            customTheme = if (CUSTOM_THEME_SPEC.matches(customTheme)) customTheme else "",
            keyHeightPercent = keyHeightPercent.coerceIn(KEY_HEIGHT_MIN, KEY_HEIGHT_MAX),
            lastModes = lastModes.filter { (k, v) -> LanguageRules.isKnown(k) && MODE_TOKEN.matches(v) },
            writingModes = writingModes.filter { (k, v) -> LanguageRules.isKnown(k) && MODE_TOKEN.matches(v) },
            latinLayouts = latinLayouts.filter { (k, v) -> LanguageRules.isKnown(k) && MODE_TOKEN.matches(v) },
            fidelLayouts = fidelLayouts.filter { (k, v) -> LanguageRules.isKnown(k) && MODE_TOKEN.matches(v) },
            keyboardModePortrait = keyboardModePortrait.takeIf { it in KEYBOARD_MODES } ?: KEYBOARD_MODE_DEFAULT,
            keyboardModeLandscape = keyboardModeLandscape.takeIf { it in KEYBOARD_MODES } ?: KEYBOARD_MODE_DEFAULT,
            oneHandedSidePortrait = oneHandedSidePortrait.takeIf { it in ONE_HANDED_SIDES } ?: ONE_HANDED_SIDE_DEFAULT,
            oneHandedSideLandscape = oneHandedSideLandscape.takeIf { it in ONE_HANDED_SIDES } ?: ONE_HANDED_SIDE_DEFAULT,
            floatingXPortrait = floatingFraction(floatingXPortrait, FLOATING_X_DEFAULT),
            floatingYPortrait = floatingFraction(floatingYPortrait, FLOATING_Y_DEFAULT),
            floatingXLandscape = floatingFraction(floatingXLandscape, FLOATING_X_DEFAULT),
            floatingYLandscape = floatingFraction(floatingYLandscape, FLOATING_Y_DEFAULT),
            recentEmoji = recentEmoji.filter { emojiToken(it) }.distinct().take(EMOJI_RECENT_MAX),
            emojiTones = emojiTones.filter { (k, v) -> emojiToken(k) && emojiToken(v) }.entries.take(EMOJI_TONES_MAX).associate { it.key to it.value },
            emojiPanelTab = emojiPanelTab.takeIf { it in EMOJI_TABS } ?: EMOJI_TAB_DEFAULT,
            voiceLanguages = voiceLanguages.filter { (k, v) -> LanguageRules.isKnown(k) && LANGUAGE_TAG.matches(v) },
            // ADR 0049 D4: a catalogue language code (lowercase primary tag of 2-3 letters, optional subtags such as zh-CN), else as spoken.
            voiceInsertLanguage = voiceInsertLanguage?.takeIf { INSERT_LANGUAGE.matches(it) },
            // ADR 0040: translation languages are not typing languages; any well-formed tag the catalogue may offer is kept.
            aiPreferredTarget = aiPreferredTarget?.takeIf { LANGUAGE_TAG.matches(it) },
            aiTranslatePairs = aiTranslatePairs.filter { (k, v) -> LANGUAGE_TAG.matches(k) && DESTINATION_ID.matches(v) },
            emailSenderName = emailSenderName.map { if (it == '\n' || it == '\r' || it == '|') ' ' else it }.joinToString("").trim().take(SENDER_NAME_MAX),
        )
    }

    companion object {
        const val KEY_HEIGHT_MIN = 80
        const val KEY_HEIGHT_MAX = 130
        const val KEY_HEIGHT_DEFAULT = 100
        const val SCHEMA_VERSION = 1
        const val EMOJI_RECENT_MAX = 32

        /** The panel tabs a saved [KeyboardSettings.emojiPanelTab] may name (an unknown value falls back to the first). */
        val EMOJI_TABS = setOf("EMOJI", "STICKERS", "WORD_ART")
        const val EMOJI_TAB_DEFAULT = "EMOJI"
        const val EMOJI_TONES_MAX = 400

        /**
         * U2.9: the keyboard shapes a saved [KeyboardSettings.keyboardModePortrait] / landscape may name; anything else is
         * [KEYBOARD_MODE_DEFAULT], `AUTO` (U5.5): no choice made, the device's default applies.
         */
        val KEYBOARD_MODES = setOf("AUTO", "FULL", "ONE_HANDED", "FLOATING", "SPLIT")
        const val KEYBOARD_MODE_DEFAULT = "AUTO"

        /** U2.9: the sides a one-handed keyboard docks to; right by default (most people are right-handed). */
        val ONE_HANDED_SIDES = setOf("LEFT", "RIGHT")
        const val ONE_HANDED_SIDE_DEFAULT = "RIGHT"

        /** U2.10: the floating keyboard's default place: centred left to right, at the bottom of the free space. */
        const val FLOATING_X_DEFAULT = 0.5f
        const val FLOATING_Y_DEFAULT = 1f

        /** A stored floating fraction kept to 0..1; not a number is the default. */
        fun floatingFraction(v: Float, default: Float): Float = if (v.isNaN()) default else v.coerceIn(0f, 1f)

        /**
         * ADR 0044 (reverses ADR 0043's default): am/ti typed natively put Western digits on the keys and Ethiopic numerals
         * on long-press until the user picks Ethiopic first.
         */
        val DEFAULT_NUMERAL_STYLE = NumeralStyle.WESTERN

        /** An emoji sequence as stored: short, and free of the separators the store uses. */
        private fun emojiToken(s: String) = s.isNotEmpty() && s.length <= 40 && s.none { it == '|' || it == '\n' || it == '\r' }

        private val PROFILE_CODE = Regex("[A-Za-z0-9_]{1,100}")
        private val MODE_TOKEN = Regex("[A-Z_]{1,24}")

        /** The custom-theme spec as the IME encodes it (`v1,` + four AARRGGBB lowercase hex colors; `v2,` adds the key style 0-2 and the photo id); anything else is dropped. */
        private val CUSTOM_THEME_SPEC = Regex("v1(?:,[0-9a-f]{8}){4}|v2(?:,[0-9a-f]{8}){4},[0-2],[0-9a-f]{8}")

        /** A destination id as the AI client makes them: `lang:en` or a destination profile's local id. */
        private val DESTINATION_ID = Regex("[A-Za-z0-9:_-]{1,80}")
        const val SENDER_NAME_MAX = 120

        /** A BCP-47 language tag as speech services report them (`am-ET`, `en-US`, `cmn-Hans-CN`, `es-419`). */
        private val INSERT_LANGUAGE = Regex("[a-z]{2,3}(-[A-Za-z0-9]{1,8}){0,3}")
        private val LANGUAGE_TAG = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8}){0,4}")

        /** First run: am, ti, om, en enabled in this order (A1.4's default), then Arabic switched off (opt-in, ADR 0034). */
        fun defaultLanguages(): List<TypingLanguageSetting> =
            LanguageRules.KNOWN.map { TypingLanguageSetting(it, enabled = it !in LanguageRules.OPT_IN) }

        val DEFAULT: KeyboardSettings = KeyboardSettings()
    }
}
