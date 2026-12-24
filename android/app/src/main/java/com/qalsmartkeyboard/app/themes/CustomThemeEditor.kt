package com.qalsmartkeyboard.app.themes

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.creative.cards.CardImages
import com.qalsmartkeyboard.app.ui.components.SegmentedControl
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBar
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.theme.CustomKeyStyle
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec
import com.qalsmartkeyboard.ime.theme.ThemeBackgrounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val CUSTOM_SAVE_TAG = "custom_save"
internal const val CUSTOM_PHOTO_BUTTON_TAG = "custom_photo_button"
internal const val CUSTOM_PREVIEW_TAG = "custom_preview"

/** Which of the editor's three background kinds is chosen. */
enum class BackgroundMode { COLOR, GRADIENT, PHOTO }

/** The color the picker dialog is editing. */
internal enum class CustomColorRole { BACKGROUND, GRADIENT_TOP, GRADIENT_BOTTOM, KEY }

/** Quick picks: solid backgrounds, gradients (top, bottom), and key colors. */
internal val BACKGROUND_PRESETS = listOf(0xFF1A2B4A, 0xFF111114, 0xFFFFFFFF, 0xFFF3EBDD, 0xFF3B1E5E, 0xFF0E5A45, 0xFFB3261E).map { it.toInt() }
internal val GRADIENT_PRESETS = listOf(
    0xFF3B1E5E to 0xFFC2477A, 0xFF1E3A8A to 0xFF0EA5A5, 0xFFFF7B54 to 0xFFFFB38A, 0xFF0F1A2E to 0xFF1F4A5C,
    0xFFF5C26B to 0xFFFF9E80, 0xFFBBD7FF to 0xFF8FB8F5, 0xFF1D5C63 to 0xFF7AA974,
).map { it.first.toInt() to it.second.toInt() }
internal val KEY_PRESETS = listOf(0xFFF4F4F8, 0xFFFFFFFF, 0xFF1E1F24, 0xFFFFC46B, 0xFF7C5CF0, 0xFF0E7C54, 0xFFE5A100).map { it.toInt() }

/**
 * Everything the editor lets the user change, kept per background kind so switching tabs never loses the other kinds' choices.
 * [photoId] is the processed picture of the Photo tab (0 = none chosen yet); [photoTop] and [photoBottom] are its average colors.
 */
internal data class EditorDraft(
    val mode: BackgroundMode,
    val solid: Int,
    val gradientTop: Int,
    val gradientBottom: Int,
    val photoId: Int,
    val photoTop: Int,
    val photoBottom: Int,
    val key: Int,
    val style: CustomKeyStyle,
    /** Not on the screen (the frame has three steps): carried through so the Enter key keeps its color. */
    val accent: Int,
) {
    /** The spec this draft saves. */
    fun toSpec(): CustomThemeSpec = when (mode) {
        BackgroundMode.COLOR -> CustomThemeSpec(solid, solid, key, accent, style)
        BackgroundMode.GRADIENT -> CustomThemeSpec(gradientTop, gradientBottom, key, accent, style)
        BackgroundMode.PHOTO -> CustomThemeSpec(photoTop, photoBottom, key, accent, style, photoId)
    }

    /** The Photo tab needs its picture before anything can be saved. */
    val complete: Boolean get() = mode != BackgroundMode.PHOTO || photoId != 0

    companion object {
        fun from(spec: CustomThemeSpec): EditorDraft {
            val gradientBottom = if (spec.isGradient) spec.bgBottom else darken(spec.bgTop, 0.28f)
            return if (spec.hasPhoto) {
                EditorDraft(BackgroundMode.PHOTO, spec.bgTop, spec.bgTop, gradientBottom, spec.photoId, spec.bgTop, spec.bgBottom, spec.key, spec.keyStyle, spec.accent)
            } else {
                EditorDraft(
                    if (spec.isGradient) BackgroundMode.GRADIENT else BackgroundMode.COLOR,
                    spec.bgTop, spec.bgTop, gradientBottom, 0, spec.bgTop, spec.bgBottom, spec.key, spec.keyStyle, spec.accent,
                )
            }
        }

        val Saver: Saver<EditorDraft, List<Int>> = Saver(
            save = { listOf(it.mode.ordinal, it.solid, it.gradientTop, it.gradientBottom, it.photoId, it.photoTop, it.photoBottom, it.key, it.style.code, it.accent) },
            restore = {
                EditorDraft(BackgroundMode.entries[it[0]], it[1], it[2], it[3], it[4], it[5], it[6], it[7], CustomKeyStyle.fromCode(it[8]), it[9])
            },
        )
    }
}

/** [color] blended toward black by [t]: the gradient's second stop starts as a deeper shade of the first. */
internal fun darken(color: Int, t: Float): Int {
    fun ch(shift: Int): Int {
        val c = (color shr shift) and 0xFF
        return (c * (1f - t)).toInt().coerceIn(0, 255)
    }
    return 0xFF000000.toInt() or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/**
 * The custom theme editor (Figma `31:1318`): the live preview pinned at the top while three steps change it — background (a
 * color, a gradient or your photo), key color and key style. Text colors are derived for contrast by [CustomTheme.build],
 * so there is nothing to pick for them. A photo goes through the system photo picker (no permission) and then the
 * crop-and-dim step, so the keys stay readable on it.
 *
 * Nothing is stored while editing. [onApply] hands the finished spec to the host, which pays the ad (the button says so when
 * [costsAd] is true for the draft: it is the host's rule, one ad per change and none with Premium) and writes the spec and the
 * picture only once the reward is verified. [status] is the ad flow's line (loading, no ad, closed early).
 */
@Composable
internal fun CustomThemeEditor(
    initialSpec: CustomThemeSpec,
    onApply: (CustomThemeSpec) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A rewarded ad for the apply is loading, playing or verifying: the button waits for it. */
    applyBusy: Boolean = false,
    /** What the ad flow says now (loading, no ad available, closed early), or none. */
    status: SheetStatus? = null,
    /** Whether saving this design costs an ad now (the button shows "1 ad"); false for Premium or an unchanged design. */
    costsAd: (CustomThemeSpec) -> Boolean = { true },
    photos: CustomThemePhotoFiles? = null,
    /** The draft picture of a design whose ad is being verified: choosing another photo must not delete it. */
    keepPhotoId: Int = 0,
) {
    val context = LocalContext.current
    val photoFiles = photos ?: remember { CustomThemePhotoFiles.of(context) }
    var draft by rememberSaveable(stateSaver = EditorDraft.Saver) { mutableStateOf(EditorDraft.from(initialSpec)) }
    var pickerFor by remember { mutableStateOf<CustomColorRole?>(null) }
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    var photoFailed by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = ZekeyTheme.colors

    // While the apply is busy (the ad is loading, playing or verifying) the design on screen is the one being paid for:
    // nothing on it changes until that ends, so the reward applies exactly what was shown.
    val editable = !applyBusy
    val spec = draft.toSpec()
    val theme = remember(spec) { CustomTheme.build(spec) }
    val previewPhoto by produceState<ImageBitmap?>(null, draft.mode, draft.photoId) {
        value = if (draft.mode == BackgroundMode.PHOTO) {
            withContext(Dispatchers.IO) { photoFiles.find(draft.photoId)?.let { ThemeBackgrounds.decode(it)?.asImageBitmap() } }
        } else {
            null
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bitmap = withContext(Dispatchers.IO) { CardImages.loadPhoto(context.contentResolver, uri) }
                photoFailed = bitmap == null
                if (bitmap != null) cropSource = bitmap
            }
        }
    }

    pickerFor?.let { role ->
        ColorPickerDialog(
            initialColor = when (role) {
                CustomColorRole.BACKGROUND -> draft.solid
                CustomColorRole.GRADIENT_TOP -> draft.gradientTop
                CustomColorRole.GRADIENT_BOTTOM -> draft.gradientBottom
                CustomColorRole.KEY -> draft.key
            },
            title = stringResource(roleTitle(role)),
            onDismiss = { pickerFor = null },
            onConfirm = { color ->
                draft = when (role) {
                    CustomColorRole.BACKGROUND -> draft.copy(solid = color)
                    CustomColorRole.GRADIENT_TOP -> draft.copy(gradientTop = color)
                    CustomColorRole.GRADIENT_BOTTOM -> draft.copy(gradientBottom = color)
                    CustomColorRole.KEY -> draft.copy(key = color)
                }
                pickerFor = null
            },
        )
    }

    cropSource?.let { source ->
        PhotoCropDialog(
            photo = source,
            onCancel = { cropSource = null },
            onConfirm = { crop, dim ->
                cropSource = null
                working = true
                scope.launch {
                    val made = withContext(Dispatchers.IO) {
                        val out = ThemePhotos.render(source, crop, dim)
                        val (top, bottom) = ThemePhotos.averageColors(out)
                        val id = photoFiles.saveDraft(out, keep = keepPhotoId)
                        out.recycle()
                        Triple(id, top, bottom)
                    }
                    draft = draft.copy(mode = BackgroundMode.PHOTO, photoId = made.first, photoTop = made.second, photoBottom = made.third)
                    working = false
                }
            },
        )
    }

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        ZekeyAppBar(title = stringResource(R.string.custom_editor_title), onBack = onBack)
        // Pinned: the preview never scrolls away while the controls below change it.
        KeyboardThemePreview(
            theme,
            Modifier.padding(horizontal = ZekeySpacing.s16).fillMaxWidth().clip(RoundedCornerShape(20.dp)).testTag(CUSTOM_PREVIEW_TAG),
            showStrip = false,
            description = stringResource(R.string.custom_preview_description),
            backgroundImage = previewPhoto,
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s12),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            SectionLabel(stringResource(R.string.custom_section_background))
            val modeLabels = listOf(R.string.custom_mode_color, R.string.custom_mode_gradient, R.string.custom_mode_photo).map { stringResource(it) }
            SegmentedControl(
                options = modeLabels,
                selectedIndex = draft.mode.ordinal,
                onSelect = { draft = draft.copy(mode = BackgroundMode.entries[it]) },
                enabled = editable,
            )
            when (draft.mode) {
                BackgroundMode.COLOR -> SwatchRow {
                    BACKGROUND_PRESETS.forEachIndexed { i, c ->
                        Swatch(c, null, draft.solid == c, stringResource(R.string.custom_preset_color, i + 1), editable) { draft = draft.copy(solid = c) }
                    }
                    CustomSwatch(stringResource(R.string.custom_color_background), editable) { pickerFor = CustomColorRole.BACKGROUND }
                }
                BackgroundMode.GRADIENT -> {
                    SwatchRow {
                        GRADIENT_PRESETS.forEachIndexed { i, (top, bottom) ->
                            Swatch(top, bottom, draft.gradientTop == top && draft.gradientBottom == bottom, stringResource(R.string.custom_preset_gradient, i + 1), editable) {
                                draft = draft.copy(gradientTop = top, gradientBottom = bottom)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s16)) {
                        LabeledColor(draft.gradientTop, stringResource(R.string.custom_color_background_top), editable) { pickerFor = CustomColorRole.GRADIENT_TOP }
                        LabeledColor(draft.gradientBottom, stringResource(R.string.custom_color_background_bottom), editable) { pickerFor = CustomColorRole.GRADIENT_BOTTOM }
                    }
                }
                BackgroundMode.PHOTO -> Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                    ZekeyButton(
                        text = stringResource(if (draft.photoId != 0) R.string.custom_photo_change else R.string.custom_photo_choose),
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        modifier = Modifier.fillMaxWidth().testTag(CUSTOM_PHOTO_BUTTON_TAG),
                        variant = ZekeyButtonVariant.Secondary,
                        loading = working,
                        enabled = editable,
                    )
                    Text(
                        stringResource(if (photoFailed) R.string.custom_photo_load_failed else R.string.custom_photo_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (photoFailed) colors.danger else colors.textSecondary,
                        modifier = Modifier.semantics { if (photoFailed) liveRegion = LiveRegionMode.Polite },
                    )
                }
            }

            SectionLabel(stringResource(R.string.custom_section_keys))
            SwatchRow {
                KEY_PRESETS.forEachIndexed { i, c ->
                    Swatch(c, null, draft.key == c, stringResource(R.string.custom_preset_key, i + 1), editable) { draft = draft.copy(key = c) }
                }
                CustomSwatch(stringResource(R.string.custom_color_keys), editable) { pickerFor = CustomColorRole.KEY }
            }

            SectionLabel(stringResource(R.string.custom_section_key_style))
            val styles = CustomKeyStyle.entries
            SegmentedControl(
                options = styles.map { stringResource(styleLabel(it)) },
                selectedIndex = styles.indexOf(draft.style),
                onSelect = { draft = draft.copy(style = styles[it]) },
                enabled = editable,
            )
        }

        // The cost is on the button itself; the ad flow's line sits right above it.
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(ZekeySpacing.s16).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (status != null) {
                Text(
                    stringResource(status.text),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.isError) colors.danger else colors.accentOnSoft,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            val cost = costsAd(spec)
            ZekeyButton(
                text = if (cost) stringResource(R.string.custom_save_apply_cost, stringResource(R.string.zk_badge_one_ad)) else stringResource(R.string.custom_save_apply),
                onClick = { onApply(spec) },
                modifier = Modifier.fillMaxWidth().testTag(CUSTOM_SAVE_TAG),
                loading = applyBusy,
                enabled = draft.complete && !working,
            )
            Text(
                stringResource(R.string.custom_footer_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** How faint a control is drawn while it cannot be used. */
private const val DISABLED_ALPHA = 0.38f

internal fun roleTitle(role: CustomColorRole): Int = when (role) {
    CustomColorRole.BACKGROUND -> R.string.custom_color_background
    CustomColorRole.GRADIENT_TOP -> R.string.custom_color_background_top
    CustomColorRole.GRADIENT_BOTTOM -> R.string.custom_color_background_bottom
    CustomColorRole.KEY -> R.string.custom_color_keys
}

internal fun styleLabel(style: CustomKeyStyle): Int = when (style) {
    CustomKeyStyle.FILLED -> R.string.custom_style_filled
    CustomKeyStyle.OUTLINE -> R.string.custom_style_outline
    CustomKeyStyle.NO_BORDER -> R.string.custom_style_flat
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = ZekeyTheme.colors.textTertiary,
        modifier = Modifier.padding(top = ZekeySpacing.s4).semantics { heading() },
    )
}

@Composable
private fun SwatchRow(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) { content() }
}

/** One quick-pick circle: a color, or a gradient from [color] to [bottom]; a ring marks the one in use. */
@Composable
private fun Swatch(color: Int, bottom: Int?, selected: Boolean, description: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = ZekeyTheme.colors
    Box(
        Modifier
            .size(48.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(42.dp).then(if (selected) Modifier.border(2.dp, colors.accent, CircleShape) else Modifier).padding(4.dp)) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(color), Color(bottom ?: color))))
                    .border(1.dp, colors.borderSubtle, CircleShape),
            )
        }
    }
}

/** The last swatch of a row: opens the color picker. */
@Composable
private fun CustomSwatch(description: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = ZekeyTheme.colors
    Box(
        Modifier
            .size(48.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .selectable(selected = false, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape)
                .background(Brush.sweepGradient((0..6).map { Color(hsvToArgb(it * 60f, 0.85f, 0.95f)) }))
                .border(1.dp, colors.borderSubtle, CircleShape),
        )
    }
}

@Composable
private fun LabeledColor(color: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = ZekeyTheme.colors
    Row(
        Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA).selectable(selected = false, enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description }.padding(vertical = ZekeySpacing.s4),
        horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(Color(color)).border(1.dp, colors.borderDefault, CircleShape))
        Text(description, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
    }
}
