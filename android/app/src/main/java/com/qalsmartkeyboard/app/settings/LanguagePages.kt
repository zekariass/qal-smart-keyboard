package com.qalsmartkeyboard.app.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.languageName
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.components.ReorderHandle
import com.qalsmartkeyboard.app.ui.components.ReorderState
import com.qalsmartkeyboard.app.ui.components.SegmentedControl
import com.qalsmartkeyboard.app.ui.components.ZekeyBadge
import com.qalsmartkeyboard.app.ui.components.ZekeyBadgeKind
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.components.rememberReorderState
import com.qalsmartkeyboard.app.ui.components.reorderRowModifier
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.LanguageRules
import com.qalsmartkeyboard.data.NumeralStyle
import com.qalsmartkeyboard.data.TypingLanguageSetting
import com.qalsmartkeyboard.ime.AppLanguage
import com.qalsmartkeyboard.ime.FidelVariant
import com.qalsmartkeyboard.ime.InputModeChoice
import com.qalsmartkeyboard.ime.KeyLayoutChoice
import com.qalsmartkeyboard.ime.KeyLayouts
import com.qalsmartkeyboard.ime.LanguageCatalog
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.LayoutKind
import com.qalsmartkeyboard.ime.toolbar.inputModeExample
import com.qalsmartkeyboard.ime.toolbar.layoutDescription
import com.qalsmartkeyboard.ime.toolbar.layoutPreview
import java.util.Locale
import com.qalsmartkeyboard.ime.R as ImeR

/*
 * The language pages (ADR 0036). Every list comes from the settings (`KeyboardSettings.languages`, which always holds
 * every language of `LanguageRules.KNOWN`), never from a hard-coded list, so a language added to `KNOWN` shows up here
 * without a change. Each language is named in itself (አማርኛ, ትግርኛ, Afaan Oromoo) with its name in the UI language
 * underneath, so Amharic and Tigrinya are never told apart by a translated name alone.
 */

/**
 * A typing language's name in itself: the app's own self-names (AppLanguage), else the platform's name of the
 * language in that language (e.g. العربية), else the code.
 */
fun nativeLanguageName(code: String): String {
    val self = AppLanguage.selfName(code)
    if (self != code) return self
    val locale = Locale.forLanguageTag(code)
    val name = locale.getDisplayLanguage(locale)
    return if (name.isBlank() || name.equals(code, ignoreCase = true)) code else name.replaceFirstChar { it.titlecase(locale) }
}

/** The supporting line of a language: its UI-language name when that differs from the self-name, plus [extra]. */
internal fun languageLine(native: String, uiName: String, extra: String? = null): String? =
    listOfNotNull(uiName.takeIf { !it.equals(native, ignoreCase = true) }, extra?.takeIf { !it.equals(uiName, ignoreCase = true) })
        .joinToString(" · ").ifEmpty { null }

/** Whether [query] matches the language (self-name, UI name or code; case-insensitive). */
internal fun languageMatches(query: String, code: String, native: String, uiName: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return listOf(code, native, uiName).any { it.contains(q, ignoreCase = true) }
}

/**
 * The name of a language's key layout. Languages with one layout store `LATIN_PASSTHROUGH` (the only mode the server
 * takes for them), which must not be shown as "Latin": Afaan Oromoo types on Qubee, Arabic on its own Arabic keys.
 */
@Composable
internal fun layoutLabel(code: String, m: InputMode, latin: LatinLayout = LatinLayout.DEFAULT): String = when {
    LanguageRules.allowedModes(code).size > 1 -> modeLabel(m)
    code == "om" -> "Qubee"
    code == "en" -> latin.label // ADR 0043: the chosen arrangement
    code == "ar" -> stringResource(R.string.settings_layout_arabic)
    else -> modeLabel(m)
}

@Composable
internal fun modeLabel(m: InputMode): String = stringResource(
    when (m) {
        InputMode.DIRECT_SCRIPT_LAYOUT -> R.string.onb_mode_fidel
        InputMode.PHONETIC_LATIN_TO_NATIVE -> R.string.settings_mode_phonetic
        InputMode.LATIN_PASSTHROUGH -> R.string.settings_mode_latin
    },
)

fun languageRowTag(code: String) = "lang_row_$code"
fun languageHandleTag(code: String) = "lang_handle_$code"
fun modeCardTag(card: TypingModeCard) = "lang_mode_${card.name.lowercase()}"
const val LANGUAGE_DEFAULT_BADGE_TAG = "lang_default_badge"
const val LANGUAGE_REMOVE_TAG = "lang_remove"
const val LANGUAGE_NUMERALS_TAG = "lang_numerals"
const val LANGUAGE_MOBILE_DATA_TAG = "lang_mobile_data"

/** The "Default" pill on the first chosen language (setup and Settings; the keyboard opens in that language). */
@Composable
fun LanguageDefaultBadge(modifier: Modifier = Modifier) {
    val colors = ZekeyTheme.colors
    Box(
        modifier
            .clip(CircleShape)
            .background(colors.accent)
            .padding(horizontal = ZekeySpacing.s8, vertical = ZekeySpacing.s2),
    ) {
        Text(stringResource(R.string.onb_lang_default_badge), style = MaterialTheme.typography.labelSmall, color = colors.textOnAccent)
    }
}

/** A section label above a block (same look as a [GroupedCard] header, for blocks that are not a card). */
@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = ZekeyTheme.colors.textTertiary,
        modifier = modifier.padding(start = ZekeySpacing.s16, end = ZekeySpacing.s16, bottom = ZekeySpacing.s8).semantics { heading() },
    )
}

@Composable
private fun Helper(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = ZekeyTheme.colors.textSecondary,
        modifier = Modifier.padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s8),
    )
}

/**
 * "Languages & layouts" (U3.4, Figma "H4"): the active languages in switching order, each with its native and English
 * name, how it types, a drag handle and, on the first, the Default badge; "Add a language"; the switching hint; and the
 * language-pack update switch. A row opens the language's own page. Reordering is by drag (the handle) or, for TalkBack,
 * the row's Move up / Move down actions; both move between enabled languages (a disabled one keeps its place).
 */
@Composable
fun LanguagesPage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onOpenLanguage: (String) -> Unit,
    onMove: (code: String, toIndex: Int) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
    onMobileData: (Boolean) -> Unit = {},
) {
    val enabled = settings.languages.filter { it.enabled }
    // A position among the enabled languages is a position in the stored list: the target's own place there.
    fun move(code: String, toEnabledIndex: Int) {
        val target = enabled.getOrNull(toEnabledIndex) ?: return
        onMove(code, settings.languages.indexOfFirst { it.languageCode == target.languageCode })
    }
    val reorder = rememberReorderState(ZekeySpacing.s8, enabled.size) { code, target -> move(code, target) }
    SettingsPageFrame(stringResource(R.string.settings_languages_layouts_title), onBack, modifier) {
        Column {
            SectionLabel(stringResource(R.string.lang_active_header))
            Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                enabled.forEachIndexed { pos, l ->
                    key(l.languageCode) {
                        ActiveLanguageRow(
                            settings = settings,
                            code = l.languageCode,
                            primary = pos == 0,
                            canMoveUp = pos > 0,
                            canMoveDown = pos < enabled.lastIndex,
                            reorder = reorder,
                            index = pos,
                            onOpen = { onOpenLanguage(l.languageCode) },
                            onMove = { delta -> move(l.languageCode, pos + delta) },
                        )
                    }
                }
            }
        }
        ZekeyButton(
            text = stringResource(R.string.lang_add),
            onClick = onManage,
            variant = ZekeyButtonVariant.Secondary,
            leadingIcon = painterResource(ImeR.drawable.zk_ic_plus),
            modifier = Modifier.fillMaxWidth().settingsRow(SettingsKeys.LANGUAGES_ADD),
        )
        GroupedCard(header = stringResource(R.string.lang_switching_header)) {
            ListRow(
                modifier = Modifier.settingsRow(SettingsKeys.LANGUAGES_SWITCH_HINT),
                title = stringResource(R.string.lang_switch_hint_title),
                subtitle = stringResource(R.string.lang_switch_hint_body),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_globe),
            )
        }
        Column {
            GroupedCard(header = stringResource(R.string.lang_packs_header)) {
                ListRow(
                    title = stringResource(R.string.settings_pack_mobile_data),
                    trailing = ListRowTrailing.Toggle(settings.packUpdatesOnMobileData, onMobileData),
                    modifier = Modifier.testTag(LANGUAGE_MOBILE_DATA_TAG).settingsRow(SettingsKeys.PACKS_MOBILE_DATA),
                )
            }
            Helper(stringResource(R.string.lang_packs_helper))
        }
    }
}

@Composable
private fun ActiveLanguageRow(
    settings: KeyboardSettings,
    code: String,
    primary: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    reorder: ReorderState,
    index: Int,
    onOpen: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val colors = ZekeyTheme.colors
    val context = LocalContext.current
    val native = nativeLanguageName(code)
    val uiName = languageName(code)
    val description = LanguageTyping.description(context, settings, code)
    val up = stringResource(R.string.onb_lang_up_description, uiName)
    val down = stringResource(R.string.onb_lang_down_description, uiName)
    val dragging = reorder.draggingKey == code
    Surface(
        modifier = Modifier.fillMaxWidth().then(reorderRowModifier(reorder, code, index)),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (dragging) 2.dp else 1.dp, if (dragging) colors.accent else colors.borderSubtle),
    ) {
        Row(
            Modifier
                .testTag(languageRowTag(code))
                .settingsRow(SettingsKeys.language(SettingsKeys.LANGUAGE_ROW, code))
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics {
                    customActions = listOfNotNull(
                        if (canMoveUp) CustomAccessibilityAction(up) { onMove(-1); true } else null,
                        if (canMoveDown) CustomAccessibilityAction(down) { onMove(1); true } else null,
                    )
                }
                .heightIn(min = 64.dp)
                .padding(start = ZekeySpacing.s16, end = ZekeySpacing.s4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
        ) {
            Column(Modifier.weight(1f).padding(vertical = ZekeySpacing.s12), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                Text(
                    buildString {
                        append(native)
                        val english = LanguageCatalog.englishName(code)
                        if (!english.startsWith(native, ignoreCase = true)) append(" · ").append(english)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Text(description, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
            if (primary) LanguageDefaultBadge(Modifier.testTag(LANGUAGE_DEFAULT_BADGE_TAG))
            ReorderHandle(reorder, code, index, Modifier.testTag(languageHandleTag(code)))
        }
    }
}

/**
 * "All languages": every known language with a checkbox, and a search field. The last enabled language cannot be
 * turned off (the keyboard needs one).
 */
@Composable
fun AllLanguagesPage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onEnable: (code: String, enabled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    SettingsScaffold(stringResource(R.string.settings_languages_all), onBack, modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.settings_languages_search)) },
            leadingIcon = { Icon(painterResource(ImeR.drawable.zk_ic_search), contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(painterResource(ImeR.drawable.zk_ic_x), stringResource(R.string.settings_languages_search_clear))
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        val onlyOne = settings.enabledLanguages.size <= 1
        // The default order of LanguageRules.KNOWN reads better here than the user's switching order.
        val all = LanguageRules.KNOWN.mapNotNull(settings::language) + settings.languages.filter { !LanguageRules.isKnown(it.languageCode) }
        val shown = all.map { l -> Triple(l, nativeLanguageName(l.languageCode), languageName(l.languageCode)) }
            .filter { (l, native, uiName) -> languageMatches(query, l.languageCode, native, uiName) }
        Column {
            shown.forEach { (l, native, uiName) ->
                val locked = l.enabled && onlyOne
                SettingsCheckboxRow(
                    title = native,
                    checked = l.enabled,
                    onCheckedChange = { on -> onEnable(l.languageCode, on) },
                    summary = languageLine(native, uiName, if (locked) stringResource(R.string.settings_languages_last) else null),
                    enabled = !locked,
                    modifier = Modifier.settingsRow(SettingsKeys.language(SettingsKeys.LANGUAGE_ROW, l.languageCode)),
                )
            }
        }
        if (shown.isEmpty()) SettingsNote(stringResource(R.string.settings_languages_no_match))
    }
}

/**
 * One language (U3.4, Figma "H5"). HOW YOU TYPE: for Amharic and Tigrinya the typing modes as cards, each with a real
 * example (Phonetic, Two-key grid, Long-press grid, ABC), one selected; for the other languages their one layout. NUMBERS
 * (am/ti): the segmented control Western / Ethiopic. KEYS: the suggestion strip and the Latin key arrangement. At the
 * bottom, Remove (never the last language).
 */
@Composable
fun LanguagePage(
    settings: KeyboardSettings,
    language: TypingLanguageSetting,
    onBack: () -> Unit,
    onModeCard: (TypingModeCard) -> Unit,
    onShowSuggestions: (Boolean) -> Unit,
    onNumerals: (NumeralStyle) -> Unit,
    onLatinLayout: (LatinLayout) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val code = language.languageCode
    val native = nativeLanguageName(code)
    val latin = LatinLayout.fromName(settings.latinLayouts[code]) ?: LatinLayout.DEFAULT
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val onlyOne = settings.enabledLanguages.size <= 1 && language.enabled
    SettingsPageFrame(native, onBack, modifier) {
        languageLine(native, languageName(code), LanguageCatalog.englishName(code).takeIf { it != languageName(code) })?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = ZekeyTheme.colors.textSecondary, modifier = Modifier.padding(horizontal = ZekeySpacing.s16))
        }

        val cards = LanguageTyping.cards(code)
        Column {
            SectionLabel(stringResource(R.string.lang_how_header))
            if (cards.isNotEmpty()) {
                val selected = LanguageTyping.selected(settings, code)
                Column(
                    Modifier.selectableGroup().settingsRow(SettingsKeys.language(SettingsKeys.LANG_MODE, code)),
                    verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
                ) {
                    cards.forEach { card ->
                        ModeCard(card, selected = card == selected, onSelect = { onModeCard(card) })
                    }
                }
            } else {
                GroupedCard(Modifier.settingsRow(SettingsKeys.language(SettingsKeys.LANG_MODE, code))) {
                    ListRow(
                        title = layoutLabel(code, settings.modeInForce(code) ?: language.inputMode, latin),
                        subtitle = LanguageTyping.description(LocalContext.current, settings, code),
                    )
                }
            }
        }

        if (cards.isNotEmpty()) {
            Column {
                SectionLabel(stringResource(R.string.settings_numerals_title))
                SegmentedControl(
                    options = listOf(stringResource(R.string.lang_numerals_western), stringResource(R.string.lang_numerals_ethiopic)),
                    selectedIndex = if (settings.effectiveNumeralStyle == NumeralStyle.ETHIOPIC) 1 else 0,
                    onSelect = { onNumerals(if (it == 1) NumeralStyle.ETHIOPIC else NumeralStyle.WESTERN) },
                    modifier = Modifier.testTag(LANGUAGE_NUMERALS_TAG).settingsRow(SettingsKeys.language(SettingsKeys.LANG_NUMERALS, code)),
                )
                Helper(stringResource(R.string.settings_numerals_note))
            }
        }

        val phonetic = settings.modeInForce(code) == InputMode.PHONETIC_LATIN_TO_NATIVE
        if (phonetic || LanguageRules.hasWordSuggestions(code)) {
            Column {
                GroupedCard(header = stringResource(R.string.settings_prefs_keys)) {
                    ListRow(
                        modifier = Modifier.settingsRow(SettingsKeys.language(SettingsKeys.LANG_SUGGESTIONS, code)),
                        title = stringResource(R.string.settings_show_candidates),
                        trailing = ListRowTrailing.Toggle(language.showTransliterationCandidates, onShowSuggestions),
                    )
                }
                Helper(
                    stringResource(
                        when {
                            phonetic -> R.string.settings_translit_profile
                            code == "en" -> R.string.settings_word_suggestions_note_en
                            code == "ar" -> R.string.settings_word_suggestions_note_ar
                            else -> R.string.settings_word_suggestions_note
                        },
                    ),
                )
            }
        }

        if (KeyLayouts.hasLatinLayouts(code)) {
            Column {
                val context = LocalContext.current
                GroupedCard(
                    modifier = Modifier.settingsRow(SettingsKeys.language(SettingsKeys.LANG_KEY_LAYOUT, code)),
                    header = stringResource(R.string.settings_key_layout_title),
                ) {
                    Column(Modifier.selectableGroup()) {
                        LatinLayout.entries.forEach { l ->
                            SettingsRadioRow(
                                l.label,
                                selected = latin == l,
                                onSelect = { onLatinLayout(l) },
                                summary = layoutDescription(context, KeyLayoutChoice.Latin(l)),
                            )
                        }
                    }
                }
                if (cards.isNotEmpty()) Helper(stringResource(R.string.settings_key_layout_note))
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            val danger = if (onlyOne) ZekeyTheme.colors.textTertiary else ZekeyTheme.colors.danger
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(LANGUAGE_REMOVE_TAG)
                    .settingsRow(SettingsKeys.language(SettingsKeys.LANG_REMOVE, code))
                    .clickable(enabled = !onlyOne, role = Role.Button) { confirmRemove = true },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.lang_remove, languageName(code)),
                    style = MaterialTheme.typography.labelLarge,
                    color = danger,
                )
            }
            if (onlyOne) Helper(stringResource(R.string.settings_languages_last))
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.lang_remove_title, languageName(code))) },
            text = { Text(stringResource(R.string.lang_remove_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    onRemove()
                }) { Text(stringResource(R.string.lang_remove_confirm), color = ZekeyTheme.colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.pd_cancel)) } },
        )
    }
}

/** One typing mode as a selectable card: name (Recommended on Phonetic), what it does, and a real example. */
@Composable
private fun ModeCard(card: TypingModeCard, selected: Boolean, onSelect: () -> Unit) {
    val colors = ZekeyTheme.colors
    val title = when (card) {
        TypingModeCard.PHONETIC -> stringResource(ImeR.string.lang_mode_phonetic)
        TypingModeCard.TWO_KEY -> stringResource(ImeR.string.layout_fidel_two_key)
        TypingModeCard.LONG_PRESS -> stringResource(ImeR.string.layout_fidel_long_press)
        TypingModeCard.ABC -> "ABC"
    }
    val description = stringResource(
        when (card) {
            TypingModeCard.PHONETIC -> R.string.lang_card_phonetic
            TypingModeCard.TWO_KEY -> R.string.lang_card_two_key
            TypingModeCard.LONG_PRESS -> R.string.lang_card_long_press
            TypingModeCard.ABC -> ImeR.string.lang_desc_abc // the keyboard sheet's own line
        },
    )
    val example = when (card) {
        TypingModeCard.PHONETIC -> inputModeExample(InputModeChoice(LayoutKind.PHONETIC))
        TypingModeCard.TWO_KEY -> layoutPreview(KeyLayoutChoice.Fidel(FidelVariant.TWO_KEY))
        TypingModeCard.LONG_PRESS -> layoutPreview(KeyLayoutChoice.Fidel(FidelVariant.LONG_PRESS))
        TypingModeCard.ABC -> null
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.accentSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.borderSubtle),
    ) {
        Row(
            Modifier
                .testTag(modeCardTag(card))
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = 64.dp)
                .padding(ZekeySpacing.s16),
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4)) {
                Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f, fill = false))
                    if (card == TypingModeCard.PHONETIC) ZekeyBadge(ZekeyBadgeKind.Recommended)
                }
                Text(description, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                if (example != null) {
                    Text(
                        example,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                        modifier = Modifier
                            .padding(top = ZekeySpacing.s4)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(if (selected) colors.surfaceRaised else colors.surfaceMuted)
                            .padding(horizontal = ZekeySpacing.s8, vertical = ZekeySpacing.s4),
                    )
                }
            }
        }
    }
}
