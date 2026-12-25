package com.qalsmartkeyboard.app.billing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/*
 * The paywall's visual pieces (U4.3, Figma 32:485), drawn from the app's design tokens so the paywall follows the
 * app's light and dark theme like every other page. Nothing here knows a price: every label is passed in.
 */

/** A surface card with the subtle border: the benefits card, the balance card. */
@Composable
internal fun PaywallCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ZekeyTheme.colors.borderSubtle, shape)
            .padding(ZekeySpacing.s16),
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        content = content,
    )
}

/**
 * A selectable option card (a plan, a credit pack, a payment method): one radio button for TalkBack, the accent border
 * and the soft fill when selected, at least 64 dp tall. [content] sits right of the radio mark.
 */
@Composable
internal fun PaywallOption(
    selected: Boolean,
    onSelect: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = ZekeyTheme.colors
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(testTag)
            .clip(shape)
            .background(if (selected) colors.accentSoft else MaterialTheme.colorScheme.surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.borderSubtle, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s12)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaywallRadio(selected)
        Spacer(Modifier.width(ZekeySpacing.s12))
        content()
    }
}

/** The radio mark of an option card (the card carries the radio semantics). */
@Composable
private fun PaywallRadio(selected: Boolean) {
    val colors = ZekeyTheme.colors
    Box(
        Modifier.size(22.dp).border(2.dp, if (selected) colors.accent else colors.borderDefault, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(12.dp).clip(CircleShape).background(colors.accent))
    }
}

/** The one primary action of a tab: full width, accent, with a spinner while a checkout starts. */
@Composable
internal fun PaywallPrimaryButton(
    label: String,
    icon: Int?,
    onClick: () -> Unit,
    enabled: Boolean,
    loading: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val colors = ZekeyTheme.colors
    val shape = MaterialTheme.shapes.extraLarge
    val content = if (enabled) colors.textOnAccent else colors.textTertiary
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(if (enabled) colors.accent else colors.surfaceMuted)
            // Clickable even when disabled, so TalkBack (and tests) hear that it is a disabled button.
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(testTag)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s8),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = content)
            Spacer(Modifier.width(10.dp))
        }
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            label,
            color = content,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}
