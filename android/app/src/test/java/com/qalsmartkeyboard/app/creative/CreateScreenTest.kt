package com.qalsmartkeyboard.app.creative

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.navigation.AppNavShell
import com.qalsmartkeyboard.app.navigation.AppNavigator
import com.qalsmartkeyboard.app.navigation.AppTab
import com.qalsmartkeyboard.app.navigation.BOTTOM_BAR_TAG
import com.qalsmartkeyboard.app.navigation.rememberAppNavigator
import com.qalsmartkeyboard.app.ui.components.context
import com.qalsmartkeyboard.app.ui.components.showThemed
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Create hub (U3.8, Figma `30:1667`): hero and tiles, each opening the existing creative screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class CreateScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun eachEntryOpensTheScreenItOpenedBefore() {
        // The destinations are exactly the U3.1 ones: the gates (locked templates, AI limits, sign-in, paywall routes) live
        // inside those screens and are reached unchanged; the hub adds no lock and removes none.
        assertEquals(AppDestination.CreativeStudio("cards"), cardMakerEntry.destination)
        assertEquals(
            listOf(AppDestination.EmailWriter(), AppDestination.WordArt, AppDestination.CreativeStudio("annotator")),
            createTools.map { it.destination },
        )
        assertEquals(AppDestination.CreativeStudio(), studioEntry.destination)
        // The studio's tool ids exist (a renamed tool would otherwise open the hub silently).
        for (entry in createEntries) {
            val tool = (entry.destination as? AppDestination.CreativeStudio)?.tool ?: continue
            assertEquals(tool, CreativeTools.find(tool)?.id)
        }
        val opened = mutableListOf<AppDestination>()
        compose.showThemed { CreateScreen(onOpen = { opened += it }) }
        compose.onNodeWithText("Create").assertExists()
        for (entry in createEntries) compose.onNodeWithTag(entry.tag).performScrollTo().assertHasClickAction().performClick()
        assertEquals(createEntries.map { it.destination }, opened)
    }

    @Test fun theHubShowsTheHeroAndTheFourTilesWithTheAiBadgeOnTheEmailWriterOnly() {
        compose.showThemed { CreateScreen(onOpen = {}) }
        compose.onNodeWithText("Make something to send, in any of your languages.").assertIsDisplayed()
        for (text in listOf("Card maker", "Holidays, birthdays, weddings", "Make a card", "Email writer", "Polite email from a few words", "Word Art", "Styled text to paste anywhere", "Annotate", "Mark up a screenshot", "Creative studio")) {
            compose.onNodeWithText(text).performScrollTo().assertExists()
        }
        // One AI badge, inside the Email writer tile (one TalkBack stop reading "Email writer, AI, ...").
        val badges = compose.onAllNodesWithText("AI").fetchSemanticsNodes()
        assertEquals(1, badges.size)
        compose.onNodeWithTag("create_email").assert(hasText("AI", substring = true))
        for (tag in listOf("create_wordart", "create_annotate", "create_card")) {
            compose.onNodeWithTag(tag).assert(SemanticsMatcher("no AI badge") { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.none { it.text == "AI" } ?: true
            })
        }
        // There is no sticker screen in the app, so there is no Stickers tile.
        compose.onAllNodesWithText("Stickers").assertCountEquals(0)
    }

    @Test fun everyEntryIsOneButtonStopWithItsTextForTalkBack() {
        compose.showThemed { CreateScreen(onOpen = {}) }
        for ((tag, texts) in mapOf(
            "create_card" to listOf("Card maker", "Make a card"),
            "create_email" to listOf("Email writer", "Polite email from a few words"),
            "create_wordart" to listOf("Word Art", "Styled text to paste anywhere"),
            "create_annotate" to listOf("Annotate", "Mark up a screenshot"),
            "create_studio" to listOf("Creative studio", "Cards and more"),
        )) {
            val node = compose.onNodeWithTag(tag).performScrollTo()
            node.assertHasClickAction()
            for (t in texts) node.assert(hasText(t, substring = true))
        }
        for (tag in listOf("create_card", "create_email", "create_wordart", "create_annotate")) {
            compose.onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        }
        // The sample card is decoration: its emoji and sample greeting are not read out.
        compose.onAllNodesWithText("Congratulations on the new home").assertCountEquals(0)
    }

    @Test fun tilesKeepTheirTouchTargetAtTwiceTheFontSize() {
        compose.showThemed(fontScale = 2f) { CreateScreen(onOpen = {}) }
        val density = context().resources.displayMetrics.density
        for (entry in createEntries) {
            val node = compose.onNodeWithTag(entry.tag).performScrollTo()
            assertTrue("${entry.tag} is at least 48 dp tall", node.fetchSemanticsNode().boundsInRoot.height / density >= 48f)
        }
    }

    @Test fun darkThemeDrawsTheSameHub() {
        compose.showThemed(dark = true) { CreateScreen(onOpen = {}) }
        for (entry in createEntries) compose.onNodeWithTag(entry.tag).performScrollTo().assertExists()
    }
}

/** The hub inside the real [AppNavShell] and [AppNavigator]: each tile opens its screen and Back returns to Create. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class CreateNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var navigator: AppNavigator

    private fun show() {
        compose.setContent {
            QalSmartKeyboardTheme(darkTheme = false) {
                val nav = rememberAppNavigator { }
                navigator = nav
                AppNavShell(nav) { destination, shellNav, _ ->
                    when (destination) {
                        AppDestination.Create -> CreateScreen(onOpen = shellNav::open)
                        else -> Column { Text("screen:$destination", Modifier.testTag(SCREEN)) }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Create").performClick() // the bottom bar's tab
        compose.waitForIdle()
        assertEquals(AppDestination.Create, navigator.current)
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun eachEntryOpensItsScreenAndBackReturnsToCreate() {
        show()
        for (entry in createEntries) {
            compose.onNodeWithTag(entry.tag).performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(entry.destination, navigator.current)
            assertEquals(listOf(AppDestination.Home, AppDestination.Create, entry.destination), navigator.stack)
            compose.onNodeWithTag(SCREEN).assertTextEquals("screen:${entry.destination}")
            assertTrue("the screens have no bottom bar", compose.onAllNodesWithTag(BOTTOM_BAR_TAG).fetchSemanticsNodes().isEmpty())
            back()
            assertEquals(AppDestination.Create, navigator.current)
            assertEquals(listOf(AppDestination.Home, AppDestination.Create), navigator.stack)
            assertTrue(compose.onAllNodesWithTag(BOTTOM_BAR_TAG).fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithTag(entry.tag).assertExists()
        }
        assertEquals(AppTab.CREATE, navigator.current?.tab)
    }

    private companion object {
        const val SCREEN = "screen"
    }
}
