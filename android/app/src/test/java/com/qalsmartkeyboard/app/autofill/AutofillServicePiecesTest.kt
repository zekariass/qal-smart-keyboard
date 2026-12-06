package com.qalsmartkeyboard.app.autofill

import android.app.Application
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.service.autofill.FillResponse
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

/** R2-07, R2-09, R2-13 and the response builders, on Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutofillServicePiecesTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun aid(n: Int): AutofillId =
        AutofillId::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }.newInstance(n)

    private class Field(val id: AutofillId, override val inputType: Int, override val autofillHints: List<String> = emptyList()) : FormNode {
        override val autofillId: AutofillId? get() = id
        override val webDomain: String? get() = null
        override val webScheme: String? get() = null
        override val isVisible: Boolean get() = true
        override val isTextField: Boolean get() = true
        override val htmlAttributes: Map<String, String> get() = emptyMap()
        override val idEntry: String? get() = null
        override val hint: String? get() = null
        override val children: List<FormNode> get() = emptyList()
    }

    private val form get() = AutofillForm.parse("com.example.bank", listOf(
        Field(aid(1), TYPE_CLASS_TEXT, listOf("username")), Field(aid(2), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD),
    ))

    // ------------------------------------------------------------------ R2-13 one PendingIntent per request

    @Test fun everyFillRequestGetsItsOwnUnlockIntent() {
        val first = AutofillResponses.authenticationIntent(app, 41, manual = false)
        val second = AutofillResponses.authenticationIntent(app, 42, manual = false)
        assertNotEquals(first, second)
        assertEquals(41, shadowOf(first).requestCode)
        assertEquals(42, shadowOf(second).requestCode)
        assertFalse("a later request must not cancel an earlier chip", shadowOf(second).flags and PendingIntent.FLAG_CANCEL_CURRENT != 0)
        assertTrue(shadowOf(first).flags and PendingIntent.FLAG_MUTABLE != 0)
        assertFalse("the first chip still works", shadowOf(first).isCanceled)
        val sent = shadowOf(first).savedIntent
        assertEquals(41, sent.getIntExtra(AutofillResponses.EXTRA_REQUEST_ID, 0))
        assertEquals(setOf(AutofillResponses.EXTRA_REQUEST_ID, AutofillResponses.EXTRA_MANUAL), sent.extras!!.keySet())
    }

    @Test fun anInstallerNameSetOverAdbDoesNotCountAsPlay() {
        // V2 L8: `pm install -i com.android.vending` sets the installing package, not the initiating one.
        val pm = RuntimeEnvironment.getApplication().packageManager
        shadowOf(pm).setInstallSourceInfo("com.vivaldi.browser", "com.android.shell", "com.android.vending")
        shadowOf(pm).setInstallSourceInfo("com.example.bank", "com.android.vending", "com.android.vending")
        assertFalse(RequesterVerifier.installedFromPlayStore(pm, "com.vivaldi.browser"))
        assertTrue(RequesterVerifier.installedFromPlayStore(pm, "com.example.bank"))
        assertFalse("unknown package", RequesterVerifier.installedFromPlayStore(pm, "com.not.installed"))
        assertFalse(RequesterVerifier.fromPlay("com.android.vending", null))
        assertFalse(RequesterVerifier.fromPlay(null, "com.android.vending"))
    }

    @Test fun theSearchIntentCarriesNoExtras() {
        val search = AutofillResponses.searchIntent(app, 7)
        assertEquals(VaultSearchActivity::class.java.name, shadowOf(search).savedIntent.component!!.className)
        assertNull(shadowOf(search).savedIntent.extras)
    }

    @Suppress("UNCHECKED_CAST")
    private fun datasets(response: FillResponse) = response.javaClass.getMethod("getDatasets").invoke(response) as List<Any>?

    @Test fun anUnlockedVaultWithoutAMatchStillAnswersWithSearch() {
        val origin = RequestOrigin("com.example.bank", "AB".repeat(32), isBrowser = false, verifiedWebHost = null)
        val response = AutofillResponses.fillResponse(app, form, origin, emptyList(), 3, manual = false)
        assertNotNull(response)
        assertEquals(1, datasets(response!!)!!.size)

        val entry = PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Bank", username = "alice", password = "pw",
            androidPackageNames = listOf("com.example.bank"), signingCertificates = listOf("AB".repeat(32)), createdAt = 1, updatedAt = 1,
        ), 1)
        assertEquals(2, datasets(AutofillResponses.fillResponse(app, form, origin, listOf(entry), 3, manual = false)!!)!!.size)
    }

    @Test fun aPickedLoginBecomesADatasetForTheFormFields() {
        assertNotNull(AutofillResponses.pickedDataset(app, form, "Bank", "alice", "pw"))
        assertNull("nothing to write", AutofillResponses.pickedDataset(app, form, "Bank", "", ""))
    }

    // ------------------------------------------------------------------ R2-09 answer once, never throw

    @Test fun aCallbackIsAnsweredOnceAndItsFailureDoesNotEscape() {
        val answers = mutableListOf<String>()
        val once = OnceResponder<String> { answers += it }
        assertTrue(once.send("first"))
        assertFalse(once.send("second"))
        assertEquals(listOf("first"), answers)

        val throwing = OnceResponder<String> { throw RuntimeException("TransactionTooLargeException") }
        assertFalse(throwing.send("x"))
        assertTrue(throwing.isAnswered)
        assertFalse(throwing.send("y"))
    }

    // ------------------------------------------------------------------ R2-07 the settings rows

    @Test fun aMissingSettingsPageFallsBackToTheSystemSettings() {
        val opened = mutableListOf<String?>()
        val ok = AutofillEnablement.launch({ i -> if (i.action != Settings.ACTION_SETTINGS) throw ActivityNotFoundException(); opened += i.action },
            Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE))
        assertTrue(ok)
        assertEquals(listOf(Settings.ACTION_SETTINGS), opened)
        assertFalse(AutofillEnablement.launch({ throw ActivityNotFoundException() }, Intent(Settings.ACTION_CREDENTIAL_PROVIDER)))
        assertFalse(AutofillEnablement.launch({ throw SecurityException() }, Intent(Settings.ACTION_CREDENTIAL_PROVIDER)))
    }

    @Test fun aDeviceThatResolvesNothingDoesNotCrash() {
        shadowOf(app).checkActivities(true)
        for (surface in AutofillEnablement.Surface.entries) {
            val intent = AutofillEnablement.settingsIntent(app, surface).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            assertFalse(AutofillEnablement.launch({ app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, intent))
        }
    }

    @Test fun eachSurfaceHasItsOwnRowAndPage() {
        assertTrue(AutofillEnablement.supported(app, AutofillEnablement.Surface.CREDENTIAL_MANAGER))
        assertEquals(Settings.ACTION_CREDENTIAL_PROVIDER,
            AutofillEnablement.settingsIntent(app, AutofillEnablement.Surface.CREDENTIAL_MANAGER).action)
        val autofill = AutofillEnablement.settingsIntent(app, AutofillEnablement.Surface.AUTOFILL)
        val expected = if (AutofillEnablement.enabled(app, AutofillEnablement.Surface.AUTOFILL)) Settings.ACTION_CREDENTIAL_PROVIDER
            else Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE
        assertEquals(expected, autofill.action)
    }

    // ------------------------------------------------------------------ R2-02 Chrome's third-party autofill switch

    class FakeChromeProvider : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: android.net.Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): android.database.Cursor =
            android.database.MatrixCursor(arrayOf("autofill_third_party_state")).apply { addRow(arrayOf(state)) }
        override fun getType(uri: android.net.Uri): String? = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
        override fun delete(uri: android.net.Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0

        companion object { var state = 0 }
    }

    @Test fun chromesSwitchIsReadWhenChromeAnswers() {
        assertNull("no Chrome: unknown, the steps are shown as text", AutofillEnablement.chromeUsesOtherService(app))
        org.robolectric.Robolectric.setupContentProvider(FakeChromeProvider::class.java, "com.android.chrome.AutofillThirdPartyModeContentProvider")
        FakeChromeProvider.state = 0
        assertEquals(false, AutofillEnablement.chromeUsesOtherService(app))
        FakeChromeProvider.state = 1
        assertEquals(true, AutofillEnablement.chromeUsesOtherService(app))
        val intent = AutofillEnablement.chromeAutofillSettingsIntent()
        assertEquals("com.android.chrome", intent.`package`)
        assertEquals(Intent.ACTION_APPLICATION_PREFERENCES, intent.action)
    }

    @Test @Config(sdk = [30]) fun beforeAndroid14ThereIsNoCredentialManagerRow() {
        assertFalse(AutofillEnablement.supported(app, AutofillEnablement.Surface.CREDENTIAL_MANAGER))
    }
}
