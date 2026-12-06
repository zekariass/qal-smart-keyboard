package com.qalsmartkeyboard.app.autofill

import android.text.InputType.TYPE_CLASS_NUMBER
import android.text.InputType.TYPE_CLASS_PHONE
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
import android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
import android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
import android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT
import android.text.InputType.TYPE_TEXT_VARIATION_FILTER
import android.text.InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE
import android.text.InputType.TYPE_TEXT_VARIATION_NORMAL
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME
import android.text.InputType.TYPE_TEXT_VARIATION_PHONETIC
import android.text.InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
import android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
import android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
import com.qalsmartkeyboard.app.autofill.AutofillFieldClassifier.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A1-05: the input-type variation is an enumerated field, not flags. */
class AutofillFieldClassifierTest {

    private fun kind(type: Int, hints: List<String> = emptyList(), html: Map<String, String> = emptyMap()) =
        AutofillFieldClassifier.classify(type, hints, html)

    @Test fun passwordVariationsArePasswords() {
        for (v in listOf(TYPE_TEXT_VARIATION_PASSWORD, TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            assertEquals("variation $v", Kind.PASSWORD, kind(TYPE_CLASS_TEXT or v))
            assertEquals("variation $v + flag", Kind.PASSWORD, kind(TYPE_CLASS_TEXT or v or TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        }
    }

    private fun field(type: Int, hints: List<String> = emptyList(), html: Map<String, String> = emptyMap(),
                      id: String? = null, hint: String? = null, afterUsername: Boolean = false) =
        AutofillFieldClassifier.classifyField(type, hints, html, id, hint, afterUsername)

    /** R2-11: visible-password and number-password inputs are passwords only with a supporting signal. */
    @Test fun visibleAndNumberPasswordsNeedASupportingSignal() {
        val visible = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        val number = TYPE_CLASS_NUMBER or TYPE_NUMBER_VARIATION_PASSWORD
        for (type in listOf(visible, number)) {
            assertEquals("no signal: $type", Kind.OTHER, field(type).kind)
            assertEquals("id: $type", Kind.PASSWORD, field(type, id = "login_password").kind)
            assertEquals("hint text: $type", Kind.PASSWORD, field(type, hint = "Password").kind)
            assertEquals("after username: $type", Kind.PASSWORD, field(type, afterUsername = true).kind)
            assertEquals("autofill hint: $type", Kind.PASSWORD, field(type, hints = listOf("password")).kind)
            assertEquals("html type: $type", Kind.PASSWORD, field(type, html = mapOf("type" to "password")).kind)
            // A code field is never a password, not even right after a username field.
            assertEquals("otp id: $type", Kind.OTHER, field(type, id = "otp_input", afterUsername = true).kind)
            assertEquals("pin hint: $type", Kind.OTHER, field(type, hint = "Card PIN", afterUsername = true).kind)
        }
    }

    @Test fun oneTimeCodeFieldsAreNeverPasswords() {
        assertEquals(Kind.OTHER, kind(TYPE_CLASS_NUMBER or TYPE_NUMBER_VARIATION_PASSWORD, hints = listOf("smsOTPCode")))
        assertEquals(Kind.OTHER, kind(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD, hints = listOf("2faAppOTPCode")))
        assertEquals(Kind.OTHER, kind(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD, html = mapOf("autocomplete" to "one-time-code")))
        assertEquals(Kind.OTHER, field(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD, id = "verification_code").kind)
    }

    /** R2-03: a new password is its own kind; a marked current password is explicit, an unmarked one is not. */
    @Test fun newAndCurrentPasswordsAreTold() {
        assertEquals(Kind.NEW_PASSWORD, kind(TYPE_CLASS_TEXT, hints = listOf("newPassword")))
        assertEquals(Kind.NEW_PASSWORD, kind(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD, html = mapOf("autocomplete" to "new-password")))
        assertEquals(AutofillFieldClassifier.Classification(Kind.PASSWORD, true),
            field(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_PASSWORD, html = mapOf("type" to "password", "autocomplete" to "current-password")))
        assertEquals(AutofillFieldClassifier.Classification(Kind.PASSWORD, false),
            field(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_PASSWORD, html = mapOf("type" to "password")))
        assertEquals(AutofillFieldClassifier.Classification(Kind.PASSWORD, false), field(TYPE_CLASS_TEXT, hints = listOf("password")))
    }

    /** R2-04: only a hint or autocomplete=username marks a username-first page; autocomplete=email is any e-mail box. */
    @Test fun explicitUsernamesAreTold() {
        assertTrue(field(TYPE_CLASS_TEXT, html = mapOf("autocomplete" to "username")).explicit)
        assertTrue(field(TYPE_CLASS_TEXT, hints = listOf("emailAddress")).explicit)
        assertEquals(AutofillFieldClassifier.Classification(Kind.USERNAME, false), field(TYPE_CLASS_TEXT, html = mapOf("autocomplete" to "email")))
        assertEquals(AutofillFieldClassifier.Classification(Kind.USERNAME, false), field(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
    }

    @Test fun emailVariationsAreUsernames() {
        assertEquals(Kind.USERNAME, kind(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        // 0xd0 shares bit 0x80 with PASSWORD: the old bit test wrote the password into this field.
        assertEquals(Kind.USERNAME, kind(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS))
    }

    @Test fun otherTextVariationsAreNeitherPasswordNorUsername() {
        for (v in listOf(
            TYPE_TEXT_VARIATION_NORMAL, TYPE_TEXT_VARIATION_URI, TYPE_TEXT_VARIATION_EMAIL_SUBJECT,
            TYPE_TEXT_VARIATION_SHORT_MESSAGE, TYPE_TEXT_VARIATION_LONG_MESSAGE, TYPE_TEXT_VARIATION_PERSON_NAME,
            TYPE_TEXT_VARIATION_POSTAL_ADDRESS, TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, TYPE_TEXT_VARIATION_FILTER,
            TYPE_TEXT_VARIATION_PHONETIC,
        )) {
            assertEquals("variation $v", Kind.OTHER, kind(TYPE_CLASS_TEXT or v))
        }
        // The number class's 0x10 is only a password together with TYPE_CLASS_NUMBER.
        assertEquals(Kind.OTHER, kind(TYPE_CLASS_NUMBER))
        assertEquals(Kind.OTHER, kind(TYPE_CLASS_PHONE))
        assertEquals(Kind.OTHER, kind(0))
    }

    @Test fun explicitHintsAndHtmlAttributesWin() {
        assertEquals(Kind.PASSWORD, kind(TYPE_CLASS_TEXT, hints = listOf("password")))
        assertEquals(Kind.NEW_PASSWORD, kind(TYPE_CLASS_TEXT, hints = listOf("newPassword")))
        assertEquals(Kind.USERNAME, kind(TYPE_CLASS_TEXT, hints = listOf("emailAddress")))
        assertEquals(Kind.USERNAME, kind(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_URI, hints = listOf("username")))
        assertEquals(Kind.OTHER, kind(TYPE_CLASS_NUMBER, hints = listOf("smsOTPCode")))
        assertEquals(Kind.PASSWORD, kind(TYPE_CLASS_TEXT, html = mapOf("type" to "password")))
        assertEquals(Kind.USERNAME, kind(TYPE_CLASS_TEXT, html = mapOf("type" to "email")))
        assertEquals(Kind.PASSWORD, kind(TYPE_CLASS_TEXT, html = mapOf("autocomplete" to "section-login current-password")))
        assertEquals(Kind.USERNAME, kind(TYPE_CLASS_TEXT, html = mapOf("autocomplete" to "username")))
        assertEquals(Kind.OTHER, kind(TYPE_CLASS_TEXT, html = mapOf("type" to "search")))
    }

    @Test fun usernameCandidatesExcludeUrlSearchAndMultiLineFields() {
        assertTrue(AutofillFieldClassifier.isUsernameCandidate(TYPE_CLASS_TEXT))
        assertTrue(AutofillFieldClassifier.isUsernameCandidate(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_EDIT_TEXT))
        assertTrue(AutofillFieldClassifier.isUsernameCandidate(TYPE_CLASS_PHONE))
        assertFalse(AutofillFieldClassifier.isUsernameCandidate(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_URI))
        assertFalse(AutofillFieldClassifier.isUsernameCandidate(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_FILTER))
        assertFalse(AutofillFieldClassifier.isUsernameCandidate(TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_MULTI_LINE))
        assertFalse(AutofillFieldClassifier.isUsernameCandidate(TYPE_CLASS_NUMBER))
    }
}
