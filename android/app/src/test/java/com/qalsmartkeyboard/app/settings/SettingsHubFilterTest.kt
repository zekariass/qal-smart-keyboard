package com.qalsmartkeyboard.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which rows of the two-pane Settings list a page maps to (U5.6): every page belongs to a row, the search page to none. */
class SettingsHubFilterTest {
    @Test fun everyPageButSearchBelongsToAHubRow() {
        for (page in SettingsPage.entries) {
            val row = SettingsHubFilter.hubRowOf(page)
            if (page == SettingsPage.SEARCH) assertNull(row) else assertEquals("$page", true, row?.startsWith("hub."))
        }
    }

    @Test fun pagesOpenedFromARowHighlightThatRow() {
        assertEquals(SettingsKeys.HUB_LANGUAGES, SettingsHubFilter.hubRowOf(SettingsPage.LANGUAGE))
        assertEquals(SettingsKeys.HUB_LANGUAGES, SettingsHubFilter.hubRowOf(SettingsPage.ALL_LANGUAGES))
        assertEquals(SettingsKeys.HUB_VOICE, SettingsHubFilter.hubRowOf(SettingsPage.VOICE_INSERT_LANGUAGE))
    }

    @Test fun everyIndexEntryMapsToARowOrIsAHubRowItself() {
        // A setting on a page keeps that page's row when it matches; the entries of the hub keep their own row.
        for (entry in SettingsIndex.all()) {
            val row = SettingsHubFilter.hubRowOf(entry)
            assertEquals("${entry.id} has a row", true, row != null)
        }
    }

    @Test fun aSettingOnAPageMapsToThePagesRow() {
        val byId = SettingsIndex.all().associateBy { it.id }
        assertEquals(SettingsKeys.HUB_KEYS, SettingsHubFilter.hubRowOf(byId.getValue(SettingsKeys.KEYS_HAPTICS)))
        assertEquals(SettingsKeys.HUB_TYPING, SettingsHubFilter.hubRowOf(byId.getValue(SettingsKeys.TYPING_NEXT_WORD)))
        assertEquals(SettingsKeys.HUB_LANGUAGES, SettingsHubFilter.hubRowOf(byId.getValue(SettingsKeys.language(SettingsKeys.LANGUAGE_ROW, "am"))))
        assertEquals(SettingsKeys.HUB_DICTIONARY, SettingsHubFilter.hubRowOf(byId.getValue(SettingsKeys.DICTIONARY_ADD)))
        assertEquals(SettingsKeys.HUB_CLIPBOARD, SettingsHubFilter.hubRowOf(byId.getValue(SettingsKeys.HUB_CLIPBOARD)))
    }
}
