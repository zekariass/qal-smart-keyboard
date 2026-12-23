package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

enum class ZekeyStatus { Success, Warning }

/**
 * A card that reports a [status]. The icon defaults to a check (success) or a warning triangle and is read as
 * "Success" or "Warning", so the state is not carried by colour alone. The title and body are one TalkBack stop; the
 * optional action stays its own button.
 */
@Composable
fun StatusCard(
    status: ZekeyStatus,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: Painter? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ZekeyTheme.colors
    val (soft, strong, defaultIcon, label) = when (status) {
        ZekeyStatus.Success -> StatusStyle(colors.successSoft, colors.success, ZekeyIcons.Check, stringResource(R.string.zk_status_success))
        ZekeyStatus.Warning -> StatusStyle(colors.warningSoft, colors.warning, ZekeyIcons.Warning, stringResource(R.string.zk_status_warning))
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = soft,
        border = BorderStroke(1.dp, strong.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(ZekeySpacing.s16), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
            Row(
                modifier = Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    painter = icon ?: defaultIcon.painter(),
                    contentDescription = label,
                    tint = strong,
                    modifier = Modifier.size(24.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (body != null) {
                        Text(text = body, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                }
            }
            if (actionLabel != null && onAction != null) {
                ZekeyButton(
                    text = actionLabel,
                    onClick = onAction,
                    variant = ZekeyButtonVariant.Secondary,
                    size = ZekeyButtonSize.S,
                )
            }
        }
    }
}

private data class StatusStyle(
    val soft: androidx.compose.ui.graphics.Color,
    val strong: androidx.compose.ui.graphics.Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val label: String,
)
