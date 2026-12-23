package com.qalsmartkeyboard.app.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.R as ImeR

const val ONB_ENABLE_ROW_TAG = "onb_enable_row"
const val ONB_SWITCH_ROW_TAG = "onb_switch_row"

/**
 * Step 1 of 3, "Turn on Zekey" (Figma O2): a live checklist of Android's two switches and a note about the system
 * warning, before it appears. The one button (in the screen's footer) does the next unfinished thing; the rows update
 * when the person returns from Android's screens.
 */
@Composable
internal fun TurnOnStep(ime: ImeStatus) {
    val colors = ZekeyTheme.colors
    val next = OnboardingFlow.turnOnAction(ime)
    Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
            Text(
                stringResource(R.string.onb_enable_title),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.onb_turn_on_body), style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
            ChecklistRow(
                number = 1,
                title = stringResource(R.string.onb_check_enable_title),
                subtitle = stringResource(R.string.onb_check_enable_subtitle),
                done = ime.enabled,
                current = next == TurnOnAction.ENABLE,
                modifier = Modifier.testTag(ONB_ENABLE_ROW_TAG),
            )
            ChecklistRow(
                number = 2,
                title = stringResource(R.string.onb_check_switch_title),
                subtitle = stringResource(R.string.onb_check_switch_subtitle),
                done = ime.enabled && ime.selected,
                current = next == TurnOnAction.SWITCH,
                modifier = Modifier.testTag(ONB_SWITCH_ROW_TAG),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8), verticalAlignment = Alignment.Top) {
            Icon(
                painterResource(ImeR.drawable.zk_ic_info),
                contentDescription = null,
                tint = colors.iconMuted,
                modifier = Modifier.padding(top = ZekeySpacing.s2).size(18.dp),
            )
            Text(stringResource(R.string.onb_system_warning_note), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
    }
}

/** One switch of the checklist: a number (a check once done), what it is, and "Done" at the end. */
@Composable
private fun ChecklistRow(
    number: Int,
    title: String,
    subtitle: String,
    done: Boolean,
    current: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = ZekeyTheme.colors
    val doneText = stringResource(R.string.onb_step_done)
    val borderColor = if (current) colors.accent else colors.borderSubtle
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (current) 2.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier.fillMaxWidth()
                .heightIn(min = 72.dp)
                .padding(ZekeySpacing.s16)
                .semantics(mergeDescendants = true) { if (done) stateDescription = doneText },
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(if (done) colors.success else colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                if (done) {
                    Icon(painterResource(ImeR.drawable.zk_ic_check), contentDescription = null, tint = colors.textOnAccent, modifier = Modifier.size(18.dp))
                } else {
                    Text(number.toString(), color = colors.accentOnSoft, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
            if (done) {
                Text(doneText, style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
            }
        }
    }
}
