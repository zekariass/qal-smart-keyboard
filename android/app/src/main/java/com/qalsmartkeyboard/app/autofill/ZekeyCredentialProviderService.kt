package com.qalsmartkeyboard.app.autofill

import android.app.PendingIntent
import android.app.slice.Slice
import android.app.slice.SliceSpec
import android.content.Intent
import android.credentials.ClearCredentialStateException
import android.credentials.GetCredentialException
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import android.service.credentials.BeginCreateCredentialRequest
import android.service.credentials.BeginCreateCredentialResponse
import android.service.credentials.BeginGetCredentialOption
import android.service.credentials.BeginGetCredentialRequest
import android.service.credentials.BeginGetCredentialResponse
import android.service.credentials.ClearCredentialStateRequest
import android.service.credentials.CredentialProviderService
import androidx.annotation.RequiresApi

/**
 * Android Credential Manager provider surface (API 34+). Password entries are deliberately exposed only through an
 * authentication action: Android opens Zekey, the user unlocks/selects explicitly, and the platform redelivers the
 * credential flow. This avoids silently disclosing vault metadata or passwords to a calling app.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class ZekeyCredentialProviderService : CredentialProviderService() {

    override fun onBeginGetCredential(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        val passwordOptions = request.beginGetCredentialOptions.filter { it.type == "android.credentials.TYPE_PASSWORD_CREDENTIAL" }
        if (passwordOptions.isEmpty()) {
            callback.onResult(BeginGetCredentialResponse.Builder().build())
            return
        }
        val intent = Intent(this, AutofillUnlockActivity::class.java)
        val pending = PendingIntent.getActivity(this, 2, intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val slice = Slice.Builder(Uri.parse("zekey://password-manager/unlock"), SliceSpec("zekey-unlock", 1))
            .addText("Unlock Zekey Password Manager", null, listOf(Slice.HINT_TITLE))
            .addText("Authentication is required before a password is supplied", null, emptyList())
            .addAction(pending, Slice.Builder(Uri.parse("zekey://password-manager/action"), SliceSpec("zekey-action", 1)).build(), null)
            .build()
        val response = BeginGetCredentialResponse.Builder()
            .addAuthenticationAction(android.service.credentials.Action(slice))
            .build()
        callback.onResult(response)
    }

    override fun onBeginCreateCredential(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, android.credentials.CreateCredentialException>,
    ) {
        // Credential Manager save is not supported: writes go through the explicit vault UI where the destination and
        // custom/catalogue website association are shown. Returning an empty response makes the OS try another provider.
        callback.onResult(BeginCreateCredentialResponse())
    }

    override fun onClearCredentialState(
        request: ClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void, ClearCredentialStateException>,
    ) {
        callback.onResult(null)
    }
}
