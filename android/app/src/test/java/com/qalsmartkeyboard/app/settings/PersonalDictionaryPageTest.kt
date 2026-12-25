package com.qalsmartkeyboard.app.settings

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.qalsmartkeyboard.app.FakePersonalWords
import com.qalsmartkeyboard.app.PersonalWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * U3.6: the personal dictionary page on the JVM over an in-memory [PersonalWordsSource]: the My words and Learned tabs with
 * their counts, search, the language filter, adding a word, deleting by swipe and by the accessibility action, and the
 * confirmation before "Clear learned words". Synthetic words only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class PersonalDictionaryPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val mineWords = listOf(
        PersonalWord("am", "ሰላምታ", added = true),
        PersonalWord("am", "ጤናይስጥልኝ", added = true),
        PersonalWord("en", "Zekey", added = true),
        PersonalWord("en", "Selamawit", added = true),
        PersonalWord("om", "Finfinnee", added = true),
        PersonalWord("om", "Galatoomaa", added = true),
    )
    private val learnedWords = listOf(
        PersonalWord("am", "ቤተሰብ", added = false),
        PersonalWord("en", "hello", added = false),
        PersonalWord("en", "keyboard", added = false),
    )

    private fun show(
        source: FakePersonalWords = FakePersonalWords(mineWords + learnedWords),
        enabled: List<String> = listOf("am", "om", "en"),
        onBack: () -> Unit = {},
    ): FakePersonalWords {
        compose.setContent {
            PersonalDictionaryPage(source, enabled, onBack, syncContent = { Text("SYNC-SLOT") })
        }
        return source
    }

    private fun word(language: String, word: String) = compose.onNodeWithTag(personalWordTag(language, word))

    private fun wordCount(language: String, word: String) = compose.onAllNodesWithTag(personalWordTag(language, word))

    // ---------------------------------------------------------------- pure list logic

    @Test fun theListLogicFiltersByTabQueryAndLanguageAndGroupsByLanguage() {
        val all = mineWords + learnedWords
        val order = listOf("am", "ti", "om", "en", "ar")
        assertEquals(6, PersonalDictionaryList.ofTab(all, learned = false).size)
        assertEquals(3, PersonalDictionaryList.ofTab(all, learned = true).size)
        val mine = PersonalDictionaryList.ofTab(all, learned = false)
        assertEquals(listOf("am", "om", "en"), PersonalDictionaryList.languages(mine, order))
        assertEquals(listOf("am", "en"), PersonalDictionaryList.languages(PersonalDictionaryList.ofTab(all, learned = true), order))
        // Grouped in the language order (am, om, en), alphabetical inside a group.
        assertEquals(
            listOf("ሰላምታ", "ጤናይስጥልኝ", "Finfinnee", "Galatoomaa", "Selamawit", "Zekey"),
            PersonalDictionaryList.visible(mine.shuffled(), "", null, order).map { it.word },
        )
        assertEquals(listOf("Selamawit"), PersonalDictionaryList.visible(mine, "  SELAM ", null, order).map { it.word })
        assertEquals(listOf("Finfinnee", "Galatoomaa"), PersonalDictionaryList.visible(mine, "", "om", order).map { it.word })
        assertTrue(PersonalDictionaryList.visible(mine, "zzz", null, order).isEmpty())
    }

    // ---------------------------------------------------------------- tabs

    @Test fun twoTabsShowTheirCountsAndSwitchTheList() {
        show()
        compose.onNodeWithText("Personal dictionary").assertExists()
        compose.onNodeWithTag(PD_TAB_MINE_TAG).assertIsSelected()
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).assertIsNotSelected()
        compose.onNodeWithText("My words · 6").assertExists()
        compose.onNodeWithText("Learned · 3").assertExists()
        word("en", "Zekey").assertExists()
        wordCount("en", "hello").assertCountEquals(0)

        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick()
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).assertIsSelected()
        compose.onNodeWithTag(PD_TAB_MINE_TAG).assertIsNotSelected()
        word("en", "hello").assertExists()
        word("am", "ቤተሰብ").assertExists()
        wordCount("en", "Zekey").assertCountEquals(0)
    }

    @Test fun theTabsAreTabsForTalkBack() {
        show()
        for (tag in listOf(PD_TAB_MINE_TAG, PD_TAB_LEARNED_TAG)) {
            assertEquals(Role.Tab, compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Role])
        }
    }

    @Test fun eachRowShowsTheWordAndItsLanguage() {
        show()
        compose.onNode(hasText("Zekey") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).assertExists()
        compose.onNode(hasText("English") and hasText("Zekey")).assertExists() // one stop: word and language
        compose.onNode(hasText("Afaan Oromoo") and hasText("Finfinnee")).assertExists()
    }

    @Test fun anEmptyMyWordsTabSaysWhatBelongsThere() {
        show(FakePersonalWords(learnedWords))
        compose.onNodeWithText("No words of your own yet").assertExists()
        compose.onNodeWithText("My words · 0").assertExists()
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick()
        wordCount("en", "hello").assertCountEquals(1)
    }

    @Test fun aDictionaryWithNoWordAtAllIsTheNoWordsYetStateWithAddAWord() {
        val source = show(FakePersonalWords(emptyList()))
        compose.onNodeWithTag(PD_EMPTY_TAG).assertExists()
        compose.onNodeWithText("No words yet").assertExists()
        compose.onNodeWithText("Words you add, and words Zekey learns while you type, appear here.").assertExists()
        // The tabs and the search come with the first word.
        compose.onAllNodesWithTag(PD_TAB_MINE_TAG).assertCountEquals(0)
        compose.onAllNodesWithTag(PD_SEARCH_TAG).assertCountEquals(0)
        // Add a word is the existing add flow: the sheet opens, a word is added, the list replaces the state.
        compose.onNodeWithText("Add a word").performClick()
        compose.onNodeWithTag(PD_ADD_FIELD_TAG).performTextInput("Zekey")
        compose.onNodeWithText("Add").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Zekey"), source.words.map { it.word })
        compose.onAllNodesWithTag(PD_EMPTY_TAG).assertCountEquals(0)
        word("am", "Zekey").assertExists()
    }

    @Test fun anEmptyLearnedTabSaysSoAndHasNothingToClear() {
        show(FakePersonalWords(mineWords))
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick()
        compose.onNodeWithText("Nothing learned yet").assertExists()
        compose.onAllNodesWithTag(PD_CLEAR_TAG).assertCountEquals(0)
    }

    // ---------------------------------------------------------------- search

    @Test fun searchNarrowsTheListWhateverTheCaseAndClears() {
        show()
        compose.onNodeWithTag(PD_SEARCH_TAG).performTextInput("zek")
        word("en", "Zekey").assertExists()
        wordCount("en", "Selamawit").assertCountEquals(0)
        wordCount("om", "Finfinnee").assertCountEquals(0)

        compose.onNodeWithTag(PD_SEARCH_TAG).performTextInput("zzz")
        compose.onNodeWithText("No words match.").assertExists()

        compose.onNodeWithContentDescription("Clear search").performClick()
        word("om", "Finfinnee").assertExists()
        wordCount("en", "Zekey").assertCountEquals(1)
    }

    @Test fun searchAppliesToTheTabYouAreOn() {
        show()
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick()
        compose.onNodeWithTag(PD_SEARCH_TAG).performTextInput("key")
        word("en", "keyboard").assertExists()
        wordCount("en", "hello").assertCountEquals(0)
        wordCount("en", "Zekey").assertCountEquals(0) // a word of the other tab
    }

    // ---------------------------------------------------------------- language filter

    @Test fun theLanguageFilterListsTheLanguagesOfTheTabAndFilters() {
        show()
        compose.onNodeWithTag(personalLanguageChipTag(null)).assertIsSelected()
        for (code in listOf("am", "om", "en")) compose.onNodeWithTag(personalLanguageChipTag(code)).assertExists()
        compose.onAllNodesWithTag(personalLanguageChipTag("ti")).assertCountEquals(0)

        compose.onNodeWithTag(personalLanguageChipTag("en")).performClick()
        compose.onNodeWithTag(personalLanguageChipTag("en")).assertIsSelected()
        compose.onNodeWithTag(personalLanguageChipTag(null)).assertIsNotSelected()
        word("en", "Zekey").assertExists()
        wordCount("am", "ሰላምታ").assertCountEquals(0)
        wordCount("om", "Finfinnee").assertCountEquals(0)

        compose.onNodeWithTag(personalLanguageChipTag(null)).performClick()
        word("om", "Finfinnee").assertExists()
    }

    @Test fun theFilterFollowsTheTabAndFallsBackToAll() {
        show()
        compose.onNodeWithTag(personalLanguageChipTag("om")).performClick()
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick() // no learned Oromo words: the chip is gone, all are shown
        compose.onAllNodesWithTag(personalLanguageChipTag("om")).assertCountEquals(0)
        word("en", "hello").assertExists()
        word("am", "ቤተሰብ").assertExists()
    }

    // ---------------------------------------------------------------- add

    @Test fun addingAWordPutsItInMyWordsInTheChosenLanguage() {
        val source = show()
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick()
        compose.onNodeWithContentDescription("Add a word").performClick()
        compose.onNodeWithText("Add").assertIsNotEnabled() // no word yet
        compose.onNodeWithTag(PD_ADD_FIELD_TAG).performTextInput("Qalbii")
        compose.onNodeWithTag(personalAddLanguageTag("om")).performClick()
        compose.onNodeWithText("Add").assertIsEnabled().performClick()
        compose.waitForIdle()

        assertTrue(source.words.contains(PersonalWord("om", "Qalbii", added = true)))
        compose.onNodeWithTag(PD_TAB_MINE_TAG).assertIsSelected() // shown where it belongs
        word("om", "Qalbii").assertExists()
        compose.onNodeWithText("My words · 7").assertExists()
        wordCount("om", "Qalbii").assertCountEquals(1)
    }

    @Test fun theAddSheetOffersTheEnabledLanguagesAndStartsOnTheFilteredOne() {
        show(enabled = listOf("am", "en"))
        compose.onNodeWithTag(personalLanguageChipTag("en")).performClick()
        compose.onNodeWithContentDescription("Add a word").performClick()
        compose.onNodeWithTag(personalAddLanguageTag("en")).assertIsSelected()
        compose.onNodeWithTag(personalAddLanguageTag("am")).assertIsNotSelected()
        compose.onAllNodesWithTag(personalAddLanguageTag("om")).assertCountEquals(0)
    }

    @Test fun aWordTheDictionaryRefusesStaysInTheSheetWithAnError() {
        val source = show()
        compose.onNodeWithContentDescription("Add a word").performClick()
        compose.onNodeWithTag(PD_ADD_FIELD_TAG).performTextInput("two words")
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("This word cannot be added. Use one word, without spaces.").assertExists()
        assertFalse(source.words.any { it.word.startsWith("two") })
        compose.onNodeWithText("Cancel").performClick()
        compose.onAllNodesWithTag(PD_ADD_FIELD_TAG).assertCountEquals(0)
    }

    @Test fun thereIsNoShortcutFieldBecauseTheDictionaryHasNoShortcuts() {
        show()
        compose.onNodeWithContentDescription("Add a word").performClick()
        compose.onAllNodes(hasText("Shortcut", substring = true, ignoreCase = true)).assertCountEquals(0)
    }

    // ---------------------------------------------------------------- delete

    @Test fun swipingAWordAwayDeletesIt() {
        val source = show()
        word("en", "Zekey").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf("en" to "Zekey"), source.forgotten)
        wordCount("en", "Zekey").assertCountEquals(0)
        compose.onNodeWithText("My words · 5").assertExists()
        word("en", "Selamawit").assertExists()
    }

    @Test fun theDeleteActionDoesTheSameForTalkBack() {
        val source = show()
        val row = compose.onNode(hasText("Selamawit") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        val action = row.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("Delete Selamawit from the dictionary", action.label)
        compose.runOnUiThread { assertTrue(action.action()) }
        compose.waitForIdle()
        assertEquals(listOf("en" to "Selamawit"), source.forgotten)
        wordCount("en", "Selamawit").assertCountEquals(0)
        word("en", "Zekey").assertExists()
    }

    @Test fun deletingFromTheLearnedTabUpdatesItsCount() {
        val source = show()
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick()
        word("en", "hello").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf("en" to "hello"), source.forgotten)
        compose.onNodeWithText("Learned · 2").assertExists()
        compose.onNodeWithText("Removes 2 words learned from typing").assertExists()
    }

    // ---------------------------------------------------------------- clear learned words

    @Test fun clearLearnedWordsShowsTheCountAndAsksFirst() {
        val source = show()
        compose.onNodeWithText("Clear learned words").assertExists()
        compose.onNodeWithText("Removes 3 words learned from typing").assertExists()
        compose.onNodeWithTag(PD_CLEAR_TAG).performClick()
        compose.onNodeWithText("Clear learned words?").assertExists()
        compose.onNodeWithText("3 learned words and the word pairs the keyboard learned are deleted from this phone. Words you added stay. This cannot be undone.").assertExists()
        assertEquals(0, source.clearLearnedCalls) // nothing happens before the answer
        assertEquals(3, source.words.count { !it.added })
    }

    @Test fun cancellingLeavesTheLearnedWords() {
        val source = show()
        compose.onNodeWithTag(PD_CLEAR_TAG).performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onAllNodes(hasText("Clear learned words?")).assertCountEquals(0)
        assertEquals(0, source.clearLearnedCalls)
        assertEquals(3, source.words.count { !it.added })
        compose.onNodeWithText("Learned · 3").assertExists()
    }

    @Test fun confirmingClearsTheLearnedWordsAndKeepsMyWords() {
        val source = show()
        compose.onNodeWithTag(PD_CLEAR_TAG).performClick()
        compose.onNodeWithText("Clear").performClick()
        compose.waitForIdle()
        assertEquals(1, source.clearLearnedCalls)
        assertEquals(0, source.words.count { !it.added })
        assertEquals(6, source.words.count { it.added })
        compose.onNodeWithText("Learned · 0").assertExists()
        compose.onNodeWithText("My words · 6").assertExists()
        compose.onAllNodesWithTag(PD_CLEAR_TAG).assertCountEquals(0)
        compose.onNodeWithTag(PD_TAB_LEARNED_TAG).performClick()
        compose.onNodeWithText("Nothing learned yet").assertExists()
    }

    @Test fun theCountIsSingularForOneWord() {
        show(FakePersonalWords(mineWords + learnedWords.first()))
        compose.onNodeWithText("Removes 1 word learned from typing").assertExists()
        compose.onNodeWithTag(PD_CLEAR_TAG).performClick()
        compose.onNodeWithText("1 learned word and the word pairs the keyboard learned are deleted from this phone. Words you added stay. This cannot be undone.").assertExists()
    }

    // ---------------------------------------------------------------- paging, sync, back

    @Test fun aLongListShowsAPageAtATime() {
        val many = (1..120).map { PersonalWord("en", "w%03d".format(it), added = true) }
        show(FakePersonalWords(many))
        wordCount("en", "w100").assertCountEquals(1)
        wordCount("en", "w101").assertCountEquals(0)
        compose.onNodeWithTag(PD_SHOW_MORE_TAG).performScrollTo().performClick()
        wordCount("en", "w120").assertCountEquals(1)
        compose.onAllNodesWithTag(PD_SHOW_MORE_TAG).assertCountEquals(0)
    }

    @Test fun dictionarySyncStaysOnThePage() {
        show()
        compose.onNodeWithText("SYNC-SLOT").assertExists()
        compose.onNodeWithText("SYNC PERSONAL DICTIONARY").assertExists()
    }

    @Test fun theBackArrowGoesBack() {
        var backs = 0
        show(onBack = { backs++ })
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
        assertNotNull(compose.onNodeWithTag(PD_TAB_MINE_TAG).fetchSemanticsNode())
    }
}
