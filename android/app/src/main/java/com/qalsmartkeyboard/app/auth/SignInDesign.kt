package com.qalsmartkeyboard.app.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.R as ImeR

/**
 * The sign-in screen's palette (U4.4): the Zekey tokens of the app theme, so the screen follows the light or dark app
 * theme like every other page. Purple stays the one accent; the AI gradient is not used here (U-R2).
 */
internal val AuthOnAccent: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.textOnAccent
internal val AuthBg: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
internal val AuthAccent: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.accent
internal val AuthText: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.textPrimary
internal val AuthTextMuted: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.textSecondary
internal val AuthFieldFill: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface
internal val AuthFieldBorder: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.borderDefault
internal val AuthFieldFocused: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.accent
internal val AuthControlFill: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.surfaceMuted
internal val AuthControlBorder: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.borderSubtle
internal val AuthOutline: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.borderDefault
internal val AuthDisabledFill: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.surfaceMuted
internal val AuthErrorText: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.danger
internal val AuthNoticeText: Color @Composable @ReadOnlyComposable get() = ZekeyTheme.colors.accentOnSoft

/** The full-bleed page background of the sign-in screen. */
@Composable
internal fun AuthBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.background(AuthBg)) {
        content()
    }
}

/**
 * The standalone sign-in screen (Figma 32:584). The chooser shows a close button, the Zekey tile, the title and the
 * sentence, the three methods, the terms line and "Not now" at the bottom; a method's form and the code steps show a
 * back arrow instead of the close button. The caller decides which of the two via [chooser].
 */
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
    // The chooser is the first thing shown; picking Phone or Email shows that form (Back returns to the chooser). A saved
    // or restored flow past the options step shows its step directly.
    var chooser by rememberSaveable { mutableStateOf(true) }
    val atOptions = state.step == SignInStep.OPTIONS
    BackHandler(enabled = atOptions && !chooser) { chooser = true }
    val showChooser = chooser && atOptions
    AuthBackground(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            if (state.step != SignInStep.DONE) {
                Row(Modifier.fillMaxWidth().padding(horizontal = ZekeySpacing.s4, vertical = ZekeySpacing.s8)) {
                    if (showChooser) {
                        AuthTopButton(ImeR.drawable.zk_ic_x, stringResource(R.string.si_close), onClick = onBack)
                    } else {
                        AuthTopButton(ImeR.drawable.zk_ic_arrow_left, stringResource(R.string.zk_back), mirror = true) {
                            when {
                                atOptions -> chooser = true
                                state.step == SignInStep.RESET_CODE -> actions.onForgot()
                                else -> actions.onChangeNumber()
                            }
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = ZekeySpacing.s24, vertical = ZekeySpacing.s16),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (atOptions) {
                        AuthHeader(compact = !showChooser, method = state.method)
                        Spacer(Modifier.height(ZekeySpacing.s24))
                    }
                    SignInPane(
                        state, actions, googleAvailable, guestAvailable, hasGuestSession, Modifier.fillMaxWidth(),
                        guestFirst = guestFirst,
                        chooser = showChooser,
                        compactOptions = atOptions && !showChooser,
                        onChooseMethod = { chooser = false },
                    )
                }
            }
            if (showChooser) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).padding(bottom = ZekeySpacing.s8),
                ) {
                    Text(
                        stringResource(R.string.si_not_now),
                        color = AuthAccent,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

/** The close or back button at the top left: a 48 dp target with a spoken name. */
@Composable
private fun AuthTopButton(icon: Int, description: String, mirror: Boolean = false, onClick: () -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(
            painterResource(icon),
            contentDescription = description,
            tint = ZekeyTheme.colors.iconDefault,
            modifier = Modifier.size(24.dp).then(if (mirror && rtl) Modifier.scale(scaleX = -1f, scaleY = 1f) else Modifier),
        )
    }
}

/**
 * The branding above the chooser: the Zekey tile (a violet rounded square with a "Z"), the title and the one sentence
 * that says what an account is for. [compact] (a method's form) keeps the tile off and shows the method as the title.
 */
@Composable
internal fun AuthHeader(compact: Boolean, method: SignInMethod, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!compact) {
            Box(
                Modifier.size(72.dp).clip(RoundedCornerShape(22.dp)).background(AuthAccent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Z",
                    color = AuthOnAccent,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(ZekeySpacing.s16))
        }
        Text(
            stringResource(
                when {
                    !compact -> R.string.si_chooser_title
                    method == SignInMethod.EMAIL -> R.string.si_continue_email
                    else -> R.string.si_continue_phone
                },
            ),
            color = AuthText,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
        if (!compact) {
            Spacer(Modifier.height(ZekeySpacing.s8))
            Text(
                stringResource(R.string.si_chooser_body),
                color = AuthTextMuted,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** One of the three methods on the chooser: an outlined 56 dp pill with an icon and a centred label. */
@Composable
internal fun AuthMethodButton(
    label: Int,
    icon: Int?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    tintIcon: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, AuthOutline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = AuthFieldFill,
            contentColor = AuthText,
            disabledContentColor = AuthTextMuted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AuthTextMuted)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = if (tintIcon) LocalContentColor.current else Color.Unspecified, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

/** "By continuing you accept the Terms of use and the Privacy notice." with both names as links. */
@Composable
internal fun AuthTermsLine(modifier: Modifier = Modifier) {
    val terms = stringResource(R.string.si_terms_link)
    val privacy = stringResource(R.string.si_privacy_link)
    val sentence = stringResource(R.string.si_terms, terms, privacy)
    val termsUrl = stringResource(R.string.terms_url)
    val privacyUrl = stringResource(R.string.privacy_notice_url)
    val linkStyle = TextLinkStyles(SpanStyle(color = AuthAccent, textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        append(sentence)
        for ((name, url) in listOf(terms to termsUrl, privacy to privacyUrl)) {
            val at = sentence.indexOf(name)
            if (at >= 0) addLink(LinkAnnotation.Url(url, linkStyle), at, at + name.length)
        }
    }
    Text(
        text,
        color = AuthTextMuted,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth(),
    )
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

/** The full-width accent action ("Send code", "Sign in with email", "Verify", ...). */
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
            containerColor = AuthAccent,
            contentColor = AuthOnAccent,
            disabledContainerColor = AuthDisabledFill,
            disabledContentColor = AuthTextMuted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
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
            containerColor = AuthFieldFill,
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

/** "Continue with Google": Google's multicolour "G" mark (unmodified, no tint) on the outlined method button. */
@Composable
internal fun GoogleSignInButton(enabled: Boolean, busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AuthMethodButton(R.string.si_google, R.drawable.ic_google, enabled, onClick, modifier, busy = busy, tintIcon = false)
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
