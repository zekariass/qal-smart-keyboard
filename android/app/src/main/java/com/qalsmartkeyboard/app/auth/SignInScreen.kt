package com.qalsmartkeyboard.app.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.api.SignedOutReason
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.settings.SettingsKeys
import com.qalsmartkeyboard.app.settings.settingsRow
import kotlinx.coroutines.delay
import com.qalsmartkeyboard.ime.R as ImeR

/** Everything the sign-in UI can ask for, as plain callbacks (so the composables are testable without a view model). */
class SignInActions(
    val onPhone: (String) -> Unit = {},
    val onSendCode: () -> Unit = {},
    val onCode: (String) -> Unit = {},
    val onVerify: () -> Unit = {},
    val onResend: () -> Unit = {},
    val onAgeConfirmed: (Boolean) -> Unit = {},
    val onGoogle: () -> Unit = {},
    val onGuest: () -> Unit = {},
    val onChangeNumber: () -> Unit = {},
    val onDone: () -> Unit = {},
    val onMethod: (SignInMethod) -> Unit = {},
    val onEmail: (String) -> Unit = {},
    val onPassword: (String) -> Unit = {},
    val onTogglePassword: () -> Unit = {},
    val onEmailMode: (EmailMode) -> Unit = {},
    val onEmailSubmit: () -> Unit = {},
    val onForgot: () -> Unit = {},
    val onForgotSubmit: () -> Unit = {},
    val onResetCode: (String) -> Unit = {},
    val onNewPassword: (String) -> Unit = {},
    val onResetSubmit: () -> Unit = {},
)

@Composable
internal fun messageText(m: SignInMessage): String = when (m) {
    SignInMessage.PhoneEmpty -> stringResource(R.string.si_err_phone_empty)
    SignInMessage.PhoneRegionNotSupported -> stringResource(R.string.si_err_phone_region)
    SignInMessage.PhoneCarrierNotSupported -> stringResource(R.string.si_err_phone_carrier)
    SignInMessage.PhoneNotEthiopianMobile -> stringResource(R.string.si_err_phone_mobile)
    SignInMessage.CodeIncomplete -> stringResource(R.string.si_err_code_incomplete)
    SignInMessage.OtpInvalid -> stringResource(R.string.si_err_otp_invalid)
    SignInMessage.OtpExpired -> stringResource(R.string.si_err_otp_expired)
    SignInMessage.OtpTooManyAttempts -> stringResource(R.string.si_err_otp_locked)
    is SignInMessage.RateLimited ->
        if (m.retryAfterSeconds != null) stringResource(R.string.si_err_rate_limited_in, m.retryAfterSeconds.toInt())
        else stringResource(R.string.si_err_rate_limited)
    SignInMessage.AgeRequired -> stringResource(R.string.si_err_age)
    SignInMessage.AccountSuspended -> stringResource(R.string.si_err_suspended)
    SignInMessage.Offline -> stringResource(R.string.si_err_offline)
    SignInMessage.Timeout -> stringResource(R.string.si_err_timeout)
    SignInMessage.GoogleUnavailable -> stringResource(R.string.si_err_google_unavailable)
    SignInMessage.GoogleFailed -> stringResource(R.string.si_err_google_failed)
    SignInMessage.GoogleRejected -> stringResource(R.string.si_err_google_rejected)
    SignInMessage.ProviderUnavailable -> stringResource(R.string.si_err_provider)
    SignInMessage.GuestNotAllowed -> stringResource(R.string.si_err_guest_not_allowed)
    SignInMessage.GuestUnavailable -> stringResource(R.string.si_err_guest_unavailable)
    SignInMessage.SessionEnded -> stringResource(R.string.si_err_session_ended)
    SignInMessage.Unexpected -> stringResource(R.string.si_err_unexpected)
    SignInMessage.EmailEmpty -> stringResource(R.string.si_err_email_empty)
    SignInMessage.EmailInvalid -> stringResource(R.string.si_err_email_invalid)
    SignInMessage.PasswordEmpty -> stringResource(R.string.si_err_password_empty)
    SignInMessage.PasswordTooShort -> stringResource(R.string.si_err_password_short, SignInModel.MIN_PASSWORD)
    SignInMessage.PasswordTooLong -> stringResource(R.string.si_err_password_long, SignInModel.MAX_PASSWORD)
    SignInMessage.PasswordTooCommon -> stringResource(R.string.si_err_password_common)
    SignInMessage.PasswordMatchesEmail -> stringResource(R.string.si_err_password_email)
    SignInMessage.InvalidCredentials -> stringResource(R.string.si_err_credentials)
    is SignInMessage.AccountLocked ->
        if (m.retryAfterSeconds != null) stringResource(R.string.si_err_locked_in, ((m.retryAfterSeconds + 59) / 60).toInt().coerceAtLeast(1))
        else stringResource(R.string.si_err_locked)
    SignInMessage.EmailAlreadyRegistered -> stringResource(R.string.si_err_email_taken)
    SignInMessage.EmailUnavailable -> stringResource(R.string.si_err_email_unavailable)
    SignInMessage.ResetCodeInvalid -> stringResource(R.string.si_err_reset_code)
}

@Composable
private fun noticeText(n: SignInNotice): String = when (n) {
    SignInNotice.RESET_CODE_SENT -> stringResource(R.string.si_reset_sent)
    SignInNotice.PASSWORD_CHANGED -> stringResource(R.string.si_reset_done)
}

/** System Back on a code or reset step goes one step back inside the pane, so the flow and what was typed stay. */
@Composable
internal fun SignInStepBackHandler(step: SignInStep, actions: SignInActions) {
    BackHandler(enabled = step == SignInStep.CODE || step == SignInStep.EMAIL_CODE || step == SignInStep.RESET_REQUEST || step == SignInStep.RESET_CODE) {
        if (step == SignInStep.RESET_CODE) actions.onForgot() else actions.onChangeNumber()
    }
}

/**
 * The sign-in content (phone or e-mail, code, password reset, done) in the branded Zekey style
 * (images/auth-screen.png). The caller provides scrolling and a dark backdrop ([AuthBackground] or
 * [AuthSurface]): the texts here use fixed light colours. [googleAvailable] and [guestAvailable] hide the
 * buttons the build cannot serve; [hasGuestSession] says a guest session exists (so signing in keeps its
 * data). [guestFirst] presents the guest session as the primary action before the account forms (the
 * keyboard's "Try AI free — no account needed" link: the user tapped a no-account promise, the account form
 * is not what they came for).
 */
@Composable
fun SignInPane(
    state: SignInState,
    actions: SignInActions,
    googleAvailable: Boolean,
    guestAvailable: Boolean,
    hasGuestSession: Boolean,
    modifier: Modifier = Modifier,
    guestFirst: Boolean = false,
    /** Embedded onboarding presentation: only the chosen form, without the standalone title or method chooser. */
    compactOptions: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (state.step) {
            SignInStep.OPTIONS -> OptionsStep(state, actions, googleAvailable, guestAvailable && !hasGuestSession, hasGuestSession, guestFirst, compactOptions)
            SignInStep.CODE, SignInStep.EMAIL_CODE -> CodeStep(state, actions)
            SignInStep.RESET_REQUEST -> ResetRequestStep(state, actions)
            SignInStep.RESET_CODE -> ResetCodeStep(state, actions)
            SignInStep.DONE -> DoneStep(state, actions)
        }
        state.notice?.let {
            Text(noticeText(it), color = AuthNoticeText, style = MaterialTheme.typography.bodyMedium)
        }
        state.message?.let {
            Text(messageText(it), color = AuthErrorText, style = MaterialTheme.typography.bodyMedium)
        }
        if (state.busy != null) Text(stringResource(R.string.si_working), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * The age attestation: a row-sized tap target; the checkbox itself is passive (the row toggles it). Wherever there is a
 * Google button it must be reachable on the same screen: Google can create an account, and the server refuses one
 * without the attestation.
 */
@Composable
internal fun AgeConfirmation(state: SignInState, actions: SignInActions) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .toggleable(value = state.ageConfirmed, role = Role.Checkbox, onValueChange = actions.onAgeConfirmed)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row is already the 48dp tap target: keep the box at its visual size so it doesn't pad the row.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Checkbox(
                checked = state.ageConfirmed,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(
                    checkedColor = AuthAccent,
                    uncheckedColor = AuthFieldBorder,
                    checkmarkColor = AuthOnAccent,
                ),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.si_age_confirm),
            color = AuthText,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun OptionsStep(
    state: SignInState,
    actions: SignInActions,
    googleAvailable: Boolean,
    guestAvailable: Boolean,
    hasGuestSession: Boolean,
    guestFirst: Boolean = false,
    compactOptions: Boolean = false,
) {
    val idle = state.busy == null
    if (!compactOptions) {
        Text(
            stringResource(R.string.si_title),
            color = AuthText,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
    }
    if (hasGuestSession) {
        Text(
            stringResource(R.string.si_guest_keep),
            color = AuthTextMuted,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        GuestBenefits()
    }
    // Guest-first (the keyboard's no-account promise): the guest session is the primary action on top, the account
    // forms the alternative below the divider. Otherwise the account forms lead and the guest button trails them.
    if (guestFirst && guestAvailable) {
        GuestBlock(state, actions, idle, primary = true)
        AuthDivider()
    }
    if (!compactOptions) {
        AuthMethodSelector(state.method, actions.onMethod)
    }
    if (state.method == SignInMethod.EMAIL) {
        EmailAuthForm(state, actions)
    } else {
        PhoneAuthForm(state, actions, googleAvailable)
    }
    if (!compactOptions && !guestFirst && (googleAvailable || guestAvailable)) {
        AuthDivider()
    }
    if (!compactOptions && googleAvailable) {
        // The phone form and the create-account form already show it above; the e-mail sign-in form (returning users)
        // shows it once Google turns out to be creating an account.
        val signInOnly = state.method == SignInMethod.EMAIL && state.emailMode != EmailMode.CREATE
        if (signInOnly && (state.message == SignInMessage.AgeRequired || state.ageConfirmed)) AgeConfirmation(state, actions)
        GoogleSignInButton(enabled = idle, busy = state.busy == Busy.GOOGLE, onClick = actions.onGoogle)
    }
    if (!compactOptions && !guestFirst && guestAvailable) {
        GuestBlock(state, actions, idle, primary = false)
    }
}

/** The guest button with its attestation note; [primary] (guest-first) fills it as the screen's main action. */
@Composable
private fun GuestBlock(state: SignInState, actions: SignInActions, idle: Boolean, primary: Boolean) {
    if (primary) {
        PrimaryAuthButton(R.string.si_guest, enabled = idle, onClick = actions.onGuest, busy = state.busy == Busy.GUEST)
    } else {
        AuthOutlineButton(R.string.si_guest, enabled = idle, onClick = actions.onGuest, modifier = Modifier.fillMaxWidth())
    }
    Text(stringResource(R.string.si_guest_help), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
}

/** The flag, "+251" and the soft divider the design draws inside the phone field (Ethiopia only — fixed prefix). */
@Composable
private fun PhonePrefix() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("🇪🇹", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(6.dp))
        Text(PhoneInput.DEFAULT_PREFIX, color = AuthText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Icon(painterResource(ImeR.drawable.zk_ic_chevron_down), contentDescription = null, tint = AuthTextMuted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width(1.dp).height(22.dp).background(AuthFieldBorder))
        Spacer(Modifier.width(10.dp))
    }
}

/**
 * The phone field as one bordered box the design draws (images/auth-screen.png): the flag, "+251" and the divider are
 * real content inside it, then the digits. The M3 slots can't draw this - `leadingIcon` parks wide content on the
 * field's border and `prefix` hides while the field is empty - so the box owns its layout.
 */
@Composable
private fun PhoneAuthField(value: String, onValue: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(AuthFieldFill)
            .border(1.dp, if (focused) AuthFieldFocused else AuthFieldBorder, shape)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PhonePrefix()
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    stringResource(R.string.si_phone_label),
                    color = AuthTextMuted.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValue,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = AuthText),
                cursorBrush = SolidColor(AuthFieldFocused),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
        }
    }
}

@Composable
private fun PhoneAuthForm(state: SignInState, actions: SignInActions, googleAvailable: Boolean) {
    val idle = state.busy == null
    PhoneAuthField(state.phoneInput, actions.onPhone)
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            painterResource(ImeR.drawable.zk_ic_info),
            contentDescription = null,
            tint = AuthTextMuted,
            modifier = Modifier.padding(top = 2.dp).size(15.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.si_phone_region_help), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
    }
    if (googleAvailable) {
        TextButton(
            onClick = actions.onGoogle,
            enabled = idle,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            modifier = Modifier.heightIn(min = 30.dp).padding(start = 21.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = AuthFieldFocused, disabledContentColor = AuthTextMuted.copy(alpha = 0.6f)),
        ) { Text(stringResource(R.string.si_phone_use_google)) }
    }
    AgeConfirmation(state, actions)
    PrimaryAuthButton(R.string.si_send_code, enabled = idle, onClick = actions.onSendCode, icon = R.drawable.ic_send, busy = state.busy == Busy.PHONE)
}

@Composable
private fun EmailAuthField(value: String, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(stringResource(R.string.si_email_label)) },
        placeholder = { Text(stringResource(R.string.si_email_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
        shape = RoundedCornerShape(16.dp),
        colors = authTextFieldColors(),
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress },
    )
}

/** Password with show/hide; [newPassword] marks it for password managers as a password being created. */
@Composable
private fun PasswordAuthField(value: String, onValue: (String) -> Unit, visible: Boolean, onToggle: () -> Unit, label: Int, newPassword: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(stringResource(label)) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        trailingIcon = {
            TextButton(
                onClick = onToggle,
                colors = ButtonDefaults.textButtonColors(contentColor = AuthFieldFocused),
            ) { Text(stringResource(if (visible) R.string.si_password_hide else R.string.si_password_show)) }
        },
        shape = RoundedCornerShape(16.dp),
        colors = authTextFieldColors(),
        modifier = Modifier.fillMaxWidth().semantics { contentType = if (newPassword) ContentType.NewPassword else ContentType.Password },
    )
}

@Composable
private fun EmailAuthForm(state: SignInState, actions: SignInActions) {
    val idle = state.busy == null
    val create = state.emailMode == EmailMode.CREATE
    EmailAuthField(state.email, actions.onEmail)
    PasswordAuthField(
        state.password, actions.onPassword, state.passwordVisible, actions.onTogglePassword,
        if (create) R.string.si_password_new_label else R.string.si_password_label, newPassword = create,
    )
    if (create) {
        Text(stringResource(R.string.si_password_rules, SignInModel.MIN_PASSWORD), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
        AgeConfirmation(state, actions)
    }
    PrimaryAuthButton(
        if (create) R.string.si_email_create else R.string.si_email_sign_in,
        enabled = idle,
        onClick = actions.onEmailSubmit,
        busy = state.busy == Busy.EMAIL,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (!create) {
            TextButton(
                onClick = actions.onForgot,
                enabled = idle,
                colors = ButtonDefaults.textButtonColors(contentColor = AuthTextMuted, disabledContentColor = AuthTextMuted.copy(alpha = 0.6f)),
            ) { Text(stringResource(R.string.si_forgot)) }
        }
        TextButton(
            onClick = { actions.onEmailMode(if (create) EmailMode.SIGN_IN else EmailMode.CREATE) },
            enabled = idle,
            colors = ButtonDefaults.textButtonColors(contentColor = AuthFieldFocused, disabledContentColor = AuthTextMuted.copy(alpha = 0.6f)),
        ) { Text(stringResource(if (create) R.string.si_email_have_account else R.string.si_email_new_here)) }
    }
}

@Composable
private fun ResetRequestStep(state: SignInState, actions: SignInActions) {
    val idle = state.busy == null
    Text(
        stringResource(R.string.si_reset_title),
        color = AuthText,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    Text(stringResource(R.string.si_reset_body), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
    EmailAuthField(state.email, actions.onEmail)
    PrimaryAuthButton(R.string.si_send_code, enabled = idle, onClick = actions.onForgotSubmit, icon = R.drawable.ic_send, busy = state.busy == Busy.FORGOT)
    TextButton(
        onClick = actions.onChangeNumber,
        enabled = idle,
        colors = ButtonDefaults.textButtonColors(contentColor = AuthFieldFocused, disabledContentColor = AuthTextMuted.copy(alpha = 0.6f)),
    ) { Text(stringResource(R.string.si_back_to_sign_in)) }
}

@Composable
private fun ResetCodeStep(state: SignInState, actions: SignInActions) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val idle = state.busy == null
    Text(
        stringResource(R.string.si_reset_title),
        color = AuthText,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    Text(stringResource(R.string.si_reset_code_sent, SignInModel.RESET_CODE_LENGTH, state.email), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = state.code,
        onValueChange = actions.onResetCode,
        label = { Text(stringResource(R.string.si_code_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        shape = RoundedCornerShape(16.dp),
        colors = authTextFieldColors(),
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.SmsOtpCode },
    )
    PasswordAuthField(state.newPassword, actions.onNewPassword, state.passwordVisible, actions.onTogglePassword, R.string.si_password_new_label, newPassword = true)
    Text(stringResource(R.string.si_password_rules, SignInModel.MIN_PASSWORD), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
    PrimaryAuthButton(
        R.string.si_reset_button,
        enabled = idle && state.code.length == SignInModel.RESET_CODE_LENGTH && state.newPassword.isNotEmpty(),
        onClick = actions.onResetSubmit,
        busy = state.busy == Busy.RESET,
    )
    val left = state.resendSecondsLeft(now)
    AuthOutlineButton(R.string.si_resend, enabled = state.canResend(now), onClick = actions.onResend, modifier = Modifier.fillMaxWidth())
    if (left > 0) Text(stringResource(R.string.si_resend_in, left.toInt()), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
    TextButton(
        onClick = actions.onChangeNumber,
        enabled = idle,
        colors = ButtonDefaults.textButtonColors(contentColor = AuthFieldFocused, disabledContentColor = AuthTextMuted.copy(alpha = 0.6f)),
    ) { Text(stringResource(R.string.si_back_to_sign_in)) }
}

@Composable
private fun CodeStep(state: SignInState, actions: SignInActions) {
    val length = state.challenge?.codeLength ?: SignInModel.MAX_CODE_LENGTH
    // Ticks once a second while the code step is visible, only to refresh the resend countdown.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val idle = state.busy == null
    val email = state.step == SignInStep.EMAIL_CODE
    Text(
        stringResource(R.string.si_code_title),
        color = AuthText,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    if (email) {
        Text(stringResource(R.string.si_email_code_sent, length, state.email), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
    } else {
        Text(stringResource(R.string.si_code_sent, length, state.phoneE164.orEmpty()), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
    }
    OutlinedTextField(
        value = state.code,
        onValueChange = actions.onCode,
        label = { Text(stringResource(R.string.si_code_label)) },
        singleLine = true,
        enabled = !state.challengeDead,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        shape = RoundedCornerShape(16.dp),
        colors = authTextFieldColors(),
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.SmsOtpCode },
    )
    if (!state.challengeDead) Text(stringResource(R.string.si_attempts_left, state.attemptsLeft), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
    // the e-mail sign-up confirmed the age on the form; phone confirms it here (new accounts only)
    if (!email) AgeConfirmation(state, actions)
    PrimaryAuthButton(
        R.string.si_verify,
        enabled = idle && !state.challengeDead && state.code.length == length,
        onClick = actions.onVerify,
        busy = state.busy == Busy.CODE,
    )
    val left = state.resendSecondsLeft(now)
    AuthOutlineButton(R.string.si_resend, enabled = state.canResend(now), onClick = actions.onResend, modifier = Modifier.fillMaxWidth())
    if (left > 0 && !state.challengeDead) Text(stringResource(R.string.si_resend_in, left.toInt()), color = AuthTextMuted, style = MaterialTheme.typography.bodySmall)
    TextButton(
        onClick = actions.onChangeNumber,
        enabled = idle,
        colors = ButtonDefaults.textButtonColors(contentColor = AuthFieldFocused, disabledContentColor = AuthTextMuted.copy(alpha = 0.6f)),
    ) {
        Text(stringResource(if (email) R.string.si_change_email else R.string.si_change_number))
    }
}

@Composable
private fun DoneStep(state: SignInState, actions: SignInActions) {
    val outcome = state.outcome
    Text(
        stringResource(if (outcome?.kind == AccountKind.GUEST) R.string.si_done_guest else R.string.si_done_title),
        color = AuthText,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    if (outcome != null && outcome.kind == AccountKind.REGISTERED) {
        Text(stringResource(if (outcome.isNewUser) R.string.si_done_new else R.string.si_done_existing), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
    }
    when (outcome?.guestLink) {
        GuestLink.UPGRADED_IN_PLACE -> Text(stringResource(R.string.si_done_guest_upgraded), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
        GuestLink.MERGED -> Text(stringResource(R.string.si_done_guest_merged), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
        else -> Unit
    }
    PrimaryAuthButton(R.string.si_done_button, enabled = true, onClick = actions.onDone)
}

/**
 * "Account" card for the settings screen. [label] is who is signed in ([AuthRepository.accountLabel]: a masked phone
 * number or e-mail), shown as "Signed in as ..." when known.
 */
@Composable
fun AccountSection(
    status: AccountStatus,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.acct_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            when (status) {
                is AccountStatus.SignedOut -> {
                    val ended = status.reason != null && status.reason != SignedOutReason.SIGNED_OUT
                    Text(stringResource(if (ended) R.string.acct_session_ended else R.string.acct_signed_out))
                    Button(onClick = onSignIn, modifier = Modifier.settingsRow(SettingsKeys.ACCOUNT_SIGN_IN)) { Text(stringResource(R.string.acct_sign_in)) }
                }
                AccountStatus.Guest -> {
                    Text(stringResource(R.string.acct_guest))
                    Button(onClick = onSignIn, modifier = Modifier.settingsRow(SettingsKeys.ACCOUNT_SIGN_IN)) { Text(stringResource(R.string.acct_sign_in)) }
                }
                AccountStatus.Registered -> {
                    Text(if (label != null) stringResource(R.string.acct_signed_in_as, label) else stringResource(R.string.acct_signed_in))
                    OutlinedButton(onClick = { confirming = true }, modifier = Modifier.settingsRow(SettingsKeys.ACCOUNT_SIGN_OUT)) { Text(stringResource(R.string.acct_sign_out)) }
                }
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.acct_sign_out_title)) },
            text = { Text(stringResource(R.string.acct_sign_out_message)) },
            confirmButton = {
                TextButton(onClick = { confirming = false; onSignOut() }) { Text(stringResource(R.string.acct_sign_out)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.pd_cancel)) } },
        )
    }
}

/** 426: the app is older than the platform minimum. Typing is unaffected; "Not now" returns to the app. */
@Composable
fun UpdateRequiredScreen(onOpenStore: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.upd_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.upd_body))
        Button(onClick = onOpenStore) { Text(stringResource(R.string.upd_button)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.upd_dismiss)) }
    }
}

/** Opens the app's store page (Play Store app, or the web page when no store app exists). */
fun openStorePage(context: Context) {
    val pkg = context.packageName
    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(market)
    } catch (_: android.content.ActivityNotFoundException) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
