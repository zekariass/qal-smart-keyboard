package com.qalsmartkeyboard.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import com.qalsmartkeyboard.app.ui.theme.ZekeyColors
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The companion theme resolves the design tokens (docs/specs/design-tokens-2026-12.md) for light and dark. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZekeyThemeTest {
    @get:Rule val compose = createComposeRule()

    private class Seen(var primary: Color = Color.Unspecified, var background: Color = Color.Unspecified, var surface: Color = Color.Unspecified, var zekey: ZekeyColors? = null)

    private fun render(dark: Boolean, dynamic: Boolean = false): Seen {
        val seen = Seen()
        compose.setContent {
            QalSmartKeyboardTheme(darkTheme = dark, dynamicColor = dynamic) {
                val scheme = MaterialTheme.colorScheme
                val zekey = ZekeyTheme.colors
                SideEffect {
                    seen.primary = scheme.primary
                    seen.background = scheme.background
                    seen.surface = scheme.surface
                    seen.zekey = zekey
                }
            }
        }
        compose.waitForIdle()
        return seen
    }

    @Test fun lightSchemeUsesTheTokens() {
        val seen = render(dark = false)
        assertEquals(Color(0xFF6B3FE6), seen.primary)
        assertEquals(Color(0xFFFAFAFC), seen.background)
        assertEquals(Color(0xFFFFFFFF), seen.surface)
    }

    @Test fun darkSchemeUsesTheTokens() {
        val seen = render(dark = true)
        assertEquals(Color(0xFF7F56F5), seen.primary)
        assertEquals(Color(0xFF111115), seen.background)
        assertEquals(Color(0xFF1A1A20), seen.surface)
    }

    @Test fun zekeyColorsProvideTheLightSet() {
        val light = render(dark = false).zekey!!
        assertFalse(light.isDark)
        assertEquals(Color(0xFF6B3FE6), light.accent)
        assertEquals(Color(0xFFF5F1FF), light.accentSoft)
    }

    @Test fun zekeyColorsProvideTheDarkSet() {
        val dark = render(dark = true).zekey!!
        assertTrue(dark.isDark)
        assertEquals(Color(0xFF7F56F5), dark.accent)
        assertEquals(Color(0xFF2A1A5E), dark.accentSoft)
    }

    @Test fun dynamicColourIsIgnored() {
        assertEquals(Color(0xFF6B3FE6), render(dark = false, dynamic = true).primary)
    }
}
