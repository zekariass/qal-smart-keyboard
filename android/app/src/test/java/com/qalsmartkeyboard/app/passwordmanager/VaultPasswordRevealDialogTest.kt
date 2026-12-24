package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.qalsmartkeyboard.app.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** U5.2b: the master-password step's dialog content: its field, its error, the buttons, at 200 % font. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class VaultPasswordRevealDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var now = 0L
    private val reveal = MasterPasswordReveal(verify = { false }, throttle = RevealPasswordThrottle({ now }))
    private var submitted = 0

    private fun str(id: Int) = compose.activity.getString(id)

    private fun show(fontScale: Float = 1f) {
        reveal.show({}, {})
        compose.setContent {
            val density = LocalDensity.current
            // The card the dialog shows, drawn in the screen's own window (Robolectric never idles with a text field in a
            // dialog window; the AlertDialog holds the same parts).
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                VaultBackdrop { MasterPasswordRevealCard(reveal, onSubmit = { submitted++ }) }
            }
        }
    }

    @Test fun theFieldIsLabelledHiddenByDefaultAndConfirmWaitsForAPassword() {
        show()
        compose.onNodeWithText(str(R.string.pm_reveal_pw_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.pm_reveal_pw_body)).assertIsDisplayed()
        val field = compose.onNode(hasSetTextAction())
        field.assert(hasText(str(R.string.pm_master_password)))
        field.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        compose.onNodeWithText(str(R.string.pm_reveal_pw_confirm)).assertIsNotEnabled()
        field.performTextReplacement("typed")
        compose.onNodeWithText(str(R.string.pm_reveal_pw_confirm)).assertIsEnabled().performClick()
        assertEquals(1, submitted)
        compose.onNodeWithText(str(R.string.pm_cancel)).performClick()
        assertEquals("", reveal.password)
        assertFalse(reveal.isOpen)
    }

    @Test fun aWrongPasswordIsAnnouncedUnderTheField() {
        show()
        compose.onNode(hasSetTextAction()).performTextReplacement("wrong")
        runBlocking { reveal.submit() }
        val error = compose.onNodeWithText(str(R.string.pm_err_wrong_password), useUnmergedTree = true)
        error.assertIsDisplayed()
        error.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test fun atTwiceTheFontSizeEverythingStaysReachable() {
        show(fontScale = 2f)
        compose.onNode(hasSetTextAction()).performTextReplacement("wrong")
        runBlocking { reveal.submit() }
        compose.onNodeWithText(str(R.string.pm_reveal_pw_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.pm_err_wrong_password), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.pm_reveal_pw_confirm)).assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText(str(R.string.pm_cancel)).assertIsDisplayed()
        assertTrue(reveal.isOpen)
    }
}
