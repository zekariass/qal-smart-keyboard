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
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.qalsmartkeyboard.app.ai.AiGraph
import com.qalsmartkeyboard.app.auth.AccountContent
import com.qalsmartkeyboard.app.auth.AccountLinks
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
import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.app.link.DeepLinks
import com.qalsmartkeyboard.app.packs.PackUpdateScheduler
import com.qalsmartkeyboard.app.privacy.PrivacyGraph
import com.qalsmartkeyboard.app.privacy.PrivacyHost
import com.qalsmartkeyboard.app.privacy.PrivacyRoute
import com.qalsmartkeyboard.app.privacy.PrivacyViewModel
import com.qalsmartkeyboard.app.settings.SettingsDestination
import com.qalsmartkeyboard.app.settings.SettingsKeys
import com.qalsmartkeyboard.app.settings.SettingsRow
import com.qalsmartkeyboard.app.settings.settingsRow
import com.qalsmartkeyboard.app.sync.DictionarySyncRow
import com.qalsmartkeyboard.app.sync.DictionarySyncSection
import com.qalsmartkeyboard.app.sync.SyncGraph
import com.qalsmartkeyboard.app.sync.SyncScheduler
import com.qalsmartkeyboard.api.SessionState
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.passwordmanager.PasswordManagerHost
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
import com.qalsmartkeyboard.app.creative.CreateScreen
import com.qalsmartkeyboard.app.creative.CreativeStudioRoute
import com.qalsmartkeyboard.app.creative.CreativeStudioViewModel
import com.qalsmartkeyboard.app.creative.activityViewModel
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.navigation.AppGate
import com.qalsmartkeyboard.app.navigation.AppGates
import com.qalsmartkeyboard.app.home.HomeRoute
import com.qalsmartkeyboard.app.navigation.AppNavShell
import com.qalsmartkeyboard.app.navigation.AppNavigator
import com.qalsmartkeyboard.app.navigation.appDestination
import com.qalsmartkeyboard.app.navigation.rememberAppNavigator
import com.qalsmartkeyboard.app.creative.backup.BackupAccount
import com.qalsmartkeyboard.app.wordart.WordArtHost
import com.qalsmartkeyboard.app.voice.rememberDictation
import com.qalsmartkeyboard.app.email.EmailWriterModel
import com.qalsmartkeyboard.app.email.EmailWriterRoute
import com.qalsmartkeyboard.app.themes.customThemeStore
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
                    if (step == OnboardingStep.TURN_ON || step == OnboardingStep.TRY_IT) {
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
        // The vault repository installs its process-wide auto-lock (foreground tracking) and sign-out hooks on first use;
        // creating it before onStart lets the tracker see this activity start.
        PasswordVaultRepositoryProvider.get(applicationContext)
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
            // U3.1: one route model and back stack (navigation-compose) instead of a flag per screen. It lives above the
            // gates, so setup or the update notice showing does not lose it; the stack survives process death.
            val navigator = rememberAppNavigator { returnToTyping -> if (returnToTyping) finishAndRemoveTask() else finish() }
            val shownEntry by navigator.controller.currentBackStackEntryAsState()
            val shown = shownEntry?.appDestination()
            // A keyboard link's destination (a DeepLinkAction name), waiting until the navigation stack is showing.
            var pendingNav by rememberSaveable { mutableStateOf<String?>(null) }
            val coreVersion = remember { runCatching { CoreSmoke.coreVersion() }.getOrNull() } // A1.1: proves the UniFFI binding
            val passwordVaultRepository = remember { PasswordVaultRepositoryProvider.get(applicationContext) }
            val link = pendingLink
            LaunchedEffect(link, completed) {
                if (link == null || completed == null) return@LaunchedEffect // wait until the stored flag is read
                pendingLink = null
                when (val action = DeepLinks.route(link, graph.repository.currentStatus(), completed == true)) {
                    DeepLinkAction.NONE -> Unit
                    DeepLinkAction.OPEN_STORE -> openStorePage(this@MainActivity)
                    else -> {
                        // ADR 0035: the keyboard's "Sign in to use AI" starts a fresh sign-in.
                        if (action == DeepLinkAction.SHOW_SIGN_IN) signIn.reset()
                        // A keyboard destination ends a setup re-run, except the plans (they show once setup is done).
                        if (action != DeepLinkAction.SHOW_PLANS && action != DeepLinkAction.SHOW_CREDITS) rerun = false
                        // The link's stack replaces whatever was open (AppLinkStacks): nothing of an earlier one stays on top.
                        pendingNav = action.name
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
                    navigator.closeSignIn()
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
            // Every screen follows the keyboard theme's lightness, so the system bars do too: the paywall (U4.3), sign-in
            // (U4.4) and setup (U3.2) are light or dark screens like the rest of the app, no longer branded dark surfaces.
            LaunchedEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            val openSignIn: (AppNavigator) -> Unit = { nav -> signIn.reset(); nav.open(AppDestination.SignIn()) }

            // The keyboard settings (draw their own top app bar and handle the insets).
            @Composable
            fun SettingsDestinationScreen(nav: AppNavigator, page: SettingsDestination?, fromKeyboard: Boolean) = SettingsScreen(
                settings, repository,
                navigator = remember(nav, page) { nav.settings(page) },
                keyboardReady = flow.ime.enabled && flow.ime.selected,
                account = accountStatus,
                accountLabel = accountLabel,
                onSignIn = { openSignIn(nav) },
                fromKeyboard = fromKeyboard,
                onBackToTyping = { finishAndRemoveTask() },
                onRunSetup = {
                    onboarding.restart()
                    rerun = true
                },
                onOpenPrivacy = { nav.open(AppDestination.Privacy) },
                onOpenPasswordManager = { nav.open(AppDestination.PasswordManager()) },
                syncContent = { DictionarySyncRow(accountStatus) },
                accountContent = {
                    AccountContent(
                        status = accountStatus,
                        label = accountLabel,
                        onSignIn = { openSignIn(nav) },
                        onSignOut = { signIn.reset(); signIn.signOut() },
                        // The plan card's upgrade and the links go to the existing screens (the paywall is a route of its own).
                        links = AccountLinks(
                            onGetPremium = { nav.open(AppDestination.Plans()) },
                            onPlans = { nav.open(AppDestination.Plans()) },
                            onCreditHistory = { nav.open(AppDestination.Plans(focusCredits = true)) },
                            onPasswordBackup = { nav.open(AppDestination.PasswordManager()) },
                            onPrivacy = { nav.open(AppDestination.Privacy) },
                        ),
                    )
                },
                coreVersion = coreVersion,
                translationCatalog = ::loadTranslationCatalog,
                loadAvailability = {
                    withContext(Dispatchers.IO) { runCatching { AiGraph.get(applicationContext).actions.availability }.getOrNull() }
                },
                dictionaryWordCount = { personalDictionaryWordCount(applicationContext) },
            )

            QalSmartKeyboardTheme(darkTheme = dark, dynamicColor = false) {
                val gate = AppGates.of(completed, updateRequired, updateDismissed, showFlow)
                if (gate == AppGate.APP) {
                    AppNavShell(
                        navigator = navigator,
                        pendingLink = pendingNav?.let { name -> DeepLinkAction.entries.firstOrNull { it.name == name } },
                        onLinkHandled = { pendingNav = null },
                        // The first frame comes before the effect above routes the link: covered, so Home does not flash by.
                        linkResolving = link != null,
                    ) { destination, nav, innerPadding ->
                        when (destination) {
                            // U3.3: the dashboard (keyboard status, try field, tiles, AI allowance, tip). It draws under the
                            // status bar's top padding; the bottom bar is applied around it.
                            AppDestination.Home -> HomeRoute(
                                settings = settings,
                                ime = flow.ime,
                                account = accountStatus,
                                systemDark = systemDark,
                                navigator = nav,
                                onSignIn = { openSignIn(nav) },
                                padding = innerPadding,
                            )
                            is AppDestination.Settings -> SettingsDestinationScreen(nav, page = null, fromKeyboard = destination.fromKeyboard)
                            is AppDestination.SettingsPageRoute -> SettingsDestinationScreen(nav, destination.destination, fromKeyboard = false)
                            AppDestination.Create -> CreateScreen(onOpen = nav::open)
                            // Draws its own top app bar, which takes the status-bar inset (no innerPadding). Back from the
                            // keyboard's Theme shortcut returns to typing (AppNavigator.leave).
                            is AppDestination.Themes, is AppDestination.ThemePicker -> ThemesHost(
                                appliedId = settings.theme,
                                store = repository.themeStore(),
                                customSpec = settings.customTheme,
                                customStore = repository.customThemeStore(),
                                systemDark = systemDark,
                                // The tab root has no back arrow (the bottom bar leaves it); the picker opened from the settings
                                // home and the keyboard's Theme shortcut keep one.
                                onBack = if (destination is AppDestination.Themes && !destination.fromKeyboard) null else ({ nav.leave(destination) }),
                                initialPreview = (destination as? AppDestination.ThemePicker)?.preview,
                                onPremium = { nav.open(AppDestination.Plans()) },
                            )
                            // The branded sign-in screen (images/auth-screen.png) draws its own backdrop and handles the
                            // system insets itself (no innerPadding). Back leaves it for the screen below (from the
                            // keyboard: the settings with "Back to typing").
                            is AppDestination.SignIn -> {
                                val close = { signIn.reset(); nav.leave(destination) }
                                BackHandler(onBack = close)
                                SignInRoute(
                                    signInState, actions, googleSource.isConfigured, graph.repository.guestSupported, hasGuest,
                                    onBack = close,
                                    guestFirst = destination.guestFirst,
                                )
                            }
                            // ADR 0047: the paywall and checkout draw their own bars. Leaving (Back, or Done after a purchase)
                            // returns to where the user came from: the keyboard's app, the themes, the privacy pages, ...
                            is AppDestination.Plans -> {
                                // "Buy credits" (T8.10): the plans screen scrolls to its AI credits section once.
                                var focusCredits by rememberSaveable { mutableStateOf(destination.focusCredits) }
                                val close = {
                                    focusCredits = false
                                    nav.leave(destination)
                                }
                                PlansRoute(
                                    vm = plans,
                                    onBack = close,
                                    onSignIn = { openSignIn(nav) },
                                    onDone = close,
                                    focusCredits = focusCredits,
                                    onCreditsFocused = { focusCredits = false },
                                )
                            }
                            AppDestination.Privacy -> {
                                // The privacy area's own pages (consents, history, export, deletion); Back goes to its dashboard.
                                var page by rememberSaveable { mutableStateOf(PrivacyRoute.DASHBOARD.name) }
                                PrivacyHost(
                                    route = PrivacyRoute.entries.firstOrNull { it.name == page } ?: PrivacyRoute.DASHBOARD,
                                    onRoute = { page = it.name },
                                    onClose = { nav.leave(destination) },
                                    account = accountStatus,
                                    viewModel = privacy,
                                    onSignIn = { openSignIn(nav) },
                                    onPlans = { nav.open(AppDestination.Plans()) },
                                    // The dashboard draws its own app bar and the pages behind it take the insets in the host (no innerPadding).
                                    modifier = Modifier,
                                    syncCard = { DictionarySyncSection(accountStatus) },
                                    crashReportsOn = settings.crashReports,
                                    onCrashReports = { on -> lifecycleScope.launch { repository.update { it.copy(crashReports = on) } } },
                                )
                            }
                            AppDestination.WordArt -> {
                                BackHandler { nav.leave(destination) }
                                // ADR 0038: the screen keeps clear of the keyboard (imePadding inside; the bars' insets are
                                // consumed here so they are not added twice) and dictates through the platform recogniser.
                                val dictation = rememberDictation(settings) { change -> lifecycleScope.launch { repository.update(change) } }
                                WordArtHost(
                                    onBack = { nav.leave(destination) },
                                    modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
                                    dictation = dictation,
                                )
                            }
                            // The studio's screens draw their own top bars (no innerPadding). Its tool and drafts live in the
                            // activity's view models, so a trip to the plans screen (a locked premium template) returns to the
                            // card being made.
                            is AppDestination.CreativeStudio -> {
                                val tool = destination.tool
                                if (tool != null) {
                                    // A Create entry for one tool: open it once (not again after a restore or once closed).
                                    val studio = activityViewModel { CreativeStudioViewModel() }
                                    rememberSaveable {
                                        studio.openTool = tool
                                        true
                                    }
                                }
                                CreativeStudioRoute(
                                    onBack = { nav.leave(destination) },
                                    onUnlock = { nav.open(AppDestination.Plans()) },
                                    account = when (accountStatus) {
                                        AccountStatus.Registered -> BackupAccount.REGISTERED
                                        AccountStatus.Guest -> BackupAccount.GUEST
                                        is AccountStatus.SignedOut -> BackupAccount.SIGNED_OUT
                                    },
                                    onSignIn = { openSignIn(nav) },
                                )
                            }
                            // Zekey Password Manager: a full-screen surface; its vault stays separate from keyboard input.
                            // Opened from the keyboard's Passwords tile, leaving it returns to the app the user was typing in.
                            is AppDestination.PasswordManager -> {
                                val close = { nav.leave(destination) }
                                BackHandler(onBack = close)
                                PasswordManagerHost(
                                    passwordVaultRepository,
                                    account = accountStatus,
                                    onSignIn = { openSignIn(nav) },
                                    onBack = close,
                                    onUpgrade = { nav.open(AppDestination.Plans()) },
                                )
                            }
                            // Write Email with AI (ADR 0031); opened from the keyboard, Back returns to the app the user was
                            // writing in.
                            is AppDestination.EmailWriter -> {
                                val close = { nav.leave(destination) }
                                BackHandler(onBack = close)
                                val dictation = rememberDictation(settings) { change -> lifecycleScope.launch { repository.update(change) } }
                                EmailWriterRoute(
                                    model = email,
                                    senderName = settings.emailSenderName,
                                    onLink = { l ->
                                        when (l) {
                                            AiLink.UPGRADE -> nav.open(AppDestination.Plans())
                                            AiLink.BUY_CREDITS -> nav.open(AppDestination.Plans(focusCredits = true))
                                            AiLink.SIGN_IN -> openSignIn(nav)
                                            AiLink.UPDATE_APP -> openStorePage(this@MainActivity)
                                            else -> nav.open(AppDestination.Privacy)
                                        }
                                    },
                                    onBack = close,
                                    modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
                                    dictation = dictation,
                                )
                            }
                        }
                    }
                } else {
                    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                        when (gate) {
                            AppGate.UPDATE_REQUIRED -> UpdateRequiredScreen(
                                onOpenStore = { openStorePage(this@MainActivity) },
                                onDismiss = { updateDismissed = true },
                                modifier = Modifier.padding(innerPadding),
                            )
                            AppGate.ONBOARDING -> OnboardingScreen(
                                state = flow,
                                onNext = onboarding::next,
                                onBack = onboarding::back,
                                onSkip = onboarding::skip,
                                onEdit = onboarding::edit,
                                onReturnToKeyboardSetup = onboarding::returnToKeyboardSetup,
                            )
                            AppGate.LOADING, AppGate.APP -> Unit
                        }
                    }
                }
            }
        }
    }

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
