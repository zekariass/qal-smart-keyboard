package com.qalsmartkeyboard.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBar
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBarAction
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/**
 * The frame of a redesigned settings page (U3.4): the shared app bar over the page background, then the content in a
 * scrolling column with 16 dp gutters and 16 dp between blocks. The small bar stays pinned; the [large] bar (the Settings
 * tab root) is the first thing in the scrolling column and scrolls away with it. It draws edge to edge: the bar takes the
 * status bar inset and the content the navigation bar (a tab root's bottom bar consumes that inset before it gets here).
 * [bottom], when given, is pinned under the scrolling content and takes the navigation bar inset instead.
 */
@Composable
fun SettingsPageFrame(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    backDescription: String? = null,
    /** Trailing icon buttons of the app bar (at most two), for example the personal dictionary's "Add a word". */
    actions: List<ZekeyAppBarAction> = emptyList(),
    /** Pinned under the scrolling content (Keys & layout's live preview); it then takes the navigation bar inset. */
    bottom: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        if (!large) ZekeyAppBar(title = title, onBack = onBack, backDescription = backDescription, actions = actions)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .then(if (bottom == null) Modifier.navigationBarsPadding() else Modifier),
        ) {
            if (large) ZekeyAppBar(title = title, large = true, onBack = onBack, backDescription = backDescription, actions = actions)
            Column(
                Modifier.fillMaxWidth().padding(horizontal = ZekeySpacing.s16).padding(top = ZekeySpacing.s4, bottom = ZekeySpacing.s24),
                verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16),
                content = content,
            )
        }
        if (bottom != null) Box(Modifier.fillMaxWidth().navigationBarsPadding()) { bottom() }
    }
}

/**
 * The settings search page until U3.7 builds it: the page the hub's search field opens. U3.7 replaces this composable (the
 * route, [SettingsPage.SEARCH], stays).
 */
@Composable
fun SettingsSearchStubPage(onBack: () -> Unit, modifier: Modifier = Modifier) {
    SettingsPageFrame(stringResource(R.string.settings_search_title), onBack, modifier) {
        Text(
            stringResource(R.string.settings_search_stub),
            style = MaterialTheme.typography.bodyLarge,
            color = ZekeyTheme.colors.textSecondary,
        )
    }
}
