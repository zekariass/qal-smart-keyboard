package com.qalsmartkeyboard.app.onboarding

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.context
import com.qalsmartkeyboard.app.ui.components.showThemed
import com.qalsmartkeyboard.data.KeyboardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The setup screens (U3.2): what each step shows, and what its controls report. English strings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class OnboardingScreenTest {
    @get:Rule val compose = createComposeRule()

    private val none = ImeStatus()
    private val enabledOnly = ImeStatus(enabled = true)
    private val both = ImeStatus(enabled = true, selected = true)

    private var state by mutableStateOf(OnboardingState())
    private var nexts = 0
    private var backs = 0
    private var skips = 0
    private var returns = 0
    private var privacyOpened = 0
    private val turnOns = ArrayList<TurnOnAction>()
    private var draft = LanguageDraft.from(KeyboardSettings.DEFAULT)

    private fun hasTextOrChild(text: String) = hasText(text) or hasAnyDescendant(hasText(text))

    private fun string(id: Int, vararg args: Any) = context().getString(id, *args)

    private var shown = false

    /** Shows the screen once per test; later calls only change the state it draws. */
    private fun show(step: OnboardingStep, ime: ImeStatus = none, fontScale: Float = 1f) {
        state = OnboardingState(step = step, ime = ime, draft = draft)
        if (shown) {
            compose.waitForIdle()
            return
        }
        shown = true
        compose.showThemed(fontScale = fontScale) {
            OnboardingScreen(
                state = state,
                onNext = { nexts++ },
                onBack = { backs++ },
                onSkip = { skips++ },
                onEdit = { change -> draft = change(draft); state = state.copy(draft = draft) },
                onReturnToKeyboardSetup = { returns++ },
                onTurnOn = { turnOns += it },
                onOpenPrivacy = { privacyOpened++ },
            )
        }
    }

    // --- Welcome (O1) ---

    @Test fun welcomeShowsTheHeroTheTitleThePromisesAndGetStarted() {
        show(OnboardingStep.WELCOME)
        compose.onNodeWithText("ዘ").assertIsDisplayed()
        compose.onNodeWithText("Zekey").assertIsDisplayed()
        compose.onNodeWithTag(ONB_LANGUAGE_SWITCH_TAG).assertIsDisplayed()
        compose.onNodeWithText("selam").assertIsDisplayed()
        compose.onNodeWithText("ሰላም").assertIsDisplayed()
        compose.onNodeWithText("Type in your language, faster").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.onb_hero_body)).assertIsDisplayed()
        compose.onNodeWithText("Works offline").assertIsDisplayed()
        compose.onNodeWithText("Stays on your phone").assertIsDisplayed()
        compose.onNodeWithText("No account needed").assertIsDisplayed()
        compose.onNodeWithText("Get started").assertIsDisplayed()
        compose.onNodeWithTag(ONB_PRIVACY_TAG).assertIsDisplayed()
        // The welcome is not a counted step: no counter, no Skip, no Back.
        compose.onAllNodesWithTag(ONB_SKIP_TAG).assertCountEquals(0)
        compose.onAllNodesWithTag(ONB_BACK_TAG).assertCountEquals(0)
        compose.onAllNodesWithText("Step 1 of 3").assertCountEquals(0)
    }

    @Test fun getStartedMovesOnAndThePrivacyLinkOpensTheNotice() {
        show(OnboardingStep.WELCOME)
        compose.onNodeWithTag(ONB_PRIMARY_TAG).performClick()
        assertEquals(1, nexts)
        compose.onNodeWithTag(ONB_PRIVACY_TAG).performClick()
        assertEquals(1, privacyOpened)
    }

    @Test fun theAppLanguageSwitchOpensTheSettingsChoice() {
        show(OnboardingStep.WELCOME)
        compose.onNodeWithTag(ONB_LANGUAGE_SWITCH_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.settings_app_language_title)).assertIsDisplayed()
        compose.onAllNodesWithText(string(R.string.settings_app_language_system)).assertCountEquals(2) // the switch and the choice
        compose.onNodeWithText("አማርኛ").assertIsDisplayed()
        compose.onNodeWithText("Afaan Oromoo").assertIsDisplayed()
    }

    // --- Step 1: Turn on Zekey (O2) ---

    @Test fun turnOnShowsTheChecklistTheNoteAndTheCounter() {
        show(OnboardingStep.TURN_ON)
        compose.onNodeWithText("Step 1 of 3").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.onb_turn_on_body)).assertIsDisplayed()
        compose.onNodeWithText("Enable Zekey").assertIsDisplayed()
        compose.onNodeWithText("In the list of keyboards").assertIsDisplayed()
        compose.onNodeWithText("Switch to Zekey").assertIsDisplayed()
        compose.onNodeWithText("Make it the keyboard you type with").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.onb_system_warning_note)).assertIsDisplayed()
        compose.onAllNodesWithText("Done").assertCountEquals(0)
    }

    @Test fun theSingleButtonOpensAndroidsKeyboardListUntilZekeyIsEnabled() {
        show(OnboardingStep.TURN_ON, none)
        compose.onNodeWithTag(ONB_PRIMARY_TAG).assertIsEnabled()
        compose.onNode(hasText("Open keyboard settings")).assertIsDisplayed()
        compose.onNodeWithTag(ONB_PRIMARY_TAG).performClick()
        assertEquals(listOf(TurnOnAction.ENABLE), turnOns)
        assertEquals(0, nexts)
    }

    @Test fun onceEnabledTheSameButtonShowsThePickerAndTheFirstRowIsDone() {
        show(OnboardingStep.TURN_ON, enabledOnly)
        compose.onAllNodesWithText("Done").assertCountEquals(1)
        compose.onNodeWithTag(ONB_ENABLE_ROW_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Done"))
        compose.onNode(hasText("Choose keyboard")).assertIsDisplayed()
        compose.onNodeWithTag(ONB_PRIMARY_TAG).performClick()
        assertEquals(listOf(TurnOnAction.SWITCH), turnOns)
        assertEquals(0, nexts)
    }

    @Test fun withBothSwitchesOnTheButtonContinues() {
        show(OnboardingStep.TURN_ON, both)
        compose.onAllNodesWithText("Done").assertCountEquals(2)
        compose.onNode(hasText("Continue")).assertIsDisplayed()
        compose.onNodeWithTag(ONB_PRIMARY_TAG).performClick()
        assertEquals(1, nexts)
        assertTrue(turnOns.isEmpty())
    }

    @Test fun theChecklistUpdatesInPlaceWhenThePersonComesBack() {
        show(OnboardingStep.TURN_ON, none)
        compose.onAllNodesWithText("Done").assertCountEquals(0)
        compose.runOnIdle { state = state.copy(ime = enabledOnly) }
        compose.onAllNodesWithText("Done").assertCountEquals(1)
        compose.runOnIdle { state = state.copy(ime = both) }
        compose.onAllNodesWithText("Done").assertCountEquals(2)
        compose.onNode(hasText("Continue")).assertIsDisplayed()
    }

    @Test fun skipAndBackAreOnEveryCountedStep() {
        for (step in listOf(OnboardingStep.TURN_ON, OnboardingStep.LANGUAGES, OnboardingStep.TRY_IT)) {
            skips = 0; backs = 0
            show(step, both)
            compose.onNodeWithTag(ONB_SKIP_TAG).performClick()
            compose.onNodeWithTag(ONB_BACK_TAG).performClick()
            assertEquals("skip on $step", 1, skips)
            assertEquals("back on $step", 1, backs)
            compose.onNodeWithText("Step ${step.number} of 3").assertIsDisplayed()
        }
    }

    // --- Step 2: Your languages (O3) ---

    @Test fun languagesListsEveryLanguageWithItsNameSubtitleAndTheDefaultOnTheFirst() {
        show(OnboardingStep.LANGUAGES, both)
        compose.onNodeWithText("Step 2 of 3").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.onb_lang_body)).assertIsDisplayed()
        compose.onNodeWithText("አማርኛ").assertIsDisplayed()
        compose.onNodeWithText("Amharic · Phonetic QWERTY").assertIsDisplayed()
        compose.onNodeWithText("English").assertExists()
        compose.onNodeWithText("QWERTY").assertExists()
        compose.onAllNodesWithTag(ONB_DEFAULT_BADGE_TAG, useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag(onbLanguageRowTag("am")).assert(hasTextOrChild("Default"))
        compose.onNodeWithText(string(R.string.onb_lang_footer)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ONB_PRIMARY_TAG).assertIsEnabled()
        compose.onNode(hasText("Continue")).assertIsDisplayed()
    }

    @Test fun onlyCheckedRowsHaveADragHandle() {
        draft = draft.copy(enabled = draft.enabled - "ar")
        show(OnboardingStep.LANGUAGES, both)
        val enabled = draft.enabled
        assertTrue("ar" !in enabled)
        for (code in draft.order) {
            compose.onAllNodesWithTag(onbLanguageHandleTag(code), useUnmergedTree = true).assertCountEquals(if (code in enabled) 1 else 0)
        }
    }

    @Test fun tappingARowTogglesItAndTheDefaultFollowsTheFirstChecked() {
        draft = draft.copy(enabled = draft.enabled - "ar")
        show(OnboardingStep.LANGUAGES, both)
        compose.onNodeWithTag(onbLanguageRowTag("ar")).performScrollTo().performClick()
        assertTrue("ar" in draft.enabled)
        compose.onAllNodesWithTag(onbLanguageHandleTag("ar"), useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag(onbLanguageRowTag("am")).performClick() // am off: the next checked language is the default
        assertTrue("am" !in draft.enabled)
        assertEquals("ti", draft.primary)
        compose.onNodeWithTag(onbLanguageRowTag("ti")).assert(hasTextOrChild("Default"))
        compose.onAllNodesWithTag(ONB_DEFAULT_BADGE_TAG, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun theLastCheckedLanguageCannotBeUnchecked() {
        draft = draft.copy(enabled = setOf("om"))
        show(OnboardingStep.LANGUAGES, both)
        compose.onNodeWithTag(onbLanguageRowTag("om")).assertIsNotEnabled()
        compose.onNodeWithTag(onbLanguageRowTag("om")).performClick()
        assertEquals(setOf("om"), draft.enabled)
    }

    @Test fun continueOnTheLanguagesReportsNext() {
        show(OnboardingStep.LANGUAGES, both)
        compose.onNodeWithTag(ONB_PRIMARY_TAG).performClick()
        assertEquals(1, nexts)
    }

    // --- Step 3: Try it (O4) ---

    @Test fun tryItShowsTheFieldTheTipsAndTheFirstNudge() {
        show(OnboardingStep.TRY_IT, both)
        compose.onNodeWithText("Step 3 of 3").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.onb_try_body)).assertIsDisplayed()
        compose.onNodeWithTag(ONB_TRY_FIELD_TAG).assertIsDisplayed()
        compose.onNodeWithTag(ONB_COACHING_TAG).assert(hasTextOrChild("Try typing \"selam\"."))
        compose.onNodeWithText("su → ሱ · si → ሲ · sa → ሳ").assertExists()
        compose.onNodeWithText("🌐 switches language").assertExists()
        compose.onNodeWithText("Hold space for the language list").assertExists()
        compose.onNodeWithTag(ONB_PRIMARY_TAG).assertIsEnabled()
        compose.onNode(hasText("Finish setup")).assertIsDisplayed()
        compose.onAllNodesWithTag(ONB_MISSING_TAG).assertCountEquals(0)
    }

    @Test fun typingSalamCoachesTowardsTheNextWordAndAmeseginalehuFinishes() {
        show(OnboardingStep.TRY_IT, both)
        compose.onNodeWithTag(ONB_TRY_FIELD_TAG).performTextInput("ሰላም")
        compose.waitForIdle()
        compose.onNodeWithTag(ONB_COACHING_TAG).assert(
            hasTextOrChild("Nice! You typed ሰላም. Now try \"ameseginalehu\"."),
        )
        compose.onNodeWithTag(ONB_TRY_FIELD_TAG).performTextInput(" አመሰግናለሁ")
        compose.waitForIdle()
        compose.onNodeWithTag(ONB_COACHING_TAG).assert(
            hasTextOrChild("Wonderful! You typed አመሰግናለሁ. Zekey is ready."),
        )
    }

    @Test fun finishSetupReportsNext() {
        show(OnboardingStep.TRY_IT, both)
        compose.onNodeWithTag(ONB_PRIMARY_TAG).performClick()
        assertEquals(1, nexts)
    }

    @Test fun ifZekeyIsNoLongerOnFinishIsDisabledAndTheWayBackIsOffered() {
        show(OnboardingStep.TRY_IT, enabledOnly)
        compose.onNodeWithTag(ONB_PRIMARY_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(ONB_MISSING_TAG).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.onb_tutorial_missing_selected)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.onb_return_to_keyboard_setup)).performClick()
        assertEquals(1, returns)
        show(OnboardingStep.TRY_IT, none)
        compose.onNodeWithText(string(R.string.onb_tutorial_missing_enabled)).assertIsDisplayed()
    }

    @Test fun everyStepStillShowsItsPrimaryButtonAtTwoHundredPercentText() {
        for (step in OnboardingStep.entries) {
            show(step, both, fontScale = 2f)
            compose.onNodeWithTag(ONB_PRIMARY_TAG).assertIsDisplayed()
            val label = compose.onNodeWithTag(ONB_PRIMARY_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            assertTrue("a label on $step", !label.isNullOrEmpty())
        }
    }
}
