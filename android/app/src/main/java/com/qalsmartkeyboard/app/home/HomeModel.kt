package com.qalsmartkeyboard.app.home

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.navigation.AppTab
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiPeriod
import com.qalsmartkeyboard.ime.ai.AiQuotaHint
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import com.qalsmartkeyboard.ime.voice.VoiceIntents
import com.qalsmartkeyboard.ime.voice.VoiceLanguages

/*
 * The Home dashboard's decisions (U3.3), free of composables: what the status card says, what its Fix button does, what
 * the four tiles show and open, and what the AI card shows. The screen and the route only draw and gather. Nothing here
 * reads or keeps typed text or vault content; the tiles carry counts only.
 */

/** The one problem the status card reports, in the order [HomeStatusModel] checks them. */
enum class HomeIssue { NOT_ENABLED, NOT_SELECTED, LANGUAGE_PACK_MISSING, MIC_PERMISSION }

/** What the system and the settings say right now; the inputs of [HomeStatusModel]. */
data class HomeFacts(
    val imeEnabled: Boolean,
    val imeSelected: Boolean,
    /** The typing languages that are switched on, by code. */
    val enabledLanguages: List<String>,
    /** Names of the language-pack files present (bundled and installed), or null while not read: then no pack issue shows. */
    val packFiles: Set<String>? = null,
    /** The keyboard's microphone is on in the voice settings (the keyboard shows it only then). */
    val voiceTypingOn: Boolean = false,
    val micGranted: Boolean = true,
    /** The keyboard's microphone has asked for the permission at least once (the permission screen was opened). */
    val micAsked: Boolean = false,
)

sealed interface HomeStatus {
    /** Zekey is on and selected and nothing is missing: the languages in use (codes). */
    data class Ready(val languages: List<String>) : HomeStatus

    /** One problem; [languages] are the codes of the languages whose pack is missing for [HomeIssue.LANGUAGE_PACK_MISSING]. */
    data class Needs(val issue: HomeIssue, val languages: List<String> = emptyList()) : HomeStatus
}

object HomeStatusModel {
    /** One issue at a time, in this priority: not enabled, not selected, a language pack missing, microphone not allowed. */
    fun of(facts: HomeFacts): HomeStatus {
        if (!facts.imeEnabled) return HomeStatus.Needs(HomeIssue.NOT_ENABLED)
        if (!facts.imeSelected) return HomeStatus.Needs(HomeIssue.NOT_SELECTED)
        val missing = LanguagePacks.missing(facts.enabledLanguages, facts.packFiles)
        if (missing.isNotEmpty()) return HomeStatus.Needs(HomeIssue.LANGUAGE_PACK_MISSING, missing)
        // The keyboard shows its microphone when voice typing is on and asks on the first tap; a denial counts as a problem
        // only after that ask, so people who never tried voice typing see no warning.
        val voiceUsable = facts.voiceTypingOn && facts.enabledLanguages.any { it in VoiceLanguages.KEYBOARD_LANGUAGES }
        if (voiceUsable && facts.micAsked && !facts.micGranted) return HomeStatus.Needs(HomeIssue.MIC_PERMISSION)
        return HomeStatus.Ready(facts.enabledLanguages)
    }
}

/** The pack files a language needs to type with suggestions; Arabic has none (it suggests the person's own words). */
object LanguagePacks {
    private val DICTIONARY_LANGUAGES = listOf("am", "ti", "om", "en")

    fun dictionaryFile(language: String): String? = language.takeIf { it in DICTIONARY_LANGUAGES }?.let { "$it-dictionary.pack" }

    /** The enabled languages whose dictionary pack is in neither the bundled nor the installed set; unknown set (null): none. */
    fun missing(enabled: List<String>, files: Set<String>?): List<String> {
        if (files == null) return emptyList()
        return enabled.filter { lang -> dictionaryFile(lang)?.let { it !in files } == true }
    }
}

/** What the status card's Fix button does for an issue. */
sealed interface HomeFixAction {
    /** Start an activity (Android's keyboard settings; the microphone-permission screen). */
    data class StartActivity(val intent: Intent, val fallback: Intent? = null) : HomeFixAction

    /** Show Android's keyboard picker (`InputMethodManager.showInputMethodPicker()`). */
    data object ShowKeyboardPicker : HomeFixAction

    /** Open a page of the app. */
    data class Open(val destination: AppDestination) : HomeFixAction
}

object HomeFixes {
    fun of(issue: HomeIssue, packageName: String): HomeFixAction = when (issue) {
        HomeIssue.NOT_ENABLED -> HomeFixAction.StartActivity(
            intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS),
            fallback = Intent(Settings.ACTION_SETTINGS),
        )
        HomeIssue.NOT_SELECTED -> HomeFixAction.ShowKeyboardPicker
        HomeIssue.LANGUAGE_PACK_MISSING -> HomeFixAction.Open(AppDestination.SettingsPageRoute(SettingsPage.LANGUAGES))
        // The screen the keyboard's own microphone opens: it asks, or explains how to allow it in the app's settings.
        HomeIssue.MIC_PERMISSION -> HomeFixAction.StartActivity(VoiceIntents.permission(packageName))
    }
}

enum class HomeTileKind { LANGUAGES, THEMES, DICTIONARY, PASSWORDS }

/** Where a tile leads: a screen on top of Home, or another tab. */
sealed interface HomeTarget {
    data class Open(val destination: AppDestination) : HomeTarget
    data class Tab(val tab: AppTab) : HomeTarget
}

/**
 * One of the four tiles. [count] is the number the subtitle is made of (languages, words, logins) and null when it is not
 * known (the dictionary still loading; the vault locked or unavailable: then no number shows). [text] is the subtitle of
 * the themes tile (the active theme's name).
 */
data class HomeTile(val kind: HomeTileKind, val count: Int?, val text: String?, val target: HomeTarget)

object HomeTiles {
    fun of(activeLanguages: Int, themeName: String, dictionaryWords: Int?, vaultLogins: Int?): List<HomeTile> = listOf(
        HomeTile(
            HomeTileKind.LANGUAGES, activeLanguages, null,
            HomeTarget.Open(AppDestination.SettingsPageRoute(SettingsPage.LANGUAGES)),
        ),
        HomeTile(HomeTileKind.THEMES, null, themeName, HomeTarget.Tab(AppTab.THEMES)),
        HomeTile(
            HomeTileKind.DICTIONARY, dictionaryWords, null,
            HomeTarget.Open(AppDestination.SettingsPageRoute(SettingsPage.DICTIONARY)),
        ),
        HomeTile(HomeTileKind.PASSWORDS, vaultLogins, null, HomeTarget.Open(AppDestination.PasswordManager())),
    )
}

enum class HomePlan { FREE, PREMIUM, UNKNOWN }

/** The daily AI allowance: [remaining] of [limit] actions. */
data class AiAllowance(val remaining: Int, val limit: Int)

/** The AI writing card: [allowance] is null when no figure is known (a neutral card); [showGetPro] hides for Premium. */
data class HomeAiCard(val allowance: AiAllowance?, val showGetPro: Boolean)

/**
 * The AI card from the cached plan state the keyboard already keeps (`/me/entitlements` through [AiAvailability]); no
 * call of its own. The plan is a positive `planRank` (Premium), zero or less (Free, guests included), and unknown while
 * signed in before the first answer (then no upsell, as the keyboard's banner does). Signed out is Free.
 */
object HomeAi {
    fun plan(availability: AiAvailability?, signedIn: Boolean): HomePlan {
        val rank = availability?.planRank
        return when {
            rank != null -> if (rank > 0) HomePlan.PREMIUM else HomePlan.FREE
            !signedIn -> HomePlan.FREE
            else -> HomePlan.UNKNOWN
        }
    }

    /**
     * The daily figure with the largest limit among the features that report one (the main AI allowance; the others are
     * smaller shares). Weekly and monthly figures and hints without a limit make no "left today" line.
     */
    fun allowance(quota: Map<AiTaskKind, AiQuotaHint>?): AiAllowance? = quota.orEmpty().entries
        .sortedBy { it.key.ordinal }
        .map { it.value }
        .filter { it.period == AiPeriod.DAILY && it.remaining != null && (it.limit ?: 0) > 0 }
        .maxByOrNull { it.limit!! }
        ?.let { AiAllowance(it.remaining!!.coerceIn(0, it.limit!!), it.limit!!) }

    /** Null hides the card: nothing is known about the plan or the allowance. */
    fun card(availability: AiAvailability?, signedIn: Boolean): HomeAiCard? {
        val plan = plan(availability, signedIn)
        val allowance = allowance(availability?.quota)
        return when (plan) {
            HomePlan.FREE -> HomeAiCard(allowance, showGetPro = true)
            HomePlan.PREMIUM -> HomeAiCard(allowance, showGetPro = false)
            HomePlan.UNKNOWN -> allowance?.let { HomeAiCard(it, showGetPro = false) }
        }
    }
}

object HomeTips {
    /** The tip strings; each is shown after "Tip: ". A small set that rotates by the day. */
    val TIPS: List<Int> = listOf(
        R.string.home_tip_fidel,
        R.string.onb_tip_space,
        R.string.onb_tip_phonetic,
        R.string.onb_tip_globe_long,
    )

    @StringRes
    fun of(dayOfYear: Int): Int = TIPS[Math.floorMod(dayOfYear, TIPS.size)]
}

/** The avatar's letter: the first letter of the name, upper-cased; null when there is no name (the screen draws a person icon). */
fun avatarInitial(firstName: String?): String? =
    firstName?.trim()?.takeIf { it.isNotEmpty() }?.let { name -> String(Character.toChars(name.codePointAt(0))).uppercase() }

/** Everything the route reads from the app and the system, before it is turned into a [HomeUiState]. */
data class HomeInputs(
    val facts: HomeFacts,
    /** A registered account (not a guest) is signed in. */
    val registered: Boolean,
    /** A session of any kind (registered or guest) is signed in. */
    val hasSession: Boolean,
    val availability: AiAvailability?,
    val themeName: String,
    /** The personal dictionary's total word count, or null while it loads. */
    val dictionaryWords: Int?,
    /** The number of vault entries, or null while the vault is locked or unavailable (never anything else of the vault). */
    val vaultLogins: Int?,
    val dayOfYear: Int,
    val firstName: String? = null,
)

object HomeUiStates {
    fun of(inputs: HomeInputs, languageName: (String) -> String): HomeUiState {
        val status = HomeStatusModel.of(inputs.facts)
        val active = inputs.facts.enabledLanguages
        return HomeUiState(
            firstName = inputs.firstName,
            signedIn = inputs.registered,
            plan = HomeAi.plan(inputs.availability, inputs.hasSession),
            planLabel = inputs.availability?.planLabel,
            status = status,
            activeLanguageNames = active.map(languageName),
            missingPackNames = (status as? HomeStatus.Needs)?.languages.orEmpty().map(languageName),
            tiles = HomeTiles.of(active.size, inputs.themeName, inputs.dictionaryWords, inputs.vaultLogins),
            ai = HomeAi.card(inputs.availability, inputs.hasSession),
            tip = HomeTips.of(inputs.dayOfYear),
        )
    }
}
