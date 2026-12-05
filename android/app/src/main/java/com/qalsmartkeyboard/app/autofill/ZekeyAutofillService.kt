package com.qalsmartkeyboard.app.autofill

import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import androidx.annotation.RequiresApi
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Android Autofill Framework integration (API 26+). It never uses the keyboard input pipeline. Datasets are only
 * offered for an https page reported by a verified browser whose host matches the login, or for an ordinary app whose
 * package and signing certificate match it (see [RequesterVerifier]); the user must tap a dataset. Package checks and
 * decryption run off the main thread and stop when the framework cancels the request.
 */
@RequiresApi(Build.VERSION_CODES.O)
class ZekeyAutofillService : AutofillService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        val form = AutofillForm.parse(structure)
        if (form.passwordIds.isEmpty()) return callback.onSuccess(null)
        val repository = PasswordVaultRepositoryProvider.get(this)
        val unlocked = repository.isUnlocked()

        val job = scope.launch {
            val origin = AutofillResponses.originOf(this@ZekeyAutofillService, form)
            val response = when {
                // An http page or an unverified browser can never match: no unlock prompt for it either.
                !origin.canMatch -> null
                !unlocked -> AutofillResponses.authentication(this@ZekeyAutofillService, form)
                else -> {
                    val entries = runCatching { repository.entries() }.getOrDefault(emptyList())
                    ensureActive()
                    AutofillResponses.datasets(this@ZekeyAutofillService, form, origin, entries)
                }
            }
            ensureActive()
            callback.onSuccess(response)
        }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // Saving through the framework needs a dedicated confirmation flow; the vault UI already provides explicit save.
        callback.onSuccess()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
