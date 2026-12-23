package com.qalsmartkeyboard.app.home

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ai.AiGraph
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.navigation.AppNavigator
import com.qalsmartkeyboard.app.onboarding.ImeStatus
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.app.settings.nativeLanguageName
import com.qalsmartkeyboard.app.themes.normalizedApplied
import com.qalsmartkeyboard.app.voice.VoicePermissionAttempts
import com.qalsmartkeyboard.app.themes.ThemePickerModel
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.packs.PackStorage
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeNames
import com.qalsmartkeyboard.ime.userdict.UserDictionary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * The Home tab: gathers what the dashboard shows from the app's existing sources, then hands the decided
 * [HomeUiState] to [HomeScreen]. No call of its own beyond the throttled plan-hint refresh the creative screens already
 * make.
 *
 * - keyboard on / selected: [ime] (the activity re-reads it on resume, on window focus and when Android's keyboard
 *   settings change);
 * - language packs, microphone permission, dictionary and vault counts, AI allowance: read again each time the screen
 *   resumes (coming back from Android's settings), off the main thread where they touch disk;
 * - the vault count is read only while the vault is already unlocked, and only its size is kept.
 */
@Composable
fun HomeRoute(
    settings: KeyboardSettings,
    ime: ImeStatus,
    account: AccountStatus,
    systemDark: Boolean,
    navigator: AppNavigator,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    firstName: String? = null,
) {
    val context = LocalContext.current
    val resumes = rememberResumeCount()

    val packFiles by produceState<Set<String>?>(null, resumes) {
        value = withContext(Dispatchers.IO) { runCatching { packFileNames(context) }.getOrNull() }
    }
    val micGranted = remember(resumes) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val micAsked = remember(resumes) { VoicePermissionAttempts.happened(context) }
    val dictionaryWords by produceState<Int?>(null, resumes) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dictionary = UserDictionary.get(context)
                dictionary.load()
                UserDictionary.LANGUAGES.sumOf { dictionary.words(it).size }
            }.getOrNull()
        }
    }
    val vaultLogins by rememberVaultLoginCount(resumes)
    val availability by rememberAiAvailability(resumes)

    val registered = account == AccountStatus.Registered
    val inputs = HomeInputs(
        facts = HomeFacts(
            imeEnabled = ime.enabled,
            imeSelected = ime.selected,
            enabledLanguages = settings.enabledLanguages,
            packFiles = packFiles,
            voiceTypingOn = settings.voiceTypingEnabled,
            micGranted = micGranted,
            micAsked = micAsked,
        ),
        registered = registered,
        hasSession = account !is AccountStatus.SignedOut,
        availability = availability,
        themeName = activeThemeName(context, settings, systemDark),
        dictionaryWords = dictionaryWords,
        vaultLogins = vaultLogins,
        dayOfYear = LocalDate.now().dayOfYear,
        firstName = firstName,
    )
    val state = HomeUiStates.of(inputs) { code -> nativeLanguageName(code) }

    HomeScreen(
        state = state,
        modifier = modifier,
        padding = padding,
        actions = HomeActions(
            onAvatar = {
                if (registered) navigator.open(AppDestination.SettingsPageRoute(SettingsPage.ACCOUNT)) else onSignIn()
            },
            onFix = { issue -> runFix(context, HomeFixes.of(issue, context.packageName), navigator) },
            onTile = { tile ->
                when (val target = tile.target) {
                    is HomeTarget.Open -> navigator.open(target.destination)
                    is HomeTarget.Tab -> navigator.selectTab(target.tab)
                }
            },
            onGetPro = { navigator.open(AppDestination.Plans()) },
        ),
    )
}

/** Performs a Fix button's action: an activity, Android's keyboard picker, or a page of the app. */
internal fun runFix(context: Context, action: HomeFixAction, navigator: AppNavigator) {
    if (action is HomeFixAction.Open) navigator.open(action.destination) else runSystemFix(context, action)
}

/** The system part of a fix (an activity or Android's keyboard picker); the setup's single button uses it too. */
internal fun runSystemFix(context: Context, action: HomeFixAction) {
    when (action) {
        is HomeFixAction.StartActivity -> try {
            context.startActivity(action.intent)
        } catch (_: ActivityNotFoundException) {
            action.fallback?.let { runCatching { context.startActivity(it) } }
        }
        HomeFixAction.ShowKeyboardPicker ->
            runCatching { context.getSystemService(InputMethodManager::class.java)?.showInputMethodPicker() }
        is HomeFixAction.Open -> Unit
    }
}

/** Counts up each time the screen resumes, so what Android's settings or the permission dialog changed is read again. */
@Composable
internal fun rememberResumeCount(): Int {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var count by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) count++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return count
}

/** The names of the pack files the keyboard can load: the bundled ones and the installed ones. */
private fun packFileNames(context: Context): Set<String> {
    val bundled = PackStorage.bundledFiles(context).map { it.name }
    val installed = PackStorage.installedDir(context).listFiles { f -> f.isFile && f.name.endsWith(".pack") }.orEmpty().map { it.name }
    return (bundled + installed).toSet()
}

/**
 * The number of vault entries while the vault is unlocked, else null (locked: no number is shown). Only the size is kept;
 * the decrypted entries stay in the repository's own cache, which it drops on lock.
 */
@Composable
private fun rememberVaultLoginCount(resumes: Int): State<Int?> {
    val context = LocalContext.current
    val repository = remember { PasswordVaultRepositoryProvider.get(context) }
    val unlocked by repository.unlocked.collectAsState()
    return produceState<Int?>(null, unlocked, resumes) {
        value = if (!unlocked) null else runCatching { repository.entries().size }.getOrNull()
    }
}

/**
 * The keyboard's cached plan state ([AiAvailability]), kept current through its listener. The plan hints are refreshed
 * once per resume (throttled to five minutes by the client; it does nothing signed out), as the creative screens do.
 */
@Composable
internal fun rememberAiAvailability(resumes: Int): State<AiAvailability?> {
    val context = LocalContext.current
    val state = produceState<AiAvailability?>(null, resumes) {
        val graph = withContext(Dispatchers.IO) { runCatching { AiGraph.get(context) }.getOrNull() } ?: return@produceState
        value = graph.actions.availability
        val handle = graph.actions.addAvailabilityListener { value = graph.actions.availability }
        withContext(Dispatchers.IO) { runCatching { graph.entitlements.refresh() } }
        value = graph.actions.availability
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            handle.close()
        }
    }
    return state
}

private fun activeThemeName(context: Context, settings: KeyboardSettings, systemDark: Boolean): String {
    val id = normalizedApplied(settings.theme)
    if (id == ThemeCatalog.SYSTEM_ID) return context.getString(R.string.themes_system)
    val custom = CustomTheme.build(CustomTheme.parse(settings.customTheme) ?: CustomTheme.DEFAULT_SPEC)
    return ThemeNames.name(context, ThemePickerModel.previewTheme(id, systemDark, custom))
}
