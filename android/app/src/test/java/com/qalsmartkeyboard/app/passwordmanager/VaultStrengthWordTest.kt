package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onFirst
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.settings.SettingsSwitchRow
import com.qalsmartkeyboard.app.ui.components.showThemed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U5.7, "not colour alone" (Figma 36:948): the strength meter always says a word, and a switch row reports its position. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultStrengthWordTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int) = compose.activity.getString(id)

    @Test fun everyStrengthLevelSaysItsWordAndTheSameWordIsTheSpokenState() {
        val samples = mapOf(
            "ab" to R.string.pm_strength_weak,
            "Ab1!xyz" to R.string.pm_strength_fair,
            "Tr0ub4dor&3" to R.string.pm_strength_good,
            "correct-horse-battery-staple-9Z!" to R.string.pm_strength_strong,
        )
        var password by androidx.compose.runtime.mutableStateOf("")
        compose.setContent { VaultBackdrop { VaultStrengthMeter(password) } }
        for ((typed, word) in samples) {
            val level = VaultStrength.levelOf(typed)
            compose.runOnIdle { password = typed }
            compose.waitForIdle()
            val node = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).onFirst().fetchSemanticsNode()
            val said = node.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
            assertEquals("$typed is $level", str(word), said)
            compose.onNodeWithText(said).assertExists()
        }
    }

    @Test fun aSwitchRowReportsItsPositionAndBothPositionsAreToggleStates() {
        var on by androidx.compose.runtime.mutableStateOf(false)
        compose.showThemed { SettingsSwitchRow("Haptic feedback", checked = on, onCheckedChange = { on = it }) }
        compose.onAllNodes(isToggleable()).onFirst().assertIsOff()
        compose.runOnIdle { on = true }
        compose.onAllNodes(isToggleable()).onFirst().assertIsOn()
    }
}
