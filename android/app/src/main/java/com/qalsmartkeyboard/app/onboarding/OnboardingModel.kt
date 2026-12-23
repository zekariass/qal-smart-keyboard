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

/**
 * Steps of the first-run flow, in order (U3.2): a welcome, then three counted steps. There is no account step: sign-in
 * is on demand (Settings, the keyboard's AI prompts), and typing needs no account.
 */
enum class OnboardingStep {
    WELCOME, TURN_ON, LANGUAGES, TRY_IT;

    /** 1..3 for the counted steps ("Step 2 of 3"), 0 for the welcome. */
    val number: Int get() = ordinal

    companion object {
        const val COUNTED = 3

        /**
         * The step saved under [name]. Names from the earlier ten-step flow map to the step that took their place, so an
         * interrupted setup from an older version resumes sensibly; anything else starts at the welcome.
         */
        fun parse(name: String?): OnboardingStep = when (name) {
            "WELCOME", "PRIVACY", "FEATURE_LANGUAGE", "FEATURE_PASSWORDS", "FEATURE_CREATIVE", "FEATURE_TOOLS" -> WELCOME
            "TURN_ON", "ENABLE", "SELECT" -> TURN_ON
            "LANGUAGES" -> LANGUAGES
            "TRY_IT", "ACCOUNT", "TUTORIAL" -> TRY_IT
            else -> WELCOME
        }
    }
}

/** What the system says about our IME right now. */
data class ImeStatus(val enabled: Boolean = false, val selected: Boolean = false) {
    companion object {
        /** `Settings.Secure.DEFAULT_INPUT_METHOD` is "package/service"; ours starts with our package. */
        fun isSelected(defaultInputMethodId: String?, packageName: String): Boolean =
            defaultInputMethodId?.substringBefore('/') == packageName

        fun isEnabled(enabledPackages: Collection<String>, packageName: String): Boolean = packageName in enabledPackages
    }
}

/** What the one primary button of the "Turn on Zekey" step does next. */
enum class TurnOnAction {
    /** Open Android's keyboard list ([android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS]). */
    ENABLE,

    /** Show Android's keyboard picker. */
    SWITCH,

    /** Both switches are on: go to the languages. */
    CONTINUE,
}

/** What the "Try it" field shows after the person typed: a nudge towards the next word, or the finish. */
enum class TryItCoaching { NONE, SALAM_TYPED, THANKS_TYPED }

/** Pure step rules (no Android, no I/O). */
object OnboardingFlow {
    /**
     * "Continue" on the keyboard step and "Finish setup" need Zekey to be on and selected; the user can still skip the
     * whole flow. The last screen must not declare success while Android would still open another keyboard.
     */
    fun canContinue(step: OnboardingStep, ime: ImeStatus): Boolean = when (step) {
        OnboardingStep.TURN_ON, OnboardingStep.TRY_IT -> ime.enabled && ime.selected
        else -> true
    }

    /** The next thing the single button of the keyboard step does, from what the system says now. */
    fun turnOnAction(ime: ImeStatus): TurnOnAction = when {
        !ime.enabled -> TurnOnAction.ENABLE
        !ime.selected -> TurnOnAction.SWITCH
        else -> TurnOnAction.CONTINUE
    }

    /** The coaching under the try field for what it holds (the later word wins; a Latin or other text coaches nothing). */
    fun coaching(typed: String): TryItCoaching = when {
        THANKS in typed -> TryItCoaching.THANKS_TYPED
        SALAM in typed -> TryItCoaching.SALAM_TYPED
        else -> TryItCoaching.NONE
    }

    const val SALAM = "ሰላም"
    const val THANKS = "አመሰግናለሁ"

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
    val step: OnboardingStep = OnboardingStep.WELCOME,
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
                    step = OnboardingStep.parse(progress.step),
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

    /**
     * Call on resume and window focus with the current system facts. The step stays where it is: the checklist and its
     * button update in place when the user returns from Android's settings or the picker.
     */
    fun onSystemState(ime: ImeStatus) {
        _state.update { s -> if (s.ime == ime) s else s.copy(ime = ime) }
    }

    /** Moves to the next step; on the language step the choice is saved first. After the last step it finishes. */
    suspend fun next() {
        val s = _state.value
        if (!s.canContinue) return
        if (s.step == OnboardingStep.LANGUAGES) repository.update { s.draft.applyTo(it) }
        if (s.step == OnboardingStep.TRY_IT) return finish()
        _state.update { it.copy(step = OnboardingFlow.next(it.step)) }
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

    /** From the try screen back to the keyboard step, when Zekey is no longer on or selected. */
    suspend fun returnToKeyboardSetup() {
        _state.update { it.copy(step = OnboardingStep.TURN_ON) }
        saveProgress()
    }

    private suspend fun saveProgress() {
        if (!_state.value.finished) repository.saveOnboardingProgress(_state.value.progressSnapshot())
    }

    /** Done (after the try step) or skipped: remember it so the flow is not shown again; it can be re-run from settings. */
    suspend fun finish() {
        repository.setOnboardingCompleted(true)
        repository.clearOnboardingProgress()
        _state.update { it.copy(finished = true) }
    }
}
