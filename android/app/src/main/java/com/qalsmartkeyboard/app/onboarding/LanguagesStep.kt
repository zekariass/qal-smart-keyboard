package com.qalsmartkeyboard.app.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.languageName
import com.qalsmartkeyboard.app.settings.LanguageDefaultBadge
import com.qalsmartkeyboard.app.settings.languageLine
import com.qalsmartkeyboard.app.settings.layoutLabel
import com.qalsmartkeyboard.app.settings.nativeLanguageName
import com.qalsmartkeyboard.app.ui.components.ReorderHandle
import com.qalsmartkeyboard.app.ui.components.ReorderState
import com.qalsmartkeyboard.app.ui.components.rememberReorderState
import com.qalsmartkeyboard.app.ui.components.reorderRowModifier
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.ime.LatinLayout
import com.qalsmartkeyboard.ime.R as ImeR

fun onbLanguageRowTag(code: String) = "onb_lang_$code"
const val ONB_DEFAULT_BADGE_TAG = "onb_lang_default_badge"
fun onbLanguageHandleTag(code: String) = "onb_lang_handle_$code"

private val LanguageRowSpacing = ZekeySpacing.s12

/**
 * Step 2 of 3, "Your languages" (Figma O3): every language as a row; the checked ones get the accent outline and a drag
 * handle, and the first checked one carries the Default badge (the keyboard opens in it). Nothing is saved until
 * Continue (see [OnboardingModel.next]); the same choice lives in Settings > Languages.
 */
@Composable
internal fun LanguagesStep(draft: LanguageDraft, onEdit: ((LanguageDraft) -> LanguageDraft) -> Unit) {
    val colors = ZekeyTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
            Text(
                stringResource(R.string.onb_lang_title),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.onb_lang_body), style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
        }

        // Keep the underlying order stable while dragging, then commit the final position atomically.
        val reorder = rememberReorderState(LanguageRowSpacing, draft.order.size) { code, target -> onEdit { d -> d.moveTo(code, target) } }

        Column(verticalArrangement = Arrangement.spacedBy(LanguageRowSpacing)) {
            draft.order.forEachIndexed { index, code ->
                key(code) {
                    val selected = code in draft.enabled
                    LanguageRow(
                        code = code,
                        mode = draft.modes[code],
                        selected = selected,
                        // The last checked language stays checked: the keyboard needs one.
                        selectionEnabled = !(selected && draft.enabled.size <= 1),
                        primary = code == draft.primary,
                        canMoveUp = index > 0,
                        canMoveDown = index < draft.order.lastIndex,
                        reorder = reorder,
                        index = index,
                        onToggle = { onEdit { d -> d.toggle(code) } },
                        onMove = { delta -> onEdit { d -> d.move(code, delta) } },
                    )
                }
            }
        }
        Text(stringResource(R.string.onb_lang_footer), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
    }
}

@Composable
private fun LanguageRow(
    code: String,
    mode: InputMode?,
    selected: Boolean,
    selectionEnabled: Boolean,
    primary: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    reorder: ReorderState,
    index: Int,
    onToggle: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val colors = ZekeyTheme.colors
    val native = nativeLanguageName(code)
    val uiName = languageName(code)
    val subtitle = languageLine(native, uiName, mode?.let { layoutLabel(code, it, LatinLayout.DEFAULT) })
    val upDescription = stringResource(R.string.onb_lang_up_description, uiName)
    val downDescription = stringResource(R.string.onb_lang_down_description, uiName)
    val dragging = reorder.draggingKey == code
    val borderColor = when {
        dragging || selected -> colors.accent
        else -> colors.borderSubtle
    }

    Surface(
        modifier = Modifier.fillMaxWidth().then(reorderRowModifier(reorder, code, index)),
        shape = MaterialTheme.shapes.large,
        color = if (selected) colors.accentSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
    ) {
        Row(
            Modifier
                .heightIn(min = 64.dp)
                .testTag(onbLanguageRowTag(code))
                .selectable(selected = selected, enabled = selectionEnabled, role = Role.Checkbox, onClick = onToggle)
                .semantics {
                    if (selected) {
                        val up = if (canMoveUp) CustomAccessibilityAction(upDescription) { onMove(-1); true } else null
                        val down = if (canMoveDown) CustomAccessibilityAction(downDescription) { onMove(1); true } else null
                        customActions = listOfNotNull(up, down)
                    }
                }
                .padding(start = ZekeySpacing.s16, end = ZekeySpacing.s4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            CheckCircle(selected, selectionEnabled)
            Column(Modifier.weight(1f).padding(vertical = ZekeySpacing.s12), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                Text(native, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            }
            if (primary) LanguageDefaultBadge(Modifier.testTag(ONB_DEFAULT_BADGE_TAG))
            if (selected) {
                ReorderHandle(reorder, code, index, Modifier.testTag(onbLanguageHandleTag(code)))
            } else {
                Box(Modifier.width(ZekeySpacing.s12))
            }
        }
    }
}

/** The check mark of a chosen language, drawn so the row can be one selectable node. */
@Composable
private fun CheckCircle(selected: Boolean, enabled: Boolean) {
    val colors = ZekeyTheme.colors
    Box(
        Modifier.size(24.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(colors.accent) else Modifier.border(2.dp, colors.borderDefault, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                painterResource(ImeR.drawable.zk_ic_check),
                contentDescription = null,
                tint = colors.textOnAccent.copy(alpha = if (enabled) 1f else 0.7f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
