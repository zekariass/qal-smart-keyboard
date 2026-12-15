package com.qalsmartkeyboard.app.themes

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.settings.SettingsScaffold
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec

/** Which of the four user colors the picker dialog is editing. */
internal enum class CustomColorRole { BG_TOP, BG_BOTTOM, KEY, ACCENT }

/**
 * The custom theme editor: a live miniature of the keyboard over the four choices the user owns — the
 * background (solid or a two-stop vertical gradient), the key fill and the accent. Everything else (labels,
 * hints, pressed keys, the strip) is derived for readability, which the note says. [onApply] persists the
 * spec and applies the theme; editing the draft alone never touches the stored settings.
 */
@Composable
fun CustomThemeEditor(
    initialSpec: CustomThemeSpec,
    onApply: (CustomThemeSpec) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A rewarded ad for the apply is loading, playing or verifying: the button waits for it. */
    applyBusy: Boolean = false,
    /** Why the last Apply did not go through (no ad available, the reward failed): a string resource, or none. */
    @StringRes applyNote: Int? = null,
) {
    // The draft is the four colors; it survives rotation as the encoded spec string.
    var encoded by rememberSaveable { mutableStateOf(initialSpec.encode()) }
    val draft = CustomTheme.parse(encoded) ?: initialSpec
    var pickerFor by remember { mutableStateOf<CustomColorRole?>(null) }

    val role = pickerFor
    if (role != null) {
        ColorPickerDialog(
            initialColor = colorOf(draft, role),
            title = stringResource(roleTitle(role)),
            onDismiss = { pickerFor = null },
            onConfirm = { color ->
                encoded = withColor(draft, role, color).encode()
                pickerFor = null
            },
        )
    }

    SettingsScaffold(stringResource(R.string.custom_editor_title), onBack, modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KeyboardThemePreview(
                CustomTheme.build(draft),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
                showStrip = true,
                description = stringResource(R.string.custom_preview_description),
            )

            SectionLabel(stringResource(R.string.custom_section_background))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = !draft.isGradient,
                    onClick = { if (draft.isGradient) encoded = draft.copy(bgBottom = draft.bgTop).encode() },
                    label = { Text(stringResource(R.string.custom_mode_solid)) },
                )
                FilterChip(
                    selected = draft.isGradient,
                    onClick = {
                        if (!draft.isGradient) encoded = draft.copy(bgBottom = darken(draft.bgTop, 0.28f)).encode()
                    },
                    label = { Text(stringResource(R.string.custom_mode_gradient)) },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ColorSwatch(
                    colorOf(draft, CustomColorRole.BG_TOP),
                    stringResource(if (draft.isGradient) R.string.custom_color_background_top else R.string.custom_color_background),
                ) { pickerFor = CustomColorRole.BG_TOP }
                if (draft.isGradient) {
                    ColorSwatch(colorOf(draft, CustomColorRole.BG_BOTTOM), stringResource(R.string.custom_color_background_bottom)) { pickerFor = CustomColorRole.BG_BOTTOM }
                }
            }

            SectionLabel(stringResource(R.string.custom_section_keys))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ColorSwatch(colorOf(draft, CustomColorRole.KEY), stringResource(R.string.custom_color_keys)) { pickerFor = CustomColorRole.KEY }
            }

            SectionLabel(stringResource(R.string.custom_section_accent))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ColorSwatch(colorOf(draft, CustomColorRole.ACCENT), stringResource(R.string.custom_color_accent)) { pickerFor = CustomColorRole.ACCENT }
            }

            Text(
                stringResource(R.string.custom_auto_text_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (applyNote != null) {
                Text(stringResource(applyNote), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { encoded = CustomTheme.DEFAULT_SPEC.encode() }) { Text(stringResource(R.string.custom_reset)) }
                Button(onClick = { onApply(draft) }, enabled = !applyBusy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(if (applyBusy) R.string.rewarded_credits_busy else R.string.themes_apply))
                }
            }
        }
    }
}

internal fun colorOf(spec: CustomThemeSpec, role: CustomColorRole): Int = when (role) {
    CustomColorRole.BG_TOP -> spec.bgTop
    CustomColorRole.BG_BOTTOM -> spec.bgBottom
    CustomColorRole.KEY -> spec.key
    CustomColorRole.ACCENT -> spec.accent
}

internal fun withColor(spec: CustomThemeSpec, role: CustomColorRole, color: Int): CustomThemeSpec = when (role) {
    CustomColorRole.BG_TOP -> {
        // In solid mode the bottom stop follows the top one.
        if (spec.isGradient) spec.copy(bgTop = color) else spec.copy(bgTop = color, bgBottom = color)
    }
    CustomColorRole.BG_BOTTOM -> spec.copy(bgBottom = color)
    CustomColorRole.KEY -> spec.copy(key = color)
    CustomColorRole.ACCENT -> spec.copy(accent = color)
}

internal fun roleTitle(role: CustomColorRole): Int = when (role) {
    CustomColorRole.BG_TOP -> R.string.custom_color_background_top
    CustomColorRole.BG_BOTTOM -> R.string.custom_color_background_bottom
    CustomColorRole.KEY -> R.string.custom_color_keys
    CustomColorRole.ACCENT -> R.string.custom_color_accent
}

/** [color] blended toward black by [t]: the gradient's second stop starts as a deeper shade of the first. */
private fun darken(color: Int, t: Float): Int {
    fun ch(shift: Int): Int {
        val c = (color shr shift) and 0xFF
        return (c * (1f - t)).toInt().coerceIn(0, 255)
    }
    return 0xFF000000.toInt() or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )
}

@Composable
private fun ColorSwatch(color: Int, description: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Color(color))
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.custom_pick_color)) { onClick() }
                .semantics { this.contentDescription = description },
        )
        Text(description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
