package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.autofill.AutofillEnablement.Check
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * R2 P7: the "Set up quick access" screen. Which items exist, what each state says in words, that a setting the phone does
 * not let Zekey read is "cannot check" and never "on" or "off", one button per row, a re-read when the app comes back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class QuickAccessScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private class FakeProbe(
        var autofill: Check? = Check.ON,
        var credentialManager: Check? = Check.ON,
        var chrome: Check? = null,
        var keyboard: KeyboardFact = KeyboardFact.CURRENT,
    ) : QuickAccessProbe {
        override fun autofillService() = autofill
        override fun credentialManager() = credentialManager
        override fun chrome() = chrome
        override fun keyboard() = keyboard
    }

    private fun states(rows: List<QuickAccessRow>) = rows.associate { it.item to it.state }

    // ------------------------------------------------------------------ the rules

    @Test fun anItemThePhoneCannotHaveIsLeftOut() {
        val rows = QuickAccessChecks.rows(FakeProbe(autofill = null, credentialManager = null, chrome = null), biometricSupported = true, biometricEnabled = false)
        assertEquals(listOf(QuickAccessItem.BIOMETRIC, QuickAccessItem.KEYBOARD), rows.map { it.item })
        val all = QuickAccessChecks.rows(FakeProbe(chrome = Check.OFF), true, false)
        assertEquals(
            listOf(QuickAccessItem.AUTOFILL, QuickAccessItem.CREDENTIAL_MANAGER, QuickAccessItem.CHROME, QuickAccessItem.BIOMETRIC, QuickAccessItem.KEYBOARD),
            all.map { it.item },
        )
    }

    @Test fun aSettingThatCannotBeReadIsCannotCheckNeverOnOrOff() {
        val rows = QuickAccessChecks.rows(
            FakeProbe(autofill = Check.UNKNOWN, credentialManager = Check.UNKNOWN, chrome = Check.UNKNOWN, keyboard = KeyboardFact.UNKNOWN),
            biometricSupported = true, biometricEnabled = false,
        )
        val s = states(rows)
        assertEquals(QuickAccessState.CANNOT_CHECK, s[QuickAccessItem.AUTOFILL])
        assertEquals(QuickAccessState.CANNOT_CHECK, s[QuickAccessItem.CREDENTIAL_MANAGER])
        assertEquals(QuickAccessState.CANNOT_CHECK, s[QuickAccessItem.CHROME])
        assertEquals(QuickAccessState.CANNOT_CHECK, s[QuickAccessItem.KEYBOARD])
    }

    @Test fun theFingerprintIsOnWhenEnrolledOffWhenPossibleAndUnavailableOtherwise() {
        fun bio(supported: Boolean, enabled: Boolean) =
            states(QuickAccessChecks.rows(FakeProbe(), supported, enabled))[QuickAccessItem.BIOMETRIC]
        assertEquals(QuickAccessState.ON, bio(supported = true, enabled = true))
        assertEquals(QuickAccessState.ON, bio(supported = false, enabled = true)) // an existing enrolment is shown as it is
        assertEquals(QuickAccessState.OFF, bio(supported = true, enabled = false))
        assertEquals(QuickAccessState.UNAVAILABLE, bio(supported = false, enabled = false))
    }

    @Test fun theKeyboardIsOnOnlyWhenItIsTheOneInUse() {
        fun kb(fact: KeyboardFact) = QuickAccessChecks.rows(FakeProbe(keyboard = fact), true, false).single { it.item == QuickAccessItem.KEYBOARD }
        assertEquals(QuickAccessState.ON, kb(KeyboardFact.CURRENT).state)
        assertEquals(QuickAccessState.OFF, kb(KeyboardFact.ENABLED_NOT_CURRENT).state)
        assertEquals(QuickAccessState.OFF, kb(KeyboardFact.NOT_ENABLED).state)
        assertEquals(KeyboardFact.NOT_ENABLED, kb(KeyboardFact.NOT_ENABLED).keyboard)
    }

    @Test fun theSummaryCountsWhatIsOnAndLeavesOutWhatTheDeviceCannotDo() {
        val rows = QuickAccessChecks.rows(FakeProbe(autofill = Check.ON, credentialManager = Check.UNKNOWN, keyboard = KeyboardFact.NOT_ENABLED), false, false)
        // autofill on; credential manager unreadable (counted, not on); fingerprint unavailable (not counted); keyboard off.
        assertEquals(1 to 3, QuickAccessChecks.summary(rows))
    }

    @Test fun everyItemAndStateHasWordsThatResolve() {
        for (item in QuickAccessItem.entries) for (state in QuickAccessState.entries) {
            val text = QuickAccessText.of(QuickAccessRow(item, state, KeyboardFact.CURRENT))
            for (id in listOfNotNull(text.title, text.stateLabel, text.status, text.explain, text.action)) {
                assertTrue("$item/$state", str(id).isNotBlank())
            }
        }
    }

    @Test fun theRealSystemCanBeReadWithoutThrowing() {
        val rows = QuickAccessChecks.rows(QuickAccessChecks.system(compose.activity), biometricSupported = false, biometricEnabled = false)
        assertNotNull(rows.firstOrNull { it.item == QuickAccessItem.KEYBOARD })
        assertNotNull(rows.firstOrNull { it.item == QuickAccessItem.BIOMETRIC })
        // Chrome is not installed in the test phone: no Chrome row, instead of a guess.
        assertTrue(rows.none { it.item == QuickAccessItem.CHROME })
    }

    // ------------------------------------------------------------------ the screen

    private fun show(probe: FakeProbe, afterCreation: Boolean = false, biometricSupported: Boolean = true, biometricEnabled: Boolean = false,
                     onAction: (QuickAccessRow) -> Unit = {}, onBack: () -> Unit = {}) {
        compose.setContent {
            QuickAccessScreen(
                read = { QuickAccessChecks.rows(probe, biometricSupported, biometricEnabled) },
                afterCreation = afterCreation, onAction = onAction, onBack = onBack, readDispatcher = Dispatchers.Unconfined,
            )
        }
        compose.waitForIdle()
    }

    @Test fun eachRowSaysItsStateInWordsAndHasOneButtonForTheRightScreen() {
        val actions = mutableListOf<QuickAccessRow>()
        show(
            FakeProbe(autofill = Check.OFF, credentialManager = Check.UNKNOWN, chrome = Check.ON, keyboard = KeyboardFact.ENABLED_NOT_CURRENT),
            onAction = { actions += it },
        )
        assertTrue(exists(str(R.string.pm_qa_autofill_title)))
        assertTrue(exists(str(R.string.pm_qa_autofill_off)))
        assertTrue(exists(str(R.string.pm_qa_cm_unknown)))
        assertTrue(exists(str(R.string.pm_qa_chrome_on)))
        assertTrue(exists(str(R.string.pm_qa_bio_off)))
        assertTrue(exists(str(R.string.pm_qa_kb_off)))
        compose.onNodeWithText(str(R.string.pm_qa_action_choose_zekey)).performClick()
        assertEquals(listOf(QuickAccessItem.AUTOFILL), actions.map { it.item })
        compose.onNodeWithText(str(R.string.pm_qa_action_turn_on)).performClick()
        compose.onNodeWithText(str(R.string.pm_qa_action_choose_keyboard)).performClick()
        assertEquals(
            listOf(QuickAccessItem.AUTOFILL, QuickAccessItem.BIOMETRIC, QuickAccessItem.KEYBOARD),
            actions.map { it.item },
        )
        assertEquals(KeyboardFact.ENABLED_NOT_CURRENT, actions.last().keyboard)
    }

    @Test fun aRowThatCannotBeCheckedNeverSaysOn() {
        show(FakeProbe(autofill = Check.UNKNOWN, credentialManager = null, keyboard = KeyboardFact.UNKNOWN), biometricSupported = false)
        assertTrue(exists(str(R.string.pm_qa_state_cannot_check)))
        assertFalse("nothing is claimed to be on", exists(str(R.string.pm_qa_state_on)))
        assertFalse(exists(str(R.string.pm_qa_state_off)))
        assertTrue(exists(str(R.string.pm_qa_autofill_unknown)))
        assertTrue(exists(str(R.string.pm_qa_kb_unknown)))
        // The fingerprint cannot be set up on this phone: said so, with the way to the phone's security settings.
        assertTrue(exists(str(R.string.pm_qa_bio_unavailable)))
        assertTrue(exists(str(R.string.pm_qa_action_phone_security)))
        // A row can still be opened: "open settings" stays available when the state is unknown.
        assertTrue(exists(str(R.string.pm_qa_action_open_settings)))
    }

    @Test fun anItemThatIsOnHasNoPointlessKeyboardButton() {
        show(FakeProbe(keyboard = KeyboardFact.CURRENT), biometricEnabled = true)
        assertFalse(exists(str(R.string.pm_qa_action_choose_keyboard)))
        assertFalse(exists(str(R.string.pm_qa_action_turn_on)))
        assertTrue(exists(str(R.string.pm_qa_summary, 4, 4)))
    }

    @Test fun afterCreationTheScreenWelcomesAndHasADoneButtonFromSettingsItDoesNot() {
        var done = 0
        show(FakeProbe(), afterCreation = true, onBack = { done++ })
        assertTrue(exists(str(R.string.pm_qa_first_intro)))
        compose.onNodeWithText(str(R.string.pm_qa_done)).performClick()
        assertEquals(1, done)
    }

    @Test fun openedFromSettingsThereIsNoDoneButton() {
        show(FakeProbe(), afterCreation = false)
        assertTrue(exists(str(R.string.pm_qa_intro)))
        assertFalse(exists(str(R.string.pm_qa_done)))
    }

    @Test fun theRowsAreReadAgainWhenTheAppComesBackFromSettings() {
        val probe = FakeProbe(autofill = Check.OFF)
        show(probe)
        assertTrue(exists(str(R.string.pm_qa_autofill_off)))
        probe.autofill = Check.ON // the person chose Zekey in Android's dialog
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertTrue(exists(str(R.string.pm_qa_autofill_on)))
        assertFalse(exists(str(R.string.pm_qa_autofill_off)))
    }
}
