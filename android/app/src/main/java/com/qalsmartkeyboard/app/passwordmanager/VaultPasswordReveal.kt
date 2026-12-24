package com.qalsmartkeyboard.app.passwordmanager

import android.os.Build
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.VaultSession
import kotlinx.coroutines.CancellationException
import com.qalsmartkeyboard.ime.R as ImeR

/**
 * [this] prompt, and when it cannot run at all ([RevealPromptFailure.UNAVAILABLE]: no screen lock and no enrolled
 * biometric) [fallback] instead (U5.2b). A cancel or an error of [this] prompt ends the request as before; the fallback is
 * never offered then.
 */
internal fun RevealPrompt.orWhenUnavailable(fallback: RevealPrompt) = RevealPrompt { onSuccess, onFailure ->
    show(onSuccess) { failure ->
        if (failure == RevealPromptFailure.UNAVAILABLE) fallback.show(onSuccess, onFailure) else onFailure(failure)
    }
}

/**
 * Slows down guessing the master password in the reveal dialog (U5.2b): [freeTries] wrong passwords in a row are free,
 * after that each try waits [waitMillis] after the last wrong one. A right password starts over. On [clock]
 * (elapsedRealtime in production), in memory only. The unlock screen has no limit of its own; each try costs an Argon2id
 * derivation there and here.
 */
internal class RevealPasswordThrottle(
    private val clock: () -> Long,
    private val freeTries: Int = 5,
    private val waitMillis: Long = 30_000L,
) {
    private var wrong = 0
    private var lastWrongAt = 0L

    /** How long until the next try may run; 0 when it may run now. */
    @Synchronized
    fun remainingWait(): Long =
        if (wrong < freeTries) 0L else (lastWrongAt + waitMillis - clock()).coerceIn(0L, waitMillis)

    @Synchronized
    fun onWrong() {
        wrong++
        lastWrongAt = clock()
    }

    @Synchronized
    fun onRight() {
        wrong = 0
    }
}

/**
 * The master-password fallback of the reveal gate (U5.2b) as a [RevealPrompt]: [show] opens [MasterPasswordRevealDialog],
 * which [submit]s the typed password to [verify] (the repository's side-effect-free [PasswordVaultRepository.verifyMasterPassword]).
 * Only a right password calls the request's success; [cancel] (and a lock) ends it as cancelled. Exactly one callback runs
 * per request. The typed password is plain Compose state, like the unlock screen's, never saved across a rotation, and
 * emptied whenever the dialog closes; the copy handed to [verify] is zeroed after the check.
 */
internal class MasterPasswordReveal(
    private val verify: suspend (CharArray) -> Boolean,
    private val throttle: RevealPasswordThrottle,
) : RevealPrompt {
    private class Request(val onSuccess: () -> Unit, val onFailure: (RevealPromptFailure) -> Unit)

    /** Why the last try did not show the secret. */
    sealed interface Problem {
        data object Wrong : Problem
        data class TooManyTries(val seconds: Int) : Problem
        data class Failed(@param:StringRes val message: Int) : Problem
    }

    private var request by mutableStateOf<Request?>(null)
    val isOpen: Boolean get() = request != null
    var password by mutableStateOf("")
    var visible by mutableStateOf(false)
    var checking by mutableStateOf(false)
        private set
    var problem by mutableStateOf<Problem?>(null)
        private set

    /** Something is typed and no check is running. */
    val canSubmit: Boolean get() = !checking && password.isNotEmpty()

    override fun show(onSuccess: () -> Unit, onFailure: (RevealPromptFailure) -> Unit) {
        // One request at a time (the gate never asks twice); a second one is turned away, the open one stays.
        if (request != null) {
            onFailure(RevealPromptFailure.CANCELLED)
            return
        }
        clear()
        request = Request(onSuccess, onFailure)
    }

    /** Cancel, back, a tap outside, or the vault locked: nothing is shown. */
    fun cancel() {
        val open = request ?: return
        close()
        open.onFailure(RevealPromptFailure.CANCELLED)
    }

    /** Checks the typed password (off the main thread: the repository runs the key derivation on Dispatchers.Default). */
    suspend fun submit() {
        val open = request ?: return
        if (checking || password.isEmpty()) return
        val wait = throttle.remainingWait()
        if (wait > 0) {
            problem = Problem.TooManyTries(seconds(wait))
            return
        }
        checking = true
        problem = null
        val chars = password.toCharArray()
        val outcome = try {
            Result.success(verify(chars))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            chars.fill('\u0000')
            checking = false
        }
        // Closed while checking (cancelled, locked): the answer no longer counts, a right password included.
        if (request !== open) return
        val right = outcome.getOrElse { e ->
            if (e is VaultSession.VaultLockedException) cancel() else problem = Problem.Failed(VaultMessages.forException(e))
            return
        }
        if (right) {
            throttle.onRight()
            close()
            open.onSuccess()
        } else {
            throttle.onWrong()
            val after = throttle.remainingWait()
            problem = if (after > 0) Problem.TooManyTries(seconds(after)) else Problem.Wrong
        }
    }

    private fun close() {
        request = null
        clear()
    }

    private fun clear() {
        password = ""
        visible = false
        problem = null
        checking = false
    }

    private fun seconds(millis: Long) = ((millis + 999) / 1000).toInt()
}

/**
 * Tests only: shows the master-password step in a focusable popup instead of a dialog window. Robolectric never becomes
 * idle while a dialog window holds a text field, so the host tests set this; everything inside is the same.
 */
internal val LocalRevealDialogAsPopup = staticCompositionLocalOf { false }

/**
 * "Enter your master password" (U5.2b): the reveal gate's step on a phone with no screen lock and no biometric. No Figma
 * frame; the vault's dialog (as [VaultConfirmDialog]) with the unlock step's parts: the lock badge, the vault's password
 * field with its eye, a wrong password as the field's error (announced), the keyboard's Done key confirms. The dialog's
 * window is kept out of autofill (nothing fills the field or offers to save it). The body scrolls and nothing is cut, so
 * the field and the buttons stay whole and reachable at 200 % font.
 */
@Composable
internal fun MasterPasswordRevealDialog(state: MasterPasswordReveal, onSubmit: () -> Unit) {
    if (!state.isOpen) return
    if (LocalRevealDialogAsPopup.current) {
        Popup(alignment = Alignment.Center, onDismissRequest = state::cancel, properties = PopupProperties(focusable = true)) {
            MasterPasswordRevealCard(state, onSubmit)
        }
        return
    }
    AlertDialog(
        onDismissRequest = state::cancel,
        shape = RoundedCornerShape(20.dp),
        containerColor = VaultColors.Surface,
        icon = { RevealBadge() },
        title = { RevealTitle() },
        text = {
            KeepOutOfAutofill()
            RevealBody(state, onSubmit)
        },
        confirmButton = { RevealConfirm(state, onSubmit) },
        dismissButton = { RevealCancel(state) },
    )
}

/** The dialog's parts on a card of their own, for [LocalRevealDialogAsPopup] (tests). */
@Composable
internal fun MasterPasswordRevealCard(state: MasterPasswordReveal, onSubmit: () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = VaultColors.Surface) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RevealBadge()
            RevealTitle()
            RevealBody(state, onSubmit)
            Row(Modifier.align(Alignment.End)) {
                RevealCancel(state)
                RevealConfirm(state, onSubmit)
            }
        }
    }
}

@Composable
private fun RevealBadge() {
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(VaultColors.PrimarySoft), contentAlignment = Alignment.Center) {
        Icon(painterResource(ImeR.drawable.zk_ic_lock), null, tint = VaultColors.Primary, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun RevealTitle() {
    Text(
        stringResource(R.string.pm_reveal_pw_title), fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary,
        textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun RevealBody(state: MasterPasswordReveal, onSubmit: () -> Unit) {
    val focus = remember { FocusRequester() }
    val problem = when (val p = state.problem) {
        null -> null
        MasterPasswordReveal.Problem.Wrong -> stringResource(R.string.pm_err_wrong_password)
        is MasterPasswordReveal.Problem.TooManyTries -> pluralStringResource(R.plurals.pm_reveal_pw_wait, p.seconds, p.seconds)
        is MasterPasswordReveal.Problem.Failed -> stringResource(p.message)
    }
    // The keyboard comes up with the dialog, as on the unlock screen.
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.pm_reveal_pw_body), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextSecondary)
        VaultPasswordInput(
            stringResource(R.string.pm_master_password), state.password,
            { if (!state.checking) state.password = it },
            state.visible,
            onImeDone = { if (state.canSubmit) onSubmit() },
            focusRequester = focus,
            errorText = problem,
        ) { state.visible = !state.visible }
        if (state.checking) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = VaultColors.Primary, strokeWidth = 2.dp)
                Text(stringResource(R.string.pm_reveal_pw_checking), style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun RevealConfirm(state: MasterPasswordReveal, onSubmit: () -> Unit) {
    val canSubmit = state.canSubmit
    TextButton(onClick = onSubmit, enabled = canSubmit) {
        Text(stringResource(R.string.pm_reveal_pw_confirm), color = if (canSubmit) VaultColors.PrimaryText else VaultColors.TextSecondary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun RevealCancel(state: MasterPasswordReveal) {
    TextButton(onClick = state::cancel) { Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary) }
}

/** The dialog's own window is not offered to autofill services: the master password is never filled in or saved. */
@Composable
private fun KeepOutOfAutofill() {
    val view = LocalView.current
    DisposableEffect(view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val before = view.importantForAutofill
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            onDispose { view.importantForAutofill = before }
        } else {
            onDispose { }
        }
    }
}
