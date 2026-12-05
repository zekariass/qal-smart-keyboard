package com.qalsmartkeyboard.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.provider.Settings
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.qalsmartkeyboard.app.auth.AccountSection
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.auth.AuthGraph
import com.qalsmartkeyboard.app.auth.CredentialManagerGoogleSource
import com.qalsmartkeyboard.app.auth.SignInActions
import com.qalsmartkeyboard.app.auth.SignInRoute
import com.qalsmartkeyboard.app.auth.SignInStep
import com.qalsmartkeyboard.app.auth.SignInViewModel
import com.qalsmartkeyboard.app.auth.UpdateRequiredScreen
import com.qalsmartkeyboard.app.auth.openStorePage
import com.qalsmartkeyboard.app.billing.BillingGraph
import com.qalsmartkeyboard.app.billing.PlansRoute
import com.qalsmartkeyboard.app.billing.PlansViewModel
import com.qalsmartkeyboard.app.onboarding.ImeStatusReader
import com.qalsmartkeyboard.app.onboarding.OnboardingAccountContent
import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.app.link.DeepLinks
import com.qalsmartkeyboard.app.packs.PackUpdateScheduler
import com.qalsmartkeyboard.app.privacy.PrivacyGraph
import com.qalsmartkeyboard.app.privacy.PrivacyHost
import com.qalsmartkeyboard.app.privacy.PrivacyRoute
import com.qalsmartkeyboard.app.privacy.PrivacyViewModel
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.app.settings.SettingsRow
import com.qalsmartkeyboard.app.settings.rememberSettingsNavigator
import com.qalsmartkeyboard.app.sync.DictionarySyncRow
import com.qalsmartkeyboard.app.sync.DictionarySyncSection
import com.qalsmartkeyboard.app.sync.SyncGraph
import com.qalsmartkeyboard.app.sync.SyncScheduler
import com.qalsmartkeyboard.api.SessionState
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.passwordmanager.PasswordManagerHost
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import com.qalsmartkeyboard.app.onboarding.OnboardingScreen
import com.qalsmartkeyboard.app.onboarding.OnboardingStep
import com.qalsmartkeyboard.app.onboarding.OnboardingViewModel
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import com.qalsmartkeyboard.core.CoreSmoke
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.app.themes.ThemesHost
import com.qalsmartkeyboard.app.themes.ThemePickerModel
import com.qalsmartkeyboard.app.themes.rememberPremiumThemeAccess
import com.qalsmartkeyboard.app.creative.CreativeStudioRoute
import com.qalsmartkeyboard.app.creative.backup.BackupAccount
import com.qalsmartkeyboard.app.wordart.WordArtHost
import com.qalsmartkeyboard.app.voice.rememberDictation
import com.qalsmartkeyboard.app.email.EmailWriterModel
import com.qalsmartkeyboard.app.email.EmailWriterRoute
import com.qalsmartkeyboard.app.themes.themeStore
import com.qalsmartkeyboard.ime.ai.AiLink
import com.qalsmartkeyboard.ime.AppLanguage
import com.qalsmartkeyboard.ime.KeyboardLabels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.qalsmartkeyboard.ime.ai.TranslationCatalog
import com.qalsmartkeyboard.ime.ai.TranslationLanguages
import java.io.File

@OptIn(FlowPreview::class)
class MainActivity : FragmentActivity() {
    private val repository by lazy { SettingsRepository.get(applicationContext) }

    private val onboarding: OnboardingViewModel by viewModels {
        viewModelFactory { initializer { OnboardingViewModel(SettingsRepository.get(applicationContext), createSavedStateHandle(), restoreInterruptedProgress = !firstLaunchOfInstall) } }
    }

    private val graph by lazy { AuthGraph.get(applicationContext) }

    private val signIn: SignInViewModel by viewModels {
        viewModelFactory { initializer { SignInViewModel(graph.repository) } }
    }

    private val privacy: PrivacyViewModel by viewModels {
        viewModelFactory { initializer { PrivacyViewModel(PrivacyGraph.get(applicationContext)) } }
    }

    // Plans and checkout (ADR 0047): created when the plans screen first shows; polling survives leaving that screen.
    private val plans: PlansViewModel by viewModels {
        viewModelFactory {
            initializer {
                val billing = BillingGraph.get(applicationContext)
                PlansViewModel(billing.newModel(), billing.session)
            }
        }
    }

    // Write Email with AI (ADR 0031): the sender name is remembered in the device-local settings.
    private val email: EmailWriterModel by viewModels {
        viewModelFactory {
            initializer {
                EmailWriterModel(rememberSender = { name -> lifecycleScope.launch { repository.update { it.copy(emailSenderName = name) } } })
            }
        }
    }

    // The keyboard toolbar's link (ADR 0007 D40), consumed once the screen state is known.
    private var pendingLink by mutableStateOf<AiLink?>(null)

    // Device-local and therefore excluded from Android backup. A restored onboarding-completion flag
    // must not make a new installation skip setup before the keyboard has ever been configured here.
    private val firstInstallSetupMarker by lazy { File(noBackupFilesDir, "zekey_setup_presented") }
    private val installLaunchMarker by lazy { File(noBackupFilesDir, "zekey_install_seen") }
    private var firstLaunchOfInstall = false
    private var imeSettingsObserver: ContentObserver? = null

    /** Android notifies these Secure settings while the user is still inside system settings or the picker dialog. */
    private fun observeImeSettings() {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                onboarding.onSystemState(ImeStatusReader.read(this@MainActivity))
            }
        }
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS), false, observer)
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, observer)
        imeSettingsObserver = observer
    }

    /**
     * Some devices neither deliver Secure-setting observer callbacks nor reliable window-focus events for the
     * system IME picker. While those two setup steps are visible, poll the read-only system state briefly so
     * Continue activates as soon as Android commits the user's choice. The read is small, starts only while the
     * activity is started, and stops being meaningful as soon as the user leaves the keyboard setup steps.
     */
    private fun observeKeyboardSetupState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val step = onboarding.state.value.step
                    if (step == OnboardingStep.ENABLE || step == OnboardingStep.SELECT) {
                        onboarding.onSystemState(ImeStatusReader.read(this@MainActivity))
                    }
                    delay(IME_SETUP_POLL_MS)
                }
            }
        }
    }

    private fun markFirstLaunchOfInstall(): Boolean {
        if (installLaunchMarker.exists()) return false
        runCatching { installLaunchMarker.writeText("seen") }
        return true
    }

    private fun needsFirstInstallSetup(): Boolean {
        if (firstInstallSetupMarker.exists() || isUpgradeInstall()) return false
        return true
    }

    private fun markFirstInstallSetupPresented() {
        runCatching { firstInstallSetupMarker.writeText("presented") }
    }

    private fun isUpgradeInstall(): Boolean {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        return info.lastUpdateTime > info.firstInstallTime
    }

    /**
     * ADR 0040: the translation catalogue for "Translate into": the device's copy, refreshed when online (throttled, ETag),
     * on a background thread. The keyboard's names of these languages read [TranslationLanguages.current].
     */
    private suspend fun loadTranslationCatalog(): TranslationCatalog = withContext(Dispatchers.IO) {
        try {
            val actions = com.qalsmartkeyboard.app.ai.AiGraph.get(applicationContext).actions
            actions.refreshCatalog()
            actions.translationCatalog().also { TranslationLanguages.current = it }
        } catch (e: Exception) {
            TranslationCatalog.BUNDLED // the AI client could not start (Keystore): the keyboard languages only
        }
    }

    // ADR 0032: the app's UI language below Android 13 (13+: the platform applies it and recreates the activity).
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeyboardLabels.load(this) // language names shared with the keyboard (AI panels, settings) in the UI language
        firstLaunchOfInstall = markFirstLaunchOfInstall() && !isUpgradeInstall()
        observeImeSettings()
        observeKeyboardSetupState()
        enableEdgeToEdge()
        if (savedInstanceState == null) pendingLink = DeepLinks.fromIntent(intent)
        // A2.3: language-pack updates. The first value is the app-start check; a later change of the
        // mobile-data switch re-queues the check with the new network constraint.
        lifecycleScope.launch {
            var first = true
            repository.settings.map { it.packUpdatesOnMobileData }.distinctUntilChanged().collect { allow ->
                PackUpdateScheduler.schedule(applicationContext, allow, replaceNow = !first)
                first = false
            }
        }
        // A2.4: sync triggers. Periodic (unmetered); app start and a settings change (debounced); sign-in;
        // sign-out forgets the account's sync state. All network work is in SyncWorker, never here.
        SyncScheduler.schedulePeriodic(applicationContext)
        lifecycleScope.launch {
            repository.settings.map { listOf(it.languages, it.numeralStyle, it.theme, it.hapticsEnabled) }
                .distinctUntilChanged().debounce(SETTINGS_DEBOUNCE_MS).collect { SyncScheduler.requestSoon(applicationContext) }
        }
        lifecycleScope.launch {
            var previous: SessionState? = null
            graph.session.state.collect { s ->
                if (s is SessionState.SignedIn) {
                    SyncScheduler.requestSoon(applicationContext)
                    privacy.refreshHistoryFlag() // A2.6: another device may have turned AI history on or off
                } else if (previous is SessionState.SignedIn) {
                    withContext(Dispatchers.IO) { SyncGraph.get(applicationContext).engine.accountChanged() }
                    PrivacyGraph.get(applicationContext).onSignedOut() // the toolbar stops asking for history to be saved
                }
                previous = s
            }
        }
        lifecycleScope.launch {
            // Sign-in finished (also guest -> account, which keeps the session state SignedIn).
            signIn.state.map { it.step == SignInStep.DONE }.distinctUntilChanged().filter { it }.collect {
                withContext(Dispatchers.IO) { SyncGraph.get(applicationContext).engine.signedIn() }
                SyncScheduler.requestSoon(applicationContext)
            }
        }
        setContent {
            val settings by repository.settings.collectAsState(initial = KeyboardSettings.DEFAULT)
            // null while the stored flag loads, so neither screen flashes by mistake.
            val completed by onboarding.completed.collectAsState(initial = null)
            var rerun by rememberSaveable { mutableStateOf(false) }
            val flow by onboarding.state.collectAsState()
            val accountStatus by remember { graph.repository.status() }
                .collectAsState(initial = graph.repository.currentStatus())
            val accountLabel by graph.repository.accountLabel.collectAsState()
            val signInState by signIn.state.collectAsState()
            val updateRequired by graph.updateRequired.collectAsState()
            var updateDismissed by rememberSaveable { mutableStateOf(false) }
            var showSignIn by rememberSaveable { mutableStateOf(false) }
            // The keyboard's "Try AI free — no account needed" opens the sign-in pane guest-first; every other
            // sign-in opening (settings, plans, the e-mail writer, …) keeps the account forms first.
            var signInGuestFirst by rememberSaveable { mutableStateOf(false) }
            var showPlans by rememberSaveable { mutableStateOf(false) }
            // Opened from the keyboard (a lock badge or "See plans", AiLink.UPGRADE): leaving returns to the app the user was typing in.
            var plansFromKeyboard by rememberSaveable { mutableStateOf(false) }
            // "Buy credits" from the keyboard (T8.10): the plans screen scrolls to its AI credits section once.
            var plansFocusCredits by rememberSaveable { mutableStateOf(false) }
            // The privacy area (A2.6): null = closed, else a PrivacyRoute name.
            var privacyRoute by rememberSaveable { mutableStateOf<String?>(null) }
            // Opened from the keyboard's gear: settings offer "Back to typing" (and Back) to return to the app.
            var fromKeyboard by rememberSaveable { mutableStateOf(false) }
            // The theme picker (themes package); themesPreview: a theme to open it on (a locked one tapped on the settings home).
            var themesOpen by rememberSaveable { mutableStateOf(false) }
            var themesPreview by rememberSaveable { mutableStateOf<String?>(null) }
            // Opened from the keyboard's Theme shortcut (ADR 0035): Back returns to the app the user was typing in.
            var themesFromKeyboard by rememberSaveable { mutableStateOf(false) }
            // The settings pages' back stack (ADR 0036); empty = the settings home.
            val settingsNav = rememberSettingsNavigator()
            val themeAccess by rememberPremiumThemeAccess()
            val coreVersion = remember { runCatching { CoreSmoke.coreVersion() }.getOrNull() } // A1.1: proves the UniFFI binding
            // Word Art (ADR 0030).
            var wordArtOpen by rememberSaveable { mutableStateOf(false) }
            // The Creative studio (T8.7): the hub of the creative tools. Its tool and drafts live in the activity's view models,
            // so a trip to the plans screen (a locked premium template) returns to the card being made.
            var creativeOpen by rememberSaveable { mutableStateOf(false) }
            // Zekey Password Manager: a full-screen surface like the creative studio; its vault stays separate from keyboard input.
            var passwordManagerOpen by rememberSaveable { mutableStateOf(false) }
            // Opened from the keyboard's Passwords tile: leaving it returns to the app the user was typing in.
            var passwordManagerFromKeyboard by rememberSaveable { mutableStateOf(false) }
            // Write Email with AI (ADR 0031); opened from the keyboard, Back returns to the app the user was writing in.
            var emailOpen by rememberSaveable { mutableStateOf(false) }
            var emailFromKeyboard by rememberSaveable { mutableStateOf(false) }
            val passwordVaultRepository = remember { PasswordVaultRepositoryProvider.get(applicationContext) }
            passwordVaultRepositoryForLifecycle = passwordVaultRepository
            val link = pendingLink
            LaunchedEffect(link, completed) {
                if (link == null || completed == null) return@LaunchedEffect // wait until the stored flag is read
                pendingLink = null
                val action = DeepLinks.route(link, graph.repository.currentStatus(), completed == true)
                if (action != DeepLinkAction.NONE && action != DeepLinkAction.OPEN_STORE) {
                    // A new keyboard destination: nothing of an earlier one stays on top or keeps "return to typing".
                    passwordManagerOpen = false; passwordManagerFromKeyboard = false; emailFromKeyboard = false
                }
                when (action) {
                    DeepLinkAction.NONE -> Unit
                    DeepLinkAction.SHOW_PRIVACY -> { showSignIn = false; showPlans = false; plansFromKeyboard = false; rerun = false; privacyRoute = PrivacyRoute.DASHBOARD.name }
                    // ADR 0035: the keyboard's "Sign in to use AI": the sign-in pane over the keyboard settings ("Back to typing").
                    DeepLinkAction.SHOW_SIGN_IN -> {
                        signIn.reset(); showPlans = false; plansFromKeyboard = false; privacyRoute = null; themesOpen = false; wordArtOpen = false; creativeOpen = false; emailOpen = false; rerun = false
                        settingsNav.reset() // after the sign-in: the settings home, account first
                        signInGuestFirst = true
                        fromKeyboard = true
                        showSignIn = true
                    }
                    DeepLinkAction.SHOW_PLANS -> { showSignIn = false; privacyRoute = null; showPlans = true; plansFromKeyboard = true; plansFocusCredits = false }
                    DeepLinkAction.SHOW_CREDITS -> { showSignIn = false; privacyRoute = null; showPlans = true; plansFromKeyboard = true; plansFocusCredits = true }
                    DeepLinkAction.OPEN_STORE -> openStorePage(this@MainActivity)
                    DeepLinkAction.SHOW_KEYBOARD_SETTINGS -> {
                        showSignIn = false; showPlans = false; plansFromKeyboard = false; privacyRoute = null; themesOpen = false; wordArtOpen = false; creativeOpen = false; emailOpen = false; rerun = false
                        settingsNav.reset()
                        fromKeyboard = true
                    }
                    DeepLinkAction.SHOW_KEYBOARD_LANGUAGES -> {
                        showSignIn = false; showPlans = false; plansFromKeyboard = false; privacyRoute = null; themesOpen = false; wordArtOpen = false; creativeOpen = false; emailOpen = false; rerun = false
                        settingsNav.reset()
                        settingsNav.open(SettingsPage.LANGUAGES)
                        fromKeyboard = true
                    }
                    DeepLinkAction.SHOW_KEYBOARD_TRANSLATION -> {
                        showSignIn = false; showPlans = false; plansFromKeyboard = false; privacyRoute = null; themesOpen = false; wordArtOpen = false; creativeOpen = false; emailOpen = false; rerun = false
                        settingsNav.reset()
                        settingsNav.open(SettingsPage.TRANSLATION)
                        fromKeyboard = true
                    }
                    DeepLinkAction.SHOW_KEYBOARD_THEMES -> {
                        showSignIn = false; showPlans = false; plansFromKeyboard = false; privacyRoute = null; wordArtOpen = false; creativeOpen = false; emailOpen = false; rerun = false
                        settingsNav.reset()
                        themesPreview = null
                        themesOpen = true
                        themesFromKeyboard = true
                    }
                    DeepLinkAction.SHOW_PASSWORD_MANAGER -> {
                        showSignIn = false; showPlans = false; plansFromKeyboard = false; privacyRoute = null; themesOpen = false; wordArtOpen = false; creativeOpen = false; emailOpen = false; rerun = false
                        passwordManagerOpen = true
                        passwordManagerFromKeyboard = true
                    }
                    DeepLinkAction.SHOW_EMAIL_WRITER -> {
                        showSignIn = false; showPlans = false; plansFromKeyboard = false; privacyRoute = null; themesOpen = false; wordArtOpen = false; creativeOpen = false; rerun = false
                        emailOpen = true
                        emailFromKeyboard = true
                    }
                }
            }
            val googleSource = remember { CredentialManagerGoogleSource(this@MainActivity, BuildConfig.GOOGLE_WEB_CLIENT_ID) }
            val actions = SignInActions(
                onPhone = signIn::setPhone,
                onSendCode = signIn::submitPhone,
                onCode = signIn::setCode,
                onVerify = signIn::submitCode,
                onResend = signIn::resend,
                onAgeConfirmed = signIn::setAgeConfirmed,
                onGoogle = { signIn.google(googleSource) },
                onGuest = signIn::guest,
                onChangeNumber = signIn::backToOptions,
                onDone = {
                    signIn.reset()
                    showSignIn = false
                },
                onMethod = signIn::setMethod,
                onEmail = signIn::setEmail,
                onPassword = signIn::setPassword,
                onTogglePassword = signIn::togglePasswordVisible,
                onEmailMode = signIn::setEmailMode,
                onEmailSubmit = signIn::submitEmail,
                onForgot = signIn::forgotPassword,
                onForgotSubmit = signIn::submitForgot,
                onResetCode = signIn::setResetCode,
                onNewPassword = signIn::setNewPassword,
                onResetSubmit = signIn::submitReset,
            )
            val hasGuest = accountStatus == AccountStatus.Guest
            val systemDark = isSystemInDarkTheme()
            // Published (remote) themes first, as the keyboard resolves them.
            val dark = ThemePickerModel.findTheme(settings.theme)?.let { !it.isLight } ?: systemDark
            // First install on this device always starts in setup, even when Android backup restored an
            // onboarding-completion flag from another installation. A re-run from settings also stays until finished.
            val firstInstallSetup = remember { needsFirstInstallSetup() }
            val showFlow = (completed == false || rerun || firstInstallSetup) && !flow.finished
            LaunchedEffect(flow.finished) {
                if (flow.finished) {
                    markFirstInstallSetupPresented()
                    rerun = false
                }
            }
            // The app follows the keyboard theme's lightness, except onboarding, sign-in and the paywall: those are always
            // branded dark surfaces, so their system bars must use light icons even when the keyboard theme is light.
            val darkSurface = showFlow || showSignIn || showPlans
            LaunchedEffect(dark, darkSurface) {
                val style = if (dark || darkSurface) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            QalSmartKeyboardTheme(darkTheme = dark, dynamicColor = false) {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    when {
                        completed == null -> Unit
                        updateRequired && !updateDismissed -> UpdateRequiredScreen(
                            onOpenStore = { openStorePage(this@MainActivity) },
                            onDismiss = { updateDismissed = true },
                            modifier = Modifier.padding(innerPadding),
                        )
                        // The branded sign-in screen (images/auth-screen.png) draws its own backdrop and handles the
                        // system insets itself (no innerPadding). Back leaves it for the settings (from the keyboard:
                        // the ones with "Back to typing").
                        showSignIn && !showFlow -> {
                            BackHandler { signIn.reset(); showSignIn = false }
                            SignInRoute(
                                signInState, actions, googleSource.isConfigured, graph.repository.guestSupported, hasGuest,
                                onBack = { signIn.reset(); showSignIn = false },
                                guestFirst = signInGuestFirst,
                            )
                        }
                        // ADR 0047: the paywall and checkout draw their own bars. Leaving (Back, or Done after a purchase)
                        // returns to where the user came from: the keyboard's app, the themes, the privacy pages, ...
                        showPlans && !showFlow -> {
                            val closePlans = {
                                showPlans = false
                                plansFocusCredits = false
                                if (plansFromKeyboard) {
                                    plansFromKeyboard = false
                                    finishAndRemoveTask()
                                }
                            }
                            PlansRoute(
                                vm = plans,
                                onBack = closePlans,
                                onSignIn = { signIn.reset(); signInGuestFirst = false; showSignIn = true },
                                onDone = closePlans,
                                focusCredits = plansFocusCredits,
                                onCreditsFocused = { plansFocusCredits = false },
                            )
                        }
                        privacyRoute != null && !showFlow -> PrivacyHost(
                            route = PrivacyRoute.entries.firstOrNull { it.name == privacyRoute } ?: PrivacyRoute.DASHBOARD,
                            onRoute = { privacyRoute = it.name },
                            onClose = { privacyRoute = null },
                            account = accountStatus,
                            viewModel = privacy,
                            onSignIn = { signIn.reset(); signInGuestFirst = false; showSignIn = true },
                            onPlans = { showPlans = true },
                            modifier = Modifier.padding(innerPadding),
                            syncCard = { DictionarySyncSection(accountStatus) },
                            crashReportsOn = settings.crashReports,
                            onCrashReports = { on -> lifecycleScope.launch { repository.update { it.copy(crashReports = on) } } },
                        )
                        // Draws its own top app bar, which takes the status-bar inset (no innerPadding).
                        themesOpen && !showFlow -> ThemesHost(
                            appliedId = settings.theme,
                            store = repository.themeStore(),
                            systemDark = systemDark,
                            onUnlock = { showPlans = true },
                            onBack = {
                                if (themesFromKeyboard) finishAndRemoveTask()
                                themesOpen = false; themesPreview = null; themesFromKeyboard = false
                            },
                            initialPreview = themesPreview,
                        )
                        wordArtOpen && !showFlow -> {
                            BackHandler { wordArtOpen = false }
                            // ADR 0038: the screen keeps clear of the keyboard (imePadding inside; the bars' insets are
                            // consumed here so they are not added twice) and dictates through the platform recogniser.
                            val dictation = rememberDictation(settings) { change -> lifecycleScope.launch { repository.update(change) } }
                            WordArtHost(
                                onBack = { wordArtOpen = false },
                                modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
                                dictation = dictation,
                            )
                        }
                        // The studio's screens draw their own top bars (no innerPadding).
                        creativeOpen && !showFlow -> CreativeStudioRoute(
                            onBack = { creativeOpen = false },
                            onUnlock = { plansFromKeyboard = false; showPlans = true },
                            account = when (accountStatus) {
                                AccountStatus.Registered -> BackupAccount.REGISTERED
                                AccountStatus.Guest -> BackupAccount.GUEST
                                is AccountStatus.SignedOut -> BackupAccount.SIGNED_OUT
                            },
                            onSignIn = { signIn.reset(); signInGuestFirst = false; showSignIn = true },
                        )
                        passwordManagerOpen && !showFlow -> {
                            val closePasswordManager = {
                                if (passwordManagerFromKeyboard) finishAndRemoveTask()
                                passwordManagerOpen = false
                                passwordManagerFromKeyboard = false
                            }
                            BackHandler(onBack = closePasswordManager)
                            PasswordManagerHost(
                                passwordVaultRepository,
                                account = accountStatus,
                                onSignIn = { signIn.reset(); signInGuestFirst = false; showSignIn = true },
                                onBack = closePasswordManager,
                            )
                        }
                        emailOpen && !showFlow -> {
                            val closeEmail = {
                                if (emailFromKeyboard) finishAndRemoveTask()
                                emailOpen = false
                                emailFromKeyboard = false
                            }
                            BackHandler(onBack = closeEmail)
                            val dictation = rememberDictation(settings) { change -> lifecycleScope.launch { repository.update(change) } }
                            EmailWriterRoute(
                                model = email,
                                senderName = settings.emailSenderName,
                                onLink = { l ->
                                    when (l) {
                                        AiLink.UPGRADE -> showPlans = true
                                        AiLink.BUY_CREDITS -> { showPlans = true; plansFocusCredits = true }
                                        AiLink.SIGN_IN -> { signIn.reset(); signInGuestFirst = false; showSignIn = true }
                                        AiLink.UPDATE_APP -> openStorePage(this@MainActivity)
                                        else -> privacyRoute = PrivacyRoute.DASHBOARD.name
                                    }
                                },
                                onBack = closeEmail,
                                modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
                                dictation = dictation,
                            )
                        }
                        showFlow -> OnboardingScreen(
                            state = flow,
                            onNext = onboarding::next,
                            onBack = onboarding::back,
                            onSkip = onboarding::skip,
                            onEdit = onboarding::edit,
                            onReturnToKeyboardSetup = onboarding::returnToKeyboardSetup,
                            accountContent = {
                                OnboardingAccountContent(
                                    state = signInState,
                                    actions = actions,
                                    googleAvailable = googleSource.isConfigured,
                                    guestAvailable = graph.repository.guestSupported,
                                    hasGuestSession = hasGuest,
                                    accountStatus = accountStatus,
                                )
                            },
                        )
                        // Settings draw their own top app bar and handle the system-bar insets (no innerPadding).
                        else -> SettingsScreen(
                            settings, repository,
                            navigator = settingsNav,
                            themeAccess = themeAccess,
                            systemDark = systemDark,
                            keyboardReady = flow.ime.enabled && flow.ime.selected,
                            account = accountStatus,
                            accountLabel = accountLabel,
                            onSignIn = { signIn.reset(); signInGuestFirst = false; showSignIn = true },
                            fromKeyboard = fromKeyboard,
                            onBackToTyping = { finishAndRemoveTask() },
                            onRunSetup = {
                                onboarding.restart()
                                rerun = true
                            },
                            onOpenThemes = { id -> themesPreview = id; themesOpen = true; themesFromKeyboard = false },
                            onOpenWordArt = { wordArtOpen = true },
                            onOpenCreative = { creativeOpen = true },
                            onOpenEmail = { emailOpen = true },
                            onOpenPrivacy = { privacyRoute = PrivacyRoute.DASHBOARD.name },
                            onOpenPasswordManager = { passwordManagerOpen = true },
                            syncContent = { DictionarySyncRow(accountStatus) },
                            accountContent = {
                                AccountSection(
                                    status = accountStatus,
                                    label = accountLabel,
                                    onSignIn = { signIn.reset(); signInGuestFirst = false; showSignIn = true },
                                    onSignOut = { signIn.reset(); signIn.signOut() },
                                )
                                SettingsRow(
                                    stringResource(R.string.plans_title),
                                    onClick = { plansFromKeyboard = false; showPlans = true },
                                    summary = stringResource(R.string.plans_account_summary),
                                )
                            },
                            coreVersion = coreVersion,
                            translationCatalog = ::loadTranslationCatalog,
                        )
                    }
                }
            }
        }
    }

    @Volatile
    private var passwordVaultRepositoryForLifecycle: PasswordVaultRepository? = null

    private companion object {
        const val SETTINGS_DEBOUNCE_MS = 2_000L
        const val IME_SETUP_POLL_MS = 500L
    }

    // CLEAR_TOP from the keyboard reaches a running activity here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DeepLinks.fromIntent(intent)?.let { pendingLink = it }
    }

    override fun onDestroy() {
        imeSettingsObserver?.let { contentResolver.unregisterContentObserver(it) }
        imeSettingsObserver = null
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        // Defence in depth: leaving the companion app arms the vault auto-lock (or locks at once in immediate mode).
        // The repository reference exists only after setContent composes; the nullable holder is set there.
        passwordVaultRepositoryForLifecycle?.onBackground()
    }

    override fun onStart() {
        super.onStart()
        passwordVaultRepositoryForLifecycle?.onForeground()
    }

    override fun onResume() {
        super.onResume()
        onboarding.onSystemState(ImeStatusReader.read(this))
    }

    // The input-method picker is a dialog window: the activity may not pause, but it loses and regains focus.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) onboarding.onSystemState(ImeStatusReader.read(this))
    }
}
