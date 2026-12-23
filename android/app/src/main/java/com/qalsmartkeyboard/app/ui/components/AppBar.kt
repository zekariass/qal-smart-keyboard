package com.qalsmartkeyboard.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/** A trailing action of a [ZekeyAppBar]: an icon button with a spoken name. */
class ZekeyAppBarAction(
    val icon: Painter,
    val contentDescription: String,
    val enabled: Boolean = true,
    /** Extra semantics for the button (a test tag, the settings search row id). */
    val modifier: Modifier = Modifier,
    val onClick: () -> Unit,
)

/**
 * The top bar. The small form keeps the title on the bar; the large form puts the title below the bar and moves it
 * onto the bar once [collapsed] is true (derive that from the screen's scroll, for example `scrollState.value > 0`).
 * Only one title is ever in the semantics tree. Back navigation shows when [onBack] is set; [actions] holds at most
 * two trailing icon buttons. Every button is a 48 dp touch target and the bar grows with the font scale.
 */
@Composable
fun ZekeyAppBar(
    title: String,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    collapsed: Boolean = false,
    onBack: (() -> Unit)? = null,
    backPainter: Painter = ZekeyIcons.Back.painter(),
    /** The spoken name of the back button; "Back" unless the arrow means something else ("Back to typing"). */
    backDescription: String? = null,
    actions: List<ZekeyAppBarAction> = emptyList(),
) {
    require(actions.size <= 2) { "An app bar shows at most two trailing actions" }
    val colors = ZekeyTheme.colors
    val showBarTitle = !large || collapsed
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = ZekeySpacing.s4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(backPainter, contentDescription = backDescription ?: stringResource(R.string.zk_back), tint = colors.iconDefault)
                }
            } else {
                Spacer(Modifier.width(ZekeySpacing.s12))
            }
            if (showBarTitle) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = ZekeySpacing.s4)
                        .semantics { heading() },
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                actions.forEach { action ->
                    IconButton(onClick = action.onClick, enabled = action.enabled, modifier = Modifier.size(48.dp).then(action.modifier)) {
                        Icon(action.icon, contentDescription = action.contentDescription, tint = colors.iconDefault)
                    }
                }
            }
        }
        if (large) {
            AnimatedVisibility(visible = !collapsed) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = ZekeySpacing.s16, end = ZekeySpacing.s16, bottom = ZekeySpacing.s12)
                        .semantics { heading() },
                )
            }
        }
    }
}
