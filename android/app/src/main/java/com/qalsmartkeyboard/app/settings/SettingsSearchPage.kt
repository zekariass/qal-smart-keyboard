package com.qalsmartkeyboard.app.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.EmptyState
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ZekeyChip
import com.qalsmartkeyboard.app.ui.components.ZekeyIcons
import com.qalsmartkeyboard.app.ui.components.listRowTextInset
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.R as ImeR
import java.text.Normalizer

const val SETTINGS_SEARCH_FIELD_TAG = "settings_search_field"
const val SETTINGS_SEARCH_NONE_TAG = "settings_search_none"
const val SETTINGS_SEARCH_HINT_TAG = "settings_search_hint"

fun searchResultTag(id: String) = "settings_search_result_$id"

fun searchToggleTag(id: String) = "settings_search_toggle_$id"

/** What an empty search offers: a few settings people look for, as the text a tap puts in the field. */
private val SUGGESTIONS: List<Int> = listOf(
    R.string.typing_autocorrect_header,
    R.string.keys_height_title,
    R.string.settings_haptics,
    R.string.settings_voice_typing,
    R.string.settings_clipboard_history,
    R.string.settings_app_language_title,
)

/** An index entry with its text resolved for the UI language now shown. */
internal class SearchableSetting(val entry: SettingsIndexEntry, val title: String, val path: String, val spokenPath: String, val item: SettingsSearch.Item)

private val KEYWORD_SEPARATORS = Regex("[,;\u060C\u1363\u1364]")

/** The index of [settings] with every title, path and keyword resolved through [context]'s resources. */
internal fun searchableSettings(context: android.content.Context, settings: KeyboardSettings): List<SearchableSetting> {
    val separator = " ${context.getString(R.string.settings_search_path_separator)} " // a string resource loses its edge spaces
    return SettingsIndex.visible(settings).map { entry ->
        val title = Normalizer.normalize(entry.title.resolve(context), Normalizer.Form.NFC)
        val path = entry.path.map { context.getString(it) }
        val keywords = context.getString(entry.keywords).split(KEYWORD_SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }
        val extras = listOfNotNull(entry.language?.let { languageNameIn(context, it) })
        SearchableSetting(entry, title, path.joinToString(separator), path.joinToString(", "), SettingsSearch.Item(title, keywords, extras))
    }
}

/**
 * The settings search (U3.7, Figma `26:711`): a back arrow and the search field, then "N results" and one row per setting
 * that matches. A row shows the setting's icon, its title with the matched text in the accent colour, and where it is
 * ("Keyboard › Keys & layout"). A setting that is a switch has the switch inline (it changes the same setting as the row on
 * its page); tapping anywhere else on the row opens the page. With nothing typed it offers a few suggestions; with no
 * match it says so. Everything is the static in-app index ([SettingsIndex]): no network.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSearchPage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onUpdate: SettingsUpdate,
    onOpen: (SettingsSearchTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val index = remember(settings, configuration) { searchableSettings(context, settings) }
    val hits = remember(index, query) {
        SettingsSearch.search(index.map { it.item }, query).map { (i, match) -> index[i] to match }
    }
    val colors = ZekeyTheme.colors

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ZekeySpacing.s4, vertical = ZekeySpacing.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(ZekeyIcons.Back.painter(), contentDescription = stringResource(R.string.zk_back), tint = colors.iconDefault)
            }
            SearchInput(query, { query = it }, Modifier.weight(1f).padding(end = ZekeySpacing.s16))
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ZekeySpacing.s16)
                .padding(bottom = ZekeySpacing.s24),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16),
        ) {
            when {
                query.isBlank() -> {
                    Text(
                        stringResource(R.string.settings_search_hint_body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = ZekeySpacing.s8).testTag(SETTINGS_SEARCH_HINT_TAG),
                    )
                    Text(
                        stringResource(R.string.settings_search_try_header).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = ZekeySpacing.s4),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4)) {
                        SUGGESTIONS.forEach { id -> val text = stringResource(id); ZekeyChip(text, selected = false, onClick = { query = text }) }
                    }
                }
                hits.isEmpty() -> EmptyState(
                    icon = painterResource(ImeR.drawable.zk_ic_search),
                    title = stringResource(R.string.settings_search_none_title),
                    body = stringResource(R.string.settings_search_none_body),
                    modifier = Modifier.testTag(SETTINGS_SEARCH_NONE_TAG),
                )
                else -> GroupedCard(header = pluralStringResource(R.plurals.settings_search_results, hits.size, hits.size)) {
                    hits.forEachIndexed { i, (setting, match) ->
                        ResultRow(
                            setting = setting,
                            ranges = match.titleRanges,
                            settings = settings,
                            showDivider = i < hits.lastIndex,
                            onOpen = { onOpen(setting.entry.target) },
                            onToggle = { on -> setting.entry.toggle?.let { t -> onUpdate { current -> t.write(current, on) } } },
                        )
                    }
                }
            }
        }
    }
}

/** The pill-shaped field: no leading icon, a clear button once something is typed, the accent border while focused. */
@Composable
private fun SearchInput(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = ZekeyTheme.colors
    val label = stringResource(R.string.settings_search_title)
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BasicTextField(
        value = value,
        onValueChange = { onChange(it.take(MAX_QUERY)) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        modifier = modifier
            .heightIn(min = 48.dp)
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused }
            .testTag(SETTINGS_SEARCH_FIELD_TAG)
            .semantics { contentDescription = label },
        decorationBox = { inner ->
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(if (focused) 2.dp else 1.dp, if (focused) colors.accent else colors.borderDefault),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = ZekeySpacing.s16),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.textTertiary)
                        inner()
                    }
                    if (value.isNotEmpty()) {
                        IconButton(onClick = { onChange("") }, modifier = Modifier.size(48.dp)) {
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
        },
    )
}

private const val MAX_QUERY = 60

/**
 * One result. The row (open the page) and its switch (change the setting) are separate targets; TalkBack reads the row as
 * "title, Keyboard, Typing & autocorrect" with the switch state, and the switch as "title, switch, on".
 */
@Composable
private fun ResultRow(
    setting: SearchableSetting,
    ranges: List<IntRange>,
    settings: KeyboardSettings,
    showDivider: Boolean,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val colors = ZekeyTheme.colors
    val entry = setting.entry
    val toggle = entry.toggle
    val checked = toggle?.read(settings)
    val description = stringResource(R.string.settings_search_row_description, setting.title, setting.spokenPath)
    val state = checked?.let { stringResource(if (it) R.string.pv_on else R.string.pv_off) }
    val divider = colors.borderSubtle
    val inset = listRowTextInset(true)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val highlighted = buildAnnotatedString {
        append(setting.title)
        ranges.forEach { addStyle(SpanStyle(color = colors.accent, fontWeight = FontWeight.SemiBold), it.first, it.last + 1) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(searchResultTag(entry.id))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.settings_search_open_label), onClick = onOpen)
            .semantics {
                contentDescription = description
                if (state != null) stateDescription = state
            }
            .drawBehind {
                if (showDivider) {
                    val y = size.height - 0.5.dp.toPx()
                    val start = inset.toPx()
                    val (x1, x2) = if (rtl) 0f to size.width - start else start to size.width
                    drawLine(divider, Offset(x1, y), Offset(x2, y), strokeWidth = 1.dp.toPx())
                }
            }
            .heightIn(min = 64.dp)
            .padding(start = ZekeySpacing.s16, end = if (toggle != null) ZekeySpacing.s8 else ZekeySpacing.s16, top = ZekeySpacing.s8, bottom = ZekeySpacing.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
    ) {
        Box(Modifier.size(36.dp).background(colors.accentSoft, MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
            Icon(painterResource(entry.icon), contentDescription = null, tint = colors.accentOnSoft, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(highlighted, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            Text(setting.path, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
        if (toggle != null && checked != null) {
            val usable = toggle.enabled(settings)
            Box(
                Modifier
                    .testTag(searchToggleTag(entry.id))
                    .minimumInteractiveComponentSize()
                    .toggleable(value = checked, enabled = usable, role = Role.Switch, onValueChange = onToggle)
                    .semantics { contentDescription = setting.title },
                contentAlignment = Alignment.Center,
            ) {
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = usable,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.textOnAccent,
                        checkedTrackColor = colors.accent,
                        checkedBorderColor = colors.accent,
                        uncheckedThumbColor = colors.textOnAccent,
                        uncheckedTrackColor = colors.borderDefault,
                        uncheckedBorderColor = colors.borderDefault,
                    ),
                )
            }
        }
    }
}
