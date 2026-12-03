package com.qalsmartkeyboard.app.onboarding

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qalsmartkeyboard.data.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Survives rotation and, through [saved], process death: the current step and the language draft
 * are kept in the `SavedStateHandle` (ADR 0007 D12), so coming back from system settings after
 * Android killed the app resumes the same step. The logic lives in [OnboardingModel].
 */
class OnboardingViewModel(
    private val repository: SettingsRepository,
    saved: SavedStateHandle = SavedStateHandle(),
    private val restoreInterruptedProgress: Boolean = true,
) : ViewModel() {
    private val restored = OnboardingSaver.restore(saved)
    private val model = OnboardingModel(repository, restored)
    val state: StateFlow<OnboardingState> = model.state

    /** Stored "completed or skipped" flag. */
    val completed: Flow<Boolean> get() = repository.onboardingCompleted

    init {
        OnboardingSaver.bind(saved, viewModelScope, model.state)
        // A restored flow carries on where it was. A cold start resumes the interrupted flow stored locally.
        if (restored == null) viewModelScope.launch { model.start(restoreProgress = restoreInterruptedProgress) }
    }

    /** Explicit "run setup again": discard an interrupted draft and start from the saved settings. */
    fun restart() { viewModelScope.launch { model.start(restoreProgress = false) } }
    fun onSystemState(ime: ImeStatus) { viewModelScope.launch { model.onSystemState(ime) } }
    fun next() { viewModelScope.launch { model.next() } }
    fun back() { viewModelScope.launch { model.back() } }
    fun skip() { viewModelScope.launch { model.finish() } }
    fun edit(change: (LanguageDraft) -> LanguageDraft) { viewModelScope.launch { model.edit(change) } }
    fun returnToKeyboardSetup() { viewModelScope.launch { model.returnToKeyboardSetup() } }
}

/** Reads the facts about our IME from the system (no text, no per-app data). */
object ImeStatusReader {
    fun read(context: Context): ImeStatus {
        val pkg = context.packageName
        val imm = context.getSystemService(InputMethodManager::class.java)
        val enabled = ImeStatus.isEnabled(imm?.enabledInputMethodList.orEmpty().map { it.packageName }, pkg)
        val selected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            imm?.currentInputMethodInfo?.packageName == pkg
        } else {
            val default = runCatching { Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) }.getOrNull()
            ImeStatus.isSelected(default, pkg)
        }
        return ImeStatus(enabled = enabled, selected = selected)
    }
}
