package com.qalsmartkeyboard.app.autofill

import android.app.Application
import android.app.PendingIntent
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Credential Manager create (P3, API 34+): the create entry exists only for callers Zekey may save for, opens the save
 * screen without a secret, and passkey requests are declined cleanly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CredentialCreateTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val own = "com.zekeysmartkeyboard.app"
    private val bank = RequestOrigin("com.example.bank", "AB".repeat(32), isBrowser = false, verifiedWebHost = null)
    private val page = RequestOrigin("com.android.chrome", null, isBrowser = true, verifiedWebHost = "accounts.example.com")

    @Test fun aVerifiedAppOrPageGetsACreateEntryThatOpensTheSaveScreen() {
        for (origin in listOf(bank, page)) {
            val entry = CredentialRequests.createEntry(app, origin)
            assertNotNull(entry)
            assertEquals(app.getString(com.qalsmartkeyboard.app.R.string.pm_title), entry!!.accountName.toString())
            assertEquals(app.getString(com.qalsmartkeyboard.app.R.string.pm_cm_create_description), entry.description.toString())
            val sent = shadowOf(entry.pendingIntent).savedIntent
            assertEquals(AutofillSaveActivity::class.java.name, sent.component!!.className)
            assertEquals(CredentialRequests.ACTION_CREATE, sent.action)
            assertNull("no secret and no value in the entry's intent", sent.extras)
            val flags = shadowOf(entry.pendingIntent).flags
            assertTrue("the system attaches the full request", flags and PendingIntent.FLAG_MUTABLE != 0)
            assertTrue("the system may fire it again", flags and PendingIntent.FLAG_ONE_SHOT == 0)
        }
    }

    @Test fun aCreateScreenThatEndsWithoutSavingAnswersCancelledNotABareCancel() {
        // V2 L5: Back, Home (noHistory) or a lock must still give the system sheet a valid cancellation.
        val answer = AutofillSaveActivity.cancellationResult(CredentialRequests.ACTION_CREATE, 34)
        assertNotNull(answer)
        assertTrue("the create exception travels in the extras", answer!!.extras!!.keySet().any { it.contains("EXCEPTION", ignoreCase = true) })
        assertNull("not below 14", AutofillSaveActivity.cancellationResult(CredentialRequests.ACTION_CREATE, 33))
        assertNull("autofill saves keep RESULT_CANCELED", AutofillSaveActivity.cancellationResult(AutofillSaving.ACTION_SAVE, 34))
        assertNull(AutofillSaveActivity.cancellationResult(AutofillSaving.ACTION_GENERATE, 34))
    }

    @Test fun everyEntryGetsItsOwnRequestCode() {
        val a = shadowOf(CredentialRequests.createEntry(app, bank)!!.pendingIntent).requestCode
        val b = shadowOf(CredentialRequests.createEntry(app, bank)!!.pendingIntent).requestCode
        assertNotEquals(a, b)
    }

    @Test fun noEntryForCallersZekeyCannotVerifyOrItself() {
        assertNull("an unverified browser", CredentialRequests.createEntry(app, RequestOrigin("com.android.chrome", null, true, null)))
        assertNull("Zekey itself", CredentialRequests.createEntry(app, bank.copy(packageName = own)))
        assertNull("an app whose certificate is unreadable", CredentialRequests.createEntry(app, bank.copy(certificateSha256 = null)))
        assertNull("a browser package presented as an app", CredentialRequests.createEntry(app,
            RequestOrigin("com.android.chrome", "AB".repeat(32), isBrowser = false, verifiedWebHost = null)))
    }

    @Test fun aPasskeyRequestIsDeclinedWithAnEmptyResponseNotAnError() {
        val service = Robolectric.buildService(ZekeyCredentialProviderService::class.java).get()
        var response: BeginCreateCredentialResponse? = null
        var error: CreateCredentialException? = null
        val request = BeginCreatePublicKeyCredentialRequest("{\"challenge\":\"YWJj\"}", null, Bundle())
        service.onBeginCreateCredentialRequest(request, CancellationSignal(), object : OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException> {
            override fun onResult(result: BeginCreateCredentialResponse) { response = result }
            override fun onError(e: CreateCredentialException) { error = e }
        })
        assertNull(error)
        assertTrue("no create entry: the system offers its other providers", response!!.createEntries.isEmpty())
    }
}
