package com.qalsmartkeyboard.app.ui.components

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/** What a [ListRow] shows at its end. */
sealed interface ListRowTrailing {
    /** A chevron: the row opens another page. */
    data object Chevron : ListRowTrailing

    /** A switch: the whole row toggles, and is announced as one switch with its state. */
    data class Toggle(val checked: Boolean, val onCheckedChange: (Boolean) -> Unit) : ListRowTrailing

    /** The current value as text, for example the selected language. */
    data class Value(val text: String) : ListRowTrailing

    data object None : ListRowTrailing
}

private val LeadingTile = 36.dp
private val RowHorizontal = ZekeySpacing.s16
private val TileGap = ZekeySpacing.s12

/** Where a divider starts so that it lines up with the row's text. */
internal fun listRowTextInset(hasLeadingIcon: Boolean): Dp = if (hasLeadingIcon) RowHorizontal + LeadingTile + TileGap else RowHorizontal

/**
 * One settings-style row: [title], optional [subtitle], optional [leadingIcon] on an accent tile, and a [trailing]
 * element. The whole row is the touch target and one semantics node (a switch row is a Switch with its on/off state).
 * At least 56 dp tall (64 dp with a subtitle) and it grows with the font scale. Set [showDivider] on every row of a
 * [GroupedCard] but the last: the divider is inset from the text start.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: Painter? = null,
    trailing: ListRowTrailing = ListRowTrailing.None,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    showDivider: Boolean = false,
    /** Overrides the title colour while the row is enabled (a destructive row uses the danger colour). */
    titleColor: Color = Color.Unspecified,
) {
    val colors = ZekeyTheme.colors
    val minHeight = if (subtitle != null) 64.dp else 56.dp
    val divider = colors.borderSubtle
    val inset = listRowTextInset(leadingIcon != null)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val interaction = when {
        trailing is ListRowTrailing.Toggle -> Modifier.toggleable(
            value = trailing.checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = trailing.onCheckedChange,
        )
        onClick != null -> Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else -> Modifier.semantics(mergeDescendants = true) {}
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(interaction)
            .drawBehind {
                if (showDivider) {
                    val y = size.height - 0.5.dp.toPx()
                    val start = inset.toPx()
                    val (x1, x2) = if (rtl) 0f to size.width - start else start to size.width
                    drawLine(divider, Offset(x1, y), Offset(x2, y), strokeWidth = 1.dp.toPx())
                }
            }
            .heightIn(min = minHeight)
            .padding(horizontal = RowHorizontal, vertical = ZekeySpacing.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TileGap),
    ) {
        if (leadingIcon != null) {
            Box(
                modifier = Modifier
                    .size(LeadingTile)
                    .background(colors.accentSoft, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(leadingIcon, contentDescription = null, tint = colors.accentOnSoft, modifier = Modifier.size(20.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (!enabled) colors.textTertiary else if (titleColor != Color.Unspecified) titleColor else colors.textPrimary,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) colors.textSecondary else colors.textTertiary,
                )
            }
        }
        when (trailing) {
            ListRowTrailing.Chevron -> Icon(
                ZekeyIcons.Chevron.painter(),
                contentDescription = null,
                tint = colors.iconMuted,
                modifier = Modifier.size(20.dp),
            )
            is ListRowTrailing.Toggle -> Switch(
                checked = trailing.checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.textOnAccent,
                    checkedTrackColor = colors.accent,
                    checkedBorderColor = colors.accent,
                    uncheckedThumbColor = colors.textOnAccent,
                    uncheckedTrackColor = colors.borderDefault,
                    uncheckedBorderColor = colors.borderDefault,
                ),
            )
            is ListRowTrailing.Value -> Text(
                text = trailing.text,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = ZekeySpacing.s8),
            )
            ListRowTrailing.None -> Unit
        }
    }
}

/**
 * A rounded card (radius 16) that holds [ListRow]s, with an optional section [header] above it. The header is a
 * heading for TalkBack. Put [ListRow.showDivider] on all rows but the last.
 */
@Composable
fun GroupedCard(
    modifier: Modifier = Modifier,
    header: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = ZekeyTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (header != null) {
            Text(
                text = header.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
                modifier = Modifier
                    .padding(start = ZekeySpacing.s16, end = ZekeySpacing.s16, bottom = ZekeySpacing.s8)
                    .semantics { heading() },
            )
        }
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) { content() }
        }
    }
}
