package com.qalsmartkeyboard.app.home

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.showThemed
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home in two columns on an expanded tablet (U5.6): status and try field on the left, shortcuts and AI usage on the right. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land", application = Application::class)
class HomeTabletTest {
    @get:Rule val compose = createComposeRule()

    private fun state() = HomeUiState(
        status = HomeStatus.Ready(listOf("am", "en")),
        activeLanguageNames = listOf("አማርኛ", "English"),
        tiles = HomeTiles.of(2, "Classic Light", 128, 12),
        ai = HomeAiCard(AiAllowance(18, 20), showGetPro = true),
        tip = R.string.home_tip_fidel,
    )

    private fun inLeft(tag: String) = compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag(HOME_LEFT_COLUMN_TAG)))
    private fun inRight(tag: String) = compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag(HOME_RIGHT_COLUMN_TAG)))

    @Test fun expandedPutsStatusAndTryFieldLeftAndShortcutsAndAiUsageRight() {
        compose.showThemed { HomeScreen(state(), HomeActions()) }
        inLeft(HOME_STATUS_TAG).assertExists()
        inLeft(HOME_TRY_FIELD_TAG).assertExists()
        inRight(homeTileTag(HomeTileKind.LANGUAGES)).assertExists()
        inRight(homeTileTag(HomeTileKind.PASSWORDS)).assertExists()
        inRight(HOME_AI_CARD_TAG).assertExists()
        val left = compose.onNodeWithTag(HOME_STATUS_TAG).getUnclippedBoundsInRoot()
        val right = compose.onNodeWithTag(HOME_AI_CARD_TAG).getUnclippedBoundsInRoot()
        assertTrue("columns side by side: $left vs $right", right.left >= left.right)
        // The greeting spans the top, above both columns.
        val avatar = compose.onNodeWithTag(HOME_AVATAR_TAG).getUnclippedBoundsInRoot()
        assertTrue(avatar.bottom <= left.top && avatar.bottom <= right.top)
    }

    @Test fun everyElementIsStillThereOnce() {
        compose.showThemed { HomeScreen(state(), HomeActions()) }
        for (tag in listOf(HOME_STATUS_TAG, HOME_TRY_FIELD_TAG, HOME_AI_CARD_TAG, HOME_TIP_TAG, HOME_AVATAR_TAG)) {
            compose.onAllNodesWithTag(tag).assertCountEquals(1)
        }
        for (kind in HomeTileKind.entries) compose.onAllNodesWithTag(homeTileTag(kind)).assertCountEquals(1)
    }

    @Config(qualifiers = "w800dp-h1280dp")
    @Test fun mediumWidthKeepsOneColumn() {
        compose.showThemed { HomeScreen(state(), HomeActions()) }
        compose.onAllNodesWithTag(HOME_LEFT_COLUMN_TAG).assertCountEquals(0)
        val status = compose.onNodeWithTag(HOME_STATUS_TAG).getUnclippedBoundsInRoot()
        val ai = compose.onNodeWithTag(HOME_AI_CARD_TAG).getUnclippedBoundsInRoot()
        assertTrue(ai.top >= status.bottom)
    }

    @Config(qualifiers = "w360dp-h800dp")
    @Test fun aPhoneKeepsOneColumn() {
        compose.showThemed { HomeScreen(state(), HomeActions()) }
        compose.onAllNodesWithTag(HOME_LEFT_COLUMN_TAG).assertCountEquals(0)
        compose.onAllNodesWithTag(HOME_RIGHT_COLUMN_TAG).assertCountEquals(0)
    }

    @Test fun theColumnsCanBeForcedForAPreviewOrATest() {
        compose.showThemed { HomeScreen(state(), HomeActions(), twoColumn = false) }
        compose.onAllNodesWithTag(HOME_LEFT_COLUMN_TAG).assertCountEquals(0)
    }
}
