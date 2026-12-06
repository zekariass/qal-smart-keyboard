package com.qalsmartkeyboard.app.autofill

import android.app.Application
import android.text.InputType.TYPE_CLASS_PHONE
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
import android.view.autofill.AutofillId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Reading the values of a save request (P2): only login, sign-up and change-password forms, only the classified fields,
 * the new password rather than the old one, and the username of an earlier screen for username-first logins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SaveCandidateTest {

    private fun aid(n: Int): AutofillId =
        AutofillId::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }.newInstance(n)

    private class Node(
        val id: AutofillId? = null,
        override val inputType: Int = TYPE_CLASS_TEXT,
        override val autofillHints: List<String> = emptyList(),
        override val htmlAttributes: Map<String, String> = emptyMap(),
        override val idEntry: String? = null,
        override val hint: String? = null,
        override val webDomain: String? = null,
        override val webScheme: String? = null,
        override val children: List<FormNode> = emptyList(),
        override val textValue: String? = null,
    ) : FormNode {
        override val autofillId: AutofillId? get() = id
        override val isVisible: Boolean get() = true
        override val isTextField: Boolean get() = id != null
    }

    private fun page(vararg fields: Node) = listOf<FormNode>(Node(webDomain = "accounts.example.com", webScheme = "https", children = fields.toList()))

    private fun user(n: Int, value: String?, hint: String = "username") = Node(aid(n), autofillHints = listOf(hint), textValue = value)

    private fun pw(n: Int, value: String?, autocomplete: String? = null) = Node(aid(n), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_PASSWORD,
        htmlAttributes = mapOf("type" to "password") + (autocomplete?.let { mapOf("autocomplete" to it) } ?: emptyMap()), textValue = value)

    private fun candidate(vararg contexts: List<FormNode>, earlier: AutofillId? = null) =
        SaveCandidates.from("com.android.chrome", contexts.toList(), earlier)

    @Test fun aLoginFormGivesUsernameAndPassword() {
        val c = candidate(page(user(1, "alice@example.com"), pw(2, "hunter2!")))!!
        assertEquals("alice@example.com", c.username)
        assertEquals("hunter2!", c.password)
        assertEquals("accounts.example.com", c.form.webDomain)
    }

    @Test fun aSignUpFormSavesTheNewPasswordTypedTwice() {
        val c = candidate(page(user(1, "bob"), pw(2, "N3w-pass", "new-password"), pw(3, "N3w-pass", "new-password")))!!
        assertEquals("N3w-pass", c.password)
    }

    @Test fun aNewPasswordWithADifferentConfirmationIsNotSaved() {
        assertNull(candidate(page(user(1, "bob"), pw(2, "one", "new-password"), pw(3, "two", "new-password"))))
    }

    @Test fun aChangePasswordFormSavesTheNewPasswordNotTheOldOne() {
        val c = candidate(page(pw(1, "old-pass", "current-password"), pw(2, "N3w-pass", "new-password"), pw(3, "N3w-pass", "new-password")))!!
        assertEquals("N3w-pass", c.password)
        assertEquals("a change-password page has no username", "", c.username)
    }

    @Test fun threeUnmarkedPasswordFieldsSaveTheOneTypedTwice() {
        val c = candidate(page(pw(1, "old-pass"), pw(2, "N3w-pass"), pw(3, "N3w-pass")))!!
        assertEquals("N3w-pass", c.password)
        assertNull("old, new and a wrong confirmation: nothing repeats", candidate(page(pw(1, "a"), pw(2, "b"), pw(3, "c"))))
    }

    @Test fun anEmptyPasswordIsNotSaved() {
        assertNull(candidate(page(user(1, "alice"), pw(2, ""))))
        assertNull(candidate(page(user(1, "alice"), pw(2, null))))
    }

    @Test fun pagesThatAreNoLoginYieldNothing() {
        assertNull("username-first first screen", candidate(page(user(1, "alice@example.com"))))
        assertNull("one-time code after a phone number", candidate(listOf(Node(children = listOf(
            Node(aid(1), TYPE_CLASS_PHONE, textValue = "0911"),
            Node(aid(2), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, idEntry = "sms_code", textValue = "123456"),
        )))))
        assertNull("a lone e-mail box", candidate(page(Node(aid(1), htmlAttributes = mapOf("type" to "email", "autocomplete" to "email"), textValue = "a@b.co"))))
        assertNull(candidate(emptyList()))
    }

    @Test fun twoScreensOfAUsernameFirstLoginFindTheEarlierUsername() {
        val first = page(user(1, "carol@example.com"))
        val second = page(pw(7, "s3cret-pw"))
        assertEquals("carol@example.com", candidate(first, second, earlier = aid(1))!!.username)
        assertEquals("without the id from the client state there is no username", "", candidate(first, second)!!.username)
        assertEquals("a field of the last screen wins", "dave", candidate(first, page(user(5, "dave"), pw(7, "s3cret-pw")), earlier = aid(1))!!.username)
    }

    @Test fun onlyTheClassifiedFieldsAreRead() {
        val c = candidate(page(
            Node(aid(1), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_URI, textValue = "private note"),
            pw(2, "pw-1234"),
        ))!!
        assertEquals("a field the classifier did not pick is not a username", "", c.username)
    }

    @Test fun absurdlyLongValuesAreRefused() {
        assertNull(candidate(page(user(1, "a"), pw(2, "x".repeat(2000)))))
        assertNull(candidate(page(user(1, "a".repeat(400)), pw(2, "pw-1234"))))
    }

    @Test fun theCandidateNeverPrintsItsValues() {
        val c = candidate(page(user(1, "alice"), pw(2, "hunter2!")))!!
        assertNotNull(c)
        assertFalse(c.toString().contains("hunter2"))
        assertFalse(c.toString().contains("alice"))
    }

    @Test fun theUsernameAlreadyTypedBesideAGeneratorRequestIsRead() {
        val roots = page(user(1, " erin "), pw(2, null, "new-password"))
        val form = AutofillForm.parse("com.android.chrome", roots)
        assertEquals("erin", SaveCandidates.usernameIn(form, roots))
        assertEquals("", SaveCandidates.usernameIn(form, page(user(1, null), pw(2, null, "new-password"))))
    }
}
