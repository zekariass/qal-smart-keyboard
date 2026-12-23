package com.qalsmartkeyboard.app.privacy

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.settings.SettingsPageFrame
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.components.StatusCard
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonSize
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.components.ZekeyStatus
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.R as ImeR

/** Test tag of a consent's row; [ConsentCatalog] codes are the suffix. */
internal fun consentRowTag(code: String) = "pv_consent_$code"

/** Test tag of a consent's "Details" button; the full body text is tagged with [consentBodyTag] while it is open. */
internal fun consentDetailsTag(code: String) = "pv_details_$code"
internal fun consentBodyTag(code: String) = "pv_body_$code"

internal const val PV_CRASH_TAG = "pv_crash_reports"
internal const val PV_ROW_HISTORY_TAG = "pv_row_history"
internal const val PV_ROW_CONSENT_HISTORY_TAG = "pv_row_consent_history"
internal const val PV_ROW_DOWNLOAD_TAG = "pv_row_download"
internal const val PV_ROW_DELETE_TAG = "pv_row_delete"

/**
 * Which consents sit in which card of the privacy page (U4.5). Every other optional consent of [ConsentCatalog] falls into
 * "More choices" in catalog order, so a consent added to the catalog is listed without touching this screen.
 */
internal object PrivacyGroups {
    val ai = listOf(ConsentCatalog.AI_PROCESSING, ConsentCatalog.SAVE_AI_HISTORY, ConsentCatalog.PERSONAL_STYLE)
    val improve = listOf(ConsentCatalog.ANALYTICS, ConsentCatalog.FEEDBACK_TEXT, ConsentCatalog.SAVE_AUDIO_HISTORY)

    fun of(codes: List<String>): List<ConsentDef> = codes.mapNotNull(ConsentCatalog::of)

    /** The optional consents (switches and the read-only payment mandate) that are neither AI nor "help improve"; the sync card is separate. */
    fun more(): List<ConsentDef> = ConsentCatalog.all.filter {
        (it.kind == ConsentKind.SWITCH || it.kind == ConsentKind.INFO) && it.code !in ai && it.code !in improve
    }

    fun required(): List<ConsentDef> = ConsentCatalog.all.filter { it.kind == ConsentKind.REQUIRED }
}

/** The one-line description under a consent's switch; falls back to the catalog's full text for a consent without one. */
@StringRes
internal fun consentShortText(def: ConsentDef): Int = when (def.code) {
    ConsentCatalog.AI_PROCESSING -> R.string.pvx_short_ai
    ConsentCatalog.SAVE_AI_HISTORY -> R.string.pvx_short_history
    ConsentCatalog.PERSONAL_STYLE -> R.string.pvx_short_style
    ConsentCatalog.ANALYTICS -> R.string.pvx_short_analytics
    ConsentCatalog.FEEDBACK_TEXT -> R.string.pvx_short_feedback
    ConsentCatalog.SAVE_AUDIO_HISTORY -> R.string.pvx_short_audio
    ConsentCatalog.COMMUNITY_CONTRIBUTION -> R.string.pvx_short_community
    ConsentCatalog.MARKETING -> R.string.pvx_short_marketing
    ConsentCatalog.CREATIVE_BACKUP -> R.string.pvx_short_creative
    ConsentCatalog.PAYMENT_MANDATE -> R.string.pvx_short_payment
    else -> def.body
}

/**
 * The privacy page (U4.5, frame 32:783): the promise, then every consent as a switch with a one-line description, then
 * how the data is handled and Your data (AI history, Download my data, Delete account, last). Turning a consent off asks
 * first and shows the consent's own effect text; turning one on is one tap. The decisions, the records sent and the
 * screens behind the rows (history, export, delete) are unchanged.
 */
@Composable
fun PrivacyDashboardScreen(
    account: AccountStatus,
    consents: ConsentsState,
    deletion: DeletionState,
    historyOn: Boolean,
    onOpen: (PrivacyRoute) -> Unit,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** ADR 0024: the local crash-report switch (on by default; works signed out too). */
    crashReportsOn: Boolean = true,
    onCrashReports: (Boolean) -> Unit = {},
    /** The ad-consent entry point ([AdPrivacySection]); it draws nothing unless the consent SDK requires one. */
    adPrivacy: @Composable () -> Unit = {},
    onSet: (code: String, granted: Boolean) -> Unit = { _, _ -> },
    onDismissWithdrawn: () -> Unit = {},
    /** The A2.4 sync card (owns the `DICTIONARY_SYNC` switch and the local sync flag). */
    syncCard: @Composable () -> Unit = {},
) {
    val uri = LocalUriHandler.current
    val privacyUrl = stringResource(R.string.privacy_notice_url)
    val termsUrl = stringResource(R.string.terms_url)
    var confirming by rememberSaveable { mutableStateOf<String?>(null) }
    val usable = account !is AccountStatus.SignedOut
    val switchesEnabled = usable && consents.busy == null && consents.loaded
    val colors = ZekeyTheme.colors

    @Composable
    fun consentRow(def: ConsentDef, showDivider: Boolean) {
        val granted = consents.granted(def.code)
        val trailing = when (def.kind) {
            ConsentKind.SWITCH -> ListRowTrailing.Toggle(granted == true) { on -> if (on) onSet(def.code, true) else confirming = def.code }
            else -> ListRowTrailing.Value(consentStatus(granted, account))
        }
        ConsentItem(def, showDivider) {
            ListRow(
                title = stringResource(def.title),
                subtitle = stringResource(consentShortText(def)),
                trailing = trailing,
                enabled = def.kind != ConsentKind.SWITCH || switchesEnabled,
                modifier = Modifier.testTag(consentRowTag(def.code)),
            )
        }
    }

    SettingsPageFrame(title = stringResource(R.string.pvx_title), onBack = onBack, modifier = modifier) {
        if (deletion.phase == DeletionPhase.PENDING || deletion.phase == DeletionPhase.CANCELLING) {
            StatusCard(
                status = ZekeyStatus.Warning,
                title = stringResource(R.string.pv_deletion_banner, formatDay(deletion.info?.scheduledPurgeAtMs)),
                actionLabel = stringResource(R.string.pv_delete_cancel_button),
                onAction = { onOpen(PrivacyRoute.DELETE) },
            )
        }
        if (account is AccountStatus.SignedOut) {
            StatusCard(
                status = ZekeyStatus.Warning,
                title = stringResource(R.string.acct_title),
                body = stringResource(R.string.pv_signed_out_note),
                actionLabel = stringResource(R.string.acct_sign_in),
                onAction = onSignIn,
            )
        }
        StatusCard(
            status = ZekeyStatus.Success,
            title = stringResource(R.string.pvx_promise),
            icon = painterResource(ImeR.drawable.zk_ic_shield),
        )
        if (consents.loading) Text(stringResource(R.string.pv_loading), color = colors.textSecondary)
        consents.message?.let { ErrorText(messageText(it)) }
        consents.justWithdrawn?.let { code ->
            val def = ConsentCatalog.of(code)
            Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                StatusCard(
                    status = ZekeyStatus.Success,
                    title = stringResource(R.string.pv_withdrawn_title),
                    body = def?.effect?.let { stringResource(it) },
                    actionLabel = stringResource(R.string.pv_ok),
                    onAction = onDismissWithdrawn,
                )
                if (code == ConsentCatalog.SAVE_AI_HISTORY) {
                    ZekeyButton(
                        text = stringResource(R.string.pv_open_history),
                        onClick = { onOpen(PrivacyRoute.HISTORY) },
                        variant = ZekeyButtonVariant.Tonal,
                        size = ZekeyButtonSize.S,
                    )
                }
            }
        }

        GroupedCard(header = stringResource(R.string.pvx_group_ai)) {
            val rows = PrivacyGroups.of(PrivacyGroups.ai)
            rows.forEachIndexed { i, def -> consentRow(def, showDivider = i < rows.lastIndex) }
        }
        GroupedCard(header = stringResource(R.string.pvx_group_improve)) {
            val rows = PrivacyGroups.of(PrivacyGroups.improve)
            rows.forEachIndexed { i, def -> consentRow(def, showDivider = i < rows.lastIndex) }
        }

        syncCard()
        GroupedCard(header = stringResource(R.string.pvx_group_more)) {
            val rows = PrivacyGroups.more()
            rows.forEachIndexed { i, def -> consentRow(def, showDivider = i < rows.lastIndex) }
        }

        Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
            GroupedCard(header = stringResource(R.string.pvx_group_legal)) {
                val rows = PrivacyGroups.required()
                rows.forEachIndexed { i, def ->
                    val record = consents.current[def.code]
                    ConsentItem(def, showDivider = i < rows.lastIndex) {
                        ListRow(
                            title = stringResource(def.title),
                            subtitle = if (record?.granted == true) stringResource(R.string.pv_accepted, formatDay(record.recordedAtMs)) else stringResource(R.string.pv_required_state),
                            trailing = ListRowTrailing.Chevron,
                            onClick = { uri.openUri(if (def.code == ConsentCatalog.TERMS) termsUrl else privacyUrl) },
                            modifier = Modifier.testTag(consentRowTag(def.code)),
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.pv_not_revocable),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = ZekeySpacing.s16),
            )
        }

        // What stays on the phone and what is sent, voice typing, crash reports and the ad-consent entry: unchanged texts.
        InfoCard(stringResource(R.string.pv_device_title), listOf(R.string.pv_device_keystrokes, R.string.pv_device_dictionary, R.string.pv_device_offline))
        InfoCard(stringResource(R.string.pv_server_title), listOf(R.string.pv_server_ai, R.string.pv_server_account, R.string.pv_server_never))
        InfoCard(stringResource(R.string.pv_voice_title), listOf(R.string.pv_voice_body))
        GroupedCard(header = stringResource(R.string.pv_crash_title)) {
            ListRow(
                title = stringResource(R.string.pv_crash_switch),
                trailing = ListRowTrailing.Toggle(crashReportsOn, onCrashReports),
                modifier = Modifier.testTag(PV_CRASH_TAG),
            )
            Text(
                stringResource(R.string.pv_crash_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = ZekeySpacing.s16, end = ZekeySpacing.s16, bottom = ZekeySpacing.s12),
            )
        }
        adPrivacy()

        if (account == AccountStatus.Guest) {
            Text(stringResource(R.string.pv_guest_note), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        GroupedCard(header = stringResource(R.string.pvx_group_data)) {
            ListRow(
                title = stringResource(R.string.pv_open_history),
                subtitle = stringResource(if (historyOn) R.string.pv_history_is_on else R.string.pv_history_is_off),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_clock),
                trailing = ListRowTrailing.Chevron,
                onClick = { onOpen(PrivacyRoute.HISTORY) },
                showDivider = true,
                modifier = Modifier.testTag(PV_ROW_HISTORY_TAG),
            )
            ListRow(
                title = stringResource(R.string.pv_open_consent_history),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_book),
                trailing = ListRowTrailing.Chevron,
                onClick = { onOpen(PrivacyRoute.CONSENT_HISTORY) },
                showDivider = true,
                modifier = Modifier.testTag(PV_ROW_CONSENT_HISTORY_TAG),
            )
            ListRow(
                title = stringResource(R.string.pvx_download),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_external),
                trailing = ListRowTrailing.Chevron,
                onClick = { onOpen(PrivacyRoute.EXPORT) },
                showDivider = true,
                modifier = Modifier.testTag(PV_ROW_DOWNLOAD_TAG),
            )
            ListRow(
                title = stringResource(R.string.pvx_delete_account),
                subtitle = stringResource(R.string.pvx_delete_account_sub),
                leadingIcon = painterResource(ImeR.drawable.zk_ic_trash),
                trailing = ListRowTrailing.Chevron,
                onClick = { onOpen(PrivacyRoute.DELETE) },
                titleColor = colors.danger,
                modifier = Modifier.testTag(PV_ROW_DELETE_TAG),
            )
        }
    }

    confirming?.let { code ->
        val def = ConsentCatalog.of(code)
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(R.string.pv_withdraw_title, def?.title?.let { stringResource(it) }.orEmpty())) },
            text = { Text(def?.effect?.let { stringResource(it) }.orEmpty()) },
            confirmButton = { TextButton(onClick = { confirming = null; onSet(code, false) }) { Text(stringResource(R.string.pv_withdraw)) } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text(stringResource(R.string.pd_cancel)) } },
        )
    }
}

/**
 * One consent's [row] with a "Details" button under it. The button expands the consent's full text (its catalog body,
 * which carries the disclosures the one-line description leaves out) inline; collapsed by default. The button reports
 * Expanded or Collapsed to TalkBack and names the consent, since the page has many "Details" buttons. The divider is
 * drawn here, below the details, instead of by the row.
 */
@Composable
private fun ConsentItem(def: ConsentDef, showDivider: Boolean, row: @Composable () -> Unit) {
    val colors = ZekeyTheme.colors
    var expanded by rememberSaveable(def.code) { mutableStateOf(false) }
    val title = stringResource(def.title)
    val label = stringResource(if (expanded) R.string.pvx_hide_details_for else R.string.pvx_details_for, title)
    val state = stringResource(if (expanded) R.string.pvx_expanded else R.string.pvx_collapsed)
    Column {
        row()
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier
                .padding(start = ZekeySpacing.s8)
                .testTag(consentDetailsTag(def.code))
                .semantics {
                    contentDescription = label
                    stateDescription = state
                },
        ) {
            Text(stringResource(if (expanded) R.string.pvx_hide_details else R.string.pvx_details), style = MaterialTheme.typography.labelLarge, color = colors.accent)
        }
        if (expanded) {
            Text(
                stringResource(def.body),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier
                    .padding(start = ZekeySpacing.s16, end = ZekeySpacing.s16, bottom = ZekeySpacing.s12)
                    .testTag(consentBodyTag(def.code)),
            )
        }
        if (showDivider) HorizontalDivider(Modifier.padding(start = ZekeySpacing.s16), color = colors.borderSubtle)
    }
}

/** A plain card of statements under a heading (the unchanged privacy notes). */
@Composable
private fun InfoCard(header: String, lines: List<Int>) {
    val colors = ZekeyTheme.colors
    GroupedCard(header = header) {
        Column(
            Modifier.padding(ZekeySpacing.s16),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
        ) {
            lines.forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary) }
        }
    }
}
