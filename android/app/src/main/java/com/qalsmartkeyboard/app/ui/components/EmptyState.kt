package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/**
 * A labelled action of an [EmptyState]. [icon] shows before the label and [variant] overrides the button style (the
 * primary action is filled and the secondary one a ghost button unless told otherwise); both are optional.
 */
class ZekeyAction(
    val label: String,
    val icon: Painter? = null,
    val variant: ZekeyButtonVariant? = null,
    val onClick: () -> Unit,
)

/**
 * The centred "nothing here" or "something went wrong" block: [icon] on an accent tile, [title], [body] and up to two
 * actions ([primaryAction] filled, [secondaryAction] as a ghost button). The icon is decorative; the title and body
 * are one TalkBack stop, and each action is its own button.
 */
@Composable
fun EmptyState(
    icon: Painter,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    primaryAction: ZekeyAction? = null,
    secondaryAction: ZekeyAction? = null,
) {
    val colors = ZekeyTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ZekeySpacing.s24, vertical = ZekeySpacing.s32),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
    ) {
        Box(
            modifier = Modifier.size(72.dp).background(colors.accentSoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = colors.accentOnSoft, modifier = Modifier.size(32.dp))
        }
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            if (body != null) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (primaryAction != null || secondaryAction != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4),
                modifier = Modifier.padding(top = ZekeySpacing.s8),
            ) {
                if (primaryAction != null) {
                    ZekeyButton(
                        primaryAction.label, primaryAction.onClick,
                        variant = primaryAction.variant ?: ZekeyButtonVariant.Primary, leadingIcon = primaryAction.icon,
                    )
                }
                if (secondaryAction != null) {
                    ZekeyButton(
                        secondaryAction.label, secondaryAction.onClick,
                        variant = secondaryAction.variant ?: ZekeyButtonVariant.Ghost, leadingIcon = secondaryAction.icon,
                    )
                }
            }
        }
    }
}
