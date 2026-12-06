package com.qalsmartkeyboard.app.autofill

import android.os.Build
import android.view.autofill.AutofillId
import androidx.annotation.RequiresApi

/**
 * What the person typed on a form, as read from a save request (P2). [form] is the classified last screen; [username]
 * may be empty (a change-password page has none). The values live only in memory, in this object and then in
 * [PendingSecretHandoff]; [toString] never shows them.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal class SaveCandidate(val form: AutofillForm, val username: String, val password: String) {
    override fun toString() = "SaveCandidate(redacted)"
}

/**
 * Reads the values of a save request, without a framework object, so the rules are tested on the JVM.
 *
 * - Only a form the classifier calls a login, sign-up or change-password form can be saved ([AutofillForm.hasPasswordField]);
 *   a username-only page, an OTP page or a lone e-mail box yields nothing.
 * - Values are read only from the fields the classifier marked for this form (the same ids the SaveInfo listed). A
 *   field's value is never read unless it is one of those.
 * - A new password wins over a current one (a change-password form saves the new one). When the new password and its
 *   confirmation differ the form was not accepted, and nothing is saved.
 * - The username is the last screen's own username field; on a username-first login (two screens) it is the earlier
 *   screen's field named by [earlierUsernameId] from the response's client state (an id, never a value).
 */
@RequiresApi(Build.VERSION_CODES.O)
internal object SaveCandidates {
    private const val MAX_USERNAME = 320
    private const val MAX_PASSWORD = 1024

    /** [contexts] holds the root nodes of each fill context of the request, oldest first. */
    fun from(packageName: String, contexts: List<List<FormNode>>, earlierUsernameId: AutofillId?): SaveCandidate? {
        val last = contexts.lastOrNull() ?: return null
        val form = AutofillForm.parse(packageName, last)
        if (!form.hasPasswordField) return null
        val values = valuesOf(last)
        val newPassword = confirmed(form.newPasswordIds, values)
        // A new password typed twice differently was not accepted by the page: nothing to save.
        if (newPassword == null && form.newPasswordIds.any { !values[it].isNullOrEmpty() }) return null
        val password = newPassword ?: confirmed(form.passwordIds, values) ?: return null
        if (password.length > MAX_PASSWORD) return null
        val username = form.usernameIds.firstNotNullOfOrNull { values[it]?.trim()?.takeIf(String::isNotEmpty) }
            ?: earlierUsernameId?.let { id -> contexts.dropLast(1).asReversed().firstNotNullOfOrNull { valuesOf(it)[id]?.trim()?.takeIf(String::isNotEmpty) } }
            ?: ""
        if (username.length > MAX_USERNAME) return null
        return SaveCandidate(form, username, password)
    }

    /**
     * The one password the [ids] hold: the single non-empty value; when there are several and they differ, the value that
     * appears more than once (new + confirm beside an old password); null when empty or when no value repeats.
     */
    private fun confirmed(ids: List<AutofillId>, values: Map<AutofillId, String>): String? {
        val typed = ids.mapNotNull { values[it]?.takeIf(String::isNotEmpty) }
        val distinct = typed.distinct()
        return when {
            distinct.isEmpty() -> null
            distinct.size == 1 -> distinct.single()
            else -> distinct.filter { v -> typed.count { it == v } > 1 }.singleOrNull()
        }
    }

    /** The username already typed on a screen (a generated password is saved with it), or empty. */
    fun usernameIn(form: AutofillForm, roots: List<FormNode>): String {
        val values = valuesOf(roots)
        return form.usernameIds.firstNotNullOfOrNull { values[it]?.trim()?.takeIf(String::isNotEmpty) }?.takeIf { it.length <= MAX_USERNAME } ?: ""
    }

    private fun valuesOf(roots: List<FormNode>): Map<AutofillId, String> {
        val out = HashMap<AutofillId, String>()
        fun walk(node: FormNode) {
            val id = node.autofillId
            if (id != null && node.isTextField) node.textValue?.let { out[id] = it }
            node.children.forEach(::walk)
        }
        roots.forEach(::walk)
        return out
    }
}
