package com.qalsmartkeyboard.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.IOException

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "keyboard_settings")

/**
 * The onboarding progress that must survive a cold restart. Raw strings/lists only: the app module owns the
 * step enum and validates the language data, while the store stays independent of it.
 */
data class OnboardingProgressSnapshot(
    val step: String,
    val languageOrder: List<String>,
    val enabledLanguages: Set<String>,
    val languageModes: Map<String, String>,
)

/**
 * Local settings store (A1.5), backed by a Preferences DataStore.
 *
 * Why Preferences and not Proto DataStore: the model is small and flat, Proto needs the protobuf
 * Gradle plugin plus generated code (more build surface in a project whose AGP and Kotlin setup is
 * very new), and a hand-written codec lets us validate and migrate in plain Kotlin. The typed model
 * is [KeyboardSettings]; every read is decoded leniently (unknown values fall back to defaults) and
 * every write is sanitised, so a bad or older/newer file can never produce an invalid state.
 *
 * Schema: key `schema_version` (see [KeyboardSettings.SCHEMA_VERSION]) plus one key per scalar and a
 * line-per-language string. To migrate, bump the version and branch in [decode] on the stored one.
 *
 * Nothing here logs values: settings can identify the user (rule N1/N2).
 */
class SettingsRepository(private val store: DataStore<Preferences>) {

    /** The current settings; emits again after every change. Always valid. */
    val settings: Flow<KeyboardSettings> = store.data
        .catch { if (it is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw it }
        .map { decode(it) }
        .distinctUntilChanged()

    suspend fun current(): KeyboardSettings = settings.first()

    /**
     * Whether the companion onboarding (A1.7) was completed or skipped. Kept outside [KeyboardSettings]
     * on purpose: it is not a user preference, is not synced, and "Reset to defaults" must not
     * bring the welcome flow back. Additive key, so `schema_version` stays 1 and older/newer files
     * decode fine (a missing key means "not completed").
     */
    val onboardingCompleted: Flow<Boolean> = store.data
        .catch { if (it is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw it }
        .map { it[ONBOARDING_COMPLETED] ?: false }
        .distinctUntilChanged()

    suspend fun setOnboardingCompleted(completed: Boolean) {
        store.edit { it[ONBOARDING_COMPLETED] = completed }
    }

    /** The interrupted onboarding draft, or null when there is no incomplete flow to resume. */
    suspend fun onboardingProgress(): OnboardingProgressSnapshot? {
        val prefs = try {
            store.data.first()
        } catch (e: IOException) {
            androidx.datastore.preferences.core.emptyPreferences()
        }
        val step = prefs[ONBOARDING_STEP] ?: return null
        return OnboardingProgressSnapshot(
            step = step,
            languageOrder = prefs[ONBOARDING_ORDER].orEmpty().split(LINE).filter { it.isNotEmpty() },
            enabledLanguages = prefs[ONBOARDING_ENABLED].orEmpty().split(LINE).filter { it.isNotEmpty() }.toSet(),
            languageModes = decodeMap(prefs[ONBOARDING_MODES]),
        )
    }

    suspend fun saveOnboardingProgress(progress: OnboardingProgressSnapshot) {
        store.edit {
            it[ONBOARDING_STEP] = progress.step
            it[ONBOARDING_ORDER] = progress.languageOrder.joinToString(LINE)
            it[ONBOARDING_ENABLED] = progress.enabledLanguages.sorted().joinToString(LINE)
            it[ONBOARDING_MODES] = encodeMap(progress.languageModes)
        }
    }

    suspend fun clearOnboardingProgress() {
        store.edit {
            it.remove(ONBOARDING_STEP)
            it.remove(ONBOARDING_ORDER)
            it.remove(ONBOARDING_ENABLED)
            it.remove(ONBOARDING_MODES)
        }
    }

    /** Applies [transform] to the current settings atomically; the result is sanitised before it is saved. */
    suspend fun update(transform: (KeyboardSettings) -> KeyboardSettings) {
        store.edit { prefs -> encode(transform(decode(prefs)).sanitized(), prefs) }
    }

    suspend fun setLanguageEnabled(code: String, enabled: Boolean) = update { s ->
        s.copy(languages = s.languages.map { if (it.languageCode == code) it.copy(enabled = enabled) else it })
    }

    /**
     * Moves [code] to [toIndex] in the list. Only the order changes: it does not look at profiles
     * (F14: a retired profile must never block reordering).
     */
    suspend fun moveLanguage(code: String, toIndex: Int) = update { s ->
        val from = s.languages.indexOfFirst { it.languageCode == code }
        if (from < 0) return@update s
        val list = s.languages.toMutableList()
        val item = list.removeAt(from)
        list.add(toIndex.coerceIn(0, list.size), item)
        s.copy(languages = list)
    }

    suspend fun updateLanguage(code: String, change: (TypingLanguageSetting) -> TypingLanguageSetting) = update { s ->
        s.copy(languages = s.languages.map { if (it.languageCode == code) change(it) else it })
    }

    suspend fun setLastMode(language: String, mode: String) = update { it.copy(lastModes = it.lastModes + (language to mode)) }

    /**
     * Resolves retired/unavailable profiles against [catalog] (F14) and saves the fallbacks, leaving
     * order and enabled flags alone. Returns what changed so the UI can notify the user.
     */
    suspend fun applyProfileFallback(catalog: ProfileCatalog): List<ProfileChange> {
        var changes: List<ProfileChange> = emptyList()
        update { s ->
            val r = ProfileResolver.resolve(s, catalog)
            changes = r.changes
            r.settings
        }
        return changes
    }

    /** Profiles of the loaded packs (A1.6); unknown until [applyInstalledProfiles] runs. */
    val profileCatalog = InstalledProfileCatalog()

    /** Unacknowledged F14 fallbacks, for the settings screen. */
    val profileChanges = ProfileChangeNotice()

    /**
     * Called by the pack loader (off the main thread) once the packs are loaded: publishes their
     * transliteration profiles, replaces retired profile codes in the settings (F14) and raises
     * [profileChanges] if anything changed. Not called when loading failed, so nothing changes.
     */
    suspend fun applyInstalledProfiles(profiles: List<ProfileRef>): List<ProfileChange> {
        profileCatalog.publish(profiles)
        return applyProfileFallback(profileCatalog).also { profileChanges.report(it) }
    }

    companion object {
        private val VERSION = intPreferencesKey("schema_version")
        private val LANGUAGES = stringPreferencesKey("languages")
        private val NUMERALS = stringPreferencesKey("numeral_style")
        private val NUMERALS_CHOSEN = booleanPreferencesKey("numeral_style_chosen")

        /**
         * The numeral policy a file was written under. ADR 0044 policy 2: Western digits first by default. ADR 0043 builds
         * (never released; owner's test device only) could record `numeral_style_chosen` without a real pick, so a file
         * without policy 2 starts over at Western first, once; a later explicit choice is written with policy 2 and kept.
         */
        private val NUMERALS_POLICY = intPreferencesKey("numeral_policy")
        private const val NUMERAL_POLICY_WESTERN_FIRST = 2
        private val THEME = stringPreferencesKey("theme")
        private val CUSTOM_THEME = stringPreferencesKey("custom_theme")
        private val HAPTICS = booleanPreferencesKey("haptics_enabled")
        private val KEY_PREVIEW = booleanPreferencesKey("key_preview_enabled")
        private val KEY_HEIGHT = intPreferencesKey("key_height_percent")
        private val LAST_MODES = stringPreferencesKey("last_modes")
        private val WRITING_MODES = stringPreferencesKey("writing_modes")
        private val PACK_MOBILE_DATA = booleanPreferencesKey("pack_updates_mobile_data")
        private val PACK_CHANNEL = stringPreferencesKey("pack_channel")
        private val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        private val ONBOARDING_STEP = stringPreferencesKey("onboarding_step")
        private val ONBOARDING_ORDER = stringPreferencesKey("onboarding_language_order")
        private val ONBOARDING_ENABLED = stringPreferencesKey("onboarding_languages_enabled")
        private val ONBOARDING_MODES = stringPreferencesKey("onboarding_language_modes")
        private val CRASH_REPORTS = booleanPreferencesKey("crash_reports")
        private val RECENT_EMOJI = stringPreferencesKey("recent_emoji")
        private val EMOJI_TONES = stringPreferencesKey("emoji_tones")
        private val EMOJI_PANEL_TAB = stringPreferencesKey("emoji_panel_tab")
        private val VOICE_ENABLED = booleanPreferencesKey("voice_typing_enabled")
        private val VOICE_LANGUAGES = stringPreferencesKey("voice_languages")
        private val VOICE_NOTICE = booleanPreferencesKey("voice_notice_shown")
        private val VOICE_FOLLOW_UPS = booleanPreferencesKey("voice_follow_ups")
        private val VOICE_INSERT_LANGUAGE = stringPreferencesKey("voice_insert_language")
        private val AI_PREFERRED_TARGET = stringPreferencesKey("ai_preferred_target")
        private val AI_TRANSLATE_PAIRS = stringPreferencesKey("ai_translate_pairs")
        private val EMAIL_SENDER_NAME = stringPreferencesKey("email_sender_name")
        private val CLIPBOARD_HISTORY = booleanPreferencesKey("clipboard_history_enabled")
        private val NEXT_WORD = booleanPreferencesKey("next_word_predictions")
        private val AUTOCORRECT_EN = booleanPreferencesKey("autocorrect_en")
        private val AUTOCORRECT_OM = booleanPreferencesKey("autocorrect_om")
        private val LEARN_WORDS = booleanPreferencesKey("learn_words")
        private val NUMBER_ROW = booleanPreferencesKey("number_row")
        private val LATIN_LAYOUTS = stringPreferencesKey("latin_layouts")
        private val FIDEL_LAYOUTS = stringPreferencesKey("fidel_layouts")
        private val KEYBOARD_MODE_PORTRAIT = stringPreferencesKey("keyboard_mode_portrait")
        private val KEYBOARD_MODE_LANDSCAPE = stringPreferencesKey("keyboard_mode_landscape")
        private val ONE_HANDED_SIDE_PORTRAIT = stringPreferencesKey("one_handed_side_portrait")
        private val ONE_HANDED_SIDE_LANDSCAPE = stringPreferencesKey("one_handed_side_landscape")
        private val FLOATING_X_PORTRAIT = floatPreferencesKey("floating_x_portrait")
        private val FLOATING_Y_PORTRAIT = floatPreferencesKey("floating_y_portrait")
        private val FLOATING_X_LANDSCAPE = floatPreferencesKey("floating_x_landscape")
        private val FLOATING_Y_LANDSCAPE = floatPreferencesKey("floating_y_landscape")

        private const val FIELD = "|"
        private const val LINE = "\n"

        internal fun encode(s: KeyboardSettings, p: androidx.datastore.preferences.core.MutablePreferences) {
            p[VERSION] = KeyboardSettings.SCHEMA_VERSION
            p[LANGUAGES] = s.languages.joinToString(LINE) { l ->
                listOf(
                    l.languageCode, if (l.enabled) "1" else "0", l.inputMode.name, l.transliterationProfileCode.orEmpty(),
                    l.conversionTrigger.name, if (l.showTransliterationCandidates) "1" else "0", l.unknownTokenBehavior.name,
                ).joinToString(FIELD)
            }
            p[NUMERALS] = s.numeralStyle.name
            p[NUMERALS_CHOSEN] = s.numeralStyleChosen
            p[NUMERALS_POLICY] = NUMERAL_POLICY_WESTERN_FIRST
            p[THEME] = s.theme
            p[CUSTOM_THEME] = s.customTheme
            p[HAPTICS] = s.hapticsEnabled
            p[KEY_PREVIEW] = s.keyPreviewEnabled
            p[KEY_HEIGHT] = s.keyHeightPercent
            p[PACK_MOBILE_DATA] = s.packUpdatesOnMobileData
            p[PACK_CHANNEL] = s.packChannel.name
            p[CRASH_REPORTS] = s.crashReports
            p[LAST_MODES] = encodeMap(s.lastModes)
            p[WRITING_MODES] = encodeMap(s.writingModes)
            p[RECENT_EMOJI] = s.recentEmoji.joinToString(LINE)
            p[EMOJI_TONES] = encodeMap(s.emojiTones)
            p[EMOJI_PANEL_TAB] = s.emojiPanelTab
            p[VOICE_ENABLED] = s.voiceTypingEnabled
            p[VOICE_LANGUAGES] = encodeMap(s.voiceLanguages)
            p[VOICE_NOTICE] = s.voiceNoticeShown
            p[VOICE_FOLLOW_UPS] = s.voiceFollowUps
            p[VOICE_INSERT_LANGUAGE] = s.voiceInsertLanguage.orEmpty()
            p[AI_PREFERRED_TARGET] = s.aiPreferredTarget.orEmpty()
            p[AI_TRANSLATE_PAIRS] = encodeMap(s.aiTranslatePairs)
            p[EMAIL_SENDER_NAME] = s.emailSenderName
            p[CLIPBOARD_HISTORY] = s.clipboardHistoryEnabled
            p[NEXT_WORD] = s.nextWordPredictions
            p[AUTOCORRECT_EN] = s.autocorrectEnglish
            p[AUTOCORRECT_OM] = s.autocorrectOromo
            p[LEARN_WORDS] = s.learnWords
            p[NUMBER_ROW] = s.numberRow
            p[LATIN_LAYOUTS] = encodeMap(s.latinLayouts)
            p[FIDEL_LAYOUTS] = encodeMap(s.fidelLayouts)
            p[KEYBOARD_MODE_PORTRAIT] = s.keyboardModePortrait
            p[KEYBOARD_MODE_LANDSCAPE] = s.keyboardModeLandscape
            p[ONE_HANDED_SIDE_PORTRAIT] = s.oneHandedSidePortrait
            p[ONE_HANDED_SIDE_LANDSCAPE] = s.oneHandedSideLandscape
            p[FLOATING_X_PORTRAIT] = s.floatingXPortrait
            p[FLOATING_Y_PORTRAIT] = s.floatingYPortrait
            p[FLOATING_X_LANDSCAPE] = s.floatingXLandscape
            p[FLOATING_Y_LANDSCAPE] = s.floatingYLandscape
        }

        /** Lenient decode: anything missing or unrecognised takes its default; the result is sanitised. */
        internal fun decode(p: Preferences): KeyboardSettings {
            val d = KeyboardSettings.DEFAULT
            val stored = p[LANGUAGES]
            val languages = if (stored == null) d.languages else stored.split(LINE).mapNotNull { line ->
                val f = line.split(FIELD)
                val code = f.getOrNull(0)?.takeIf { LanguageRules.isKnown(it) } ?: return@mapNotNull null
                TypingLanguageSetting(
                    languageCode = code,
                    enabled = f.getOrNull(1) != "0",
                    inputMode = enumOrNull<InputMode>(f.getOrNull(2)) ?: LanguageRules.defaultMode(code),
                    transliterationProfileCode = f.getOrNull(3)?.takeIf { it.isNotEmpty() },
                    conversionTrigger = enumOrNull<ConversionTrigger>(f.getOrNull(4)) ?: ConversionTrigger.LIVE_COMPOSING,
                    showTransliterationCandidates = f.getOrNull(5) != "0",
                    unknownTokenBehavior = enumOrNull<UnknownTokenBehavior>(f.getOrNull(6)) ?: UnknownTokenBehavior.PRESERVE_LATIN,
                )
            }
            val lastModes = decodeMap(p[LAST_MODES])
            // ADR 0044: a file not written under the Western-first policy starts over at the default (once).
            val numeralPolicyCurrent = p[NUMERALS_POLICY] == NUMERAL_POLICY_WESTERN_FIRST
            return KeyboardSettings(
                languages = languages,
                numeralStyle = if (numeralPolicyCurrent) enumOrNull<NumeralStyle>(p[NUMERALS]) ?: d.numeralStyle else d.numeralStyle,
                // Additive key (schema stays 1, ADR 0043). ADR 0044: a file without it was never written by a build where
                // Ethiopic was the primary output, so nobody there chose Ethiopic first (their stored ETHIOPIC meant "Ethiopic
                // on long-press", today's WESTERN default): not a choice. Only a recorded choice keeps Ethiopic first.
                numeralStyleChosen = numeralPolicyCurrent && (p[NUMERALS_CHOSEN] ?: false),
                theme = ThemeIds.normalize(p[THEME]),
                // Additive key (schema stays 1): files written before it have no custom theme.
                customTheme = p[CUSTOM_THEME].orEmpty(),
                hapticsEnabled = p[HAPTICS] ?: d.hapticsEnabled,
                keyPreviewEnabled = p[KEY_PREVIEW] ?: d.keyPreviewEnabled,
                keyHeightPercent = p[KEY_HEIGHT] ?: d.keyHeightPercent,
                lastModes = lastModes,
                // Additive key (schema stays 1): files written before it decode to an empty map.
                writingModes = decodeMap(p[WRITING_MODES]),
                packUpdatesOnMobileData = p[PACK_MOBILE_DATA] ?: d.packUpdatesOnMobileData,
                packChannel = enumOrNull<PackChannel>(p[PACK_CHANNEL]) ?: d.packChannel,
                // Additive key (schema stays 1): files written before it decode to the default (on).
                crashReports = p[CRASH_REPORTS] ?: d.crashReports,
                // Additive keys (schema stays 1): emoji panel recents and remembered skin tones, device-local.
                recentEmoji = p[RECENT_EMOJI].orEmpty().split(LINE).filter { it.isNotEmpty() },
                emojiTones = decodeMap(p[EMOJI_TONES]),
                emojiPanelTab = p[EMOJI_PANEL_TAB] ?: KeyboardSettings.EMOJI_TAB_DEFAULT,
                // Additive keys (schema stays 1): voice typing switch, chosen recognition languages, first-use note.
                voiceTypingEnabled = p[VOICE_ENABLED] ?: d.voiceTypingEnabled,
                voiceLanguages = decodeMap(p[VOICE_LANGUAGES]),
                voiceNoticeShown = p[VOICE_NOTICE] ?: d.voiceNoticeShown,
                // Additive keys (schema stays 1, ADR 0049): dictation follow-ups switch, "insert in" language (empty = as spoken).
                voiceFollowUps = p[VOICE_FOLLOW_UPS] ?: d.voiceFollowUps,
                voiceInsertLanguage = p[VOICE_INSERT_LANGUAGE]?.takeIf { it.isNotEmpty() },
                // Additive keys (schema stays 1, ADR 0031): translation destination, per-source pairs, e-mail sender name.
                aiPreferredTarget = p[AI_PREFERRED_TARGET]?.takeIf { it.isNotEmpty() },
                aiTranslatePairs = decodeMap(p[AI_TRANSLATE_PAIRS]),
                emailSenderName = p[EMAIL_SENDER_NAME].orEmpty(),
                // Additive key (schema stays 1, ADR 0035): files written before it decode to the default (on).
                clipboardHistoryEnabled = p[CLIPBOARD_HISTORY] ?: d.clipboardHistoryEnabled,
                // Additive keys (schema stays 1, ADR 0039): prediction switches, absent before it (defaults apply).
                nextWordPredictions = p[NEXT_WORD] ?: d.nextWordPredictions,
                autocorrectEnglish = p[AUTOCORRECT_EN] ?: d.autocorrectEnglish,
                autocorrectOromo = p[AUTOCORRECT_OM] ?: d.autocorrectOromo,
                learnWords = p[LEARN_WORDS] ?: d.learnWords,
                // Additive keys (schema stays 1, ADR 0043): absent before them = number row on, QWERTY, two-key Fidel.
                numberRow = p[NUMBER_ROW] ?: d.numberRow,
                latinLayouts = decodeMap(p[LATIN_LAYOUTS]),
                fidelLayouts = decodeMap(p[FIDEL_LAYOUTS]),
                // Additive keys (schema stays 1, U2.9): absent before them = full width, one-handed on the right.
                keyboardModePortrait = p[KEYBOARD_MODE_PORTRAIT] ?: d.keyboardModePortrait,
                keyboardModeLandscape = p[KEYBOARD_MODE_LANDSCAPE] ?: d.keyboardModeLandscape,
                oneHandedSidePortrait = p[ONE_HANDED_SIDE_PORTRAIT] ?: d.oneHandedSidePortrait,
                oneHandedSideLandscape = p[ONE_HANDED_SIDE_LANDSCAPE] ?: d.oneHandedSideLandscape,
                // Additive keys (schema stays 1, U2.10): absent before them = centred at the bottom.
                floatingXPortrait = p[FLOATING_X_PORTRAIT] ?: d.floatingXPortrait,
                floatingYPortrait = p[FLOATING_Y_PORTRAIT] ?: d.floatingYPortrait,
                floatingXLandscape = p[FLOATING_X_LANDSCAPE] ?: d.floatingXLandscape,
                floatingYLandscape = p[FLOATING_Y_LANDSCAPE] ?: d.floatingYLandscape,
            ).sanitized()
        }

        private fun encodeMap(m: Map<String, String>) = m.entries.joinToString(LINE) { "${it.key}$FIELD${it.value}" }

        private fun decodeMap(stored: String?): Map<String, String> = stored.orEmpty().split(LINE).mapNotNull { line ->
            val f = line.split(FIELD)
            if (f.size == 2) f[0] to f[1] else null
        }.toMap()

        private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
            name?.let { n -> enumValues<E>().firstOrNull { it.name == n } }

        @Volatile
        private var instance: SettingsRepository? = null

        /** The process-wide repository (one DataStore per file per process; app and IME share it). */
        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext.settingsDataStore).also { instance = it }
            }
    }
}

/**
 * A cached, non-blocking view of the settings for the IME: [current] is a plain field read (the
 * defaults until the first load completes), refreshed whenever the store changes. [onChange] runs on
 * the collecting thread; post to the main thread there.
 */
class SettingsSnapshot(
    private val repository: SettingsRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    @Volatile
    var current: KeyboardSettings = KeyboardSettings.DEFAULT
        private set

    @Volatile
    var onChange: (() -> Unit)? = null

    private var job: kotlinx.coroutines.Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch {
            repository.settings.collect {
                current = it
                onChange?.invoke()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Fire-and-forget write (key path must not wait for disk). */
    fun launchUpdate(transform: (KeyboardSettings) -> KeyboardSettings) {
        scope.launch { repository.update(transform) }
    }
}
