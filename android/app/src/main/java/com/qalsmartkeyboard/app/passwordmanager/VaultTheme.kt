package com.qalsmartkeyboard.app.passwordmanager

import android.content.ClipData
import com.qalsmartkeyboard.app.ui.components.linesFor
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.components.ZekeyIcons
import com.qalsmartkeyboard.app.ui.theme.DarkZekeyColors
import com.qalsmartkeyboard.app.ui.theme.LightZekeyColors
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import com.qalsmartkeyboard.app.ui.theme.ZekeyColors
import java.util.UUID
import com.qalsmartkeyboard.ime.R as ImeR

/**
 * The vault's colours. Since U5.1 the vault follows the app's light or dark theme (design tokens, not a fixed dark surface):
 * every [VaultColors] value reads the palette of the nearest [VaultBackdrop]. Two palettes exist, [VaultPalette.Light] and
 * [VaultPalette.Dark]; both are checked for contrast by VaultContrastTest.
 */
@Immutable
internal class VaultPalette(
    val primary: Color,
    /** Violet for text and links on [background], [surface] and the soft tiles. */
    val primaryText: Color,
    val primaryDark: Color,
    val primarySoft: Color,
    val primaryBorder: Color,
    val background: Color,
    val surface: Color,
    val surfaceMuted: Color,
    /** Hairlines of cards and dividers. */
    val border: Color,
    /** The outline of an input field. */
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    /** Red readable as text (4.5:1) on every vault surface. */
    val error: Color,
    val errorSoft: Color,
    val errorBorder: Color,
    val success: Color,
    val successSoft: Color,
    /** Amber readable as text on every vault surface. */
    val amber: Color,
    val warningSoft: Color,
    /** The favourite star: an icon, so 3:1 is enough. */
    val star: Color,
    /** The generated password's digits and symbols (large text, 3:1). */
    val digit: Color,
    val symbol: Color,
    val isDark: Boolean,
) {
    companion object {
        val Light = of(
            LightZekeyColors, background = Color(0xFFFAFAFC), surface = Color(0xFFFFFFFF),
            error = Color(0xFFC4262B), success = Color(0xFF13763A), amber = Color(0xFF8A5A00), star = Color(0xFFB86E00),
            digit = Color(0xFF2563EB), symbol = Color(0xFF7E22CE),
        )
        val Dark = of(
            DarkZekeyColors, background = Color(0xFF111115), surface = Color(0xFF1A1A20),
            error = Color(0xFFFF8A8E), success = Color(0xFF4ADE80), amber = Color(0xFFFBBF24), star = Color(0xFFFBBF24),
            digit = Color(0xFF6CA6FF), symbol = Color(0xFFC4A1FF),
        )

        private fun of(
            z: ZekeyColors, background: Color, surface: Color, error: Color, success: Color, amber: Color, star: Color,
            digit: Color, symbol: Color,
        ) = VaultPalette(
            primary = z.accent,
            primaryText = if (z.isDark) z.accentOnSoft else z.accent,
            primaryDark = z.accentPressed,
            primarySoft = z.accentSoft,
            primaryBorder = z.accent,
            background = background,
            surface = surface,
            surfaceMuted = z.surfaceMuted,
            border = z.borderSubtle,
            borderStrong = z.borderDefault,
            textPrimary = z.textPrimary,
            textSecondary = z.textSecondary,
            error = error,
            errorSoft = z.dangerSoft,
            errorBorder = z.danger.copy(alpha = 0.4f),
            success = success,
            successSoft = z.successSoft,
            amber = amber,
            warningSoft = z.warningSoft,
            star = star,
            digit = digit,
            symbol = symbol,
            isDark = z.isDark,
        )
    }
}

internal val LocalVaultPalette = staticCompositionLocalOf { VaultPalette.Light }

/**
 * Colours for the vault screens, read from the surrounding [VaultBackdrop]. Each value is composable: read it while
 * composing (a click handler or a draw lambda needs a local copy first).
 */
object VaultColors {
    val Primary: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.primary
    /** Violet for text and links: [Primary] itself is only guaranteed 3:1 (icons), this one 4.5:1 (checked by VaultContrastTest). */
    val PrimaryText: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.primaryText
    val PrimaryDark: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.primaryDark
    val PrimarySoft: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.primarySoft
    val PrimaryBorder: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.primaryBorder
    val Background: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.background
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.surface
    val SurfaceMuted: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.surfaceMuted
    val Border: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.border
    val BorderStrong: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.borderStrong
    val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.textPrimary
    val TextSecondary: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.textSecondary
    val Error: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.error
    val ErrorSoft: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.errorSoft
    val ErrorBorder: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.errorBorder
    val Success: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.success
    val SuccessSoft: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.successSoft
    val Amber: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.amber
    val WarningSoft: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.warningSoft
    val Star: Color @Composable @ReadOnlyComposable get() = LocalVaultPalette.current.star
}

/**
 * The vault backdrop: the app's background colour with the app theme (light or dark) and the vault palette for it. [dark]
 * null follows the system setting; the in-app host passes the app's own choice. The autofill and keyboard unlock screens
 * use the same backdrop, so they follow the system setting.
 */
@Composable
fun VaultBackdrop(modifier: Modifier = Modifier, dark: Boolean? = null, content: @Composable BoxScope.() -> Unit) {
    val isDark = dark ?: isSystemInDarkTheme()
    QalSmartKeyboardTheme(darkTheme = isDark) {
        CompositionLocalProvider(LocalVaultPalette provides if (isDark) VaultPalette.Dark else VaultPalette.Light) {
            Box(modifier.fillMaxSize().background(VaultColors.Background)) {
                content()
            }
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
    ZekeyButton(text, onClick, modifier.fillMaxWidth(), ZekeyButtonVariant.Primary, enabled = enabled)
}

@Composable
fun VaultSecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    ZekeyButton(text, onClick, modifier.fillMaxWidth(), ZekeyButtonVariant.Secondary, enabled = enabled)
}

@Composable
private fun vaultFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = VaultColors.Primary,
    unfocusedBorderColor = VaultColors.BorderStrong,
    errorBorderColor = VaultColors.Error,
    focusedContainerColor = VaultColors.Surface,
    unfocusedContainerColor = VaultColors.Surface,
    errorContainerColor = VaultColors.Surface,
    focusedTextColor = VaultColors.TextPrimary,
    unfocusedTextColor = VaultColors.TextPrimary,
    errorTextColor = VaultColors.TextPrimary,
    focusedLabelColor = VaultColors.PrimaryText,
    unfocusedLabelColor = VaultColors.TextSecondary,
    errorLabelColor = VaultColors.Error,
    focusedPlaceholderColor = VaultColors.TextSecondary.copy(alpha = 0.75f),
    unfocusedPlaceholderColor = VaultColors.TextSecondary.copy(alpha = 0.75f),
    focusedLeadingIconColor = VaultColors.TextSecondary,
    unfocusedLeadingIconColor = VaultColors.TextSecondary,
    focusedTrailingIconColor = VaultColors.TextSecondary,
    unfocusedTrailingIconColor = VaultColors.TextSecondary,
    errorTrailingIconColor = VaultColors.TextSecondary,
    errorSupportingTextColor = VaultColors.Error,
    cursorColor = VaultColors.Primary,
    errorCursorColor = VaultColors.Error,
)

/**
 * A text field with its label inside the field (TalkBack reads "label, edit box"). [supportingText] is a line under the
 * field, announced when it appears; with [isError] the field is drawn in its Error state (red outline, red message).
 */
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
    supportingText: String? = null,
) {
    // The label sits in the field's own label slot, so TalkBack reads "label, edit box" for every field, password fields
    // included (R3-14); a separate Text above the field named nothing.
    OutlinedTextField(
        value, onValue,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = VaultColors.TextSecondary.copy(alpha = 0.75f)) } },
        supportingText = supportingText?.let { message -> { Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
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
    /** A problem with this field, shown in its Error state under it (the unlock screen's wrong password). */
    errorText: String? = null,
    onToggleVisible: () -> Unit,
) {
    VaultInput(
        value, onValue, label, modifier,
        isError = errorText != null,
        supportingText = errorText,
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

/** The search field of the list: a pill on the muted fill, with a clear button once something is typed. */
@Composable
fun VaultSearchInput(value: String, onValue: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value, onValue, singleLine = true,
        placeholder = { Text(placeholder, color = VaultColors.TextSecondary) },
        leadingIcon = { Icon(painterResource(ImeR.drawable.zk_ic_search), null, tint = VaultColors.TextSecondary, modifier = Modifier.size(20.dp)) },
        trailingIcon = {
            if (value.isNotEmpty()) IconButton(onClick = { onValue("") }) {
                Icon(painterResource(ImeR.drawable.zk_ic_x), stringResource(R.string.pm_clear_search), tint = VaultColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
        },
        shape = RoundedCornerShape(24.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = VaultColors.Primary,
            unfocusedBorderColor = Color.Transparent,
            focusedContainerColor = VaultColors.SurfaceMuted,
            unfocusedContainerColor = VaultColors.SurfaceMuted,
            focusedTextColor = VaultColors.TextPrimary,
            unfocusedTextColor = VaultColors.TextPrimary,
            cursorColor = VaultColors.Primary,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * A filter chip of the list and the detail screen: the chosen one is filled with the accent colour and carries a tick as
 * well (colour alone is not a sign), and [selected] is in its semantics. 36 dp tall, with a 48 dp touch target.
 */
@Composable
fun VaultChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: Painter? = null,
    iconTint: Color = VaultColors.TextSecondary,
    enabled: Boolean = true,
) {
    val container = if (selected) VaultColors.Primary else VaultColors.Surface
    val content = if (selected) Color.White else VaultColors.TextPrimary
    val outline = if (selected) VaultColors.Primary else VaultColors.BorderStrong
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 36.dp)
            .clip(CircleShape)
            .background(container)
            .border(1.dp, outline, CircleShape)
            .selectable(selected = selected, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) Icon(painterResource(ImeR.drawable.zk_ic_check), null, tint = content, modifier = Modifier.size(14.dp))
        else if (leadingIcon != null) Icon(leadingIcon, null, tint = iconTint, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = content, maxLines = linesFor(1))
    }
}

/** Segmented pill control used for the login/secure-note switch and the auto-lock choices; the selected option is filled with the accent colour. */
@Composable
fun VaultSegmentedControl(options: List<String>, selectedIndex: Int, modifier: Modifier = Modifier, role: Role = Role.Tab, onSelect: (Int) -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VaultColors.SurfaceMuted).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
                    .then(if (selected) Modifier.background(VaultColors.Primary) else Modifier)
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
                    maxLines = linesFor(2),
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
        border = BorderStroke(1.dp, VaultColors.Border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** Simple screen header: back arrow, title, optional trailing actions. */
@Composable
fun VaultHeader(title: String, onBack: (() -> Unit)?, actions: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(ZekeyIcons.Back.painter(), stringResource(R.string.pm_back), tint = VaultColors.TextPrimary)
            }
        } else Spacer(Modifier.width(12.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = VaultColors.TextPrimary,
            maxLines = linesFor(2),
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
        )
        if (actions != null) Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
fun VaultBrandMark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(VaultColors.PrimarySoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(ImeR.drawable.zk_ic_lock), null, tint = VaultColors.Primary, modifier = Modifier.size(17.dp))
        }
        Text("Zekey", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = VaultColors.TextPrimary)
    }
}

/** Large shield tile used on welcome/sign-in/empty-state screens: the accent icon on the soft accent fill. */
@Composable
fun VaultShieldBadge(size: Int = 96) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size / 3.4f).dp)).background(VaultColors.PrimarySoft),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(ImeR.drawable.zk_ic_shield), null,
            tint = VaultColors.Primary,
            modifier = Modifier.size((size / 2).dp),
        )
    }
}

/** How strong a password reads, for the meter and for the list's security card. */
internal enum class VaultStrengthLevel(val segments: Int) { TOO_SHORT(1), WEAK(1), FAIR(2), GOOD(3), STRONG(4) }

internal object VaultStrength {
    /**
     * The level of [password], or null when it is empty. [minLength] is the shortest password the screen accepts (the master
     * password's): below it the level is [VaultStrengthLevel.TOO_SHORT] instead of a grade the policy would still refuse (R3-19).
     */
    fun levelOf(password: String, minLength: Int = 0): VaultStrengthLevel? {
        if (password.isEmpty()) return null
        val s = vaultStrengthOf(password)
        return when {
            password.length < minLength -> VaultStrengthLevel.TOO_SHORT
            password.length < 4 || s < 0.4f -> VaultStrengthLevel.WEAK
            s < 0.65f -> VaultStrengthLevel.FAIR
            s < 0.85f -> VaultStrengthLevel.GOOD
            else -> VaultStrengthLevel.STRONG
        }
    }

    fun isWeak(password: String): Boolean = levelOf(password).let { it == VaultStrengthLevel.WEAK || it == VaultStrengthLevel.TOO_SHORT }
}

/**
 * The strength meter: four segments and the grade in words. [showTitle] adds the "Password strength" heading (the editor); the
 * detail screen and the generator show only the bar and its grade. Nothing of the password is read out or kept.
 */
@Composable
fun VaultStrengthMeter(password: String, minLength: Int = 0, showTitle: Boolean = true, modifier: Modifier = Modifier) {
    val level = VaultStrength.levelOf(password, minLength)
    val label = when (level) {
        null -> null
        VaultStrengthLevel.TOO_SHORT -> stringResource(R.string.pm_strength_too_short)
        VaultStrengthLevel.WEAK -> stringResource(R.string.pm_strength_weak)
        VaultStrengthLevel.FAIR -> stringResource(R.string.pm_strength_fair)
        VaultStrengthLevel.GOOD -> stringResource(R.string.pm_strength_good)
        VaultStrengthLevel.STRONG -> stringResource(R.string.pm_strength_strong)
    }
    val color = when (level) {
        null -> VaultColors.TextSecondary
        VaultStrengthLevel.TOO_SHORT, VaultStrengthLevel.WEAK -> VaultColors.Error
        VaultStrengthLevel.FAIR -> VaultColors.Amber
        else -> VaultColors.Success
    }
    val empty = VaultColors.SurfaceMuted
    val title = stringResource(R.string.pm_password_strength)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showTitle) Text(title, style = MaterialTheme.typography.labelLarge, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                if (label != null) stateDescription = label
            },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val filled = level?.segments ?: 0
            for (i in 1..4) {
                Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(if (i <= filled) color else empty))
            }
            if (label != null) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
            }
        }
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
                    Icon(painterResource(ImeR.drawable.zk_ic_check), null, tint = VaultColors.Surface, modifier = Modifier.size(12.dp))
                }
            }
        } else {
            Box(Modifier.size(18.dp).border(1.5.dp, VaultColors.BorderStrong, CircleShape))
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
                checkedBorderColor = VaultColors.Primary,
                uncheckedTrackColor = VaultColors.BorderStrong,
                uncheckedThumbColor = Color.White,
                uncheckedBorderColor = VaultColors.BorderStrong,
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

/** A pill marker such as the category on the detail screen (not a control; the filter chips are [VaultChip]). */
@Composable
fun VaultBadge(text: String, icon: Painter? = null, tint: Color = VaultColors.TextSecondary) {
    Surface(shape = CircleShape, color = VaultColors.Surface, contentColor = tint, border = BorderStroke(1.dp, VaultColors.BorderStrong)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            icon?.let { Icon(it, null, tint = tint, modifier = Modifier.size(13.dp)) }
            Text(text, style = MaterialTheme.typography.labelMedium, color = VaultColors.TextPrimary)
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
                    Box(contentAlignment = Alignment.Center) { Icon(it, null, tint = if (danger) VaultColors.Error else iconTint, modifier = Modifier.size(19.dp)) }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (danger) VaultColors.Error else VaultColors.TextPrimary)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (danger) VaultColors.Error.copy(alpha = 0.85f) else VaultColors.TextSecondary) }
            }
            Icon(ZekeyIcons.Chevron.painter(), null, tint = if (danger) VaultColors.Error.copy(alpha = 0.7f) else VaultColors.TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun VaultBusyOverlay() {
    Box(Modifier.fillMaxSize().background(VaultColors.Background.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = VaultColors.Primary)
    }
}
