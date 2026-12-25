package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

enum class ZekeyBadgeKind { Free, OneAd, InUse, Ai, Recommended }

/**
 * A small status pill. The label always comes from string resources. [ZekeyBadgeKind.Ai] is the only badge on the AI
 * gradient (token rule: the gradient is for AI entry points and AI meters only).
 */
@Composable
fun ZekeyBadge(kind: ZekeyBadgeKind, modifier: Modifier = Modifier) {
    val colors = ZekeyTheme.colors
    val label = stringResource(
        when (kind) {
            ZekeyBadgeKind.Free -> R.string.zk_badge_free
            ZekeyBadgeKind.OneAd -> R.string.zk_badge_one_ad
            ZekeyBadgeKind.InUse -> R.string.zk_badge_in_use
            ZekeyBadgeKind.Ai -> R.string.zk_badge_ai
            ZekeyBadgeKind.Recommended -> R.string.zk_badge_recommended
        },
    )
    val background: Brush = when (kind) {
        ZekeyBadgeKind.Free -> SolidColor(colors.surfaceMuted)
        ZekeyBadgeKind.OneAd -> SolidColor(colors.accentSoft)
        ZekeyBadgeKind.InUse -> SolidColor(colors.successSoft)
        ZekeyBadgeKind.Ai -> colors.aiGradient
        ZekeyBadgeKind.Recommended -> SolidColor(colors.accent)
    }
    val content: Color = when (kind) {
        ZekeyBadgeKind.Free -> colors.textSecondary
        ZekeyBadgeKind.OneAd -> colors.accentOnSoft
        ZekeyBadgeKind.InUse -> colors.textPrimary
        ZekeyBadgeKind.Ai, ZekeyBadgeKind.Recommended -> colors.textOnAccent
    }
    Row(
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = ZekeySpacing.s8, vertical = ZekeySpacing.s2),
        horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (kind == ZekeyBadgeKind.InUse) {
            Icon(ZekeyIcons.Check.painter(), contentDescription = null, tint = colors.success, modifier = Modifier.size(12.dp))
        }
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = content)
    }
}
