package com.qalsmartkeyboard.app.autofill

import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import androidx.annotation.RequiresApi
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepositoryProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Android Autofill Framework integration (API 26+). It never uses the keyboard input pipeline. Datasets are only
 * offered for an https page reported by a verified browser whose host matches the login, or for an ordinary app whose
 * package and signing certificate match it (see [RequesterVerifier]); the user must tap a dataset. "Search Zekey" lets
 * the person pick any login for an acceptable requester and link it (P1). Package checks and decryption run off the
 * main thread and stop when the framework cancels the request. Every failure answers "nothing to offer" instead of
 * crashing the process the keyboard shares (R2-09).
 */
@RequiresApi(Build.VERSION_CODES.O)
class ZekeyAutofillService : AutofillService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + SilentExceptionHandler)

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val answer = OnceResponder<FillResponse?> { callback.onSuccess(it) }
        try {
            val structure = request.fillContexts.lastOrNull()?.structure ?: return run { answer.send(null) }
            val form = AutofillForm.parse(structure)
            if (!form.canFill) return run { answer.send(null) }
            val manual = request.flags and FillRequest.FLAG_MANUAL_REQUEST != 0
            val repository = PasswordVaultRepositoryProvider.get(this)
            val job = scope.launch {
                val response = try {
                    val origin = AutofillResponses.originOf(this@ZekeyAutofillService, form)
                    when {
                        // An http page or an unverified browser can never match: no unlock prompt for it either.
                        !AutofillPlanner.offersUnlock(form, origin) -> null
                        // Signed out with no vault on this phone: nothing could ever be unlocked (R2-06, D13).
                        !repository.canServeAutofill() -> null
                        !repository.isUnlocked() -> AutofillResponses.authentication(this@ZekeyAutofillService, form, request.id, manual)
                        else -> {
                            val entries = runCatching { repository.entries() }.getOrDefault(emptyList())
                            ensureActive()
                            AutofillResponses.fillResponse(this@ZekeyAutofillService, form, origin, entries, request.id, manual)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                ensureActive()
                answer.send(response)
            }
            cancellationSignal.setOnCancelListener { job.cancel() }
        } catch (e: Exception) {
            answer.send(null)
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // Saving through the framework needs a dedicated confirmation flow; the vault UI already provides explicit save.
        OnceResponder<Unit> { callback.onSuccess() }.send(Unit)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
