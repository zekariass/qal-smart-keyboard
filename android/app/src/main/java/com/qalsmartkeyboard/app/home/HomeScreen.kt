package com.qalsmartkeyboard.app.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.rememberAppWindowSize
import com.qalsmartkeyboard.app.ui.components.Meter
import com.qalsmartkeyboard.app.ui.components.StatusCard
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonSize
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.components.ZekeyStatus
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.R as ImeR

const val HOME_AVATAR_TAG = "home_avatar"
const val HOME_STATUS_TAG = "home_status"
const val HOME_TRY_FIELD_TAG = "home_try_field"
const val HOME_AI_CARD_TAG = "home_ai_card"
const val HOME_GET_PRO_TAG = "home_get_pro"
const val HOME_TIP_TAG = "home_tip"
const val HOME_LEFT_COLUMN_TAG = "home_left_column"
const val HOME_RIGHT_COLUMN_TAG = "home_right_column"

fun homeTileTag(kind: HomeTileKind) = "home_tile_${kind.name.lowercase()}"

/** Everything the dashboard draws, already decided ([HomeStatusModel], [HomeTiles], [HomeAi]); the route gathers it. */
data class HomeUiState(
    /** The signed-in person's first name when the app knows one; null draws the bare greeting. */
    val firstName: String? = null,
    /** A registered account is signed in: the avatar opens the account page, otherwise sign-in. */
    val signedIn: Boolean = false,
    val plan: HomePlan = HomePlan.FREE,
    /** The server's name of the plan (free or paid), when it sent one. */
    val planLabel: String? = null,
    val status: HomeStatus,
    /** The languages in use, named in themselves (the success card's second line). */
    val activeLanguageNames: List<String> = emptyList(),
    /** The languages whose pack is missing, named in themselves. */
    val missingPackNames: List<String> = emptyList(),
    val tiles: List<HomeTile>,
    val ai: HomeAiCard? = null,
    @StringRes val tip: Int,
)

/** What the dashboard's controls do. */
data class HomeActions(
    val onAvatar: () -> Unit = {},
    val onFix: (HomeIssue) -> Unit = {},
    val onTile: (HomeTile) -> Unit = {},
    val onGetPro: () -> Unit = {},
)

/**
 * The Home tab (U3.3, Figma "H1 · Home" and the setup-needed state): greeting, the keyboard status card, a field to try
 * the keyboard in, four tiles, the AI writing card and one tip. [padding] is the top inset (the bottom bar is applied
 * around the screen). The try field's text lives in this composition only: not saved, not logged.
 *
 * U5.6 (Figma `38:925`): at expanded tablet widths [twoColumn] puts the greeting across the top and below it two columns,
 * the keyboard status, try field and tip on the left, the tiles and the AI card on the right. Phones are unchanged.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    twoColumn: Boolean = rememberAppWindowSize().isTwoPane,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(padding)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ZekeySpacing.s16, vertical = ZekeySpacing.s16),
        verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16),
    ) {
        HomeHeader(state, actions.onAvatar)
        if (twoColumn) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s16)) {
                Column(Modifier.weight(1f).testTag(HOME_LEFT_COLUMN_TAG), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16)) {
                    HomeStatusCard(state, actions.onFix)
                    TryField()
                    TipLine(state.tip)
                }
                Column(Modifier.weight(1f).testTag(HOME_RIGHT_COLUMN_TAG), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16)) {
                    TileGrid(state.tiles, actions.onTile)
                    state.ai?.let { AiWritingCard(it, actions.onGetPro) }
                }
            }
        } else {
            HomeStatusCard(state, actions.onFix)
            TryField()
            TileGrid(state.tiles, actions.onTile)
            state.ai?.let { AiWritingCard(it, actions.onGetPro) }
            TipLine(state.tip)
        }
    }
}

/**
 * The plan's name as people see it (U-R3): the server's label first, for every tier, and the generic "Free plan" or
 * "Premium" words only when the server sent none; null while the plan is unknown and unnamed. Home, the account page and
 * the settings hub all name the plan through this, so they never disagree.
 */
@Composable
internal fun planDisplayName(plan: HomePlan, serverLabel: String?): String? =
    serverLabel?.trim()?.takeIf { it.isNotEmpty() } ?: when (plan) {
        HomePlan.FREE -> stringResource(R.string.home_plan_free)
        HomePlan.PREMIUM -> stringResource(R.string.home_plan_premium)
        HomePlan.UNKNOWN -> null
    }

@Composable
private fun HomeHeader(state: HomeUiState, onAvatar: () -> Unit) {
    val colors = ZekeyTheme.colors
    val greeting = state.firstName?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { stringResource(R.string.home_greeting_name, it) } ?: stringResource(R.string.home_greeting)
    val plan = planDisplayName(state.plan, state.planLabel)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = greeting,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            if (plan != null) Text(text = plan, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
        val description = stringResource(if (state.signedIn) R.string.acct_title else R.string.acct_sign_in)
        Box(
            modifier = Modifier
                .size(AVATAR)
                .clip(CircleShape)
                .background(colors.accentSoft)
                .semantics { contentDescription = description }
                .testTag(HOME_AVATAR_TAG)
                .clickable(role = Role.Button, onClick = onAvatar),
            contentAlignment = Alignment.Center,
        ) {
            val initial = avatarInitial(state.firstName)
            if (initial != null) {
                Text(text = initial, style = MaterialTheme.typography.titleMedium, color = colors.accentOnSoft)
            } else {
                Icon(painterResource(ImeR.drawable.zk_ic_user), contentDescription = null, tint = colors.accentOnSoft, modifier = Modifier.size(ICON))
            }
        }
    }
}

private val AVATAR = 48.dp
private val ICON = 20.dp
private val TILE_ICON_BOX = 40.dp

@Composable
private fun HomeStatusCard(state: HomeUiState, onFix: (HomeIssue) -> Unit) {
    val fix = stringResource(R.string.home_fix)
    when (val status = state.status) {
        is HomeStatus.Ready -> StatusCard(
            status = ZekeyStatus.Success,
            title = stringResource(R.string.home_status_ready_title),
            body = state.activeLanguageNames.joinToString(" · ").ifEmpty { null },
            modifier = Modifier.testTag(HOME_STATUS_TAG),
        )
        is HomeStatus.Needs -> {
            val (title, body) = when (status.issue) {
                HomeIssue.NOT_ENABLED -> R.string.home_status_not_enabled_title to stringResource(R.string.home_status_not_enabled_body)
                HomeIssue.NOT_SELECTED -> R.string.home_status_not_selected_title to stringResource(R.string.home_status_not_selected_body)
                HomeIssue.LANGUAGE_PACK_MISSING -> R.string.home_status_pack_title to
                    stringResource(R.string.home_status_pack_body, state.missingPackNames.joinToString(" · "))
                HomeIssue.MIC_PERMISSION -> R.string.home_status_mic_title to stringResource(R.string.home_status_mic_body)
            }
            StatusCard(
                status = ZekeyStatus.Warning,
                title = stringResource(title),
                body = body,
                actionLabel = fix,
                onAction = { onFix(status.issue) },
                modifier = Modifier.testTag(HOME_STATUS_TAG),
            )
        }
    }
}

@Composable
private fun TryField() {
    val colors = ZekeyTheme.colors
    var text by remember { mutableStateOf("") } // not saved with the screen's state, never logged
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth().testTag(HOME_TRY_FIELD_TAG),
        placeholder = { Text(stringResource(R.string.home_try_hint), color = colors.textTertiary) },
        leadingIcon = {
            Icon(painterResource(ImeR.drawable.zk_ic_keyboard), contentDescription = null, tint = colors.iconMuted, modifier = Modifier.size(ICON))
        },
        shape = MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.accent,
            unfocusedBorderColor = colors.borderDefault,
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            cursorColor = colors.accent,
        ),
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
}

@Composable
private fun TileGrid(tiles: List<HomeTile>, onTile: (HomeTile) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12), modifier = Modifier.fillMaxWidth()) {
                pair.forEach { tile -> HomeTileCard(tile, { onTile(tile) }, Modifier.weight(1f)) }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@DrawableRes
private fun HomeTileKind.icon(): Int = when (this) {
    HomeTileKind.LANGUAGES -> ImeR.drawable.zk_ic_globe
    HomeTileKind.THEMES -> ImeR.drawable.zk_ic_palette
    HomeTileKind.DICTIONARY -> ImeR.drawable.zk_ic_book
    HomeTileKind.PASSWORDS -> ImeR.drawable.zk_ic_key
}

@StringRes
private fun HomeTileKind.title(): Int = when (this) {
    HomeTileKind.LANGUAGES -> R.string.settings_languages_title
    HomeTileKind.THEMES -> R.string.nav_themes
    HomeTileKind.DICTIONARY -> R.string.settings_dictionary
    HomeTileKind.PASSWORDS -> R.string.home_tile_passwords
}

@Composable
private fun tileSubtitle(tile: HomeTile): String? = when (tile.kind) {
    HomeTileKind.LANGUAGES -> tile.count?.let { pluralStringResource(R.plurals.home_languages_active, it, it) }
    HomeTileKind.THEMES -> tile.text
    HomeTileKind.DICTIONARY -> tile.count?.let { pluralStringResource(R.plurals.pd_word_count, it, it) }
    HomeTileKind.PASSWORDS -> tile.count?.let { pluralStringResource(R.plurals.home_logins, it, it) }
}

@Composable
private fun HomeTileCard(tile: HomeTile, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = ZekeyTheme.colors
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = modifier.testTag(homeTileTag(tile.kind)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(min = TILE_MIN_HEIGHT).padding(ZekeySpacing.s16),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            IconTile(tile.kind.icon(), colors.accentSoft, colors.accentOnSoft)
            Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                Text(
                    text = stringResource(tile.kind.title()),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                tileSubtitle(tile)?.let {
                    Text(text = it, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            }
        }
    }
}

private val TILE_MIN_HEIGHT = 120.dp

@Composable
private fun IconTile(@DrawableRes icon: Int, background: androidx.compose.ui.graphics.Color, tint: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier.size(TILE_ICON_BOX).clip(MaterialTheme.shapes.small).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(ICON))
    }
}

@Composable
private fun AiWritingCard(card: HomeAiCard, onGetPro: () -> Unit) {
    val colors = ZekeyTheme.colors
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth().testTag(HOME_AI_CARD_TAG),
    ) {
        Column(modifier = Modifier.padding(ZekeySpacing.s16), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
                Box(
                    modifier = Modifier.size(TILE_ICON_BOX).clip(MaterialTheme.shapes.small).background(colors.aiGradient),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(ImeR.drawable.zk_ic_sparkles), contentDescription = null, tint = colors.textOnAccent, modifier = Modifier.size(ICON))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                    Text(
                        text = stringResource(R.string.home_ai_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (card.allowance == null) {
                        Text(text = stringResource(R.string.home_ai_neutral), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                }
                if (card.showGetPro) {
                    ZekeyButton(
                        text = stringResource(R.string.home_get_pro),
                        onClick = onGetPro,
                        variant = ZekeyButtonVariant.Ghost,
                        size = ZekeyButtonSize.S,
                        leadingIcon = painterResource(ImeR.drawable.zk_ic_crown),
                        modifier = Modifier.testTag(HOME_GET_PRO_TAG),
                    )
                }
            }
            card.allowance?.let { Meter(value = it.remaining, max = it.limit, ai = true, label = stringResource(R.string.home_ai_left_today)) }
        }
    }
}

@Composable
private fun TipLine(@StringRes tip: Int) {
    val colors = ZekeyTheme.colors
    Surface(shape = MaterialTheme.shapes.medium, color = colors.accentSoft, modifier = Modifier.fillMaxWidth().testTag(HOME_TIP_TAG)) {
        Row(
            modifier = Modifier.padding(ZekeySpacing.s16),
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(painterResource(ImeR.drawable.zk_ic_info), contentDescription = null, tint = colors.accentOnSoft, modifier = Modifier.size(ICON))
            Text(
                text = stringResource(R.string.home_tip_format, stringResource(tip)),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.accentOnSoft,
            )
        }
    }
}
