package com.qalsmartkeyboard.app.creative

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBar
import com.qalsmartkeyboard.app.ui.components.ZekeyBadge
import com.qalsmartkeyboard.app.ui.components.ZekeyBadgeKind
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.R as ImeR

/** One tile of the Create hub: what it shows and the existing screen it opens. */
class CreateEntry(
    val tag: String,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
    val destination: AppDestination,
    /** An AI entry point: the icon tile and the badge use the AI gradient (design tokens: AI entry points only). */
    val ai: Boolean = false,
)

/** The Card maker hero (Figma `30:1667`): opens the studio's card tool. */
val cardMakerEntry = CreateEntry(
    "create_card", R.string.create_card_title, R.string.create_card_summary, ImeR.drawable.zk_ic_palette,
    AppDestination.CreativeStudio("cards"),
)

/**
 * The four tool tiles under the hero, in the order of the frame. The frame also has a Stickers tile; the app has no
 * sticker screen, so there is none here (U3.8 left it out rather than open nothing).
 */
val createTools: List<CreateEntry> = listOf(
    CreateEntry("create_email", R.string.create_email_title, R.string.create_email_summary, ImeR.drawable.zk_ic_mail, AppDestination.EmailWriter(), ai = true),
    CreateEntry("create_wordart", R.string.settings_wordart_title, R.string.create_wordart_summary, ImeR.drawable.zk_ic_type, AppDestination.WordArt),
    CreateEntry("create_annotate", R.string.create_annotate_title, R.string.create_annotate_summary, ImeR.drawable.zk_ic_brush, AppDestination.CreativeStudio("annotator")),
)

/** Saved work and the cloud backup live in the studio's hub, which the frame has no tile for: a quiet row below the tiles. */
val studioEntry = CreateEntry(
    "create_studio", R.string.settings_creative_title, R.string.settings_creative_summary, ImeR.drawable.zk_ic_grid,
    AppDestination.CreativeStudio(),
)

/** Every entry of the hub, in screen order. */
val createEntries: List<CreateEntry> = listOf(cardMakerEntry) + createTools + studioEntry

/**
 * The Create tab root (U3.8, Figma `30:1667`): a Card maker hero, then the tool tiles. Each opens its existing screen
 * through [onOpen]; Back from there returns here. Locks, badges and paywall routes belong to those screens and are not
 * touched here.
 */
@Composable
fun CreateScreen(onOpen: (AppDestination) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        ZekeyAppBar(title = stringResource(R.string.nav_create))
        Column(
            modifier = Modifier.padding(start = ZekeySpacing.s16, end = ZekeySpacing.s16, top = ZekeySpacing.s4, bottom = ZekeySpacing.s16),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            Text(
                text = stringResource(R.string.create_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = ZekeyTheme.colors.textSecondary,
            )
            CardMakerHero(cardMakerEntry, onClick = { onOpen(cardMakerEntry.destination) })
            createTools.chunked(2).forEach { pair ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                ) {
                    pair.forEach { tile -> ToolTile(tile, onClick = { onOpen(tile.destination) }, Modifier.weight(1f).fillMaxHeight()) }
                    if (pair.size == 1) Box(Modifier.weight(1f))
                }
            }
            GroupedCard {
                ListRow(
                    title = stringResource(studioEntry.title),
                    subtitle = stringResource(studioEntry.summary),
                    leadingIcon = painterResource(studioEntry.icon),
                    trailing = ListRowTrailing.Chevron,
                    onClick = { onOpen(studioEntry.destination) },
                    modifier = Modifier.testTag(studioEntry.tag),
                )
            }
        }
    }
}

// The sample card is an illustration of a finished card, not themed UI: it keeps its own pastel and ink in both themes.
private val PreviewGradient = Brush.linearGradient(listOf(Color(0xFFFFEDD4), Color(0xFFFAD1E5)))
private val PreviewInk = Color(0xFF1A1A20)
private val PreviewInkSoft = Color(0xFF5B5D6D)
private val PREVIEW_HEIGHT = 150.dp
private val TILE_ICON_BOX = 40.dp
private val ICON = 22.dp

@Composable
private fun CardMakerHero(entry: CreateEntry, onClick: () -> Unit) {
    val colors = ZekeyTheme.colors
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Button }.testTag(entry.tag),
    ) {
        Column(modifier = Modifier.padding(ZekeySpacing.s12), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
            // Decorative: the card title and "Make a card" below say what this is.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = PREVIEW_HEIGHT)
                    .clip(MaterialTheme.shapes.medium)
                    .background(PreviewGradient)
                    .padding(ZekeySpacing.s16)
                    .clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(text = "\uD83C\uDF89", style = MaterialTheme.typography.displaySmall, color = PreviewInk)
                Text(
                    text = stringResource(R.string.create_preview_greeting),
                    style = MaterialTheme.typography.headlineSmall,
                    color = PreviewInk,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.create_preview_caption),
                    style = MaterialTheme.typography.bodySmall,
                    color = PreviewInkSoft,
                    textAlign = TextAlign.Center,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = ZekeySpacing.s4),
                horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                    Text(text = stringResource(entry.title), style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text(text = stringResource(entry.summary), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                // Looks like the button of the frame; the whole card is the one touch target (and the one TalkBack stop).
                Row(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(ImeR.drawable.zk_ic_plus), contentDescription = null, tint = colors.textOnAccent, modifier = Modifier.size(16.dp))
                    Text(text = stringResource(R.string.create_make_card), style = MaterialTheme.typography.labelMedium, color = colors.textOnAccent)
                }
            }
        }
    }
}

@Composable
private fun ToolTile(entry: CreateEntry, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = ZekeyTheme.colors
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = modifier.semantics { role = Role.Button }.testTag(entry.tag),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(ZekeySpacing.s16),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(TILE_ICON_BOX)
                    .clip(MaterialTheme.shapes.small)
                    .then(if (entry.ai) Modifier.background(colors.aiGradient) else Modifier.background(colors.accentSoft)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(entry.icon),
                    contentDescription = null,
                    tint = if (entry.ai) colors.textOnAccent else colors.accentOnSoft,
                    modifier = Modifier.size(ICON),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s6), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(entry.title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (entry.ai) {
                        // The badge is a merging node of its own, which would be a second TalkBack stop; its text joins the tile's.
                        val ai = stringResource(R.string.zk_badge_ai)
                        Box(Modifier.clearAndSetSemantics { text = AnnotatedString(ai) }) { ZekeyBadge(ZekeyBadgeKind.Ai) }
                    }
                }
                Text(text = stringResource(entry.summary), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}
