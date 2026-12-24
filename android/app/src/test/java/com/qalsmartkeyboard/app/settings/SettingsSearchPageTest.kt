package com.qalsmartkeyboard.app.settings

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.FakePersonalWords
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.SettingsScreen
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * The settings search page (U3.7) through the real [SettingsScreen] and a real [SettingsRepository]: finding a setting by
 * its title and by a synonym (in every UI language), the highlight, the inline switches, opening a result's page, Back,
 * and the empty states.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class SettingsSearchPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dir: File = Files.createTempDirectory("settings-search").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)) // see SettingsScreenTest
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )

    private var privacyOpens = 0
    private var passwordOpens = 0
    private var setupRuns = 0

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun show() = compose.setContent {
        val settings by repository.settings.collectAsState(initial = KeyboardSettings.DEFAULT)
        SettingsScreen(
            settings, repository,
            onOpenPrivacy = { privacyOpens++ },
            onOpenPasswordManager = { passwordOpens++ },
            onRunSetup = { setupRuns++ },
            personalWords = FakePersonalWords(),
            accountContent = { Text("Account page") },
            appVersion = "1.0",
            coreVersion = "0.1.0",
        )
    }

    private fun stored(): KeyboardSettings = runBlocking { repository.current() }

    private fun waitFor(condition: (KeyboardSettings) -> Boolean) = compose.waitUntil(5_000) { condition(stored()) }

    private fun systemBack() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun openSearch() {
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG).performClick()
        compose.onNodeWithTag(SETTINGS_SEARCH_FIELD_TAG).assertExists()
    }

    private fun type(query: String) = compose.onNodeWithTag(SETTINGS_SEARCH_FIELD_TAG).performTextReplacement(query)

    private fun result(id: String) = compose.onNodeWithTag(searchResultTag(id))

    private fun onHub() = compose.onNodeWithTag(SETTINGS_SEARCH_TAG).assertExists()

    private fun rowText(id: String) = result(id).fetchSemanticsNode().config[SemanticsProperties.Text]

    private fun highlighted(id: String): List<IntRange> =
        rowText(id).first().spanStyles.map { it.start until it.end }

    // ---------------------------------------------------------------- the page

    @Test fun theHubFieldOpensTheSearchAndBackReturnsToTheHub() {
        show()
        openSearch()
        compose.onNodeWithTag(SETTINGS_SEARCH_HINT_TAG).assertExists()
        systemBack()
        onHub()
        compose.onAllNodesWithTag(SETTINGS_SEARCH_FIELD_TAG).assertCountEquals(0)
        openSearch()
        compose.onNodeWithContentDescription("Back").performClick() // the bar's arrow
        onHub()
    }

    @Test fun anEmptyQuerySuggestsAFewSettings() {
        show()
        openSearch()
        compose.onNodeWithText("TRY").assertExists()
        compose.onNodeWithText("Key height").performClick() // a suggestion fills the field
        result("keys.height").assertExists()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithTag(SETTINGS_SEARCH_HINT_TAG).assertExists()
    }

    @Test fun noMatchSaysSoClearly() {
        show()
        openSearch()
        type("zzzqqq")
        compose.onNodeWithTag(SETTINGS_SEARCH_NONE_TAG).assertExists()
        compose.onNodeWithText("No settings found").assertExists()
        compose.onNodeWithText("Try another word, for example keys, voice or language.").assertExists()
        compose.onAllNodesWithTag(searchResultTag("keys.haptics")).assertCountEquals(0)
    }

    // ---------------------------------------------------------------- matching

    @Test fun aTitleFindsTheSettingAndTheHeaderCountsTheResults() {
        show()
        openSearch()
        type("haptic")
        result("keys.haptics").assertExists()
        compose.onNode(hasText("RESULT", substring = true)).assertExists()
    }

    @Test fun aSynonymFindsTheSettingWithoutAHighlight() {
        show()
        openSearch()
        type("vibration")
        result("keys.haptics").assertExists()
        assertTrue(highlighted("keys.haptics").isEmpty())
    }

    @Test fun caseAndAccentsDoNotMatter() {
        show()
        openSearch()
        type("HAPTIC")
        result("keys.haptics").assertExists()
        type("háptìc")
        result("keys.haptics").assertExists()
    }

    @Test fun severalWordsNeedNotBeNextToEachOther() {
        show()
        openSearch()
        type("feedback haptic")
        result("keys.haptics").assertExists()
        type("haptic zzzqqq")
        compose.onNodeWithTag(SETTINGS_SEARCH_NONE_TAG).assertExists()
    }

    @Test fun aLanguageNameFindsItsRows() {
        show()
        openSearch()
        type("tigrinya")
        result("language:ti").assertExists()
        result("lang.mode:ti").assertExists()
        result("lang.autocorrect_note:ti").assertExists()
        result("language:am").assertDoesNotExist()
        type("ትግርኛ")
        result("language:ti").assertExists()
    }

    @Test fun theMatchedTextIsHighlightedInTheTitle() {
        show()
        openSearch()
        type("autoc")
        result("lang.autocorrect:en").assertExists()
        result("lang.autocorrect:om").assertExists()
        assertEquals("Autocorrect · English", rowText("lang.autocorrect:en").first().text)
        assertEquals(listOf(0 until 5), highlighted("lang.autocorrect:en"))
        assertEquals(listOf(0 until 5), highlighted("lang.autocorrect:om"))
        // The path is plain text.
        assertEquals("Keyboard › Typing & autocorrect", rowText("lang.autocorrect:en")[1].text)
        assertTrue(rowText("lang.autocorrect:en")[1].spanStyles.isEmpty())
        type("english")
        assertEquals(listOf(14 until 21), highlighted("lang.autocorrect:en"))
    }

    @Test fun aRowReadsItsTitlePathAndSwitchStateForTalkBack() {
        show()
        openSearch()
        type("haptic")
        val config = result("keys.haptics").fetchSemanticsNode().config
        assertEquals(listOf("Haptic feedback, Keyboard, Keys & layout"), config[SemanticsProperties.ContentDescription])
        assertEquals("On", config[SemanticsProperties.StateDescription])
        // A row without a switch has no state.
        type("height")
        assertEquals(null, result("keys.height").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test fun targetsAreAtLeast48dp() {
        show()
        openSearch()
        type("haptic")
        result("keys.haptics").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(searchToggleTag("keys.haptics")).assertTouchHeightIsEqualTo(48.dp).assertWidthIsAtLeast(48.dp) // the touch area, not the 32 dp switch
    }

    // ---------------------------------------------------------------- inline switches

    @Test fun theInlineSwitchChangesTheSettingAndStaysOnTheSearch() {
        show()
        openSearch()
        type("haptic")
        compose.onNodeWithTag(searchToggleTag("keys.haptics")).assertIsOn().performClick()
        waitFor { !it.hapticsEnabled }
        compose.waitForIdle()
        compose.onNodeWithTag(searchToggleTag("keys.haptics")).assertIsOff()
        assertEquals("Off", result("keys.haptics").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.onNodeWithTag(SETTINGS_SEARCH_FIELD_TAG).assertExists()
        compose.onNodeWithTag(searchToggleTag("keys.haptics")).performClick()
        waitFor { it.hapticsEnabled }
    }

    @Test fun aPerLanguageSwitchChangesThatLanguageOnly() {
        show()
        openSearch()
        type("autocorrect")
        compose.onNodeWithTag(searchToggleTag("lang.autocorrect:om")).assertIsOff().performClick()
        waitFor { it.autocorrectOromo }
        assertTrue(stored().autocorrectEnglish)
        compose.onNodeWithTag(searchToggleTag("lang.autocorrect:en")).performClick()
        waitFor { !it.autocorrectEnglish }
    }

    @Test fun theFollowUpSwitchIsDimmedWhileVoiceTypingIsOff() {
        runBlocking { repository.update { it.copy(voiceTypingEnabled = false) } }
        show()
        openSearch()
        type("grammar")
        compose.onNodeWithTag(searchToggleTag("voice.follow_ups")).assertIsNotEnabled()
        type("dictation")
        compose.onNodeWithTag(searchToggleTag("voice.enable")).assertIsOff().performClick()
        waitFor { it.voiceTypingEnabled }
        compose.waitForIdle()
        type("grammar")
        compose.onNodeWithTag(searchToggleTag("voice.follow_ups")).assertIsOn()
    }

    @Test fun aRowWithoutASwitchHasNone() {
        show()
        openSearch()
        type("key height")
        compose.onAllNodesWithTag(searchToggleTag("keys.height")).assertCountEquals(0)
    }

    // ---------------------------------------------------------------- opening a result

    private data class Case(val query: String, val id: String, val opened: () -> Unit)

    @Test fun tappingAResultOpensItsPageAndBackReturnsToTheHub() {
        show()
        val cases = listOf(
            Case("key height", "keys.height") { compose.onNodeWithTag(KEYS_PREVIEW_TAG).assertExists() },
            Case("number row", "keys.number_row") { compose.onNodeWithText("Haptic feedback").assertExists() },
            Case("next-word", "typing.next_word") { compose.onNodeWithText("Next-word suggestions").assertIsOn() },
            Case("tigrinya", "language:ti") { compose.onNodeWithTag(modeCardTag(TypingModeCard.TWO_KEY)).assertExists() },
            Case("remove tigrinya", "lang.remove:ti") { compose.onNodeWithTag(LANGUAGE_REMOVE_TAG).assertExists() },
            Case("grammar", "voice.follow_ups") { compose.onNodeWithText("Use voice typing").assertExists() },
            Case("insert dictation", "voice.insert_in") { compose.onNodeWithText("Type exactly what you said, with no translation").assertExists() },
            Case("add a language", "languages.add") { compose.onNodeWithText("Search languages").assertExists() },
            Case("mobile data", "packs.mobile_data") { compose.onNodeWithTag(LANGUAGE_MOBILE_DATA_TAG).assertExists() },
            Case("reset", "advanced.reset") { compose.onNodeWithText("Update language packs on mobile data").assertExists() },
            Case("learned words", "dictionary.clear_learned") { compose.onNodeWithText("Add a word").assertExists() },
            Case("sign out", "account.sign_out") { compose.onNodeWithText("Account page").assertExists() },
            Case("translate", "hub.translate") { compose.onNodeWithText("The default language for Translate in the keyboard.").assertExists() },
            Case("core engine", "about.core") { compose.onNodeWithText("0.1.0").assertExists() },
        )
        for (case in cases) {
            openSearch()
            type(case.query)
            result(case.id).performClick()
            compose.waitForIdle()
            compose.onAllNodesWithTag(SETTINGS_SEARCH_FIELD_TAG).assertCountEquals(0) // the search gives way to the page
            case.opened()
            systemBack() // Back from the page lands on the hub, not on the results
            onHub()
        }
    }

    @Test fun aResultOnTheHubGoesBackToTheHub() {
        show()
        openSearch()
        type("clipboard")
        result("hub.clipboard").performClick()
        onHub()
        compose.onAllNodesWithTag(SETTINGS_SEARCH_FIELD_TAG).assertCountEquals(0)
    }

    @Test fun screensTheActivityOwnsAreOpenedThroughItsCallbacks() {
        show()
        openSearch()
        type("privacy")
        result("hub.privacy").performClick()
        type("password manager")
        result("hub.passwords").performClick()
        type("keyboard setup")
        result("hub.setup").performClick()
        assertEquals(listOf(1, 1, 1), listOf(privacyOpens, passwordOpens, setupRuns))
    }

    @Test fun aLanguageThatIsOffLeadsToWhereItIsTurnedOn() {
        runBlocking { repository.setLanguageEnabled("ar", false) }
        show()
        openSearch()
        type("arabic")
        result("language:ar").performClick()
        compose.onNodeWithText("All languages").assertExists()
    }

    // ---------------------------------------------------------------- every UI language

    private fun synonymsOf(id: Int) = RuntimeEnvironment.getApplication().getString(id).split(Regex("[,\u1363]")).map { it.trim() }.filter { it.isNotEmpty() }

    /** One hit by title and one by synonym in the current UI language, the highlight on the title, and the page's own texts. */
    private fun findsByTitleAndSynonym() {
        val c = RuntimeEnvironment.getApplication()
        show()
        openSearch()
        val checks = listOf(
            Triple("keys.haptics", R.string.settings_haptics, R.string.sk_keys_haptics),
            Triple("typing.next_word", R.string.settings_next_word, R.string.sk_typing_next_word),
            Triple("hub.clipboard", R.string.settings_clipboard_history, R.string.sk_hub_clipboard),
            Triple("keys.height", R.string.keys_height_title, R.string.sk_keys_height),
        )
        for ((id, titleRes, wordsRes) in checks) {
            val title = c.getString(titleRes)
            type(title)
            result(id).assertExists()
            assertEquals("the title is highlighted from its start", 0, highlighted(id).first().first)
            val firstWord = title.split(' ').first { it.isNotBlank() }
            type(firstWord)
            result(id).assertExists()
            val synonym = synonymsOf(wordsRes).first { s -> s.split(' ').none { title.contains(it, ignoreCase = true) } }
            type(synonym)
            result(id).assertExists()
            assertTrue("a synonym is not highlighted in the title ($id, $synonym)", highlighted(id).isEmpty())
        }
        // The page's own strings are translated, not left in English.
        for (res in listOf(R.string.settings_search_hint_body, R.string.settings_search_none_title)) {
            assertFalse(c.getString(res).isBlank())
        }
        type("")
        compose.onNodeWithText(c.getString(R.string.settings_search_hint_body)).assertExists()
        type("zzzqqq")
        compose.onNodeWithText(c.getString(R.string.settings_search_none_title)).assertExists()
    }

    @Test fun englishFindsByTitleAndSynonym() = findsByTitleAndSynonym()

    @Test @Config(qualifiers = "am-w360dp-h3000dp")
    fun amharicFindsByTitleAndSynonym() = findsByTitleAndSynonym()

    @Test @Config(qualifiers = "ti-w360dp-h3000dp")
    fun tigrinyaFindsByTitleAndSynonym() = findsByTitleAndSynonym()

    @Test @Config(qualifiers = "om-w360dp-h3000dp")
    fun oromoFindsByTitleAndSynonym() = findsByTitleAndSynonym()

    @Test @Config(qualifiers = "am-w360dp-h3000dp")
    fun aGeezQueryIsAPlainSubstringMatch() {
        val c = RuntimeEnvironment.getApplication()
        show()
        openSearch()
        val title = c.getString(R.string.keys_height_title)
        val word = title.split(' ').first()
        type(word.drop(1)) // not from the start of the word: a plain substring, not a prefix match
        result("keys.height").assertExists()
        assertEquals(listOf(1 until word.length), highlighted("keys.height"))
        compose.onAllNodesWithText(c.getString(R.string.settings_search_none_title)).assertCountEquals(0)
    }
}
