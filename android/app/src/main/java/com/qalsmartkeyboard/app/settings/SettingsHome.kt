package com.qalsmartkeyboard.app.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.languageName
import com.qalsmartkeyboard.app.ui.components.EmptyState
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
    /** U5.6: set when the page is the list of the two-pane Settings: a real search field, the open page's row highlighted. */
    pane: SettingsListPane? = null,
) {
    val selectedRow = pane?.selected?.let(SettingsHubFilter::hubRowOf)
    val visible = pane?.visibleRows
    SettingsPageFrame(
        title = stringResource(R.string.nav_settings),
        onBack = if (state.fromKeyboard) actions.backToTyping else null,
        backDescription = stringResource(R.string.settings_back_to_typing),
        modifier = modifier,
        large = true,
    ) {
        if (pane == null) SearchField { actions.open(SettingsPage.SEARCH) } else ListSearchField(pane.query, pane.onQueryChange)

        val keyboard = listOf(
            HubEntry(SettingsKeys.HUB_LANGUAGES) { last ->
                HubRow(
                    stringResource(R.string.settings_languages_layouts_title),
                    settings.enabledLanguages.joinToString(", ") { nativeLanguageName(it) },
                    ImeR.drawable.zk_ic_globe,
                    { actions.open(SettingsPage.LANGUAGES) },
                    SettingsKeys.HUB_LANGUAGES,
                    last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_TYPING) { last ->
                HubRow(
                    stringResource(R.string.settings_typing_title),
                    stringResource(R.string.settings_typing_summary),
                    ImeR.drawable.zk_ic_spell_check,
                    { actions.open(SettingsPage.TYPING) },
                    SettingsKeys.HUB_TYPING,
                    last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_KEYS) { last ->
                HubRow(
                    stringResource(R.string.settings_keys_title),
                    stringResource(R.string.settings_keys_summary),
                    ImeR.drawable.zk_ic_layout,
                    { actions.open(SettingsPage.KEYS_LAYOUT) },
                    SettingsKeys.HUB_KEYS,
                    last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_VOICE) { last ->
                HubRow(
                    stringResource(R.string.settings_voice_typing), voiceSummary(settings), ImeR.drawable.zk_ic_mic,
                    { actions.open(SettingsPage.VOICE) }, SettingsKeys.HUB_VOICE, last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_DICTIONARY) { last ->
                HubRow(
                    stringResource(R.string.pd_title),
                    state.dictionaryWords?.let { pluralStringResource(R.plurals.pd_word_count, it, it) }
                        ?: stringResource(R.string.settings_dictionary_summary),
                    ImeR.drawable.zk_ic_book,
                    { actions.open(SettingsPage.DICTIONARY) },
                    SettingsKeys.HUB_DICTIONARY,
                    last, selectedRow,
                )
            },
        )
        val tools = listOf(
            HubEntry(SettingsKeys.HUB_TRANSLATE) { last ->
                HubRow(
                    stringResource(R.string.settings_translate_title),
                    translationSummary(settings),
                    ImeR.drawable.zk_ic_translate,
                    { actions.open(SettingsPage.TRANSLATION) },
                    SettingsKeys.HUB_TRANSLATE,
                    last, selectedRow,
                )
            },
            // Clipboard history has no other page since U3.5: the row toggles the setting in place.
            HubEntry(SettingsKeys.HUB_CLIPBOARD) { _ ->
                ListRow(
                    modifier = Modifier.settingsRow(SettingsKeys.HUB_CLIPBOARD),
                    title = stringResource(R.string.settings_clipboard_history),
                    subtitle = stringResource(R.string.settings_clipboard_history_summary),
                    leadingIcon = painterResource(ImeR.drawable.zk_ic_clipboard),
                    trailing = ListRowTrailing.Toggle(settings.clipboardHistoryEnabled, actions.setClipboardHistory),
                )
            },
        )
        val account = listOf(
            HubEntry(SettingsKeys.HUB_ACCOUNT) { last ->
                HubRow(
                    stringResource(R.string.acct_title),
                    state.accountSummary,
                    ImeR.drawable.zk_ic_user,
                    if (state.fromKeyboard && !state.signedIn) actions.signIn else ({ actions.open(SettingsPage.ACCOUNT) }),
                    SettingsKeys.HUB_ACCOUNT,
                    last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_PRIVACY) { last ->
                HubRow(
                    stringResource(R.string.settings_privacy_data_title),
                    stringResource(R.string.settings_privacy_data_summary),
                    ImeR.drawable.zk_ic_shield,
                    actions.openPrivacy,
                    SettingsKeys.HUB_PRIVACY,
                    last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_PASSWORDS) { last ->
                HubRow(stringResource(R.string.pm_title), null, ImeR.drawable.zk_ic_key, actions.openPasswordManager, SettingsKeys.HUB_PASSWORDS, last, selectedRow)
            },
        )
        val app = listOf(
            HubEntry(SettingsKeys.HUB_APP_LANGUAGE) { last ->
                HubRow(
                    stringResource(R.string.settings_app_language_title),
                    state.appLanguageSummary,
                    ImeR.drawable.zk_ic_phone,
                    { actions.open(SettingsPage.APP_LANGUAGE) },
                    SettingsKeys.HUB_APP_LANGUAGE,
                    last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_SETUP) { last ->
                HubRow(
                    stringResource(R.string.settings_setup_title),
                    stringResource(R.string.settings_setup_prompt).takeIf { !state.keyboardReady },
                    ImeR.drawable.zk_ic_keyboard,
                    actions.runSetup,
                    SettingsKeys.HUB_SETUP,
                    last, selectedRow,
                )
            },
            HubEntry(SettingsKeys.HUB_ADVANCED) { last ->
                HubRow(stringResource(R.string.settings_advanced), null, R.drawable.ic_settings_build, { actions.open(SettingsPage.ADVANCED) }, SettingsKeys.HUB_ADVANCED, last, selectedRow)
            },
            HubEntry(SettingsKeys.HUB_ABOUT) { last ->
                HubRow(stringResource(R.string.settings_about), null, ImeR.drawable.zk_ic_info, { actions.open(SettingsPage.ABOUT) }, SettingsKeys.HUB_ABOUT, last, selectedRow)
            },
        )

        val groups = listOf(
            R.string.settings_group_keyboard to keyboard,
            R.string.settings_group_tools to tools,
            R.string.settings_group_account to account,
            R.string.settings_group_app to app,
        )
        var shown = 0
        for ((header, entries) in groups) {
            val rows = entries.filter { visible == null || it.id in visible }
            if (rows.isEmpty()) continue
            shown += rows.size
            GroupedCard(header = stringResource(header)) {
                rows.forEachIndexed { i, row -> row.content(i == rows.lastIndex) }
            }
        }
        if (shown == 0) {
            EmptyState(
                icon = painterResource(ImeR.drawable.zk_ic_search),
                title = stringResource(R.string.settings_search_none_title),
                body = stringResource(R.string.settings_search_none_body),
                modifier = Modifier.testTag(SETTINGS_LIST_NONE_TAG),
            )
        }
    }
}

/** A row of the hub: its search-index id and how it draws, given whether it is the last visible row of its card. */
private class HubEntry(val id: String, val content: @Composable (last: Boolean) -> Unit)

const val SETTINGS_LIST_SEARCH_TAG = "settings_list_search"
const val SETTINGS_LIST_NONE_TAG = "settings_list_none"

/** A hub row: icon tile, title, one summary line, chevron. [id] is its search index entry; [last] drops the divider. */
@Composable
private fun HubRow(
    title: String,
    summary: String?,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    id: String,
    last: Boolean = false,
    /** The id of the row whose page is open in the two-pane Settings' detail pane (highlighted), if any. */
    selectedId: String? = null,
) {
    val selected = selectedId == id
    ListRow(
        modifier = Modifier
            .settingsRow(id)
            .then(
                if (selected) {
                    Modifier.background(ZekeyTheme.colors.accentSoft).semantics { this.selected = true }
                } else {
                    Modifier
                },
            ),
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

/**
 * The search field of the two-pane list (U5.6): a real field, so typing filters the rows below in place; a clear button
 * appears once something is typed. The full search page ([SettingsSearchPage]) stays what the phone opens.
 */
@Composable
private fun ListSearchField(query: String, onQueryChange: (String) -> Unit) {
    val colors = ZekeyTheme.colors
    val label = stringResource(R.string.settings_search_title)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceMuted,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = ZekeySpacing.s16),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            Icon(painterResource(ImeR.drawable.zk_ic_search), contentDescription = null, tint = colors.iconMuted, modifier = Modifier.size(20.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.textTertiary)
                BasicTextField(
                    value = query,
                    onValueChange = { onQueryChange(it.take(MAX_LIST_QUERY)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().testTag(SETTINGS_LIST_SEARCH_TAG).semantics { contentDescription = label },
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        painterResource(ImeR.drawable.zk_ic_x),
                        contentDescription = stringResource(R.string.settings_languages_search_clear),
                        tint = colors.iconMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

private const val MAX_LIST_QUERY = 60
