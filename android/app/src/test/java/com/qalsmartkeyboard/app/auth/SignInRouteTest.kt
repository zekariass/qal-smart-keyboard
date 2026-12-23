package com.qalsmartkeyboard.app.auth

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.qalsmartkeyboard.app.ui.components.showThemed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sign-in screen (U4.4, Figma 32:584): chooser first, a method's form behind it, "Not now" always on the chooser. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class SignInRouteTest {
    @get:Rule val compose = createComposeRule()

    private var closes = 0
    private var method: SignInMethod? = null

    private fun show(google: Boolean = true) = compose.showThemed {
        var state by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(SignInState()) }
        SignInRoute(
            state, SignInActions(onMethod = { method = it; state = state.copy(method = it) }),
            googleAvailable = google, guestAvailable = false, hasGuestSession = false, onBack = { closes++ },
        )
    }

    @Test fun theChooserShowsTheTitleTheSentenceTheThreeMethodsAndNotNow() {
        show()
        compose.onNodeWithText("Sign in to Zekey").assertExists()
        compose.onNodeWithText("Keep your plan, AI credits and password backup on any phone. Typing works without an account.").assertExists()
        compose.onNodeWithText("Continue with Google").assertExists()
        compose.onNodeWithText("Continue with Phone").assertExists()
        compose.onNodeWithText("Continue with Email").assertExists()
        compose.onNodeWithText("Not now").performClick()
        assertEquals(1, closes)
    }

    @Test fun theCloseButtonLeavesToo() {
        show()
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals(1, closes)
    }

    @Test fun phoneOpensItsFormAndBackReturnsToTheChooser() {
        show()
        compose.onNodeWithText("Continue with Phone").performClick()
        assertEquals(SignInMethod.PHONE, method)
        compose.onNodeWithText("Send code").assertExists()
        compose.onNodeWithText("Not now").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Continue with Email").assertExists()
        assertEquals(0, closes)
    }

    @Test fun emailOpensTheEmailForm() {
        show()
        compose.onNodeWithText("Continue with Email").performClick()
        assertEquals(SignInMethod.EMAIL, method)
        compose.onNodeWithText("Sign in with email").assertExists()
    }

    @Test fun withoutGoogleTheOtherTwoStay() {
        show(google = false)
        compose.onNodeWithText("Continue with Google").assertDoesNotExist()
        compose.onNodeWithText("Continue with Phone").assertExists()
    }
}
