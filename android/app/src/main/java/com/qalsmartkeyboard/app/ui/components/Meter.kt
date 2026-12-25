package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/**
 * A usage meter: [value] of [max], drawn in the accent colour or, with [ai] = true, on the AI gradient (AI meters
 * only). Shows an optional [label] and the "12 of 50" text; TalkBack reads one progress node (the texts inside are cleared from
 * the merged tree) with the label as its name and "12 of 50" as its state. The fill never animates, so remove-animations needs no special case.
 */
@Composable
fun Meter(
    value: Int,
    max: Int,
    modifier: Modifier = Modifier,
    ai: Boolean = false,
    label: String? = null,
) {
    require(max > 0) { "A meter needs a positive max" }
    val colors = ZekeyTheme.colors
    val shown = value.coerceIn(0, max)
    val valueText = stringResource(R.string.zk_meter_value, shown, max)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                if (label != null) contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(shown.toFloat(), 0f..max.toFloat())
            },
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
            } else {
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(colors.surfaceMuted),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(shown.toFloat() / max)
                    .clip(CircleShape)
                    .then(if (ai) Modifier.background(colors.aiGradient) else Modifier.background(colors.accent)),
            )
        }
    }
}
