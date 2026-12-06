package com.qalsmartkeyboard.app.autofill

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.VaultColors
import com.qalsmartkeyboard.app.passwordmanager.VaultHeader
import com.qalsmartkeyboard.app.passwordmanager.VaultInput
import com.qalsmartkeyboard.app.passwordmanager.VaultPrimaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultSecondaryButton
import com.qalsmartkeyboard.app.passwordmanager.VaultSectionCard

/**
 * The confirmation of a save from another app or site (P2, P3, D3) and of a generated password (D7): who asks, the name
 * it is saved under, the username, a masked password and what will happen to the vault. Inline, not a dialog, so the
 * identity lines are never covered and the screen can be tested.
 *
 * The password is shown as a fixed row of dots (not its length) until the person taps the eye; [password] is read only
 * then. Saving needs one more tap; nothing is stored by showing this screen.
 *
 * @param plan what confirming does; [SavePlan.AlreadySaved] is never shown (nothing to confirm)
 * @param generated the password was made by Zekey ([onRegenerate] gives another one)
 * @param blockedReason why saving is not possible now (a read-only vault), or null
 * @param onConfirm the name to save a new login under
 */
@Composable
internal fun SaveConfirmationScreen(
    requester: SearchRequester,
    plan: SavePlan,
    username: String,
    initialName: String,
    password: () -> String,
    generated: Boolean,
    blockedReason: Int?,
    busy: Boolean,
    @StringRes error: Int?,
    onRegenerate: (() -> Unit)?,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var revealed by remember { mutableStateOf(false) }
    val target = when (plan) {
        is SavePlan.UpdatePassword -> plan.entry.payload.websiteName
        is SavePlan.AddUsername -> plan.entry.payload.websiteName
        else -> ""
    }
    Column(Modifier.fillMaxSize()) {
        VaultHeader(
            stringResource(
                when {
                    generated -> R.string.pm_gen_title
                    plan is SavePlan.UpdatePassword -> R.string.pm_save_update_title
                    plan is SavePlan.AddUsername -> R.string.pm_save_add_username_title
                    else -> R.string.pm_save_title
                },
            ),
            onCancel,
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RequesterIdentityCard(requester)
            Text(
                when {
                    plan is SavePlan.UpdatePassword -> stringResource(R.string.pm_save_update_body, target)
                    plan is SavePlan.AddUsername -> stringResource(R.string.pm_save_add_username_body, target)
                    generated -> stringResource(R.string.pm_gen_body)
                    else -> stringResource(R.string.pm_save_create_body)
                },
                color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodyMedium,
            )
            if (plan == SavePlan.Create) {
                VaultInput(name, { name = it }, stringResource(R.string.pm_save_name_label))
            }
            VaultSectionCard {
                Text(stringResource(R.string.pm_save_username_label), color = VaultColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                Text(username.ifBlank { stringResource(R.string.pm_save_no_username) }, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.pm_save_password_label), color = VaultColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (revealed) password() else MASK,
                        color = VaultColors.TextPrimary, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { revealed = !revealed }) {
                        Icon(
                            painterResource(if (revealed) R.drawable.ic_vault_eye_off else R.drawable.ic_vault_eye),
                            contentDescription = stringResource(if (revealed) R.string.pm_hide_password else R.string.pm_show_password),
                            tint = VaultColors.TextSecondary,
                        )
                    }
                }
            }
            blockedReason?.let { Text(stringResource(it), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall) }
            error?.let { Text(stringResource(it), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall) }
            if (onRegenerate != null) {
                VaultSecondaryButton(stringResource(R.string.pm_regenerate), enabled = !busy) { revealed = false; onRegenerate() }
            }
            VaultPrimaryButton(
                stringResource(
                    when {
                        generated -> R.string.pm_gen_use
                        plan is SavePlan.UpdatePassword -> R.string.pm_save_update_confirm
                        plan is SavePlan.AddUsername -> R.string.pm_save_add_username_confirm
                        else -> R.string.pm_save
                    },
                ),
                enabled = !busy && blockedReason == null,
            ) { onConfirm(name) }
            VaultSecondaryButton(stringResource(R.string.pm_save_not_now), enabled = !busy, onClick = onCancel)
        }
    }
}

/** A save that cannot go on (it expired, or the request was not one Zekey may save): a sentence and a way out. */
@Composable
internal fun SaveEndedScreen(@StringRes message: Int, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(message), color = VaultColors.TextPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
        VaultPrimaryButton(stringResource(R.string.pm_save_close), onClick = onClose)
    }
}

private const val MASK = "••••••••••••"
