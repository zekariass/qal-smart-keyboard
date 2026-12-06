package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** What the confirmation after a copy says (R3-05): sensitive values also say when they leave the clipboard. */
internal enum class CopyNotice { SENSITIVE, PLAIN }

/** The host shows the confirmation (a snackbar); a screen shown alone, as in a test, has none. */
internal val LocalCopyNotice = compositionLocalOf<(CopyNotice) -> Unit> { {} }

/**
 * A copy action for the vault screens: puts [value] on the clipboard through [copyToClipboard] (sensitive values are
 * flagged and cleared again after [VaultClipboard.CLEAR_AFTER_MS]) and tells the person it happened. Always an explicit
 * tap; nothing is ever copied by itself.
 */
@Composable
internal fun rememberVaultCopier(): (label: String, value: String, sensitive: Boolean) -> Unit {
    val context = LocalContext.current
    val notify = LocalCopyNotice.current
    return remember(context, notify) {
        { label, value, sensitive ->
            copyToClipboard(context, label, value, sensitive)
            notify(if (sensitive) CopyNotice.SENSITIVE else CopyNotice.PLAIN)
        }
    }
}
