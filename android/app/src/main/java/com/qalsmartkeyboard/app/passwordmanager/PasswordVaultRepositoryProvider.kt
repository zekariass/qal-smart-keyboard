package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import android.os.Build
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.auth.AuthGraph

/**
 * Process-wide vault repository. The unlocked DEK session is in-memory state, so the main UI, the AutofillService and
 * the CredentialProviderService must share one instance: separate instances would each be locked independently and the
 * operating-system autofill flow could never observe the unlock performed in the app.
 */
object PasswordVaultRepositoryProvider {
    @Volatile
    private var instance: PasswordVaultRepository? = null

    fun get(context: Context): PasswordVaultRepository = instance ?: synchronized(this) {
        instance ?: run {
            val app = context.applicationContext
            val graph = AuthGraph.get(app)
            PasswordVaultRepository(
                app,
                graph.clients.api(::PasswordVaultApi),
                graph.clients.api(::PasswordWebsiteCatalogApi),
                "${Build.MANUFACTURER} ${Build.MODEL}",
            ).also { instance = it }
        }
    }
}
