package com.qalsmartkeyboard.app.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository

/**
 * The login fields of one fill request. Each field records the web origin of the document it belongs to (the nearest
 * node with a web domain), so a cross-origin frame inside a page can never borrow the page's domain. When the login
 * fields span more than one origin, [webDomain] is null and no web match is possible.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal class AutofillForm private constructor(
    val packageName: String,
    val usernameIds: List<AutofillId>,
    val passwordIds: List<AutofillId>,
    val webDomain: String?,
    val webScheme: String?,
) {
    companion object {
        fun parse(structure: AssistStructure): AutofillForm {
            val walker = Walker()
            for (i in 0 until structure.windowNodeCount) {
                walker.visit(structure.getWindowNodeAt(i).rootViewNode, null, null)
            }
            val usernames = walker.usernames.ifEmpty { listOfNotNull(walker.candidateBeforePassword) }
            val origins = (walker.origins + usernames.map { it.second }).distinct()
            val origin = origins.singleOrNull()
            return AutofillForm(
                structure.activityComponent.packageName,
                usernames.map { it.first },
                walker.passwords,
                origin?.first,
                origin?.second,
            )
        }
    }

    private class Walker {
        val usernames = mutableListOf<Pair<AutofillId, Pair<String?, String?>>>()
        val passwords = mutableListOf<AutofillId>()
        val origins = mutableListOf<Pair<String?, String?>>()
        var candidateBeforePassword: Pair<AutofillId, Pair<String?, String?>>? = null

        fun visit(node: AssistStructure.ViewNode, parentDomain: String?, parentScheme: String?) {
            val ownDomain = node.webDomain?.takeIf { it.isNotBlank() }
            val domain = ownDomain ?: parentDomain
            val scheme = when {
                ownDomain == null -> parentScheme
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> node.webScheme
                else -> null // the scheme is unknown before API 28, so such a page never counts as https
            }
            val id = node.autofillId
            if (id != null && node.visibility == View.VISIBLE && node.autofillType == View.AUTOFILL_TYPE_TEXT) {
                val attributes = node.htmlInfo?.attributes.orEmpty()
                    .mapNotNull { a -> a.first?.let { k -> k.lowercase() to a.second.orEmpty() } }.toMap()
                val origin = domain to scheme
                when (AutofillFieldClassifier.classify(node.inputType, node.autofillHints?.toList().orEmpty(), attributes)) {
                    AutofillFieldClassifier.Kind.PASSWORD -> { passwords += id; origins += origin }
                    AutofillFieldClassifier.Kind.USERNAME -> { usernames += id to origin; origins += origin }
                    AutofillFieldClassifier.Kind.OTHER ->
                        if (passwords.isEmpty() && AutofillFieldClassifier.isUsernameCandidate(node.inputType)) {
                            candidateBeforePassword = id to origin
                        }
                }
            }
            for (i in 0 until node.childCount) visit(node.getChildAt(i), domain, scheme)
        }
    }
}

/** Builds fill responses for the service and for the unlock activity (which returns them as the auth result). */
@RequiresApi(Build.VERSION_CODES.O)
internal object AutofillResponses {

    fun originOf(context: Context, form: AutofillForm): RequestOrigin =
        RequesterVerifier.originForAutofill(context, form.packageName, form.webDomain, form.webScheme)

    // Dataset/FillResponse builders deprecated in API 33 are the only ones available down to API 26.
    /** Matching datasets, or null when nothing matches (the framework then shows no Zekey suggestion). */
    @Suppress("DEPRECATION")
    fun datasets(context: Context, form: AutofillForm, origin: RequestOrigin, entries: List<PasswordVaultRepository.EntryView>): FillResponse? {
        if (form.passwordIds.isEmpty() || !origin.canMatch) return null
        val matches = entries.filter { origin.matches(it.payload) && it.payload.password.isNotEmpty() }
        if (matches.isEmpty()) return null
        val requester = RequesterVerifier.label(context, origin)
        val builder = FillResponse.Builder()
        for (entry in matches) {
            val p = entry.payload
            val login = p.username.ifBlank { p.email }
            val subtitle = if (login.isBlank()) requester else "$login · $requester"
            val dataset = Dataset.Builder(presentation(context, p.websiteName.ifBlank { requester }, subtitle))
            if (login.isNotBlank()) form.usernameIds.forEach { dataset.setValue(it, AutofillValue.forText(login)) }
            form.passwordIds.forEach { dataset.setValue(it, AutofillValue.forText(p.password)) }
            builder.addDataset(dataset.build())
        }
        return builder.build()
    }

    /** "Unlock Zekey" entry; the framework passes the structure to [AutofillUnlockActivity], which returns the datasets. */
    @Suppress("DEPRECATION")
    fun authentication(context: Context, form: AutofillForm): FillResponse {
        val intent = Intent(context, AutofillUnlockActivity::class.java)
        // Mutable so the framework can add EXTRA_ASSIST_STRUCTURE; the explicit component cannot be replaced.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val sender = PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_CANCEL_CURRENT or mutable).intentSender
        val presentation = presentation(
            context, context.getString(R.string.pm_unlock_zekey), context.getString(R.string.pm_autofill_unlock_subtitle),
        )
        val ids = (form.usernameIds + form.passwordIds).distinct().toTypedArray()
        return FillResponse.Builder().setAuthentication(ids, sender, presentation).build()
    }

    private fun presentation(context: Context, title: String, subtitle: String): RemoteViews =
        RemoteViews(context.packageName, R.layout.autofill_dataset).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
        }
}
