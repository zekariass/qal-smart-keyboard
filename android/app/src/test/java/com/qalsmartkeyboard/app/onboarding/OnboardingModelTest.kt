package com.qalsmartkeyboard.app.onboarding

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.onboarding.OnboardingStep.*
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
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

    /** Continues through the feature introductions until [target]; fails rather than looping forever at a blocked setup step. */
    private suspend fun advanceTo(m: OnboardingModel, target: OnboardingStep) {
        repeat(OnboardingStep.entries.size + 2) {
            if (m.state.value.step == target) return
            m.next()
        }
        assertEquals(target, m.state.value.step)
    }

    // --- pure rules ---

    @Test fun continueRules() {
        assertTrue(OnboardingFlow.canContinue(PRIVACY, none))
        assertFalse(OnboardingFlow.canContinue(ENABLE, none))
        assertTrue(OnboardingFlow.canContinue(ENABLE, enabledOnly))
        assertFalse(OnboardingFlow.canContinue(SELECT, enabledOnly))
        assertTrue(OnboardingFlow.canContinue(SELECT, both))
        assertTrue(OnboardingFlow.canContinue(LANGUAGES, none))
        assertFalse(OnboardingFlow.canContinue(TUTORIAL, none))
        assertTrue(OnboardingFlow.canContinue(TUTORIAL, both))
        assertTrue(OnboardingFlow.canContinue(ACCOUNT, none))
    }

    @Test fun reconcileSkipsSatisfiedStepsAndFallsBack() {
        assertEquals(ENABLE, OnboardingFlow.reconcile(ENABLE, none))
        assertEquals(SELECT, OnboardingFlow.reconcile(ENABLE, enabledOnly))
        assertEquals(LANGUAGES, OnboardingFlow.reconcile(ENABLE, both))
        assertEquals(LANGUAGES, OnboardingFlow.reconcile(SELECT, both))
        assertEquals(ENABLE, OnboardingFlow.reconcile(SELECT, none)) // disabled again
        assertEquals(LANGUAGES, OnboardingFlow.reconcile(LANGUAGES, none)) // later steps are not pulled back
        assertEquals(PRIVACY, OnboardingFlow.reconcile(PRIVACY, both))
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
        assertEquals(PRIVACY, m.state.value.step)

        m.onSystemState(none)
        assertEquals(PRIVACY, m.state.value.step) // system facts do not move the privacy step
        advanceTo(m, ENABLE)
        m.next() // blocked: not enabled
        assertEquals(ENABLE, m.state.value.step)

        m.onSystemState(enabledOnly) // user came back from system settings: same step, now continuable
        assertEquals(ENABLE, m.state.value.step)
        assertTrue(m.state.value.canContinue)
        m.next()
        assertEquals(SELECT, m.state.value.step)
        m.next() // blocked: not selected
        assertEquals(SELECT, m.state.value.step)
        m.onSystemState(both) // same picker step, now continuable
        assertEquals(SELECT, m.state.value.step)
        assertTrue(m.state.value.canContinue)
        m.next()
        assertEquals(LANGUAGES, m.state.value.step)

        m.edit { it.makePrimary("ti").withMode("ti", InputMode.DIRECT_SCRIPT_LAYOUT).toggle("om") }
        assertEquals(KeyboardSettings.DEFAULT, repo.current()) // nothing saved before Continue
        m.next()
        assertEquals(ACCOUNT, m.state.value.step)

        val saved = repo.current()
        assertEquals(listOf("ti", "am", "om", "en", "ar"), saved.languages.map { it.languageCode })
        assertEquals(listOf("ti", "am", "en"), saved.enabledLanguages)
        assertEquals(InputMode.DIRECT_SCRIPT_LAYOUT, saved.language("ti")!!.inputMode)
        assertEquals(InputMode.PHONETIC_LATIN_TO_NATIVE, saved.language("am")!!.inputMode) // ADR 0007 U3 default kept
        assertFalse(repo.onboardingCompleted.first())

        m.next() // the account step is optional: Continue always works
        assertEquals(TUTORIAL, m.state.value.step)
        m.next() // finish
        assertTrue(m.state.value.finished)
        assertTrue(repo.onboardingCompleted.first())

        restart()
        val again = open()
        assertTrue(again.onboardingCompleted.first())
        assertEquals(saved, again.current())
    }


    @Test fun systemStateUnlocksTheVisibleKeyboardStepWithoutAdvancingPastIt() = runBlocking {
        val m = OnboardingModel(open())
        m.start()
        m.next() // PRIVACY -> FEATURE_LANGUAGE
        while (m.state.value.step != ENABLE) m.next()
        m.onSystemState(enabledOnly)
        assertEquals(ENABLE, m.state.value.step)
        assertTrue(m.state.value.canContinue)

        m.next()
        assertEquals(SELECT, m.state.value.step)
        m.onSystemState(both)
        assertEquals(SELECT, m.state.value.step)
        assertTrue(m.state.value.canContinue)
    }

    @Test fun skipMarksCompletedWithoutTouchingSettings() = runBlocking {
        val repo = open()
        val m = OnboardingModel(repo)
        m.start()
        m.edit { it.makePrimary("en") }
        m.finish() // skip
        assertTrue(repo.onboardingCompleted.first())
        assertEquals(KeyboardSettings.DEFAULT, repo.current())
    }

    @Test fun rerunStartsFromSavedChoiceAndResetsFlow() = runBlocking {
        val repo = open()
        repo.update { s -> LanguageDraft.from(s).makePrimary("om").applyTo(s) }
        repo.setOnboardingCompleted(true)
        val m = OnboardingModel(repo)
        m.start()
        m.finish()
        assertTrue(m.state.value.finished)
        m.start() // "Run setup again"
        assertFalse(m.state.value.finished)
        assertEquals(PRIVACY, m.state.value.step)
        assertEquals("om", m.state.value.draft.primary)
        assertTrue(repo.onboardingCompleted.first()) // stays completed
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
        advanceTo(m, LANGUAGES) // after the intro, ENABLE/SELECT are skipped because the system already satisfies them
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
        advanceTo(first, LANGUAGES) // enable and select are already done
        first.next() // LANGUAGES -> ACCOUNT, untouched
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
        advanceTo(m, ENABLE)
        m.edit { it.makePrimary("ti").toggle("om") }
        assertEquals(ENABLE, m.state.value.step)
        restart()

        // A cold start has no SavedStateHandle; the repository's additive progress record resumes the flow.
        repo = open()
        m = OnboardingModel(repo)
        m.start(restoreProgress = true)
        assertEquals(ENABLE, m.state.value.step)
        assertEquals("ti", m.state.value.draft.primary)
        assertFalse("om" in m.state.value.draft.enabled)
        assertEquals(KeyboardSettings.DEFAULT, repo.current()) // still a draft until the language step commits it
    }

    @Test fun aRestoredPickerStepFallsBackWhenTheKeyboardIsStillOff() = runBlocking {
        val first = OnboardingModel(open())
        first.start()
        advanceTo(first, OnboardingStep.ENABLE)
        first.onSystemState(ImeStatus(enabled = true))
        advanceTo(first, OnboardingStep.SELECT)
        restart()
        val second = OnboardingModel(open())
        second.start()
        assertEquals(OnboardingStep.SELECT, second.state.value.step)
        second.onSystemState(ImeStatus()) // disabled meanwhile: the same value as before anything was read
        assertEquals(OnboardingStep.ENABLE, second.state.value.step)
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
        assertEquals(PRIVACY, m.state.value.step)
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
        assertEquals(PRIVACY, m.state.value.step)
    }

    @Test fun returnToKeyboardSetupChoosesTheMissingStep() = runBlocking {
        val m = OnboardingModel(open())
        m.start()
        m.onSystemState(none)
        m.returnToKeyboardSetup()
        assertEquals(ENABLE, m.state.value.step)
        m.onSystemState(enabledOnly)
        m.returnToKeyboardSetup()
        assertEquals(SELECT, m.state.value.step)
    }

    @Test fun backNavigationStaysInRange() = runBlocking {
        val m = OnboardingModel(open())
        m.start()
        m.back()
        assertEquals(PRIVACY, m.state.value.step)
        m.next(); m.back()
        assertEquals(PRIVACY, m.state.value.step)
    }
}
