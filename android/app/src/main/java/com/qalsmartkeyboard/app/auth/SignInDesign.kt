package com.qalsmartkeyboard.app.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.ime.R as ImeR

/**
 * The sign-in screen's palette: fixed dark surfaces rather than theme colours, with purple reserved for
 * accents and important actions — the auth screen is a branded dark surface on every keyboard theme.
 */
private val AuthGradientStart = Color(0xFF9D4EDD)
private val AuthGradientEnd = Color(0xFF5A5AF0)
internal val AuthOnAccent = Color.White
internal val AuthBgTop = Color(0xFF09080F)
internal val AuthBgBottom = Color(0xFF09080F)
internal val AuthAccent = Color(0xFF8B5CF6)
internal val AuthText = Color(0xFFF4F1FF)
internal val AuthTextMuted = Color(0xFFB4A4DD)
internal val AuthFieldFill = Color(0xFF251C42)
internal val AuthFieldBorder = Color(0xFF4E3D7D)
internal val AuthFieldFocused = Color(0xFF9D7BFF)
internal val AuthControlFill = Color(0xFF1E1538)
internal val AuthControlBorder = Color(0xFF3B2C63)
internal val AuthOutline = Color(0xFF5C4791)
internal val AuthDisabledFill = Color(0xFF2C2350)
internal val AuthErrorText = Color(0xFFFFB4AB)
internal val AuthNoticeText = Color(0xFF9D8CFF)

internal fun authGradientBrush(): Brush = Brush.linearGradient(listOf(AuthGradientStart, AuthGradientEnd))

/** The full-bleed backdrop: the same near-black surface as the rest of the application setup screens. */
@Composable
internal fun AuthBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.background(AuthBgBottom)) {
        content()
    }
}

/**
 * The branded dark container the pane draws on when embedded in a themed screen (the onboarding account step):
 * same backdrop as the standalone screen, rounded with a soft border, so the fixed light text stays readable.
 */
@Composable
internal fun AuthSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.verticalGradient(listOf(AuthBgTop, AuthBgBottom)))
            .border(1.dp, AuthControlBorder, RoundedCornerShape(24.dp))
            .padding(horizontal = 20.dp, vertical = 18.dp),
        content = content,
    )
}

/** The standalone sign-in screen (images/auth-screen.png): backdrop, branding header, pane, and the back pill. */
@Composable
fun SignInRoute(
    state: SignInState,
    actions: SignInActions,
    googleAvailable: Boolean,
    guestAvailable: Boolean,
    hasGuestSession: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    guestFirst: Boolean = false,
) {
    SignInStepBackHandler(state.step, actions)
    AuthBackground(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 12.dp),
        ) {
            AuthHeader()
            Spacer(Modifier.height(4.dp))
            SignInPane(state, actions, googleAvailable, guestAvailable, hasGuestSession, Modifier.fillMaxWidth(), guestFirst = guestFirst)
            if (state.step != SignInStep.DONE) {
                Spacer(Modifier.height(10.dp))
                AuthBackButton(onClick = onBack)
            }
        }
    }
}

/** The branding above the form: the app icon tile with its badge and the app name. */
@Composable
internal fun AuthHeader(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                Modifier.size(58.dp).clip(RoundedCornerShape(18.dp)).background(authGradientBrush())
                    .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(ImeR.drawable.zk_ic_keyboard), contentDescription = null, tint = AuthOnAccent, modifier = Modifier.size(30.dp))
            }
            Box(
                Modifier.offset(x = 5.dp, y = (-5).dp).size(22.dp).clip(CircleShape)
                    .background(Color.White).border(1.dp, AuthControlBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(ImeR.drawable.zk_ic_crown), contentDescription = null, tint = AuthAccent, modifier = Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.si_brand),
            color = AuthText,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

/** "Sync your data / Keep your settings / Access premium" — why a guest should sign in. */
@Composable
internal fun GuestBenefits(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BenefitItem(ImeR.drawable.zk_ic_sparkles, R.string.si_benefit_sync, Modifier.weight(1f))
        BenefitItem(R.drawable.ic_settings_tune, R.string.si_benefit_settings, Modifier.weight(1f))
        BenefitItem(ImeR.drawable.zk_ic_crown, R.string.si_benefit_premium, Modifier.weight(1f))
    }
}

@Composable
private fun BenefitItem(icon: Int, label: Int, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(AuthControlFill)
                .border(1.dp, AuthControlBorder, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = AuthFieldFocused, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(label),
            color = AuthTextMuted,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** "Phone | Email" — the reference's pill segmented control; the selected option takes the brand gradient. */
@Composable
internal fun AuthMethodSelector(method: SignInMethod, onMethod: (SignInMethod) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(AuthControlFill)
            .border(1.dp, AuthControlBorder, RoundedCornerShape(28.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AuthSegment(method == SignInMethod.PHONE, ImeR.drawable.zk_ic_phone, R.string.si_method_phone, Modifier.weight(1f)) { onMethod(SignInMethod.PHONE) }
        AuthSegment(method == SignInMethod.EMAIL, ImeR.drawable.zk_ic_mail, R.string.si_method_email, Modifier.weight(1f)) { onMethod(SignInMethod.EMAIL) }
    }
}

@Composable
private fun AuthSegment(selected: Boolean, icon: Int, label: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(24.dp))
            .then(if (selected) Modifier.background(authGradientBrush()) else Modifier)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (selected) AuthOnAccent else AuthTextMuted
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(label),
            color = tint,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

/** The rounded lavender fields of the design: dark fill, soft purple border that brightens on focus. */
@Composable
internal fun authTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = AuthText,
    unfocusedTextColor = AuthText,
    disabledTextColor = AuthTextMuted,
    focusedContainerColor = AuthFieldFill,
    unfocusedContainerColor = AuthFieldFill,
    disabledContainerColor = AuthFieldFill.copy(alpha = 0.6f),
    cursorColor = AuthFieldFocused,
    focusedBorderColor = AuthFieldFocused,
    unfocusedBorderColor = AuthFieldBorder,
    disabledBorderColor = AuthFieldBorder.copy(alpha = 0.5f),
    focusedLabelColor = AuthFieldFocused,
    unfocusedLabelColor = AuthTextMuted,
    disabledLabelColor = AuthTextMuted.copy(alpha = 0.6f),
    focusedPlaceholderColor = AuthTextMuted.copy(alpha = 0.65f),
    unfocusedPlaceholderColor = AuthTextMuted.copy(alpha = 0.65f),
    focusedLeadingIconColor = AuthTextMuted,
    unfocusedLeadingIconColor = AuthTextMuted,
    focusedTrailingIconColor = AuthTextMuted,
    unfocusedTrailingIconColor = AuthTextMuted,
)

/** The full-width gradient action ("Send code", "Sign in with email", "Verify", ...). */
@Composable
internal fun PrimaryAuthButton(
    label: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    busy: Boolean = false,
) {
    val shape = RoundedCornerShape(28.dp)
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = AuthOnAccent,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = AuthTextMuted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 50.dp).clip(shape)
            .then(if (enabled) Modifier.background(authGradientBrush()) else Modifier.background(AuthDisabledFill)),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AuthOnAccent)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

/** The secondary outlined action ("Send a new code", "Continue as guest", "Back"). */
@Composable
internal fun AuthOutlineButton(
    label: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.dp, if (enabled) AuthOutline else AuthControlBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = AuthControlFill.copy(alpha = 0.45f),
            contentColor = AuthText,
            disabledContentColor = AuthTextMuted.copy(alpha = 0.6f),
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp),
        modifier = modifier,
    ) {
        icon?.let {
            Icon(painterResource(it), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
    }
}

/** "Continue with Google" — the official multicolour mark on the reference's dark outlined button. */
@Composable
internal fun GoogleSignInButton(enabled: Boolean, busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, AuthOutline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = AuthControlFill,
            contentColor = AuthText,
            disabledContentColor = AuthTextMuted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 50.dp),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AuthTextMuted)
        } else {
            // The brand mark must keep its colours (unmodified): no tint.
            Icon(painterResource(R.drawable.ic_google), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.si_google), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
    }
}

/** The "or" separator between the primary action and Google sign-in: thin lines either side of the label. */
@Composable
internal fun AuthDivider(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider(Modifier.weight(1f), color = AuthControlBorder)
        Text(stringResource(R.string.si_or), color = AuthTextMuted, style = MaterialTheme.typography.bodyMedium)
        HorizontalDivider(Modifier.weight(1f), color = AuthControlBorder)
    }
}

/** The reference's small back pill at the bottom left of the screen. */
@Composable
internal fun AuthBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, AuthOutline),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = AuthControlFill.copy(alpha = 0.45f), contentColor = AuthText),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        modifier = modifier,
    ) {
        Icon(painterResource(ImeR.drawable.zk_ic_arrow_left), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.onb_back), style = MaterialTheme.typography.titleSmall)
    }
}
