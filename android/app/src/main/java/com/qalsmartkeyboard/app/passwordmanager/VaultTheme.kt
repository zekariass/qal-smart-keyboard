package com.qalsmartkeyboard.app.passwordmanager

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qalsmartkeyboard.app.R
import java.util.UUID
import com.qalsmartkeyboard.ime.R as ImeR

/**
 * Dark, branded design system for the password vault. The vault is a fixed dark surface on every keyboard theme, the
 * same approach as the sign-in screen and the paywall: near-black backdrop, dark cards and fields,
 * violet accents, light text. Palette values mirror `SignInDesign.kt` so the vault reads as the same product.
 */
object VaultColors {
    val Primary = Color(0xFF8B5CF6)
    /** Violet for text and links: [Primary] itself is under 4.5:1 on the dark cards (checked by VaultContrastTest). */
    val PrimaryText = Color(0xFFB9A0FF)
    val PrimaryDark = Color(0xFF7C3AED)
    val PrimarySoft = Color(0xFF2E2254)
    val PrimaryBorder = Color(0xFF5C4791)
    val Background = Color(0xFF09080F)
    val BackgroundTop = Color(0xFF09080F)
    val Surface = Color(0xFF1E1538)
    val SurfaceMuted = Color(0xFF251C42)
    val Border = Color(0xFF3B2C63)
    val TextPrimary = Color(0xFFF4F1FF)
    val TextSecondary = Color(0xFFB4A4DD)
    val Error = Color(0xFFFFB4AB)
    val ErrorSoft = Color(0xFF3A1B28)
    val ErrorBorder = Color(0xFF6B2E3E)
    val Success = Color(0xFF4ADE80)
    val Amber = Color(0xFFFBBF24)
    val DisabledFill = Color(0xFF2C2350)
    val GradientStart = Color(0xFF9D4EDD)
    val GradientEnd = Color(0xFF5A5AF0)
}

/** The brand gradient of the sign-in screen and paywall: primary buttons and selected segments. */
fun vaultGradientBrush(): Brush = Brush.linearGradient(listOf(VaultColors.GradientStart, VaultColors.GradientEnd))

/**
 * The vault's Material colour scheme. The vault is dark on every keyboard theme, so every Material colour that a screen does
 * not set itself (unchecked radio buttons, switch thumbs, snackbars, menus, ripples) comes from here and not from the light
 * scheme of a light keyboard theme (R3-17).
 */
internal val VaultColorScheme = darkColorScheme(
    primary = VaultColors.Primary,
    onPrimary = Color.White,
    primaryContainer = VaultColors.PrimarySoft,
    onPrimaryContainer = VaultColors.TextPrimary,
    secondary = VaultColors.PrimaryText,
    onSecondary = VaultColors.Background,
    secondaryContainer = VaultColors.PrimarySoft,
    onSecondaryContainer = VaultColors.TextPrimary,
    tertiary = VaultColors.Amber,
    onTertiary = VaultColors.Background,
    background = VaultColors.Background,
    onBackground = VaultColors.TextPrimary,
    surface = VaultColors.Surface,
    onSurface = VaultColors.TextPrimary,
    surfaceVariant = VaultColors.SurfaceMuted,
    onSurfaceVariant = VaultColors.TextSecondary,
    surfaceTint = VaultColors.Primary,
    inverseSurface = VaultColors.TextPrimary,
    inverseOnSurface = VaultColors.Background,
    inversePrimary = VaultColors.PrimaryDark,
    error = VaultColors.Error,
    onError = Color(0xFF601410),
    errorContainer = VaultColors.ErrorSoft,
    onErrorContainer = VaultColors.Error,
    outline = VaultColors.TextSecondary,
    outlineVariant = VaultColors.Border,
    scrim = Color.Black,
    surfaceBright = VaultColors.SurfaceMuted,
    surfaceDim = VaultColors.Background,
    surfaceContainerLowest = VaultColors.Background,
    surfaceContainerLow = VaultColors.Surface,
    surfaceContainer = VaultColors.Surface,
    surfaceContainerHigh = VaultColors.SurfaceMuted,
    surfaceContainerHighest = VaultColors.SurfaceMuted,
)

/** The vault backdrop: the same near-black surface as the rest of the application screens, with the vault's own Material colours. */
@Composable
fun VaultBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    MaterialTheme(colorScheme = VaultColorScheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        Box(modifier.fillMaxSize().background(VaultColors.Background)) {
            content()
        }
    }
}

/**
 * Copies text through the platform clipboard. Sensitive values (passwords, secure notes, the recovery key) are flagged
 * so the system hides the preview and are removed again after [VaultClipboard.CLEAR_AFTER_MS] if they are still on the
 * clipboard, so a later app or a clipboard-history keyboard cannot read them hours afterwards.
 */
fun copyToClipboard(context: Context, label: String, value: String, sensitive: Boolean = false) =
    VaultClipboard.copy(context, label, value, sensitive)

internal object VaultClipboard {
    const val CLEAR_AFTER_MS = 45_000L
    /** `ClipDescription.EXTRA_IS_SENSITIVE` (API 33); the same key is set on older versions, where it is simply ignored. */
    private val EXTRA_IS_SENSITIVE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE"
    private const val EXTRA_TOKEN = "com.qalsmartkeyboard.app.passwordmanager.CLIP_TOKEN"
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    /** The token of the sensitive clip this process put on the clipboard and still expects to be there. */
    @Volatile
    private var pending: String? = null
    private var listeningTo: ClipboardManager? = null

    fun copy(context: Context, label: String, value: String, sensitive: Boolean) {
        val manager = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, value)
        val token = if (sensitive) UUID.randomUUID().toString() else null
        if (token != null) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
                putString(EXTRA_TOKEN, token)
            }
        }
        listen(manager)
        pending = null
        manager.setPrimaryClip(clip)
        if (token != null) {
            pending = token
            handler.postDelayed({ clearIfStillOurs(manager, token) }, CLEAR_AFTER_MS)
        }
    }

    private fun listen(manager: ClipboardManager) {
        if (listeningTo === manager) return
        listeningTo = manager
        manager.addPrimaryClipChangedListener {
            val token = pending ?: return@addPrimaryClipChangedListener
            // Unreadable (another app is in front): decided at the deadline instead.
            val description = manager.primaryClipDescription ?: return@addPrimaryClipChangedListener
            if (description.extras?.getString(EXTRA_TOKEN) != token) pending = null // the user copied something else
        }
    }

    private fun clearIfStillOurs(manager: ClipboardManager, token: String) {
        if (pending != token) return
        pending = null
        val description = runCatching { manager.primaryClipDescription }.getOrNull()
        if (!shouldClear(description?.let { it.extras?.getString(EXTRA_TOKEN).orEmpty() }, token, Build.VERSION.SDK_INT)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.clearPrimaryClip()
        else manager.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    /**
     * Whether the deadline clears the clipboard. [tokenOnClip] is the token of the clip on the clipboard ("" for a clip
     * that has none), or null when Android does not let a background app read it (Android 10+, unless Zekey is the active
     * keyboard). A readable clip is cleared only when it is ours. An unreadable one (V2 L7): on Android 13+ it is left
     * alone, because the system hides the sensitive clip's preview and clears the clipboard by itself after a while, and a
     * blind clear could wipe something the person copied in another app since; below 13 nothing else would ever remove
     * the password, so it is cleared.
     */
    internal fun shouldClear(tokenOnClip: String?, token: String, sdk: Int): Boolean = when {
        tokenOnClip != null -> tokenOnClip == token
        else -> sdk < Build.VERSION_CODES.TIRAMISU
    }
}

@Composable
fun VaultPrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Button(
        onClick = onClick, enabled = enabled, shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = VaultColors.TextSecondary,
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape)
            .then(if (enabled) Modifier.background(vaultGradientBrush()) else Modifier.background(VaultColors.DisabledFill)),
    ) { Text(text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
}

@Composable
fun VaultSecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = VaultColors.Surface.copy(alpha = 0.45f),
            contentColor = VaultColors.TextPrimary,
            disabledContentColor = VaultColors.TextSecondary.copy(alpha = 0.6f),
        ),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (enabled) VaultColors.PrimaryBorder else VaultColors.Border),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(text, fontWeight = FontWeight.Medium, fontSize = 16.sp) }
}

@Composable
private fun vaultFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = VaultColors.Primary,
    unfocusedBorderColor = VaultColors.Border,
    focusedContainerColor = VaultColors.SurfaceMuted,
    unfocusedContainerColor = VaultColors.SurfaceMuted,
    focusedTextColor = VaultColors.TextPrimary,
    unfocusedTextColor = VaultColors.TextPrimary,
    focusedLabelColor = VaultColors.PrimaryText,
    unfocusedLabelColor = VaultColors.TextSecondary,
    focusedPlaceholderColor = VaultColors.TextSecondary.copy(alpha = 0.65f),
    unfocusedPlaceholderColor = VaultColors.TextSecondary.copy(alpha = 0.65f),
    focusedLeadingIconColor = VaultColors.TextSecondary,
    unfocusedLeadingIconColor = VaultColors.TextSecondary,
    focusedTrailingIconColor = VaultColors.TextSecondary,
    unfocusedTrailingIconColor = VaultColors.TextSecondary,
    cursorColor = VaultColors.Primary,
)

@Composable
fun VaultInput(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: @Composable (() -> Unit)? = null,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    focusRequester: FocusRequester? = null,
) {
    // The label sits in the field's own label slot, so TalkBack reads "label, edit box" for every field, password fields
    // included (R3-14); a separate Text above the field named nothing.
    OutlinedTextField(
        value, onValue,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = VaultColors.TextSecondary.copy(alpha = 0.7f)) } },
        singleLine = singleLine, minLines = minLines, isError = isError,
        shape = RoundedCornerShape(12.dp),
        colors = vaultFieldColors(),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon,
        modifier = modifier.fillMaxWidth().then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
    )
}

@Composable
fun VaultPasswordInput(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    visible: Boolean,
    modifier: Modifier = Modifier,
    /** When set, the keyboard's action key reads "Done" and calls this (unlock with Enter, R3-05). */
    onImeDone: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    onToggleVisible: () -> Unit,
) {
    VaultInput(
        value, onValue, label, modifier,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (onImeDone != null) ImeAction.Done else ImeAction.Default),
        keyboardActions = if (onImeDone != null) KeyboardActions(onDone = { onImeDone() }) else KeyboardActions.Default,
        focusRequester = focusRequester,
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    painterResource(if (visible) R.drawable.ic_vault_eye_off else R.drawable.ic_vault_eye),
                    contentDescription = stringResource(if (visible) R.string.pm_hide_password else R.string.pm_show_password),
                    tint = VaultColors.TextSecondary,
                )
            }
        },
    )
}

@Composable
fun VaultSearchInput(value: String, onValue: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value, onValue, singleLine = true,
        placeholder = { Text(placeholder, color = VaultColors.TextSecondary.copy(alpha = 0.7f)) },
        leadingIcon = { Icon(painterResource(ImeR.drawable.zk_ic_search), null, tint = VaultColors.TextSecondary, modifier = Modifier.size(20.dp)) },
        trailingIcon = {
            if (value.isNotEmpty()) IconButton(onClick = { onValue("") }) {
                Icon(painterResource(ImeR.drawable.zk_ic_x), stringResource(R.string.pm_clear_search), tint = VaultColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
        },
        shape = RoundedCornerShape(12.dp),
        colors = vaultFieldColors(),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Segmented pill control used for unlock-method tabs and the login/secure-note switch; the selected option takes the brand gradient. */
@Composable
fun VaultSegmentedControl(options: List<String>, selectedIndex: Int, modifier: Modifier = Modifier, role: Role = Role.Tab, onSelect: (Int) -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VaultColors.Surface)
            .border(1.dp, VaultColors.Border, RoundedCornerShape(12.dp)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
                    .then(if (selected) Modifier.background(vaultGradientBrush()) else Modifier)
                    .selectable(selected = selected, role = role) { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (selected) Color.White else VaultColors.TextSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    // Long translations and large fonts wrap to a second line instead of being cut off (R3-15).
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
fun VaultSectionCard(modifier: Modifier = Modifier, containerColor: Color = VaultColors.Surface, content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** Simple screen header: back arrow, centred-weight title, optional trailing actions. */
@Composable
fun VaultHeader(title: String, onBack: (() -> Unit)?, actions: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(painterResource(ImeR.drawable.zk_ic_arrow_left), stringResource(R.string.pm_back), tint = VaultColors.TextPrimary)
            }
        } else Spacer(Modifier.width(48.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = VaultColors.TextPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (actions != null) {
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        } else Spacer(Modifier.width(48.dp))
    }
}

@Composable
fun VaultBrandMark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(vaultGradientBrush())
                .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_vault_lock), null, tint = Color.White, modifier = Modifier.size(17.dp))
        }
        Text("Zekey", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = VaultColors.TextPrimary)
    }
}

/** Large shield badge used on welcome/sign-in/empty-state screens: the brand-gradient tile of the sign-in screen. */
@Composable
fun VaultShieldBadge(size: Int = 96) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(28.dp)).background(vaultGradientBrush())
            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(28.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(ImeR.drawable.zk_ic_shield), null,
            tint = Color.White,
            modifier = Modifier.size((size / 2).dp),
        )
    }
}

/**
 * The strength bar. [minLength] is the shortest password the screen accepts (the master password's): below it the bar says
 * "Too short" instead of a grade the policy would still refuse (R3-19).
 */
@Composable
fun VaultStrengthMeter(password: String, minLength: Int = 0) {
    val s = vaultStrengthOf(password)
    val tooShort = password.isNotEmpty() && password.length < minLength
    val weak = tooShort || password.length < 4 || s < 0.4f
    val label = when {
        tooShort -> stringResource(R.string.pm_strength_too_short)
        weak -> stringResource(R.string.pm_strength_weak)
        s < 0.65f -> stringResource(R.string.pm_strength_fair)
        s < 0.85f -> stringResource(R.string.pm_strength_good)
        else -> stringResource(R.string.pm_strength_strong)
    }
    val color = when {
        weak -> VaultColors.Error
        s < 0.65f -> VaultColors.Amber
        else -> VaultColors.Success
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.pm_password_strength), style = MaterialTheme.typography.labelLarge, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (password.isNotEmpty()) {
                Text(if (tooShort) label else "$label (${(s * 100).toInt()}%)", style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
            }
        }
        LinearProgressIndicator(
            progress = { s },
            color = color,
            trackColor = VaultColors.SurfaceMuted,
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
        )
    }
}

fun vaultStrengthOf(p: String): Float {
    if (p.isEmpty()) return 0f
    var variety = 0
    if (p.any { it.isLowerCase() }) variety++
    if (p.any { it.isUpperCase() }) variety++
    if (p.any { it.isDigit() }) variety++
    if (p.any { !it.isLetterOrDigit() }) variety++
    return ((p.length / 16f).coerceAtMost(1f) * 0.65f + variety / 4f * 0.35f).coerceIn(0f, 1f)
}

/** Reference-style checklist row: green check when satisfied, neutral dot otherwise. */
@Composable
fun VaultChecklistItem(label: String, satisfied: Boolean) {
    // The tick or the empty ring is the only sign of the state besides colour: say it in words too.
    val state = stringResource(if (satisfied) R.string.pm_check_done else R.string.pm_check_not_done)
    Row(
        Modifier.semantics(mergeDescendants = true) { stateDescription = state },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (satisfied) {
            Surface(shape = CircleShape, color = VaultColors.Success, modifier = Modifier.size(18.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(ImeR.drawable.zk_ic_check), null, tint = VaultColors.Background, modifier = Modifier.size(12.dp))
                }
            }
        } else {
            Box(Modifier.size(18.dp).border(1.5.dp, VaultColors.Border, CircleShape))
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = if (satisfied) VaultColors.Success else VaultColors.TextSecondary)
    }
}

@Composable
fun VaultSwitchRow(title: String, checked: Boolean, onChecked: (Boolean) -> Unit, subtitle: String? = null, modifier: Modifier = Modifier) {
    // The whole row is the switch: one focus stop that reads the title and the state, and a large touch target (R3-14).
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChecked),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary) }
        }
        Switch(
            checked, null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = VaultColors.Primary,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = VaultColors.SurfaceMuted,
                uncheckedBorderColor = VaultColors.Border,
            ),
        )
    }
}

@Composable
fun VaultConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = VaultColors.Surface,
        title = { Text(title, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary) },
        text = { Text(body, color = VaultColors.TextSecondary) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = if (destructive) VaultColors.Error else VaultColors.PrimaryText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary) } },
    )
}

/** A problem the screen reports: announced when it appears (live region) and marked by an icon as well as by colour. */
@Composable
fun VaultErrorBanner(message: String) {
    Surface(color = VaultColors.ErrorSoft, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ic_vault_warning), null, tint = VaultColors.Error, modifier = Modifier.size(18.dp))
            Text(message, color = VaultColors.Error, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Centred empty-state block: icon, title, body, optional action. */
@Composable
fun VaultEmptyState(
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    // Scrolls, so a short landscape screen or a large font never hides the buttons (R3-15).
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        VaultShieldBadge(88)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(6.dp))
        Text(body, textAlign = TextAlign.Center, color = VaultColors.TextSecondary)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            VaultPrimaryButton(actionLabel, onClick = onAction, modifier = Modifier.fillMaxWidth(0.7f))
        }
        if (secondaryLabel != null && onSecondary != null) {
            Spacer(Modifier.height(10.dp))
            VaultSecondaryButton(secondaryLabel, onClick = onSecondary, modifier = Modifier.fillMaxWidth(0.7f))
        }
    }
}

/** Small chip-like badge used for category/favourite markers on the detail screen. */
@Composable
fun VaultBadge(text: String, icon: Painter? = null, tint: Color = VaultColors.TextSecondary) {
    Surface(shape = RoundedCornerShape(8.dp), color = VaultColors.SurfaceMuted, border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            icon?.let { Icon(it, null, tint = tint, modifier = Modifier.size(13.dp)) }
            Text(text, fontSize = 12.sp, color = tint, fontWeight = FontWeight.Medium)
        }
    }
}

/** Chevron navigation row used in security settings. */
@Composable
fun VaultNavRow(title: String, subtitle: String? = null, icon: Painter? = null, iconTint: Color = VaultColors.Primary, danger: Boolean = false, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            icon?.let {
                Surface(shape = RoundedCornerShape(10.dp), color = if (danger) VaultColors.ErrorSoft else VaultColors.PrimarySoft, modifier = Modifier.size(38.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(it, null, tint = iconTint, modifier = Modifier.size(19.dp)) }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (danger) VaultColors.Error else VaultColors.TextPrimary)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (danger) VaultColors.Error.copy(alpha = 0.75f) else VaultColors.TextSecondary) }
            }
            Icon(painterResource(ImeR.drawable.zk_ic_arrow_right), null, tint = if (danger) VaultColors.Error.copy(alpha = 0.6f) else VaultColors.TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun VaultBusyOverlay() {
    Box(Modifier.fillMaxSize().background(VaultColors.Background.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = VaultColors.Primary)
    }
}
