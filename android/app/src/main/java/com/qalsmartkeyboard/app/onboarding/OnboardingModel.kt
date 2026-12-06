package com.qalsmartkeyboard.app.onboarding

import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.OnboardingProgressSnapshot
import com.qalsmartkeyboard.data.LanguageRules
import com.qalsmartkeyboard.data.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** Steps of the first-run flow, in order. */
/** ACCOUNT is optional (A2.2): typing needs no account, "Continue" always works. */
enum class OnboardingStep { PRIVACY, FEATURE_LANGUAGE, FEATURE_PASSWORDS, FEATURE_CREATIVE, FEATURE_TOOLS, ENABLE, SELECT, LANGUAGES, ACCOUNT, TUTORIAL }

/** What the system says about our IME right now. */
data class ImeStatus(val enabled: Boolean = false, val selected: Boolean = false) {
    companion object {
        /** `Settings.Secure.DEFAULT_INPUT_METHOD` is "package/service"; ours starts with our package. */
        fun isSelected(defaultInputMethodId: String?, packageName: String): Boolean =
            defaultInputMethodId?.substringBefore('/') == packageName

        fun isEnabled(enabledPackages: Collection<String>, packageName: String): Boolean = packageName in enabledPackages
    }
}

/** Pure step rules (no Android, no I/O). */
object OnboardingFlow {
    /** Enable and select must be done before moving on with "Continue"; the user can still skip the whole flow. */
    fun canContinue(step: OnboardingStep, ime: ImeStatus): Boolean = when (step) {
        OnboardingStep.ENABLE -> ime.enabled
        OnboardingStep.SELECT -> ime.enabled && ime.selected
        // The last screen must not declare success while Android would still open another keyboard.
        OnboardingStep.TUTORIAL -> ime.enabled && ime.selected
        else -> true
    }

    /**
     * Moves forward over steps the system already satisfies and back when a prerequisite was lost
     * (for example the keyboard was disabled again while the picker step was showing).
     */
    fun reconcile(step: OnboardingStep, ime: ImeStatus): OnboardingStep {
        var s = step
        while (true) {
            s = when {
                s == OnboardingStep.ENABLE && ime.enabled -> OnboardingStep.SELECT
                s == OnboardingStep.SELECT && !ime.enabled -> OnboardingStep.ENABLE
                s == OnboardingStep.SELECT && ime.selected -> OnboardingStep.LANGUAGES
                else -> return s
            }
        }
    }

    fun next(step: OnboardingStep): OnboardingStep = OnboardingStep.entries.getOrElse(step.ordinal + 1) { step }
    fun previous(step: OnboardingStep): OnboardingStep = OnboardingStep.entries.getOrElse(step.ordinal - 1) { step }
}

/**
 * The language choice being edited: all known languages in the user's order, which are enabled, and
 * the input mode per language. The primary language is the first enabled one (this is also how the
 * IME and the sync items define it). Nothing is saved until [applyTo] is committed.
 */
data class LanguageDraft(
    val order: List<String>,
    val enabled: Set<String>,
    val modes: Map<String, InputMode>,
) {
    val primary: String? get() = order.firstOrNull { it in enabled }

    fun toggle(code: String): LanguageDraft = when {
        code !in order -> this
        code in enabled -> if (enabled.size <= 1) this else copy(enabled = enabled - code)
        else -> copy(enabled = enabled + code)
    }

    /** Enables [code] and puts it first. */
    fun makePrimary(code: String): LanguageDraft =
        if (code !in order) this else copy(order = listOf(code) + (order - code), enabled = enabled + code)

    fun move(code: String, delta: Int): LanguageDraft {
        val from = order.indexOf(code)
        if (from < 0) return this
        return moveTo(code, from + delta)
    }

    fun moveTo(code: String, targetIndex: Int): LanguageDraft {
        val from = order.indexOf(code)
        if (from < 0) return this
        val to = targetIndex.coerceIn(0, order.lastIndex)
        val list = order.toMutableList().apply { add(to, removeAt(from)) }
        return copy(order = list)
    }

    fun withMode(code: String, mode: InputMode): LanguageDraft =
        if (mode in LanguageRules.allowedModes(code)) copy(modes = modes + (code to mode)) else this

    /**
     * Writes the draft into [s]. The draft's modes are the modes in force ([KeyboardSettings.modeInForce]: what the keyboard
     * opens in); a language whose mode the user changed here gets it through [KeyboardSettings.withLanguageMode], which
     * also replaces the keyboard's remembered layout and writing mode, so the keyboard opens in the chosen mode (ADR 0044).
     * A language left as it was keeps everything.
     */
    fun applyTo(s: KeyboardSettings): KeyboardSettings {
        val byCode = s.languages.associateBy { it.languageCode }
        val languages = order.mapNotNull { c -> byCode[c]?.copy(enabled = c in enabled) }
        var out = s.copy(languages = languages)
        for (c in order) {
            val m = modes[c] ?: continue
            if (m != s.modeInForce(c)) out = out.withLanguageMode(c, m)
        }
        return out
    }

    companion object {
        fun from(s: KeyboardSettings) = LanguageDraft(
            order = s.languages.map { it.languageCode },
            enabled = s.enabledLanguages.toSet(),
            modes = s.languages.associate { it.languageCode to (s.modeInForce(it.languageCode) ?: it.inputMode) },
        )
    }
}

private fun LanguageDraft.restoring(progress: OnboardingProgressSnapshot): LanguageDraft {
    val known = order
    val savedOrder = progress.languageOrder.filter { it in known }.distinct()
    val restoredOrder = savedOrder + known.filter { it !in savedOrder }
    val validEnabled = progress.enabledLanguages.filter { it in known }.toSet()
    val restoredEnabled = if (validEnabled.isEmpty()) enabled else validEnabled
    val restoredModes = HashMap(modes)
    for ((code, raw) in progress.languageModes) {
        val mode = InputMode.entries.firstOrNull { it.name == raw } ?: continue
        if (code in known && mode in LanguageRules.allowedModes(code)) restoredModes[code] = mode
    }
    return LanguageDraft(restoredOrder, restoredEnabled, restoredModes)
}

private fun OnboardingState.progressSnapshot() = OnboardingProgressSnapshot(
    step = step.name,
    languageOrder = draft.order,
    enabledLanguages = draft.enabled,
    languageModes = draft.modes.mapValues { it.value.name },
)

data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.PRIVACY,
    val ime: ImeStatus = ImeStatus(),
    val draft: LanguageDraft = LanguageDraft.from(KeyboardSettings.DEFAULT),
    /** True once the flow was completed or skipped (the host then leaves the flow). */
    val finished: Boolean = false,
) {
    val canContinue: Boolean get() = OnboardingFlow.canContinue(step, ime)
}

/** Onboarding state machine over [SettingsRepository]; Android-free so it is JVM-tested. */
class OnboardingModel(
    private val repository: SettingsRepository,
    /** State restored after process death (see [OnboardingSaver]); null on a fresh start. */
    initial: OnboardingState? = null,
) {
    private val _state = MutableStateFlow(initial ?: OnboardingState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    /**
     * Starts the flow with the saved language choice as the draft. On a cold start [restoreProgress]
     * resumes an interrupted flow from the repository; an explicit re-run passes false so it starts clean.
     */
    suspend fun start(restoreProgress: Boolean = true) {
        _state.update { OnboardingState(ime = it.ime, draft = it.draft) } // reset at once (finished = false)
        val baseDraft = LanguageDraft.from(repository.current())
        var restored = OnboardingState(ime = _state.value.ime, draft = baseDraft)
        if (restoreProgress) {
            repository.onboardingProgress()?.let { progress ->
                restored = restored.copy(
                    step = OnboardingStep.entries.firstOrNull { it.name == progress.step } ?: OnboardingStep.PRIVACY,
                    draft = baseDraft.restoring(progress),
                )
            }
        } else {
            repository.clearOnboardingProgress()
        }
        _state.update { it.copy(step = restored.step, draft = restored.draft, finished = false) }
        // A completed flow starts no progress record by itself; an explicit re-run (restoreProgress = false) does.
        if (!restoreProgress || !repository.onboardingCompleted.first()) saveProgress()
    }

    /** Call on resume and window focus with the current system facts. */
    suspend fun onSystemState(ime: ImeStatus) {
        val before = _state.value.step
        _state.update { s ->
            // Stay on the setup step being shown: the status card and Continue button update in place when the
            // user returns from Android's settings/picker. Forward skipping is only applied while advancing. The fallback
            // also applies when the status did not change: a restored SELECT step with the keyboard off equals the default.
            val fallback = if (s.step == OnboardingStep.SELECT && !ime.enabled) OnboardingStep.ENABLE else s.step
            if (s.ime == ime && s.step == fallback) s else s.copy(ime = ime, step = fallback)
        }
        if (_state.value.step != before) saveProgress()
    }

    /** Moves to the next step; on the language step the choice is saved first. At the end it finishes. */
    suspend fun next() {
        val s = _state.value
        if (!s.canContinue) return
        if (s.step == OnboardingStep.LANGUAGES) repository.update { s.draft.applyTo(it) }
        if (s.step == OnboardingStep.TUTORIAL) return finish()
        _state.update { it.copy(step = OnboardingFlow.reconcile(OnboardingFlow.next(it.step), it.ime)) }
        saveProgress()
    }

    suspend fun back() {
        _state.update { it.copy(step = OnboardingFlow.previous(it.step)) }
        saveProgress()
    }

    suspend fun edit(change: (LanguageDraft) -> LanguageDraft) {
        _state.update { it.copy(draft = change(it.draft)) }
        saveProgress()
    }

    /** From the test screen back to the first keyboard-setup step that is not satisfied. */
    suspend fun returnToKeyboardSetup() {
        val target = if (_state.value.ime.enabled) OnboardingStep.SELECT else OnboardingStep.ENABLE
        _state.update { it.copy(step = target) }
        saveProgress()
    }

    private suspend fun saveProgress() {
        if (!_state.value.finished) repository.saveOnboardingProgress(_state.value.progressSnapshot())
    }

    /** Done (after the tutorial) or skipped: remember it so the flow is not shown again; it can be re-run from settings. */
    suspend fun finish() {
        repository.setOnboardingCompleted(true)
        repository.clearOnboardingProgress()
        _state.update { it.copy(finished = true) }
    }
}
