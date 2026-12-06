package com.qalsmartkeyboard.app.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.monetization.AdConsent
import com.qalsmartkeyboard.app.monetization.ConsentPort
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ad consent: a way to change the choice when the SDK requires one, and an earlier choice survives a failed refresh. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdPrivacySectionTest {
    @get:Rule val compose = createComposeRule()

    private class Fake(var updates: Boolean = true, var canRequest: Boolean = true, var required: Boolean = true) : ConsentPort {
        var updateCalls = 0
        var forms = 0
        var optionForms = 0
        override fun requestUpdate(onDone: (Boolean) -> Unit) { updateCalls++; onDone(updates) }
        override fun showFormIfRequired(onDone: () -> Unit) { forms++; onDone() }
        override fun canRequestAds() = canRequest
        override fun privacyOptionsRequired() = required
        override fun showPrivacyOptionsForm(onDone: (Boolean) -> Unit) { optionForms++; onDone(true) }
    }

    @Test fun aRequiredEntryPointReopensTheForm() {
        val port = Fake()
        compose.setContent { Column { AdPrivacySection(port, asked = true) } }
        compose.onNodeWithText("Change ad choices").performClick()
        assertEquals(1, port.optionForms)
    }

    @Test fun nothingIsShownWhenNotRequired() {
        compose.setContent { Column { AdPrivacySection(Fake(required = false), asked = true) } }
        compose.onNodeWithText("Change ad choices").assertDoesNotExist()
    }

    @Test fun theConsentSdkIsNotContactedBeforeAnAdWasEverRequested() {
        val port = Fake()
        compose.setContent { Column { AdPrivacySection(port, asked = false) } }
        compose.onNodeWithText("Change ad choices").assertDoesNotExist()
        assertEquals(0, port.updateCalls)
    }

    @Test fun aFailedRefreshFallsBackToTheEarlierChoice() {
        val answers = ArrayList<Boolean>()
        var asked = 0
        val port = Fake(updates = false, canRequest = true)
        AdConsent.gather(port, { asked++ }) { answers += it }
        port.canRequest = false
        AdConsent.gather(port, { asked++ }) { answers += it }
        assertEquals(listOf(true, false), answers)
        assertEquals(0, port.forms)
        assertEquals(2, asked)
    }
}
