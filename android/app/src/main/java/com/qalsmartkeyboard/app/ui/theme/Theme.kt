package com.qalsmartkeyboard.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Material 3 roles from the design tokens (docs/specs/design-tokens-2026-12.md).
 *
 * secondary and tertiary stay in the violet family: secondary is the accent text tone (accent/on-soft), tertiary is
 * the AI gradient start; both use accent/soft as their container.
 */
internal fun zekeyLightColorScheme(z: ZekeyColors = LightZekeyColors): ColorScheme = lightColorScheme(
    primary = z.accent,
    onPrimary = z.textOnAccent,
    primaryContainer = z.accentSoft,
    onPrimaryContainer = z.accentOnSoft,
    inversePrimary = DarkZekeyColors.accent,
    secondary = z.accentOnSoft,
    onSecondary = z.textOnAccent,
    secondaryContainer = z.accentSoft,
    onSecondaryContainer = z.accentOnSoft,
    tertiary = z.aiStart,
    onTertiary = z.textOnAccent,
    tertiaryContainer = z.accentSoft,
    onTertiaryContainer = z.accentOnSoft,
    background = Color(0xFFFAFAFC),
    onBackground = z.textPrimary,
    surface = Color(0xFFFFFFFF),
    onSurface = z.textPrimary,
    surfaceVariant = z.surfaceMuted,
    onSurfaceVariant = z.textSecondary,
    surfaceTint = z.accent,
    inverseSurface = z.surfaceInverse,
    inverseOnSurface = z.textInverse,
    error = z.danger,
    onError = z.textOnAccent,
    errorContainer = z.dangerSoft,
    onErrorContainer = z.textPrimary,
    outline = z.borderDefault,
    outlineVariant = z.borderSubtle,
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = z.surfaceMuted,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = z.surfaceMuted,
    surfaceContainerHighest = z.surfaceMuted,
)

internal fun zekeyDarkColorScheme(z: ZekeyColors = DarkZekeyColors): ColorScheme = darkColorScheme(
    primary = z.accent,
    onPrimary = z.textOnAccent,
    primaryContainer = z.accentSoft,
    onPrimaryContainer = z.accentOnSoft,
    inversePrimary = LightZekeyColors.accent,
    secondary = z.accentOnSoft,
    onSecondary = z.textInverse,
    secondaryContainer = z.accentSoft,
    onSecondaryContainer = z.accentOnSoft,
    tertiary = z.aiStart,
    onTertiary = z.textOnAccent,
    tertiaryContainer = z.accentSoft,
    onTertiaryContainer = z.accentOnSoft,
    background = Color(0xFF111115),
    onBackground = z.textPrimary,
    surface = Color(0xFF1A1A20),
    onSurface = z.textPrimary,
    surfaceVariant = z.surfaceMuted,
    onSurfaceVariant = z.textSecondary,
    surfaceTint = z.accent,
    inverseSurface = z.surfaceInverse,
    inverseOnSurface = z.textInverse,
    error = z.danger,
    onError = z.textOnAccent,
    errorContainer = z.dangerSoft,
    onErrorContainer = z.textPrimary,
    outline = z.borderDefault,
    outlineVariant = z.borderSubtle,
    scrim = Color.Black,
    surfaceBright = z.surfaceRaised,
    surfaceDim = Color(0xFF111115),
    surfaceContainerLowest = Color(0xFF111115),
    surfaceContainerLow = Color(0xFF1A1A20),
    surfaceContainer = Color(0xFF1A1A20),
    surfaceContainerHigh = z.surfaceRaised,
    surfaceContainerHighest = z.surfaceMuted,
)

/** Tokens without a Material 3 role. Defaults to the light set outside [QalSmartKeyboardTheme]. */
val LocalZekeyColors = staticCompositionLocalOf { LightZekeyColors }

object ZekeyTheme {
    val colors: ZekeyColors
        @Composable @ReadOnlyComposable get() = LocalZekeyColors.current
}

/**
 * The companion app theme. [dynamicColor] is accepted for source compatibility and ignored: the brand accent is
 * always violet (ADR 0053).
 */
@Composable
fun QalSmartKeyboardTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    @Suppress("UNUSED_PARAMETER") dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val zekeyColors = if (darkTheme) DarkZekeyColors else LightZekeyColors
    val colorScheme = if (darkTheme) zekeyDarkColorScheme() else zekeyLightColorScheme()

    CompositionLocalProvider(LocalZekeyColors provides zekeyColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = ZekeyShapes,
            content = content
        )
    }
}
