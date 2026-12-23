package com.qalsmartkeyboard.app.creative

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.ui.components.showThemed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Create tab root (U3.1 placeholder): each entry opens the existing creative screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class CreateScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun eachEntryOpensItsScreen() {
        assertEquals(
            listOf(
                AppDestination.CreativeStudio("cards"),
                AppDestination.EmailWriter(),
                AppDestination.WordArt,
                AppDestination.CreativeStudio("annotator"),
                AppDestination.CreativeStudio(),
            ),
            createEntries.map { it.destination },
        )
        // The studio's tool ids exist (a renamed tool would otherwise open the hub silently).
        for (entry in createEntries) {
            val tool = (entry.destination as? AppDestination.CreativeStudio)?.tool ?: continue
            assertEquals(tool, CreativeTools.find(tool)?.id)
        }
        val opened = mutableListOf<AppDestination>()
        compose.showThemed { CreateScreen(onOpen = { opened += it }) }
        compose.onNodeWithText("Create").assertExists()
        for (title in listOf("Quote & greeting cards", "Write Email with AI", "Word Art", "Image annotator", "Creative studio")) {
            compose.onNodeWithText(title).performScrollTo().performClick()
        }
        assertEquals(createEntries.map { it.destination }, opened)
    }
}
