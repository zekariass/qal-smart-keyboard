package com.qalsmartkeyboard.app.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.languageName
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.LanguageRules
import com.qalsmartkeyboard.ime.ai.TranslationCatalog
import com.qalsmartkeyboard.ime.ai.TranslationLanguageSearch

/** Applies a change to the stored settings (the host launches `SettingsRepository.update`). */
typealias SettingsUpdate = ((KeyboardSettings) -> KeyboardSettings) -> Unit

/**
 * "Voice typing" (ADR 0029): the microphone in the keyboard bar, and where the audio goes. ADR 0049 D6: the follow-up
 * switch and the "Insert dictation in" language; both only mean something while voice typing is on, so they are dimmed
 * (and do nothing) when it is off. [onOpenInsertLanguage] opens the picker page.
 */
@Composable
fun VoiceTypingPage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onUpdate: SettingsUpdate,
    modifier: Modifier = Modifier,
    onOpenInsertLanguage: () -> Unit = {},
) {
    SettingsScaffold(stringResource(R.string.settings_voice_typing), onBack, modifier) {
        val on = settings.voiceTypingEnabled
        SettingsSwitchRow(
            stringResource(R.string.settings_voice_typing_switch),
            on,
            { v -> onUpdate { it.copy(voiceTypingEnabled = v) } },
            modifier = Modifier.settingsRow(SettingsKeys.VOICE_ENABLE),
        )
        SettingsNote(stringResource(R.string.settings_voice_typing_body))
        Column(Modifier.alpha(if (on) 1f else DIMMED)) {
            SettingsSwitchRow(
                stringResource(R.string.settings_voice_follow_ups),
                settings.voiceFollowUps,
                { v -> onUpdate { it.copy(voiceFollowUps = v) } },
                modifier = Modifier.settingsRow(SettingsKeys.VOICE_FOLLOW_UPS),
                enabled = on,
            )
            SettingsRow(
                stringResource(R.string.settings_voice_insert_in),
                onClick = { if (on) onOpenInsertLanguage() },
                summary = voiceInsertSummary(settings),
                modifier = (if (on) Modifier else Modifier.semantics { disabled() }).settingsRow(SettingsKeys.VOICE_INSERT_IN),
            )
        }
    }
}

private const val DIMMED = 0.38f

/** The chosen "Insert dictation in" language, or "As spoken", for the Voice typing row. */
@Composable
internal fun voiceInsertSummary(settings: KeyboardSettings): String =
    settings.voiceInsertLanguage?.let { languageName(it) } ?: stringResource(R.string.settings_voice_insert_as_spoken)

/**
 * "Insert dictation in" (ADR 0049 D4): the language a dictation is translated into before it is typed. The same
 * searchable catalogue list as [TranslationPage]; "As spoken" (no translation) is the first row.
 */
@Composable
fun VoiceInsertLanguagePage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onUpdate: SettingsUpdate,
    modifier: Modifier = Modifier,
    catalog: TranslationCatalog = TranslationCatalog.BUNDLED,
) {
    SettingsScaffold(stringResource(R.string.settings_voice_insert_in), onBack, modifier) {
        SettingsNote(stringResource(R.string.settings_voice_insert_body))
        if (!catalog.fromServer) SettingsNote(stringResource(R.string.settings_translate_offline_note))
        TranslationLanguageChoice(
            catalog = catalog,
            chosen = settings.voiceInsertLanguage,
            autoTitle = stringResource(R.string.settings_voice_insert_as_spoken),
            autoHint = stringResource(R.string.settings_voice_insert_as_spoken_hint),
            onChoose = { code -> onUpdate { it.copy(voiceInsertLanguage = code) } },
        )
    }
}

/**
 * "Translate into" (ADR 0031): the keyboard's default translation destination. ADR 0040: every destination of the
 * translation catalogue ([catalog]: the server's list as cached on the device, else the five keyboard languages), the
 * chosen one and the keyboard languages first, then by name, with a search over the UI-language name, the English name,
 * the autonym and the code.
 */
@Composable
fun TranslationPage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onUpdate: SettingsUpdate,
    modifier: Modifier = Modifier,
    catalog: TranslationCatalog = TranslationCatalog.BUNDLED,
) {
    SettingsScaffold(stringResource(R.string.settings_translate_title), onBack, modifier) {
        SettingsNote(stringResource(R.string.settings_translate_body))
        if (!catalog.fromServer) SettingsNote(stringResource(R.string.settings_translate_offline_note))
        TranslationLanguageChoice(
            catalog = catalog,
            chosen = settings.aiPreferredTarget,
            autoTitle = stringResource(R.string.settings_translate_auto),
            autoHint = stringResource(R.string.settings_translate_auto_hint),
            onChoose = { code -> onUpdate { it.copy(aiPreferredTarget = code) } },
        )
    }
}

/**
 * The searchable single choice over the translation catalogue shared by the "Translate into" and the "Insert dictation
 * in" pages: a first row for "no choice" ([autoTitle], reported as null), then the languages.
 */
@Composable
private fun TranslationLanguageChoice(
    catalog: TranslationCatalog,
    chosen: String?,
    autoTitle: String,
    autoHint: String,
    onChoose: (String?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val searchLabel = stringResource(R.string.settings_translate_search)
    OutlinedTextField(
        value = query,
        onValueChange = { query = it.take(40) },
        singleLine = true,
        label = { Text(searchLabel) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
    val languages = TranslationLanguageSearch.order(catalog.destinations, listOfNotNull(chosen))
    val names = languages.associate { it.code to languageName(it.code) }
    val shown = languages.filter { TranslationLanguageSearch.matches(query, it, names.getValue(it.code)) }
    Column(Modifier.selectableGroup()) {
        if (query.isBlank()) {
            SettingsRadioRow(autoTitle, selected = chosen == null, onSelect = { onChoose(null) }, summary = autoHint)
        }
        shown.forEach { language ->
            val code = language.code
            val native = if (code in LanguageRules.KNOWN) nativeLanguageName(code) else language.nativeName
            val uiName = names.getValue(code)
            SettingsRadioRow(
                native,
                selected = chosen == code,
                onSelect = { onChoose(code) },
                summary = uiName.takeIf { !it.equals(native, ignoreCase = true) },
            )
        }
        if (shown.isEmpty()) SettingsNote(stringResource(R.string.settings_translate_none_found))
    }
}

/** The automatic or chosen destination, for the home row's summary. */
@Composable
internal fun translationSummary(settings: KeyboardSettings): String =
    settings.aiPreferredTarget?.let { languageName(it) } ?: stringResource(R.string.settings_translate_auto)

/** "Account": the account section (sign in, sign out), owned by the host that owns the sign-in state. */
@Composable
fun AccountPage(onBack: () -> Unit, content: @Composable () -> Unit, modifier: Modifier = Modifier) {
    // U4.4: the redesigned account page (profile card, plan card, links) in the shared page frame.
    SettingsPageFrame(stringResource(R.string.acct_title), onBack, modifier) { content() }
}

/** "Advanced": language-pack updates on mobile data, and "Reset to defaults" (after a confirmation). */
@Composable
fun AdvancedPage(settings: KeyboardSettings, onBack: () -> Unit, onUpdate: SettingsUpdate, modifier: Modifier = Modifier) {
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    SettingsScaffold(stringResource(R.string.settings_advanced), onBack, modifier) {
        SettingsSwitchRow(
            stringResource(R.string.settings_pack_mobile_data),
            settings.packUpdatesOnMobileData,
            { on -> onUpdate { it.copy(packUpdatesOnMobileData = on) } },
            modifier = Modifier.settingsRow(SettingsKeys.PACKS_MOBILE_DATA),
        )
        SettingsRow(stringResource(R.string.settings_reset), onClick = { confirmReset = true }, modifier = Modifier.settingsRow(SettingsKeys.ADVANCED_RESET))
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.settings_reset_title)) },
            text = { Text(stringResource(R.string.settings_reset_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    // A privacy decision is not a keyboard preference: "Reset to defaults" never turns crash reports back on.
                    onUpdate { KeyboardSettings.DEFAULT.copy(crashReports = it.crashReports) }
                }) { Text(stringResource(R.string.settings_reset_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.pd_cancel)) } },
        )
    }
}

/** "About": the app and core versions (the core version proves the native binding, A1.1) and the privacy notice. */
@Composable
fun AboutPage(appVersion: String, coreVersion: String?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    val privacyUrl = stringResource(R.string.privacy_notice_url)
    SettingsScaffold(stringResource(R.string.settings_about), onBack, modifier) {
        SettingsValueRow(stringResource(R.string.settings_about_version), appVersion, Modifier.settingsRow(SettingsKeys.ABOUT_VERSION))
        if (coreVersion != null) SettingsValueRow(stringResource(R.string.settings_about_core), coreVersion, Modifier.settingsRow(SettingsKeys.ABOUT_CORE))
        SettingsRow(
            stringResource(R.string.settings_about_privacy_notice),
            onClick = { uri.openUri(privacyUrl) },
            modifier = Modifier.settingsRow(SettingsKeys.ABOUT_PRIVACY_NOTICE),
        )
        val wordListsUrl = stringResource(R.string.settings_about_word_lists_url)
        SettingsRow(
            stringResource(R.string.settings_about_word_lists),
            onClick = { uri.openUri(wordListsUrl) },
            summary = stringResource(R.string.settings_about_word_lists_sources),
            modifier = Modifier.settingsRow(SettingsKeys.ABOUT_WORD_LISTS),
        )
    }
}
