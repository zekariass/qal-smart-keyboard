package com.qalsmartkeyboard.app.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.PersonalWord
import com.qalsmartkeyboard.app.PersonalWordsSource
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.languageName
import com.qalsmartkeyboard.app.ui.components.EmptyState
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ZekeyAction
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBarAction
import com.qalsmartkeyboard.app.ui.components.ZekeyBottomSheet
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.components.ZekeyChip
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import kotlinx.coroutines.launch
import com.qalsmartkeyboard.ime.R as ImeR

const val PD_TAB_MINE_TAG = "pd_tab_mine"
const val PD_TAB_LEARNED_TAG = "pd_tab_learned"
const val PD_SEARCH_TAG = "pd_search"
const val PD_ADD_FIELD_TAG = "pd_add_field"
const val PD_CLEAR_TAG = "pd_clear_learned"
const val PD_SHOW_MORE_TAG = "pd_show_more"
const val PD_EMPTY_TAG = "pd_empty"

fun personalWordTag(language: String, word: String) = "pd_word_${language}_$word"

fun personalLanguageChipTag(language: String?) = "pd_chip_${language ?: "all"}"

fun personalAddLanguageTag(language: String) = "pd_add_language_$language"

/** What the personal dictionary page lists: the pure part, so it is tested without the UI. */
object PersonalDictionaryList {
    /** Words shown at once; "Show more" adds this many again (a dictionary can hold tens of thousands of words). */
    const val PAGE = 100

    /** The words of one tab: the ones the user [learned] (false: added). */
    fun ofTab(words: List<PersonalWord>, learned: Boolean): List<PersonalWord> = words.filter { it.added != learned }

    /** The languages that have words in [tabWords], in [order]. */
    fun languages(tabWords: List<PersonalWord>, order: List<String>): List<String> {
        val present = tabWords.mapTo(HashSet()) { it.language }
        return order.filter { it in present }
    }

    /** [tabWords] of [language] (null: all) whose text contains [query] (any case), grouped by language in [order], then alphabetical. */
    fun visible(tabWords: List<PersonalWord>, query: String, language: String?, order: List<String>): List<PersonalWord> {
        val q = query.trim()
        return tabWords
            .filter { (language == null || it.language == language) && (q.isEmpty() || it.word.contains(q, ignoreCase = true)) }
            .sortedWith(compareBy({ order.indexOf(it.language) }, { it.word }))
    }
}

/**
 * "Personal dictionary" (U3.6, Figma `30:1478`): the words the user added ("My words") and the words the keyboard learned
 * ("Learned") on two tabs with their counts, a search field, a language filter, one row per word (swipe it away, or use the
 * "Delete" action TalkBack offers), "+" in the bar to add a word, and "Clear learned words" with the count, after a
 * confirmation. Dictionary sync stays on the page ([syncContent]). With no word at all (neither added nor learned) the page
 * is the "No words yet" empty state with "Add a word" (U5.3, Figma `35:605`).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PersonalDictionaryPage(
    source: PersonalWordsSource,
    enabledLanguages: List<String>,
    onBack: () -> Unit,
    syncContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var words by remember { mutableStateOf<List<PersonalWord>?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(source) { words = source.load() }

    val all = words.orEmpty()
    val learnedTab = tab == 1
    val mine = PersonalDictionaryList.ofTab(all, learned = false)
    val learned = PersonalDictionaryList.ofTab(all, learned = true)
    val tabWords = if (learnedTab) learned else mine
    val chips = PersonalDictionaryList.languages(tabWords, source.languages)
    val language = filter?.takeIf { it in chips }
    val visible = PersonalDictionaryList.visible(tabWords, query, language, source.languages)
    val addLanguages = source.languages.filter { it in enabledLanguages }.ifEmpty { source.languages }

    SettingsPageFrame(
        title = stringResource(R.string.pd_title),
        onBack = onBack,
        modifier = modifier,
        actions = listOf(
            ZekeyAppBarAction(
                painterResource(ImeR.drawable.zk_ic_plus), stringResource(R.string.pd_add_action), enabled = words != null,
                modifier = Modifier.settingsRow(SettingsKeys.DICTIONARY_ADD),
            ) { showAdd = true },
        ),
    ) {
        // U5.3: a dictionary with no words at all is one empty state; the tabs and the search come with the first word.
        val nothingYet = words != null && all.isEmpty()
        if (!nothingYet) {
            PersonalTabs(
                labels = listOf(stringResource(R.string.pd_tab_mine, mine.size), stringResource(R.string.pd_tab_learned, learned.size)),
                tags = listOf(PD_TAB_MINE_TAG, PD_TAB_LEARNED_TAG),
                selected = tab,
                onSelect = { tab = it },
            )
            SearchField(query, { query = it })
        }
        if (chips.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                ZekeyChip(stringResource(R.string.pd_filter_all), selected = language == null, onClick = { filter = null }, modifier = Modifier.testTag(personalLanguageChipTag(null)))
                chips.forEach { code ->
                    ZekeyChip(nativeLanguageName(code), selected = language == code, onClick = { filter = code }, modifier = Modifier.testTag(personalLanguageChipTag(code)))
                }
            }
        }

        if (words == null) {
            Text(stringResource(R.string.pd_loading), style = MaterialTheme.typography.bodyMedium, color = ZekeyTheme.colors.textSecondary)
        } else if (nothingYet) {
            EmptyState(
                icon = painterResource(ImeR.drawable.zk_ic_book),
                title = stringResource(R.string.empty_dict_title),
                body = stringResource(R.string.empty_dict_body),
                primaryAction = ZekeyAction(
                    stringResource(R.string.pd_add_action), { showAdd = true },
                    icon = painterResource(ImeR.drawable.zk_ic_plus), variant = ZekeyButtonVariant.Tonal,
                ),
                modifier = Modifier.testTag(PD_EMPTY_TAG),
            )
        } else if (tabWords.isEmpty()) {
            EmptyState(
                icon = painterResource(if (learnedTab) ImeR.drawable.zk_ic_book else ImeR.drawable.zk_ic_plus),
                title = stringResource(if (learnedTab) R.string.pd_learned_empty_title else R.string.pd_mine_empty_title),
                body = stringResource(if (learnedTab) R.string.pd_learned_empty_body else R.string.pd_mine_empty_body),
                primaryAction = if (learnedTab) null else ZekeyAction(stringResource(R.string.pd_add_action)) { showAdd = true },
            )
        } else if (visible.isEmpty()) {
            Text(
                stringResource(R.string.pd_no_match),
                style = MaterialTheme.typography.bodyMedium,
                color = ZekeyTheme.colors.textSecondary,
                modifier = Modifier.fillMaxWidth().padding(vertical = ZekeySpacing.s16),
            )
        } else {
            var shown by remember(tab, query, language) { mutableIntStateOf(PersonalDictionaryList.PAGE) }
            val page = visible.take(shown)
            GroupedCard {
                page.forEachIndexed { index, w ->
                    key(w.language, w.word) {
                        WordRow(
                            word = w.word,
                            language = languageName(w.language),
                            showDivider = index < page.lastIndex,
                            deleteLabel = stringResource(R.string.pd_delete_description, w.word),
                            modifier = Modifier.testTag(personalWordTag(w.language, w.word)),
                            onDelete = {
                                words = words?.filterNot { it.language == w.language && it.word == w.word }
                                scope.launch { source.forget(w.language, w.word) }
                            },
                        )
                    }
                }
            }
            if (visible.size > shown) {
                ZekeyButton(
                    stringResource(R.string.pd_show_more),
                    onClick = { shown += PersonalDictionaryList.PAGE },
                    variant = ZekeyButtonVariant.Ghost,
                    modifier = Modifier.testTag(PD_SHOW_MORE_TAG),
                )
            }
        }

        if (words != null && learned.isNotEmpty()) {
            ClearLearnedCard(learned.size) { confirmClear = true }
        }
        if (words != null) {
            Text(stringResource(R.string.pd_body), style = MaterialTheme.typography.bodySmall, color = ZekeyTheme.colors.textSecondary)
        }
        GroupedCard(header = stringResource(R.string.sync_dict_title)) { syncContent() }
    }

    if (showAdd) {
        AddWordSheet(
            languages = addLanguages,
            initialLanguage = language?.takeIf { it in addLanguages } ?: addLanguages.first(),
            onDismiss = { showAdd = false },
            onAdd = { lang, word ->
                val added = source.add(lang, word)
                if (added) {
                    words = source.load()
                    tab = 0
                    query = ""
                }
                added
            },
        )
    }

    if (confirmClear) {
        val count = learned.size
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.pd_clear_learned_question)) },
            text = { Text(pluralStringResource(R.plurals.pd_clear_learned_message, count, count)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        source.clearLearned()
                        words = source.load()
                    }
                }) { Text(stringResource(R.string.pd_clear_learned_confirm), color = ZekeyTheme.colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.pd_cancel)) } },
        )
    }
}

/** The two tabs ("My words · n", "Learned · n"): one selectable group, each a tab with its selected state. */
@Composable
private fun PersonalTabs(labels: List<String>, tags: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = ZekeyTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceMuted, MaterialTheme.shapes.small)
            .padding(ZekeySpacing.s4)
            .selectableGroup(),
    ) {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag(tags[index])
                    .then(if (on) Modifier.background(colors.surfaceRaised, MaterialTheme.shapes.extraSmall) else Modifier)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(horizontal = ZekeySpacing.s8, vertical = ZekeySpacing.s6),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) colors.textPrimary else colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val colors = ZekeyTheme.colors
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        shape = CircleShape,
        placeholder = { Text(stringResource(R.string.pd_search_hint)) },
        leadingIcon = { Icon(painterResource(ImeR.drawable.zk_ic_search), contentDescription = null, tint = colors.iconMuted) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) {
                    Icon(painterResource(ImeR.drawable.zk_ic_x), stringResource(R.string.settings_languages_search_clear), tint = colors.iconMuted)
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().testTag(PD_SEARCH_TAG),
    )
}

/**
 * A word and its language. Swipe it toward the end to delete it; TalkBack, Switch Access and Voice Access get the same as
 * the row's "Delete" action, since a swipe alone cannot be done with them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WordRow(
    word: String,
    language: String,
    showDivider: Boolean,
    deleteLabel: String,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ZekeyTheme.colors
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { target ->
            if (target == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                true
            } else {
                false
            }
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        modifier = modifier,
        backgroundContent = {
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).background(colors.danger).padding(horizontal = ZekeySpacing.s20), contentAlignment = Alignment.CenterEnd) {
                Icon(painterResource(ImeR.drawable.zk_ic_trash), contentDescription = null, tint = colors.textOnAccent)
            }
        },
    ) {
        Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .semantics(mergeDescendants = true) {
                        customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(); true })
                    }
                    .padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            ) {
                Text(
                    word,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(language, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
            if (showDivider) Box(Modifier.padding(start = ZekeySpacing.s16).fillMaxWidth().height(1.dp).background(colors.borderSubtle))
        }
    }
}

/** "Clear learned words" in the danger colour with what it removes; opens the confirmation. */
@Composable
private fun ClearLearnedCard(count: Int, onClick: () -> Unit) {
    val colors = ZekeyTheme.colors
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth().testTag(PD_CLEAR_TAG).settingsRow(SettingsKeys.DICTIONARY_CLEAR),
    ) {
        Column(
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 64.dp)
                .padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s12),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(stringResource(R.string.pd_clear_learned_title), style = MaterialTheme.typography.titleSmall, color = colors.danger)
            Text(
                pluralStringResource(R.plurals.pd_clear_learned_summary, count, count),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
    }
}

/** The "Add a word" sheet: the word, the language it belongs to, and Add (disabled until there is a word). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddWordSheet(
    languages: List<String>,
    initialLanguage: String,
    onDismiss: () -> Unit,
    onAdd: suspend (language: String, word: String) -> Boolean,
) {
    var word by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf(initialLanguage) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val submit = {
        val w = word.trim()
        if (w.isEmpty() || w.any { it.isWhitespace() }) {
            failed = true
        } else {
            scope.launch { if (onAdd(language, w)) onDismiss() else failed = true }
        }
        Unit
    }
    ZekeyBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.pd_add_title),
        actions = {
            ZekeyButton(stringResource(R.string.pd_cancel), onDismiss, variant = ZekeyButtonVariant.Ghost)
            ZekeyButton(stringResource(R.string.pd_add_confirm), submit, enabled = word.isNotBlank())
        },
    ) {
        OutlinedTextField(
            value = word,
            onValueChange = { word = it; failed = false },
            singleLine = true,
            label = { Text(stringResource(R.string.pd_add_word_label)) },
            isError = failed,
            supportingText = if (failed) ({ Text(stringResource(R.string.pd_add_error)) }) else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (word.isNotBlank()) submit() }),
            modifier = Modifier.fillMaxWidth().testTag(PD_ADD_FIELD_TAG),
        )
        if (languages.size > 1) {
            Text(stringResource(R.string.pd_add_language_label), style = MaterialTheme.typography.labelLarge, color = ZekeyTheme.colors.textSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                languages.forEach { code ->
                    ZekeyChip(nativeLanguageName(code), selected = code == language, onClick = { language = code }, modifier = Modifier.testTag(personalAddLanguageTag(code)))
                }
            }
        }
    }
}
