package com.qalsmartkeyboard.app.themes

import com.qalsmartkeyboard.ime.theme.RemoteThemeParser
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The keyboard draws a theme made from the admin console's "new theme" template. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdminThemeTemplateTest {
    @Test fun theKeyboardParsesTheAdminConsoleTemplate() {
        val template = File("../../admin-web/app/empty-theme-manifest.json").readText()
        assertNotNull(RemoteThemeParser.parse("new_theme", "New theme", "REWARDED_AD", template))
    }
}
