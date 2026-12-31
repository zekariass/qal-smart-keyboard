package com.qalsmartkeyboard.app.settings

import androidx.annotation.DrawableRes
import com.qalsmartkeyboard.app.ui.components.ZekeyIcons
import com.qalsmartkeyboard.app.ui.components.linesFor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.ime.R as ImeR

internal data class SettingsPalette(
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val card: Color,
    val elevated: Color,
    val border: Color,
    val accent: Color,
    val accentStrong: Color,
    val iconSurface: Color,
    val textMuted: Color,
)

@Composable
internal fun settingsPalette(): SettingsPalette = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
    SettingsPalette(
        backgroundTop = Color(0xFF09080F),
        backgroundBottom = Color(0xFF120D1E),
        card = Color(0xFF171321),
        elevated = Color(0xFF241735),
        border = Color(0xFF342C42),
        accent = Color(0xFFC77DFF),
        accentStrong = Color(0xFFB545F2),
        iconSurface = Color(0xFF2A1B3B),
        textMuted = Color(0xFFAAA5B8),
    )
} else {
    SettingsPalette(
        backgroundTop = Color(0xFFFCFAFF),
        backgroundBottom = Color(0xFFF2EBFA),
        card = Color(0xFFFFFFFF),
        elevated = Color(0xFFF4EDFC),
        border = Color(0xFFE4D8F1),
        accent = Color(0xFF8B35F0),
        accentStrong = Color(0xFF9333EA),
        iconSurface = Color(0xFFF0E4FE),
        textMuted = Color(0xFF6E657B),
    )
}

internal fun settingsBackgroundBrush(palette: SettingsPalette): Brush =
    Brush.verticalGradient(listOf(palette.backgroundTop, palette.backgroundBottom, palette.backgroundTop))

/*
 * The building blocks every settings page shares (ADR 0036): one scaffold (top app bar with Back, a scrolling column
 * that respects the system bars), small section headers, and Material 3 list rows. A row is one focusable target with
 * a role; a switch, radio button or checkbox is toggled by tapping the whole row. No cards, no dividers.
 */

/**
 * A settings page: a top app bar with [title] and, when [onBack] is set, a Back arrow ([backDescription] for TalkBack),
 * then [content] in a vertically scrolling column. Draws edge to edge: the bar takes the status bar inset, the column
 * the navigation bar and the sides.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    backDescription: String = stringResource(R.string.onb_back),
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val palette = settingsPalette()
    Box(Modifier.fillMaxSize().background(settingsBackgroundBrush(palette))) {
        Scaffold(
            modifier = modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) { Icon(ZekeyIcons.Back.painter(), contentDescription = backDescription) }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = palette.backgroundTop.copy(alpha = 0.94f),
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { padding ->
        val direction = LocalLayoutDirection.current
        Column(
            Modifier.fillMaxSize()
                .padding(top = padding.calculateTopPadding(), start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction))
                .verticalScroll(rememberScrollState()),
        ) {
                content()
                Spacer(Modifier.height(padding.calculateBottomPadding() + 16.dp))
            }
        }
    }
}

/** A small section header (a heading for TalkBack). */
@Composable
fun SettingsHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = settingsPalette().accent,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 7.dp).semantics { heading() },
    )
}

/** A quiet line of supporting text under a header or at the top of a page. Use sparingly: one where it is needed. */
@Composable
fun SettingsNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun RowIcon(@DrawableRes icon: Int) {
    val palette = settingsPalette()
    Box(
        Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(palette.iconSurface).border(1.dp, palette.border, RoundedCornerShape(13.dp)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Summary(text: String) {
    Text(text, maxLines = linesFor(2), overflow = TextOverflow.Ellipsis)
}

/** A row that opens a page or a tool: optional leading [icon], [title] and a one-line value [summary]. */
@Composable
fun SettingsRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    titleColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title, color = titleColor) },
        supportingContent = summary?.let { { Summary(it) } },
        leadingContent = icon?.let { { RowIcon(it) } },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

/** A row that only shows a value (About). */
@Composable
fun SettingsValueRow(title: String, value: String, modifier: Modifier = Modifier) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Summary(value) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.semantics(mergeDescendants = true) {},
    )
}

/** A switch row: the whole row toggles; the switch on the right only shows the state. */
@Composable
fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Summary(it) } },
        leadingContent = icon?.let { { RowIcon(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
    )
}

/** One option of a single choice: the radio button leads, the whole row selects. Put the rows in a `selectableGroup`. */
@Composable
fun SettingsRadioRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Summary(it) } },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    )
}

/** One option of a multiple choice: the whole row toggles; the checkbox on the right shows the state. */
@Composable
fun SettingsCheckboxRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Summary(it) } },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
    )
}
