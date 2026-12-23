package com.qalsmartkeyboard.app.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.SettingsScreen
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.NumeralStyle
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.ime.FidelVariant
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
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * The redesigned settings (ADR 0036, U3.4) on the JVM (Robolectric), backed by a real [SettingsRepository]: the hub with
 * its grouped rows and search field, navigation and Back, the Languages & layouts page (order, drag, Default badge,
 * packs switch, "Add a language") and the language page (mode cards, numerals, suggestions, Remove with its guard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class SettingsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dir: File = Files.createTempDirectory("settings-ui").toFile()
    // One thread: on Windows a DataStore write's tmp -> file rename fails (AccessDeniedException) while a parallel read
    // still holds the file open; Linux allows it, so this flaked only on the dev PC.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )

    private var backToTyping = 0
    private var setupRuns = 0
    private var privacyOpens = 0
    private var passwordOpens = 0

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun show(
        keyboardReady: Boolean = true,
        fromKeyboard: Boolean = false,
        dictionaryWords: Int? = null,
    ) = compose.setContent {
        val settings by repository.settings.collectAsState(initial = KeyboardSettings.DEFAULT)
        SettingsScreen(
            settings, repository,
            keyboardReady = keyboardReady,
            fromKeyboard = fromKeyboard,
            onBackToTyping = { backToTyping++ },
            onRunSetup = { setupRuns++ },
            onOpenPrivacy = { privacyOpens++ },
            onOpenPasswordManager = { passwordOpens++ },
            dictionaryContent = {}, // no native core on the JVM
            accountContent = { androidx.compose.material3.Text("Account page") },
            dictionaryWordCount = { dictionaryWords },
            appVersion = "1.0",
            coreVersion = "0.1.0",
        )
    }

    private fun stored(): KeyboardSettings = runBlocking { repository.current() }

    private fun waitFor(condition: (KeyboardSettings) -> Boolean) = compose.waitUntil(5_000) { condition(stored()) }

    private fun systemBack() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun hasTextOrChild(text: String) = hasText(text) or hasAnyDescendant(hasText(text))

    /** Runs a TalkBack custom action (Move up / Move down) of the node tagged [tag]. */
    private fun customAction(tag: String, label: String) {
        val actions = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnUiThread { assertTrue(actions.first { it.label == label }.action()) }
    }

    private fun customActionLabels(tag: String) =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }

    private fun openLanguages() = compose.onNodeWithText("Languages & layouts").performClick()

    private fun openLanguage(code: String) {
        openLanguages()
        compose.onNodeWithTag(languageRowTag(code)).performClick()
    }

    private fun home() = compose.onNodeWithTag(SETTINGS_SEARCH_TAG).assertExists()

    // ---------------------------------------------------------------- hub

    @Test fun theHubShowsLargeTitleSearchAndFourGroups() {
        show()
        compose.onAllNodesWithText("Settings").assertCountEquals(1) // the large bar's title only
        home()
        compose.onNodeWithText("Search settings").assertExists()
        for (header in listOf("KEYBOARD", "AI AND TOOLS", "ACCOUNT AND PRIVACY", "APP")) compose.onNodeWithText(header).assertExists()
        // The theme strip moved to the Themes tab.
        compose.onAllNodesWithText("View more").assertCountEquals(0)
    }

    @Test fun hubRowsSummariseTheirRealValues() {
        show(dictionaryWords = 128)
        compose.onNodeWithText("አማርኛ, ትግርኛ, Afaan Oromoo, English").assertExists()
        compose.onNodeWithText("Suggestions, autocorrect, learning").assertExists()
        compose.onNodeWithText("Height, number row, haptics").assertExists()
        compose.onNodeWithText("On · insert as spoken").assertExists()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("128 words").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Automatic").assertExists() // Translate into
        compose.onNodeWithText("Sign in").assertExists() // signed out
        compose.onNodeWithText("Consents, history, export, delete").assertExists()
    }

    @Test fun theVoiceSummaryFollowsTheSettings() {
        runBlocking { repository.update { it.copy(voiceInsertLanguage = "ti") } }
        show()
        compose.onNodeWithText("On · insert in Tigrinya").assertExists()
        runBlocking { repository.update { it.copy(voiceTypingEnabled = false) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Off").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun clipboardHistoryIsAnInlineSwitchOnTheHub() {
        show()
        compose.onNodeWithText("Clipboard history").assertIsOn().performClick()
        waitFor { !it.clipboardHistoryEnabled }
        compose.waitForIdle()
        compose.onNodeWithText("Clipboard history").assertIsOff()
    }

    /** Every entry of the old home is still reachable: here, or in the Create tab / Themes tab (see SettingsHome). */
    @Test fun everyHubRowOpensItsPage() {
        show()
        compose.onNodeWithText("Typing & autocorrect").performClick()
        compose.onNodeWithText("Haptic feedback").assertIsOn()
        systemBack()
        compose.onNodeWithText("Keys & layout").performClick() // the same page until U3.5 splits it
        compose.onNodeWithText("Haptic feedback").assertIsOn()
        systemBack()
        compose.onNodeWithText("Voice typing").performClick()
        compose.onNodeWithText("Use voice typing").assertExists()
        systemBack()
        compose.onNodeWithText("Personal dictionary").performClick()
        compose.onNodeWithText("Dictionary").assertExists()
        systemBack()
        compose.onNodeWithText("Translate into").performClick()
        compose.onNodeWithText("The default language for Translate in the keyboard.").assertExists()
        systemBack()
        compose.onNodeWithText("Account").performClick()
        compose.onNodeWithText("Account page").assertExists()
        systemBack()
        compose.onNodeWithText("App language").performClick()
        compose.onNodeWithText("System default").assertExists()
        systemBack()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNodeWithText("Reset to defaults").assertExists()
        systemBack()
        compose.onNodeWithText("About").performClick()
        compose.onNodeWithText("0.1.0").assertExists()
        systemBack()
        home()
        compose.onNodeWithText("Privacy & data").performClick()
        compose.onNodeWithText("Zekey Password Manager").performClick()
        compose.onNodeWithText("Keyboard setup").performClick()
        assertEquals(listOf(1, 1, 1), listOf(privacyOpens, passwordOpens, setupRuns))
    }

    @Test fun theSearchFieldOpensTheStubPage() {
        show()
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG).performClick()
        compose.onNodeWithText("Search is coming soon. For now, open a group from the Settings page.").assertExists()
        systemBack()
        home()
    }

    @Test fun theSetupRowSaysSoOnlyWhileTheKeyboardIsNotReady() {
        show(keyboardReady = false)
        compose.onNodeWithText("Finish setting up the keyboard").assertExists()
        compose.onNodeWithText("Keyboard setup").performClick()
        assertEquals(1, setupRuns)
    }

    @Test fun whenReadyTheSetupRowHasNoWarning() {
        show(keyboardReady = true)
        compose.onAllNodesWithText("Finish setting up the keyboard").assertCountEquals(0)
        compose.onNodeWithText("Keyboard setup").performClick()
        assertEquals(1, setupRuns)
    }

    // ---------------------------------------------------------------- navigation

    @Test fun subPagesOpenAndBackReturnsHome() {
        show()
        compose.onNodeWithText("Typing & autocorrect").performClick()
        compose.onNodeWithText("Haptic feedback").assertIsOn()
        compose.onNodeWithText("Haptic feedback").performClick() // the whole row toggles
        waitFor { !it.hapticsEnabled }
        systemBack()
        home()

        compose.onNodeWithText("Advanced").performClick()
        compose.onNodeWithText("Update language packs on mobile data").assertIsOff()
        compose.onNodeWithContentDescription("Back").performClick() // the bar's arrow
        home()

        compose.onNodeWithText("Translate into").performClick()
        compose.onNodeWithText("English, or Amharic for English text").assertExists()
        compose.onNodeWithText("ትግርኛ").performClick()
        waitFor { it.aiPreferredTarget == "ti" }
        systemBack()
        compose.onNodeWithText("Tigrinya").assertExists() // the row's summary
    }

    /** ADR 0035: the keyboard's clipboard history is also a Preferences switch, on by default. */
    @Test fun clipboardHistorySwitchIsOnByDefaultAndToggles() {
        show()
        compose.onNodeWithText("Typing & autocorrect").performClick()
        compose.onNodeWithText("Clipboard history").performScrollTo().assertIsOn()
        compose.onNodeWithText("Recent copies, kept for 1 hour in memory only").assertExists()
        compose.onNodeWithText("Clipboard history").performClick()
        waitFor { !it.clipboardHistoryEnabled }
    }

    /** ADR 0049 D6: the dictation follow-up switch and the "Insert dictation in" language live on the Voice typing page. */
    @Test fun voiceTypingPageHasTheFollowUpSwitchAndTheInsertLanguage() {
        show()
        compose.onNodeWithText("Voice typing").performClick()
        compose.onNodeWithText("Offer Fix grammar / Translate after dictation").assertIsOn()
        compose.onNodeWithText("As spoken").assertExists() // the "Insert dictation in" row's summary
        compose.onNodeWithText("Offer Fix grammar / Translate after dictation").performClick()
        waitFor { !it.voiceFollowUps }
        assertEquals(null, stored().voiceInsertLanguage)

        compose.onNodeWithText("Insert dictation in").performClick()
        compose.onNodeWithText("ትግርኛ").performClick()
        waitFor { it.voiceInsertLanguage == "ti" }
        systemBack()
        compose.onNodeWithText("Tigrinya").assertExists() // the row's summary

        compose.onNodeWithText("Insert dictation in").performClick()
        compose.onNodeWithText("As spoken").performClick()
        waitFor { it.voiceInsertLanguage == null }
    }

    @Test fun theFollowUpAndInsertRowsAreDisabledWhileVoiceTypingIsOff() {
        runBlocking { repository.update { it.copy(voiceTypingEnabled = false) } }
        show()
        compose.onNodeWithText("Voice typing").performClick()
        compose.onNodeWithText("Offer Fix grammar / Translate after dictation").assertIsNotEnabled()
        compose.onNodeWithText("Insert dictation in").performClick() // dimmed and inert: no picker opens
        compose.onNodeWithText("Offer Fix grammar / Translate after dictation").assertExists()
        compose.onNodeWithText("Use voice typing").performClick()
        waitFor { it.voiceTypingEnabled }
        compose.onNodeWithText("Offer Fix grammar / Translate after dictation").assertIsEnabled()
    }

    @Test fun fromTheKeyboardTheArrowAndBackReturnToTyping() {
        show(fromKeyboard = true)
        compose.onNodeWithContentDescription("Back to typing").performClick()
        assertEquals(1, backToTyping)
        openLanguages()
        systemBack() // a page first goes back to the hub
        assertEquals(1, backToTyping)
        systemBack()
        assertEquals(2, backToTyping)
    }

    @Test fun resetAsksFirst() {
        runBlocking { repository.update { it.copy(hapticsEnabled = false, crashReports = false) } }
        show()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNodeWithText("Reset to defaults").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(false, stored().hapticsEnabled)
        compose.onNodeWithText("Reset to defaults").performClick()
        compose.onNodeWithText("Reset").performClick()
        waitFor { it.hapticsEnabled }
        assertEquals(false, stored().crashReports) // a privacy decision survives the reset
    }

    // ---------------------------------------------------------------- account row

    @Test fun signedOutFromTheKeyboardTheAccountRowSignsIn() {
        var signIns = 0
        compose.setContent {
            SettingsScreen(
                KeyboardSettings.DEFAULT, repository,
                fromKeyboard = true,
                onSignIn = { signIns++ },
                dictionaryContent = {},
                appVersion = "1.0",
            )
        }
        compose.onNodeWithText("Not signed in").assertDoesNotExist()
        compose.onNodeWithText("Account").performClick() // summary "Sign in"; straight to the sign-in screen
        assertEquals(1, signIns)
        compose.onNodeWithText("You are not signed in. Typing works without an account.").assertDoesNotExist()
    }

    @Test fun signedInTheAccountRowNamesWhoAndOpensTheAccountPage() {
        compose.setContent {
            SettingsScreen(
                KeyboardSettings.DEFAULT, repository,
                account = com.qalsmartkeyboard.app.auth.AccountStatus.Registered,
                accountLabel = "z•••@example.com",
                dictionaryContent = {},
                accountContent = { androidx.compose.material3.Text("Sign out") },
                appVersion = "1.0",
            )
        }
        compose.onNodeWithText("z•••@example.com").performClick()
        compose.onNodeWithText("Sign out").assertExists() // the account page
    }

    // ---------------------------------------------------------------- Languages & layouts

    @Test fun languagesListsTheActiveLanguagesWithNamesAndHowTheyType() {
        show()
        openLanguages()
        compose.onNodeWithText("ACTIVE · DRAG TO REORDER").assertExists()
        compose.onNodeWithText("አማርኛ · Amharic").assertExists()
        compose.onNodeWithText("ትግርኛ · Tigrinya").assertExists()
        compose.onNodeWithText("Afaan Oromoo · Oromo").assertExists()
        compose.onNodeWithText("English").assertExists() // no repeated English name
        compose.onNodeWithTag(languageRowTag("am")).assert(hasTextOrChild("Phonetic · selam → ሰላም"))
        compose.onNodeWithTag(languageRowTag("en")).assert(hasTextOrChild("QWERTY · autocorrect on"))
        compose.onNodeWithTag(languageRowTag("om")).assert(hasTextOrChild("QWERTY · autocorrect off"))
        compose.onAllNodesWithTag(languageRowTag("ar")).assertCountEquals(0) // not enabled
        compose.onAllNodesWithTag(languageHandleTag("am"), useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("Add a language").assertExists()
        compose.onNodeWithText("Long-press 🌐 for language & mode").assertExists()
    }

    @Test fun theDefaultBadgeSitsOnTheFirstLanguageAndFollowsReorder() {
        show()
        openLanguages()
        compose.onAllNodesWithTag(LANGUAGE_DEFAULT_BADGE_TAG, useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag(languageRowTag("am")).assert(hasTextOrChild("Default"))
        customAction(languageRowTag("ti"), "Move Tigrinya up")
        waitFor { it.enabledLanguages.first() == "ti" }
        compose.waitForIdle()
        compose.onNodeWithTag(languageRowTag("ti")).assert(hasTextOrChild("Default"))
        compose.onAllNodesWithTag(LANGUAGE_DEFAULT_BADGE_TAG, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun reorderByTalkBackActionsMovesBetweenEnabledLanguagesAndPersists() {
        show()
        openLanguages()
        assertFalse("Move Amharic up" in customActionLabels(languageRowTag("am")))
        assertFalse("Move English down" in customActionLabels(languageRowTag("en")))
        customAction(languageRowTag("ti"), "Move Tigrinya up")
        waitFor { it.enabledLanguages == listOf("ti", "am", "om", "en") }
        compose.waitForIdle()
        assertFalse("Move Tigrinya up" in customActionLabels(languageRowTag("ti")))
        customAction(languageRowTag("am"), "Move Amharic down")
        waitFor { it.enabledLanguages == listOf("ti", "om", "am", "en") }
    }

    @Test fun reorderSkipsADisabledLanguage() {
        runBlocking { repository.setLanguageEnabled("ti", false) }
        show()
        openLanguages()
        compose.onAllNodesWithTag(languageRowTag("ti")).assertCountEquals(0)
        customAction(languageRowTag("om"), "Move Afaan Oromoo up")
        waitFor { it.enabledLanguages == listOf("om", "am", "en") }
    }

    @Test fun draggingTheHandleReordersAndPersists() {
        show()
        openLanguages()
        val rowHeight = compose.onNodeWithTag(languageRowTag("am")).fetchSemanticsNode().size.height.toFloat()
        compose.onNodeWithTag(languageHandleTag("am"), useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, rowHeight * 0.1f)) }
            up()
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500) // the row settles for 180 ms, then the order is saved
        waitFor { it.enabledLanguages == listOf("ti", "am", "om", "en") }
        assertEquals("am", stored().languages.first { it.languageCode == "am" }.languageCode)
    }

    @Test fun addALanguageOpensTheListWhereTheLastLanguageCannotBeTurnedOff() {
        show()
        openLanguages()
        compose.onNodeWithText("Add a language").performClick()
        compose.onNodeWithText("All languages").assertExists()
        compose.onNodeWithText("አማርኛ").assertIsOn().performClick()
        compose.onNodeWithText("ትግርኛ").performClick()
        compose.onNodeWithText("Afaan Oromoo").performClick()
        waitFor { it.enabledLanguages == listOf("en") }
        compose.waitForIdle()
        compose.onNodeWithText("At least one language stays on").assertExists()
        compose.onNodeWithText("English").assertIsOn().assertIsNotEnabled().performClick()
        assertEquals(listOf("en"), stored().enabledLanguages)
        compose.onNodeWithText("ትግርኛ").assertIsOff().performClick()
        waitFor { it.enabledLanguages == listOf("ti", "en") }
        systemBack()
        compose.onNodeWithTag(languageRowTag("ti")).assertExists()
        compose.onAllNodesWithTag(languageRowTag("am")).assertCountEquals(0)
    }

    @Test fun searchFiltersTheLanguages() {
        show()
        openLanguages()
        compose.onNodeWithText("Add a language").performClick()
        compose.onNodeWithText("Search languages").performTextInput("tig")
        compose.onNodeWithText("ትግርኛ").assertExists()
        compose.onAllNodesWithText("አማርኛ").assertCountEquals(0)
        compose.onAllNodesWithText("English").assertCountEquals(0)
        compose.onNodeWithText("tig").performTextReplacement("አማ") // the self-name matches too
        compose.onNodeWithText("አማርኛ").assertExists()
        compose.onNodeWithText("አማ").performTextReplacement("xyz")
        compose.onNodeWithText("No languages found").assertExists()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("English").assertExists()
    }

    @Test fun thePackSwitchIsTheMobileDataSetting() {
        show()
        openLanguages()
        compose.onNodeWithTag(LANGUAGE_MOBILE_DATA_TAG).assertIsOff().performClick()
        waitFor { it.packUpdatesOnMobileData }
        compose.onNodeWithText("Packs update in the background, on Wi-Fi unless you allow mobile data.").assertExists()
    }

    // ---------------------------------------------------------------- language detail

    @Test fun aLanguagePageChoosesTheModeCard() {
        show()
        openLanguage("am")
        compose.onNodeWithText("HOW YOU TYPE").assertExists()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.PHONETIC)).assertIsSelected()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.PHONETIC)).assert(hasTextOrChild("Recommended"))
        compose.onNodeWithText("selam → ሰላም").assertExists() // each card shows a real example
        compose.onNodeWithText("ሰ + ሁ → ሱ").assertExists()
        compose.onNodeWithText("Show suggestions").assertIsOn().performClick()
        waitFor { it.language("am")?.showTransliterationCandidates == false }

        compose.onNodeWithTag(modeCardTag(TypingModeCard.TWO_KEY)).performClick()
        waitFor { it.language("am")?.inputMode == InputMode.DIRECT_SCRIPT_LAYOUT && it.fidelLayouts["am"] == FidelVariant.TWO_KEY.name }
        compose.waitForIdle()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.TWO_KEY)).assertIsSelected()
        compose.onAllNodesWithText("Show suggestions").assertCountEquals(0) // phonetic only

        compose.onNodeWithTag(modeCardTag(TypingModeCard.LONG_PRESS)).performClick()
        waitFor { it.fidelLayouts["am"] == FidelVariant.LONG_PRESS.name }
        compose.waitForIdle()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.LONG_PRESS)).assertIsSelected()

        compose.onNodeWithTag(modeCardTag(TypingModeCard.ABC)).performClick()
        waitFor { it.modeInForce("am") == InputMode.LATIN_PASSTHROUGH }
        compose.waitForIdle()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.ABC)).assertIsSelected()
        systemBack()
        compose.onNodeWithTag(languageRowTag("am")).assert(hasTextOrChild("ABC · Latin letters as typed"))
    }

    /**
     * ADR 0044: the page shows the layout the keyboard opens in (a layout picked on the keyboard is remembered and wins
     * over the setting), and picking Phonetic there replaces that memory, so Amharic opens in Phonetic again.
     */
    @Test fun aLanguagePageShowsTheKeyboardsLayoutAndItsPickWins() {
        runBlocking { repository.update { it.copy(writingModes = mapOf("am" to "FIDEL"), lastModes = mapOf("am" to "FIDEL")) } }
        show()
        openLanguages()
        compose.onNodeWithTag(languageRowTag("am")).assert(hasTextOrChild("Two-key grid · ሰ + ሁ → ሱ"))
        compose.onNodeWithTag(languageRowTag("am")).performClick()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.TWO_KEY)).assertIsSelected() // was: Phonetic, the stale setting
        compose.onNodeWithTag(modeCardTag(TypingModeCard.PHONETIC)).performClick()
        waitFor { it.modeInForce("am") == InputMode.PHONETIC_LATIN_TO_NATIVE && it.writingModes["am"] == null && it.lastModes["am"] == null }
        compose.waitForIdle()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.PHONETIC)).assertIsSelected()
    }

    @Test fun tigrinyaHasTheSameModeCards() {
        show()
        openLanguage("ti")
        for (card in TypingModeCard.entries) compose.onNodeWithTag(modeCardTag(card)).assertExists()
        compose.onNodeWithTag(modeCardTag(TypingModeCard.LONG_PRESS)).performClick()
        waitFor { it.fidelLayouts["ti"] == FidelVariant.LONG_PRESS.name && it.language("ti")?.inputMode == InputMode.DIRECT_SCRIPT_LAYOUT }
        assertEquals(InputMode.PHONETIC_LATIN_TO_NATIVE, stored().language("am")?.inputMode) // only Tigrinya changed
    }

    @Test fun numeralsAreASegmentedControlOnTheLanguagePage() {
        show()
        openLanguage("am")
        compose.onNodeWithText("123 Western").assertIsSelected()
        compose.onNodeWithText("፩፪፫ Ethiopic").performClick()
        waitFor { it.numeralStyle == NumeralStyle.ETHIOPIC && it.numeralStyleChosen }
        compose.waitForIdle()
        compose.onNodeWithText("፩፪፫ Ethiopic").assertIsSelected()
        compose.onNodeWithText("123 Western").performClick()
        waitFor { it.numeralStyle == NumeralStyle.WESTERN && it.effectiveNumeralStyle == NumeralStyle.WESTERN }
    }

    @Test fun aSingleLayoutLanguageNamesItsOwnLayoutNotLatin() {
        show()
        openLanguages()
        compose.onNodeWithText("Afaan Oromoo · Oromo").performClick()
        compose.onNodeWithText("Qubee").assertExists()
        compose.onAllNodesWithTag(modeCardTag(TypingModeCard.PHONETIC)).assertCountEquals(0)
        compose.onAllNodesWithText("Latin").assertCountEquals(0)
        compose.onAllNodesWithText("Numerals").assertCountEquals(0) // am/ti only
    }

    @Test fun englishChoosesItsKeyArrangement() {
        show()
        openLanguage("en")
        compose.onNode(isSelectable() and hasText("QWERTY")).assertIsSelected()
        compose.onNodeWithText("Dvorak").performClick()
        waitFor { it.latinLayouts["en"] == "DVORAK" }
    }

    @Test fun arabicIsOptInAndShownWithItsOwnLayout() {
        assertTrue(stored().languages.any { it.languageCode == "ar" && !it.enabled })
        runBlocking { repository.setLanguageEnabled("ar", true) }
        show()
        openLanguages()
        compose.onNodeWithText("العربية · Arabic").assertExists()
        compose.onAllNodesWithText("Arabic · Latin").assertCountEquals(0)
        compose.onNodeWithTag(languageRowTag("ar")).performClick()
        compose.onAllNodesWithText("Latin").assertCountEquals(0)
    }

    @Test fun removingALanguageAsksFirstThenTurnsItOffAndGoesBack() {
        show()
        openLanguage("ti")
        compose.onNodeWithTag(LANGUAGE_REMOVE_TAG).assert(hasTextOrChild("Remove Tigrinya")).performClick()
        compose.onNodeWithText("Remove Tigrinya?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue("ti" in stored().enabledLanguages)
        compose.onNodeWithTag(LANGUAGE_REMOVE_TAG).performClick()
        compose.onNodeWithText("Remove").performClick()
        waitFor { "ti" !in it.enabledLanguages }
        compose.waitForIdle()
        compose.onNodeWithText("Add a language").assertExists() // back on the Languages page
        compose.onAllNodesWithTag(languageRowTag("ti")).assertCountEquals(0)
        assertEquals(listOf("am", "om", "en"), stored().enabledLanguages)
    }

    @Test fun theLastLanguageCannotBeRemoved() {
        runBlocking { repository.update { s -> s.copy(languages = s.languages.map { it.copy(enabled = it.languageCode == "en") }) } }
        show()
        openLanguage("en")
        compose.onNodeWithTag(LANGUAGE_REMOVE_TAG).assertIsNotEnabled().performClick()
        compose.onAllNodesWithText("Remove English?").assertCountEquals(0)
        compose.onNodeWithText("At least one language stays on").assertExists()
        assertEquals(listOf("en"), stored().enabledLanguages)
    }
}
