package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * WCAG contrast of the vault's own colours, in both palettes (light and dark follow the app theme since U5.1): text pairs need
 * 4.5:1, large text, icons and the tick need 3:1. Letter icons are checked in [LetterIconsTest].
 */
class VaultContrastTest {
    private fun channel(c: Float): Double = c.toDouble().let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    private fun luminance(c: Color) = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private val palettes = mapOf("light" to VaultPalette.Light, "dark" to VaultPalette.Dark)

    private fun backgrounds(p: VaultPalette) = mapOf(
        "Background" to p.background,
        "Surface" to p.surface,
        "SurfaceMuted" to p.surfaceMuted,
        "PrimarySoft" to p.primarySoft,
        "ErrorSoft" to p.errorSoft,
        "SuccessSoft" to p.successSoft,
        "WarningSoft" to p.warningSoft,
    )

    private fun check(name: String, text: (VaultPalette) -> Color, on: List<String>, min: Double = 4.5) {
        for ((mode, p) in palettes) {
            val all = backgrounds(p)
            for (b in on) {
                val c = contrast(text(p), all.getValue(b))
                assertTrue("$mode: $name on $b is ${"%.2f".format(c)}:1, needs $min:1", c >= min)
            }
        }
    }

    private val plain = listOf("Background", "Surface", "SurfaceMuted", "PrimarySoft")

    @Test fun primaryAndSecondaryTextAreReadableOnTheBackgroundsTheyAreUsedOn() {
        check("TextPrimary", { it.textPrimary }, backgrounds(VaultPalette.Light).keys.toList())
        check("TextSecondary", { it.textSecondary }, plain + "ErrorSoft")
    }

    @Test fun theSecurityCardsBodyIsReadableOnItsTint() {
        // The card draws its second line in TextSecondary (light) or TextPrimary (dark); see SecurityCard.
        for ((mode, p) in palettes) {
            val body = if (p.isDark) p.textPrimary else p.textSecondary
            for (tint in listOf(p.successSoft, p.warningSoft)) {
                val c = contrast(body, tint)
                assertTrue("$mode: card body is ${"%.2f".format(c)}:1", c >= 4.5)
            }
        }
    }

    @Test fun theBrandColourUsedAsTextIsReadable() {
        check("PrimaryText", { it.primaryText }, plain + "ErrorSoft")
    }

    @Test fun statusColoursAreReadableAsTextOnTheirBackgrounds() {
        check("Error", { it.error }, plain + "ErrorSoft")
        check("Success", { it.success }, listOf("Background", "Surface", "SurfaceMuted", "SuccessSoft"))
        check("Amber", { it.amber }, listOf("Background", "Surface", "SurfaceMuted", "WarningSoft"))
    }

    @Test fun whiteTextOnTheAccentButtonAndTheSelectedChipIsReadable() {
        for ((mode, p) in palettes) assertTrue("$mode: white on the accent", contrast(Color.White, p.primary) >= 4.5)
    }

    @Test fun iconsInTheBrandColourHaveAtLeast3To1OnTheirTiles() {
        check("Primary icon", { it.primary }, plain + "ErrorSoft", min = 3.0)
        check("TextSecondary icon", { it.textSecondary }, plain + "ErrorSoft", min = 3.0)
        check("Star icon", { it.star }, listOf("Background", "Surface", "SurfaceMuted", "WarningSoft"), min = 3.0)
    }

    @Test fun theColourCodedDigitsAndSymbolsAreReadableAsLargeTextOnTheGeneratorCardAndStayApart() {
        check("digit", { it.digit }, listOf("Surface"), min = 3.0)
        check("symbol", { it.symbol }, listOf("Surface"), min = 3.0)
        for ((_, p) in palettes) {
            assertNotEquals(p.digit, p.symbol)
            assertNotEquals(p.digit, p.textPrimary)
            assertNotEquals(p.symbol, p.textPrimary)
        }
    }

    @Test fun theChecklistTickIsReadableOnItsGreenCircle() {
        // The tick is drawn in the surface colour.
        for ((mode, p) in palettes) assertTrue("$mode: tick", contrast(p.surface, p.success) >= 3.0)
    }

    @Test fun theBorderOfAFocusedFieldIsVisibleOnItsFill() {
        for ((mode, p) in palettes) assertTrue("$mode: focused border", contrast(p.primary, p.surface) >= 3.0)
    }
}
