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
        for (v in listOf(TYPE_TEXT_VARIATION_PASSWORD, TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            assertEquals("variation $v", Kind.PASSWORD, kind(TYPE_CLASS_TEXT or v))
            assertEquals("variation $v + flag", Kind.PASSWORD, kind(TYPE_CLASS_TEXT or v or TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        }
        assertEquals(Kind.PASSWORD, kind(TYPE_CLASS_NUMBER or TYPE_NUMBER_VARIATION_PASSWORD))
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
        assertEquals(Kind.PASSWORD, kind(TYPE_CLASS_TEXT, hints = listOf("newPassword")))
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
