package com.qalsmartkeyboard.app.onboarding

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.onboarding.OnboardingStep.*
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.OnboardingProgressSnapshot
import com.qalsmartkeyboard.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OnboardingModelTest {
    private lateinit var dir: File
    private val scopes = ArrayList<CoroutineScope>()

    @Before fun setUp() { dir = Files.createTempDirectory("qal-onboarding").toFile() }

    @After fun tearDown() {
        runBlocking { restart() }
        dir.deleteRecursively()
    }

    /** A new DataStore over the same file = a process restart. */
    private fun open(): SettingsRepository {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        val store: DataStore<Preferences> = DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        )
        return SettingsRepository(store)
    }

    /** Cancel every DataStore scope and wait for completion, so the file is released before it is reopened. */
    private suspend fun restart() {
        scopes.forEach { it.coroutineContext[Job]!!.cancelAndJoin() }
        scopes.clear()
    }

    private val none = ImeStatus(enabled = false, selected = false)
    private val enabledOnly = ImeStatus(enabled = true, selected = false)
    private val both = ImeStatus(enabled = true, selected = true)

    /** Continues until [target]; fails rather than looping forever at a blocked step. */
    private suspend fun advanceTo(m: OnboardingModel, target: OnboardingStep) {
        repeat(OnboardingStep.entries.size + 2) {
            if (m.state.value.step == target) return
            m.next()
        }
        assertEquals(target, m.state.value.step)
    }

    // --- pure rules ---

    @Test fun theFlowIsAWelcomeAndThreeCountedSteps() {
        assertEquals(listOf(WELCOME, TURN_ON, LANGUAGES, TRY_IT), OnboardingStep.entries)
        assertEquals(listOf(0, 1, 2, 3), OnboardingStep.entries.map { it.number })
        assertEquals(3, OnboardingStep.COUNTED)
        assertEquals(TURN_ON, OnboardingFlow.next(WELCOME))
        assertEquals(TRY_IT, OnboardingFlow.next(TRY_IT)) // there is no step after the last
        assertEquals(WELCOME, OnboardingFlow.previous(WELCOME))
        assertEquals(LANGUAGES, OnboardingFlow.previous(TRY_IT))
    }

    @Test fun continueRules() {
        assertTrue(OnboardingFlow.canContinue(WELCOME, none))
        assertFalse(OnboardingFlow.canContinue(TURN_ON, none))
        assertFalse(OnboardingFlow.canContinue(TURN_ON, enabledOnly))
        assertTrue(OnboardingFlow.canContinue(TURN_ON, both))
        assertTrue(OnboardingFlow.canContinue(LANGUAGES, none))
        assertFalse(OnboardingFlow.canContinue(TRY_IT, none))
        assertFalse(OnboardingFlow.canContinue(TRY_IT, enabledOnly))
        assertTrue(OnboardingFlow.canContinue(TRY_IT, both))
    }

    @Test fun theSingleButtonAlwaysDoesTheNextThing() {
        assertEquals(TurnOnAction.ENABLE, OnboardingFlow.turnOnAction(none))
        assertEquals(TurnOnAction.SWITCH, OnboardingFlow.turnOnAction(enabledOnly))
        assertEquals(TurnOnAction.CONTINUE, OnboardingFlow.turnOnAction(both))
        // Selected without being enabled cannot happen in Android; the button still starts with enabling.
        assertEquals(TurnOnAction.ENABLE, OnboardingFlow.turnOnAction(ImeStatus(enabled = false, selected = true)))
    }

    @Test fun coachingFollowsWhatWasTyped() {
        assertEquals(TryItCoaching.NONE, OnboardingFlow.coaching(""))
        assertEquals(TryItCoaching.NONE, OnboardingFlow.coaching("selam"))
        assertEquals(TryItCoaching.SALAM_TYPED, OnboardingFlow.coaching("ሰላም"))
        assertEquals(TryItCoaching.SALAM_TYPED, OnboardingFlow.coaching("hi ሰላም!"))
        assertEquals(TryItCoaching.THANKS_TYPED, OnboardingFlow.coaching("አመሰግናለሁ"))
        assertEquals(TryItCoaching.THANKS_TYPED, OnboardingFlow.coaching("ሰላም አመሰግናለሁ")) // the later word wins
    }

    @Test fun savedStepNamesOfTheOldFlowMapToTheNewSteps() {
        assertEquals(WELCOME, OnboardingStep.parse("PRIVACY"))
        assertEquals(WELCOME, OnboardingStep.parse("FEATURE_CREATIVE"))
        assertEquals(TURN_ON, OnboardingStep.parse("ENABLE"))
        assertEquals(TURN_ON, OnboardingStep.parse("SELECT"))
        assertEquals(LANGUAGES, OnboardingStep.parse("LANGUAGES"))
        assertEquals(TRY_IT, OnboardingStep.parse("ACCOUNT"))
        assertEquals(TRY_IT, OnboardingStep.parse("TUTORIAL"))
        assertEquals(TURN_ON, OnboardingStep.parse("TURN_ON"))
        assertEquals(WELCOME, OnboardingStep.parse("nope"))
        assertEquals(WELCOME, OnboardingStep.parse(null))
    }

    @Test fun imeStatusParsing() {
        val pkg = "com.qalsmartkeyboard.app"
        assertTrue(ImeStatus.isSelected("$pkg/com.qalsmartkeyboard.ime.KeyboardImeService", pkg))
        assertFalse(ImeStatus.isSelected("com.google.android.inputmethod.latin/.LatinIME", pkg))
        assertFalse(ImeStatus.isSelected("${pkg}x/.Ime", pkg))
        assertFalse(ImeStatus.isSelected(null, pkg))
        assertTrue(ImeStatus.isEnabled(listOf("a.b", pkg), pkg))
        assertFalse(ImeStatus.isEnabled(listOf("a.b"), pkg))
    }

    @Test fun draftRules() {
        var d = LanguageDraft.from(KeyboardSettings.DEFAULT)
        assertEquals("am", d.primary)
        d = d.makePrimary("ti")
        assertEquals(listOf("ti", "am", "om", "en", "ar"), d.order)
        assertEquals("ti", d.primary)
        d = d.toggle("ti")
        assertEquals("am", d.primary) // first enabled in order
        d = d.toggle("am").toggle("om").toggle("en")
        assertEquals(1, d.enabled.size)
        d = d.copy(enabled = setOf("am")).move("om", -3).move("om", -1)
        assertEquals("om", d.order.first())
        assertEquals(listOf("om", "ti", "en", "am", "ar"), d.moveTo("am", 3).order)
        // Latin-only languages cannot be given a Fidel mode.
        assertEquals(d, d.withMode("om", InputMode.DIRECT_SCRIPT_LAYOUT))
    }

    // --- state machine over the real repository ---

    @Test fun newUserFlowPersistsLanguagesAndCompletion() = runBlocking {
        val repo = open()
        assertFalse(repo.onboardingCompleted.first())
        val m = OnboardingModel(repo)
        m.start()
        assertEquals(WELCOME, m.state.value.step)

        m.onSystemState(none)
        assertEquals(WELCOME, m.state.value.step) // system facts do not move the welcome
        m.next()
        assertEquals(TURN_ON, m.state.value.step)
        m.next() // blocked: Zekey is not on
        assertEquals(TURN_ON, m.state.value.step)

        m.onSystemState(enabledOnly) // back from Android's keyboard list: same step, still blocked
        assertEquals(TURN_ON, m.state.value.step)
        assertFalse(m.state.value.canContinue)
        m.next()
        assertEquals(TURN_ON, m.state.value.step)
        m.onSystemState(both) // back from the picker: same step, now continuable
        assertEquals(TURN_ON, m.state.value.step)
        assertTrue(m.state.value.canContinue)
        m.next()
        assertEquals(LANGUAGES, m.state.value.step)

        m.edit { it.makePrimary("ti").withMode("ti", InputMode.DIRECT_SCRIPT_LAYOUT).toggle("om") }
        assertEquals(KeyboardSettings.DEFAULT, repo.current()) // nothing saved before Continue
        m.next()
        assertEquals(TRY_IT, m.state.value.step)

        val saved = repo.current()
        assertEquals(listOf("ti", "am", "om", "en", "ar"), saved.languages.map { it.languageCode })
        assertEquals(listOf("ti", "am", "en"), saved.enabledLanguages)
        assertEquals(InputMode.DIRECT_SCRIPT_LAYOUT, saved.language("ti")!!.inputMode)
        assertEquals(InputMode.PHONETIC_LATIN_TO_NATIVE, saved.language("am")!!.inputMode) // ADR 0007 U3 default kept
        assertFalse(repo.onboardingCompleted.first())

        m.next() // Finish setup
        assertTrue(m.state.value.finished)
        assertTrue(repo.onboardingCompleted.first())
        assertEquals(null, repo.onboardingProgress())

        restart()
        val again = open()
        assertTrue(again.onboardingCompleted.first())
        assertEquals(saved, again.current())
    }

    @Test fun finishNeedsZekeyOnAndSelected() = runBlocking {
        val repo = open()
        val m = OnboardingModel(repo)
        m.start()
        m.onSystemState(both)
        advanceTo(m, TRY_IT)
        m.onSystemState(enabledOnly) // another keyboard was picked meanwhile
        m.next()
        assertFalse(m.state.value.finished)
        assertFalse(repo.onboardingCompleted.first())
        m.onSystemState(both)
        m.next()
        assertTrue(m.state.value.finished)
    }

    @Test fun anAlreadyOnKeyboardStillShowsTheKeyboardStepWithBothSwitchesDone() = runBlocking {
        val m = OnboardingModel(open())
        m.start()
        m.onSystemState(both)
        m.next()
        assertEquals(TURN_ON, m.state.value.step) // not skipped: the person sees both switches done
        assertEquals(TurnOnAction.CONTINUE, OnboardingFlow.turnOnAction(m.state.value.ime))
        m.next()
        assertEquals(LANGUAGES, m.state.value.step)
    }

    @Test fun skipMarksCompletedWithoutTouchingSettingsOrTheKeyboardFacts() = runBlocking {
        val repo = open()
        val m = OnboardingModel(repo)
        m.start()
        m.next()
        m.edit { it.makePrimary("en") }
        m.finish() // skip
        assertTrue(m.state.value.finished)
        assertTrue(repo.onboardingCompleted.first())
        assertEquals(KeyboardSettings.DEFAULT, repo.current())
        assertEquals(none, m.state.value.ime) // skipping never marks the keyboard as on
        assertEquals(null, repo.onboardingProgress())
    }

    @Test fun rerunStartsFromSavedChoiceAndResetsFlow() = runBlocking {
        val repo = open()
        repo.update { s -> LanguageDraft.from(s).makePrimary("om").applyTo(s) }
        repo.setOnboardingCompleted(true)
        val m = OnboardingModel(repo)
        m.start()
        m.finish()
        assertTrue(m.state.value.finished)
        m.start(restoreProgress = false) // "Run setup again"
        assertFalse(m.state.value.finished)
        assertEquals(WELCOME, m.state.value.step)
        assertEquals("om", m.state.value.draft.primary)
        assertTrue(repo.onboardingCompleted.first()) // stays completed
        // ... and it ends where it did before: finishing leaves the flow with the flag still set.
        m.onSystemState(both)
        advanceTo(m, TRY_IT)
        m.next()
        assertTrue(m.state.value.finished)
        assertTrue(repo.onboardingCompleted.first())
    }

    @Test fun changedModeForgetsRememberedLayoutButUnchangedKeepsIt() = runBlocking {
        val repo = open()
        repo.setLastMode("am", "PHONETIC")
        repo.setLastMode("ti", "FIDEL")
        repo.update { it.copy(writingModes = mapOf("am" to "ABC", "ti" to "FIDEL")) }
        val m = OnboardingModel(repo)
        m.start()
        m.onSystemState(both)
        m.edit { it.withMode("am", InputMode.DIRECT_SCRIPT_LAYOUT) }
        m.edit { it } // no-op edit
        advanceTo(m, LANGUAGES)
        m.next()
        val s = repo.current()
        assertEquals(null, s.lastModes["am"])
        assertEquals("FIDEL", s.lastModes["ti"])
        assertEquals(null, s.writingModes["am"]) // the English writing mode chosen earlier is forgotten too
        assertEquals("FIDEL", s.writingModes["ti"])
    }

    /** ADR 0044: Amharic starts in Phonetic; onboarding shows the mode the keyboard opens in and its pick wins. */
    @Test fun amharicStartsPhoneticAndTheDraftShowsTheModeInForce() = runBlocking {
        val phonetic = InputMode.PHONETIC_LATIN_TO_NATIVE
        // Fresh install, the flow's own default and a state restored after process death: Phonetic.
        assertEquals(phonetic, LanguageDraft.from(KeyboardSettings.DEFAULT).modes["am"])
        assertEquals(phonetic, OnboardingState().draft.modes["am"])
        assertEquals(phonetic, OnboardingState().draft.modes["ti"])
        val fresh = open()
        val first = OnboardingModel(fresh)
        first.start()
        first.onSystemState(both)
        advanceTo(first, LANGUAGES)
        first.next() // LANGUAGES -> TRY_IT, untouched
        assertEquals(phonetic, fresh.current().modeInForce("am"))
        restart()

        // The keyboard was used before (Fidel picked there): a re-run shows Fidel, not the stale setting.
        val repo = open()
        repo.update { it.copy(writingModes = mapOf("am" to "FIDEL"), lastModes = mapOf("am" to "FIDEL")) }
        val m = OnboardingModel(repo)
        m.start(restoreProgress = false)
        m.onSystemState(both)
        assertEquals(InputMode.DIRECT_SCRIPT_LAYOUT, m.state.value.draft.modes["am"])
        m.edit { it.withMode("am", phonetic) }
        advanceTo(m, LANGUAGES)
        m.next()
        val s = repo.current()
        assertEquals(phonetic, s.modeInForce("am")) // the keyboard opens in Phonetic now
        assertEquals(phonetic, s.language("am")!!.inputMode)
        assertEquals(null, s.writingModes["am"])
        assertEquals(null, s.lastModes["am"])
    }

    @Test fun interruptedFlowRestoresStepAndDraftAfterColdRestart() = runBlocking {
        var repo = open()
        var m = OnboardingModel(repo)
        m.start(restoreProgress = true)
        m.next()
        m.edit { it.makePrimary("ti").toggle("om") }
        assertEquals(TURN_ON, m.state.value.step)
        restart()

        // A cold start has no SavedStateHandle; the repository's additive progress record resumes the flow.
        repo = open()
        m = OnboardingModel(repo)
        m.start(restoreProgress = true)
        assertEquals(TURN_ON, m.state.value.step)
        assertEquals("ti", m.state.value.draft.primary)
        assertFalse("om" in m.state.value.draft.enabled)
        assertEquals(KeyboardSettings.DEFAULT, repo.current()) // still a draft until the language step commits it
    }

    @Test fun progressSavedByTheTenStepFlowResumesOnTheMatchingStep() = runBlocking {
        var repo = open()
        repo.saveOnboardingProgress(OnboardingProgressSnapshot(step = "SELECT", languageOrder = listOf("ti"), enabledLanguages = setOf("ti"), languageModes = emptyMap()))
        restart()
        repo = open()
        val m = OnboardingModel(repo)
        m.start(restoreProgress = true)
        assertEquals(TURN_ON, m.state.value.step)
        assertEquals("ti", m.state.value.draft.primary)
    }

    @Test fun theKeyboardStepStaysWhateverTheSystemSays() = runBlocking {
        val m = OnboardingModel(open())
        m.start()
        m.next()
        m.onSystemState(enabledOnly)
        assertEquals(TURN_ON, m.state.value.step)
        m.onSystemState(none) // switched off again in Android's list
        assertEquals(TURN_ON, m.state.value.step)
        assertEquals(none, m.state.value.ime)
    }

    @Test fun explicitRerunIgnoresInterruptedProgress() = runBlocking {
        var repo = open()
        var m = OnboardingModel(repo)
        m.start()
        m.edit { it.makePrimary("ti") }
        restart()

        repo = open()
        m = OnboardingModel(repo)
        m.start(restoreProgress = false)
        assertEquals(WELCOME, m.state.value.step)
        assertEquals("am", m.state.value.draft.primary)
    }

    @Test fun finishClearsInterruptedProgress() = runBlocking {
        var repo = open()
        var m = OnboardingModel(repo)
        m.start()
        m.next()
        m.finish()
        assertEquals(null, repo.onboardingProgress())
        restart()

        repo = open()
        m = OnboardingModel(repo)
        m.start()
        assertEquals(WELCOME, m.state.value.step)
    }

    @Test fun returnToKeyboardSetupGoesBackToTheKeyboardStep() = runBlocking {
        val m = OnboardingModel(open())
        m.start()
        m.onSystemState(both)
        advanceTo(m, TRY_IT)
        m.onSystemState(enabledOnly)
        m.returnToKeyboardSetup()
        assertEquals(TURN_ON, m.state.value.step)
        assertEquals(TurnOnAction.SWITCH, OnboardingFlow.turnOnAction(m.state.value.ime))
    }

    @Test fun backNavigationStaysInRange() = runBlocking {
        val m = OnboardingModel(open())
        m.start()
        m.back()
        assertEquals(WELCOME, m.state.value.step)
        m.next(); m.back()
        assertEquals(WELCOME, m.state.value.step)
        m.onSystemState(both)
        advanceTo(m, TRY_IT)
        m.back()
        assertEquals(LANGUAGES, m.state.value.step)
    }
}
