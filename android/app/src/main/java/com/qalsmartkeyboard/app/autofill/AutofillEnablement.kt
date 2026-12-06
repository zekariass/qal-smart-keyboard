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

    /** The two switches, each with its own row and status in the vault's security settings (R2-07). */
    enum class Surface { AUTOFILL, CREDENTIAL_MANAGER }

    /** Whether this device has [surface] at all (the Credential Manager row is shown on Android 14+ only). */
    fun supported(context: Context, surface: Surface): Boolean = when (surface) {
        Surface.AUTOFILL -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.getSystemService(AutofillManager::class.java)?.isAutofillSupported == true
        Surface.CREDENTIAL_MANAGER -> Build.VERSION.SDK_INT >= 34
    }

    fun enabled(context: Context, surface: Surface): Boolean = when (surface) {
        Surface.AUTOFILL -> legacyServiceEnabled(context)
        Surface.CREDENTIAL_MANAGER -> credentialProviderEnabled(context)
    }

    /**
     * What tapping the row opens: the system dialog that turns [surface] on, or, when it is on already, the page where
     * it is managed or switched off (the request dialog would close at once and the row would seem dead). Android 14+
     * manages both on its "Passwords, passkeys and accounts" page; older versions have no public autofill page, so the
     * system settings open there.
     */
    fun settingsIntent(context: Context, surface: Surface): Intent {
        val pkg = Uri.parse("package:${context.packageName}")
        val on = enabled(context, surface)
        return when {
            Build.VERSION.SDK_INT >= 34 && (surface == Surface.CREDENTIAL_MANAGER || on) -> Intent(Settings.ACTION_CREDENTIAL_PROVIDER, pkg)
            surface == Surface.AUTOFILL && !on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, pkg)
            else -> Intent(Settings.ACTION_SETTINGS)
        }
    }

    /**
     * What the setup screen can honestly say about one switch: on, off, or "cannot check" when Android or the other app does
     * not let this app read it. Never turned into "on" or "off" by guessing.
     */
    enum class Check { ON, OFF, UNKNOWN }

    private fun Boolean.asCheck() = if (this) Check.ON else Check.OFF

    /**
     * Whether Zekey is the chosen autofill service. Null when the phone has no autofill framework at all (nothing to set
     * up); [Check.UNKNOWN] when the system does not answer. `hasEnabledAutofillServices` is true only for the calling app's
     * own service, so it says whether Zekey (not just some service) is chosen.
     */
    fun autofillServiceCheck(context: Context): Check? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val manager = context.getSystemService(AutofillManager::class.java) ?: return Check.UNKNOWN
        return runCatching {
            if (!manager.isAutofillSupported) null else manager.hasEnabledAutofillServices().asCheck()
        }.getOrDefault(Check.UNKNOWN)
    }

    /**
     * Whether Zekey is switched on as a Credential Manager provider. Null before Android 14. The platform call is not
     * available to every app on every build (it throws on some): then the answer is [Check.UNKNOWN], never "off".
     */
    fun credentialProviderCheck(context: Context): Check? {
        if (Build.VERSION.SDK_INT < 34) return null
        val manager = context.getSystemService(android.credentials.CredentialManager::class.java) ?: return Check.UNKNOWN
        return runCatching {
            manager.isEnabledCredentialProviderService(ComponentName(context, ZekeyCredentialProviderService::class.java)).asCheck()
        }.getOrDefault(Check.UNKNOWN)
    }

    /** True when Chrome (stable) is installed and visible to this app. */
    fun chromeInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(CHROME, 0) }.isSuccess

    /** Chrome's "autofill using another service" switch: null when Chrome is not installed, [Check.UNKNOWN] when it does not say. */
    fun chromeCheck(context: Context): Check? {
        if (!chromeInstalled(context)) return null
        return chromeUsesOtherService(context)?.asCheck() ?: Check.UNKNOWN
    }

    private const val CHROME = "com.android.chrome"
    private val CHROME_THIRD_PARTY_MODE: Uri =
        Uri.parse("content://com.android.chrome.AutofillThirdPartyModeContentProvider/autofill_third_party_mode")

    /**
     * Chrome's "Autofill using another service" setting (R2-02): since 2025 Chrome hands web forms to a third-party
     * autofill service only when it is on. True or false when Chrome reports it; null when Chrome is missing, too old,
     * or does not answer (then the setup screen shows the steps as text). Needs a device check before it is relied on.
     */
    fun chromeUsesOtherService(context: Context): Boolean? = runCatching {
        context.contentResolver.query(CHROME_THIRD_PARTY_MODE, arrayOf("autofill_third_party_state"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getInt(0) == 1 else null
        }
    }.getOrNull()

    /** Chrome's own settings page with that switch, for [launch] (which falls back to the system settings). */
    fun chromeAutofillSettingsIntent(): Intent = Intent(Intent.ACTION_APPLICATION_PREFERENCES)
        .addCategory(Intent.CATEGORY_DEFAULT)
        .addCategory(Intent.CATEGORY_APP_BROWSER)
        .addCategory(Intent.CATEGORY_PREFERENCE)
        .setPackage(CHROME)

    /**
     * Starts [intent] through [start], falling back to the system settings when no activity handles it (some OEM, Go or
     * work-profile builds lack the autofill or credential pages; the launch used to crash the app). False when even the
     * fallback could not be opened.
     */
    fun launch(start: (Intent) -> Unit, intent: Intent): Boolean {
        for (candidate in listOf(intent, Intent(Settings.ACTION_SETTINGS))) {
            try {
                start(candidate)
                return true
            } catch (e: android.content.ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
        }
        return false
    }
}
