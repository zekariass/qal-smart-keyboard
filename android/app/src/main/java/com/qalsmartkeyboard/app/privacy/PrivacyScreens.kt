package com.qalsmartkeyboard.app.privacy

import com.qalsmartkeyboard.app.monetization.AdConsent
import com.qalsmartkeyboard.app.monetization.ConsentPort
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.ui.toAsciiDigits
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** The screens of the privacy area (A2.6). */
enum class PrivacyRoute { DASHBOARD, CONSENT_HISTORY, HISTORY, EXPORT, DELETE }

private val spacing = Arrangement.spacedBy(12.dp)

private fun formatTime(ms: Long?): String =
    if (ms == null) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

internal fun formatDay(ms: Long?): String = if (ms == null) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })

@Composable
private fun Section(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

@Composable
internal fun ErrorText(text: String) = Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)

@Composable
internal fun messageText(m: PrivacyMessage): String = when (m) {
    PrivacyMessage.Offline -> stringResource(R.string.pv_err_offline)
    PrivacyMessage.Timeout -> stringResource(R.string.pv_err_timeout)
    PrivacyMessage.SignedOut -> stringResource(R.string.pv_err_signed_out)
    PrivacyMessage.UpdateRequired -> stringResource(R.string.pv_err_update)
    is PrivacyMessage.RateLimited -> m.retryAfterSeconds?.let { stringResource(R.string.pv_err_rate_limited_after, formatRetry(it)) }
        ?: stringResource(R.string.pv_err_rate_limited)
    PrivacyMessage.NotRevocable -> stringResource(R.string.pv_err_not_revocable)
    PrivacyMessage.ConsentRequired -> stringResource(R.string.pv_err_consent_required)
    PrivacyMessage.DeletionPending -> stringResource(R.string.pv_err_deletion_pending)
    PrivacyMessage.NotFound -> stringResource(R.string.pv_err_not_found)
    PrivacyMessage.Forbidden -> stringResource(R.string.pv_err_forbidden)
    PrivacyMessage.Failed -> stringResource(R.string.pv_err_failed)
    PrivacyMessage.SaveFailed -> stringResource(R.string.pv_err_save_failed)
    PrivacyMessage.WordMismatch -> stringResource(R.string.pv_err_word)
    PrivacyMessage.RetentionInvalid -> stringResource(R.string.pv_err_retention)
}

@Composable
private fun formatRetry(seconds: Long): String = when {
    seconds >= 3600 -> stringResource(R.string.pv_hours, (seconds + 3599) / 3600)
    seconds >= 60 -> stringResource(R.string.pv_minutes, (seconds + 59) / 60)
    else -> stringResource(R.string.pv_seconds, seconds)
}

@Composable
private fun BackButton(onBack: () -> Unit) = OutlinedButton(onClick = onBack) { Text(stringResource(R.string.onb_back)) }

@Composable
internal fun SignInHint(account: AccountStatus, onSignIn: () -> Unit) {
    if (account is AccountStatus.SignedOut) {
        Section(stringResource(R.string.acct_title)) {
            Text(stringResource(R.string.pv_signed_out_note))
            Button(onClick = onSignIn) { Text(stringResource(R.string.acct_sign_in)) }
        }
    }
}

/** "Ad privacy choices": reopens Google's consent form so an answer can be changed or withdrawn. */
@Composable
fun AdPrivacySection(port: ConsentPort, asked: Boolean) {
    var required by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(asked) { AdConsent.privacyOptions(port, asked) { required = it } }
    if (!required) return
    Section(stringResource(R.string.ad_privacy_title)) {
        Text(stringResource(R.string.ad_privacy_body))
        OutlinedButton(onClick = {
            failed = false
            port.showPrivacyOptionsForm { shown ->
                failed = !shown
                AdConsent.privacyOptions(port, asked) { required = it }
            }
        }) { Text(stringResource(R.string.ad_privacy_button)) }
        if (failed) ErrorText(stringResource(R.string.ad_privacy_failed))
    }
}

@Composable
internal fun consentStatus(granted: Boolean?, account: AccountStatus): String = when {
    account is AccountStatus.SignedOut -> stringResource(R.string.pv_needs_account_short)
    granted == true -> stringResource(R.string.pv_on)
    granted == false -> stringResource(R.string.pv_off)
    else -> stringResource(R.string.pv_not_set)
}

// ------------------------------------------------------------------ consent history

@Composable
fun ConsentHistoryScreen(
    state: ConsentsState,
    onMore: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = spacing, modifier = Modifier.padding(top = 16.dp)) {
                Title(stringResource(R.string.pv_consent_history_title))
                Text(stringResource(R.string.pv_consent_history_intro))
                state.message?.let { ErrorText(messageText(it)) }
                if (state.historyLoading && state.history.isEmpty()) Text(stringResource(R.string.pv_loading))
                if (state.historyLoaded && state.history.isEmpty()) Text(stringResource(R.string.pv_consent_history_empty))
            }
        }
        items(state.history) { r ->
            val def = ConsentCatalog.of(r.code)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(def?.title?.let { stringResource(it) } ?: r.code, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(if (r.granted) R.string.pv_history_granted else R.string.pv_history_withdrawn, formatTime(r.recordedAtMs)))
                }
            }
        }
        item {
            Column(verticalArrangement = spacing, modifier = Modifier.padding(bottom = 16.dp)) {
                if (state.historyNext != null) OutlinedButton(onClick = onMore, enabled = !state.historyLoading) { Text(stringResource(R.string.pv_load_more)) }
                BackButton(onBack)
            }
        }
    }
}

// ------------------------------------------------------------------ AI history

@Composable
fun HistoryScreen(
    account: AccountStatus,
    state: HistoryState,
    onEnable: (days: Int) -> Unit,
    onDisable: () -> Unit,
    onRetention: (days: Int) -> Unit,
    onMore: () -> Unit,
    onFavorite: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteAll: () -> Unit,
    onPlans: () -> Unit,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var warnEnable by rememberSaveable { mutableStateOf(false) }
    var confirmAll by rememberSaveable { mutableStateOf(false) }
    var days by rememberSaveable(state.retentionDays) { mutableStateOf(state.retentionDays.toString()) }
    val typedDays = days.toIntOrNull()
    val validDays = typedDays != null && typedDays in PrivacyApi.RETENTION_RANGE
    val usable = account !is AccountStatus.SignedOut
    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = spacing, modifier = Modifier.padding(top = 16.dp)) {
                Title(stringResource(R.string.pv_history_title))
                Text(stringResource(R.string.pv_history_intro))
                SignInHint(account, onSignIn)
                if (state.loading) Text(stringResource(R.string.pv_loading))
                state.message?.let { ErrorText(messageText(it)) }
                Section(stringResource(R.string.pv_history_setting)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (state.enabled) R.string.pv_history_is_on else R.string.pv_history_is_off), Modifier.weight(1f))
                        Switch(
                            checked = state.enabled,
                            enabled = usable && !state.busy && state.loaded,
                            onCheckedChange = { on ->
                                if (!on) onDisable() else if (state.planLacksHistory) warnEnable = true else onEnable(typedDays?.takeIf { validDays } ?: state.retentionDays)
                            },
                        )
                    }
                    Small(stringResource(R.string.pv_history_switch_note))
                    if (state.enabled && state.planLacksHistory) {
                        Text(stringResource(R.string.pv_history_plan_warning), color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = onPlans) { Text(stringResource(R.string.pv_see_plans)) }
                    }
                    if (state.enabled && state.consentGranted != true) Small(stringResource(R.string.pv_history_no_consent))
                }
                Section(stringResource(R.string.pv_retention_title)) {
                    Text(stringResource(R.string.pv_retention_body, state.retentionDays))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (preset in listOf(7, 30, 90, 365)) {
                            FilterChip(
                                selected = state.retentionDays == preset,
                                enabled = usable && !state.busy,
                                onClick = { days = preset.toString(); onRetention(preset) },
                                label = { Text(stringResource(R.string.pv_days, preset)) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = days,
                        onValueChange = { days = it.toAsciiDigits().filter { c -> c in '0'..'9' }.take(3) },
                        label = { Text(stringResource(R.string.pv_retention_field)) },
                        isError = days.isNotEmpty() && !validDays,
                        supportingText = { Text(stringResource(R.string.pv_retention_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    Button(enabled = usable && validDays && typedDays != state.retentionDays && !state.busy, onClick = { onRetention(typedDays!!) }) {
                        Text(stringResource(R.string.pv_retention_save))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pv_saved_items), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (state.items.isNotEmpty()) {
                        TextButton(enabled = !state.busy, onClick = { confirmAll = true }) { Text(stringResource(R.string.pv_delete_all)) }
                    }
                }
                if (state.itemsLoaded && state.items.isEmpty()) Text(stringResource(R.string.pv_history_empty))
            }
        }
        items(state.items, key = { it.id }) { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Small(listOfNotNull(item.featureCode, formatTime(item.createdAtMs).ifEmpty { null }).joinToString(" · "))
                    Text(item.inputText, maxLines = 4)
                    Text(item.outputText, maxLines = 6, style = MaterialTheme.typography.bodyLarge)
                    if (item.favorite) Small(stringResource(R.string.pv_favourite_note)) else item.expiresAtMs?.let { Small(stringResource(R.string.pv_expires, formatDay(it))) }
                    Row {
                        TextButton(onClick = { onFavorite(item.id) }) {
                            Text(stringResource(if (item.favorite) R.string.pv_unfavourite else R.string.pv_favourite))
                        }
                        TextButton(onClick = { onDelete(item.id) }) { Text(stringResource(R.string.pv_delete_item)) }
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = spacing, modifier = Modifier.padding(bottom = 16.dp)) {
                if (state.nextCursor != null) OutlinedButton(onClick = onMore, enabled = !state.loadingMore) { Text(stringResource(R.string.pv_load_more)) }
                BackButton(onBack)
            }
        }
    }
    if (warnEnable) {
        AlertDialog(
            onDismissRequest = { warnEnable = false },
            title = { Text(stringResource(R.string.pv_history_warn_title)) },
            text = { Text(stringResource(R.string.pv_history_plan_warning)) },
            confirmButton = {
                TextButton(onClick = { warnEnable = false; onEnable(typedDays?.takeIf { validDays } ?: state.retentionDays) }) { Text(stringResource(R.string.pv_turn_on_anyway)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { warnEnable = false; onPlans() }) { Text(stringResource(R.string.pv_see_plans)) }
                    TextButton(onClick = { warnEnable = false }) { Text(stringResource(R.string.pd_cancel)) }
                }
            },
        )
    }
    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text(stringResource(R.string.pv_delete_all_title)) },
            text = { Text(stringResource(R.string.pv_delete_all_body)) },
            confirmButton = { TextButton(onClick = { confirmAll = false; onDeleteAll() }) { Text(stringResource(R.string.pv_delete_all)) } },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.pd_cancel)) } },
        )
    }
}

// ------------------------------------------------------------------ export

@Composable
fun ExportScreen(
    account: AccountStatus,
    state: ExportState,
    onRequest: () -> Unit,
    onSave: (suggestedName: String) -> Unit,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    now: () -> Long = System::currentTimeMillis,
) {
    var clock by remember { mutableLongStateOf(now()) }
    val retryAt = state.retryAtMs
    LaunchedEffect(retryAt) {
        while (retryAt != null && clock < retryAt) {
            delay(1_000)
            clock = now()
        }
    }
    val limited = retryAt != null && clock < retryAt
    val usable = account !is AccountStatus.SignedOut
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = spacing) {
        Title(stringResource(R.string.pvx_download))
        Text(stringResource(R.string.pv_export_intro))
        Small(stringResource(R.string.pv_export_contents))
        if (account == AccountStatus.Guest) Small(stringResource(R.string.pv_guest_note))
        SignInHint(account, onSignIn)
        state.message?.let { ErrorText(messageText(it)) }
        if (limited) Text(stringResource(R.string.pv_export_limited, formatTime(retryAt)))
        when (state.phase) {
            ExportPhase.IDLE, ExportPhase.FAILED, ExportPhase.EXPIRED, ExportPhase.SAVED -> {
                if (state.phase == ExportPhase.EXPIRED) Text(stringResource(R.string.pv_export_expired))
                if (state.phase == ExportPhase.SAVED) Text(stringResource(R.string.pv_export_saved))
                Button(enabled = usable && !limited, onClick = onRequest) { Text(stringResource(R.string.pv_export_request)) }
            }
            ExportPhase.REQUESTING -> Text(stringResource(R.string.pv_export_requesting))
            ExportPhase.IN_PROGRESS -> {
                if (state.alreadyRunning) Text(stringResource(R.string.pv_export_already))
                Text(stringResource(R.string.pv_export_progress, formatTime(state.export?.requestedAtMs)))
                Small(stringResource(R.string.pv_export_progress_note))
            }
            ExportPhase.READY, ExportPhase.DOWNLOADING -> {
                Text(stringResource(R.string.pv_export_ready))
                state.export?.downloadExpiresAtMs?.let { Text(stringResource(R.string.pv_export_expires, formatTime(it))) }
                Small(stringResource(R.string.pv_export_file_warning))
                Button(enabled = state.phase == ExportPhase.READY, onClick = { onSave(exportFileName(state)) }) { Text(stringResource(R.string.pv_export_save)) }
                if (state.phase == ExportPhase.DOWNLOADING) Text(stringResource(R.string.pv_export_downloading))
            }
        }
        BackButton(onBack)
    }
}

/** `qal-data-export-<requested date>.json` (the day is in UTC so the name is the same on every device). */
internal fun exportFileName(state: ExportState): String {
    val ms = state.export?.requestedAtMs ?: System.currentTimeMillis()
    val day = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate()
    return "qal-data-export-$day.json"
}

// ------------------------------------------------------------------ delete account

@Composable
fun DeleteAccountScreen(
    account: AccountStatus,
    state: DeletionState,
    onRequest: (typed: String) -> Unit,
    onCancelDeletion: () -> Unit,
    onExport: () -> Unit,
    onSignIn: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var typed by rememberSaveable { mutableStateOf("") }
    val word = stringResource(R.string.pv_delete_word)
    val matches = typed.trim().equals(word, ignoreCase = true)
    val info = state.info
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = spacing) {
        Title(stringResource(R.string.pvx_delete_account))
        state.message?.let { ErrorText(messageText(it)) }
        when (state.phase) {
            DeletionPhase.SCHEDULED_SIGNED_OUT -> {
                Text(stringResource(R.string.pv_delete_scheduled, formatDay(info?.scheduledPurgeAtMs)))
                Text(stringResource(R.string.pv_delete_signed_out))
                if ((info?.activeStoreSubscriptions ?: 0) > 0) Text(stringResource(R.string.pv_delete_store_subs), color = MaterialTheme.colorScheme.error)
                Button(onClick = onDone) { Text(stringResource(R.string.pv_ok)) }
            }
            DeletionPhase.PENDING, DeletionPhase.CANCELLING -> {
                Text(stringResource(R.string.pv_delete_pending, formatDay(info?.scheduledPurgeAtMs)), color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.pv_delete_pending_note))
                if ((info?.activeStoreSubscriptions ?: 0) > 0) Text(stringResource(R.string.pv_delete_store_subs), color = MaterialTheme.colorScheme.error)
                if (account == AccountStatus.Guest) Small(stringResource(R.string.pv_delete_guest_note))
                if (info?.cancellable != false) {
                    Button(enabled = state.phase == DeletionPhase.PENDING, onClick = onCancelDeletion) { Text(stringResource(R.string.pv_delete_cancel_button)) }
                } else {
                    Text(stringResource(R.string.pv_delete_started))
                }
                OutlinedButton(onClick = onExport) { Text(stringResource(R.string.pvx_download)) }
            }
            else -> {
                if (account is AccountStatus.SignedOut) {
                    Text(stringResource(R.string.pv_delete_signed_out_info))
                    Button(onClick = onSignIn) { Text(stringResource(R.string.acct_sign_in)) }
                } else {
                    Text(stringResource(R.string.pv_delete_what))
                    Text(stringResource(R.string.pv_delete_grace))
                    Text(stringResource(R.string.pv_delete_device))
                    if (account == AccountStatus.Guest) Text(stringResource(R.string.pv_delete_guest_note), color = MaterialTheme.colorScheme.error)
                    Section(stringResource(R.string.pv_delete_export_first_title)) {
                        Text(stringResource(R.string.pv_delete_export_first))
                        OutlinedButton(onClick = onExport) { Text(stringResource(R.string.pvx_download)) }
                    }
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        label = { Text(stringResource(R.string.pv_delete_type, word)) },
                        singleLine = true,
                        enabled = state.phase != DeletionPhase.REQUESTING,
                    )
                    Button(
                        enabled = matches && state.phase == DeletionPhase.IDLE,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                        onClick = { onRequest(typed) },
                    ) { Text(stringResource(R.string.pv_delete_confirm_button)) }
                    if (state.phase == DeletionPhase.REQUESTING) Text(stringResource(R.string.pv_loading))
                }
            }
        }
        BackButton(onBack)
    }
}
