package com.qalsmartkeyboard.app.creative

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.context
import com.qalsmartkeyboard.app.ui.components.showThemed
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** U3.8: the Create hub renders in Amharic, Tigrinya and Afaan Oromoo with every new string replaced (no English left over). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp", application = Application::class)
class CreateLocalisationTest {
    @get:Rule val compose = createComposeRule()

    private fun renders() {
        val c = context()
        compose.showThemed { CreateScreen(onOpen = {}) }
        for ((id, english) in EN) {
            val text = c.getString(id)
            assertNotEquals("create string $id is untranslated", english, text)
            compose.onNodeWithText(text).performScrollTo().assertExists()
        }
        // Reused strings: the hub title and the tiles that keep their screens' names.
        for (id in listOf(R.string.nav_create, R.string.settings_wordart_title, R.string.settings_creative_title)) {
            compose.onNodeWithText(c.getString(id)).performScrollTo().assertExists()
        }
    }

    private companion object {
        val EN = mapOf(
            R.string.create_intro to "Make something to send, in any of your languages.",
            R.string.create_card_title to "Card maker",
            R.string.create_card_summary to "Holidays, birthdays, weddings",
            R.string.create_make_card to "Make a card",
            R.string.create_email_title to "Email writer",
            R.string.create_email_summary to "Polite email from a few words",
            R.string.create_wordart_summary to "Styled text to paste anywhere",
            R.string.create_annotate_title to "Annotate",
            R.string.create_annotate_summary to "Mark up a screenshot",
        )
    }

    @Test @Config(qualifiers = "am-w360dp-h3000dp") fun amharic() = renders()
    @Test @Config(qualifiers = "ti-w360dp-h3000dp") fun tigrinya() = renders()
    @Test @Config(qualifiers = "om-w360dp-h3000dp") fun oromo() = renders()
}
