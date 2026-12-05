package com.qalsmartkeyboard.app.onboarding

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.auth.SignInActions
import com.qalsmartkeyboard.app.auth.SignInMessage
import com.qalsmartkeyboard.app.auth.SignInState
import com.qalsmartkeyboard.app.auth.SignInStep
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The onboarding account step: Google can always be given the age attestation, and Back stays inside the step. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnboardingAccountTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(SignInState())
    private val sentAges = ArrayList<Boolean>()
    private var outerBacks = 0

    private fun show() {
        compose.activity.runOnUiThread {
            compose.activity.onBackPressedDispatcher.addCallback(object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { outerBacks++ }
            })
        }
        compose.setContent {
            val actions = SignInActions(
                onAgeConfirmed = { state = state.copy(ageConfirmed = it, message = null) },
                // The server's rule: a new Google account needs the attestation.
                onGoogle = { sentAges += state.ageConfirmed; if (!state.ageConfirmed) state = state.copy(message = SignInMessage.AgeRequired) },
                onChangeNumber = { state = state.copy(step = SignInStep.OPTIONS) },
            )
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OnboardingAccountContent(state, actions, googleAvailable = true, guestAvailable = true, hasGuestSession = false, accountStatus = AccountStatus.SignedOut(null))
            }
        }
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test fun aRefusedGoogleSignUpCanBeConfirmedAndRetriedOnTheChooser() {
        show()
        compose.onNodeWithText("Continue with Google").performScrollTo().performClick()
        compose.onNodeWithText(AGE).performScrollTo().performClick()
        compose.onNodeWithText("Continue with Google").performScrollTo().performClick()
        assertEquals(listOf(false, true), sentAges)
    }

    @Test fun backOnAnOpenFormReturnsToTheChooser() {
        show()
        compose.onNodeWithText("Continue with Email").performScrollTo().performClick()
        compose.onNodeWithText("Continue with Google").assertDoesNotExist()
        back()
        compose.onNodeWithText("Continue with Google").assertExists()
        assertEquals(0, outerBacks)
        back()
        compose.waitForIdle()
        assertEquals(1, outerBacks)
    }

    @Test fun backOnTheCodeStepReturnsToTheForm() {
        state = SignInState(step = SignInStep.CODE)
        show()
        back()
        compose.waitForIdle()
        assertEquals(SignInStep.OPTIONS, state.step)
        assertEquals(0, outerBacks)
    }

    private companion object {
        const val AGE = "I confirm that I am old enough to create an account where I live."
    }
}
