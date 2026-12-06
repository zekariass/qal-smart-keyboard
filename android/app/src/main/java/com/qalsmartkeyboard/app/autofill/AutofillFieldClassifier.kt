package com.qalsmartkeyboard.app.autofill

import android.text.InputType
import java.util.Locale

/**
 * Decides what an autofillable text field is for. Explicit signals win: Android autofill hints, then the HTML
 * `autocomplete` and `type` attributes a browser or WebView reports, then the input type.
 *
 * The input-type variation is an enumerated 4-bit field selected with [InputType.TYPE_MASK_VARIATION], not a set of
 * flags, and it only has a meaning together with its class ([InputType.TYPE_MASK_CLASS]). Testing single bits (0x80,
 * 0x10) mistakes URL, web e-mail, filter, phonetic and similar fields for password fields.
 *
 * A new password (sign-up, change password) is its own kind, so a stored password is never written into it (R2-03).
 * Visible-password and number-password inputs are often used only to turn suggestions off (one-time codes, promo codes,
 * PINs); they count as a password only with a supporting signal (R2-11). One-time-code fields never do.
 */
internal object AutofillFieldClassifier {

    enum class Kind { PASSWORD, NEW_PASSWORD, USERNAME, OTHER }

    /**
     * [kind] plus whether a hint or HTML attribute said so explicitly. An explicit PASSWORD is a current password
     * (`autocomplete=current-password`); an explicit USERNAME is an autofill username or e-mail hint, or
     * `autocomplete=username`.
     */
    data class Classification(val kind: Kind, val explicit: Boolean)

    fun classify(inputType: Int, autofillHints: Collection<String>, htmlAttributes: Map<String, String> = emptyMap()): Kind =
        classifyField(inputType, autofillHints, htmlAttributes).kind

    /**
     * [idEntry] is the view's resource entry name and [hint] its hint text: "pass" in either supports a visible-password
     * or number-password input being a password, a code word ("otp", "pin", "code") speaks against it.
     * [followsUsername]: the previous text field was a username field, another supporting signal.
     */
    fun classifyField(
        inputType: Int,
        autofillHints: Collection<String>,
        htmlAttributes: Map<String, String> = emptyMap(),
        idEntry: String? = null,
        hint: String? = null,
        followsUsername: Boolean = false,
    ): Classification {
        val hints = autofillHints.map { it.lowercase(Locale.ROOT) }
        val autocomplete = htmlAttributes["autocomplete"]?.lowercase(Locale.ROOT)?.split(' ').orEmpty()
        val names = listOfNotNull(idEntry, hint).map { it.lowercase(Locale.ROOT) }

        // A one-time code is never a password or username, whatever else the field says.
        if (hints.any { it.contains("otp") || it == "one-time-code" } || "one-time-code" in autocomplete) {
            return Classification(Kind.OTHER, explicit = true)
        }
        if (hints.any { it == "newpassword" || it == "new-password" }) return Classification(Kind.NEW_PASSWORD, true)
        if (hints.any { it == "currentpassword" || it == "current-password" }) return Classification(Kind.PASSWORD, true)
        if (hints.any { it.contains("password") }) return Classification(Kind.PASSWORD, false)
        if (hints.any { it in USERNAME_HINTS }) return Classification(Kind.USERNAME, true)

        if ("new-password" in autocomplete) return Classification(Kind.NEW_PASSWORD, true)
        if ("current-password" in autocomplete) return Classification(Kind.PASSWORD, true)
        if ("username" in autocomplete) return Classification(Kind.USERNAME, true)
        // autocomplete=email also marks newsletter, contact and checkout fields: a username, but not a login on its own.
        if ("email" in autocomplete) return Classification(Kind.USERNAME, false)
        when (htmlAttributes["type"]?.lowercase(Locale.ROOT)) {
            "password" -> return Classification(Kind.PASSWORD, false)
            "email" -> return Classification(Kind.USERNAME, false)
        }

        val saysPassword = names.any { it.contains("pass") || it.contains("pwd") }
        val codeLike = !saysPassword && names.any { n -> CODE_WORDS.any { n.contains(it) } }
        val supported = saysPassword || (followsUsername && !codeLike)
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val kind = when (cls) {
            InputType.TYPE_CLASS_TEXT -> when (variation) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> if (codeLike) Kind.OTHER else Kind.PASSWORD
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD -> if (supported) Kind.PASSWORD else Kind.OTHER
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> Kind.USERNAME
                else -> Kind.OTHER
            }
            InputType.TYPE_CLASS_NUMBER ->
                if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD && supported) Kind.PASSWORD else Kind.OTHER
            else -> Kind.OTHER
        }
        return Classification(kind, explicit = false)
    }

    /**
     * A field without explicit signals that may hold a username when it directly precedes the password field: plain
     * text, web text, e-mail or phone number. Never URL, search/filter, multi-line or other free text.
     */
    fun isUsernameCandidate(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val multiLine = inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> !multiLine && variation in setOf(
                InputType.TYPE_TEXT_VARIATION_NORMAL,
                InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT,
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            )
            InputType.TYPE_CLASS_PHONE -> true
            else -> false
        }
    }

    private val USERNAME_HINTS = setOf("username", "newusername", "emailaddress", "email")

    /** Words in an id or hint that mark a code field (one-time code, PIN, card code), never a password. */
    private val CODE_WORDS = listOf("otp", "code", "token", "pin", "cvv", "cvc", "promo", "coupon", "voucher")
}
