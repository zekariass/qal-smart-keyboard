package com.qalsmartkeyboard.app.themes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.monetization.rewardStateTextRes
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ai.AiGraph
import com.qalsmartkeyboard.app.monetization.MonetizationApi
import com.qalsmartkeyboard.app.monetization.RewardedThemeController
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.app.monetization.ThemeCatalogSync
import com.qalsmartkeyboard.app.settings.SettingsScaffold
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeAccessHolder
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeNames
import com.qalsmartkeyboard.ime.theme.ThemeTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether this device may use premium themes, from the injected port (the cached verified entitlement token). The
 * port may open Keystore-backed files the first time, so it is built off the main thread; until then (and without
 * a port) the answer is "check needed". A Premium account applies every theme directly: no ad, no plans prompt.
 */
@Composable
fun rememberPremiumThemeAccess(): State<PremiumThemeAccess> {
    val state = remember { mutableStateOf(PremiumThemeAccess.NEEDS_CHECK) }
    val context = LocalContext.current
    DisposableEffect(context) {
        var handle: AutoCloseable? = null
        var closed = false
        val thread = Thread({
            val port = try { ThemeAccessHolder.create() } catch (_: Exception) { null }
            if (port != null && !closed) {
                state.value = port.premium
                handle = port.addListener { state.value = port.premium }
            } else if (!closed) {
                state.value = PremiumThemeAccess.NOT_ON_PLAN
            }
        }, "qal-theme-access-ui")
        thread.start()
        onDispose {
            closed = true
            handle?.close()
        }
    }
    return state
}

/**
 * The theme picker host: remembers the preview across rotation, stores the choice, plays the rewarded ad for a
 * rewarded-ad theme and opens the plans ([onUnlock]) for a Premium-tier theme.
 */
@Composable
fun ThemesHost(
    appliedId: String,
    store: ThemeStore,
    systemDark: Boolean,
    onUnlock: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A theme to open in the large preview (a locked Premium or rewarded-ad theme tapped on the settings home). */
    initialPreview: String? = null,
    /** The stored custom-theme spec (the `customTheme` setting); empty before the first customization. */
    customSpec: String = "",
    customStore: CustomThemeStore? = null,
    accessOverride: PremiumThemeAccess? = null,
) {
    val rememberedAccess by rememberPremiumThemeAccess()
    val access = accessOverride ?: rememberedAccess
    val model = rememberSaveable(saver = Saver<ThemePickerModel, String>(save = { it.previewId ?: "" }, restore = { ThemePickerModel(store, it.ifEmpty { null }) })) {
        ThemePickerModel(store, initialPreview)
    }
    val scope = rememberCoroutineScope()
    val localContext = LocalContext.current
    val appContext = localContext.applicationContext
    var rewardController by remember { mutableStateOf<RewardedThemeController?>(null) }

    LaunchedEffect(appContext) {
        val created = withContext(Dispatchers.IO) {
            runCatching {
                val graph = AiGraph.get(appContext)
                val api = MonetizationApi(appContext)
                val sync = ThemeCatalogSync(appContext, api, graph.rewardedThemeStore)
                sync.loadCached()
                Pair(sync, RewardedThemeController(appContext, scope, api, graph.rewardedThemeStore))
            }.getOrNull()
        } ?: return@LaunchedEffect
        val (sync, controller) = created
        // What the device already knows is usable at once; the network only improves it.
        rewardController = controller
        sync.refresh()
    }

    val rewardState = rewardController?.state
    val customTheme = remember(customSpec) { CustomTheme.build(CustomTheme.parse(customSpec) ?: CustomTheme.DEFAULT_SPEC) }
    var editingCustom by rememberSaveable { mutableStateOf(false) }
    // Why the editor's Apply did nothing (the ad is known to be off); cleared when the editor closes.
    var editorNote by remember { mutableStateOf<Int?>(null) }
    // The custom theme applies through the editor, which writes the spec; the reward only unlocks the write.
    var pendingCustomSpec by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(rewardState?.unlockedThemeId) {
        val unlocked = rewardState?.unlockedThemeId ?: return@LaunchedEffect
        val pending = pendingCustomSpec
        if (unlocked == CustomTheme.ID && pending != null) {
            withContext(Dispatchers.IO) { customStore?.save(pending) }
            pendingCustomSpec = null
            editingCustom = false
        } else {
            val result = withContext(Dispatchers.Default) { model.apply(unlocked, access, rewarded = true) }
            if (result == ApplyResult.APPLIED) model.closePreview()
        }
    }

    if (editingCustom) {
        BackHandler { editingCustom = false }
        CustomThemeEditor(
            initialSpec = CustomTheme.parse(customSpec) ?: CustomTheme.DEFAULT_SPEC,
            onApply = { spec ->
                val encoded = spec.encode()
                editorNote = null
                // Saving is priced like any change of theme (the custom design's tier: a rewarded ad unless the
                // backend says otherwise) when it changes what the keyboard draws: a new design, or custom was
                // not the applied theme. Re-applying the identical design changes nothing, so it stays free.
                val changesLook = appliedId != CustomTheme.ID || customSpec != encoded
                when (ThemePickerModel.customApplyAction(access, changesLook)) {
                    CustomApply.SAVE -> {
                        scope.launch {
                            withContext(Dispatchers.IO) { customStore?.save(encoded) }
                            editingCustom = false
                        }
                    }
                    CustomApply.UNLOCK -> {
                        onUnlock()
                    }
                    CustomApply.AD_UNAVAILABLE -> {
                        editorNote = R.string.rewarded_state_unavailable
                    }
                    CustomApply.WATCH_AD -> {
                        pendingCustomSpec = encoded
                        (localContext as? Activity)?.let { activity -> rewardController?.show(activity, CustomTheme.ID) }
                    }
                }
            },
            onBack = { editingCustom = false; editorNote = null },
            modifier = modifier,
            applyBusy = rewardState?.busy == true,
            applyNote = editorNote ?: rewardState?.error?.let(::rewardStateTextRes),
        )
        return
    }

    ThemesScreen(
        appliedId = appliedId,
        previewId = model.previewId,
        access = access,
        systemDark = systemDark,
        onPreview = model::showPreview,
        onClosePreview = model::closePreview,
        onApply = { id -> scope.launch { withContext(Dispatchers.Default) { model.apply(id, access) } } },
        onUnlock = onUnlock,
        onBack = onBack,
        modifier = modifier,
        rewardedState = rewardState,
        onWatchAd = { id -> (localContext as? Activity)?.let { activity -> rewardController?.show(activity, id) } },
        customTheme = customTheme,
        onEditCustom = { editingCustom = true },
    )
}

/**
 * The picker: a gallery of preview cards grouped Light, Dark, Gradient and Custom, a large preview with Apply, the
 * rewarded ad (rewarded-ad themes) or "Unlock with Premium" ([onUnlock], Premium-tier themes). The system Back (and
 * the bar's arrow) closes the preview first, then the picker.
 */
@Composable
fun ThemesScreen(
    appliedId: String,
    previewId: String?,
    access: PremiumThemeAccess,
    systemDark: Boolean,
    onPreview: (String) -> Unit,
    onClosePreview: () -> Unit,
    onApply: (String) -> Unit,
    onUnlock: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    rewardedState: RewardedThemeState? = null,
    onWatchAd: (String) -> Unit = {},
    customTheme: KeyboardTheme = CustomTheme.build(CustomTheme.DEFAULT_SPEC),
    onEditCustom: () -> Unit = {},
) {
    BackHandler { if (previewId != null) onClosePreview() else onBack() }
    if (previewId != null) {
        ThemeDetail(previewId, appliedId, access, systemDark, onApply, onUnlock, onClosePreview, modifier, rewardedState, onWatchAd, customTheme, onEditCustom)
        return
    }
    SettingsScaffold(stringResource(R.string.themes_title), onBack, modifier) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (group in ThemeGroup.entries) {
                val ids = ThemePickerModel.idsIn(group)
                if (ids.isNotEmpty()) {
                    SectionTitle(stringResource(sectionTitle(group)))
                    CardGrid(ids) { id ->
                        // The custom card is the editor's entrance: it opens the editor, never the static preview.
                        val open: (String) -> Unit = if (id == CustomTheme.ID) ({ onEditCustom() }) else onPreview
                        ThemeCard(id, appliedId, access, systemDark, open, customTheme)
                    }
                }
            }
        }
    }
}

private fun sectionTitle(group: ThemeGroup): Int = when (group) {
    ThemeGroup.LIGHT -> R.string.themes_section_light
    ThemeGroup.DARK -> R.string.themes_section_dark
    ThemeGroup.GRADIENT -> R.string.themes_section_gradient
    ThemeGroup.CUSTOM -> R.string.themes_section_custom
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

/** Three cards per row (a gallery, as on Gboard); the last short row keeps the card width. */
@Composable
private fun CardGrid(ids: List<String>, card: @Composable (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ids.chunked(GRID_COLUMNS).forEach { rowIds ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowIds.forEach { id -> Column(Modifier.weight(1f)) { card(id) } }
                repeat(GRID_COLUMNS - rowIds.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private const val GRID_COLUMNS = 3

@Composable
private fun ThemeCard(id: String, appliedId: String, access: PremiumThemeAccess, systemDark: Boolean, onPreview: (String) -> Unit, customTheme: KeyboardTheme) {
    val theme = ThemePickerModel.previewTheme(id, systemDark, customTheme)
    val system = id == ThemeCatalog.SYSTEM_ID
    val custom = id == CustomTheme.ID
    val name = if (system) stringResource(R.string.themes_system) else themeName(theme)
    val isApplied = id == normalizedApplied(appliedId)
    val premiumTier = !system && ThemePickerModel.tierOf(id) == ThemeTier.PREMIUM
    val premiumLocked = ThemePickerModel.isPremiumLocked(id, access)
    val adGated = ThemePickerModel.isAdGated(id, access)
    val description = themeDescription(name, premiumTier, premiumLocked, adGated, isApplied)
    val shape = RoundedCornerShape(10.dp)
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = stringResource(R.string.themes_open_preview)) { onPreview(id) }
            .semantics(mergeDescendants = true) {
                contentDescription = description
            }
            .padding(2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            KeyboardThemePreview(
                theme,
                Modifier.fillMaxWidth().clip(shape).border(if (isApplied) 2.dp else 1.dp, if (isApplied) colors.primary else colors.outlineVariant, shape),
                showStrip = false,
            )
            if (isApplied) {
                Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_settings_check), contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(12.dp))
                }
            }
        }
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            color = if (isApplied) colors.primary else colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (system) Text(stringResource(R.string.themes_system_hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (custom) Text(stringResource(R.string.themes_custom_hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (premiumTier) PremiumBadge(premiumLocked)
            if (adGated) RewardedBadge()
            if (isApplied) Text(stringResource(R.string.themes_applied), style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
    }
}

/** An unknown or legacy stored id counts as "system" (the keyboard does the same). */
internal fun normalizedApplied(appliedId: String) = if (ThemePickerModel.isKnown(appliedId)) appliedId else ThemeCatalog.SYSTEM_ID

@Composable
private fun themeDescription(name: String, premium: Boolean, premiumLocked: Boolean, adGated: Boolean, applied: Boolean): String = buildString {
    append(name)
    if (premium) append(", ").append(stringResource(if (premiumLocked) R.string.themes_premium_locked else R.string.themes_premium))
    if (adGated) append(", ").append(stringResource(R.string.themes_rewarded_locked))
    if (applied) append(", ").append(stringResource(R.string.themes_applied))
}

@Composable
private fun PremiumBadge(locked: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (locked) LockIcon(MaterialTheme.colorScheme.tertiary)
        Text(stringResource(R.string.themes_badge_premium), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
    }
}

/** Shown while a change to the theme still costs an ad (never for a Premium account, which applies it directly). */
@Composable
private fun RewardedBadge() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        LockIcon(MaterialTheme.colorScheme.secondary)
        Text(stringResource(R.string.themes_badge_rewarded), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
    }
}

/** Why a Premium-tier theme is locked for this account. */
@Composable
private fun accessReason(access: PremiumThemeAccess): String = stringResource(
    when (access) {
        PremiumThemeAccess.ALLOWED -> R.string.themes_reason_allowed
        PremiumThemeAccess.SIGNED_OUT -> R.string.themes_reason_signed_out
        PremiumThemeAccess.NOT_ON_PLAN -> R.string.themes_reason_not_on_plan
        PremiumThemeAccess.NEEDS_CHECK -> R.string.themes_reason_needs_check
    },
)

@Composable
private fun ThemeDetail(
    previewId: String,
    appliedId: String,
    access: PremiumThemeAccess,
    systemDark: Boolean,
    onApply: (String) -> Unit,
    onUnlock: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
    rewardedState: RewardedThemeState?,
    onWatchAd: (String) -> Unit,
    customTheme: KeyboardTheme = CustomTheme.build(CustomTheme.DEFAULT_SPEC),
    onEditCustom: () -> Unit = {},
) {
    val theme: KeyboardTheme = ThemePickerModel.previewTheme(previewId, systemDark, customTheme)
    val system = previewId == ThemeCatalog.SYSTEM_ID
    val custom = previewId == CustomTheme.ID
    val name = if (system) stringResource(R.string.themes_system) else themeName(theme)
    val premiumTier = !system && ThemePickerModel.tierOf(previewId) == ThemeTier.PREMIUM
    val premiumLocked = ThemePickerModel.isPremiumLocked(previewId, access)
    val adGated = ThemePickerModel.isAdGated(previewId, access)
    // The backend says this theme's ad is off: say so instead of offering a button that cannot work.
    val adUnavailable = adGated && ThemePickerModel.adKnownUnavailable(previewId)
    val isApplied = previewId == normalizedApplied(appliedId)
    SettingsScaffold(name, onClose, modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (premiumTier) PremiumBadge(premiumLocked)
            if (adGated) RewardedBadge()
            if (system) Text(stringResource(R.string.themes_system_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
            KeyboardThemePreview(
                theme,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
                showStrip = true,
                description = stringResource(R.string.themes_preview_description, name),
            )
            Text(stringResource(R.string.themes_preview_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (premiumLocked) Text(accessReason(access))
            rewardedState?.message?.let {
                // The shared success text speaks of credits; here the reward is the theme.
                val res = if (it == "REWARDED") R.string.themes_reward_success else rewardStateTextRes(it)
                Text(stringResource(res), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            rewardedState?.error?.let { Text(stringResource(rewardStateTextRes(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(4.dp))
            when {
                isApplied -> Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_applied)) }
                premiumLocked -> Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_unlock)) }
                adGated -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (adUnavailable) {
                        Text(stringResource(R.string.rewarded_state_unavailable), color = MaterialTheme.colorScheme.error)
                    } else {
                        // One ad, one change: the reward verification applies the theme (see ThemesHost).
                        Button(
                            onClick = { onWatchAd(previewId) },
                            enabled = rewardedState?.busy != true,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(if (rewardedState?.busy == true) R.string.rewarded_credits_busy else R.string.themes_watch_ad_to_apply)) }
                    }
                    if (custom) OutlinedButton(onClick = onEditCustom, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_custom_edit)) }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onApply(previewId); onClose() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_apply)) }
                    if (custom) OutlinedButton(onClick = onEditCustom, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_custom_edit)) }
                }
            }
        }
    }
}

/** The theme's name in the UI language (ADR 0032). */
@Composable
internal fun themeName(theme: KeyboardTheme): String = ThemeNames.name(LocalContext.current, theme)
