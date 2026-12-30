package com.qalsmartkeyboard.app.settings

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.LanguageRules
import com.qalsmartkeyboard.ime.KeyLayouts
import com.qalsmartkeyboard.ime.ai.AiLanguages
import com.qalsmartkeyboard.ime.R as ImeR

/*
 * The settings search index (U3.7): one static entry per settings row, localised through the strings the rows already
 * use (the title) and the sk_* strings (the words it is also found by).
 *
 * How completeness is enforced: every row on a settings page carries its entry's id as a semantics property
 * ([settingsRow]). SettingsSearchIndexTest renders every page and checks both ways: a row without an id, or with an id the
 * index does not know, fails; an entry whose row is not on the page it names fails. A new page must be added to the
 * test's exhaustive `when` over SettingsPage. So a row added without an index entry cannot pass.
 */

/** The semantics property that names the index entry of a settings row. */
internal val SettingsRowKey = SemanticsPropertyKey<String>("SettingsRowKey")

private var SemanticsPropertyReceiver.settingsRowId by SettingsRowKey

/** Marks the node of a settings row as the row of index entry [id] (see [SettingsKeys]). The row keeps its own semantics. */
internal fun Modifier.settingsRow(id: String): Modifier = semantics { settingsRowId = id }

/** The ids of the index entries; the pages and [SettingsIndex] share them. Per-language ids add `:code` ([language]). */
internal object SettingsKeys {
    const val HUB_LANGUAGES = "hub.languages"
    const val HUB_TYPING = "hub.typing"
    const val HUB_KEYS = "hub.keys"
    const val HUB_VOICE = "hub.voice"
    const val HUB_DICTIONARY = "hub.dictionary"
    const val HUB_TRANSLATE = "hub.translate"
    const val HUB_CLIPBOARD = "hub.clipboard"
    const val HUB_ACCOUNT = "hub.account"
    const val HUB_PRIVACY = "hub.privacy"
    const val HUB_PASSWORDS = "hub.passwords"
    const val HUB_APP_LANGUAGE = "hub.app_language"
    const val HUB_SETUP = "hub.setup"
    const val HUB_ADVANCED = "hub.advanced"
    const val HUB_ABOUT = "hub.about"
    const val LANGUAGES_ADD = "languages.add"
    const val LANGUAGES_SWITCH_HINT = "languages.switch_hint"
    const val PACKS_MOBILE_DATA = "packs.mobile_data"
    const val LANGUAGE_ROW = "language"
    const val LANG_MODE = "lang.mode"
    const val LANG_NUMERALS = "lang.numerals"
    const val LANG_SUGGESTIONS = "lang.suggestions"
    const val LANG_AUTOCORRECT = "lang.autocorrect"
    const val LANG_AUTOCORRECT_NOTE = "lang.autocorrect_note"
    const val LANG_KEY_LAYOUT = "lang.key_layout"
    const val LANG_REMOVE = "lang.remove"
    const val VOICE_ENABLE = "voice.enable"
    const val VOICE_FOLLOW_UPS = "voice.follow_ups"
    const val VOICE_INSERT_IN = "voice.insert_in"
    const val ACCOUNT_SIGN_IN = "account.sign_in"
    const val ACCOUNT_SIGN_OUT = "account.sign_out"
    const val ACCOUNT_PLANS = "account.plans"
    const val DICTIONARY_ADD = "dictionary.add"
    const val DICTIONARY_CLEAR = "dictionary.clear_learned"
    const val DICTIONARY_SYNC = "dictionary.sync"
    const val KEYS_HEIGHT = "keys.height"
    const val KEYS_NUMBER_ROW = "keys.number_row"
    const val KEYS_KEY_PREVIEW = "keys.key_preview"
    const val KEYS_MODE = "keys.mode"
    const val KEYS_HAPTICS = "keys.haptics"
    const val TYPING_NEXT_WORD = "typing.next_word"
    const val TYPING_LEARN_WORDS = "typing.learn_words"
    const val ADVANCED_RESET = "advanced.reset"
    const val ABOUT_VERSION = "about.version"
    const val ABOUT_CORE = "about.core"
    const val ABOUT_PRIVACY_NOTICE = "about.privacy_notice"
    const val ABOUT_WORD_LISTS = "about.word_lists"

    /** The id of a per-language entry or row. */
    fun language(base: String, code: String) = "$base:$code"
}

/** Where a tapped result goes. The first three are settings pages; the rest leave settings for a screen the activity owns. */
internal sealed interface SettingsSearchTarget {
    /** A settings page ([arg] is the language code of a language page). */
    data class Page(val page: SettingsPage, val arg: String? = null) : SettingsSearchTarget

    /** The settings hub itself (the row lives there). */
    data object Hub : SettingsSearchTarget

    data object Privacy : SettingsSearchTarget

    data object PasswordManager : SettingsSearchTarget

    data object Setup : SettingsSearchTarget
}

/** A switch row, as the result's inline toggle needs it: the same setting the row's page changes. */
internal class SettingsToggle(
    val read: (KeyboardSettings) -> Boolean,
    val write: (KeyboardSettings, Boolean) -> KeyboardSettings,
    /** False while the row is dimmed on its page (the follow-up switch while voice typing is off). */
    val enabled: (KeyboardSettings) -> Boolean = { true },
)

/** How the title of an entry is spelled; the rest of the text comes from the same strings as the row. */
internal sealed interface EntryTitle {
    data class Res(@StringRes val id: Int) : EntryTitle

    /** "Autocorrect · English": the row's title, then the language in its own name. */
    data class WithLanguage(@StringRes val id: Int, val code: String) : EntryTitle

    /** "Remove Tigrinya": a title with the language's UI name in it. */
    data class Remove(val code: String) : EntryTitle

    /** The language's own name (its row on the languages pages). */
    data class Language(val code: String) : EntryTitle
}

internal fun EntryTitle.resolve(context: Context): String = when (this) {
    is EntryTitle.Res -> context.getString(id)
    is EntryTitle.WithLanguage -> context.getString(R.string.settings_search_title_language, context.getString(id), nativeLanguageName(code))
    is EntryTitle.Remove -> context.getString(R.string.lang_remove, languageNameIn(context, code))
    is EntryTitle.Language -> nativeLanguageName(code)
}

/** A typing language's name in the UI language (what the composable `languageName` shows), without composition. */
internal fun languageNameIn(context: Context, code: String): String = when (code) {
    "am" -> context.getString(ImeR.string.language_name_am)
    "ti" -> context.getString(ImeR.string.language_name_ti)
    "om" -> context.getString(ImeR.string.language_name_om)
    "en" -> context.getString(ImeR.string.language_name_en)
    "ar" -> context.getString(ImeR.string.language_name_ar)
    else -> AiLanguages.name(code)
}

/**
 * One searchable setting. [hosts] are the pages the row is on (null is the hub), what the completeness test renders;
 * [target] is where a tap goes (a row that opens a picker leads to the picker). [hostOwned] rows are drawn by the
 * activity (the account section, the dictionary sync switch), so the test cannot render them.
 */
internal class SettingsIndexEntry(
    val id: String,
    val title: EntryTitle,
    @StringRes val keywords: Int,
    /** The group, then the page, as string resources: "Keyboard › Keys & layout". */
    val path: List<Int>,
    /** The language the entry is about: its name in the UI language is searched too ("amharic" finds the Amharic rows). */
    val language: String?,
    val hosts: List<SettingsDestination?>,
    val target: SettingsSearchTarget,
    @DrawableRes val icon: Int,
    val toggle: SettingsToggle? = null,
    val hostOwned: Boolean = false,
)

internal object SettingsIndex {
    private val KEYBOARD = R.string.settings_group_keyboard
    private val TOOLS = R.string.settings_group_tools
    private val ACCOUNT = R.string.settings_group_account
    private val APP = R.string.settings_group_app

    private val HUB: SettingsDestination? = null
    private fun on(page: SettingsPage, arg: String? = null) = SettingsDestination(page, arg)

    private fun pageTitle(page: SettingsPage): Int = when (page) {
        SettingsPage.LANGUAGES, SettingsPage.LANGUAGE -> R.string.settings_languages_layouts_title
        SettingsPage.ALL_LANGUAGES -> R.string.settings_languages_all
        SettingsPage.TYPING -> R.string.settings_typing_title
        SettingsPage.KEYS_LAYOUT -> R.string.settings_keys_title
        SettingsPage.VOICE, SettingsPage.VOICE_INSERT_LANGUAGE -> R.string.settings_voice_typing
        SettingsPage.TRANSLATION -> R.string.settings_translate_title
        SettingsPage.DICTIONARY -> R.string.pd_title
        SettingsPage.ACCOUNT -> R.string.acct_title
        SettingsPage.APP_LANGUAGE -> R.string.settings_app_language_title
        SettingsPage.ADVANCED -> R.string.settings_advanced
        SettingsPage.ABOUT -> R.string.settings_about
        SettingsPage.SEARCH -> R.string.settings_search_title
    }

    private fun pageIcon(page: SettingsPage): Int = when (page) {
        SettingsPage.LANGUAGES, SettingsPage.LANGUAGE, SettingsPage.ALL_LANGUAGES -> ImeR.drawable.zk_ic_globe
        SettingsPage.TYPING -> ImeR.drawable.zk_ic_spell_check
        SettingsPage.KEYS_LAYOUT -> ImeR.drawable.zk_ic_layout
        SettingsPage.VOICE, SettingsPage.VOICE_INSERT_LANGUAGE -> ImeR.drawable.zk_ic_mic
        SettingsPage.TRANSLATION -> ImeR.drawable.zk_ic_translate
        SettingsPage.DICTIONARY -> ImeR.drawable.zk_ic_book
        SettingsPage.ACCOUNT -> ImeR.drawable.zk_ic_user
        SettingsPage.APP_LANGUAGE -> ImeR.drawable.zk_ic_phone
        SettingsPage.ADVANCED -> R.drawable.ic_settings_build
        SettingsPage.ABOUT -> ImeR.drawable.zk_ic_info
        SettingsPage.SEARCH -> ImeR.drawable.zk_ic_search
    }

    /** Every entry the index can have, with every language treated as present: what the completeness test checks. */
    fun all(): List<SettingsIndexEntry> = build(null)

    /** The entries a person can use now: languages that are off have no per-language rows, and a language row leads to where it can be turned on. */
    fun visible(settings: KeyboardSettings): List<SettingsIndexEntry> = build(settings)

    private fun build(settings: KeyboardSettings?): List<SettingsIndexEntry> {
        val out = ArrayList<SettingsIndexEntry>()
        fun enabled(code: String) = settings == null || code in settings.enabledLanguages

        // --- Hub rows: each opens its page; the clipboard switch lives on the hub itself.
        fun hub(id: String, title: Int, kw: Int, group: Int, target: SettingsSearchTarget, icon: Int, toggle: SettingsToggle? = null) {
            out += SettingsIndexEntry(id, EntryTitle.Res(title), kw, listOf(group), null, listOf(HUB), target, icon, toggle)
        }
        fun hubPage(id: String, title: Int, kw: Int, group: Int, page: SettingsPage) =
            hub(id, title, kw, group, SettingsSearchTarget.Page(page), pageIcon(page))
        hubPage(SettingsKeys.HUB_LANGUAGES, R.string.settings_languages_layouts_title, R.string.sk_hub_languages, KEYBOARD, SettingsPage.LANGUAGES)
        hubPage(SettingsKeys.HUB_TYPING, R.string.settings_typing_title, R.string.sk_hub_typing, KEYBOARD, SettingsPage.TYPING)
        hubPage(SettingsKeys.HUB_KEYS, R.string.settings_keys_title, R.string.sk_hub_keys, KEYBOARD, SettingsPage.KEYS_LAYOUT)
        hubPage(SettingsKeys.HUB_VOICE, R.string.settings_voice_typing, R.string.sk_hub_voice, KEYBOARD, SettingsPage.VOICE)
        out += SettingsIndexEntry(
            SettingsKeys.HUB_DICTIONARY, EntryTitle.Res(R.string.pd_title), R.string.sk_hub_dictionary, listOf(KEYBOARD), null,
            listOf(HUB, on(SettingsPage.TYPING)), SettingsSearchTarget.Page(SettingsPage.DICTIONARY), pageIcon(SettingsPage.DICTIONARY),
        )
        hubPage(SettingsKeys.HUB_TRANSLATE, R.string.settings_translate_title, R.string.sk_hub_translate, TOOLS, SettingsPage.TRANSLATION)
        hub(
            SettingsKeys.HUB_CLIPBOARD, R.string.settings_clipboard_history, R.string.sk_hub_clipboard, TOOLS, SettingsSearchTarget.Hub,
            ImeR.drawable.zk_ic_clipboard,
            SettingsToggle({ it.clipboardHistoryEnabled }, { s, on -> s.copy(clipboardHistoryEnabled = on) }),
        )
        hubPage(SettingsKeys.HUB_ACCOUNT, R.string.acct_title, R.string.sk_hub_account, ACCOUNT, SettingsPage.ACCOUNT)
        hub(SettingsKeys.HUB_PRIVACY, R.string.settings_privacy_data_title, R.string.sk_hub_privacy, ACCOUNT, SettingsSearchTarget.Privacy, ImeR.drawable.zk_ic_shield)
        hub(SettingsKeys.HUB_PASSWORDS, R.string.pm_title, R.string.sk_hub_passwords, ACCOUNT, SettingsSearchTarget.PasswordManager, ImeR.drawable.zk_ic_key)
        hubPage(SettingsKeys.HUB_APP_LANGUAGE, R.string.settings_app_language_title, R.string.sk_hub_app_language, APP, SettingsPage.APP_LANGUAGE)
        hub(SettingsKeys.HUB_SETUP, R.string.settings_setup_title, R.string.sk_hub_setup, APP, SettingsSearchTarget.Setup, ImeR.drawable.zk_ic_keyboard)
        hubPage(SettingsKeys.HUB_ADVANCED, R.string.settings_advanced, R.string.sk_hub_advanced, APP, SettingsPage.ADVANCED)
        hubPage(SettingsKeys.HUB_ABOUT, R.string.settings_about, R.string.sk_hub_about, APP, SettingsPage.ABOUT)

        // --- A row of a settings page ([hosts] is where it is; the target is that page unless the row opens another).
        fun row(
            id: String,
            title: EntryTitle,
            kw: Int,
            page: SettingsPage,
            group: Int = KEYBOARD,
            hosts: List<SettingsDestination?> = listOf(on(page)),
            target: SettingsSearchTarget = SettingsSearchTarget.Page(page),
            toggle: SettingsToggle? = null,
            hostOwned: Boolean = false,
            language: String? = null,
        ) {
            out += SettingsIndexEntry(
                id, title, kw, listOf(group, pageTitle(page)), language, hosts, target, pageIcon(page), toggle, hostOwned,
            )
        }
        fun res(id: Int) = EntryTitle.Res(id)

        // Languages & layouts.
        row(SettingsKeys.LANGUAGES_ADD, res(R.string.lang_add), R.string.sk_languages_add, SettingsPage.LANGUAGES, target = SettingsSearchTarget.Page(SettingsPage.ALL_LANGUAGES))
        row(SettingsKeys.LANGUAGES_SWITCH_HINT, res(R.string.lang_switch_hint_title), R.string.sk_languages_switch, SettingsPage.LANGUAGES)
        row(
            SettingsKeys.PACKS_MOBILE_DATA, res(R.string.settings_pack_mobile_data), R.string.sk_packs_mobile_data, SettingsPage.LANGUAGES,
            hosts = listOf(on(SettingsPage.LANGUAGES), on(SettingsPage.ADVANCED)),
            toggle = SettingsToggle({ it.packUpdatesOnMobileData }, { s, on -> s.copy(packUpdatesOnMobileData = on) }),
        )
        for (code in LanguageRules.KNOWN) {
            val enabledNow = enabled(code)
            row(
                SettingsKeys.language(SettingsKeys.LANGUAGE_ROW, code), EntryTitle.Language(code), R.string.sk_language_row, SettingsPage.LANGUAGES,
                hosts = listOf(on(SettingsPage.LANGUAGES), on(SettingsPage.ALL_LANGUAGES)),
                // A language that is off cannot be opened: its row on "All languages" is where it is turned on.
                target = SettingsSearchTarget.Page(if (enabledNow) SettingsPage.LANGUAGE else SettingsPage.ALL_LANGUAGES, code.takeIf { enabledNow }),
                language = code,
            )
        }

        // One language's own page and the per-language rows of Typing & autocorrect.
        for (code in LanguageRules.KNOWN) {
            if (!enabled(code)) continue
            val languagePage = SettingsSearchTarget.Page(SettingsPage.LANGUAGE, code)
            fun languageRow(base: String, title: EntryTitle, kw: Int) = row(
                SettingsKeys.language(base, code), title, kw, SettingsPage.LANGUAGE, hosts = listOf(on(SettingsPage.LANGUAGE, code)),
                target = languagePage, language = code,
            )
            languageRow(SettingsKeys.LANG_MODE, EntryTitle.WithLanguage(R.string.lang_how_header, code), R.string.sk_lang_mode)
            if (LanguageTyping.cards(code).isNotEmpty()) {
                languageRow(SettingsKeys.LANG_NUMERALS, EntryTitle.WithLanguage(R.string.settings_numerals_title, code), R.string.sk_lang_numerals)
            }
            if (KeyLayouts.hasLatinLayouts(code)) {
                languageRow(SettingsKeys.LANG_KEY_LAYOUT, EntryTitle.WithLanguage(R.string.settings_key_layout_title, code), R.string.sk_lang_key_layout)
            }
            languageRow(SettingsKeys.LANG_REMOVE, EntryTitle.Remove(code), R.string.sk_lang_remove)
        }
        for (code in LanguageRules.KNOWN) {
            if (settings != null && code !in TypingSettings.suggestionLanguages(settings)) continue
            row(
                SettingsKeys.language(SettingsKeys.LANG_SUGGESTIONS, code), EntryTitle.WithLanguage(R.string.settings_show_candidates, code),
                R.string.sk_lang_suggestions, SettingsPage.TYPING, hosts = listOf(on(SettingsPage.TYPING), on(SettingsPage.LANGUAGE, code)),
                toggle = SettingsToggle(
                    { it.language(code)?.showTransliterationCandidates ?: true },
                    { s, on -> TypingSettings.withSuggestions(s, code, on) },
                ),
                language = code,
            )
        }
        for (code in TypingSettings.AUTOCORRECT_LANGUAGES) {
            row(
                SettingsKeys.language(SettingsKeys.LANG_AUTOCORRECT, code), EntryTitle.WithLanguage(R.string.typing_autocorrect_header, code),
                R.string.sk_lang_autocorrect, SettingsPage.TYPING,
                toggle = SettingsToggle({ TypingSettings.autocorrect(it, code) }, { s, on -> TypingSettings.withAutocorrect(s, code, on) }),
                language = code,
            )
        }
        for (code in TypingSettings.SUGGESTION_ONLY_LANGUAGES) {
            if (!enabled(code)) continue
            row(
                SettingsKeys.language(SettingsKeys.LANG_AUTOCORRECT_NOTE, code), EntryTitle.WithLanguage(R.string.typing_autocorrect_header, code),
                R.string.sk_lang_autocorrect, SettingsPage.TYPING, language = code,
            )
        }

        // Typing & autocorrect.
        row(
            SettingsKeys.TYPING_NEXT_WORD, res(R.string.settings_next_word), R.string.sk_typing_next_word, SettingsPage.TYPING,
            toggle = SettingsToggle({ it.nextWordPredictions }, { s, on -> s.copy(nextWordPredictions = on) }),
        )
        row(
            SettingsKeys.TYPING_LEARN_WORDS, res(R.string.settings_learn_words), R.string.sk_typing_learn, SettingsPage.TYPING,
            toggle = SettingsToggle({ it.learnWords }, { s, on -> s.copy(learnWords = on) }),
        )

        // Keys & layout.
        row(SettingsKeys.KEYS_HEIGHT, res(R.string.keys_height_title), R.string.sk_keys_height, SettingsPage.KEYS_LAYOUT)
        row(
            SettingsKeys.KEYS_NUMBER_ROW, res(R.string.settings_number_row), R.string.sk_keys_number_row, SettingsPage.KEYS_LAYOUT,
            toggle = SettingsToggle({ it.numberRow }, { s, on -> s.copy(numberRow = on) }),
        )
        row(
            SettingsKeys.KEYS_KEY_PREVIEW, res(R.string.settings_key_preview), R.string.sk_keys_preview, SettingsPage.KEYS_LAYOUT,
            toggle = SettingsToggle({ it.keyPreviewEnabled }, { s, on -> s.copy(keyPreviewEnabled = on) }),
        )
        row(SettingsKeys.KEYS_MODE, res(R.string.keys_mode_title), R.string.sk_keys_mode, SettingsPage.KEYS_LAYOUT)
        row(
            SettingsKeys.KEYS_HAPTICS, res(R.string.settings_haptics), R.string.sk_keys_haptics, SettingsPage.KEYS_LAYOUT,
            toggle = SettingsToggle({ it.hapticsEnabled }, { s, on -> s.copy(hapticsEnabled = on) }),
        )

        // Voice typing.
        row(
            SettingsKeys.VOICE_ENABLE, res(R.string.settings_voice_typing_switch), R.string.sk_voice_enable, SettingsPage.VOICE,
            toggle = SettingsToggle({ it.voiceTypingEnabled }, { s, on -> s.copy(voiceTypingEnabled = on) }),
        )
        row(
            SettingsKeys.VOICE_FOLLOW_UPS, res(R.string.settings_voice_follow_ups), R.string.sk_voice_follow_ups, SettingsPage.VOICE,
            toggle = SettingsToggle({ it.voiceFollowUps }, { s, on -> s.copy(voiceFollowUps = on) }, enabled = { it.voiceTypingEnabled }),
        )
        row(
            SettingsKeys.VOICE_INSERT_IN, res(R.string.settings_voice_insert_in), R.string.sk_voice_insert_in, SettingsPage.VOICE,
            target = SettingsSearchTarget.Page(SettingsPage.VOICE_INSERT_LANGUAGE),
        )

        // Account (drawn by the activity), the personal dictionary, Advanced and About.
        row(SettingsKeys.ACCOUNT_SIGN_IN, res(R.string.acct_sign_in), R.string.sk_account_sign_in, SettingsPage.ACCOUNT, ACCOUNT, hostOwned = true)
        row(SettingsKeys.ACCOUNT_SIGN_OUT, res(R.string.acct_sign_out), R.string.sk_account_sign_out, SettingsPage.ACCOUNT, ACCOUNT, hostOwned = true)
        row(SettingsKeys.ACCOUNT_PLANS, res(R.string.plans_title), R.string.sk_account_plans, SettingsPage.ACCOUNT, ACCOUNT, hostOwned = true)
        row(SettingsKeys.DICTIONARY_ADD, res(R.string.pd_add_action), R.string.sk_dict_add, SettingsPage.DICTIONARY)
        row(SettingsKeys.DICTIONARY_CLEAR, res(R.string.pd_clear_learned_title), R.string.sk_dict_clear, SettingsPage.DICTIONARY)
        row(SettingsKeys.DICTIONARY_SYNC, res(R.string.sync_dict_title), R.string.sk_dict_sync, SettingsPage.DICTIONARY, hostOwned = true)
        row(SettingsKeys.ADVANCED_RESET, res(R.string.settings_reset), R.string.sk_advanced_reset, SettingsPage.ADVANCED, APP)
        row(SettingsKeys.ABOUT_VERSION, res(R.string.settings_about_version), R.string.sk_about_version, SettingsPage.ABOUT, APP)
        row(SettingsKeys.ABOUT_CORE, res(R.string.settings_about_core), R.string.sk_about_core, SettingsPage.ABOUT, APP)
        row(SettingsKeys.ABOUT_PRIVACY_NOTICE, res(R.string.settings_about_privacy_notice), R.string.sk_about_privacy, SettingsPage.ABOUT, APP)
        row(SettingsKeys.ABOUT_WORD_LISTS, res(R.string.settings_about_word_lists), R.string.sk_about_word_lists, SettingsPage.ABOUT, APP)
        return out
    }
}
