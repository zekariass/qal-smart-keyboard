package com.qalsmartkeyboard.app.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.auth.AgeConfirmation
import com.qalsmartkeyboard.app.auth.SignInActions
import com.qalsmartkeyboard.app.auth.SignInMethod
import com.qalsmartkeyboard.app.auth.SignInPane
import com.qalsmartkeyboard.app.auth.SignInState
import com.qalsmartkeyboard.app.auth.SignInStepBackHandler
import com.qalsmartkeyboard.app.auth.SignInStep
import com.qalsmartkeyboard.app.auth.messageText
import com.qalsmartkeyboard.ime.R as ImeR

/**
 * The compact account chooser of the onboarding reference. Only methods implemented by the app's sign-in
 * model are shown; choosing one reveals the existing functional form rather than a mock button.
 */
@Composable
fun OnboardingAccountContent(
    state: SignInState,
    actions: SignInActions,
    googleAvailable: Boolean,
    guestAvailable: Boolean,
    hasGuestSession: Boolean,
    accountStatus: AccountStatus,
    modifier: Modifier = Modifier,
) {
    var selectedMethod by rememberSaveable { mutableStateOf<String?>(null) }
    val showForm = selectedMethod != null || state.step != SignInStep.OPTIONS
    // System Back on an open form returns to the previous step of this account step, not to the previous onboarding step.
    BackHandler(enabled = accountStatus != AccountStatus.Registered && selectedMethod != null && state.step == SignInStep.OPTIONS) {
        selectedMethod = null
    }
    SignInStepBackHandler(state.step, actions)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(11.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            accountStatus == AccountStatus.Registered -> {
                ZekeyStatusCard(true, stringResource(R.string.acct_signed_in))
            }
            showForm -> {
                SignInPane(
                    state,
                    actions,
                    googleAvailable,
                    guestAvailable,
                    hasGuestSession,
                    modifier = Modifier.fillMaxWidth(),
                    compactOptions = true,
                )
                TextButton(onClick = {
                    selectedMethod = null
                    actions.onChangeNumber()
                }) {
                    Text(stringResource(R.string.onb_auth_another_method), color = OnboardingColors.Accent, fontWeight = FontWeight.Bold)
                }
            }
            else -> {
                if (accountStatus == AccountStatus.Guest) {
                    ZekeyStatusCard(true, stringResource(R.string.acct_guest))
                }
                if (googleAvailable) {
                    OnboardingAuthChoiceButton(
                        icon = R.drawable.ic_google,
                        label = stringResource(R.string.si_google),
                        enabled = state.busy == null,
                        keepIconColors = true,
                        onClick = actions.onGoogle,
                    )
                    AgeConfirmation(state, actions)
                }
                OnboardingAuthChoiceButton(
                    icon = ImeR.drawable.zk_ic_mail,
                    label = stringResource(R.string.onb_auth_email),
                    enabled = state.busy == null,
                    onClick = {
                        selectedMethod = SignInMethod.EMAIL.name
                        actions.onMethod(SignInMethod.EMAIL)
                    },
                )
                OnboardingAuthChoiceButton(
                    icon = ImeR.drawable.zk_ic_phone,
                    label = stringResource(R.string.onb_auth_phone),
                    enabled = state.busy == null,
                    onClick = {
                        selectedMethod = SignInMethod.PHONE.name
                        actions.onMethod(SignInMethod.PHONE)
                    },
                )
                if (guestAvailable && !hasGuestSession) {
                    TextButton(onClick = actions.onGuest, enabled = state.busy == null) {
                        Text(stringResource(R.string.si_guest), color = OnboardingColors.Accent, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    stringResource(R.string.onb_account_skip_hint),
                    color = OnboardingColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.message?.let {
                    Text(messageText(it), color = OnboardingColors.Error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
                if (state.busy != null) {
                    Text(stringResource(R.string.si_working), color = OnboardingColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun OnboardingAuthChoiceButton(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit, keepIconColors: Boolean = false) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, OnboardingColors.Border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = OnboardingColors.Card,
            contentColor = OnboardingColors.Text,
            disabledContentColor = OnboardingColors.TextMuted,
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = if (keepIconColors) Color.Unspecified else OnboardingColors.Accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = Color.Unspecified, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}
