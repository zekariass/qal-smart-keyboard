package com.qalsmartkeyboard.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/*
 * Colour tokens for the companion app. Source of truth: docs/specs/design-tokens-2026-12.md (Figma "Theme"
 * collection, Light / Dark). Material 3 roles are filled from these in Theme.kt; the tokens Material has no
 * role for live in [ZekeyColors].
 */

// Surfaces
private val SurfaceAppLight = Color(0xFFFAFAFC)
private val SurfaceAppDark = Color(0xFF111115)
private val SurfaceDefaultLight = Color(0xFFFFFFFF)
private val SurfaceDefaultDark = Color(0xFF1A1A20)
private val SurfaceRaisedLight = Color(0xFFFFFFFF)
private val SurfaceRaisedDark = Color(0xFF222229)
private val SurfaceMutedLight = Color(0xFFF4F4F8)
private val SurfaceMutedDark = Color(0xFF222229)
private val SurfaceInverseLight = Color(0xFF1A1A20)
private val SurfaceInverseDark = Color(0xFFF4F4F8)

// Borders
private val BorderSubtleLight = Color(0xFFEBEBF1)
private val BorderSubtleDark = Color(0xFF2C2D37)
private val BorderDefaultLight = Color(0xFFD4D6E0)
private val BorderDefaultDark = Color(0xFF3B3C48)

// Text
private val TextPrimaryLight = Color(0xFF1A1A20)
private val TextPrimaryDark = Color(0xFFF4F4F8)
private val TextSecondaryLight = Color(0xFF5B5D6D)
private val TextSecondaryDark = Color(0xFF9A9CAD)
private val TextTertiaryLight = Color(0xFF9A9CAD)
private val TextTertiaryDark = Color(0xFF7B7D8E)
private val TextInverseLight = Color(0xFFFFFFFF)
private val TextInverseDark = Color(0xFF1A1A20)
private val TextOnAccent = Color(0xFFFFFFFF)

// Icons
private val IconDefaultLight = Color(0xFF41424F)
private val IconDefaultDark = Color(0xFFE1E2EA)
private val IconMutedLight = Color(0xFF7B7D8E)
private val IconMutedDark = Color(0xFF9A9CAD)

// Accent
private val AccentDefaultLight = Color(0xFF6B3FE6)
private val AccentDefaultDark = Color(0xFF7F56F5)
private val AccentPressedLight = Color(0xFF5A2FCC)
private val AccentPressedDark = Color(0xFF6B3FE6)
private val AccentSoftLight = Color(0xFFF5F1FF)
private val AccentSoftDark = Color(0xFF2A1A5E)
private val AccentOnSoftLight = Color(0xFF5A2FCC)
private val AccentOnSoftDark = Color(0xFFD6C7FF)

// AI gradient
private val AiStartLight = Color(0xFF7F56F5)
private val AiStartDark = Color(0xFF9C78FF)
private val AiEnd = Color(0xFFE255C4)

// Status
private val StatusSuccess = Color(0xFF1F9D55)
private val StatusSuccessSoftLight = Color(0xFFE8F7EE)
private val StatusSuccessSoftDark = Color(0xFF0E3B24)
private val StatusWarning = Color(0xFFD98A04)
private val StatusWarningSoftLight = Color(0xFFFDF4E1)
private val StatusWarningSoftDark = Color(0xFF47320A)
private val StatusDanger = Color(0xFFE5484D)
private val StatusDangerSoftLight = Color(0xFFFDECEC)
private val StatusDangerSoftDark = Color(0xFF4A1618)
private val StatusInfo = Color(0xFF3B82F6)
private val StatusInfoSoftLight = Color(0xFFEAF2FE)
private val StatusInfoSoftDark = Color(0xFF132B52)

/**
 * The design tokens Material 3 has no colour role for (the rest are mapped in `Theme.kt`). Read them with
 * [ZekeyTheme.colors] inside `QalSmartKeyboardTheme`.
 */
@Immutable
data class ZekeyColors(
    val surfaceRaised: Color,
    val surfaceMuted: Color,
    val surfaceInverse: Color,
    val borderSubtle: Color,
    val borderDefault: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textInverse: Color,
    val textOnAccent: Color,
    val iconDefault: Color,
    val iconMuted: Color,
    val accent: Color,
    val accentPressed: Color,
    val accentSoft: Color,
    val accentOnSoft: Color,
    val aiStart: Color,
    val aiEnd: Color,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val warningSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val info: Color,
    val infoSoft: Color,
    val isDark: Boolean,
) {
    /** Horizontal ai/start to ai/end gradient: AI entry points and AI meters only. */
    val aiGradient: Brush get() = Brush.horizontalGradient(listOf(aiStart, aiEnd))
}

internal val LightZekeyColors = ZekeyColors(
    surfaceRaised = SurfaceRaisedLight,
    surfaceMuted = SurfaceMutedLight,
    surfaceInverse = SurfaceInverseLight,
    borderSubtle = BorderSubtleLight,
    borderDefault = BorderDefaultLight,
    textPrimary = TextPrimaryLight,
    textSecondary = TextSecondaryLight,
    textTertiary = TextTertiaryLight,
    textInverse = TextInverseLight,
    textOnAccent = TextOnAccent,
    iconDefault = IconDefaultLight,
    iconMuted = IconMutedLight,
    accent = AccentDefaultLight,
    accentPressed = AccentPressedLight,
    accentSoft = AccentSoftLight,
    accentOnSoft = AccentOnSoftLight,
    aiStart = AiStartLight,
    aiEnd = AiEnd,
    success = StatusSuccess,
    successSoft = StatusSuccessSoftLight,
    warning = StatusWarning,
    warningSoft = StatusWarningSoftLight,
    danger = StatusDanger,
    dangerSoft = StatusDangerSoftLight,
    info = StatusInfo,
    infoSoft = StatusInfoSoftLight,
    isDark = false,
)

internal val DarkZekeyColors = ZekeyColors(
    surfaceRaised = SurfaceRaisedDark,
    surfaceMuted = SurfaceMutedDark,
    surfaceInverse = SurfaceInverseDark,
    borderSubtle = BorderSubtleDark,
    borderDefault = BorderDefaultDark,
    textPrimary = TextPrimaryDark,
    textSecondary = TextSecondaryDark,
    textTertiary = TextTertiaryDark,
    textInverse = TextInverseDark,
    textOnAccent = TextOnAccent,
    iconDefault = IconDefaultDark,
    iconMuted = IconMutedDark,
    accent = AccentDefaultDark,
    accentPressed = AccentPressedDark,
    accentSoft = AccentSoftDark,
    accentOnSoft = AccentOnSoftDark,
    aiStart = AiStartDark,
    aiEnd = AiEnd,
    success = StatusSuccess,
    successSoft = StatusSuccessSoftDark,
    warning = StatusWarning,
    warningSoft = StatusWarningSoftDark,
    danger = StatusDanger,
    dangerSoft = StatusDangerSoftDark,
    info = StatusInfo,
    infoSoft = StatusInfoSoftDark,
    isDark = true,
)
