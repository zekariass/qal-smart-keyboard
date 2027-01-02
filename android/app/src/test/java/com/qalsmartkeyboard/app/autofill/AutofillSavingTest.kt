package com.qalsmartkeyboard.app.autofill

import android.app.Application
import android.app.PendingIntent
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.service.autofill.SaveInfo
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.view.autofill.AutofillId
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * When Zekey offers to save (P2): which forms and requesters get a SaveInfo, what it lists, how a username-first login is
 * postponed, the generator dataset, and the intent behind the system's save prompt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutofillSavingTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val own = "com.zekeysmartkeyboard.app"
    private val cert = "AB".repeat(32)
    private val bank = RequestOrigin("com.example.bank", cert, isBrowser = false, verifiedWebHost = null)
    private val site = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = "accounts.example.com")

    private fun aid(n: Int): AutofillId =
        AutofillId::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }.newInstance(n)

    private class Node(
        val id: AutofillId? = null,
        override val inputType: Int = TYPE_CLASS_TEXT,
        override val autofillHints: List<String> = emptyList(),
        override val htmlAttributes: Map<String, String> = emptyMap(),
        override val children: List<FormNode> = emptyList(),
    ) : FormNode {
        override val autofillId: AutofillId? get() = id
        override val webDomain: String? get() = null
        override val webScheme: String? get() = null
        override val isVisible: Boolean get() = true
        override val isTextField: Boolean get() = id != null
        override val idEntry: String? get() = null
        override val hint: String? get() = null
    }

    private fun form(vararg fields: Node) = AutofillForm.parse("com.example.bank", listOf(Node(children = fields.toList())))
    private fun user(n: Int) = Node(aid(n), autofillHints = listOf("username"))
    private fun pw(n: Int, hint: String? = null) = Node(aid(n), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD,
        autofillHints = listOfNotNull(hint))

    private val login get() = form(user(1), pw(2))
    private val signUp get() = form(user(1), pw(2, "newPassword"), pw(3, "newPassword"))
    private val changePassword get() = form(pw(1, "currentPassword"), pw(2, "newPassword"), pw(3, "newPassword"))
    private val usernameFirst get() = form(user(1))

    // ------------------------------------------------------------------ the decision

    @Test fun loginSignUpAndChangePasswordFormsGetASaveOffer() {
        for (f in listOf(login, signUp, changePassword)) {
            assertEquals(SaveStep.LOGIN, AutofillSaving.decide(f, bank, own))
            assertEquals(SaveStep.LOGIN, AutofillSaving.decide(f, site, own))
        }
        assertEquals(SaveStep.USERNAME_FIRST, AutofillSaving.decide(usernameFirst, bank, own))
    }

    @Test fun nothingIsOfferedForFormsThatAreNoLogin() {
        assertEquals(SaveStep.NONE, AutofillSaving.decide(form(Node(aid(1), htmlAttributes = mapOf("type" to "email"))), bank, own))
        assertEquals(SaveStep.NONE, AutofillSaving.decide(form(Node(aid(1))), bank, own))
        assertEquals(SaveStep.NONE, AutofillSaving.decide(form(), bank, own))
    }

    @Test fun nothingIsOfferedForRequestersZekeyDoesNotTrust() {
        assertEquals("an unverified browser", SaveStep.NONE,
            AutofillSaving.decide(login, RequestOrigin("com.android.chrome", null, true, null), own))
        assertEquals("Zekey itself", SaveStep.NONE, AutofillSaving.decide(login, bank.copy(packageName = own), own))
        assertEquals("an app whose certificate cannot be read", SaveStep.NONE, AutofillSaving.decide(login, bank.copy(certificateSha256 = null), own))
    }

    @Test fun beforeAndroid9NoSaveIsOffered() {
        assertEquals(SaveStep.NONE, AutofillSaving.decide(login, bank, own, sdk = 27))
        assertEquals(SaveStep.NONE, AutofillSaving.decide(login, bank, own, sdk = 26))
        assertEquals(SaveStep.LOGIN, AutofillSaving.decide(login, bank, own, sdk = 28))
    }

    @Test fun theUsernameFirstPostponementNeedsAndroid10() {
        assertEquals("FLAG_DELAY_SAVE does not exist on 9", SaveStep.NONE, AutofillSaving.decide(usernameFirst, bank, own, sdk = 28))
        assertEquals(SaveStep.USERNAME_FIRST, AutofillSaving.decide(usernameFirst, bank, own, sdk = 29))
    }

    // ------------------------------------------------------------------ the SaveInfo

    private fun ids(info: SaveInfo, getter: String): List<AutofillId> =
        (info.javaClass.getMethod(getter).invoke(info) as Array<*>?)?.map { it as AutofillId }.orEmpty()

    private fun flags(info: SaveInfo) = info.javaClass.getMethod("getFlags").invoke(info) as Int

    @Test fun aLoginListsItsPasswordFieldsAsRequiredAndTheUsernameAsOptional() {
        val offer = AutofillSaving.offer(app, signUp, bank, null)!!
        assertEquals(listOf(aid(2), aid(3)), ids(offer.saveInfo, "getRequiredIds"))
        assertEquals(listOf(aid(1)), ids(offer.saveInfo, "getOptionalIds"))
        assertEquals(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE, flags(offer.saveInfo))
        assertTrue(offer.saveInfo.javaClass.getMethod("getType").invoke(offer.saveInfo) as Int and SaveInfo.SAVE_DATA_TYPE_PASSWORD != 0)
        assertEquals(app.getString(com.qalsmartkeyboard.app.R.string.pm_save_prompt_description),
            (offer.saveInfo.javaClass.getMethod("getDescription").invoke(offer.saveInfo) as CharSequence).toString())
        assertTrue("a plain login has no client state", offer.clientState.isEmpty)
    }

    @Test fun aChangePasswordFormListsBothTheCurrentAndTheNewFields() {
        val offer = AutofillSaving.offer(app, changePassword, bank, null)!!
        assertEquals(listOf(aid(2), aid(3)), ids(offer.saveInfo, "getRequiredIds").filter { it != aid(1) })
        assertTrue(aid(1) !in ids(offer.saveInfo, "getOptionalIds"))
    }

    @Test fun theUsernamePageOfATwoStepLoginPostponesTheSaveAndRemembersTheField() {
        val offer = AutofillSaving.offer(app, usernameFirst, bank, null)!!
        assertEquals(listOf(aid(1)), ids(offer.saveInfo, "getRequiredIds"))
        assertEquals(SaveInfo.FLAG_DELAY_SAVE, flags(offer.saveInfo))
        assertEquals(setOf(AutofillSaving.STATE_STEP, AutofillSaving.STATE_USERNAME_ID), offer.clientState.keySet())
        assertEquals("only ids and a marker, never a value", aid(1), AutofillSaving.usernameIdOf(offer.clientState))
    }

    @Test fun thePasswordPageCarriesTheEarlierUsernameFieldOn() {
        val state = AutofillSaving.offer(app, usernameFirst, bank, null)!!.clientState
        val second = AutofillSaving.offer(app, form(pw(7)), bank, state)!!
        assertEquals(aid(1), AutofillSaving.usernameIdOf(second.clientState))
        assertEquals(0, flags(second.saveInfo) and SaveInfo.FLAG_DELAY_SAVE)
        assertNull(AutofillSaving.usernameIdOf(Bundle()))
        assertNull(AutofillSaving.usernameIdOf(null))
    }

    @Test fun noOfferMeansNoSaveInfo() {
        assertNull(AutofillSaving.offer(app, form(Node(aid(1))), bank, null))
        assertNull(AutofillSaving.offer(app, login, bank.copy(packageName = own), null))
    }

    // ------------------------------------------------------------------ the responses

    private fun responseDatasets(r: FillResponse) = (r.javaClass.getMethod("getDatasets").invoke(r) as List<*>?).orEmpty()
    private fun responseSaveInfo(r: FillResponse) = r.javaClass.getMethod("getSaveInfo").invoke(r)

    private fun entry(pw: String = "pw") = PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Bank", username = "alice", password = pw,
        androidPackageNames = listOf("com.example.bank"), signingCertificates = listOf(cert), createdAt = 1, updatedAt = 1,
    ), 1)

    @Test fun aSignUpFormWithNothingToFillStillGetsTheGeneratorAndTheSaveInfo() {
        val offer = AutofillSaving.offer(app, signUp, bank, null)
        val response = AutofillResponses.fillResponse(app, signUp, bank, emptyList(), 5, manual = false, save = offer)!!
        assertEquals("only the generator", 1, responseDatasets(response).size)
        assertNotNull(responseSaveInfo(response))
    }

    @Test fun theGeneratorIsOnlyOfferedWhereTheVaultCanStoreWhatItMakes() {
        assertTrue(AutofillPlanner.plan(signUp, bank, emptyList(), own, manual = false)!!.generator)
        assertNull("a read-only vault could not keep it", AutofillPlanner.plan(signUp, bank, emptyList(), own, manual = false, canWrite = false))
        assertNull("no generator for a login form", AutofillPlanner.plan(login, bank, emptyList(), own, manual = false)?.takeIf { it.generator })
        assertNull("none for an unverified page", AutofillPlanner.plan(signUp, RequestOrigin("com.android.chrome", null, true, null), emptyList(), own, manual = false))
        assertNull("none inside Zekey", AutofillPlanner.plan(signUp, bank.copy(packageName = own), emptyList(), own, manual = false))
    }

    @Test fun aChangePasswordFormOffersTheStoredPasswordAndTheGenerator() {
        val plan = AutofillPlanner.plan(changePassword, bank, listOf(entry("old-pw")), own, manual = false)!!
        assertEquals(1, plan.datasets.size)
        assertEquals("the stored password goes only into the current-password field", listOf(aid(1) to "old-pw"),
            plan.datasets.single().values.filter { it.second == "old-pw" })
        assertTrue(plan.generator)
        assertTrue(plan.search)
        assertEquals(3, responseDatasets(AutofillResponses.fillResponse(app, changePassword, bank, listOf(entry("old-pw")), 5, manual = false)!!).size)
    }

    @Test fun aSignUpFormOnAReadOnlyVaultStillGetsTheSaveInfoAndNothingElse() {
        val unverifiedHost = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = null)
        assertNull("nothing to offer, nothing to save", AutofillResponses.fillResponse(app, login, unverifiedHost, emptyList(), 1, manual = false))
        val offer = AutofillSaving.offer(app, signUp, bank, null)!!
        val saveOnly = AutofillResponses.fillResponse(app, signUp, bank, emptyList(), 1, manual = false, save = offer, canWrite = false)!!
        assertEquals("no generator while the vault cannot store its result", 0, responseDatasets(saveOnly).size)
        assertNotNull(responseSaveInfo(saveOnly))
    }

    @Test fun theLockedResponseCarriesTheSaveOfferToo() {
        val offer = AutofillSaving.offer(app, login, bank, null)!!
        val locked = AutofillResponses.authentication(app, login, 9, manual = false, save = offer)
        assertNotNull(responseSaveInfo(locked))
        assertNull("without an offer there is none", responseSaveInfo(AutofillResponses.authentication(app, login, 9, manual = false)))
    }

    // ------------------------------------------------------------------ the generator dataset

    @Test fun theGeneratorDatasetNamesTheNewPasswordFieldsAndNeedsAuthentication() {
        val d = AutofillSaving.generatorDataset(app, signUp, "Example Bank", 4)
        val fieldIds = d.javaClass.getMethod("getFieldIds").invoke(d) as List<*>
        assertEquals(listOf(aid(2), aid(3)), fieldIds)
        assertNotNull(d.javaClass.getMethod("getAuthentication").invoke(d))
    }

    @Test fun theGeneratedDatasetFillsNewAndConfirmButNeverTheOldPassword() {
        val d = AutofillSaving.generatedDataset(app, changePassword, "Example Bank", "G3n-pass")!!
        assertEquals(listOf(aid(2), aid(3)), d.javaClass.getMethod("getFieldIds").invoke(d) as List<*>)
        @Suppress("UNCHECKED_CAST")
        val values = d.javaClass.getMethod("getFieldValues").invoke(d) as List<android.view.autofill.AutofillValue>
        assertEquals(listOf("G3n-pass", "G3n-pass"), values.map { it.textValue.toString() })
        assertNull(AutofillSaving.generatedDataset(app, changePassword, "x", ""))
        assertNull(AutofillSaving.generatedDataset(app, login, "x", "G3n-pass"))
    }

    @Test fun theGeneratorIntentHasItsOwnActionAndNoExtras() {
        val pending = AutofillSaving.generatorIntent(app, 12)
        val intent = shadowOf(pending).savedIntent
        assertEquals(AutofillSaving.ACTION_GENERATE, intent.action)
        assertEquals(AutofillSaveActivity::class.java.name, intent.component!!.className)
        assertNull(intent.extras)
        assertTrue(shadowOf(pending).flags and PendingIntent.FLAG_MUTABLE != 0)
    }

    // ------------------------------------------------------------------ the intent behind the system's save prompt

    @Test fun theSaveIntentCarriesOnlyAnOpaqueTokenAndIsUniquePerRequest() {
        val first = AutofillSaving.saveIntent(app, "a".repeat(32))
        val second = AutofillSaving.saveIntent(app, "b".repeat(32))
        assertNotEquals(first, second)
        val sent = shadowOf(first).savedIntent
        assertEquals(AutofillSaving.ACTION_SAVE, sent.action)
        assertEquals(AutofillSaveActivity::class.java.name, sent.component!!.className)
        assertEquals(setOf(AutofillSaving.EXTRA_TOKEN), sent.extras!!.keySet())
        assertEquals("a".repeat(32), sent.getStringExtra(AutofillSaving.EXTRA_TOKEN))
        assertNotEquals(shadowOf(first).requestCode, shadowOf(second).requestCode)
        val f = shadowOf(first).flags
        assertTrue("immutable: nothing can be added to it", f and PendingIntent.FLAG_IMMUTABLE != 0)
        assertTrue(f and PendingIntent.FLAG_ONE_SHOT != 0)
        assertTrue("a stale one with the same identity must not deliver its old token", f and PendingIntent.FLAG_CANCEL_CURRENT != 0)
        assertFalse(f and PendingIntent.FLAG_MUTABLE != 0)
    }
}
