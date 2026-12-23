package com.qalsmartkeyboard.app.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.FakePersonalWords
import com.qalsmartkeyboard.app.SettingsScreen
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.ime.KeyboardShape
import com.qalsmartkeyboard.ime.OneHandedSide
import com.qalsmartkeyboard.ime.SettingsPreferences
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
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
 * U3.5: "Typing & autocorrect" and "Keys & layout" (replacing Preferences) on the JVM, over a real [SettingsRepository].
 * What a page writes is read back the way the keyboard reads it ([SettingsPreferences], the IME's adapter), the live preview
 * follows the slider before anything is saved, and every setting of the old Preferences page is still on a page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class TypingKeysPagesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dir: File = Files.createTempDirectory("typing-keys").toFile()
    // One thread: a DataStore write's rename fails on Windows while a parallel read holds the file (see SettingsScreenTest).
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun show() = compose.setContent {
        val settings by repository.settings.collectAsState(initial = KeyboardSettings.DEFAULT)
        SettingsScreen(settings, repository, personalWords = FakePersonalWords(), accountContent = {})
    }

    private fun stored(): KeyboardSettings = runBlocking { repository.current() }

    private fun waitFor(condition: (KeyboardSettings) -> Boolean) = compose.waitUntil(5_000) { condition(stored()) }

    /** The keyboard's view of the stored settings: the adapter `KeyboardImeService` builds its controller on. */
    private fun ime() = SettingsPreferences({ stored() })

    private val hasSlider = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)

    private fun setKeyHeight(percent: Float) =
        compose.onNode(hasSlider).performSemanticsAction(SemanticsActions.SetProgress) { it(percent) }

    // ---------------------------------------------------------------- pure logic

    @Test fun keyHeightBandsSplitTheRangeInThree() {
        assertEquals(KeyHeight.Band.SHORT, KeyHeight.band(KeyboardSettings.KEY_HEIGHT_MIN))
        assertEquals(KeyHeight.Band.MEDIUM, KeyHeight.band(KeyboardSettings.KEY_HEIGHT_DEFAULT))
        assertEquals(KeyHeight.Band.TALL, KeyHeight.band(KeyboardSettings.KEY_HEIGHT_MAX))
        assertEquals(KeyHeight.Band.SHORT, KeyHeight.band(93))
        assertEquals(KeyHeight.Band.MEDIUM, KeyHeight.band(94))
        assertEquals(KeyHeight.Band.MEDIUM, KeyHeight.band(116))
        assertEquals(KeyHeight.Band.TALL, KeyHeight.band(117))
    }

    @Test fun thePreviewKeyScalesLikeTheKeyboardAndStaysInRange() {
        assertEquals(KeyHeight.PREVIEW_KEY_DP, KeyHeight.previewKeyDp(100), 0.001f)
        assertEquals(KeyHeight.PREVIEW_KEY_DP * 1.3f, KeyHeight.previewKeyDp(130), 0.001f)
        assertEquals(KeyHeight.previewKeyDp(KeyboardSettings.KEY_HEIGHT_MIN), KeyHeight.previewKeyDp(10), 0.001f)
        assertEquals(KeyHeight.previewKeyDp(KeyboardSettings.KEY_HEIGHT_MAX), KeyHeight.previewKeyDp(900), 0.001f)
    }

    @Test fun suggestionSwitchesAreForPhoneticAndWordSuggestingLanguagesThatAreOn() {
        val all = KeyboardSettings.DEFAULT.sanitized()
        assertEquals(listOf("am", "ti", "om", "en"), TypingSettings.suggestionLanguages(all))
        // Fidel am has no suggestion strip to switch; a language that is off has no row.
        val fidel = all.withLanguageMode("am", InputMode.DIRECT_SCRIPT_LAYOUT)
        assertEquals(listOf("ti", "om", "en"), TypingSettings.suggestionLanguages(fidel))
        val noOromo = all.copy(languages = all.languages.map { if (it.languageCode == "om") it.copy(enabled = false) else it })
        assertEquals(listOf("am", "ti", "en"), TypingSettings.suggestionLanguages(noOromo))
    }

    // ---------------------------------------------------------------- Typing & autocorrect

    @Test fun typingPageSwitchesAreWhatTheKeyboardReads() {
        show()
        compose.onNodeWithText("Typing & autocorrect").performClick()
        assertTrue(ime().nextWordPredictions)
        compose.onNodeWithText("Next-word suggestions").assertIsOn().performClick()
        waitFor { !it.nextWordPredictions }
        assertFalse(ime().nextWordPredictions)

        compose.onNodeWithText("Learn from my typing").assertIsOn().performClick()
        waitFor { !it.learnWords }
        assertFalse(ime().learnWords)

        // Autocorrect: English is on and Afaan Oromoo off by default; "am" is never autocorrected.
        assertTrue(ime().autocorrect("en"))
        assertFalse(ime().autocorrect("om"))
        compose.onNodeWithTag(autocorrectRowTag("en")).assertIsOn().performClick()
        compose.onNodeWithTag(autocorrectRowTag("om")).assertIsOff().performClick()
        waitFor { !it.autocorrectEnglish && it.autocorrectOromo }
        assertFalse(ime().autocorrect("en"))
        assertTrue(ime().autocorrect("om"))
        assertFalse(ime().autocorrect("am"))

        // The suggestion strip per language: the same setting the keyboard reads for the language.
        assertTrue(ime().showCandidates("am"))
        compose.onNodeWithTag(suggestionsRowTag("am")).assertIsOn().performClick()
        waitFor { it.language("am")?.showTransliterationCandidates == false }
        assertFalse(ime().showCandidates("am"))
        assertTrue(ime().showCandidates("en"))
    }

    @Test fun amharicAndTigrinyStatePlainlyThatTheyWorkThroughSuggestions() {
        show()
        compose.onNodeWithText("Typing & autocorrect").performClick()
        for (code in listOf("am", "ti")) {
            compose.onNodeWithTag(suggestionsOnlyRowTag(code)).performScrollTo().assertExists()
        }
        compose.onAllNodesWithText("Uses suggestions. Autocorrect is not available.").assertCountEquals(2)
        // They have no autocorrect switch, and the keyboard agrees.
        assertTrue(compose.onAllNodesWithText("Uses suggestions. Autocorrect is not available.").fetchSemanticsNodes().none { SemanticsProperties.ToggleableState in it.config })
        assertFalse(ime().autocorrect("am"))
        assertFalse(ime().autocorrect("ti"))
    }

    @Test fun aLanguageThatIsOffHasNoNote() {
        runBlocking { repository.setLanguageEnabled("ti", false) }
        show()
        compose.onNodeWithText("Typing & autocorrect").performClick()
        compose.onAllNodesWithText("Uses suggestions. Autocorrect is not available.").assertCountEquals(1)
    }

    @Test fun theDictionaryButtonOpensThePersonalDictionary() {
        show()
        compose.onNodeWithText("Typing & autocorrect").performClick()
        compose.onNodeWithText("Learned words stay on this phone. See or clear them in Personal dictionary.").performScrollTo().assertExists()
        compose.onNodeWithText("Open Personal dictionary").performScrollTo().performClick()
        compose.onNodeWithText("Personal dictionary").assertExists() // the dictionary page's title
    }

    // ---------------------------------------------------------------- Keys & layout

    @Test fun keysPageSwitchesAndSliderAreWhatTheKeyboardReads() {
        show()
        compose.onNodeWithText("Keys & layout").performClick()
        assertTrue(ime().hapticsEnabled)
        compose.onNodeWithText("Haptic feedback").assertIsOn().performClick()
        compose.onNodeWithText("Key press preview").assertIsOn().performClick()
        compose.onNodeWithText("Number row").assertIsOn().performClick()
        waitFor { !it.hapticsEnabled && !it.keyPreviewEnabled && !it.numberRow }
        assertFalse(ime().hapticsEnabled)
        assertFalse(ime().keyPreviewEnabled)
        assertFalse(ime().numberRow)

        assertEquals(1f, ime().keyHeightScale, 0.001f)
        setKeyHeight(120f)
        waitFor { it.keyHeightPercent == 120 }
        assertEquals(1.2f, ime().keyHeightScale, 0.001f)
        compose.onNodeWithText("Tall · 120%").assertExists()
    }

    @Test fun theSliderOpensAtTheStoredHeightAndExposesItsValue() {
        runBlocking { repository.update { it.copy(keyHeightPercent = 85) } }
        show()
        compose.onNodeWithText("Keys & layout").performClick()
        compose.onNodeWithText("Short · 85%").assertExists()
        val slider = compose.onNode(hasSlider).fetchSemanticsNode().config
        assertEquals(85f, slider[SemanticsProperties.ProgressBarRangeInfo].current, 0.5f)
        assertEquals("Short · 85%", slider[SemanticsProperties.StateDescription])
        compose.onNodeWithContentDescription("Key height").assertExists()
    }

    @Test fun theLivePreviewFollowsTheSliderBeforeAnythingIsSaved() {
        // onUpdate does nothing: only the slider's own state can change the preview.
        compose.setContent { KeysLayoutPage(KeyboardSettings.DEFAULT, onBack = {}, onUpdate = {}) }
        val before = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot().height.value
        compose.onNodeWithTag(KEYS_PREVIEW_TAG).assertExists()
        setKeyHeight(130f)
        compose.waitForIdle()
        val tall = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot().height.value
        // Four key rows: each 30% taller.
        val expected = 4 * (KeyHeight.previewKeyDp(130) - KeyHeight.previewKeyDp(100))
        assertEquals(expected, tall - before, 2.5f) // each row is rounded to whole pixels
        setKeyHeight(80f)
        compose.waitForIdle()
        val short = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot().height.value
        assertTrue(short < before)
        assertEquals(4 * (KeyHeight.previewKeyDp(100) - KeyHeight.previewKeyDp(80)), before - short, 2.5f)
        compose.onNodeWithTag(KEYS_PREVIEW_TAG).assertExists()
        compose.onNodeWithContentDescription("Keyboard preview at key height 80%").assertExists()
    }

    @Test fun theKeyboardModeOffersFullWidthOneHandedAndFloatingAndThereIsNoSoundRow() {
        compose.setContent { KeysLayoutPage(KeyboardSettings.DEFAULT, onBack = {}, onUpdate = {}) }
        compose.onNodeWithTag(KEYS_MODE_ROW_TAG).assertExists()
        compose.onNodeWithText("Keyboard mode").assertExists()
        compose.onNodeWithText("Used in portrait. Landscape remembers its own.").assertExists()
        compose.onNodeWithText("Full width").assertIsSelected()
        compose.onNodeWithText("One-handed").assertIsEnabled().assertIsNotSelected()
        compose.onNodeWithText("Floating").assertIsEnabled().assertIsNotSelected()
        // U2.10: on a phone nothing is still to come: no note (tablets say "Split is coming soon").
        compose.onAllNodesWithText("Floating is coming soon").assertCountEquals(0)
        compose.onAllNodesWithText("Split is coming soon").assertCountEquals(0)
        compose.onAllNodesWithText("One-handed and floating are coming soon").assertCountEquals(0)
        // The keyboard has no key sound, so the page has no such setting.
        compose.onAllNodesWithText("Sound on keypress").assertCountEquals(0)
    }

    /** U2.9: the page writes the setting the keyboard reads, for the orientation the phone is held in (portrait here). */
    @Test fun oneHandedIsSavedForPortraitAndTheKeyboardReadsIt() {
        show()
        compose.onNodeWithText("Keys & layout").performClick()
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%").assertExists()
        compose.onNodeWithText("One-handed").performScrollTo().performClick()
        waitFor { it.keyboardModePortrait == "ONE_HANDED" }
        assertEquals("AUTO", stored().keyboardModeLandscape)
        assertEquals(KeyboardShape(KeyboardMode.ONE_HANDED, OneHandedSide.RIGHT), ime().keyboardShape(landscape = false))
        assertEquals(KeyboardShape.DEFAULT, ime().keyboardShape(landscape = true))
        compose.onNodeWithText("One-handed").assertIsSelected()
        // The preview follows: one-handed.
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%, one-handed").assertExists()
        // Back to full width keeps the side the keyboard last used.
        runBlocking { repository.update { it.copy(oneHandedSidePortrait = "LEFT") } }
        compose.onNodeWithText("Full width").performScrollTo().performClick()
        waitFor { it.keyboardModePortrait == "FULL" }
        assertEquals("LEFT", stored().oneHandedSidePortrait)
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%").assertExists()
    }

    /** U2.10: Floating is written for the orientation in use, as the keyboard reads it; the preview shows the card. */
    @Test fun floatingIsSavedForPortraitAndTheKeyboardReadsIt() {
        show()
        compose.onNodeWithText("Keys & layout").performClick()
        compose.onNodeWithText("Floating").performScrollTo().performClick()
        waitFor { it.keyboardModePortrait == "FLOATING" }
        assertEquals("AUTO", stored().keyboardModeLandscape)
        assertEquals(KeyboardMode.FLOATING, ime().keyboardShape(landscape = false).mode)
        assertEquals(KeyboardMode.FULL, ime().keyboardShape(landscape = true).mode)
        compose.onNodeWithText("Floating").assertIsSelected()
        compose.onNodeWithText("Full width").assertIsNotSelected()
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%, floating").assertExists()
        // Full width again; the floating place is kept for next time.
        runBlocking { repository.update { it.copy(floatingXPortrait = 0.2f) } }
        compose.onNodeWithText("Full width").performScrollTo().performClick()
        waitFor { it.keyboardModePortrait == "FULL" }
        assertEquals(0.2f, stored().floatingXPortrait, 0f)
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%").assertExists()
    }

    /** U5.5: a tablet held upright has no split (it is a landscape mode) and says where it is. */
    @Test @Config(qualifiers = "sw800dp-w800dp-h1280dp-port")
    fun aTabletHeldUprightSaysSplitIsUsedInLandscape() {
        compose.setContent { KeysLayoutPage(KeyboardSettings.DEFAULT, onBack = {}, onUpdate = {}) }
        compose.onNodeWithText("Split is used in landscape. Turn the tablet sideways to choose it.").assertExists()
        compose.onAllNodesWithText("Split").assertCountEquals(0)
        compose.onNodeWithText("Full width").assertIsSelected()
        compose.onAllNodesWithText("Split is coming soon").assertCountEquals(0)
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%").assertExists()
    }

    /** U5.5: held sideways a tablet offers Split, selected by default (no choice made), the preview in two halves; Full width joins it. */
    @Test @Config(qualifiers = "sw800dp-w1280dp-h800dp-land")
    fun aTabletHeldSidewaysOffersSplitAsItsDefault() {
        var settings by mutableStateOf(KeyboardSettings.DEFAULT)
        compose.setContent { KeysLayoutPage(settings, onBack = {}, onUpdate = { f -> settings = f(settings) }) }
        compose.onNodeWithText("Split").assertIsSelected()
        compose.onNodeWithText("Full width").assertIsNotSelected()
        compose.onNodeWithText("Split is on by default in landscape.").assertExists()
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%, split").assertExists()
        compose.onNodeWithText("Full width").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("FULL", settings.keyboardModeLandscape)
        assertEquals("AUTO", settings.keyboardModePortrait)
        compose.onNodeWithText("Full width").assertIsSelected()
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%").assertExists()
        compose.onNodeWithText("Split").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("SPLIT", settings.keyboardModeLandscape)
        compose.onNodeWithText("Split").assertIsSelected()
    }

    /** U5.5: the split preview keeps the page's width and draws the same key height. */
    @Test fun thePreviewShowsTwoHalves() {
        var split by mutableStateOf(false)
        compose.setContent { KeyboardPreview(100, spaceLabel = "English", split = split) }
        val full = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        split = true
        compose.waitForIdle()
        val halves = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        assertEquals(full.width.value, halves.width.value, 0.5f)
        assertEquals(full.height.value, halves.height.value, 0.5f)
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%, split").assertExists()
    }

    @Test fun thePreviewShowsAFloatingCard() {
        var floating by mutableStateOf(false)
        compose.setContent { KeyboardPreview(100, spaceLabel = "English", floating = floating) }
        val full = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        floating = true
        compose.waitForIdle()
        val card = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        assertEquals(full.width.value, card.width.value, 0.5f)
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%, floating").assertExists()
    }

    @Test fun thePreviewDocksTheKeysToTheSideWithTheRailBesideThem() {
        var side by mutableStateOf<OneHandedSide?>(null)
        compose.setContent { KeyboardPreview(100, spaceLabel = "English", oneHandedSide = side) }
        val full = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        side = OneHandedSide.RIGHT
        compose.waitForIdle()
        val one = compose.onNodeWithTag(KEYS_PREVIEW_TAG).getUnclippedBoundsInRoot()
        // Same size (the rail fills the rest); the description says one-handed.
        assertEquals(full.height.value, one.height.value, 0.5f)
        assertEquals(full.width.value, one.width.value, 0.5f)
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%, one-handed").assertExists()
        side = OneHandedSide.LEFT
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Keyboard preview at key height 100%, one-handed").assertExists()
    }

    // ---------------------------------------------------------------- the old Preferences page

    /**
     * Every setting of the old Preferences page and where it lives now: haptics, key preview, number row and key height on
     * Keys & layout; next-word, English and Afaan Oromoo autocorrect and learning on Typing & autocorrect; clipboard history
     * on the Settings hub; the numeral style on the Amharic (and Tigrinya) language page.
     */
    @Test fun everySettingOfTheOldPreferencesPageIsStillReachable() {
        show()
        compose.onNodeWithText("Keys & layout").performClick()
        for (title in listOf("Haptic feedback", "Key press preview", "Number row")) compose.onNodeWithText(title).assertExists()
        compose.onNode(hasSlider).assertExists() // key height
        systemBack()

        compose.onNodeWithText("Typing & autocorrect").performClick()
        compose.onNodeWithText("Next-word suggestions").assertExists()
        compose.onNodeWithText("Learn from my typing").assertExists()
        compose.onNodeWithTag(autocorrectRowTag("en")).assertExists()
        compose.onNodeWithTag(autocorrectRowTag("om")).assertExists()
        systemBack()

        compose.onNodeWithText("Clipboard history").assertExists() // on the hub, as an inline switch

        compose.onNodeWithText("Languages & layouts").performClick()
        compose.onNodeWithTag(languageRowTag("am")).performClick()
        compose.onNodeWithTag(LANGUAGE_NUMERALS_TAG).performScrollTo().assertExists()
        compose.onNodeWithText("123 Western").assertExists()
        compose.onNodeWithText("፩፪፫ Ethiopic").assertExists()
        // The page itself is gone: no row named Preferences is left on the hub.
        systemBack()
        systemBack()
        compose.onAllNodesWithText("Preferences").assertCountEquals(0)
    }

    private fun systemBack() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
}
