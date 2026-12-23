package com.qalsmartkeyboard.app.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.StatusCard
import com.qalsmartkeyboard.app.ui.components.ZekeyStatus
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.R as ImeR

const val ONB_TRY_FIELD_TAG = "onb_try_field"
const val ONB_COACHING_TAG = "onb_try_coaching"
const val ONB_TIPS_TAG = "onb_try_tips"
const val ONB_MISSING_TAG = "onb_try_missing"

/**
 * Step 3 of 3, "Try it" (Figma O4): a field to type in with the real keyboard, live coaching for the two first words, and
 * swipeable tips. The typed text stays in this composition (saved only across rotation, never stored or logged).
 */
@Composable
internal fun TryItStep(state: OnboardingState, onReturnToKeyboardSetup: () -> Unit) {
    val colors = ZekeyTheme.colors
    var text by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
            Text(
                stringResource(R.string.onb_tutorial_title),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.onb_try_body), style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
        }

        val missing = when {
            !state.ime.enabled -> stringResource(R.string.onb_tutorial_missing_enabled)
            !state.ime.selected -> stringResource(R.string.onb_tutorial_missing_selected)
            else -> null
        }
        if (missing != null) {
            StatusCard(
                status = ZekeyStatus.Warning,
                title = missing,
                actionLabel = stringResource(R.string.onb_return_to_keyboard_setup),
                onAction = onReturnToKeyboardSetup,
                modifier = Modifier.testTag(ONB_MISSING_TAG),
            )
        }

        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(ONB_TRY_FIELD_TAG),
            placeholder = { Text(stringResource(R.string.onb_tutorial_field_label), color = colors.textTertiary) },
            leadingIcon = {
                Icon(painterResource(ImeR.drawable.zk_ic_keyboard), contentDescription = null, tint = colors.iconMuted, modifier = Modifier.size(20.dp))
            },
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.borderDefault,
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                cursorColor = colors.accent,
            ),
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
        )

        Coaching(OnboardingFlow.coaching(text))

        Row(
            Modifier.fillMaxWidth().testTag(ONB_TIPS_TAG).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
        ) {
            TipChip(R.string.onb_chip_longpress)
            TipChip(R.string.onb_chip_globe)
            TipChip(R.string.onb_chip_space)
        }
    }
}

/** What to try next: nothing typed yet gets the first word, "ሰላም" the second, "አመሰግናለሁ" the all-set message. */
@Composable
private fun Coaching(coaching: TryItCoaching) {
    val colors = ZekeyTheme.colors
    when (coaching) {
        TryItCoaching.NONE -> Text(
            stringResource(R.string.onb_try_prompt),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.testTag(ONB_COACHING_TAG),
        )
        TryItCoaching.SALAM_TYPED -> StatusCard(
            status = ZekeyStatus.Success,
            title = stringResource(R.string.onb_try_salam),
            modifier = Modifier.testTag(ONB_COACHING_TAG),
        )
        TryItCoaching.THANKS_TYPED -> StatusCard(
            status = ZekeyStatus.Success,
            title = stringResource(R.string.onb_try_thanks),
            modifier = Modifier.testTag(ONB_COACHING_TAG),
        )
    }
}

/** A tip: one short line. Not a control, so it is not clickable. */
@Composable
private fun TipChip(text: Int) {
    val colors = ZekeyTheme.colors
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderDefault),
    ) {
        Text(
            stringResource(text),
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = ZekeySpacing.s12, vertical = ZekeySpacing.s8),
        )
    }
}
