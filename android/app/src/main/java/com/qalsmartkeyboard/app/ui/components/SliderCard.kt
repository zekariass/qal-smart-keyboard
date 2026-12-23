package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/**
 * A card with a [title], the current [valueLabel], a slider and optional [helper] text. The slider is announced as
 * "[title]" with the [valueLabel] as its state. [scaleLabels] are drawn under the track.
 */
@Composable
fun SliderCard(
    title: String,
    valueLabel: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    helper: String? = null,
    enabled: Boolean = true,
    /** Short labels spread under the track, left to right (for example Short, Medium, Tall). */
    scaleLabels: List<String> = emptyList(),
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = ZekeyTheme.colors
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(ZekeySpacing.s16), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(text = valueLabel, style = MaterialTheme.typography.labelLarge, color = colors.accent)
            }
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                steps = steps,
                enabled = enabled,
                onValueChangeFinished = onValueChangeFinished,
                colors = SliderDefaults.colors(
                    thumbColor = colors.accent,
                    activeTrackColor = colors.accent,
                    inactiveTrackColor = colors.surfaceMuted,
                    disabledThumbColor = colors.textTertiary,
                    disabledActiveTrackColor = colors.textTertiary,
                    disabledInactiveTrackColor = colors.surfaceMuted,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = title
                        stateDescription = valueLabel
                    },
            )
            if (scaleLabels.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    scaleLabels.forEach { Text(text = it, style = MaterialTheme.typography.bodySmall, color = colors.textTertiary) }
                }
            }
            if (helper != null) {
                Text(text = helper, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}
