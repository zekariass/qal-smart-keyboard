package com.qalsmartkeyboard.app.autofill

import android.app.assist.AssistStructure
import android.os.Build
import android.view.View
import android.view.autofill.AutofillId
import androidx.annotation.RequiresApi
import com.qalsmartkeyboard.app.autofill.AutofillFieldClassifier.Kind

/**
 * The parts of a view node the form walker reads. [AssistStructure.ViewNode] cannot be built in a JVM test, so the walker
 * reads this interface; [ViewNodeAdapter] maps a real node and tests use small fakes.
 */
internal interface FormNode {
    val autofillId: AutofillId?
    val webDomain: String?

    /** The scheme of this node's own document; only read when [webDomain] is set, null before API 28. */
    val webScheme: String?
    val isVisible: Boolean

    /** A text field that takes a text autofill value. */
    val isTextField: Boolean
    val inputType: Int
    val autofillHints: List<String>

    /** HTML attributes with lower-case names. */
    val htmlAttributes: Map<String, String>
    val idEntry: String?
    val hint: String?
    val children: List<FormNode>

    /**
     * The text the field holds, read only when a save request is parsed (the values the person typed). Null for an empty
     * or non-text field and wherever no value was captured; never read while building a fill response.
     */
    val textValue: String? get() = null
}

@RequiresApi(Build.VERSION_CODES.O)
internal class ViewNodeAdapter(private val node: AssistStructure.ViewNode) : FormNode {
    override val autofillId: AutofillId? get() = node.autofillId
    override val webDomain: String? get() = node.webDomain
    override val webScheme: String?
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.webScheme else null
    override val isVisible: Boolean get() = node.visibility == View.VISIBLE
    override val isTextField: Boolean get() = node.autofillType == View.AUTOFILL_TYPE_TEXT
    override val inputType: Int get() = node.inputType
    override val autofillHints: List<String> get() = node.autofillHints?.toList().orEmpty()
    override val htmlAttributes: Map<String, String>
        get() = node.htmlInfo?.attributes.orEmpty()
            .mapNotNull { a -> a.first?.let { k -> k.lowercase() to a.second.orEmpty() } }.toMap()
    override val idEntry: String? get() = node.idEntry
    override val hint: String? get() = node.hint
    override val children: List<FormNode> get() = (0 until node.childCount).map { ViewNodeAdapter(node.getChildAt(it)) }
    override val textValue: String?
        get() = node.autofillValue?.takeIf { it.isText }?.textValue?.toString()
}

/**
 * The login fields of one fill request. Each field records the web origin of the document it belongs to (the nearest
 * node with a web domain), so a cross-origin frame inside a page can never borrow the page's domain. When the login
 * fields span more than one origin, [webDomain] is null and no web match is possible.
 *
 * Password fields come in three groups (R2-03): fields marked as the current password, unmarked password fields and
 * fields marked as a new password. A stored password goes only into the current-password fields, or, when none is
 * marked, into the first unmarked one, never into a new-password field: a change-password form gets the old password
 * once, not in "new" and "confirm" too.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal class AutofillForm(
    val packageName: String,
    val usernameIds: List<AutofillId>,
    /** At least one username field is marked by an autofill hint or `autocomplete=username`. */
    val explicitUsername: Boolean,
    /** Every current or unmarked password field. */
    val passwordIds: List<AutofillId>,
    /** The fields explicitly marked as the current password. */
    val currentPasswordIds: List<AutofillId>,
    val newPasswordIds: List<AutofillId>,
    val webDomain: String?,
    val webScheme: String?,
) {
    /** The fields a stored password is written into. */
    val fillPasswordIds: List<AutofillId> = currentPasswordIds.ifEmpty { passwordIds.take(1) }

    /** The first page of a username-first login (Google, Microsoft, banks): a marked username field and no password (R2-04). */
    val isUsernameOnly: Boolean = passwordIds.isEmpty() && newPasswordIds.isEmpty() && explicitUsername && usernameIds.isNotEmpty()

    /** A password or new-password field is present: the form is a login, sign-up or change-password form (P2 save). */
    val hasPasswordField: Boolean get() = passwordIds.isNotEmpty() || newPasswordIds.isNotEmpty()

    /** The form has a field marked as a new password, where a generated password can be offered (P2). */
    val canGenerate: Boolean get() = newPasswordIds.isNotEmpty()

    /** Whether a stored login can be filled into this form at all. */
    val canFill: Boolean get() = fillPasswordIds.isNotEmpty() || isUsernameOnly

    /** The fields that show Zekey's suggestions and take a picked login. */
    val fillIds: List<AutofillId> get() = (usernameIds + fillPasswordIds).distinct()

    companion object {
        fun parse(structure: AssistStructure): AutofillForm =
            parse(structure.activityComponent.packageName,
                (0 until structure.windowNodeCount).map { ViewNodeAdapter(structure.getWindowNodeAt(it).rootViewNode) })

        fun parse(packageName: String, roots: List<FormNode>): AutofillForm {
            val walker = Walker()
            for (root in roots) walker.visit(root, null, null)
            val usernames = walker.usernames.ifEmpty { listOfNotNull(walker.candidateBeforePassword) }
            val origins = (walker.origins + usernames.map { it.second }).distinct()
            val origin = origins.singleOrNull()
            return AutofillForm(
                packageName,
                usernames.map { it.first },
                walker.explicitUsername,
                walker.passwords,
                walker.currentPasswords,
                walker.newPasswords,
                origin?.first,
                origin?.second,
            )
        }
    }

    private class Walker {
        val usernames = mutableListOf<Pair<AutofillId, Pair<String?, String?>>>()
        var explicitUsername = false
        val passwords = mutableListOf<AutofillId>()
        val currentPasswords = mutableListOf<AutofillId>()
        val newPasswords = mutableListOf<AutofillId>()
        val origins = mutableListOf<Pair<String?, String?>>()
        var candidateBeforePassword: Pair<AutofillId, Pair<String?, String?>>? = null
        private var lastWasUsername = false

        fun visit(node: FormNode, parentDomain: String?, parentScheme: String?) {
            val ownDomain = node.webDomain?.takeIf { it.isNotBlank() }
            val domain = ownDomain ?: parentDomain
            // Before API 28 the scheme is unknown (null), so such a page never counts as https.
            val scheme = if (ownDomain == null) parentScheme else node.webScheme
            val id = node.autofillId
            if (id != null && node.isVisible && node.isTextField) {
                val origin = domain to scheme
                val c = AutofillFieldClassifier.classifyField(
                    node.inputType, node.autofillHints, node.htmlAttributes, node.idEntry, node.hint, lastWasUsername,
                )
                when (c.kind) {
                    Kind.PASSWORD -> {
                        passwords += id
                        if (c.explicit) currentPasswords += id
                        origins += origin
                    }
                    Kind.NEW_PASSWORD -> {
                        newPasswords += id
                        origins += origin
                    }
                    Kind.USERNAME -> {
                        usernames += id to origin
                        if (c.explicit) explicitUsername = true
                        origins += origin
                    }
                    Kind.OTHER ->
                        if (passwords.isEmpty() && newPasswords.isEmpty() && AutofillFieldClassifier.isUsernameCandidate(node.inputType)) {
                            candidateBeforePassword = id to origin
                        }
                }
                lastWasUsername = c.kind == Kind.USERNAME
            }
            for (child in node.children) visit(child, domain, scheme)
        }
    }
}
