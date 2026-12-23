package com.qalsmartkeyboard.app.creative

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBar
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.ime.R as ImeR

/** One entry of the Create tab: what it opens. */
class CreateEntry(
    @StringRes val title: Int,
    @StringRes val summary: Int?,
    @DrawableRes val icon: Int,
    val destination: AppDestination,
)

/**
 * The creative screens the app has, in the order of the Create hub (Figma `30:1667`): Card maker, Email writer, Word
 * Art, Annotate, then the studio with the saved work and the cloud backup. There is no sticker screen in the app yet.
 */
val createEntries: List<CreateEntry> = listOf(
    CreateEntry(R.string.card_title, R.string.studio_cards_summary, ImeR.drawable.zk_ic_palette, AppDestination.CreativeStudio("cards")),
    CreateEntry(R.string.settings_email_title, null, ImeR.drawable.zk_ic_mail, AppDestination.EmailWriter()),
    CreateEntry(R.string.settings_wordart_title, null, ImeR.drawable.zk_ic_type, AppDestination.WordArt),
    CreateEntry(R.string.annot_title, R.string.studio_annot_summary, ImeR.drawable.zk_ic_image, AppDestination.CreativeStudio("annotator")),
    CreateEntry(R.string.settings_creative_title, R.string.settings_creative_summary, ImeR.drawable.zk_ic_brush, AppDestination.CreativeStudio()),
)

/**
 * The Create tab root (U3.1): a plain list of the creative screens, each opening the existing screen; Back from there
 * returns here. U3.8 replaces it with the designed hub.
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
        GroupedCard(modifier = Modifier.padding(horizontal = ZekeySpacing.s16)) {
            createEntries.forEachIndexed { index, entry ->
                ListRow(
                    title = stringResource(entry.title),
                    subtitle = entry.summary?.let { stringResource(it) },
                    leadingIcon = painterResource(entry.icon),
                    trailing = ListRowTrailing.Chevron,
                    onClick = { onOpen(entry.destination) },
                    showDivider = index < createEntries.lastIndex,
                )
            }
        }
    }
}
