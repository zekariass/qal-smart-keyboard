package com.qalsmartkeyboard.app.a11y

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.FakePersonalWords
import com.qalsmartkeyboard.app.SettingsScreen
import com.qalsmartkeyboard.app.settings.SettingsNavigator
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.app.ui.components.showThemed
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

/** U5.7: the Settings hub and every page below it at 200% font size: rows grow, nothing is cut. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class SettingsFontScaleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dir: File = Files.createTempDirectory("settings-a11y").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )
    private val navigator = SettingsNavigator(emptyList())

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun show() = compose.showThemed(fontScale = FONT_SCALE_MAX) {
        val settings by repository.settings.collectAsState(initial = KeyboardSettings.DEFAULT)
        SettingsScreen(
            settings, repository,
            navigator = navigator,
            personalWords = FakePersonalWords(),
            accountContent = { androidx.compose.material3.Text("Account page") },
            dictionaryWordCount = { 128 },
            appVersion = "1.0",
            coreVersion = "0.1.0",
        )
    }

    @Test fun theHubFitsAtTwiceTheFontSize() {
        show()
        compose.assertNothingTruncated("Settings hub")
    }

    @Test fun everyPageFitsAtTwiceTheFontSize() {
        show()
        val problems = mutableListOf<String>()
        for (page in SettingsPage.entries) {
            val arg = if (page == SettingsPage.LANGUAGE) "am" else null
            compose.runOnUiThread { navigator.select(page, arg) }
            compose.waitForIdle()
            val found = compose.truncatedTexts()
            if (found.isNotEmpty()) problems += "$page: ${found.joinToString("; ")}"
        }
        org.junit.Assert.assertTrue("Settings pages at 200%: " + problems.joinToString("\n"), problems.isEmpty())
    }
}
