package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * WCAG contrast of the vault's own colours (package H): text pairs need 4.5:1, icons and the tick need 3:1. The vault is a
 * dark theme in every system mode ([VaultBackdrop] applies its own colour scheme), so this is the light and the dark case
 * at once. Letter icons are checked in [LetterIconsTest].
 */
class VaultContrastTest {
    private fun channel(c: Float): Double = c.toDouble().let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    private fun luminance(c: Color) = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private val backgrounds = mapOf(
        "Background" to VaultColors.Background,
        "Surface" to VaultColors.Surface,
        "SurfaceMuted" to VaultColors.SurfaceMuted,
        "PrimarySoft" to VaultColors.PrimarySoft,
        "ErrorSoft" to VaultColors.ErrorSoft,
        "DisabledFill" to VaultColors.DisabledFill,
    )

    private fun checkText(name: String, text: Color, on: Collection<String>, min: Double = 4.5) {
        for (b in on) {
            val c = contrast(text, backgrounds.getValue(b))
            assertTrue("$name on $b is ${"%.2f".format(c)}:1, needs $min:1", c >= min)
        }
    }

    @Test fun primaryAndSecondaryTextAreReadableOnEveryBackground() {
        checkText("TextPrimary", VaultColors.TextPrimary, backgrounds.keys)
        checkText("TextSecondary", VaultColors.TextSecondary, backgrounds.keys)
    }

    @Test fun theBrandColourUsedAsTextIsTheLighterPrimaryText() {
        checkText("PrimaryText", VaultColors.PrimaryText, backgrounds.keys)
    }

    @Test fun statusColoursAreReadableAsTextOnTheirBackgrounds() {
        checkText("Error", VaultColors.Error, backgrounds.keys)
        checkText("Success", VaultColors.Success, listOf("Background", "Surface", "SurfaceMuted"))
        checkText("Amber", VaultColors.Amber, listOf("Background", "Surface", "SurfaceMuted"))
    }

    @Test fun whiteTextOnTheGradientButtonIsReadable() {
        assertTrue(contrast(Color.White, VaultColors.GradientStart) >= 4.5)
        assertTrue(contrast(Color.White, VaultColors.GradientEnd) >= 4.5)
    }

    @Test fun iconsInTheBrandColourHaveAtLeast3To1OnTheirTiles() {
        checkText("Primary icon", VaultColors.Primary, listOf("Background", "Surface", "SurfaceMuted", "PrimarySoft", "ErrorSoft"), min = 3.0)
        checkText("TextSecondary icon", VaultColors.TextSecondary, backgrounds.keys, min = 3.0)
    }

    @Test fun theChecklistTickIsReadableOnItsGreenCircle() {
        // The tick is drawn in the background colour: a white tick on the green circle would be under 2:1.
        assertTrue(contrast(VaultColors.Background, VaultColors.Success) >= 3.0)
    }

    @Test fun theFieldBorderOfAFocusedFieldIsVisibleOnItsFill() {
        assertTrue(contrast(VaultColors.Primary, VaultColors.SurfaceMuted) >= 3.0)
    }
}
