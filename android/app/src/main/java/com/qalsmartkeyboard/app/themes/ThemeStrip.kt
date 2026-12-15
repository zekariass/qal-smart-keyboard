package com.qalsmartkeyboard.app.themes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.settings.settingsPalette
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeCatalog

/** Every theme the settings home shows: the applied one first, then System and the catalogue themes, custom last. */
internal fun stripThemeIds(appliedId: String): List<String> {
    val applied = normalizedApplied(appliedId)
    val rest = (listOf(ThemeCatalog.SYSTEM_ID) + ThemePickerModel.themes().map { it.id } + listOf(CustomTheme.ID)).filter { it != applied }
    return listOf(applied) + rest
}

/**
 * The "Theme" section at the top of the settings home (ADR 0036): a heading with "View more", then a horizontally
 * scrolling lazy row (every theme) of miniature keyboards drawn from each theme's own tokens. The applied theme comes first and carries
 * an outline and a check. A lock marks a theme whose change still costs a plan (Premium tier) or an ad (rewarded-ad tier).
 * Tapping a theme calls [onSelect]; the host applies it, or opens the full picker on a locked one.
 */
@Composable
fun ThemeStrip(
    appliedId: String,
    access: PremiumThemeAccess,
    systemDark: Boolean,
    onSelect: (String) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    customTheme: KeyboardTheme = CustomTheme.build(CustomTheme.DEFAULT_SPEC),
) {
    val palette = settingsPalette()
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(shape)
            .background(palette.card)
            .border(1.dp, palette.border, shape),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.settings_theme_title),
                style = MaterialTheme.typography.titleSmall,
                color = palette.accent,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = onMore, colors = ButtonDefaults.textButtonColors(contentColor = palette.accent)) { Text(stringResource(R.string.settings_theme_more)) }
        }
        val ids = stripThemeIds(appliedId)
        val listState = rememberLazyListState()
        // The applied theme is first; bring the row back to it when the choice changes.
        LaunchedEffect(appliedId) { listState.scrollToItem(0) }
        LazyRow(
            Modifier.fillMaxWidth().selectableGroup().testTag(THEME_STRIP_TAG),
            state = listState,
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 3.dp, bottom = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(ids, key = { it }) { id -> ThemeTile(id, appliedId, access, systemDark, onSelect, customTheme) }
        }
    }
}

@Composable
private fun ThemeTile(id: String, appliedId: String, access: PremiumThemeAccess, systemDark: Boolean, onSelect: (String) -> Unit, customTheme: KeyboardTheme) {
    val theme = ThemePickerModel.previewTheme(id, systemDark, customTheme)
    val system = id == ThemeCatalog.SYSTEM_ID
    val name = if (system) stringResource(R.string.themes_system) else themeName(theme)
    val selected = id == normalizedApplied(appliedId)
    val premiumLocked = ThemePickerModel.isPremiumLocked(id, access)
    val adGated = ThemePickerModel.isAdGated(id, access)
    // A lock marks the next change (a plan or an ad), so the applied theme, which is already on, carries none.
    val locked = !selected && (premiumLocked || adGated)
    val description = buildString {
        append(name)
        if (locked) append(", ").append(stringResource(if (premiumLocked) R.string.themes_premium_locked else R.string.themes_rewarded_locked))
        if (selected) append(", ").append(stringResource(R.string.settings_theme_selected))
    }
    val shape = RoundedCornerShape(10.dp)
    val colors = MaterialTheme.colorScheme
    val palette = settingsPalette()
    Column(
        Modifier.width(TILE_WIDTH)
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(id) })
            .semantics { contentDescription = description }
            .padding(2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            KeyboardThemePreview(
                theme,
                Modifier.fillMaxWidth().clip(shape).border(if (selected) 2.dp else 1.dp, if (selected) palette.accent else palette.border, shape),
                showStrip = false,
            )
            if (selected) {
                Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).background(palette.accentStrong, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_settings_check), contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) palette.accent else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics { }, // the tile's description says it
            )
            if (locked) LockIcon(colors.onSurfaceVariant, size = 12.dp)
        }
    }
}

/** Test tag of the lazy row, for scrolling to a tile that is not composed yet. */
const val THEME_STRIP_TAG = "themeStrip"

private val TILE_WIDTH = 112.dp
