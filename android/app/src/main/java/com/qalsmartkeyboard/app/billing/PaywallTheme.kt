package com.qalsmartkeyboard.app.billing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal val PaywallBackground = Color(0xFF090711)
internal val PaywallBackgroundSecondary = Color(0xFF120D1E)
internal val PaywallCard = Color(0xFF1B1429)
internal val PaywallCardElevated = Color(0xFF241735)
internal val PaywallPrimary = Color(0xFF9333EA)
internal val PaywallBright = Color(0xFFB44CFF)
internal val PaywallLight = Color(0xFFDDA3FF)
internal val PaywallText = Color(0xFFFFFFFF)
internal val PaywallTextSecondary = Color(0xFFBEB5CC)
internal val PaywallBorder = Color(0xFF48305F)
internal val PaywallSuccess = Color(0xFFA855F7)
internal val PaywallOnGradient = Color.White

internal fun paywallGradientBrush(): Brush = Brush.linearGradient(listOf(PaywallPrimary, PaywallBright))

internal fun paywallBackgroundBrush(): Brush = Brush.verticalGradient(listOf(PaywallBackground, PaywallBackgroundSecondary, PaywallBackground))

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
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(if (enabled) paywallGradientBrush() else Brush.linearGradient(listOf(PaywallCardElevated, PaywallCardElevated)))
            .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .testTag(testTag)
            .semantics(mergeDescendants = true) { contentDescription = label },
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = PaywallOnGradient)
            Spacer(Modifier.width(10.dp))
        }
        if (icon != null) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = if (enabled) PaywallOnGradient else PaywallTextSecondary,
                modifier = Modifier.size(21.dp),
            )
            Spacer(Modifier.width(9.dp))
        }
        Text(
            label,
            color = if (enabled) PaywallOnGradient else PaywallTextSecondary,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}
