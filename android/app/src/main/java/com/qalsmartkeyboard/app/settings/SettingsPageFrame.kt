package com.qalsmartkeyboard.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
    // U5.6: in the detail pane of the two-pane Settings the first page has no back arrow (the list beside it is the way back).
    val detail = LocalSettingsDetailPane.current
    val back = if (detail != null && !detail.showBack) null else onBack
    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        if (!large) ZekeyAppBar(title = title, onBack = back, backDescription = backDescription, actions = actions)
        // The scrolling column: the page's content in 16 dp gutters ([large] puts the big bar first, scrolling away with it).
        val scrolling: @Composable (Modifier, Boolean) -> Unit = { column, navigationPadding ->
            Column(column.fillMaxWidth().verticalScroll(scroll).then(if (navigationPadding) Modifier.navigationBarsPadding() else Modifier)) {
                if (large) ZekeyAppBar(title = title, large = true, onBack = back, backDescription = backDescription, actions = actions)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = ZekeySpacing.s16).padding(top = ZekeySpacing.s4, bottom = ZekeySpacing.s24),
                    verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16),
                    content = content,
                )
            }
        }
        if (bottom != null && detail != null) {
            // The page has a live preview and sits in a detail pane (U5.6): with room, controls and preview side by side.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth >= SIDE_BY_SIDE_MIN) {
                    Row(Modifier.fillMaxSize()) {
                        scrolling(Modifier.weight(1f).fillMaxHeight(), true)
                        Column(
                            Modifier
                                .width(PREVIEW_COLUMN)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .navigationBarsPadding()
                                .padding(end = ZekeySpacing.s16, top = ZekeySpacing.s4, bottom = ZekeySpacing.s24),
                            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
                        ) {
                            Text(
                                stringResource(R.string.settings_live_preview).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = ZekeyTheme.colors.textTertiary,
                                modifier = Modifier.padding(horizontal = ZekeySpacing.s4),
                            )
                            Box(Modifier.clip(RoundedCornerShape(20.dp))) { bottom() }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        scrolling(Modifier.weight(1f), false)
                        Box(Modifier.fillMaxWidth().navigationBarsPadding()) { bottom() }
                    }
                }
            }
        } else {
            scrolling(Modifier.weight(1f), bottom == null)
            if (bottom != null) Box(Modifier.fillMaxWidth().navigationBarsPadding()) { bottom() }
        }
    }
}

/** The controls need about this much width before the preview goes beside them instead of under them. */
private val SIDE_BY_SIDE_MIN = 640.dp

/** The preview column of the side-by-side layout (the Figma tablet frame's keyboard drawing is about this wide). */
private val PREVIEW_COLUMN = 340.dp
