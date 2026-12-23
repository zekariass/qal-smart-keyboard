package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.autofill.AutofillEnablement
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.qalsmartkeyboard.ime.R as ImeR

// -----------------------------------------------------------------------------------------------
// "Set up quick access" (R2 P7): which of the switches that put passwords within reach are on
// -----------------------------------------------------------------------------------------------

/** The switches that decide where Zekey's passwords are within reach. */
internal enum class QuickAccessItem { AUTOFILL, CREDENTIAL_MANAGER, CHROME, BIOMETRIC, KEYBOARD }

/**
 * What the screen may say about one item. [CANNOT_CHECK] is a real answer: Android or the other app does not let Zekey read
 * the setting, and the screen never turns that into "on" or "off" (R2 P7). [UNAVAILABLE] is only for the fingerprint: the
 * phone has no strong biometric that could open the vault.
 */
internal enum class QuickAccessState { ON, OFF, CANNOT_CHECK, UNAVAILABLE }

/** What the system reports about Zekey as a keyboard. */
internal enum class KeyboardFact { CURRENT, ENABLED_NOT_CURRENT, NOT_ENABLED, UNKNOWN }

internal data class QuickAccessRow(val item: QuickAccessItem, val state: QuickAccessState, val keyboard: KeyboardFact? = null)

/** Where the facts come from, so the rules below are tested with a fake. A null answer means "this item does not exist here". */
internal interface QuickAccessProbe {
    fun autofillService(): AutofillEnablement.Check?
    fun credentialManager(): AutofillEnablement.Check?
    fun chrome(): AutofillEnablement.Check?
    fun keyboard(): KeyboardFact
}

internal object QuickAccessChecks {
    private fun AutofillEnablement.Check.state() = when (this) {
        AutofillEnablement.Check.ON -> QuickAccessState.ON
        AutofillEnablement.Check.OFF -> QuickAccessState.OFF
        AutofillEnablement.Check.UNKNOWN -> QuickAccessState.CANNOT_CHECK
    }

    /** The rows this phone has, in the order they are shown. Items the phone cannot have (Chrome missing, Android 13) are left out. */
    fun rows(probe: QuickAccessProbe, biometricSupported: Boolean, biometricEnabled: Boolean): List<QuickAccessRow> = buildList {
        probe.autofillService()?.let { add(QuickAccessRow(QuickAccessItem.AUTOFILL, it.state())) }
        probe.credentialManager()?.let { add(QuickAccessRow(QuickAccessItem.CREDENTIAL_MANAGER, it.state())) }
        probe.chrome()?.let { add(QuickAccessRow(QuickAccessItem.CHROME, it.state())) }
        add(
            QuickAccessRow(
                QuickAccessItem.BIOMETRIC,
                when {
                    biometricEnabled -> QuickAccessState.ON
                    biometricSupported -> QuickAccessState.OFF
                    else -> QuickAccessState.UNAVAILABLE
                },
            ),
        )
        val keyboard = probe.keyboard()
        add(
            QuickAccessRow(
                QuickAccessItem.KEYBOARD,
                when (keyboard) {
                    KeyboardFact.CURRENT -> QuickAccessState.ON
                    KeyboardFact.UNKNOWN -> QuickAccessState.CANNOT_CHECK
                    else -> QuickAccessState.OFF
                },
                keyboard,
            ),
        )
    }

    /** How many items are on, out of those that can be switched on here (items that cannot be checked or are unavailable count in the total only). */
    fun summary(rows: List<QuickAccessRow>): Pair<Int, Int> =
        rows.count { it.state == QuickAccessState.ON } to rows.count { it.state != QuickAccessState.UNAVAILABLE }

    /** The real system, read through the platform APIs; every read is guarded, a failure is "cannot check". */
    fun system(context: Context): QuickAccessProbe = object : QuickAccessProbe {
        override fun autofillService() = AutofillEnablement.autofillServiceCheck(context)
        override fun credentialManager() = AutofillEnablement.credentialProviderCheck(context)
        override fun chrome() = AutofillEnablement.chromeCheck(context)
        override fun keyboard(): KeyboardFact = runCatching { readKeyboard(context) }.getOrDefault(KeyboardFact.UNKNOWN)
    }

    private fun readKeyboard(context: Context): KeyboardFact {
        val pkg = context.packageName
        val imm = context.getSystemService(InputMethodManager::class.java) ?: return KeyboardFact.UNKNOWN
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            imm.currentInputMethodInfo?.packageName
        } else {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        } ?: return KeyboardFact.UNKNOWN
        return when {
            current == pkg -> KeyboardFact.CURRENT
            imm.enabledInputMethodList.any { it.packageName == pkg } -> KeyboardFact.ENABLED_NOT_CURRENT
            else -> KeyboardFact.NOT_ENABLED
        }
    }
}

/**
 * The setup screen. [read] is called off the main thread (some answers come from other apps) when the screen opens and
 * every time the app comes back to the front, because the switches live in Android's own settings. Each row has the state in
 * words and an icon (not colour alone), a short explanation, and one button for the screen that changes it.
 */
@Composable
internal fun QuickAccessScreen(
    read: () -> List<QuickAccessRow>,
    afterCreation: Boolean,
    onAction: (QuickAccessRow) -> Unit,
    onBack: () -> Unit,
    /** Changes when something this screen shows changed from inside the app (fingerprint turned on): the rows are read again. */
    refreshKey: Any? = null,
    readDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    var tick by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<QuickAccessRow>?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val currentRead by rememberUpdatedState(read)
    LaunchedEffect(tick, refreshKey) { rows = withContext(readDispatcher) { currentRead() } }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(R.string.pm_qa_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(if (afterCreation) R.string.pm_qa_first_intro else R.string.pm_qa_intro),
                style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary,
            )
            val shown = rows
            if (shown == null) {
                Text(stringResource(R.string.pm_qa_checking), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
            } else {
                val (on, total) = QuickAccessChecks.summary(shown)
                Text(
                    stringResource(R.string.pm_qa_summary, on, total),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary,
                    modifier = Modifier.semantics { heading() },
                )
                shown.forEach { row -> QuickAccessCard(row, onAction) }
            }
            Text(stringResource(R.string.pm_qa_refresh_note), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
            if (afterCreation) VaultPrimaryButton(stringResource(R.string.pm_qa_done), onClick = onBack)
        }
    }
}

@Composable
private fun QuickAccessCard(row: QuickAccessRow, onAction: (QuickAccessRow) -> Unit) {
    val text = QuickAccessText.of(row)
    VaultSectionCard {
        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(text.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val (icon, tint) = when (row.state) {
                    QuickAccessState.ON -> ImeR.drawable.zk_ic_check to VaultColors.Success
                    QuickAccessState.OFF -> R.drawable.ic_vault_warning to VaultColors.Amber
                    QuickAccessState.CANNOT_CHECK, QuickAccessState.UNAVAILABLE -> ImeR.drawable.zk_ic_info to VaultColors.TextSecondary
                }
                Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(18.dp))
                Text(stringResource(text.stateLabel), fontWeight = FontWeight.SemiBold, color = tint, style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(text.status), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary)
            Text(stringResource(text.explain), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
        }
        text.action?.let { VaultSecondaryButton(stringResource(it), modifier = Modifier.fillMaxWidth()) { onAction(row) } }
    }
}

/** The words of one row, by item and state (string ids), so the table is checked by a plain test. */
internal class QuickAccessText(val title: Int, val stateLabel: Int, val status: Int, val explain: Int, val action: Int?) {
    companion object {
        private fun label(state: QuickAccessState) = when (state) {
            QuickAccessState.ON -> R.string.pm_qa_state_on
            QuickAccessState.OFF -> R.string.pm_qa_state_off
            QuickAccessState.CANNOT_CHECK -> R.string.pm_qa_state_cannot_check
            QuickAccessState.UNAVAILABLE -> R.string.pm_qa_state_unavailable
        }

        fun of(row: QuickAccessRow): QuickAccessText {
            val s = row.state
            return when (row.item) {
                QuickAccessItem.AUTOFILL -> QuickAccessText(
                    R.string.pm_qa_autofill_title, label(s),
                    when (s) { QuickAccessState.ON -> R.string.pm_qa_autofill_on; QuickAccessState.OFF -> R.string.pm_qa_autofill_off; else -> R.string.pm_qa_autofill_unknown },
                    R.string.pm_qa_autofill_explain,
                    if (s == QuickAccessState.OFF) R.string.pm_qa_action_choose_zekey else R.string.pm_qa_action_open_settings,
                )
                QuickAccessItem.CREDENTIAL_MANAGER -> QuickAccessText(
                    R.string.pm_qa_cm_title, label(s),
                    when (s) { QuickAccessState.ON -> R.string.pm_qa_cm_on; QuickAccessState.OFF -> R.string.pm_qa_cm_off; else -> R.string.pm_qa_cm_unknown },
                    R.string.pm_qa_cm_explain,
                    R.string.pm_qa_action_open_settings,
                )
                QuickAccessItem.CHROME -> QuickAccessText(
                    R.string.pm_qa_chrome_title, label(s),
                    when (s) { QuickAccessState.ON -> R.string.pm_qa_chrome_on; QuickAccessState.OFF -> R.string.pm_qa_chrome_off; else -> R.string.pm_qa_chrome_unknown },
                    R.string.pm_qa_chrome_explain,
                    R.string.pm_qa_action_open_chrome,
                )
                QuickAccessItem.BIOMETRIC -> QuickAccessText(
                    R.string.pm_qa_bio_title, label(s),
                    when (s) { QuickAccessState.ON -> R.string.pm_qa_bio_on; QuickAccessState.OFF -> R.string.pm_qa_bio_off; else -> R.string.pm_qa_bio_unavailable },
                    R.string.pm_qa_bio_explain,
                    when (s) { QuickAccessState.OFF -> R.string.pm_qa_action_turn_on; QuickAccessState.UNAVAILABLE -> R.string.pm_qa_action_phone_security; else -> null },
                )
                QuickAccessItem.KEYBOARD -> QuickAccessText(
                    R.string.pm_qa_kb_title, label(s),
                    when (s) { QuickAccessState.ON -> R.string.pm_qa_kb_on; QuickAccessState.OFF -> R.string.pm_qa_kb_off; else -> R.string.pm_qa_kb_unknown },
                    R.string.pm_qa_kb_explain,
                    if (s == QuickAccessState.ON) null else R.string.pm_qa_action_choose_keyboard,
                )
            }
        }
    }
}
