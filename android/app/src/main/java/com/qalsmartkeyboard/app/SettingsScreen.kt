package com.qalsmartkeyboard.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.settings.AboutPage
import com.qalsmartkeyboard.app.settings.AccountPage
import com.qalsmartkeyboard.app.settings.AdvancedPage
import com.qalsmartkeyboard.app.settings.AllLanguagesPage
import com.qalsmartkeyboard.app.settings.AppLanguagePage
import com.qalsmartkeyboard.app.settings.PersonalDictionaryPage
import com.qalsmartkeyboard.app.settings.LanguagePage
import com.qalsmartkeyboard.app.settings.LanguagesPage
import com.qalsmartkeyboard.app.settings.KeysLayoutPage
import com.qalsmartkeyboard.app.settings.LanguageTyping
import com.qalsmartkeyboard.app.settings.LocalSettingsDetailPane
import com.qalsmartkeyboard.app.settings.SettingsDetailPane
import com.qalsmartkeyboard.app.settings.SettingsDetailPlaceholder
import com.qalsmartkeyboard.app.settings.SettingsDestination
import com.qalsmartkeyboard.app.settings.SettingsHomeActions
import com.qalsmartkeyboard.app.settings.SettingsHubFilter
import com.qalsmartkeyboard.app.settings.SettingsListPane
import com.qalsmartkeyboard.app.settings.SettingsTwoPane
import com.qalsmartkeyboard.app.settings.searchableSettings
import com.qalsmartkeyboard.app.ui.rememberAppWindowSize
import com.qalsmartkeyboard.app.settings.SettingsHomePage
import com.qalsmartkeyboard.app.settings.SettingsHomeState
import com.qalsmartkeyboard.app.settings.SettingsNavigation
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.app.settings.SettingsSearchPage
import com.qalsmartkeyboard.app.settings.SettingsSearchTarget
import com.qalsmartkeyboard.app.settings.SettingsUpdate
import com.qalsmartkeyboard.app.settings.TranslationPage
import com.qalsmartkeyboard.app.settings.TypingPage
import com.qalsmartkeyboard.app.settings.VoiceInsertLanguagePage
import com.qalsmartkeyboard.app.settings.VoiceTypingPage
import com.qalsmartkeyboard.app.settings.appLanguageLabel
import com.qalsmartkeyboard.app.settings.rememberSettingsNavigator
import com.qalsmartkeyboard.app.home.HomeAi
import com.qalsmartkeyboard.app.home.HomePlan
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.SettingsRepository
import com.qalsmartkeyboard.ime.AppLanguage
import com.qalsmartkeyboard.ime.ai.AiLanguages
import com.qalsmartkeyboard.ime.ai.TranslationCatalog
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.R as ImeR
import kotlinx.coroutines.launch

/** A typing language's name in the UI language (ADR 0032; the keyboard's resources). */
@Composable
internal fun languageName(code: String): String = when (code) {
    "am" -> stringResource(ImeR.string.language_name_am)
    "ti" -> stringResource(ImeR.string.language_name_ti)
    "om" -> stringResource(ImeR.string.language_name_om)
    "en" -> stringResource(ImeR.string.language_name_en)
    "ar" -> stringResource(ImeR.string.language_name_ar)
    else -> AiLanguages.name(code) // a translation language (ADR 0040): the platform's name, else the catalogue's
}

/** The personal dictionary's words over all its languages, read off the main thread; null when the native core is unavailable. */
suspend fun personalDictionaryWordCount(context: android.content.Context): Int? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val dictionary = com.qalsmartkeyboard.ime.userdict.UserDictionary.get(context)
        dictionary.load()
        com.qalsmartkeyboard.ime.userdict.UserDictionary.LANGUAGES.sumOf { dictionary.words(it).size }
    }.getOrNull()
}

/**
 * The keyboard settings (A1.5, redesigned in ADR 0036): the home page and its sub-pages. In the app [navigator] is the
 * activity's back stack (each page a route, U3.1); the stand-alone default keeps its own stack. The system Back pops it. Screens outside settings (themes, Word Art, the e-mail writer, privacy,
 * sign-in, setup) belong to the activity and are reached through the `on…` callbacks.
 */
@Composable
fun SettingsScreen(
    settings: KeyboardSettings,
    repository: SettingsRepository,
    modifier: Modifier = Modifier,
    navigator: SettingsNavigation = rememberSettingsNavigator(),
    /** Qal is turned on and selected; when false the hub's setup row says so. */
    keyboardReady: Boolean = true,
    account: AccountStatus = AccountStatus.SignedOut(null),
    /** Who is signed in (masked phone or e-mail, ADR 0035), for "Signed in as ..."; null when unknown. */
    accountLabel: String? = null,
    /** Opens the sign-in screen (owned by the host); the keyboard-opened home's account row uses it when nobody is signed in. */
    onSignIn: () -> Unit = {},
    /** Opened from the keyboard's gear: the home page's arrow and Back call [onBackToTyping]. */
    fromKeyboard: Boolean = false,
    onBackToTyping: () -> Unit = {},
    onRunSetup: () -> Unit = {},
    /** Opens the privacy area (A2.6), owned by the host. */
    onOpenPrivacy: () -> Unit = {},
    /** Opens Zekey Password Manager, owned by the host. */
    onOpenPasswordManager: () -> Unit = {},
    /** The account section (A2.2), supplied by the host that owns the sign-in state. */
    accountContent: @Composable () -> Unit = {},
    /** The dictionary-sync switch (A2.4), supplied by the host that owns the account state. */
    syncContent: @Composable () -> Unit = {},
    /** The personal dictionary's words (A1.8, U3.6); null is the keyboard's own dictionary, a fake lets JVM tests render the page without the native core. */
    personalWords: PersonalWordsSource? = null,
    /** The cached plan state (the account row's "email · plan"); null until known or unknown (JVM tests). */
    loadAvailability: suspend () -> AiAvailability? = { null },
    /** The personal dictionary's total word count for its hub row, read off the main thread; null = unknown. */
    dictionaryWordCount: suspend () -> Int? = { null },
    appVersion: String = BuildConfig.VERSION_NAME,
    /** The native core's version (About); null hides the row (JVM tests have no native core). */
    coreVersion: String? = null,
    /**
     * The translation language catalogue for "Translate into" (ADR 0040): the host fetches or reads the device's copy
     * off the main thread. The default (tests, no AI client) is the five keyboard languages.
     */
    translationCatalog: suspend () -> TranslationCatalog = { TranslationCatalog.BUNDLED },
    /** U5.6: the home page and the open page side by side (expanded tablet widths); follows the window by default. */
    twoPane: Boolean = rememberAppWindowSize().isTwoPane,
) {
    val scope = rememberCoroutineScope()
    val update: SettingsUpdate = { transform -> scope.launch { repository.update(transform) } }
    BackHandler(enabled = !navigator.isHome) { navigator.back() }
    BackHandler(enabled = navigator.isHome && fromKeyboard, onBack = onBackToTyping)

    val shown = navigator.current

    /** One page (null: the home page) over [nav]; [pane] is set for the home page when it is the list of the two-pane Settings. */
    @Composable
    fun PageContent(destination: SettingsDestination?, nav: SettingsNavigation, pageModifier: Modifier, pane: SettingsListPane? = null) {
        val back: () -> Unit = { nav.back() }
        when (destination?.page) {
            null -> {
                val availability by produceState<AiAvailability?>(null, loadAvailability) { value = loadAvailability() }
                // Read again each time the hub comes back into view (the dictionary page may have changed the count).
                val dictionaryWords by produceState<Int?>(null, dictionaryWordCount, destination) { value = dictionaryWordCount() }
                val signedOutText = stringResource(R.string.acct_sign_in)
                val guestText = stringResource(R.string.settings_account_guest)
                val signedInText = stringResource(R.string.settings_account_signed_in)
                val planText = when (HomeAi.plan(availability, account !is AccountStatus.SignedOut)) {
                    HomePlan.FREE -> stringResource(R.string.home_plan_free)
                    HomePlan.PREMIUM -> availability?.planLabel ?: stringResource(R.string.home_plan_premium)
                    HomePlan.UNKNOWN -> null
                }
                SettingsHomePage(
                    pane = pane,
                    settings = settings,
                    state = SettingsHomeState(
                        keyboardReady = keyboardReady,
                        accountSummary = when (account) {
                            AccountStatus.Registered -> listOfNotNull(accountLabel, planText).joinToString(" · ").ifEmpty { signedInText }
                            AccountStatus.Guest -> guestText
                            is AccountStatus.SignedOut -> signedOutText
                        },
                        appLanguageSummary = appLanguageLabel(AppLanguage.get(LocalContext.current)),
                        fromKeyboard = fromKeyboard,
                        signedIn = account == AccountStatus.Registered,
                        dictionaryWords = dictionaryWords,
                    ),
                    actions = SettingsHomeActions(
                        open = { nav.open(it) },
                        setClipboardHistory = { on -> update { it.copy(clipboardHistoryEnabled = on) } },
                        runSetup = onRunSetup,
                        openPasswordManager = onOpenPasswordManager,
                        openPrivacy = onOpenPrivacy,
                        backToTyping = onBackToTyping,
                        signIn = onSignIn,
                    ),
                    modifier = pageModifier,
                )
            }
            SettingsPage.SEARCH -> SettingsSearchPage(
                settings = settings,
                onBack = back,
                onUpdate = update,
                onOpen = { target ->
                    when (target) {
                        // A result opens in place of the search, so Back from its page lands on the hub.
                        is SettingsSearchTarget.Page -> nav.replace(target.page, target.arg)
                        SettingsSearchTarget.Hub -> nav.back()
                        SettingsSearchTarget.Privacy -> onOpenPrivacy()
                        SettingsSearchTarget.PasswordManager -> onOpenPasswordManager()
                        SettingsSearchTarget.Setup -> onRunSetup()
                    }
                },
                modifier = pageModifier,
            )
            SettingsPage.LANGUAGES -> LanguagesPage(
                settings = settings,
                onBack = back,
                onOpenLanguage = { nav.open(SettingsPage.LANGUAGE, it) },
                onMove = { code, to -> scope.launch { repository.moveLanguage(code, to) } },
                onManage = { nav.open(SettingsPage.ALL_LANGUAGES) },
                modifier = pageModifier,
                onMobileData = { on -> update { it.copy(packUpdatesOnMobileData = on) } },
            )
            SettingsPage.LANGUAGE -> {
                val language = destination.arg?.let(settings::language)
                if (language == null) {
                    LaunchedEffect(destination) { nav.back() }
                } else {
                    val code = language.languageCode
                    LanguagePage(
                        settings = settings,
                        language = language,
                        onBack = back,
                        // ADR 0044: a pick is what the keyboard opens in (the mode, and for the Fidel grid its way of typing).
                        onModeCard = { card -> update { LanguageTyping.apply(it, code, card) } },
                        onShowSuggestions = { on -> scope.launch { repository.updateLanguage(code) { it.copy(showTransliterationCandidates = on) } } },
                        onNumerals = { style -> update { it.copy(numeralStyle = style, numeralStyleChosen = true) } },
                        onLatinLayout = { l -> update { it.copy(latinLayouts = it.latinLayouts + (code to l.name)) } },
                        onRemove = {
                            // Removing turns the language off (it stays in "Add a language"); the last one cannot be removed.
                            if (settings.enabledLanguages.size > 1) {
                                scope.launch { repository.setLanguageEnabled(code, false) }
                                nav.back()
                            }
                        },
                        modifier = pageModifier,
                    )
                }
            }
            SettingsPage.ALL_LANGUAGES -> AllLanguagesPage(
                settings = settings,
                onBack = back,
                onEnable = { code, on -> scope.launch { repository.setLanguageEnabled(code, on) } },
                modifier = pageModifier,
            )
            SettingsPage.TYPING -> TypingPage(settings, back, update, onOpenDictionary = { nav.open(SettingsPage.DICTIONARY) }, modifier = pageModifier)
            SettingsPage.KEYS_LAYOUT -> KeysLayoutPage(settings, back, update, pageModifier)
            SettingsPage.VOICE -> VoiceTypingPage(settings, back, update, pageModifier, onOpenInsertLanguage = { nav.open(SettingsPage.VOICE_INSERT_LANGUAGE) })
            SettingsPage.VOICE_INSERT_LANGUAGE -> {
                val catalog by produceState(TranslationCatalog.BUNDLED, translationCatalog) { value = translationCatalog() }
                VoiceInsertLanguagePage(settings, back, update, pageModifier, catalog)
            }
            SettingsPage.TRANSLATION -> {
                val catalog by produceState(TranslationCatalog.BUNDLED, translationCatalog) { value = translationCatalog() }
                TranslationPage(settings, back, update, pageModifier, catalog)
            }
            SettingsPage.DICTIONARY -> PersonalDictionaryPage(
                source = personalWords ?: rememberUserDictionaryWords(),
                enabledLanguages = settings.enabledLanguages,
                onBack = back,
                syncContent = syncContent,
                modifier = pageModifier,
            )
            SettingsPage.ACCOUNT -> AccountPage(back, accountContent, pageModifier)
            SettingsPage.APP_LANGUAGE -> AppLanguagePage(back, pageModifier)
            SettingsPage.ADVANCED -> AdvancedPage(settings, back, update, pageModifier)
            SettingsPage.ABOUT -> AboutPage(appVersion, coreVersion, back, pageModifier)
        }
    }

    if (!twoPane) {
        PageContent(shown, navigator, modifier)
    } else {
        // U5.6: the list (the home page, search filtering it in place) beside the open page. A row of the list opens its page
        // in the detail pane through [SettingsNavigation.select], so the choices do not pile up on the back stack.
        var query by rememberSaveable { mutableStateOf("") }
        val context = LocalContext.current
        val configuration = LocalConfiguration.current
        val index = remember(settings, configuration) { searchableSettings(context, settings) }
        val visibleRows = remember(index, query) { SettingsHubFilter.rows(index, query) }
        val listNavigation = remember(navigator) {
            object : SettingsNavigation {
                override val current: SettingsDestination? = null
                override val isHome = true
                override fun open(page: SettingsPage, arg: String?) = navigator.select(page, arg)
                override fun back() = false
            }
        }
        val pane = SettingsListPane(
            selected = shown?.page,
            query = query,
            onQueryChange = { query = it },
            visibleRows = visibleRows,
        )
        SettingsTwoPane(
            modifier = modifier,
            list = { PageContent(null, listNavigation, Modifier, pane) },
            detail = {
                if (shown == null) {
                    SettingsDetailPlaceholder()
                } else {
                    CompositionLocalProvider(LocalSettingsDetailPane provides SettingsDetailPane(showBack = !navigator.isFirstPage)) {
                        PageContent(shown, navigator, Modifier)
                    }
                }
            },
        )
    }
}
