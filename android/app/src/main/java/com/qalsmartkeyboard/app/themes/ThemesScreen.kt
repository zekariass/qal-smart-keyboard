package com.qalsmartkeyboard.app.themes

import android.app.Activity
import androidx.compose.ui.platform.LocalDensity
import com.qalsmartkeyboard.app.ui.components.linesFor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ai.AiGraph
import com.qalsmartkeyboard.app.monetization.MonetizationApi
import com.qalsmartkeyboard.app.monetization.RewardedThemeController
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.app.monetization.rewardStateTextRes
import com.qalsmartkeyboard.app.monetization.ThemeCatalogSync
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBar
import com.qalsmartkeyboard.app.ui.components.ZekeyBadge
import com.qalsmartkeyboard.app.ui.components.ZekeyBadgeKind
import com.qalsmartkeyboard.app.ui.components.ZekeyChip
import com.qalsmartkeyboard.app.ui.components.ZekeyIcons
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.theme.CustomTheme
import com.qalsmartkeyboard.ime.theme.CustomThemeSpec
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeAccessHolder
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether this device may use premium themes, from the injected port (the cached verified entitlement token). The
 * port may open Keystore-backed files the first time, so it is built off the main thread; until then (and without
 * a port) the answer is "check needed". Premium never watches ads: it is the ad bypass, not a per-theme key.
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
 * The Themes tab's host: remembers the open apply sheet across rotation, stores the choice, plays the rewarded ad.
 * A free theme (or any theme for Premium) is applied at once; every other theme opens the sheet and is applied only
 * when the rewarded session verifies, by [ThemeRewardHolder], which outlives this screen: a reward verified after the
 * person left the tab or rotated the phone is still applied once, and this screen then follows its outcome.
 */
@Composable
fun ThemesHost(
    appliedId: String,
    store: ThemeStore,
    systemDark: Boolean,
    /** The bar's back arrow; null on the tab root, which has none. */
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** A theme whose apply sheet opens at once (an ad-gated theme tapped on the settings home). */
    initialPreview: String? = null,
    /** The stored custom-theme spec (the `customTheme` setting); empty before the first customization. */
    customSpec: String = "",
    customStore: CustomThemeStore? = null,
    accessOverride: PremiumThemeAccess? = null,
    /** The sheet's Premium option: opens the plans screen. */
    onPremium: () -> Unit = {},
    /** Where the ad flow and the theme it pays for live: the process-wide holder, so a reward survives leaving this screen. */
    rewards: ThemeRewardHolder = ThemeRewardHolder.shared,
    /** Builds the ad flow and refreshes the catalogue from the server; tests turn it off and attach a fake flow. */
    connect: Boolean = true,
    /** The custom theme's picture folders; null: the app's. */
    photos: CustomThemePhotoFiles? = null,
) {
    val rememberedAccess by rememberPremiumThemeAccess()
    val access = accessOverride ?: rememberedAccess
    val model = rememberSaveable(saver = Saver<ThemePickerModel, String>(save = { it.previewId ?: "" }, restore = { ThemePickerModel(store, it.ifEmpty { null }) })) {
        ThemePickerModel(store, initialPreview)
    }
    val scope = rememberCoroutineScope()
    val localContext = LocalContext.current
    val appContext = localContext.applicationContext

    if (connect) {
        LaunchedEffect(appContext) {
            val sync = withContext(Dispatchers.IO) {
                runCatching {
                    val graph = AiGraph.get(appContext)
                    val api = MonetizationApi(appContext)
                    // The ad flow belongs to the holder (built once per process), so a reward verified after this screen
                    // is gone still applies; the catalogue sync is this screen's.
                    rewards.ensureFlow { holderScope, onVerified ->
                        RewardedThemeController(appContext, holderScope, api, graph.rewardedThemeStore, onVerified)
                    }
                    ThemeCatalogSync(appContext, api, graph.rewardedThemeStore).also { it.loadCached() }
                }.getOrNull()
            } ?: return@LaunchedEffect
            // What the device already knows is usable at once; the network only improves it.
            sync.refresh()
        }
    }

    val rewardState = rewards.state
    val rewardBusy = rewards.busy
    val customTheme = remember(customSpec) { CustomTheme.build(CustomTheme.parse(customSpec) ?: CustomTheme.DEFAULT_SPEC) }
    var editingCustom by rememberSaveable { mutableStateOf(false) }
    val photoFiles = remember(appContext) { photos ?: CustomThemePhotoFiles.of(appContext) }
    var customError by rememberSaveable { mutableStateOf<Int?>(null) }
    val saver = remember(photoFiles, customStore) { CustomThemeSaver(photoFiles, customStore) }
    // Writes the design (photo first, then the spec); a missing photo is said in words and nothing is stored.
    suspend fun saveCustom(encoded: String) {
        if (saver.save(encoded)) {
            customError = null
            editingCustom = false
        } else {
            customError = R.string.custom_photo_missing
        }
    }
    // A verified reward is applied by the holder, also while this screen is gone; here the screen only follows it: the
    // sheet or the editor of what was paid for closes, or says why the design could not be stored (the reward is kept).
    val outcome = rewards.outcome
    LaunchedEffect(outcome) {
        when (outcome) {
            null -> return@LaunchedEffect
            is ThemeRewardOutcome.Applied -> {
                if (outcome.themeId == CustomTheme.ID) {
                    customError = null
                    editingCustom = false
                } else if (model.previewId == outcome.themeId) {
                    model.closePreview()
                }
            }
            is ThemeRewardOutcome.NotApplied -> if (outcome.themeId == CustomTheme.ID) customError = R.string.rr_custom_photo_missing_reward_kept
        }
        rewards.consumeOutcome()
    }
    // The sheet exists only for a theme that costs an ad now: once Premium is confirmed it has nothing to offer.
    val sheetId = model.previewId
    LaunchedEffect(sheetId, access) {
        if (sheetId != null && (sheetId == CustomTheme.ID || !ThemePickerModel.isAdGated(sheetId, access))) model.closePreview()
    }

    if (editingCustom) {
        BackHandler { editingCustom = false }
        // Saving costs an ad when it changes what the keyboard draws: a new design, or custom was not the applied theme.
        // Re-applying the identical design changes nothing, so it stays free; Premium never watches ads. A verified reward
        // whose design could not be stored pays for the next one.
        val costsAd = { spec: CustomThemeSpec ->
            CustomThemeSaver.costsAd(access, appliedId, customSpec, spec) && !rewards.hasUnusedReward(CustomTheme.ID)
        }
        CustomThemeEditor(
            initialSpec = CustomTheme.parse(customSpec) ?: CustomTheme.DEFAULT_SPEC,
            onApply = { spec ->
                val encoded = spec.encode()
                customError = null
                if (!CustomThemeSaver.costsAd(access, appliedId, customSpec, spec)) {
                    scope.launch { saveCustom(encoded) }
                } else {
                    rewards.start(localContext as? Activity, ThemeRewardTarget.Custom(encoded, saver))
                }
            },
            onBack = {
                editingCustom = false
                // The picture being paid for stays until its reward is verified (or the next ad replaces it).
                if (!rewardBusy) photoFiles.discardDrafts(keep = rewards.pendingPhotoId)
            },
            modifier = modifier,
            applyBusy = rewardBusy,
            status = customError?.let { SheetStatus(it, isError = true) } ?: sheetStatus(rewardState),
            costsAd = costsAd,
            photos = photoFiles,
            keepPhotoId = rewards.pendingPhotoId,
        )
        return
    }

    ThemesScreen(
        appliedId = appliedId,
        previewId = model.previewId,
        access = access,
        systemDark = systemDark,
        onPreview = { id ->
            rewards.resetMessage()
            model.showPreview(id)
        },
        onClosePreview = {
            model.closePreview()
            rewards.resetMessage()
        },
        onApply = { id -> scope.launch { withContext(Dispatchers.Default) { model.apply(id, access) } } },
        onBack = onBack,
        modifier = modifier,
        rewardedState = rewardState?.let { if (rewardBusy && !it.busy) it.copy(busy = true) else it },
        onWatchAd = { id -> rewards.start(localContext as? Activity, ThemeRewardTarget.Gallery(id, store)) },
        onPremium = onPremium,
        customTheme = customTheme,
        onEditCustom = { editingCustom = true },
    )
}

/** Test tags of the gallery. */
internal const val THEMES_CUSTOM_ENTRY_TAG = "themes_custom_entry"
internal fun themeFilterTag(filter: ThemeFilter) = "themes_filter_${filter.name.lowercase()}"
internal fun themeTileTag(id: String) = "themes_tile_$id"

/**
 * The Themes tab (U4.1, Figma `31:330`): the custom-theme entry on top, the filter chips, the rule in one sentence
 * (hidden for Premium) and a gallery of tiles, each a miniature of the keyboard in that theme with its cost label.
 *
 * Tapping a tile applies a free theme (or any theme, for Premium) at once through [onApply]; a theme that costs an ad
 * opens the apply sheet ([ThemeApplySheet], Figma `31:849`) through [onPreview]. The sheet shows while [previewId] is
 * an ad-gated theme and [onClosePreview] closes it. The screen never applies an ad-gated theme itself: [onWatchAd]
 * only starts the ad, and the host applies when the backend verifies the reward.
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
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    rewardedState: RewardedThemeState? = null,
    onWatchAd: (String) -> Unit = {},
    onPremium: () -> Unit = {},
    customTheme: KeyboardTheme = CustomTheme.build(CustomTheme.DEFAULT_SPEC),
    onEditCustom: () -> Unit = {},
) {
    var filterName by rememberSaveable { mutableStateOf(ThemeFilter.ALL.name) }
    val filter = ThemeFilter.entries.firstOrNull { it.name == filterName } ?: ThemeFilter.ALL
    val applied = normalizedApplied(appliedId)
    val ids = remember(filter) { ThemePickerModel.filteredIds(filter) }
    val premium = access == PremiumThemeAccess.ALLOWED

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        ZekeyAppBar(title = stringResource(R.string.nav_themes), onBack = onBack)
        LazyVerticalGrid(
            columns = ThemeGridCells,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ZekeySpacing.s16, end = ZekeySpacing.s16, top = ZekeySpacing.s4, bottom = ZekeySpacing.s16),
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                CustomEntry(customTheme, label = if (applied == CustomTheme.ID) null else ThemePickerModel.labelFor(CustomTheme.ID, access), inUse = applied == CustomTheme.ID, onClick = onEditCustom)
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
                    ThemeFilter.entries.forEach { f ->
                        ZekeyChip(
                            text = stringResource(filterLabel(f)),
                            selected = f == filter,
                            onClick = { filterName = f.name },
                            modifier = Modifier.testTag(themeFilterTag(f)),
                        )
                    }
                }
            }
            if (!premium) {
                item(span = { GridItemSpan(maxLineSpan) }) { RuleNote() }
            }
            items(ids, key = { it }) { id ->
                ThemeTile(
                    id = id,
                    applied = applied,
                    access = access,
                    systemDark = systemDark,
                    onClick = {
                        when {
                            // The theme in use: nothing changes, so nothing is asked (no ad, no sheet).
                            id == applied -> Unit
                            ThemePickerModel.isAdGated(id, access) -> onPreview(id)
                            else -> onApply(id)
                        }
                    },
                )
            }
        }
    }

    if (previewId != null && previewId != CustomTheme.ID && ThemePickerModel.isAdGated(previewId, access)) {
        ThemeApplySheet(
            themeId = previewId,
            systemDark = systemDark,
            rewardedState = rewardedState,
            onWatchAd = { onWatchAd(previewId) },
            onPremium = {
                onClosePreview()
                onPremium()
            },
            onDismiss = onClosePreview,
        )
    }
}

/** Three columns on a phone (the frame); on wider windows (tablets, U5.6) one column per [GRID_CELL_MIN], at most six. */
internal fun themeGridColumns(availableWidth: Dp): Int = (availableWidth / GRID_CELL_MIN).toInt().coerceIn(GRID_COLUMNS, GRID_COLUMNS_MAX)

private val ThemeGridCells = object : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val count = themeGridColumns(availableSize.toDp())
        val cell = (availableSize - spacing * (count - 1)) / count
        val extra = (availableSize - spacing * (count - 1)) - cell * count
        return List(count) { i -> if (i < extra) cell + 1 else cell }
    }
}

private const val GRID_COLUMNS = 3
private const val GRID_COLUMNS_MAX = 6
private val GRID_CELL_MIN = 200.dp

private fun filterLabel(filter: ThemeFilter): Int = when (filter) {
    ThemeFilter.ALL -> R.string.themes_filter_all
    ThemeFilter.LIGHT -> R.string.themes_filter_light
    ThemeFilter.DARK -> R.string.themes_filter_dark
    ThemeFilter.GRADIENT -> R.string.themes_filter_gradient
    ThemeFilter.ETHIOPIAN -> R.string.themes_filter_ethiopian
}

/** The cost label as a badge: Free or "1 ad"; nothing for Premium. */
@Composable
private fun CostBadge(label: ThemeLabel) {
    when (label) {
        ThemeLabel.FREE -> ZekeyBadge(ZekeyBadgeKind.Free)
        ThemeLabel.ONE_AD -> ZekeyBadge(ZekeyBadgeKind.OneAd)
        ThemeLabel.NONE -> Unit
    }
}

/** "Make your own" (Figma `31:330`): the custom theme as its own entry; it opens the editor, which saves with one ad. */
@Composable
private fun CustomEntry(customTheme: KeyboardTheme, label: ThemeLabel?, inUse: Boolean, onClick: () -> Unit) {
    val colors = ZekeyTheme.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(THEMES_CUSTOM_ENTRY_TAG)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(BorderStroke(1.dp, colors.borderSubtle), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(ZekeySpacing.s12),
        horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyboardThemePreview(customTheme, Modifier.width(64.dp).clip(RoundedCornerShape(8.dp)), showStrip = false)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.themes_custom_entry_title), style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(stringResource(R.string.themes_custom_entry_summary), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        if (inUse) ZekeyBadge(ZekeyBadgeKind.InUse) else label?.let { CostBadge(it) }
        Icon(ZekeyIcons.Chevron.painter(), contentDescription = null, tint = colors.iconMuted, modifier = Modifier.size(20.dp))
    }
}

/** The rule, once, in one sentence, above the gallery. */
@Composable
private fun RuleNote() {
    val colors = ZekeyTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceMuted).padding(ZekeySpacing.s12),
        horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 1.dp).size(18.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).border(1.5.dp, colors.iconMuted, CircleShape), contentAlignment = Alignment.Center) {
            Text("i", style = MaterialTheme.typography.labelSmall, color = colors.iconMuted)
        }
        Text(stringResource(R.string.themes_rule_note), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

/** One gallery tile: the keyboard in that theme, its name and its cost label ("In use" replaces it on the applied one). */
@Composable
private fun ThemeTile(id: String, applied: String, access: PremiumThemeAccess, systemDark: Boolean, onClick: () -> Unit) {
    val theme = ThemePickerModel.previewTheme(id, systemDark)
    val name = if (id == ThemeCatalog.SYSTEM_ID) stringResource(R.string.themes_system) else themeName(theme)
    val isApplied = id == applied
    val colors = ZekeyTheme.colors
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .testTag(themeTileTag(id))
            .clip(RoundedCornerShape(16.dp))
            .semantics(mergeDescendants = true) { selected = isApplied }
            .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4),
    ) {
        KeyboardThemePreview(
            theme,
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .border(if (isApplied) 2.dp else 1.dp, if (isApplied) colors.accent else colors.borderSubtle, shape),
            showStrip = false,
        )
        Text(name, style = MaterialTheme.typography.labelLarge, color = if (isApplied) colors.accentOnSoft else colors.textPrimary, maxLines = linesFor(2), overflow = TextOverflow.Ellipsis)
        Box(Modifier.heightIn(min = 22.dp)) {
            if (isApplied) ZekeyBadge(ZekeyBadgeKind.InUse) else CostBadge(ThemePickerModel.labelFor(id, access))
        }
    }
}

/** An unknown or legacy stored id counts as "system" (the keyboard does the same). */
internal fun normalizedApplied(appliedId: String) = if (ThemePickerModel.isKnown(appliedId)) appliedId else ThemeCatalog.SYSTEM_ID

/** The theme's name in the UI language (ADR 0032). */
@Composable
internal fun themeName(theme: KeyboardTheme): String = ThemeNames.name(LocalContext.current, theme)
