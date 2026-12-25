package com.qalsmartkeyboard.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.EmptyState
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.R as ImeR

const val SETTINGS_LIST_PANE_TAG = "settings_list_pane"
const val SETTINGS_DETAIL_PANE_TAG = "settings_detail_pane"
const val SETTINGS_DETAIL_PLACEHOLDER_TAG = "settings_detail_placeholder"

/** The width of the list pane (Figma `38:925`: about 380 dp). */
val SettingsListPaneWidth = 380.dp

/**
 * Tells a settings page it is drawn in the detail pane of the two-pane Settings (U5.6). [showBack] is false on the first
 * page opened from the list, which has no back arrow (the list beside it is the way back), and true on a page opened from
 * another page. Null outside the two-pane layout.
 */
@Immutable
data class SettingsDetailPane(val showBack: Boolean)

val LocalSettingsDetailPane = compositionLocalOf<SettingsDetailPane?> { null }

/**
 * What the list pane of the two-pane Settings adds to the home page: [selected] is the page open in the detail pane (its
 * row is highlighted), [query] and [onQueryChange] are the search field that filters the list in place, and [visibleRows]
 * are the ids ([SettingsKeys]) of the rows that match the query (null: every row).
 */
@Immutable
class SettingsListPane(
    val selected: SettingsPage?,
    val query: String,
    val onQueryChange: (String) -> Unit,
    val visibleRows: Set<String>?,
)

/** The list on the left and the detail pane on the right (U5.6), with a hairline between them. */
@Composable
fun SettingsTwoPane(
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.width(SettingsListPaneWidth).fillMaxHeight().testTag(SETTINGS_LIST_PANE_TAG)) { list() }
        Box(Modifier.width(1.dp).fillMaxHeight().background(ZekeyTheme.colors.borderSubtle))
        Box(Modifier.weight(1f).fillMaxHeight().testTag(SETTINGS_DETAIL_PANE_TAG)) { detail() }
    }
}

/** The detail pane while no page is open: the list says what to do. */
@Composable
fun SettingsDetailPlaceholder(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().statusBarsPadding().testTag(SETTINGS_DETAIL_PLACEHOLDER_TAG), contentAlignment = Alignment.Center) {
        EmptyState(
            icon = painterResource(ImeR.drawable.zk_ic_settings),
            title = stringResource(R.string.settings_pane_empty_title),
            body = stringResource(R.string.settings_pane_empty_body),
        )
    }
}

/**
 * Which rows of the two-pane list a search query keeps (U5.6). It uses the settings search's own index and matching
 * ([SettingsSearch], [SettingsIndex]): a row stays when its own entry matches or when any setting on its page (or, for
 * Languages, on its language pages) does, so "vibrate" keeps Keys & layout. A blank query keeps everything (null).
 */
internal object SettingsHubFilter {
    fun rows(index: List<SearchableSetting>, query: String): Set<String>? {
        if (query.isBlank()) return null
        return SettingsSearch.search(index.map { it.item }, query).mapNotNullTo(HashSet()) { (i, _) -> hubRowOf(index[i].entry) }
    }

    /** The row of the list that [entry] belongs to; null for an entry no row stands for. */
    fun hubRowOf(entry: SettingsIndexEntry): String? {
        if (entry.id.startsWith("hub.")) return entry.id
        val page = entry.hosts.firstNotNullOfOrNull { it?.page } ?: return null
        return hubRowOf(page)
    }

    /** The row whose page [page] is, or one of the pages opened from it; null for the search page. */
    fun hubRowOf(page: SettingsPage): String? = when (page) {
        SettingsPage.LANGUAGES, SettingsPage.LANGUAGE, SettingsPage.ALL_LANGUAGES -> SettingsKeys.HUB_LANGUAGES
        SettingsPage.TYPING -> SettingsKeys.HUB_TYPING
        SettingsPage.KEYS_LAYOUT -> SettingsKeys.HUB_KEYS
        SettingsPage.VOICE, SettingsPage.VOICE_INSERT_LANGUAGE -> SettingsKeys.HUB_VOICE
        SettingsPage.TRANSLATION -> SettingsKeys.HUB_TRANSLATE
        SettingsPage.DICTIONARY -> SettingsKeys.HUB_DICTIONARY
        SettingsPage.ACCOUNT -> SettingsKeys.HUB_ACCOUNT
        SettingsPage.APP_LANGUAGE -> SettingsKeys.HUB_APP_LANGUAGE
        SettingsPage.ADVANCED -> SettingsKeys.HUB_ADVANCED
        SettingsPage.ABOUT -> SettingsKeys.HUB_ABOUT
        SettingsPage.SEARCH -> null
    }
}
