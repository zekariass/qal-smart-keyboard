package com.qalsmartkeyboard.app.themes

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.app.monetization.rewardStateTextRes
import com.qalsmartkeyboard.app.ui.components.ZekeyBadge
import com.qalsmartkeyboard.app.ui.components.ZekeyBadgeKind
import com.qalsmartkeyboard.app.ui.components.ZekeyBottomSheet
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.components.ZekeyIcons
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog

internal const val THEME_SHEET_WATCH_TAG = "theme_sheet_watch"
internal const val THEME_SHEET_PREMIUM_TAG = "theme_sheet_premium"
internal const val THEME_SHEET_NOT_NOW_TAG = "theme_sheet_not_now"

/** The sheet's line under the body: what the ad flow is doing or why nothing changed. */
internal class SheetStatus(@StringRes val text: Int, val isError: Boolean)

/**
 * The words for the apply flow's state: loading and verifying are plain notes; a missing ad and an ad closed early say
 * that the theme is unchanged; any other error uses the shared reward wording. Codes are never shown to people.
 */
internal fun sheetStatus(state: RewardedThemeState?): SheetStatus? {
    state ?: return null
    state.error?.let { code ->
        val text = when (code) {
            "AD_UNAVAILABLE" -> R.string.themes_sheet_no_ad
            "AD_CLOSED_EARLY" -> R.string.themes_sheet_closed_early
            else -> rewardStateTextRes(code)
        }
        return SheetStatus(text, isError = true)
    }
    state.message?.let { code ->
        return SheetStatus(if (code == "REWARDED") R.string.themes_reward_success else rewardStateTextRes(code), isError = false)
    }
    return null
}

/**
 * The apply sheet for a theme that costs an ad (Figma `31:849`): a large preview first, so nobody watches an ad for a
 * theme they would not keep; the cost said plainly; Watch ad and apply (a spinner while the ad loads or verifies),
 * Premium as the no-ads choice, and Not now. While the ad flow is busy the sheet cannot be dismissed. It never applies
 * anything: [onWatchAd] starts the ad and the host applies the theme once the backend verifies the reward.
 */
@Composable
internal fun ThemeApplySheet(
    themeId: String,
    systemDark: Boolean,
    rewardedState: RewardedThemeState?,
    onWatchAd: () -> Unit,
    onPremium: () -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = ThemePickerModel.previewTheme(themeId, systemDark)
    val name = if (themeId == ThemeCatalog.SYSTEM_ID) stringResource(R.string.themes_system) else themeName(theme)
    val busy = rewardedState?.busy == true
    val status = sheetStatus(rewardedState)
    val colors = ZekeyTheme.colors
    ZekeyBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        title = name,
        titleTrailing = { ZekeyBadge(ZekeyBadgeKind.OneAd) },
    ) {
        KeyboardThemePreview(
            theme,
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
            showStrip = false,
            description = stringResource(R.string.themes_preview_description, name),
        )
        Text(stringResource(R.string.themes_sheet_body, name), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        if (status != null) {
            Text(
                stringResource(status.text),
                style = MaterialTheme.typography.bodySmall,
                color = if (status.isError) colors.danger else colors.accentOnSoft,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
            ZekeyButton(
                text = stringResource(R.string.themes_sheet_watch),
                onClick = onWatchAd,
                modifier = Modifier.fillMaxWidth().testTag(THEME_SHEET_WATCH_TAG),
                loading = busy,
            )
            ZekeyButton(
                text = stringResource(R.string.themes_sheet_premium),
                onClick = onPremium,
                modifier = Modifier.fillMaxWidth().testTag(THEME_SHEET_PREMIUM_TAG),
                variant = ZekeyButtonVariant.Tonal,
                leadingIcon = ZekeyIcons.Crown.painter(),
                enabled = !busy,
            )
            ZekeyButton(
                text = stringResource(R.string.themes_sheet_not_now),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().testTag(THEME_SHEET_NOT_NOW_TAG),
                variant = ZekeyButtonVariant.Ghost,
                enabled = !busy,
            )
        }
    }
}
