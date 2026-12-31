package com.qalsmartkeyboard.app.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.settings.AppLanguageChoices
import com.qalsmartkeyboard.app.settings.appLanguageLabel
import com.qalsmartkeyboard.app.ui.components.ZekeyBottomSheet
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.AppLanguage
import com.qalsmartkeyboard.ime.R as ImeR

const val ONB_LANGUAGE_SWITCH_TAG = "onb_app_language"
const val ONB_HERO_TAG = "onb_hero"
const val ONB_PROMISES_TAG = "onb_promises"

/** The welcome (Figma O1): logo and app-language switch, the selam → ሰላም hero, what Zekey is, three promises. */
@Composable
internal fun WelcomeStep() {
    val colors = ZekeyTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(top = ZekeySpacing.s12),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ZekeyWordmark()
            AppLanguageSwitch()
        }
        Hero(Modifier.testTag(ONB_HERO_TAG))
        Text(
            stringResource(R.string.onb_hero_title),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
        Text(
            stringResource(R.string.onb_hero_body),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().testTag(ONB_PROMISES_TAG),
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
        ) {
            PromiseCard(ImeR.drawable.zk_ic_check, R.string.onb_promise_offline, Modifier.weight(1f))
            PromiseCard(ImeR.drawable.zk_ic_lock, R.string.onb_promise_private, Modifier.weight(1f))
            PromiseCard(ImeR.drawable.zk_ic_user, R.string.onb_promise_no_account, Modifier.weight(1f))
        }
    }
}

/** "ዘ Zekey": the mark is the Ge'ez letter on the accent tile. */
@Composable
private fun ZekeyWordmark() {
    val colors = ZekeyTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(colors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Text("ዘ", color = colors.textOnAccent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Text("Zekey", color = colors.textPrimary, style = MaterialTheme.typography.titleLarge)
    }
}

/**
 * The app-language switch (ADR 0032): a pill with the current language that opens the same choice as Settings > App
 * language. The language only changes this app and the keyboard's labels, never the typing languages.
 */
@Composable
private fun AppLanguageSwitch() {
    val colors = ZekeyTheme.colors
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    val current = AppLanguage.get(context)
    val title = stringResource(R.string.settings_app_language_title)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .testTag(ONB_LANGUAGE_SWITCH_TAG)
            .clip(CircleShape)
            .border(BorderStroke(1.dp, colors.borderDefault), CircleShape)
            .clickable(onClickLabel = title, role = Role.Button) { open = true }
            .padding(horizontal = ZekeySpacing.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
    ) {
        Icon(painterResource(ImeR.drawable.zk_ic_globe), contentDescription = null, tint = colors.iconDefault, modifier = Modifier.size(18.dp))
        Text(appLanguageLabel(current), style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
        Icon(painterResource(ImeR.drawable.zk_ic_chevron_down), contentDescription = null, tint = colors.iconMuted, modifier = Modifier.size(16.dp))
    }
    if (open) {
        ZekeyBottomSheet(
            onDismissRequest = { open = false },
            title = title,
            actions = { ZekeyButton(stringResource(R.string.onb_step_done), onClick = { open = false }) },
        ) {
            Text(stringResource(R.string.settings_app_language_body), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            AppLanguageChoices()
        }
    }
}

/** What the keyboard does, drawn rather than shown: "selam → ሰላም" over a sketch of the keyboard (decorative shapes). */
@Composable
private fun Hero(modifier: Modifier = Modifier) {
    val colors = ZekeyTheme.colors
    // A picture of Latin keys turning into Ge'ez: left to right in every UI language (ADR 0032, Arabic).
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Column(
        modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.accentSoft)
            .padding(ZekeySpacing.s16),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
            Text("selam", style = MaterialTheme.typography.titleLarge, color = colors.textSecondary)
            Icon(painterResource(ImeR.drawable.zk_ic_arrow_right), contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
            Text("ሰላም", style = MaterialTheme.typography.headlineMedium, color = colors.accentOnSoft, fontWeight = FontWeight.Bold)
        }
        KeyboardSketch()
    }
    }
}

/** Three rows of keys, only shapes and letters; hidden from TalkBack. */
@Composable
private fun KeyboardSketch() {
    val colors = ZekeyTheme.colors
    val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surface)
            .border(BorderStroke(1.dp, colors.borderSubtle), MaterialTheme.shapes.medium)
            .padding(ZekeySpacing.s8)
            .clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        rows.forEach { letters ->
            Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s4)) {
                letters.forEach { letter ->
                    Box(
                        Modifier.width(24.dp).height(30.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.surfaceMuted),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(letter.toString(), style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                    }
                }
            }
        }
        Spacer(Modifier.height(ZekeySpacing.s2))
    }
}

@Composable
private fun PromiseCard(icon: Int, text: Int, modifier: Modifier = Modifier) {
    val colors = ZekeyTheme.colors
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
    ) {
        Column(
            Modifier.padding(horizontal = ZekeySpacing.s8, vertical = ZekeySpacing.s12).semantics(mergeDescendants = true) {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
            Text(
                stringResource(text),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
