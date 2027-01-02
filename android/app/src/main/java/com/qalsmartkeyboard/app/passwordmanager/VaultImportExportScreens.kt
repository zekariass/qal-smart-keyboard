package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.DuplicatePolicy
import com.qalsmartkeyboard.data.passwordvault.ImportException
import com.qalsmartkeyboard.data.passwordvault.ImportFormat
import com.qalsmartkeyboard.data.passwordvault.ImportPlan
import com.qalsmartkeyboard.data.passwordvault.ImportPreview
import com.qalsmartkeyboard.data.passwordvault.ZekeyExport
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.qalsmartkeyboard.ime.R as ImeR

// -----------------------------------------------------------------------------------------------
// Import from a browser or another manager, and export (R3 sections 2 and 3, decision 13)
// -----------------------------------------------------------------------------------------------

/**
 * One import, from picking the file to the result. It lives in the view model only for as long as the import screen is
 * open and holds what the screens need, nothing more: a CSV file's bytes are parsed at once and dropped, a Zekey export's
 * (encrypted) bytes wait only until its password is typed, and the entries to import sit in [plan] until the import ran,
 * the user went back, or the vault locked ([wipe]). Plain memory only, never saved state.
 */
internal class ImportSession {
    enum class Stage { CHOOSE, PASSWORD, PREVIEW, DONE }

    var stage by mutableStateOf(Stage.CHOOSE)
    var plan by mutableStateOf<ImportPlan?>(null)
    var policy by mutableStateOf(DuplicatePolicy.SKIP)
    var done by mutableStateOf<ImportDone?>(null)

    /** The still encrypted Zekey export, while its password is asked for. */
    var encrypted: ByteArray? = null

    fun wipe() {
        plan?.wipe()
        plan = null
        encrypted?.fill(0)
        encrypted = null
    }
}

internal class ImportDone(val imported: Int, val tooLarge: Int, val format: ImportFormat, val overLimit: Int = 0)

/** What the system file picker was opened for and will write when it returns. Plain text is never held: it is built at the moment of writing. */
internal sealed interface PendingExport {
    /** The finished encrypted export (ciphertext). */
    class Encrypted(val bytes: ByteArray) : PendingExport

    /** The person confirmed with their master password or fingerprint; the CSV is produced when the picker answers. */
    data object PlainCsv : PendingExport
}

/** Reading the chosen file and writing the exported one through the content resolver. No storage permission, no copy of the file, no log. */
internal object VaultTransferFiles {
    const val ENCRYPTED_MIME = "application/json"
    const val CSV_MIME = "text/csv"

    fun encryptedName(now: Long): String = "zekey-vault-export-${day(now)}.json"
    fun csvName(now: Long): String = "zekey-passwords-${day(now)}.csv"
    private fun day(now: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

    /** The file's bytes, at most [ZekeyExport.MAX_BYTES]; a larger one is refused before it fills the memory. */
    fun read(context: Context, uri: Uri): ByteArray {
        val buffer = ByteArray(64 * 1024)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw ImportException(ImportException.Reason.UNREADABLE)
            input.use {
                val out = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > ZekeyExport.MAX_BYTES) throw ImportException(ImportException.Reason.TOO_LARGE)
                    out.write(buffer, 0, n)
                }
                return out.toByteArray()
            }
        } catch (e: ImportException) {
            throw e
        } catch (e: IOException) {
            throw ImportException(ImportException.Reason.UNREADABLE)
        } catch (e: RuntimeException) {
            // A provider that is missing, refuses (SecurityException) or fails inside is one answer for the person: unreadable.
            throw ImportException(ImportException.Reason.UNREADABLE)
        } finally {
            buffer.fill(0)
        }
    }

    /** Replaces the document's content with [bytes]. False when the target could not be written. */
    fun write(context: Context, uri: Uri, bytes: ByteArray): Boolean = runCatching {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
    }.getOrDefault(false)
}

// ------------------------------------------------------------------------------------------------ import screens

/** Step 1: what can be imported, and the button that opens the system file picker. */
@Composable
internal fun ImportChooseScreen(blockedReason: String?, busy: Boolean, onChoose: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_import_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_import_intro), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultSectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (format in listOf(ImportFormat.CHROME, ImportFormat.FIREFOX, ImportFormat.APPLE, ImportFormat.BITWARDEN, ImportFormat.ZEKEY)) {
                        Text("• " + stringResource(formatLabel(format)), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary)
                    }
                }
            }
            InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_import_plain_warning))
            blockedReason?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = VaultColors.Error) }
            VaultPrimaryButton(stringResource(R.string.pm_import_choose), enabled = !busy && blockedReason == null, onClick = onChoose)
        }
    }
}

/** Step 1b: a Zekey export is encrypted; the password it was protected with is asked inline (no dialog). */
@Composable
internal fun ImportPasswordScreen(busy: Boolean, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_import_zekey_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_import_zekey_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultPasswordInput(
                stringResource(R.string.pm_export_password), password, { password = it }, visible,
                onImeDone = { if (!busy && password.isNotEmpty()) onOpen(password) },
            ) { visible = !visible }
            VaultPrimaryButton(stringResource(R.string.pm_import_zekey_open), enabled = !busy && password.isNotEmpty()) { onOpen(password) }
        }
    }
}

/** Step 2: what the file holds against the vault, and what to do with duplicates. Nothing is stored before the button. */
@Composable
internal fun ImportPreviewScreen(
    preview: ImportPreview,
    policy: DuplicatePolicy,
    busy: Boolean,
    onPolicy: (DuplicatePolicy) -> Unit,
    onImport: () -> Unit,
    onBack: () -> Unit,
    room: Int? = null,
) {
    val count = preview.importCount(policy)
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_import_preview_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_import_format, stringResource(formatLabel(preview.format))), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultSectionCard {
                CountRow(stringResource(R.string.pm_import_count_new), preview.newCount, strong = true)
                CountRow(stringResource(R.string.pm_import_count_duplicates), preview.duplicateCount)
                if (preview.invalidCount > 0) CountRow(stringResource(R.string.pm_import_count_invalid), preview.invalidCount)
                if (preview.tooLargeCount > 0) CountRow(stringResource(R.string.pm_import_count_too_large), preview.tooLargeCount)
                if (preview.unsupportedCount > 0) CountRow(stringResource(R.string.pm_import_count_unsupported), preview.unsupportedCount)
            }
            if (preview.duplicateCount > 0) {
                Text(stringResource(R.string.pm_import_dup_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                VaultSegmentedControl(
                    listOf(stringResource(R.string.pm_import_dup_skip), stringResource(R.string.pm_import_dup_keep)),
                    if (policy == DuplicatePolicy.SKIP) 0 else 1,
                ) { onPolicy(if (it == 0) DuplicatePolicy.SKIP else DuplicatePolicy.KEEP_BOTH) }
            }
            if (preview.noAutofillCount > 0) {
                InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = pluralStringResource(R.plurals.pm_import_note_no_autofill, preview.noAutofillCount, preview.noAutofillCount))
            }
            if (preview.otpCount > 0) {
                InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = pluralStringResource(R.plurals.pm_import_note_otp, preview.otpCount, preview.otpCount))
            }
            if (preview.unterminatedQuote) {
                Text(stringResource(R.string.pm_import_note_quote), style = MaterialTheme.typography.bodySmall, color = VaultColors.Error)
            }
            if (room != null && count > room) {
                InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_limit_room, room))
            }
            if (count == 0) {
                Text(stringResource(R.string.pm_import_nothing), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            }
            VaultPrimaryButton(pluralStringResource(R.plurals.pm_import_action, count, count), enabled = !busy && count > 0, onClick = onImport)
        }
    }
}

@Composable
private fun CountRow(label: String, value: Int, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (strong) VaultColors.TextPrimary else VaultColors.TextSecondary)
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
    }
}

/** Step 3: the result, and the reminder that the plain-text file is the person's to delete. */
@Composable
internal fun ImportDoneScreen(done: ImportDone, onDone: () -> Unit, onUpgrade: () -> Unit = {}) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_import_done_title), onDone)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(pluralStringResource(R.plurals.pm_orphan_imported, done.imported, done.imported), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
            if (done.tooLarge > 0) {
                Text(pluralStringResource(R.plurals.pm_import_done_too_large, done.tooLarge, done.tooLarge), style = MaterialTheme.typography.bodyMedium, color = VaultColors.Error)
            }
            if (done.overLimit > 0) {
                Text(stringResource(R.string.pm_limit_left_out, done.overLimit), style = MaterialTheme.typography.bodyMedium, color = VaultColors.Error)
                VaultSecondaryButton(stringResource(R.string.pm_limit_action), onClick = onUpgrade)
            }
            VaultSectionCard(containerColor = VaultColors.ErrorSoft.takeIf { done.format != ImportFormat.ZEKEY } ?: VaultColors.Surface) {
                Text(
                    stringResource(if (done.format == ImportFormat.ZEKEY) R.string.pm_import_done_encrypted else R.string.pm_import_done_plain),
                    style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary,
                )
            }
            Spacer(Modifier.height(4.dp))
            VaultPrimaryButton(stringResource(R.string.pm_import_done_action), onClick = onDone)
        }
    }
}

/** The name of a format in the preview and on the first screen. */
internal fun formatLabel(format: ImportFormat): Int = when (format) {
    ImportFormat.CHROME -> R.string.pm_import_format_chrome
    ImportFormat.FIREFOX -> R.string.pm_import_format_firefox
    ImportFormat.APPLE -> R.string.pm_import_format_apple
    ImportFormat.BITWARDEN -> R.string.pm_import_format_bitwarden
    ImportFormat.GENERIC_CSV -> R.string.pm_import_format_generic
    ImportFormat.ZEKEY -> R.string.pm_import_format_zekey
}

// ------------------------------------------------------------------------------------------------ export screen

/**
 * Export. The encrypted file is the default and the recommended one: protected by the master password (typed again, which
 * is also checked) or by a separate export password. A separate export password needs the master password or the
 * fingerprint on an inline confirmation step first (V2 M5): whoever chooses that password can open the file, so it is as
 * sensitive as the plain export. The plain CSV is a separate action below, clearly marked, that goes through a
 * confirmation with the master password or fingerprint ([onPlain] opens it).
 */
@Composable
internal fun ExportScreen(
    busy: Boolean,
    onSaveWithMaster: (masterPassword: String) -> Unit,
    onSaveWithOwn: (exportPassword: String, masterPassword: String) -> Unit,
    onSaveWithOwnBiometric: (exportPassword: String) -> Unit,
    biometricAvailable: Boolean,
    onPlain: () -> Unit,
    onBack: () -> Unit,
) {
    var mode by remember { mutableStateOf(0) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val useMaster = mode == 0
    val ready = if (useMaster) password.isNotEmpty() else MasterPasswordPolicy.accepts(password) && password == confirm
    if (confirming && !useMaster && ready) {
        ReauthScreen(
            title = stringResource(R.string.pm_export_own_reauth_title),
            body = stringResource(R.string.pm_export_own_reauth_body),
            confirmLabel = stringResource(R.string.pm_export_save_encrypted),
            biometricAvailable = biometricAvailable,
            onPassword = { master -> if (!busy) onSaveWithOwn(password, master) },
            onBiometric = { if (!busy) onSaveWithOwnBiometric(password) },
            onBack = { confirming = false },
        )
        return
    }
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_export_header), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.pm_export_encrypted_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
            Text(stringResource(R.string.pm_export_encrypted_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultSegmentedControl(
                listOf(stringResource(R.string.pm_export_use_master), stringResource(R.string.pm_export_use_own)),
                mode,
            ) { mode = it; password = ""; confirm = "" }
            if (useMaster) {
                VaultPasswordInput(
                    stringResource(R.string.pm_master_password), password, { password = it }, visible,
                    onImeDone = { if (!busy && ready) onSaveWithMaster(password) },
                ) { visible = !visible }
            } else {
                VaultPasswordInput(stringResource(R.string.pm_export_password), password, { password = it }, visible) { visible = !visible }
                VaultPasswordInput(stringResource(R.string.pm_export_password_confirm), confirm, { confirm = it }, visible) { visible = !visible }
                if (password.isNotEmpty()) MasterPasswordVerdictText(MasterPasswordPolicy.check(password))
                ConfirmMatchText(password, confirm)
                if (password.isNotEmpty()) VaultStrengthMeter(password, minLength = MasterPasswordPolicy.MIN_LENGTH)
            }
            InfoRow(icon = ImeR.drawable.zk_ic_info, tint = VaultColors.Primary, text = stringResource(R.string.pm_export_encrypted_note))
            VaultPrimaryButton(stringResource(R.string.pm_export_save_encrypted), enabled = !busy && ready) {
                if (useMaster) onSaveWithMaster(password) else confirming = true
            }

            HorizontalDivider(color = VaultColors.Border, modifier = Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.pm_export_plain_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
            Text(stringResource(R.string.pm_export_plain_explain), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
            VaultSecondaryButton(stringResource(R.string.pm_export_plain_action), enabled = !busy, onClick = onPlain)
        }
    }
}
