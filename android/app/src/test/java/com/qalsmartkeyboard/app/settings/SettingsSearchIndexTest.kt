package com.qalsmartkeyboard.app.settings

import android.content.res.Configuration
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.qalsmartkeyboard.app.FakePersonalWords
import com.qalsmartkeyboard.app.PersonalWord
import com.qalsmartkeyboard.app.SettingsScreen
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.LanguageRules
import com.qalsmartkeyboard.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.Locale

/**
 * U3.7, the index-completeness test. Every settings row carries the id of its index entry ([settingsRow]); this renders
 * every settings page (the hub, each page, each language page) and checks, both ways:
 *  - a row on a page has an id the index knows, and the index says the row is on that page;
 *  - every entry the index lists for a page is there on the page (rows the activity draws are the only exception);
 *  - nothing a person can tap or switch on a page is without an id (back arrows, text fields and the choices of a group
 *    excepted, see [exemption]).
 * The list of pages comes from an exhaustive `when` over [SettingsPage], so adding a page does not compile until the page
 * is listed here, and the page's rows then have to be in the index for this test to pass.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h3000dp")
class SettingsSearchIndexTest {
    @get:Rule val compose = createComposeRule()

    private val dir: File = Files.createTempDirectory("settings-search-index").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)) // see SettingsScreenTest
    private val repository = SettingsRepository(
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(dir, "s.preferences_pb").absolutePath.toPath() },
            scope = scope,
        ),
    )

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    /** Every language on, so that every row a page can have is there. */
    private val everything = KeyboardSettings.DEFAULT.let { s -> s.copy(languages = s.languages.map { it.copy(enabled = true) }) }
    private val navigator = SettingsNavigator(emptyList())

    private fun hostsOf(page: SettingsPage): List<SettingsDestination?> = when (page) {
        SettingsPage.LANGUAGE -> LanguageRules.KNOWN.map { SettingsDestination(page, it) }
        // The search page reads the index; it has no rows of its own.
        SettingsPage.SEARCH -> emptyList()
        SettingsPage.LANGUAGES,
        SettingsPage.ALL_LANGUAGES,
        SettingsPage.TYPING,
        SettingsPage.KEYS_LAYOUT,
        SettingsPage.VOICE,
        SettingsPage.VOICE_INSERT_LANGUAGE,
        SettingsPage.TRANSLATION,
        SettingsPage.DICTIONARY,
        SettingsPage.ACCOUNT,
        SettingsPage.APP_LANGUAGE,
        SettingsPage.ADVANCED,
        SettingsPage.ABOUT,
        -> listOf(SettingsDestination(page))
    }

    private val hosts: List<SettingsDestination?> = listOf<SettingsDestination?>(null) + SettingsPage.entries.flatMap(::hostsOf)

    private fun show() = compose.setContent {
        SettingsScreen(
            everything, repository,
            navigator = navigator,
            personalWords = FakePersonalWords(listOf(PersonalWord("en", "zekey", added = true), PersonalWord("en", "hello", added = false))),
            accountContent = { Text("Account page") },
            appVersion = "1.0",
            coreVersion = "0.1.0",
        )
    }

    private fun go(host: SettingsDestination?) {
        compose.runOnIdle {
            navigator.reset()
            if (host != null) navigator.open(host.page, host.arg)
        }
        compose.waitForIdle()
        if (host?.page == SettingsPage.DICTIONARY) compose.waitUntil(5_000) { SettingsKeys.DICTIONARY_CLEAR in rowIds() } // the words load
    }

    private fun rowIds(): List<String> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SettingsRowKey)).fetchSemanticsNodes().map { it.config[SettingsRowKey] }

    private val interactive = SemanticsMatcher("can be tapped, switched or dragged") {
        val c = it.config
        c.contains(SemanticsActions.OnClick) || c.contains(SemanticsProperties.ToggleableState) || c.contains(SemanticsActions.SetProgress)
    }

    private fun hasId(node: SemanticsNode): Boolean {
        var n: SemanticsNode? = node
        while (n != null) {
            if (n.config.contains(SettingsRowKey)) return true
            n = n.parent
        }
        return false
    }

    /** Why [node] needs no index entry, or null when it does. */
    private fun exemption(node: SemanticsNode): String? {
        val c = node.config
        val description = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        return when {
            // One option of a choice (language lists, typing mode cards, numerals, tabs, filter chips): the setting is the group.
            c.contains(SemanticsProperties.Selected) -> "a choice of a group"
            c.contains(SemanticsProperties.EditableText) -> "a text field"
            generateSequence(node) { it.parent }.any { it.config.getOrNull(SemanticsProperties.TestTag) == SETTINGS_SEARCH_TAG } ->
                "the hub's way into the search"
            description == "Back" || description == "Back to typing" -> "a back arrow"
            else -> null
        }
    }

    private fun describe(node: SemanticsNode): String {
        val c = node.config
        return "text=${c.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }} " +
            "description=${c.getOrNull(SemanticsProperties.ContentDescription)} tag=${c.getOrNull(SemanticsProperties.TestTag)}"
    }

    @Test fun everyRowOnEveryPageHasAnIndexEntryAndEveryEntryIsOnItsPage() {
        val all = SettingsIndex.all()
        val byId = all.associateBy { it.id }
        assertEquals("entry ids are unique", all.size, byId.size)
        show()
        val problems = ArrayList<String>()
        for (host in hosts) {
            go(host)
            val where = host?.key ?: "the hub"
            val ids = rowIds()
            ids.filter { id -> byId[id]?.hosts?.contains(host) != true }
                .forEach { problems += "$where: row \"$it\" has no index entry for this page" }
            all.filter { host in it.hosts && !it.hostOwned && it.id !in ids }
                .forEach { problems += "$where: index entry \"${it.id}\" is not on the page" }
            compose.onAllNodes(interactive).fetchSemanticsNodes()
                .filter { !hasId(it) && exemption(it) == null }
                .forEach { problems += "$where: a control without an index id: ${describe(it)}" }
        }
        assertTrue("\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun everyPageOfTheEnumIsRendered() {
        // hostsOf is an exhaustive `when`: a new SettingsPage fails to compile until it is handled. Here: the pages really covered.
        val covered = hosts.mapNotNull { it?.page }.toSet()
        assertEquals(SettingsPage.entries.toSet() - SettingsPage.SEARCH, covered)
    }

    /** The inline switch of a result writes exactly what the row on its page writes. */
    @Test fun anInlineToggleWritesTheSameSettingAsTheRowOnItsPage() {
        val entries = SettingsIndex.all().filter { it.toggle != null && !it.hostOwned }
        assertTrue("there are switch entries", entries.size >= 10)
        show()
        for (entry in entries) {
            val toggle = entry.toggle!!
            for (host in entry.hosts) {
                runBlocking { repository.update { everything } }
                val initial = runBlocking { repository.current() }
                go(host)
                compose.onNode(SemanticsMatcher.expectValue(SettingsRowKey, entry.id)).performClick()
                compose.waitUntil(5_000) { runBlocking { repository.current() } != initial }
                val expected = toggle.write(initial, !toggle.read(initial))
                assertEquals("${entry.id} on ${host?.key ?: "the hub"}", expected, runBlocking { repository.current() })
            }
        }
    }

    @Test fun aLanguageThatIsOffHasNoPerLanguageRowsAndItsRowLeadsToWhereItIsTurnedOn() {
        val settings = KeyboardSettings.DEFAULT.copy(
            languages = KeyboardSettings.DEFAULT.languages.map { if (it.languageCode == "ar") it.copy(enabled = false) else it },
        )
        assertTrue("ar" !in settings.enabledLanguages)
        val ids = SettingsIndex.visible(settings).associateBy { it.id }
        for (base in listOf(SettingsKeys.LANG_MODE, SettingsKeys.LANG_REMOVE, SettingsKeys.LANG_SUGGESTIONS)) {
            assertTrue("$base:ar", SettingsKeys.language(base, "ar") !in ids)
            assertTrue("$base:am", SettingsKeys.language(base, "am") in ids)
        }
        assertEquals(
            SettingsSearchTarget.Page(SettingsPage.ALL_LANGUAGES, null),
            ids.getValue(SettingsKeys.language(SettingsKeys.LANGUAGE_ROW, "ar")).target,
        )
        assertEquals(
            SettingsSearchTarget.Page(SettingsPage.LANGUAGE, "am"),
            ids.getValue(SettingsKeys.language(SettingsKeys.LANGUAGE_ROW, "am")).target,
        )
    }

    private fun everyEntryIsTranslated() {
        val c = RuntimeEnvironment.getApplication()
        val english = c.createConfigurationContext(Configuration(c.resources.configuration).apply { setLocale(Locale.ENGLISH) })
        for (entry in SettingsIndex.all()) {
            val title = entry.title.resolve(c)
            assertTrue("${entry.id}: no title", title.isNotBlank())
            val words = c.getString(entry.keywords)
            assertTrue("${entry.id}: needs at least three words", words.split(Regex("[,\u1363]")).count { it.isNotBlank() } >= 3)
            assertNotEquals("${entry.id}: keywords not translated", english.getString(entry.keywords), words)
            for (id in entry.path) assertTrue(c.getString(id).isNotBlank())
        }
    }

    @Test @Config(qualifiers = "am-w411dp-h3000dp")
    fun everyEntryHasTitleAndWordsInAmharic() = everyEntryIsTranslated()

    @Test @Config(qualifiers = "ti-w411dp-h3000dp")
    fun everyEntryHasTitleAndWordsInTigrinya() = everyEntryIsTranslated()

    @Test @Config(qualifiers = "om-w411dp-h3000dp")
    fun everyEntryHasTitleAndWordsInOromo() = everyEntryIsTranslated()
}
