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
 */
internal object AutofillFieldClassifier {

    enum class Kind { PASSWORD, USERNAME, OTHER }

    fun classify(inputType: Int, autofillHints: Collection<String>, htmlAttributes: Map<String, String> = emptyMap()): Kind {
        val hints = autofillHints.map { it.lowercase(Locale.ROOT) }
        if (hints.any { it.contains("password") }) return Kind.PASSWORD
        if (hints.any { it in USERNAME_HINTS }) return Kind.USERNAME

        val autocomplete = htmlAttributes["autocomplete"]?.lowercase(Locale.ROOT)?.split(' ').orEmpty()
        if (autocomplete.any { it == "current-password" || it == "new-password" }) return Kind.PASSWORD
        if (autocomplete.any { it == "username" || it == "email" }) return Kind.USERNAME
        when (htmlAttributes["type"]?.lowercase(Locale.ROOT)) {
            "password" -> return Kind.PASSWORD
            "email" -> return Kind.USERNAME
        }

        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> when (variation) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> Kind.PASSWORD
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> Kind.USERNAME
                else -> Kind.OTHER
            }
            InputType.TYPE_CLASS_NUMBER ->
                if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) Kind.PASSWORD else Kind.OTHER
            else -> Kind.OTHER
        }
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
}
