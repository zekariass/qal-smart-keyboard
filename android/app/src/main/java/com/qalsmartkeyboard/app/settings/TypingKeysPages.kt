package com.qalsmartkeyboard.app.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.components.SegmentedControl
import com.qalsmartkeyboard.app.ui.components.SliderCard
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.LanguageRules
import com.qalsmartkeyboard.ime.LanguageCatalog
import com.qalsmartkeyboard.ime.KeyboardShapes
import com.qalsmartkeyboard.ime.KeyboardShapes.Companion.shape
import com.qalsmartkeyboard.ime.KeyboardShapes.Companion.withShape
import com.qalsmartkeyboard.ime.OneHandedSide
import com.qalsmartkeyboard.ime.R as ImeR
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import kotlin.math.roundToInt

const val KEYS_PREVIEW_TAG = "keys_preview"
const val KEYS_MODE_ROW_TAG = "keys_mode_row"
const val KEYS_MODE_CHOICE_TAG = "keys_mode_choice"

fun suggestionsRowTag(code: String) = "typing_suggestions_$code"

fun autocorrectRowTag(code: String) = "typing_autocorrect_$code"

fun suggestionsOnlyRowTag(code: String) = "typing_suggestions_only_$code"

/** What the "Keys & layout" page shows about the key height: the word, and the size of the drawn keys. */
object KeyHeight {
    enum class Band { SHORT, MEDIUM, TALL }

    /** The word for [percent]: the range split in three, the default (100) in the middle. */
    fun band(percent: Int): Band = when {
        percent < 94 -> Band.SHORT
        percent > 116 -> Band.TALL
        else -> Band.MEDIUM
    }

    /** Height (dp) of a key in the live preview at the default height: the real keyboard's 48 dp, drawn smaller to fit the page. */
    const val PREVIEW_KEY_DP = 38f

    /** Height (dp) of a preview key at [percent] of the default height (clamped to the setting's range, as the keyboard does). */
    fun previewKeyDp(percent: Int): Float =
        PREVIEW_KEY_DP * percent.coerceIn(KeyboardSettings.KEY_HEIGHT_MIN, KeyboardSettings.KEY_HEIGHT_MAX) / 100f
}

/** Which typing settings a language has, as the "Typing & autocorrect" page needs them. */
object TypingSettings {
    /** Languages with autocorrect of their own: a setting each (ADR 0039). */
    val AUTOCORRECT_LANGUAGES = listOf("en", "om")

    /** Languages that only suggest (the keyboard never autocorrects them): Amharic and Tigrinya, whose phonetic mode suggests. */
    val SUGGESTION_ONLY_LANGUAGES = listOf("am", "ti")

    /**
     * The enabled languages whose suggestion strip the user can switch: phonetic Amharic and Tigrinya (candidates), and the
     * languages that suggest words while typing (Afaan Oromoo, English, Arabic). The same switch as on the language page.
     */
    fun suggestionLanguages(settings: KeyboardSettings): List<String> = settings.enabledLanguages.filter { code ->
        LanguageCatalog.isEthiopic(code) || LanguageRules.hasWordSuggestions(code)
    }

    fun withSuggestions(settings: KeyboardSettings, code: String, on: Boolean): KeyboardSettings =
        settings.copy(languages = settings.languages.map { if (it.languageCode == code) it.copy(showTransliterationCandidates = on) else it })

    /** The setting behind autocorrect for [code] (English or Afaan Oromoo). */
    fun autocorrect(settings: KeyboardSettings, code: String): Boolean = if (code == "en") settings.autocorrectEnglish else settings.autocorrectOromo

    fun withAutocorrect(settings: KeyboardSettings, code: String, on: Boolean): KeyboardSettings =
        if (code == "en") settings.copy(autocorrectEnglish = on) else settings.copy(autocorrectOromo = on)
}

/**
 * "Typing & autocorrect" (U3.5, Figma `30:1066`). SUGGESTIONS: the suggestion strip per language (the language page's switch),
 * next-word prediction and learning. AUTOCORRECT: English and Afaan Oromoo have a switch; Amharic and Tigrinya say plainly that
 * they work through suggestions. A note and a button lead to the personal dictionary.
 */
@Composable
fun TypingPage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onUpdate: SettingsUpdate,
    onOpenDictionary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsPageFrame(stringResource(R.string.settings_typing_title), onBack, modifier) {
        val suggest = TypingSettings.suggestionLanguages(settings)
        GroupedCard(header = stringResource(R.string.typing_suggestions_header)) {
            suggest.forEach { code ->
                ListRow(
                    modifier = Modifier.testTag(suggestionsRowTag(code)).settingsRow(SettingsKeys.language(SettingsKeys.LANG_SUGGESTIONS, code)),
                    title = nativeLanguageName(code),
                    subtitle = stringResource(R.string.typing_suggestions_row_summary),
                    trailing = ListRowTrailing.Toggle(
                        settings.language(code)?.showTransliterationCandidates ?: true,
                        { on -> onUpdate { TypingSettings.withSuggestions(it, code, on) } },
                    ),
                    showDivider = true,
                )
            }
            ListRow(
                modifier = Modifier.settingsRow(SettingsKeys.TYPING_NEXT_WORD),
                title = stringResource(R.string.settings_next_word),
                subtitle = stringResource(R.string.settings_next_word_summary),
                trailing = ListRowTrailing.Toggle(settings.nextWordPredictions, { on -> onUpdate { it.copy(nextWordPredictions = on) } }),
                showDivider = true,
            )
            ListRow(
                modifier = Modifier.settingsRow(SettingsKeys.TYPING_LEARN_WORDS),
                title = stringResource(R.string.settings_learn_words),
                subtitle = stringResource(R.string.settings_learn_words_summary),
                trailing = ListRowTrailing.Toggle(settings.learnWords, { on -> onUpdate { it.copy(learnWords = on) } }),
            )
        }

        val notes = TypingSettings.SUGGESTION_ONLY_LANGUAGES.filter { it in settings.enabledLanguages }
        GroupedCard(header = stringResource(R.string.typing_autocorrect_header)) {
            TypingSettings.AUTOCORRECT_LANGUAGES.forEachIndexed { i, code ->
                ListRow(
                    modifier = Modifier.testTag(autocorrectRowTag(code)).settingsRow(SettingsKeys.language(SettingsKeys.LANG_AUTOCORRECT, code)),
                    title = nativeLanguageName(code),
                    subtitle = stringResource(if (code == "om") R.string.typing_autocorrect_om_summary else R.string.typing_autocorrect_row_summary),
                    trailing = ListRowTrailing.Toggle(
                        TypingSettings.autocorrect(settings, code),
                        { on -> onUpdate { TypingSettings.withAutocorrect(it, code, on) } },
                    ),
                    showDivider = i < TypingSettings.AUTOCORRECT_LANGUAGES.lastIndex || notes.isNotEmpty(),
                )
            }
            notes.forEachIndexed { i, code ->
                ListRow(
                    modifier = Modifier.testTag(suggestionsOnlyRowTag(code)).settingsRow(SettingsKeys.language(SettingsKeys.LANG_AUTOCORRECT_NOTE, code)),
                    title = nativeLanguageName(code),
                    subtitle = stringResource(R.string.typing_uses_suggestions),
                    showDivider = i < notes.lastIndex,
                )
            }
        }

        InfoNote(stringResource(R.string.typing_learned_note))
        ZekeyButton(
            text = stringResource(R.string.typing_open_dictionary),
            onClick = onOpenDictionary,
            variant = ZekeyButtonVariant.Secondary,
            leadingIcon = painterResource(ImeR.drawable.zk_ic_book),
            modifier = Modifier.fillMaxWidth().settingsRow(SettingsKeys.HUB_DICTIONARY),
        )
    }
}

/** A quiet information card: an info icon and a line, on the soft accent. */
@Composable
private fun InfoNote(text: String) {
    val colors = ZekeyTheme.colors
    Surface(shape = MaterialTheme.shapes.medium, color = colors.accentSoft, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(ZekeySpacing.s16).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(painterResource(ImeR.drawable.zk_ic_info), contentDescription = null, tint = colors.accentOnSoft, modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.accentOnSoft)
        }
    }
}

/**
 * "Keys & layout" (U3.5, Figma `30:1193`): the key-height slider, number row, key preview, the keyboard mode and haptics,
 * with a live preview of the keyboard pinned under the page. The slider moves freely (the preview follows at once) and
 * saves when let go, so a drag is one write and one sync. Keyboard mode (U2.9): Full width, One-handed or Floating for the
 * orientation the phone is held in now, the same setting the keyboard's Layout panel and one-handed rail write (each
 * orientation keeps its own; one-handed docks to the side last used there, right at first). U5.5: a tablet held sideways also
 * offers Split, its default there; held upright a tablet says Split is used in landscape. The preview follows the mode.
 *
 * Left out because no such setting exists: "Sound on keypress" (the keyboard has no key sound).
 */
@Composable
fun KeysLayoutPage(
    settings: KeyboardSettings,
    onBack: () -> Unit,
    onUpdate: SettingsUpdate,
    modifier: Modifier = Modifier,
) {
    var height by remember(settings.keyHeightPercent) { mutableFloatStateOf(settings.keyHeightPercent.toFloat()) }
    val percent = height.roundToInt()
    val band = when (KeyHeight.band(percent)) {
        KeyHeight.Band.SHORT -> stringResource(R.string.keys_height_short)
        KeyHeight.Band.MEDIUM -> stringResource(R.string.keys_height_medium)
        KeyHeight.Band.TALL -> stringResource(R.string.keys_height_tall)
    }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    // U5.5: Split exists on tablets held sideways (and is their default there); the shape shown is the one the keyboard uses.
    val tablet = KeyboardShapes.isTablet(LocalConfiguration.current.smallestScreenWidthDp)
    val shape = KeyboardShapes.resolve(settings.shape(landscape), landscape, tablet)
    val oneHanded = shape.mode == KeyboardMode.ONE_HANDED
    val floating = shape.mode == KeyboardMode.FLOATING
    SettingsPageFrame(
        stringResource(R.string.settings_keys_title), onBack, modifier,
        bottom = {
            KeyboardPreview(
                percent,
                spaceLabel = nativeLanguageName(settings.enabledLanguages.firstOrNull() ?: "en"),
                oneHandedSide = shape.side.takeIf { oneHanded },
                floating = floating,
                split = shape.isSplit,
            )
        },
    ) {
        SliderCard(
            modifier = Modifier.settingsRow(SettingsKeys.KEYS_HEIGHT),
            title = stringResource(R.string.keys_height_title),
            valueLabel = stringResource(R.string.keys_height_value, band, percent),
            value = height,
            onValueChange = { height = it },
            onValueChangeFinished = { val v = height.roundToInt(); onUpdate { it.copy(keyHeightPercent = v) } },
            valueRange = KeyboardSettings.KEY_HEIGHT_MIN.toFloat()..KeyboardSettings.KEY_HEIGHT_MAX.toFloat(),
            scaleLabels = listOf(
                stringResource(R.string.keys_height_short),
                stringResource(R.string.keys_height_medium),
                stringResource(R.string.keys_height_tall),
            ),
        )
        GroupedCard {
            ListRow(
                modifier = Modifier.settingsRow(SettingsKeys.KEYS_NUMBER_ROW),
                title = stringResource(R.string.settings_number_row),
                subtitle = stringResource(R.string.settings_number_row_summary),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_layout),
                trailing = ListRowTrailing.Toggle(settings.numberRow, { on -> onUpdate { it.copy(numberRow = on) } }),
                showDivider = true,
            )
            ListRow(
                modifier = Modifier.settingsRow(SettingsKeys.KEYS_KEY_PREVIEW),
                title = stringResource(R.string.settings_key_preview),
                subtitle = stringResource(R.string.keys_key_preview_summary),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_keyboard),
                trailing = ListRowTrailing.Toggle(settings.keyPreviewEnabled, { on -> onUpdate { it.copy(keyPreviewEnabled = on) } }),
                showDivider = true,
            )
            ListRow(
                title = stringResource(R.string.keys_mode_title),
                subtitle = stringResource(if (landscape) R.string.keys_mode_note_landscape else R.string.keys_mode_note_portrait),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_maximize),
                modifier = Modifier.testTag(KEYS_MODE_ROW_TAG).settingsRow(SettingsKeys.KEYS_MODE),
            )
            Column(Modifier.padding(start = ZekeySpacing.s16, end = ZekeySpacing.s16, bottom = ZekeySpacing.s12)) {
                // The choices in the order of the keyboard's Layout panel; Split where it exists (a tablet held sideways).
                val choices = KeyboardShapes.BUILT.filter { KeyboardShapes.isAvailable(it, landscape, tablet) }
                SegmentedControl(
                    options = choices.map { stringResource(modeName(it)) },
                    selectedIndex = choices.indexOf(shape.mode).coerceAtLeast(0),
                    onSelect = { i ->
                        val mode = choices[i]
                        if (mode != shape.mode) onUpdate { it.withShape(landscape, it.shape(landscape).copy(mode = mode, auto = false)) }
                    },
                    modifier = Modifier.testTag(KEYS_MODE_CHOICE_TAG),
                )
                if (tablet) {
                    Text(
                        stringResource(if (landscape) R.string.keys_mode_split_landscape else R.string.keys_mode_split_portrait),
                        style = MaterialTheme.typography.bodySmall,
                        color = ZekeyTheme.colors.textTertiary,
                        modifier = Modifier.padding(top = ZekeySpacing.s8),
                    )
                }
            }
        }
        GroupedCard {
            ListRow(
                modifier = Modifier.settingsRow(SettingsKeys.KEYS_HAPTICS),
                title = stringResource(R.string.settings_haptics),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_hand),
                trailing = ListRowTrailing.Toggle(settings.hapticsEnabled, { on -> onUpdate { it.copy(hapticsEnabled = on) } }),
            )
        }
    }
}

private val PreviewGap = 6.dp

/**
 * A drawing of a few keyboard rows in the app's theme colours (not the keyboard's own view): letters, shift and Backspace,
 * the bottom row with a space bar and the accent Enter. The keys are [KeyHeight.previewKeyDp] tall for [heightPercent], so
 * it follows the slider while it is dragged. With [oneHandedSide] the rows take the keyboard's one-handed share of the width
 * (346 of 410) on that side and the rail's two round buttons stand in the rest. With [floating] (U2.10) the rows sit in a
 * centred rounded card of the keyboard's floating share of the width, a little shorter, with the drag handle's pill below.
 * One TalkBack node that says the key height; the keys are not separate stops.
 */
@Composable
fun KeyboardPreview(
    heightPercent: Int,
    spaceLabel: String,
    modifier: Modifier = Modifier,
    oneHandedSide: OneHandedSide? = null,
    floating: Boolean = false,
    split: Boolean = false,
) {
    val colors = ZekeyTheme.colors
    val keyHeight = KeyHeight.previewKeyDp(heightPercent).dp
    val description = when {
        split -> stringResource(R.string.keys_preview_description_split, heightPercent)
        floating -> stringResource(R.string.keys_preview_description_floating, heightPercent)
        oneHandedSide == null -> stringResource(R.string.keys_preview_description, heightPercent)
        else -> stringResource(R.string.keys_preview_description_one_handed, heightPercent)
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.surfaceMuted)
            .padding(horizontal = ZekeySpacing.s4, vertical = ZekeySpacing.s8)
            .clearAndSetSemantics {
                testTag = KEYS_PREVIEW_TAG
                contentDescription = description
            },
        verticalArrangement = Arrangement.spacedBy(PreviewGap),
    ) {
        Text(
            stringResource(R.string.keys_preview_header).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
            modifier = Modifier.padding(horizontal = ZekeySpacing.s12),
        )
        // The key rows are a picture of the keyboard, which is never mirrored (ADR 0032, Arabic).
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        if (split) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(PREVIEW_SPLIT_HALF), verticalArrangement = Arrangement.spacedBy(PreviewGap)) { PreviewHalf(keyHeight, spaceLabel, left = true) }
                Spacer(Modifier.weight(1f - 2 * PREVIEW_SPLIT_HALF))
                Column(Modifier.weight(PREVIEW_SPLIT_HALF), verticalArrangement = Arrangement.spacedBy(PreviewGap)) { PreviewHalf(keyHeight, spaceLabel, left = false) }
            }
        } else if (floating) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier
                        .fillMaxWidth(PREVIEW_FLOATING_SHARE)
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.borderDefault.copy(alpha = 0.35f))
                        .padding(start = ZekeySpacing.s4, end = ZekeySpacing.s4, top = ZekeySpacing.s8, bottom = ZekeySpacing.s4),
                    verticalArrangement = Arrangement.spacedBy(PreviewGap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PreviewKeys(keyHeight * PREVIEW_FLOATING_ROWS, spaceLabel)
                    Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(50)).background(colors.textTertiary))
                }
            }
        } else if (oneHandedSide == null) {
            PreviewKeys(keyHeight, spaceLabel)
        } else {
            Row(Modifier.fillMaxWidth()) {
                if (oneHandedSide == OneHandedSide.RIGHT) PreviewRail(keyHeight)
                Column(Modifier.weight(PREVIEW_KEYS_WEIGHT), verticalArrangement = Arrangement.spacedBy(PreviewGap)) { PreviewKeys(keyHeight, spaceLabel) }
                if (oneHandedSide == OneHandedSide.LEFT) PreviewRail(keyHeight)
            }
        }
        }
    }
}

/** The preview's four key rows. */
@Composable
private fun PreviewKeys(keyHeight: Dp, spaceLabel: String) {
    PreviewRow(keyHeight) { "qwertyuiop".forEach { LetterKey(it.toString()) } }
    PreviewRow(keyHeight, Modifier.padding(horizontal = ZekeySpacing.s16)) { "asdfghjkl".forEach { LetterKey(it.toString()) } }
    PreviewRow(keyHeight) {
        IconKey(ImeR.drawable.zk_ic_shift, special = true, weight = 1.5f)
        "zxcvbnm".forEach { LetterKey(it.toString()) }
        IconKey(ImeR.drawable.zk_ic_backspace, special = true, weight = 1.5f)
    }
    PreviewRow(keyHeight) {
        TextKey("?123", special = true, weight = 1.5f)
        LetterKey(",")
        IconKey(ImeR.drawable.zk_ic_globe, special = true, weight = 1.2f)
        TextKey(spaceLabel, weight = 4.5f, small = true)
        LetterKey(".")
        IconKey(ImeR.drawable.zk_ic_enter, accent = true, weight = 1.5f)
    }
}

/** One half of the split keyboard in the preview (as the keyboard cuts QWERTY): space in both, function keys at the outer ends. */
@Composable
private fun PreviewHalf(keyHeight: Dp, spaceLabel: String, left: Boolean) {
    if (left) {
        PreviewRow(keyHeight) { "qwert".forEach { LetterKey(it.toString()) } }
        PreviewRow(keyHeight) { "asdfg".forEach { LetterKey(it.toString()) } }
        PreviewRow(keyHeight) {
            IconKey(ImeR.drawable.zk_ic_shift, special = true, weight = 1.5f)
            "zxcv".forEach { LetterKey(it.toString()) }
        }
        PreviewRow(keyHeight) {
            TextKey("?123", special = true, weight = 1.5f)
            IconKey(ImeR.drawable.zk_ic_globe, special = true, weight = 1.2f)
            TextKey(spaceLabel, weight = 2.8f, small = true)
        }
    } else {
        PreviewRow(keyHeight) { "yuiop".forEach { LetterKey(it.toString()) } }
        PreviewRow(keyHeight) {
            Spacer(Modifier.weight(1f))
            "hjkl".forEach { LetterKey(it.toString()) }
        }
        PreviewRow(keyHeight) {
            "bnm".forEach { LetterKey(it.toString()) }
            IconKey(ImeR.drawable.zk_ic_backspace, special = true, weight = 1.5f)
            Spacer(Modifier.weight(0.5f))
        }
        PreviewRow(keyHeight) {
            TextKey("", weight = 2.5f, small = true)
            LetterKey(".")
            IconKey(ImeR.drawable.zk_ic_enter, accent = true, weight = 1.5f)
        }
    }
}

/** The one-handed rail in the preview: the keyboard's remaining share of the width with its two round buttons. */
@Composable
private fun RowScope.PreviewRail(keyHeight: Dp) {
    val colors = ZekeyTheme.colors
    Column(
        Modifier.weight(PREVIEW_RAIL_WEIGHT).height(keyHeight * 4 + PreviewGap * 3),
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (icon in listOf(ImeR.drawable.zk_ic_move_x, ImeR.drawable.zk_ic_maximize)) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, tint = colors.iconDefault, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Each half of the split preview takes this share of the width; the middle is empty, as on the tablet. */
private const val PREVIEW_SPLIT_HALF = 0.4f

/** The floating keyboard's card in the preview: its share of the width and its shorter rows (as `FloatingGeometry`). */
private const val PREVIEW_FLOATING_SHARE = 0.8f
private const val PREVIEW_FLOATING_ROWS = 0.85f

/** The mode control's word for [m]. */
private fun modeName(m: KeyboardMode): Int = when (m) {
    KeyboardMode.FULL -> R.string.keys_mode_full
    KeyboardMode.ONE_HANDED -> R.string.keys_mode_one_handed
    KeyboardMode.FLOATING -> R.string.keys_mode_floating
    KeyboardMode.SPLIT -> R.string.keys_mode_split
}

/** The one-handed keyboard's keys and rail, as in the keyboard (Figma `20:1484`: 346 and 64 of 410 dp). */
private const val PREVIEW_KEYS_WEIGHT = 346f
private const val PREVIEW_RAIL_WEIGHT = 64f

@Composable
private fun PreviewRow(keyHeight: Dp, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().height(keyHeight), horizontalArrangement = Arrangement.spacedBy(PreviewGap), content = content)
}

@Composable
private fun RowScope.KeyBox(weight: Float, special: Boolean, accent: Boolean, content: @Composable () -> Unit) {
    val colors = ZekeyTheme.colors
    Box(
        Modifier
            .weight(weight)
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    accent -> colors.accent
                    special -> colors.borderDefault
                    else -> MaterialTheme.colorScheme.surface
                },
            ),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun RowScope.LetterKey(label: String) = TextKey(label)

@Composable
private fun RowScope.TextKey(label: String, special: Boolean = false, weight: Float = 1f, small: Boolean = false) {
    val colors = ZekeyTheme.colors
    KeyBox(weight, special, accent = false) {
        // The preview is a picture of the keyboard (hidden from TalkBack): its key labels keep their size at large font sizes (U5.7).
        val density = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1f)) {
            Text(
                label,
                style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                color = if (small) colors.textTertiary else colors.textPrimary,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RowScope.IconKey(@DrawableRes icon: Int, special: Boolean = false, accent: Boolean = false, weight: Float = 1f) {
    val colors = ZekeyTheme.colors
    KeyBox(weight, special, accent) {
        Icon(painterResource(icon), contentDescription = null, tint = if (accent) colors.textOnAccent else colors.iconDefault, modifier = Modifier.size(18.dp))
    }
}
