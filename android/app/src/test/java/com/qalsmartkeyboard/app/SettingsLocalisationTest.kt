package com.qalsmartkeyboard.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.settings.languageRowTag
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
 * ADR 0032: the settings (hub, App language, Languages & layouts, a language page, Preferences, Advanced; ADR 0036, U3.4) render in Amharic, Tigrinya
 * and Afaan Oromoo with no missing resource; App language names every option in its own language.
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
        compose.setContent { SettingsScreen(KeyboardSettings.DEFAULT, repository, dictionaryContent = {}) } // no native core on the JVM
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
        // App language: every option in its own language.
        compose.onNodeWithText(c.getString(R.string.settings_app_language_title)).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.settings_app_language_system)).assertExists()
        for (self in listOf("English", "አማርኛ", "ትግርኛ", "Afaan Oromoo")) compose.onNodeWithText(self).assertExists()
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
        for (id in listOf(R.string.lang_card_phonetic, R.string.lang_card_two_key, R.string.lang_card_long_press, R.string.lang_numerals_western, R.string.lang_numerals_ethiopic)) {
            compose.onNodeWithText(c.getString(id)).performScrollTo().assertExists()
        }
        compose.onNodeWithText(c.getString(R.string.lang_remove, c.getString(com.qalsmartkeyboard.ime.R.string.language_name_am))).performScrollTo().assertExists()
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        compose.onNodeWithContentDescription(c.getString(R.string.zk_back)).performClick()
        compose.onNodeWithText(c.getString(R.string.settings_typing_title)).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.settings_key_height, KeyboardSettings.DEFAULT.keyHeightPercent)).assertExists()
        compose.onNodeWithContentDescription(c.getString(R.string.onb_back)).performClick()
        compose.onNodeWithText(c.getString(R.string.settings_advanced)).performScrollTo().performClick()
        compose.onNodeWithText(c.getString(R.string.settings_reset)).assertExists()
    }

    private companion object {
        /** The English texts of the strings U3.4 added, to prove each locale replaced them. */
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
}
