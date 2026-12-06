package com.qalsmartkeyboard.app

import android.app.Application
import android.util.Log
import com.qalsmartkeyboard.app.ai.BaseUrlGuard
import com.qalsmartkeyboard.app.ai.AiGraph
import com.qalsmartkeyboard.app.crash.CrashReporting
import com.qalsmartkeyboard.ime.AppLanguage
import com.qalsmartkeyboard.app.auth.AuthGraph
import com.qalsmartkeyboard.app.auth.AutoGuestProviderImpl
import com.qalsmartkeyboard.ime.ai.AiActionsHolder
import com.qalsmartkeyboard.ime.ai.AutoGuestHolder
import com.qalsmartkeyboard.ime.theme.ThemeAccessHolder
import com.qalsmartkeyboard.app.monetization.ThemeCatalogSync
import com.qalsmartkeyboard.ime.utilities.FxRateSourceHolder
import com.qalsmartkeyboard.ime.vault.VaultFillPortHolder
import com.qalsmartkeyboard.app.passwordmanager.KeyboardVaultPort

/**
 * Registers what the keyboard service cannot know itself (A2.5): the system creates
 * `KeyboardImeService`, and `:ime` has no network code, so the AI implementation is handed over
 * here as a factory. Nothing is built now (Keystore and file I/O); the service calls the factory on
 * its own background thread.
 *
 * Crash reporting (ADR 0024) also starts here: the Application runs once per process and the keyboard service lives in
 * this process, so the app and the keyboard are both covered while `:ime` stays network-free.
 */
class QalApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporting.install(this)
        AppLanguage.syncToPlatform(this) // ADR 0032: a UI language chosen before an upgrade to Android 13
        val context = applicationContext
        if (BuildConfig.DEBUG) BaseUrlGuard.check(BuildConfig.API_BASE_URL, BaseUrlGuard.isEmulator()) { Log.w("QalApi", it) }
        AiActionsHolder.factory = { AiGraph.get(context).actions }
        ThemeAccessHolder.factory = { AiGraph.get(context).themeAccess }
        FxRateSourceHolder.factory = { AiGraph.get(context).fxRates }
        AutoGuestHolder.factory = { AutoGuestProviderImpl(AuthGraph.get(context).repository) }
        VaultFillPortHolder.factory = { KeyboardVaultPort.create(context) } // the keyboard's vault panel (ADR 0051)
        Thread({ ThemeCatalogSync.preload(context) }, "qal-remote-themes").start()
    }
}
