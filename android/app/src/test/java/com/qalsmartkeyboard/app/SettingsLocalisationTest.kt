package com.qalsmartkeyboard.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.settings.KEYS_PREVIEW_TAG
import com.qalsmartkeyboard.app.settings.SETTINGS_SEARCH_FIELD_TAG
import com.qalsmartkeyboard.app.settings.SETTINGS_SEARCH_HINT_TAG
import com.qalsmartkeyboard.app.settings.SETTINGS_SEARCH_NONE_TAG
import com.qalsmartkeyboard.app.settings.SETTINGS_SEARCH_TAG
import com.qalsmartkeyboard.app.settings.searchResultTag
import com.qalsmartkeyboard.app.settings.PD_CLEAR_TAG
import com.qalsmartkeyboard.app.settings.languageRowTag
import com.qalsmartkeyboard.app.settings.suggestionsOnlyRowTag
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.ime.KeyboardLabels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * ADR 0032: the settings (hub, Settings search U3.7, App language, Languages & layouts, a language page, Typing & autocorrect, Personal dictionary, Keys & layout, Advanced; ADR 0036, U3.4, U3.5, U3.6) render in Amharic, Tigrinya,
 * Afaan Oromoo and Arabic (right to left) with no missing resource; App language names every option in its own language.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h3000dp")
class SettingsLocalisationTest {
    @get:Rule val compose = createComposeRule()

    private val dir: File = Files.createTempDirectory("settings-l10n").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
        KeyboardLabels.reset()
    }

    private fun renders() {
        val c = RuntimeEnvironment.getApplication()
        val hubLanguages = c.getString(R.string.settings_languages_layouts_title)
        assertNotEquals("Languages & layouts", hubLanguages)
        compose.setContent { SettingsScreen(KeyboardSettings.DEFAULT, repository, personalWords = FakePersonalWords(PD_WORDS)) } // no native core on the JVM
        // Hub: the large title, the search field, the group headers and the new rows, all localised (no English left over).
        for (id in listOf(R.string.nav_settings, R.string.settings_search_title, R.string.settings_languages_layouts_title, R.string.settings_typing_title, R.string.settings_keys_title, R.string.settings_privacy_data_title)) {
            val text = c.getString(id)
            assertNotEquals("hub string $id is untranslated", EN_HUB[id], text)
            compose.onNodeWithText(text).performScrollTo().assertExists()
        }
        for (id in listOf(R.string.settings_group_keyboard, R.string.settings_group_tools, R.string.settings_group_account, R.string.settings_group_app)) {
            compose.onNodeWithText(c.getString(id).uppercase()).performScrollTo().assertExists()
        }
        for (id in listOf(R.string.settings_typing_summary, R.string.settings_keys_summary, R.string.settings_voice_summary_spoken, R.string.settings_privacy_data_summary)) {
            compose.onNodeWithText(c.getString(id)).performScrollTo().assertExists()
        }
        // Settings search (U3.7): the hint, a suggestion, a result with its count and path, and the empty state, all localised.
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_SEARCH_HINT_TAG).assertExists()
        compose.onNodeWithText(c.getString(R.string.settings_search_hint_body)).assertExists()
        compose.onNodeWithText(c.getString(R.string.settings_search_try_header).uppercase()).assertExists()
        compose.onNodeWithText(c.getString(R.string.keys_height_title)).performClick() // a suggestion
        compose.onNodeWithTag(searchResultTag("keys.height")).assertExists()
        val shown = compose.onAllNodes(SemanticsMatcher("a result") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("settings_search_result_") == true }).fetchSemanticsNodes().size
        compose.onNodeWithText(c.resources.getQuantityString(R.plurals.settings_search_results, shown, shown).uppercase()).assertExists()
        compose.onAllNodesWithText(c.getString(R.string.settings_group_keyboard) + " " + c.getString(R.string.settings_search_path_separator) + " " + c.getString(R.string.settings_keys_title)).onFirst().assertExists()
        compose.onNodeWithTag(SETTINGS_SEARCH_FIELD_TAG).performTextReplacement("zzzqqq")
        compose.onNodeWithTag(SETTINGS_SEARCH_NONE_TAG).assertExists()
        for (id in listOf(R.string.settings_search_none_title, R.string.settings_search_none_body, R.string.settings_search_hint_body, R.string.settings_search_try_header)) {
            assertNotEquals("Search string $id is untranslated", EN_SEARCH[id], c.getString(id))
        }
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        // App language: every option in its own language.
        compose.onNodeWithText(c.getString(R.string.settings_app_language_title)).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.settings_app_language_system)).assertExists()
        for (self in listOf("English", "አማርኛ", "ትግርኛ", "Afaan Oromoo", "العربية")) compose.onNodeWithText(self).assertExists()
        compose.onNodeWithContentDescription(c.getString(R.string.onb_back)).performClick() // the pages not yet restyled keep the old bar
        // Languages & layouts: the section labels, the add button and the switching hint.
        compose.onNodeWithText(hubLanguages).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.lang_active_header).uppercase()).assertExists()
        for (id in listOf(R.string.lang_add, R.string.lang_switch_hint_title, R.string.lang_packs_helper)) {
            compose.onNodeWithText(c.getString(id)).performScrollTo().assertExists()
        }
        for (code in listOf("am", "ti", "om", "en")) compose.onNodeWithTag(languageRowTag(code)).assertExists()
        // The Amharic page: the mode cards, numerals and Remove.
        compose.onNodeWithTag(languageRowTag("am")).performClick()
        compose.onNodeWithText(c.getString(R.string.lang_how_header).uppercase()).assertExists()
        for (id in listOf(R.string.lang_card_two_key, R.string.lang_card_long_press, R.string.lang_numerals_western, R.string.lang_numerals_ethiopic)) {
            compose.onNodeWithText(c.getString(id)).performScrollTo().assertExists()
        }
        compose.onNodeWithText(c.getString(R.string.lang_remove, c.getString(com.qalsmartkeyboard.ime.R.string.language_name_am))).performScrollTo().assertExists()
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        // Typing & autocorrect (U3.5): both group headers, the rows, the Amharic note and the dictionary button, all localised.
        compose.onNodeWithText(c.getString(R.string.settings_typing_title)).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.typing_suggestions_header).uppercase()).assertExists()
        compose.onNodeWithText(c.getString(R.string.typing_autocorrect_header).uppercase()).performScrollTo().assertExists()
        for (id in listOf(R.string.settings_next_word, R.string.settings_learn_words, R.string.typing_autocorrect_row_summary, R.string.typing_autocorrect_om_summary, R.string.typing_learned_note, R.string.typing_open_dictionary)) {
            compose.onNodeWithText(c.getString(id)).performScrollTo().assertExists()
        }
        for (code in listOf("am", "ti")) compose.onNodeWithTag(suggestionsOnlyRowTag(code)).performScrollTo().assertExists()
        assertNotEquals("Uses suggestions. Autocorrect is not available.", c.getString(R.string.typing_uses_suggestions))
        // Personal dictionary (U3.6): title, tabs with counts, search, filter, rows, the clear card, the add sheet and the confirmation.
        compose.onNodeWithText(c.getString(R.string.typing_open_dictionary)).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.pd_title)).assertExists()
        for (id in listOf(R.string.pd_search_hint, R.string.pd_filter_all, R.string.pd_clear_learned_title, R.string.pd_body)) {
            compose.onNodeWithText(c.getString(id)).performScrollTo().assertExists()
        }
        for (id in listOf(R.string.pd_tab_mine, R.string.pd_tab_learned)) compose.onNodeWithText(c.getString(id, 1)).assertExists()
        val summary = c.resources.getQuantityString(R.plurals.pd_clear_learned_summary, 1, 1)
        compose.onNodeWithText(summary).performScrollTo().assertExists()
        compose.onNodeWithText(c.getString(R.string.sync_dict_title).uppercase()).performScrollTo().assertExists()
        compose.onNodeWithContentDescription(c.getString(R.string.pd_add_action)).performClick()
        for (id in listOf(R.string.pd_add_title, R.string.pd_add_confirm, R.string.pd_cancel)) compose.onAllNodesWithText(c.getString(id)).onFirst().assertExists()
        compose.onAllNodesWithText(c.getString(R.string.pd_add_word_label)).onFirst().assertExists()
        compose.onNodeWithText(c.getString(R.string.pd_cancel)).performClick()
        compose.onNodeWithTag(PD_CLEAR_TAG).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.pd_clear_learned_question)).assertExists()
        compose.onNodeWithText(c.resources.getQuantityString(R.plurals.pd_clear_learned_message, 1, 1)).assertExists()
        compose.onNodeWithText(c.getString(R.string.pd_clear_learned_confirm)).assertExists()
        compose.onNodeWithText(c.getString(R.string.pd_cancel)).performClick()
        for (id in listOf(R.string.pd_tab_mine, R.string.pd_search_hint, R.string.pd_clear_learned_title, R.string.pd_add_title, R.string.pd_clear_learned_question, R.string.pd_mine_empty_title, R.string.pd_learned_empty_title, R.string.pd_no_match)) {
            assertNotEquals("Dictionary string $id is untranslated", EN_PD[id], c.getString(id))
        }
        assertNotEquals("Removes 1 word learned from typing", summary)
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        // Keys & layout (U3.5): the slider with its value, the rows, the keyboard mode (U2.9) and the live preview.
        compose.onNodeWithText(c.getString(R.string.settings_keys_title)).performScrollTo().performClick()
        val medium = c.getString(R.string.keys_height_medium)
        compose.onNodeWithText(c.getString(R.string.keys_height_value, medium, KeyboardSettings.DEFAULT.keyHeightPercent)).assertExists()
        for (id in listOf(R.string.keys_height_title, R.string.keys_height_short, R.string.keys_height_tall, R.string.settings_number_row, R.string.settings_key_preview, R.string.keys_key_preview_summary, R.string.keys_mode_title, R.string.keys_mode_full, R.string.keys_mode_one_handed, R.string.keys_mode_floating, R.string.keys_mode_note_portrait, R.string.settings_haptics)) {
            compose.onAllNodesWithText(c.getString(id)).onFirst().performScrollTo().assertExists()
        }
        for (id in listOf(R.string.keys_height_title, R.string.keys_height_medium, R.string.keys_mode_title, R.string.keys_preview_header)) {
            assertNotEquals("Keys string $id is untranslated", EN_KEYS[id], c.getString(id))
        }
        compose.onNodeWithTag(KEYS_PREVIEW_TAG).assertContentDescriptionEquals(c.getString(R.string.keys_preview_description, KeyboardSettings.DEFAULT.keyHeightPercent))
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        compose.onNodeWithText(c.getString(R.string.settings_advanced)).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.settings_reset)).assertExists()
    }

    private companion object {
        val PD_WORDS = listOf(PersonalWord("en", "zekey", added = true), PersonalWord("en", "hello", added = false))
        val EN_PD = mapOf(
            R.string.pd_tab_mine to "My words · %1\$d",
            R.string.pd_search_hint to "Search words",
            R.string.pd_clear_learned_title to "Clear learned words",
            R.string.pd_add_title to "Add a word",
            R.string.pd_clear_learned_question to "Clear learned words?",
            R.string.pd_mine_empty_title to "No words of your own yet",
            R.string.pd_learned_empty_title to "Nothing learned yet",
            R.string.pd_no_match to "No words match.",
        )

        /** The English texts of the strings U3.4 added, to prove each locale replaced them. */
        val EN_KEYS = mapOf(
            R.string.keys_height_title to "Key height",
            R.string.keys_height_medium to "Medium",
            R.string.keys_mode_title to "Keyboard mode",
            R.string.keys_preview_header to "Live preview",
        )
        val EN_SEARCH = mapOf(
            R.string.settings_search_none_title to "No settings found",
            R.string.settings_search_none_body to "Try another word, for example keys, voice or language.",
            R.string.settings_search_hint_body to "Find a setting by its name or by what it does.",
            R.string.settings_search_try_header to "Try",
        )
        val EN_HUB = mapOf(
            R.string.nav_settings to "Settings",
            R.string.settings_search_title to "Search settings",
            R.string.settings_languages_layouts_title to "Languages & layouts",
            R.string.settings_typing_title to "Typing & autocorrect",
            R.string.settings_keys_title to "Keys & layout",
            R.string.settings_privacy_data_title to "Privacy & data",
        )
    }

    @Test @Config(qualifiers = "am-w411dp-h3000dp")
    fun amharic() = renders()

    @Test @Config(qualifiers = "ti-w411dp-h3000dp")
    fun tigrinya() = renders()

    @Test @Config(qualifiers = "om-w411dp-h3000dp")
    fun oromo() = renders()

    @Test @Config(qualifiers = "ar-ldrtl-w411dp-h3000dp")
    fun arabic() = renders()
}
