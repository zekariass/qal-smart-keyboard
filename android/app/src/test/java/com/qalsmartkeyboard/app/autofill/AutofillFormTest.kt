package com.qalsmartkeyboard.app.autofill

import android.app.Application
import android.text.InputType.TYPE_CLASS_PHONE
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
import android.view.autofill.AutofillId
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Fill planning on fake view trees (R2-03, R2-04, R2-08, R2-09, R2-11 and P1's "Search Zekey"): which fields a stored
 * login goes into, and what a request is offered.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutofillFormTest {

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
    ) : FormNode {
        override val autofillId: AutofillId? get() = id
        override val isVisible: Boolean get() = true
        override val isTextField: Boolean get() = id != null
    }

    private fun page(vararg fields: Node, domain: String? = "accounts.example.com") =
        AutofillForm.parse("com.android.chrome", listOf(Node(webDomain = domain, webScheme = "https", children = fields.toList())))

    private fun app(vararg fields: Node) = AutofillForm.parse("com.example.bank", listOf(Node(children = fields.toList())))

    private fun pw(n: Int, autocomplete: String? = null) = Node(aid(n), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_PASSWORD,
        htmlAttributes = mapOf("type" to "password") + (autocomplete?.let { mapOf("autocomplete" to it) } ?: emptyMap()))

    // ------------------------------------------------------------------ R2-03 change-password and sign-up forms

    @Test fun aChangePasswordFormGetsTheStoredPasswordOnlyInTheCurrentField() {
        val form = page(pw(1, "current-password"), pw(2, "new-password"), pw(3, "new-password"))
        assertEquals(listOf(aid(1)), form.fillPasswordIds)
        assertEquals(listOf(aid(2), aid(3)), form.newPasswordIds)
        assertTrue(form.canFill)
    }

    @Test fun withNothingMarkedOnlyTheFirstPasswordFieldIsFilled() {
        val form = page(Node(aid(9), htmlAttributes = mapOf("autocomplete" to "username")), pw(1), pw(2), pw(3))
        assertEquals(listOf(aid(1)), form.fillPasswordIds)
        assertEquals(listOf(aid(9), aid(1)), form.fillIds)
    }

    @Test fun anUnmarkedFieldBesideMarkedNewOnesIsTheCurrentPassword() {
        val form = page(pw(1), pw(2, "new-password"), pw(3, "new-password"))
        assertEquals(listOf(aid(1)), form.fillPasswordIds)
    }

    @Test fun aSignUpFormWithOnlyNewPasswordsGetsNoStoredPassword() {
        val form = page(Node(aid(9), htmlAttributes = mapOf("autocomplete" to "email")), pw(1, "new-password"), pw(2, "new-password"))
        assertEquals(emptyList<AutofillId>(), form.fillPasswordIds)
        assertFalse(form.canFill)
    }

    // ------------------------------------------------------------------ R2-04 username-first logins

    @Test fun aUsernameFirstPageIsFillable() {
        val form = page(Node(aid(1), htmlAttributes = mapOf("type" to "email", "autocomplete" to "username")))
        assertTrue(form.isUsernameOnly)
        assertTrue(form.canFill)
        assertEquals(listOf(aid(1)), form.fillIds)
        assertEquals("accounts.example.com", form.webDomain)
    }

    @Test fun aLoneEmailBoxIsNotALogin() {
        assertFalse(page(Node(aid(1), htmlAttributes = mapOf("type" to "email", "autocomplete" to "email"))).canFill)
        assertFalse(page(Node(aid(1), htmlAttributes = mapOf("type" to "email"))).canFill)
    }

    @Test fun anAppUsernameHintMakesAUsernameFirstPage() {
        assertTrue(app(Node(aid(1), autofillHints = listOf("username"))).isUsernameOnly)
    }

    // ------------------------------------------------------------------ R2-11 OTP screens

    @Test fun anOtpFieldAfterAPhoneNumberIsNoLogin() {
        val form = app(Node(aid(1), TYPE_CLASS_PHONE), Node(aid(2), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, idEntry = "sms_code"))
        assertFalse(form.canFill)
    }

    @Test fun aVisiblePasswordAfterAUsernameIsAPassword() {
        val form = app(Node(aid(1), autofillHints = listOf("username")), Node(aid(2), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertEquals(listOf(aid(2)), form.fillPasswordIds)
    }

    @Test fun aPlainFieldBeforeThePasswordIsTheUsername() {
        val form = app(Node(aid(1), TYPE_CLASS_TEXT), Node(aid(2), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD))
        assertEquals(listOf(aid(1)), form.usernameIds)
        assertEquals(listOf(aid(1), aid(2)), form.fillIds)
    }

    @Test fun loginFieldsFromTwoOriginsHaveNoWebDomain() {
        val form = AutofillForm.parse("com.android.chrome", listOf(Node(webDomain = "example.com", webScheme = "https", children = listOf(
            Node(aid(1), htmlAttributes = mapOf("autocomplete" to "username")),
            Node(webDomain = "evil.test", webScheme = "https", children = listOf(pw(2))),
        ))))
        assertNull(form.webDomain)
    }

    // ------------------------------------------------------------------ planning: datasets and "Search Zekey"

    private val own = "com.zekeysmartkeyboard.app"
    private val cert = "AB".repeat(32)
    private val bankApp = RequestOrigin("com.example.bank", cert, isBrowser = false, verifiedWebHost = null)

    private fun entry(name: String, user: String = "alice", pw: String = "s3cret", packages: List<String> = listOf("com.example.bank"),
                      certs: List<String> = listOf(cert), updatedAt: Long = 1) =
        PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteName = name, username = user, password = pw,
            androidPackageNames = packages, signingCertificates = certs, createdAt = 1, updatedAt = updatedAt,
        ), 1)

    private val loginForm get() = app(Node(aid(1), autofillHints = listOf("username")), Node(aid(2), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD),
        Node(aid(3), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD))

    @Test fun aLinkedLoginFillsTheUsernameAndOnePasswordFieldAndSearchComesLast() {
        val plan = AutofillPlanner.plan(loginForm, bankApp, listOf(entry("Bank")), own, manual = false)!!
        assertEquals(1, plan.datasets.size)
        assertEquals(listOf(aid(1) to "alice", aid(2) to "s3cret"), plan.datasets.single().values)
        assertTrue(plan.search)
    }

    @Test fun aLoginForAnotherCertificateIsNotOfferedButSearchIs() {
        val plan = AutofillPlanner.plan(loginForm, bankApp, listOf(entry("Bank", certs = listOf("CD".repeat(32)))), own, manual = false)!!
        assertEquals(emptyList<PlannedDataset>(), plan.datasets)
        assertTrue("R2-08: unlocked with no match still offers a way in", plan.search)
    }

    @Test fun atMostTwentyLoginsAreOffered() {
        val plan = AutofillPlanner.plan(loginForm, bankApp, (1..25).map { entry("Bank $it") }, own, manual = false)!!
        assertEquals(AutofillPlanner.MAX_DATASETS, plan.datasets.size)
    }

    @Test fun aUsernamePageGetsTheUsernameOnlyAndSearchOnlyWhenAskedFor() {
        val form = app(Node(aid(1), autofillHints = listOf("username")))
        val plan = AutofillPlanner.plan(form, bankApp, listOf(entry("Bank"), entry("No login", user = "")), own, manual = false)!!
        assertEquals(listOf(listOf(aid(1) to "alice")), plan.datasets.map { it.values })
        assertFalse(plan.search)
        assertTrue(AutofillPlanner.plan(form, bankApp, emptyList(), own, manual = true)!!.search)
        assertNull(AutofillPlanner.plan(form, bankApp, emptyList(), own, manual = false))
    }

    @Test fun unverifiedBrowsersZekeyItselfAndUncheckableAppsGetNoSearch() {
        val unverified = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = null)
        assertNull(AutofillPlanner.plan(loginForm, unverified, listOf(entry("Bank")), own, manual = true))
        assertFalse(AutofillPlanner.offersUnlock(loginForm, unverified))

        val self = RequestOrigin(own, cert, isBrowser = false, verifiedWebHost = null)
        assertNull(AutofillPlanner.plan(loginForm, self, emptyList(), own, manual = true))

        val noCert = RequestOrigin("com.example.bank", null, isBrowser = false, verifiedWebHost = null)
        assertNull(AutofillPlanner.plan(loginForm, noCert, listOf(entry("Bank")), own, manual = true))

        val verified = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = "login.example.com")
        assertTrue(AutofillPlanner.plan(loginForm, verified, emptyList(), own, manual = false)!!.search)
    }

    @Test fun aLoginWithoutAPasswordIsNotOfferedOnAPasswordForm() {
        val plan = AutofillPlanner.plan(loginForm, bankApp, listOf(entry("Bank", pw = "")), own, manual = false)!!
        assertEquals(emptyList<PlannedDataset>(), plan.datasets)
    }
}
