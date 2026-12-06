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
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.res.pluralStringResource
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
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeAccess
import com.qalsmartkeyboard.ime.theme.ThemeAccessHolder
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.theme.ThemeNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether this device may use premium themes, from the injected port (the cached verified entitlement token). The
 * port may open Keystore-backed files the first time, so it is built off the main thread; until then (and without
 * a port) the answer is "check needed".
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

/** A rewarded theme that neither a verified reward nor (where the backend allows it) a premium plan opens. */
internal fun isRewardLocked(theme: KeyboardTheme, access: PremiumThemeAccess, rewardedAccess: (String) -> Boolean): Boolean =
    theme.isRewardedAd && !rewardedAccess(theme.id) && !(theme.premiumAccessEnabled && access == PremiumThemeAccess.ALLOWED)

/** The cached rewarded unlocks through the same port the keyboard asks; nothing is allowed until it is built. */
@Composable
fun rememberRewardedThemeAccess(): (String) -> Boolean {
    var port by remember { mutableStateOf<ThemeAccess?>(null) }
    LaunchedEffect(Unit) { port = withContext(Dispatchers.IO) { runCatching { ThemeAccessHolder.create() }.getOrNull() } }
    val current = port
    return { id -> current?.rewardedThemeAllowed(id) == true }
}

/** The theme picker host: remembers the preview across rotation, stores the choice, opens the plans. */
@Composable
fun ThemesHost(
    appliedId: String,
    store: ThemeStore,
    systemDark: Boolean,
    onUnlock: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A theme to open in the large preview (a locked premium theme tapped on the settings home). */
    initialPreview: String? = null,
) {
    val access by rememberPremiumThemeAccess()
    val model = rememberSaveable(saver = Saver<ThemePickerModel, String>(save = { it.previewId ?: "" }, restore = { ThemePickerModel(store, it.ifEmpty { null }) })) {
        ThemePickerModel(store, initialPreview)
    }
    val scope = rememberCoroutineScope()
    val localContext = LocalContext.current
    val appContext = localContext.applicationContext
    var rewardController by remember { mutableStateOf<RewardedThemeController?>(null) }
    var rewardedAccess by remember { mutableStateOf<(String) -> Boolean>({ false }) }

    LaunchedEffect(appContext) {
        val created = withContext(Dispatchers.IO) {
            runCatching {
                val graph = AiGraph.get(appContext)
                val api = MonetizationApi(appContext)
                val sync = ThemeCatalogSync(appContext, api, graph.rewardedThemeStore)
                sync.loadCached()
                Triple(sync, RewardedThemeController(appContext, scope, api, graph.rewardedThemeStore), graph.rewardedThemeStore)
            }.getOrNull()
        } ?: return@LaunchedEffect
        val (sync, controller, unlocks) = created
        // What the device already knows is usable at once; the network only improves it.
        rewardController = controller
        rewardedAccess = { id -> unlocks.isAllowed(id) }
        sync.refresh()
        rewardedAccess = { id -> unlocks.isAllowed(id) } // a new instance: the cards are drawn again
    }

    val rewardState = rewardController?.state
    LaunchedEffect(rewardState?.unlockedThemeId) {
        val unlocked = rewardState?.unlockedThemeId ?: return@LaunchedEffect
        val result = withContext(Dispatchers.Default) { model.apply(unlocked, access) }
        if (result == ApplyResult.APPLIED) model.closePreview()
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
        rewardedAccess = { id -> rewardedAccess(id) || rewardState?.unlockedThemeId == id },
        rewardedState = rewardState,
        onWatchAd = { id -> (localContext as? Activity)?.let { activity -> rewardController?.show(activity, id) } },
    )
}

/**
 * The picker: a gallery of preview cards grouped Light, Dark, Gradient and Premium, a large preview with Apply or Unlock. The system Back (and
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
    rewardedAccess: (String) -> Boolean = { false },
    rewardedState: RewardedThemeState? = null,
    onWatchAd: (String) -> Unit = {},
) {
    BackHandler { if (previewId != null) onClosePreview() else onBack() }
    if (previewId != null) {
        ThemeDetail(previewId, appliedId, access, systemDark, onApply, onUnlock, onClosePreview, modifier, rewardedAccess, rewardedState, onWatchAd)
        return
    }
    val applied = ThemePickerModel.findTheme(appliedId)
    SettingsScaffold(stringResource(R.string.themes_title), onBack, modifier) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (applied != null && applied.isPremium && access != PremiumThemeAccess.ALLOWED) {
                LockedBanner(
                    stringResource(R.string.themes_locked_title, themeName(applied)), applied.isLight, accessReason(access),
                    stringResource(R.string.themes_unlock), onUnlock,
                )
            } else if (applied != null && isRewardLocked(applied, access, rewardedAccess)) {
                // Never unlocked, or a temporary reward ran out: the keyboard fell back to Classic.
                LockedBanner(
                    stringResource(R.string.themes_rewarded_locked_title, themeName(applied)), applied.isLight,
                    stringResource(R.string.themes_rewarded_locked), stringResource(R.string.themes_watch_ad_to_unlock),
                ) { onPreview(applied.id) }
            }
            for (group in ThemeGroup.entries) {
                val ids = ThemePickerModel.idsIn(group)
                if (ids.isNotEmpty()) {
                    SectionTitle(stringResource(sectionTitle(group)))
                    CardGrid(ids) { id -> ThemeCard(id, appliedId, access, systemDark, onPreview, rewardedAccess) }
                }
            }
        }
    }
}

private fun sectionTitle(group: ThemeGroup): Int = when (group) {
    ThemeGroup.LIGHT -> R.string.themes_section_light
    ThemeGroup.DARK -> R.string.themes_section_dark
    ThemeGroup.GRADIENT -> R.string.themes_section_gradient
    ThemeGroup.PREMIUM -> R.string.themes_section_premium
    ThemeGroup.REWARDED -> R.string.themes_section_rewarded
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
private fun ThemeCard(id: String, appliedId: String, access: PremiumThemeAccess, systemDark: Boolean, onPreview: (String) -> Unit, rewardedAccess: (String) -> Boolean) {
    val theme = ThemePickerModel.previewTheme(id, systemDark)
    val system = id == ThemeCatalog.SYSTEM_ID
    val name = if (system) stringResource(R.string.themes_system) else themeName(theme)
    val premium = !system && theme.isPremium
    val rewarded = !system && theme.isRewardedAd
    val isApplied = id == normalizedApplied(appliedId)
    val rewardedOrPremiumAccess = rewardedAccess(id) || (theme.premiumAccessEnabled && access == PremiumThemeAccess.ALLOWED)
    val locked = (premium && access != PremiumThemeAccess.ALLOWED) || (rewarded && !rewardedOrPremiumAccess)
    val description = themeDescription(name, premium, rewarded, locked, isApplied)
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
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (premium || (rewarded && theme.premiumAccessEnabled)) PremiumBadge(locked)
            if (rewarded) RewardedBadge(locked)
            if (isApplied) Text(stringResource(R.string.themes_applied), style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
    }
}

/** An unknown or legacy stored id counts as "system" (the keyboard does the same). */
internal fun normalizedApplied(appliedId: String) = if (ThemePickerModel.findTheme(appliedId) != null) appliedId else ThemeCatalog.SYSTEM_ID

@Composable
private fun themeDescription(name: String, premium: Boolean, rewarded: Boolean, locked: Boolean, applied: Boolean): String = buildString {
    append(name)
    if (premium) append(", ").append(stringResource(if (locked) R.string.themes_premium_locked else R.string.themes_premium))
    if (rewarded) append(", ").append(stringResource(if (locked) R.string.themes_rewarded_locked else R.string.themes_rewarded_unlocked))
    if (applied) append(", ").append(stringResource(R.string.themes_applied))
}

@Composable
private fun PremiumBadge(locked: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (locked) LockIcon(MaterialTheme.colorScheme.tertiary)
        Text(stringResource(R.string.themes_badge_premium), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
private fun RewardedBadge(locked: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (locked) LockIcon(MaterialTheme.colorScheme.secondary)
        Text(stringResource(if (locked) R.string.themes_badge_rewarded else R.string.themes_rewarded_unlocked), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun accessReason(access: PremiumThemeAccess): String = stringResource(
    when (access) {
        PremiumThemeAccess.ALLOWED -> R.string.themes_reason_allowed
        PremiumThemeAccess.SIGNED_OUT -> R.string.themes_reason_signed_out
        PremiumThemeAccess.NOT_ON_PLAN -> R.string.themes_reason_not_on_plan
        PremiumThemeAccess.NEEDS_CHECK -> R.string.themes_reason_needs_check
    },
)

/** Tells why the chosen premium theme is not drawn: the keyboard shows Classic Light or Dark instead. */
@Composable
private fun LockedBanner(title: String, isLight: Boolean, reason: String, action: String, onAction: () -> Unit) {
    val fallback = themeName(if (isLight) ThemeCatalog.classicLight else ThemeCatalog.classicDark)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(stringResource(R.string.themes_locked_body, fallback, reason), color = MaterialTheme.colorScheme.onErrorContainer)
            OutlinedButton(onClick = onAction) { Text(action) }
        }
    }
}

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
    rewardedAccess: (String) -> Boolean,
    rewardedState: RewardedThemeState?,
    onWatchAd: (String) -> Unit,
) {
    val theme: KeyboardTheme = ThemePickerModel.previewTheme(previewId, systemDark)
    val system = previewId == ThemeCatalog.SYSTEM_ID
    val name = if (system) stringResource(R.string.themes_system) else themeName(theme)
    val premium = !system && theme.isPremium
    val rewarded = !system && theme.isRewardedAd
    val rewardedUnlocked = rewarded && rewardedAccess(previewId)
    val premiumRewardAccess = rewarded && theme.premiumAccessEnabled && access == PremiumThemeAccess.ALLOWED
    val rewardAccess = rewardedUnlocked || premiumRewardAccess
    val premiumAlternative = rewarded && theme.premiumAccessEnabled
    val locked = (premium && access != PremiumThemeAccess.ALLOWED) || (rewarded && !rewardAccess)
    val isApplied = previewId == normalizedApplied(appliedId)
    SettingsScaffold(name, onClose, modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (premium || (rewarded && theme.premiumAccessEnabled)) PremiumBadge(locked)
            if (rewarded) RewardedBadge(locked)
            if (system) Text(stringResource(R.string.themes_system_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
            KeyboardThemePreview(
                theme,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
                showStrip = true,
                description = stringResource(R.string.themes_preview_description, name),
            )
            Text(stringResource(R.string.themes_preview_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (rewarded && theme.rewardEnabled) {
                Text(
                    rewardDisclosure(theme.rewardPermanent, theme.rewardDurationSeconds),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (premiumAlternative) {
                Text(stringResource(R.string.themes_rewarded_premium_option), style = MaterialTheme.typography.bodyMedium)
            }
            if (premium && locked) Text(accessReason(access))
            rewardedState?.message?.let {
                // The shared success text speaks of credits; here the reward is the theme.
                val res = if (it == "REWARDED") R.string.themes_reward_success else rewardStateTextRes(it)
                Text(stringResource(res), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            rewardedState?.error?.let { Text(stringResource(rewardStateTextRes(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(4.dp))
            when {
                isApplied -> Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_applied)) }
                rewarded && !rewardAccess -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (theme.rewardEnabled) {
                        Button(
                            onClick = { onWatchAd(previewId) },
                            enabled = rewardedState?.busy != true,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(if (rewardedState?.busy == true) R.string.rewarded_credits_busy else R.string.themes_watch_ad_to_unlock)) }
                    }
                    if (premiumAlternative) {
                        OutlinedButton(onClick = onUnlock, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.themes_unlock))
                        }
                    }
                    if (!theme.rewardEnabled && !premiumAlternative) {
                        Text(stringResource(R.string.rewarded_state_unavailable), color = MaterialTheme.colorScheme.error)
                    }
                }
                premium && locked -> Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_unlock)) }
                else -> Button(onClick = { onApply(previewId); onClose() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.themes_apply)) }
            }
        }
    }
}

/** What watching the ad gives, with the duration in whole hours below a day and whole days from there, rounded up. */
@Composable
private fun rewardDisclosure(permanent: Boolean, seconds: Int?): String {
    if (permanent) return stringResource(R.string.themes_rewarded_disclosure_permanent)
    if (seconds == null || seconds <= 0) return stringResource(R.string.themes_rewarded_disclosure_limited)
    val hours = (seconds + 3599) / 3600
    val duration = if (hours < 24) {
        pluralStringResource(R.plurals.themes_reward_hours, hours, hours)
    } else {
        val days = (hours + 23) / 24
        pluralStringResource(R.plurals.themes_reward_days, days, days)
    }
    return stringResource(R.string.themes_rewarded_disclosure_temporary, duration)
}

/** The theme's name in the UI language (ADR 0032). */
@Composable
internal fun themeName(theme: KeyboardTheme): String = ThemeNames.name(LocalContext.current, theme)
