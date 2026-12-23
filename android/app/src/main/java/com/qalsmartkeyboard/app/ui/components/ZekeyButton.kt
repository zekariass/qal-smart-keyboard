package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

enum class ZekeyButtonVariant { Primary, Secondary, Tonal, Ghost }

/** M is 48 dp tall, S is 36 dp (both grow with the font scale; S still has a 48 dp touch target). */
enum class ZekeyButtonSize(internal val minHeight: androidx.compose.ui.unit.Dp) {
    M(48.dp),
    S(36.dp),
}

/**
 * The app's button. [loading] keeps the button's width and height (the label stays laid out, invisible, under the
 * spinner), ignores taps and is announced as busy. [enabled] = false greys it out and removes the click action.
 */
@Composable
fun ZekeyButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ZekeyButtonVariant = ZekeyButtonVariant.Primary,
    size: ZekeyButtonSize = ZekeyButtonSize.M,
    leadingIcon: Painter? = null,
    loading: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = ZekeyTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val container: Color
    val content: Color
    val border: BorderStroke?
    when (variant) {
        ZekeyButtonVariant.Primary -> {
            container = if (!enabled) colors.surfaceMuted else if (pressed) colors.accentPressed else colors.accent
            content = if (enabled) colors.textOnAccent else colors.textTertiary
            border = null
        }
        ZekeyButtonVariant.Secondary -> {
            container = if (pressed && enabled) colors.accentSoft else Color.Transparent
            content = if (enabled) colors.accent else colors.textTertiary
            border = BorderStroke(1.dp, if (enabled) colors.borderDefault else colors.borderSubtle)
        }
        ZekeyButtonVariant.Tonal -> {
            container = if (!enabled) colors.surfaceMuted else colors.accentSoft
            content = if (enabled) colors.accentOnSoft else colors.textTertiary
            border = null
        }
        ZekeyButtonVariant.Ghost -> {
            container = if (pressed && enabled) colors.accentSoft else Color.Transparent
            content = if (enabled) colors.accent else colors.textTertiary
            border = null
        }
    }
    val shape = MaterialTheme.shapes.small
    val busy = stringResource(R.string.zk_loading)
    val horizontal = if (size == ZekeyButtonSize.M) ZekeySpacing.s20 else ZekeySpacing.s12

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = size.minHeight)
            .clip(shape)
            .background(container)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .semantics(mergeDescendants = true) {
                if (loading) {
                    stateDescription = busy
                    liveRegion = LiveRegionMode.Polite
                }
            }
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(color = content),
                enabled = enabled && !loading,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontal),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.alpha(if (loading) 0f else 1f),
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            }
            Text(
                text = text,
                style = if (size == ZekeyButtonSize.M) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                color = content,
                textAlign = TextAlign.Center,
            )
        }
        if (loading) {
            CircularProgressIndicator(color = content, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        }
    }
}
