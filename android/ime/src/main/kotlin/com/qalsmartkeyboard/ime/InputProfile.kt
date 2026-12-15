package com.qalsmartkeyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

private val LOGIN_WORDS = listOf("user", "login", "log in", "email", "e-mail", "account", "sign in")

/** Which key arrangement a host field wants (SD 6.2: email, URI and number fields get Latin/direct input). */
enum class FieldKind { TEXT, EMAIL, URI, NUMBER, PHONE, PASSWORD }

/** What the Enter key does in a host field. */
sealed interface EnterAction {
    /** Insert a line break. */
    data object Newline : EnterAction

    /** Send a plain ENTER key press (used when the field declares no IME action). */
    data object EnterKey : EnterAction

    /** Ask the editor to perform an IME action (`EditorInfo.IME_ACTION_*` or a custom action id). */
    data class Editor(val actionId: Int) : EnterAction
}

enum class EnterLabel { RETURN, GO, SEARCH, SEND, NEXT, PREVIOUS, DONE }

/**
 * What the keyboard needs to know about the focused field, derived only from `EditorInfo` flags
 * (never from text content). Pure and JVM-testable: it takes the raw ints.
 */
data class InputProfile(
    val kind: FieldKind,
    val multiline: Boolean,
    /** False in password fields and when the host sets IME_FLAG_NO_PERSONALIZED_LEARNING (SD 6.2). */
    val learningAllowed: Boolean,
    val enterAction: EnterAction,
    /** Auto-capitalisation request bits (`TYPE_TEXT_FLAG_CAP_*`); 0 when not applicable. */
    val capsFlags: Int,
    /** `inputType == TYPE_NULL`: the host has no text model (terminals, custom views). */
    val noTextModel: Boolean = false,
    /** The app set `TYPE_TEXT_FLAG_NO_SUGGESTIONS`: no candidate strip, no autocorrection (ADR 0039). */
    val noSuggestions: Boolean = false,
    /** A person-name, postal-address or filter field: suggestions yes, autocorrection never (ADR 0039). */
    val noAutoCorrect: Boolean = false,
    /**
     * A visible-password or number-password field whose hint or name does not say "password" (V2 M1, the autofill
     * classifier's R2-11 rule). Apps use these input types to turn suggestions off in username, customer-id, promo-code
     * and one-time-code fields, so the vault panel does not put Passwords first there nor fill a password in plain text
     * without another sign. The field still counts as a password field for privacy: no learning, candidates or clipboard.
     */
    val ambiguousPassword: Boolean = false,
    /**
     * A hidden (masked) text password field whose hint, label or name does not ask for another secret: a PIN, a one-time
     * code, a card code, a new or repeated password. The only fields the vault panel may fill without a tap (ADR 0051).
     */
    val takesSavedPassword: Boolean = false,
    /**
     * A field that takes a login name: an e-mail field, a text field whose hint, label or name says user, login, e-mail or
     * account or that is a web page's text box, or a user-id field typed as a visible password ([ambiguousPassword]). The bar offers Passwords there, so
     * one tap on a login fills the username and, in the next field, the password.
     */
    val looksLikeLogin: Boolean = false,
) {
    /**
     * Word suggestions and next-word predictions may be shown (ADR 0039): plain text fields that did not ask for none.
     * Never in password, email, URI, number or phone fields.
     */
    val suggestionsAllowed: Boolean
        get() = kind == FieldKind.TEXT && !noSuggestions && !noTextModel

    /** Autocorrection may apply here (ADR 0039): where suggestions are allowed, except names, addresses and filters. */
    val autoCorrectAllowed: Boolean
        get() = suggestionsAllowed && !noAutoCorrect

    /**
     * The AI toolbar (A2.5) is offered here: plain text fields only, so never password, email, URI,
     * number or phone fields, never where the host asked for no personalised learning (incognito),
     * and never where the editor has no text model to read from or write to.
     */
    val allowsAi: Boolean
        get() = kind == FieldKind.TEXT && learningAllowed && !noTextModel

    /**
     * The emoji key and panel are offered here (ADR 0028): plain text fields only, so never password, email, URI,
     * number or phone fields, and never where the editor has no text model to commit into.
     */
    val allowsEmoji: Boolean
        get() = kind == FieldKind.TEXT && !noTextModel

    /**
     * Words committed here may be learned (SD 7.4): plain text fields that did not ask for no
     * personalised learning (incognito). Password, email, URI, number and phone fields never learn,
     * and neither does a field without a text model (terminals, where password prompts are not flagged).
     */
    val learnsWords: Boolean
        get() = learningAllowed && kind == FieldKind.TEXT && !noTextModel

    /**
     * Phonetic transliteration may be used: plain text fields only. Password, email, URI,
     * number and phone fields stay Latin/direct (SD 6.2, 7: transliteration is never forced).
     */
    val allowsTransliteration: Boolean
        get() = kind == FieldKind.TEXT

    val enterLabel: EnterLabel
        get() = when (val a = enterAction) {
            EnterAction.Newline, EnterAction.EnterKey -> EnterLabel.RETURN
            is EnterAction.Editor -> when (a.actionId) {
                EditorInfo.IME_ACTION_GO -> EnterLabel.GO
                EditorInfo.IME_ACTION_SEARCH -> EnterLabel.SEARCH
                EditorInfo.IME_ACTION_SEND -> EnterLabel.SEND
                EditorInfo.IME_ACTION_NEXT -> EnterLabel.NEXT
                EditorInfo.IME_ACTION_PREVIOUS -> EnterLabel.PREVIOUS
                EditorInfo.IME_ACTION_DONE -> EnterLabel.DONE
                else -> EnterLabel.RETURN
            }
        }

    companion object {
        /** Fallback before any field has been seen. */
        val DEFAULT = from(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_UNSPECIFIED, false, 0)

        /**
         * @param hasCustomAction `EditorInfo.actionLabel != null`; then [customActionId] is honoured.
         * @param fieldHints the field's hint text, label and name as the app describes it (never its content): "pass" or
         *   "pwd" there makes a visible-password or number-password field a real password field ([ambiguousPassword]).
         */
        fun from(
            inputType: Int,
            imeOptions: Int,
            hasCustomAction: Boolean,
            customActionId: Int,
            fieldHints: CharSequence? = null,
        ): InputProfile {
            val cls = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            val flags = inputType and InputType.TYPE_MASK_FLAGS

            val kind = when (cls) {
                InputType.TYPE_CLASS_NUMBER ->
                    if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) FieldKind.PASSWORD else FieldKind.NUMBER
                InputType.TYPE_CLASS_PHONE -> FieldKind.PHONE
                InputType.TYPE_CLASS_DATETIME -> FieldKind.NUMBER
                InputType.TYPE_CLASS_TEXT -> when (variation) {
                    InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                    InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> FieldKind.PASSWORD
                    InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                    InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> FieldKind.EMAIL
                    InputType.TYPE_TEXT_VARIATION_URI -> FieldKind.URI
                    else -> FieldKind.TEXT
                }
                else -> FieldKind.TEXT // TYPE_NULL or unknown: plain typing
            }

            val multiline = cls == InputType.TYPE_CLASS_TEXT &&
                (flags and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0 &&
                kind == FieldKind.TEXT

            val learning = kind != FieldKind.PASSWORD &&
                (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0

            val action = imeOptions and EditorInfo.IME_MASK_ACTION
            val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
            val enter = when {
                hasCustomAction && customActionId != 0 -> EnterAction.Editor(customActionId)
                noEnterAction -> EnterAction.Newline
                action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED ->
                    if (multiline) EnterAction.Newline else EnterAction.EnterKey
                else -> EnterAction.Editor(action)
            }

            val caps = if (cls == InputType.TYPE_CLASS_TEXT && kind == FieldKind.TEXT) {
                flags and (
                    InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                        InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    )
            } else {
                0
            }

            val noSuggestions = cls == InputType.TYPE_CLASS_TEXT && (flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
            val noAutoCorrect = cls == InputType.TYPE_CLASS_TEXT && variation in setOf(
                InputType.TYPE_TEXT_VARIATION_PERSON_NAME,
                InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_FILTER,
            )
            val weakPasswordType = (cls == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ||
                (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
            val ambiguous = weakPasswordType && !saysPassword(fieldHints)
            return InputProfile(
                kind, multiline, learning, enter, caps, noTextModel = inputType == InputType.TYPE_NULL,
                noSuggestions = noSuggestions, noAutoCorrect = noAutoCorrect, ambiguousPassword = ambiguous,
                takesSavedPassword = kind == FieldKind.PASSWORD && !weakPasswordType && !asksForAnotherSecret(fieldHints),
                looksLikeLogin = inputType != InputType.TYPE_NULL && when (kind) {
                    FieldKind.EMAIL -> true
                    // A web page's text box (Chrome, Samsung Internet, Firefox: WEB_EDIT_TEXT) carries no hint at all, and a
                    // site's username box is one of them; a search box (Enter says Search) is not.
                    FieldKind.TEXT -> saysLogin(fieldHints) ||
                        (variation == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT && !multiline && action != EditorInfo.IME_ACTION_SEARCH)
                    FieldKind.PASSWORD -> ambiguous && saysLogin(fieldHints)
                    else -> false
                },
            )
        }

        /** The hint, label or name says this field takes a login name (never reads the field's content). */
        private fun saysLogin(hints: CharSequence?): Boolean {
            val text = hints?.toString()?.lowercase(java.util.Locale.ROOT) ?: return false
            return LOGIN_WORDS.any { text.contains(it) }
        }

        /** The autofill classifier's supporting signal (R2-11): the hint or name says "pass" or "pwd". */
        private fun saysPassword(hints: CharSequence?): Boolean {
            val text = hints?.toString()?.lowercase(java.util.Locale.ROOT) ?: return false
            return text.contains("pass") || text.contains("pwd")
        }

        /** "PIN", "otp_code", "newPassword", "Confirm password": a masked field, but not for the saved password. */
        private fun asksForAnotherSecret(hints: CharSequence?): Boolean {
            val text = hints?.toString() ?: return false
            return text.replace(CAMEL_HUMP, " ").lowercase(java.util.Locale.ROOT).split(NOT_A_LETTER).any { it in OTHER_SECRET_WORDS }
        }

        private val CAMEL_HUMP = Regex("(?<=[a-z0-9])(?=[A-Z])")
        private val NOT_A_LETTER = Regex("[^\\p{L}]+")
        private val OTHER_SECRET_WORDS = setOf(
            "pin", "mpin", "passcode", "otp", "code", "token", "cvv", "cvc", "new", "confirm", "confirmation", "repeat", "retype", "again",
        )
    }
}
