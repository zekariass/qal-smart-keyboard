package com.qalsmartkeyboard.app.passwordmanager

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.qalsmartkeyboard.api.SessionState
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.auth.AuthGraph
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.decodeBase64

/**
 * Process-wide vault repository. The unlocked DEK session is in-memory state, so the main UI, the AutofillService and
 * the CredentialProviderService must share one instance: separate instances would each be locked independently and the
 * operating-system autofill flow could never observe the unlock performed in the app.
 *
 * The first [get] also wires the process-level lock triggers: the app's foreground state (any visible activity,
 * tracked for the whole process because the keyboard keeps it alive after the app is closed), screen off/on (the
 * auto-lock timer does not run in deep sleep), and the session listener (sign-out, expiry, deletion or account switch
 * end the vault session; the end reason decides whether local files are kept). Background synchronisation runs as a
 * unique WorkManager job ([PasswordVaultSyncWorker]).
 */
object PasswordVaultRepositoryProvider {
    @Volatile
    private var instance: PasswordVaultRepository? = null

    fun get(context: Context): PasswordVaultRepository = instance ?: synchronized(this) {
        instance ?: run {
            val app = context.applicationContext
            val graph = AuthGraph.get(app)
            val session = graph.session
            val repository = PasswordVaultRepository(
                app,
                graph.clients.api(::PasswordVaultApi),
                graph.clients.api(::PasswordWebsiteCatalogApi),
                "${Build.MANUFACTURER} ${Build.MODEL}",
                accountId = { session.tokens()?.accessToken?.let(::accessTokenSubject) },
                syncRequester = { PasswordVaultSyncWorker.request(app) },
            )
            session.addListener { repository.onAccountChanged((session.state.value as? SessionState.SignedOut)?.reason) }
            (app as? Application)?.registerActivityLifecycleCallbacks(VaultForegroundTracker(repository))
            ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = repository.onScreenStateChanged()
            }, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            instance = repository
            repository
        }
    }
}

/**
 * The `sub` claim (the account id) of a JWT access token, read without verification: it only decides which account the
 * local vault files belong to, never what the server grants. Null for anything that is not a JWT with a subject.
 */
internal fun accessTokenSubject(token: String): String? = runCatching {
    val payload = token.split('.').takeIf { it.size == 3 }?.get(1) ?: return null
    val text = payload.decodeBase64()?.utf8() ?: return null
    Json.parseToJsonElement(text).jsonObject["sub"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}.getOrNull()

/**
 * Counts the app's started activities. When the last one stops (Home, Recents, screen off, another app) the app is in
 * the background and the vault's auto-lock deadline starts; a configuration change (rotation) is not leaving the app.
 */
internal class VaultForegroundTracker(private val repository: PasswordVaultRepository) : Application.ActivityLifecycleCallbacks {
    private var started = 0

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) repository.onForeground()
    }

    override fun onActivityStopped(activity: Activity) {
        if (started > 0) started--
        if (started == 0 && !activity.isChangingConfigurations) repository.onBackground()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
