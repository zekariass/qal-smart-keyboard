package com.qalsmartkeyboard.app.passwordmanager

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.autofill.AutofillUnlockPane
import com.qalsmartkeyboard.app.autofill.openSignIn
import com.qalsmartkeyboard.app.autofill.promptBiometricStarter
import com.qalsmartkeyboard.app.autofill.secureVaultWindow

/**
 * "Unlock" in the keyboard's vault panel (ADR 0051): the same unlock pane as autofill's "Unlock Zekey", above the app the
 * person is typing in. It reports only yes or no to the keyboard ([KeyboardUnlockRelay]); the keyboard's panel opens again
 * by itself when the field takes focus back. On success one grace window keeps an auto-lock of "Immediately" from locking
 * the vault as soon as this screen closes ([KeyboardVaultPort] ends it). Secure window, no Recents entry or thumbnail, no
 * history, not exported, its own task.
 */
class KeyboardVaultUnlockActivity : FragmentActivity() {
    private var reported = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureVaultWindow(this)
        val repository = PasswordVaultRepositoryProvider.get(this)
        if (repository.isUnlocked()) {
            done(repository, true)
            return
        }
        setContent {
            VaultBackdrop {
                AutofillUnlockPane(
                    unlock = { password -> runCatching { repository.unlockVault(password.toCharArray()) }.getOrNull() },
                    biometricAvailable = repository.canUseBiometricUnlock(),
                    biometric = promptBiometricStarter(this@KeyboardVaultUnlockActivity, repository),
                    unlockWithBiometric = { cipher -> runCatching { repository.unlockWithBiometric(cipher) }.getOrNull() },
                    onUnlocked = { done(repository, true) },
                    onSignIn = {
                        openSignIn(this@KeyboardVaultUnlockActivity)
                        done(repository, false)
                    },
                    onCancel = { done(repository, false) },
                    subtitle = stringResource(R.string.pm_kb_unlock_subtitle),
                )
            }
        }
    }

    private fun done(repository: PasswordVaultRepository, unlocked: Boolean) {
        if (reported) return
        reported = true
        val ok = unlocked && repository.isUnlocked()
        if (ok) repository.grantGrace(owner = GraceOwner.KEYBOARD)
        KeyboardUnlockRelay.report(ok)
        finish()
    }

    override fun onDestroy() {
        // Closed without an answer (Back, another app on top with noHistory): the keyboard is told no. Not on a rotation.
        if (!reported && isFinishing) {
            reported = true
            KeyboardUnlockRelay.report(false)
        }
        super.onDestroy()
    }
}
