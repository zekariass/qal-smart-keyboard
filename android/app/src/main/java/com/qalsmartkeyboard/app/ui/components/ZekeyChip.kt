package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/**
 * A filter or choice chip: default, [selected], and [pro] (a crown that TalkBack reads as "Pro"). It is one selectable
 * node (Role.Button with the selected state), at least 36 dp tall with a 48 dp touch target, and grows with the font
 * scale.
 */
@Composable
fun ZekeyChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pro: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = ZekeyTheme.colors
    val container = if (selected) colors.accentSoft else MaterialTheme.colorScheme.surface
    val content = when {
        !enabled -> colors.textTertiary
        selected -> colors.accentOnSoft
        else -> colors.textPrimary
    }
    val border = BorderStroke(1.dp, if (selected) colors.accent else colors.borderDefault)
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 36.dp)
            .clip(CircleShape)
            .background(container)
            .border(border, CircleShape)
            .selectable(selected = selected, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = ZekeySpacing.s12, vertical = ZekeySpacing.s6),
        horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = content)
        if (pro) {
            Icon(
                ZekeyIcons.Crown.painter(),
                contentDescription = stringResource(R.string.zk_pro),
                tint = colors.accent,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
