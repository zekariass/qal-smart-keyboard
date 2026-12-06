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
import com.qalsmartkeyboard.ime.vault.LoginMask

/** One login offered for a form: the values it writes, keyed by field. */
@RequiresApi(Build.VERSION_CODES.O)
internal data class PlannedDataset(val entry: PasswordVaultRepository.EntryView, val login: String, val values: List<Pair<AutofillId, String>>)

/**
 * What a fill response offers: matching logins (newest first, at most [AutofillPlanner.MAX_DATASETS]), "Search Zekey" and
 * "Suggest strong password" ([generator], on a form with a new-password field).
 */
@RequiresApi(Build.VERSION_CODES.O)
internal data class FillPlan(val datasets: List<PlannedDataset>, val search: Boolean, val generator: Boolean = false)

/**
 * Decides what a fill request is offered, without building any framework object, so the rules are tested on the JVM.
 *
 * - A stored password goes only into [AutofillForm.fillPasswordIds] (R2-03); a username-first page gets the username
 *   alone (R2-04).
 * - At most [MAX_DATASETS] logins (R2-09: a response with dozens of datasets can exceed the binder limit and crash).
 * - "Search Zekey" (P1, R2-08) comes last whenever the requester is [RequestOrigin.searchable]: the person can then pick
 *   any login and link it. On a username-only page it is offered only on a manual request ("Autofill" from the field's
 *   menu), so newsletter and checkout e-mail fields do not all show a Zekey suggestion.
 * - "Suggest strong password" (P2, D7) is offered on a form with a field marked as a new password, for a requester that
 *   "Search Zekey" would accept, and only while the vault can store what it generates ([canWrite]); a sign-up page has
 *   nothing to fill otherwise, so the generator may be the only dataset.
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
        canWrite: Boolean = true,
    ): FillPlan? {
        if (!origin.canMatch) return null
        val generator = canWrite && form.canGenerate && origin.searchable(ownPackage)
        if (!form.canFill && !generator) return null
        val usernameOnly = form.isUsernameOnly
        val datasets = if (!form.canFill) emptyList() else entries.asSequence()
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
        val search = form.canFill && origin.searchable(ownPackage) && (!usernameOnly || manual)
        return if (datasets.isEmpty() && !search && !generator) null else FillPlan(datasets, search, generator)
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
    /**
     * Matching datasets plus "Search Zekey" and "Suggest strong password", and the [save] offer (P2), or null when there is
     * nothing to offer (no Zekey suggestion then). With no dataset but a save offer the response carries only the SaveInfo.
     *
     * [inlineRequest] is the keyboard's InlineSuggestionsRequest (API 30+), or null: the datasets [InlineChipRules] allots
     * then also carry an inline chip (ADR 0051), a name and a masked login, never a password.
     */
    @Suppress("DEPRECATION")
    fun fillResponse(
        context: Context,
        form: AutofillForm,
        origin: RequestOrigin,
        entries: List<PasswordVaultRepository.EntryView>,
        requestId: Int,
        manual: Boolean,
        save: SaveOffer? = null,
        canWrite: Boolean = true,
        inlineRequest: Any? = null,
    ): FillResponse? {
        val plan = AutofillPlanner.plan(form, origin, entries, context.packageName, manual, canWrite)
        val builder = FillResponse.Builder()
        if (plan == null) {
            return if (save == null) null else withSave(builder, save).build()
        }
        val requester = RequesterVerifier.label(context, origin)
        val chips = inlineChipsFor(context, inlineRequest)
        val inline = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) chips?.allot(plan.datasets.size, plan.generator, plan.search) else null
        plan.datasets.forEachIndexed { i, d ->
            val title = d.entry.payload.websiteName.ifBlank { requester }
            val subtitle = if (d.login.isBlank()) requester else "${d.login} · $requester"
            val dataset = Dataset.Builder(presentation(context, title, subtitle))
            d.values.forEach { (id, value) -> dataset.setValue(id, AutofillValue.forText(value)) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chips != null && inline != null && i < inline.logins) {
                chips.attach(dataset, chips.login(i, title, LoginMask.mask(d.login)))
            }
            builder.addDataset(dataset.build())
        }
        // Inline: after the logins come the generator, then the pinned search chip.
        val generatorChip = inline?.logins ?: 0
        val searchChip = generatorChip + if (inline?.generator == true) 1 else 0
        if (plan.search) {
            builder.addDataset(
                searchDataset(context, form, requester, requestId) { dataset ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chips != null && inline?.search == true) chips.attach(dataset, chips.search(searchChip))
                },
            )
        }
        if (plan.generator) {
            builder.addDataset(
                AutofillSaving.generatorDataset(context, form, requester, requestId) { dataset ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chips != null && inline?.generator == true) chips.attach(dataset, chips.generator(generatorChip))
                },
            )
        }
        return withSave(builder, save).build()
    }

    private fun withSave(builder: FillResponse.Builder, save: SaveOffer?): FillResponse.Builder {
        if (save != null) builder.setSaveInfo(save.saveInfo).setClientState(save.clientState)
        return builder
    }

    /**
     * "Unlock Zekey"; the framework passes the structure to [AutofillUnlockActivity], which returns the datasets. With the
     * keyboard's [inlineRequest] (API 30+) the chip is also shown in the keyboard, pinned (ADR 0051).
     */
    @Suppress("DEPRECATION")
    fun authentication(
        context: Context,
        form: AutofillForm,
        requestId: Int,
        manual: Boolean,
        save: SaveOffer? = null,
        inlineRequest: Any? = null,
    ): FillResponse {
        val presentation = presentation(
            context, context.getString(R.string.pm_unlock_zekey), context.getString(R.string.pm_autofill_unlock_subtitle),
        )
        val sender = authenticationIntent(context, requestId, manual).intentSender
        val ids = form.fillIds.toTypedArray()
        val builder = FillResponse.Builder()
        val chips = inlineChipsFor(context, inlineRequest)
        val chip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chips != null && chips.max > 0) chips.unlock() else null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chip != null) {
            builder.setAuthentication(ids, sender, presentation, chip)
        } else {
            builder.setAuthentication(ids, sender, presentation)
        }
        // The save offer rides on the locked response too: a login typed while the vault is locked is still saved (P2).
        return withSave(builder, save).build()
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
    private fun searchDataset(
        context: Context,
        form: AutofillForm,
        requester: String,
        requestId: Int,
        decorate: (Dataset.Builder) -> Unit = {},
    ): Dataset {
        val dataset = Dataset.Builder(
            presentation(context, context.getString(R.string.pm_search_zekey), context.getString(R.string.pm_search_subtitle, requester)),
        )
        // No values yet: the picked login is returned by the search activity. The ids say which fields it fills.
        form.fillIds.forEach { dataset.setValue(it, null) }
        dataset.setAuthentication(searchIntent(context, requestId).intentSender)
        decorate(dataset)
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

    internal fun presentation(context: Context, title: String, subtitle: String): RemoteViews =
        RemoteViews(context.packageName, R.layout.autofill_dataset).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
        }
}
