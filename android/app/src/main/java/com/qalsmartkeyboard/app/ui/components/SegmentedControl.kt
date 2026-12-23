package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/**
 * A single-choice control of 2 to 4 [options]. The track is one selectable group; each segment is a RadioButton with
 * its selected state. Segments share one height, so a label that wraps at a large font scale grows them all.
 */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    require(options.size in 2..4) { "A segmented control has 2 to 4 options" }
    val colors = ZekeyTheme.colors
    val track = MaterialTheme.shapes.small
    val segment = MaterialTheme.shapes.extraSmall
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(track)
            .background(colors.surfaceMuted)
            .padding(ZekeySpacing.s4)
            .selectableGroup(),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .fillMaxHeight()
                    .clip(segment)
                    .then(if (selected) Modifier.background(colors.surfaceRaised).border(1.dp, colors.borderSubtle, segment) else Modifier)
                    .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(index) })
                    .padding(horizontal = ZekeySpacing.s8, vertical = ZekeySpacing.s6),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        !enabled -> colors.textTertiary
                        selected -> colors.textPrimary
                        else -> colors.textSecondary
                    },
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
