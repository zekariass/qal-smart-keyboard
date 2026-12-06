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
 * the person pick any login for an acceptable requester and link it (P1). Login forms also carry a SaveInfo, so a login
 * typed in another app or site can be saved after a confirmation screen of Zekey's own, and sign-up fields offer a
 * generated password (P2, see [AutofillSaving]). Package checks and decryption run off the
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
            // A sign-up form has nothing to fill but can still be saved and get a generated password (P2).
            if (!form.canFill && !form.hasPasswordField) return run { answer.send(null) }
            val manual = request.flags and FillRequest.FLAG_MANUAL_REQUEST != 0
            // A keyboard that shows inline suggestions (API 30+, Zekey's own among them) asks for chips (ADR 0051).
            val inline: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) request.inlineSuggestionsRequest else null
            val repository = PasswordVaultRepositoryProvider.get(this)
            val clientState = request.clientState
            val job = scope.launch {
                val response = try {
                    val origin = AutofillResponses.originOf(this@ZekeyAutofillService, form)
                    when {
                        // An http page or an unverified browser can never match: no unlock prompt for it either.
                        !origin.canMatch -> null
                        // Signed out with no vault on this phone: nothing could ever be unlocked (R2-06, D13), so no
                        // save prompt either.
                        !repository.canServeAutofill() -> null
                        else -> {
                            val canWrite = !repository.syncState.value.readOnly
                            val save = AutofillSaving.offer(this@ZekeyAutofillService, form, origin, clientState)
                            if (!repository.isUnlocked()) {
                                // The locked chip needs something to fill; a sign-up form gets the generator and the save offer.
                                if (form.canFill) {
                                    AutofillResponses.authentication(this@ZekeyAutofillService, form, request.id, manual, save, inline)
                                } else {
                                    AutofillResponses.fillResponse(this@ZekeyAutofillService, form, origin, emptyList(), request.id, manual, save, canWrite, inline)
                                }
                            } else {
                                val entries = runCatching { repository.entries() }.getOrDefault(emptyList())
                                ensureActive()
                                AutofillResponses.fillResponse(this@ZekeyAutofillService, form, origin, entries, request.id, manual, save, canWrite, inline)
                            }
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

    /**
     * The person confirmed the system's "Save password?" prompt. The typed values are read from the request, put into
     * [PendingSecretHandoff] (memory only) and the system is handed an intent that carries one opaque token: Zekey's own
     * confirmation screen then shows where the login comes from and saves it only after a second, explicit tap (D3). Nothing
     * is saved without it, and nothing is saved from a form the classifier does not call a login or from a requester that
     * Zekey does not trust (P2). Every failure ends the request without a prompt.
     */
    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val answer = OnceResponder<android.content.IntentSender?> { sender ->
            if (sender != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) callback.onSuccess(sender) else callback.onSuccess()
        }
        try {
            val structures = request.fillContexts.map { it.structure }
            val requesterPackage = structures.lastOrNull()?.activityComponent?.packageName
            if (requesterPackage == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return run { answer.send(null) }
            val contexts = structures.map { s -> (0 until s.windowNodeCount).map { ViewNodeAdapter(s.getWindowNodeAt(it).rootViewNode) } }
            val candidate = SaveCandidates.from(requesterPackage, contexts, AutofillSaving.usernameIdOf(request.clientState))
                ?: return run { answer.send(null) }
            val repository = PasswordVaultRepositoryProvider.get(this)
            scope.launch {
                val sender = try {
                    val origin = AutofillResponses.originOf(this@ZekeyAutofillService, candidate.form)
                    if (AutofillSaving.decide(candidate.form, origin, this@ZekeyAutofillService.packageName) != SaveStep.LOGIN ||
                        !repository.canServeAutofill()) null
                    else {
                        PendingSecretHandoff.shared.bindTo(repository)
                        val token = PendingSecretHandoff.shared.put(
                            PendingSave(origin, RequesterVerifier.label(this@ZekeyAutofillService, origin), candidate.username, candidate.password.toCharArray()),
                        )
                        AutofillSaving.saveIntent(this@ZekeyAutofillService, token).intentSender
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                answer.send(sender)
            }
        } catch (e: Exception) {
            answer.send(null)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
