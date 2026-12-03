package com.qalsmartkeyboard.app.autofill

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager

/**
 * Checks and requests the platform switches the vault's autofill surfaces need. Android never enables these
 * automatically — the user must confirm in a system dialog — but the request intents focus the dialog on Zekey,
 * so enabling is one tap instead of hunting through settings.
 *
 * Two separate mechanisms exist side by side: the legacy autofill framework service (API 26+, fills most apps and
 * browsers) and the Credential Manager provider (API 34+, serves apps calling the CredentialManager API). Both are
 * needed for full coverage; the legacy service is requested first because it backs the primary autofill experience.
 */
object AutofillEnablement {

    /** True when the legacy autofill service is enabled, or the device is too old to have the framework (nothing to do). */
    fun legacyServiceEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager = context.getSystemService(AutofillManager::class.java) ?: return true
        if (!manager.isAutofillSupported) return true
        return manager.hasEnabledAutofillServices()
    }

    /** True when the Credential Manager provider is enabled, or the device predates Credential Manager (nothing to do). */
    fun credentialProviderEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val manager = context.getSystemService(android.credentials.CredentialManager::class.java) ?: return true
        // isEnabledCredentialProviderService throws on some devices before API 35; treat a failure as "not enabled"
        // so the user is still offered the enablement screen.
        return runCatching {
            manager.isEnabledCredentialProviderService(ComponentName(context, ZekeyCredentialProviderService::class.java))
        }.getOrDefault(false)
    }

    /** True when every mechanism the device supports is already enabled. */
    fun fullyEnabled(context: Context): Boolean =
        legacyServiceEnabled(context) && credentialProviderEnabled(context)

    /**
     * The system-dialog intent for the first mechanism that is still off — the legacy autofill service first, then the
     * Credential Manager provider — or null when nothing is missing. The data URI must be the package for the system
     * to pre-select Zekey in the dialog.
     */
    fun enableIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !legacyServiceEnabled(context)) {
            return Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))
        }
        if (Build.VERSION.SDK_INT >= 34 && !credentialProviderEnabled(context)) {
            return Intent(Settings.ACTION_CREDENTIAL_PROVIDER, Uri.parse("package:${context.packageName}"))
        }
        return null
    }
}
