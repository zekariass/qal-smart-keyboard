package com.qalsmartkeyboard.app.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.languageName
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.R as ImeR

const val SETTINGS_SEARCH_TAG = "settings_search"

/** What the hub shows that does not come from [KeyboardSettings]. */
data class SettingsHomeState(
    /** Qal is turned on and selected as the keyboard; when not, the setup row says so. */
    val keyboardReady: Boolean = true,
    /** The Account row's summary: "email · plan", "Guest" or "Sign in". */
    val accountSummary: String? = null,
    /** The App language row's summary. */
    val appLanguageSummary: String? = null,
    /** Opened from the keyboard's gear: the bar's arrow (and Back) returns to typing (ADR 0035). */
    val fromKeyboard: Boolean = false,
    /** Signed in with an account (not a guest): the keyboard-opened account row leads to the account page, else to sign-in. */
    val signedIn: Boolean = false,
    /** The personal dictionary's word count, or null while it loads (the row then shows a neutral line). */
    val dictionaryWords: Int? = null,
)

/** The hub's actions; [open] goes to a settings page, the rest leave settings for a screen the activity owns. */
data class SettingsHomeActions(
    val open: (SettingsPage) -> Unit = {},
    val setClipboardHistory: (Boolean) -> Unit = {},
    val runSetup: () -> Unit = {},
    val openPasswordManager: () -> Unit = {},
    val openPrivacy: () -> Unit = {},
    val backToTyping: () -> Unit = {},
    /** Opens the sign-in screen (the keyboard-opened account row while nobody is signed in). */
    val signIn: () -> Unit = {},
)

/**
 * The Settings tab root (U3.4, Figma "H2 · Settings"): a large bar, the search field, and grouped rows with an icon and
 * one line saying what is set now. Where each earlier entry went: the theme strip lives in the Themes tab; Write Email
 * with AI, Word Art and the Creative studio in the Create tab; Passwords stays here and is a tile on Home. "Typing &
 * autocorrect" and "Keys & layout" are their own pages (U3.5; they replaced Preferences).
 */
@Composable
fun SettingsHomePage(
    settings: KeyboardSettings,
    state: SettingsHomeState,
    actions: SettingsHomeActions,
    modifier: Modifier = Modifier,
) {
    SettingsPageFrame(
        title = stringResource(R.string.nav_settings),
        onBack = if (state.fromKeyboard) actions.backToTyping else null,
        backDescription = stringResource(R.string.settings_back_to_typing),
        modifier = modifier,
        large = true,
    ) {
        SearchField { actions.open(SettingsPage.SEARCH) }

        GroupedCard(header = stringResource(R.string.settings_group_keyboard)) {
            HubRow(
                stringResource(R.string.settings_languages_layouts_title),
                settings.enabledLanguages.joinToString(", ") { nativeLanguageName(it) },
                ImeR.drawable.zk_ic_globe,
                { actions.open(SettingsPage.LANGUAGES) },
                SettingsKeys.HUB_LANGUAGES,
            )
            HubRow(
                stringResource(R.string.settings_typing_title),
                stringResource(R.string.settings_typing_summary),
                ImeR.drawable.zk_ic_spell_check,
                { actions.open(SettingsPage.TYPING) },
                SettingsKeys.HUB_TYPING,
            )
            HubRow(
                stringResource(R.string.settings_keys_title),
                stringResource(R.string.settings_keys_summary),
                ImeR.drawable.zk_ic_layout,
                { actions.open(SettingsPage.KEYS_LAYOUT) },
                SettingsKeys.HUB_KEYS,
            )
            HubRow(stringResource(R.string.settings_voice_typing), voiceSummary(settings), ImeR.drawable.zk_ic_mic, { actions.open(SettingsPage.VOICE) }, SettingsKeys.HUB_VOICE)
            HubRow(
                stringResource(R.string.pd_title),
                state.dictionaryWords?.let { pluralStringResource(R.plurals.pd_word_count, it, it) }
                    ?: stringResource(R.string.settings_dictionary_summary),
                ImeR.drawable.zk_ic_book,
                { actions.open(SettingsPage.DICTIONARY) },
                SettingsKeys.HUB_DICTIONARY,
                last = true,
            )
        }

        GroupedCard(header = stringResource(R.string.settings_group_tools)) {
            HubRow(
                stringResource(R.string.settings_translate_title),
                translationSummary(settings),
                ImeR.drawable.zk_ic_translate,
                { actions.open(SettingsPage.TRANSLATION) },
                SettingsKeys.HUB_TRANSLATE,
            )
            // Clipboard history has no other page since U3.5: the row toggles the setting in place.
            ListRow(
                modifier = Modifier.settingsRow(SettingsKeys.HUB_CLIPBOARD),
                title = stringResource(R.string.settings_clipboard_history),
                subtitle = stringResource(R.string.settings_clipboard_history_summary),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_clipboard),
                trailing = ListRowTrailing.Toggle(settings.clipboardHistoryEnabled, actions.setClipboardHistory),
            )
        }

        GroupedCard(header = stringResource(R.string.settings_group_account)) {
            HubRow(
                stringResource(R.string.acct_title),
                state.accountSummary,
                ImeR.drawable.zk_ic_user,
                if (state.fromKeyboard && !state.signedIn) actions.signIn else ({ actions.open(SettingsPage.ACCOUNT) }),
                SettingsKeys.HUB_ACCOUNT,
            )
            HubRow(
                stringResource(R.string.settings_privacy_data_title),
                stringResource(R.string.settings_privacy_data_summary),
                ImeR.drawable.zk_ic_shield,
                actions.openPrivacy,
                SettingsKeys.HUB_PRIVACY,
            )
            HubRow(stringResource(R.string.pm_title), null, ImeR.drawable.zk_ic_key, actions.openPasswordManager, SettingsKeys.HUB_PASSWORDS, last = true)
        }

        GroupedCard(header = stringResource(R.string.settings_group_app)) {
            HubRow(
                stringResource(R.string.settings_app_language_title),
                state.appLanguageSummary,
                ImeR.drawable.zk_ic_phone,
                { actions.open(SettingsPage.APP_LANGUAGE) },
                SettingsKeys.HUB_APP_LANGUAGE,
            )
            HubRow(
                stringResource(R.string.settings_setup_title),
                stringResource(R.string.settings_setup_prompt).takeIf { !state.keyboardReady },
                ImeR.drawable.zk_ic_keyboard,
                actions.runSetup,
                SettingsKeys.HUB_SETUP,
            )
            HubRow(stringResource(R.string.settings_advanced), null, R.drawable.ic_settings_build, { actions.open(SettingsPage.ADVANCED) }, SettingsKeys.HUB_ADVANCED)
            HubRow(stringResource(R.string.settings_about), null, ImeR.drawable.zk_ic_info, { actions.open(SettingsPage.ABOUT) }, SettingsKeys.HUB_ABOUT, last = true)
        }
    }
}

/** A hub row: icon tile, title, one summary line, chevron. [id] is its search index entry; [last] drops the divider. */
@Composable
private fun HubRow(
    title: String,
    summary: String?,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    id: String,
    last: Boolean = false,
) {
    ListRow(
        modifier = Modifier.settingsRow(id),
        title = title,
        subtitle = summary,
        leadingIcon = painterResource(icon),
        trailing = ListRowTrailing.Chevron,
        onClick = onClick,
        showDivider = !last,
    )
}

/** "On · insert as spoken", "On · insert in Tigrinya" or "Off": the real voice-typing state. */
@Composable
private fun voiceSummary(settings: KeyboardSettings): String {
    val target = settings.voiceInsertLanguage
    return when {
        !settings.voiceTypingEnabled -> stringResource(R.string.pv_off)
        target == null -> stringResource(R.string.settings_voice_summary_spoken)
        else -> stringResource(R.string.settings_voice_summary_language, languageName(target))
    }
}

/** The search field of the hub: a field-shaped button that opens the search page. */
@Composable
private fun SearchField(onClick: () -> Unit) {
    val colors = ZekeyTheme.colors
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceMuted,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth().testTag(SETTINGS_SEARCH_TAG), // the way into the search itself: no entry
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = ZekeySpacing.s16),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            Icon(painterResource(ImeR.drawable.zk_ic_search), contentDescription = null, tint = colors.iconMuted, modifier = Modifier.size(20.dp))
            Text(
                stringResource(R.string.settings_search_title),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textTertiary,
            )
        }
    }
}
