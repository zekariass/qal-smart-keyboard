package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R

// -----------------------------------------------------------------------------------------------
// An older vault of this phone that is no longer the account's, and the recovery key as a file
// -----------------------------------------------------------------------------------------------

/**
 * Shown above the list while this phone still holds an older vault of the account that was replaced (a fresh start on
 * another phone, a reset): its passwords are not lost, and the person can bring them into the vault that is open.
 */
@Composable
internal fun OrphanVaultBanner(enabled: Boolean, onImport: () -> Unit) {
    Surface(color = VaultColors.PrimarySoft, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.pm_orphan_title), fontWeight = FontWeight.SemiBold, color = VaultColors.PrimaryText, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.pm_orphan_body), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextPrimary)
            TextButton(onClick = onImport, enabled = enabled) {
                Text(stringResource(R.string.pm_orphan_action), color = if (enabled) VaultColors.PrimaryText else VaultColors.TextSecondary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * Asks for the master password the older vault had and imports its passwords into the open vault (identical ones are
 * skipped). A screen rather than a dialog: the field and the explanation have room, and the keyboard never hides the
 * button. "Discard" removes the old copy from this phone after a confirmation. [onImport] gets the typed password; the
 * caller opens the old vault with it and never stores it.
 */
@Composable
internal fun ImportOldVaultScreen(busy: Boolean, onImport: (String) -> Unit, onDiscard: () -> Unit, onBack: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_orphan_screen_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_orphan_screen_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultPasswordInput(
                stringResource(R.string.pm_orphan_password_label), password, { password = it }, visible,
                onImeDone = { if (!busy && password.isNotEmpty()) onImport(password) },
            ) { visible = !visible }
            VaultPrimaryButton(stringResource(R.string.pm_orphan_import), enabled = !busy && password.isNotEmpty()) { onImport(password) }
            TextButton(onClick = { confirmDiscard = true }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.pm_orphan_discard), color = VaultColors.Error)
            }
        }
    }
    if (confirmDiscard) {
        VaultConfirmDialog(
            title = stringResource(R.string.pm_orphan_discard_title),
            body = stringResource(R.string.pm_orphan_discard_body),
            confirmLabel = stringResource(R.string.pm_orphan_discard_confirm),
            destructive = true,
            onConfirm = { confirmDiscard = false; onDiscard() },
            onDismiss = { confirmDiscard = false },
        )
    }
}

/**
 * The recovery key written to a document the person chose with the system's "create document" picker (no storage
 * permission, no path of ours). The file IS the key: the screen warns before the picker opens. The key is passed to the
 * writer at the moment of writing and kept nowhere.
 */
internal object RecoveryKeyFile {
    const val SUGGESTED_NAME = "zekey-recovery-key.txt"
    const val MIME_TYPE = "text/plain"

    /** What the file says: what the key is for, then the key on its own line. */
    fun contents(context: Context, recoveryKey: String): String =
        context.getString(R.string.pm_key_file_header) + "\n\n" + recoveryKey + "\n"

    /** Writes the key to [uri], replacing what the document held. False when the target could not be written. */
    fun write(context: Context, uri: Uri, recoveryKey: String): Boolean = runCatching {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(contents(context, recoveryKey).toByteArray(Charsets.UTF_8)) } != null
    }.getOrDefault(false)
}
