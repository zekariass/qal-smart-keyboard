package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing

/**
 * Every shared component in light and dark (the bottom sheet is modal and has no static preview; open it from a screen
 * preview or on a device). Sample copy is English text, not string resources, because these are design previews.
 */
@Composable
private fun ComponentGallery(dark: Boolean) {
    QalSmartKeyboardTheme(darkTheme = dark) {
        Column(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(bottom = ZekeySpacing.s16),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16),
        ) {
            ZekeyAppBar(title = "Settings", onBack = {}, actions = listOf(ZekeyAppBarAction(ZekeyIcons.Check.painter(), "Done") {}))
            ZekeyAppBar(title = "Keyboard", large = true, onBack = {})
            Column(Modifier.padding(horizontal = ZekeySpacing.s16), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16)) {
                var toggled by remember { mutableStateOf(true) }
                GroupedCard(header = "General") {
                    ListRow("Languages", subtitle = "Amharic, English", leadingIcon = ZekeyIcons.Check.painter(), trailing = ListRowTrailing.Chevron, onClick = {}, showDivider = true)
                    ListRow("Key sound", trailing = ListRowTrailing.Toggle(toggled) { toggled = it }, showDivider = true)
                    ListRow("Number style", trailing = ListRowTrailing.Value("Western"), onClick = {}, showDivider = true)
                    ListRow("About")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                    ZekeyButton("Primary", {})
                    ZekeyButton("Secondary", {}, variant = ZekeyButtonVariant.Secondary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                    ZekeyButton("Tonal", {}, variant = ZekeyButtonVariant.Tonal, size = ZekeyButtonSize.S, leadingIcon = ZekeyIcons.Check.painter())
                    ZekeyButton("Ghost", {}, variant = ZekeyButtonVariant.Ghost, size = ZekeyButtonSize.S)
                    ZekeyButton("Loading", {}, loading = true)
                    ZekeyButton("Off", {}, enabled = false)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                    ZekeyChip("All", selected = true, onClick = {})
                    ZekeyChip("Light", selected = false, onClick = {})
                    ZekeyChip("Gradient", selected = false, onClick = {}, pro = true)
                }
                var segment by remember { mutableIntStateOf(0) }
                SegmentedControl(listOf("Western", "Ethiopic"), segment, { segment = it })
                var slider by remember { mutableFloatStateOf(0.4f) }
                SliderCard("Key height", "40%", slider, { slider = it }, helper = "Taller keys are easier to hit.")
                StatusCard(ZekeyStatus.Success, "Keyboard enabled", body = "Zekey is ready to use.")
                StatusCard(ZekeyStatus.Warning, "Microphone is off", body = "Allow it to dictate.", actionLabel = "Open settings", onAction = {})
                Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                    ZekeyBadge(ZekeyBadgeKind.Free)
                    ZekeyBadge(ZekeyBadgeKind.OneAd)
                    ZekeyBadge(ZekeyBadgeKind.InUse)
                    ZekeyBadge(ZekeyBadgeKind.Ai)
                    ZekeyBadge(ZekeyBadgeKind.Recommended)
                }
                Meter(12, 50, label = "Translations today")
                Meter(30, 50, ai = true, label = "AI credits")
                EmptyState(
                    icon = ZekeyIcons.Warning.painter(),
                    title = "No passwords yet",
                    body = "Passwords you save appear here.",
                    primaryAction = ZekeyAction("Add password") {},
                    secondaryAction = ZekeyAction("Import") {},
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Preview(name = "Components light", showBackground = true, widthDp = 360, heightDp = 1800)
@Composable
private fun ComponentsLightPreview() = ComponentGallery(dark = false)

@Preview(name = "Components dark", showBackground = true, widthDp = 360, heightDp = 1800)
@Composable
private fun ComponentsDarkPreview() = ComponentGallery(dark = true)

@Preview(name = "Components light 200%", showBackground = true, widthDp = 360, heightDp = 3200, fontScale = 2f)
@Composable
private fun ComponentsLargeFontPreview() = ComponentGallery(dark = false)
