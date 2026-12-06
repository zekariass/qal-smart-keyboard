package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.net.SocketTimeoutException

/** Section 4 / decision 14: no remote icons; the letter icon says nothing twice to a screen reader. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultLetterIconTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun thePickerNeverContactsTheCataloguesIconHost() {
        val icons = ServerSocket(0).apply { soTimeout = 1_500 }
        icons.use {
            val site = CachedWebsite("id", "x", "Example", "https://example.com/login", listOf("example.com"), "OTHER",
                iconUrl = "http://127.0.0.1:${it.localPort}/icon.png")
            compose.setContent { WebsiteListItem(site) {} }
            compose.waitForIdle()
            compose.onNodeWithText("Example").assertExists()
            var contacted = true
            try { it.accept().close() } catch (_: SocketTimeoutException) { contacted = false }
            assertTrue("no request went to the icon host", !contacted)
        }
    }

    @Test fun theLetterIconAddsNothingForScreenReadersBesideTheName() {
        compose.setContent { VaultLetterIcon("Google"); androidx.compose.material3.Text("Google") }
        // TalkBack reads the merged tree: the letter is gone from it, the name is read once.
        compose.onAllNodesWithText("G").assertCountEquals(0)
        compose.onAllNodesWithText("Google").assertCountEquals(1)
    }

    @Test fun aStandaloneLetterIconCanCarryAnExplicitDescription() {
        compose.setContent { VaultLetterIcon("Google", description = "Google logo") }
        compose.onNodeWithContentDescription("Google logo").assertExists()
        compose.onAllNodesWithText("G").assertCountEquals(0)
    }
}
