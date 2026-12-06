package com.qalsmartkeyboard.app.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository

/** One login offered for a form: the values it writes, keyed by field. */
@RequiresApi(Build.VERSION_CODES.O)
internal data class PlannedDataset(val entry: PasswordVaultRepository.EntryView, val login: String, val values: List<Pair<AutofillId, String>>)

/** What a fill response offers: matching logins (newest first, at most [AutofillPlanner.MAX_DATASETS]) and "Search Zekey". */
@RequiresApi(Build.VERSION_CODES.O)
internal data class FillPlan(val datasets: List<PlannedDataset>, val search: Boolean)

/**
 * Decides what a fill request is offered, without building any framework object, so the rules are tested on the JVM.
 *
 * - A stored password goes only into [AutofillForm.fillPasswordIds] (R2-03); a username-first page gets the username
 *   alone (R2-04).
 * - At most [MAX_DATASETS] logins (R2-09: a response with dozens of datasets can exceed the binder limit and crash).
 * - "Search Zekey" (P1, R2-08) comes last whenever the requester is [RequestOrigin.searchable]: the person can then pick
 *   any login and link it. On a username-only page it is offered only on a manual request ("Autofill" from the field's
 *   menu), so newsletter and checkout e-mail fields do not all show a Zekey suggestion.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal object AutofillPlanner {
    const val MAX_DATASETS = 20

    /** Whether a locked vault should show the "Unlock Zekey" chip for this form. */
    fun offersUnlock(form: AutofillForm, origin: RequestOrigin): Boolean = form.canFill && origin.canMatch

    fun plan(
        form: AutofillForm,
        origin: RequestOrigin,
        entries: List<PasswordVaultRepository.EntryView>,
        ownPackage: String,
        manual: Boolean,
    ): FillPlan? {
        if (!form.canFill || !origin.canMatch) return null
        val usernameOnly = form.isUsernameOnly
        val datasets = entries.asSequence()
            .filter { origin.matches(it.payload) }
            .mapNotNull { entry ->
                val p = entry.payload
                val login = p.username.ifBlank { p.email }
                val values = buildList {
                    if (login.isNotBlank()) form.usernameIds.forEach { add(it to login) }
                    if (!usernameOnly && p.password.isNotEmpty()) form.fillPasswordIds.forEach { add(it to p.password) }
                }
                val usable = if (usernameOnly) login.isNotBlank() else p.password.isNotEmpty()
                if (usable && values.isNotEmpty()) PlannedDataset(entry, login, values) else null
            }
            .take(MAX_DATASETS)
            .toList()
        val search = origin.searchable(ownPackage) && (!usernameOnly || manual)
        return if (datasets.isEmpty() && !search) null else FillPlan(datasets, search)
    }
}

/** Builds fill responses for the service, for the unlock activity (the auth result) and for the vault search. */
@RequiresApi(Build.VERSION_CODES.O)
internal object AutofillResponses {
    const val EXTRA_REQUEST_ID = "com.qalsmartkeyboard.app.autofill.REQUEST_ID"
    const val EXTRA_MANUAL = "com.qalsmartkeyboard.app.autofill.MANUAL"

    fun originOf(context: Context, form: AutofillForm): RequestOrigin =
        RequesterVerifier.originForAutofill(context, form.packageName, form.webDomain, form.webScheme)

    // Dataset/FillResponse builders deprecated in API 33 are the only ones available down to API 26.
    /** Matching datasets plus "Search Zekey", or null when there is nothing to offer (no Zekey suggestion then). */
    @Suppress("DEPRECATION")
    fun fillResponse(
        context: Context,
        form: AutofillForm,
        origin: RequestOrigin,
        entries: List<PasswordVaultRepository.EntryView>,
        requestId: Int,
        manual: Boolean,
    ): FillResponse? {
        val plan = AutofillPlanner.plan(form, origin, entries, context.packageName, manual) ?: return null
        val requester = RequesterVerifier.label(context, origin)
        val builder = FillResponse.Builder()
        for (d in plan.datasets) {
            val subtitle = if (d.login.isBlank()) requester else "${d.login} · $requester"
            val dataset = Dataset.Builder(presentation(context, d.entry.payload.websiteName.ifBlank { requester }, subtitle))
            d.values.forEach { (id, value) -> dataset.setValue(id, AutofillValue.forText(value)) }
            builder.addDataset(dataset.build())
        }
        if (plan.search) builder.addDataset(searchDataset(context, form, requester, requestId))
        return builder.build()
    }

    /** "Unlock Zekey"; the framework passes the structure to [AutofillUnlockActivity], which returns the datasets. */
    @Suppress("DEPRECATION")
    fun authentication(context: Context, form: AutofillForm, requestId: Int, manual: Boolean): FillResponse {
        val presentation = presentation(
            context, context.getString(R.string.pm_unlock_zekey), context.getString(R.string.pm_autofill_unlock_subtitle),
        )
        val sender = authenticationIntent(context, requestId, manual).intentSender
        return FillResponse.Builder().setAuthentication(form.fillIds.toTypedArray(), sender, presentation).build()
    }

    /**
     * The unlock chip's intent. One per fill request (R2-13): a fixed request code with FLAG_CANCEL_CURRENT made a second
     * concurrent request (split screen, a login dialog over a login screen) cancel the first chip. Mutable so the
     * framework can add EXTRA_ASSIST_STRUCTURE; the explicit component cannot be replaced. Carries no secret.
     */
    fun authenticationIntent(context: Context, requestId: Int, manual: Boolean): PendingIntent {
        val intent = Intent(context, AutofillUnlockActivity::class.java)
            .putExtra(EXTRA_REQUEST_ID, requestId)
            .putExtra(EXTRA_MANUAL, manual)
        return PendingIntent.getActivity(context, requestId, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag())
    }

    /** "Search Zekey" opens [VaultSearchActivity] (dataset authentication); it returns the picked login as a Dataset. */
    fun searchIntent(context: Context, requestId: Int): PendingIntent =
        PendingIntent.getActivity(context, requestId, Intent(context, VaultSearchActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag())

    @Suppress("DEPRECATION")
    private fun searchDataset(context: Context, form: AutofillForm, requester: String, requestId: Int): Dataset {
        val dataset = Dataset.Builder(
            presentation(context, context.getString(R.string.pm_search_zekey), context.getString(R.string.pm_search_subtitle, requester)),
        )
        // No values yet: the picked login is returned by the search activity. The ids say which fields it fills.
        form.fillIds.forEach { dataset.setValue(it, null) }
        dataset.setAuthentication(searchIntent(context, requestId).intentSender)
        return dataset.build()
    }

    /** The dataset for a login the person picked in [VaultSearchActivity]. */
    @Suppress("DEPRECATION")
    fun pickedDataset(context: Context, form: AutofillForm, title: String, login: String, password: String): Dataset? {
        val dataset = Dataset.Builder(presentation(context, title, login))
        var any = false
        if (login.isNotBlank()) form.usernameIds.forEach { dataset.setValue(it, AutofillValue.forText(login)); any = true }
        if (!form.isUsernameOnly && password.isNotEmpty()) {
            form.fillPasswordIds.forEach { dataset.setValue(it, AutofillValue.forText(password)); any = true }
        }
        return if (any) dataset.build() else null
    }

    private fun mutableFlag() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

    private fun presentation(context: Context, title: String, subtitle: String): RemoteViews =
        RemoteViews(context.packageName, R.layout.autofill_dataset).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
        }
}
