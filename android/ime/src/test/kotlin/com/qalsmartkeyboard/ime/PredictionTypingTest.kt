package com.qalsmartkeyboard.ime

import android.text.InputType
import com.qalsmartkeyboard.ime.packs.PackFile
import com.qalsmartkeyboard.ime.packs.PackManager
import com.qalsmartkeyboard.ime.packs.PackOrigin
import com.qalsmartkeyboard.ime.packs.PackTrust
import com.qalsmartkeyboard.ime.packs.TestPacks
import com.qalsmartkeyboard.ime.packs.TestSigner
import com.qalsmartkeyboard.ime.packs.VersionStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.qal_keyboard_core.Lexicon
import uniffi.qal_keyboard_core.WordEntry

/**
 * ADR 0039 end to end on the JVM: the real core with the bundled seed packs, the real controller and adapter, and a
 * fake editor (InputConnection). Replacing the current word, autocorrection and its one-tap undo, next-word predictions
 * after a space, spacing, the cursor context, the RTL strip, settings and sensitive fields. DRAFT data, synthetic text.
 */
class PredictionTypingTest {
    private val all = EnabledLanguages { listOf("am", "ti", "om", "en", "ar") }

    private companion object {
        val signer = TestSigner("test-covering")

        val coveringDictionary: ByteArray by lazy {
            val seed = Lexicon.fromBytes(TestPacks.artifactOf(File("src/main/assets/packs/en-dictionary.pack").readBytes()))
            val words = seed.suggest("", 100_000u).map { WordEntry(it.word, it.score) }
            val filler = (0 until 20_000).map { i ->
                WordEntry("qqzzqq" + (0..3).joinToString("") { d -> ('a' + (i / Math.pow(26.0, d.toDouble()).toInt() % 26)).toString() }, 1u)
            }
            signer.pack("en", "DICTIONARY", "9.0.0", Lexicon.fromEntries(words + filler).toBytes())
        }
    }

    private class Prefs(
        val next: Boolean = true,
        val correct: Boolean = true,
        val learn: Boolean = true,
    ) : InMemoryModePreferences() {
        override val nextWordPredictions get() = next
        override fun autocorrect(language: String) = correct && language == "en"
        override val learnWords get() = learn
    }

    private fun session(
        prefs: ModePreferences = Prefs(),
        type: Int = InputType.TYPE_CLASS_TEXT,
        mode: TypingMode = TypingMode("en", LayoutKind.ENGLISH),
        dictionary: com.qalsmartkeyboard.ime.userdict.WordLearningSink = com.qalsmartkeyboard.ime.userdict.WordLearningSink.None,
        engine: uniffi.qal_keyboard_core.KeyboardEngine = CoreTestEnv.engine,
    ) = CoreTestEnv.Session(type, languages = all, prefs = prefs, engine = engine, dictionary = dictionary).also { it.mode(mode) }

    private fun CoreTestEnv.Session.typeRaw(s: String) {
        for (ch in s) {
            tap(if (ch == ' ') key(KeyKind.SPACE) else Key(KeyKind.CHAR, ch.toString(), ch.toString()))
        }
    }

    private fun CoreTestEnv.Session.pick(text: String) {
        val i = c.candidates.indexOfFirst { it.text == text }
        assertTrue("$text not offered: ${c.candidates}", i >= 0)
        c.selectCandidate(i)
        ed.deliver(adapter)
    }

    private fun CoreTestEnv.Session.backspace() = tap(key(KeyKind.BACKSPACE))

    /**
     * An engine whose English dictionary is large enough for autocorrection (the seed words plus unrelated filler, in a
     * test-signed pack) and where the user has used "keyboard" often: a confident autocorrection target.
     */
    private fun engineKnowingKeyboard() = coveringEngine().also { e ->
        repeat(12) { assertTrue(e.learnUserWord("en", "keyboard", null)) }
    }

    private fun coveringEngine(): uniffi.qal_keyboard_core.KeyboardEngine {
        val tmp = Files.createTempDirectory("qal-covering").toFile().also { it.deleteOnExit() }
        return PackManager(
            trust = PackTrust.configured() + signer.trust,
            bundled = {
                CoreTestEnv.bundledFiles().filter { it.name != "en-dictionary.pack" } +
                    PackFile("en-dictionary.pack", PackOrigin.BUNDLED, { coveringDictionary })
            },
            installedDir = null,
            versions = VersionStore(File(tmp, "versions.txt")),
            log = {},
        ).load().engine
    }

    /** The shipped DRAFT dictionaries cannot tell a typo from a word they lack, so nothing typed is rewritten. */
    @Test fun theBundledSeedDictionaryNeverRewritesATypedWord() {
        val s = session(engine = CoreTestEnv.freshEngine())
        val typed = "cant thats whats thee dont god dad cat bag bus cell hell teh thnak "
        s.typeRaw(typed)
        assertEquals(typed, s.ed.text.toString())
    }

    @Test fun englishSuggestsAndAPickReplacesTheCurrentWordWithOneSpace() {
        val s = session()
        assertTrue(s.c.showCandidateStrip)
        s.typeRaw("hel")
        assertEquals("hel", s.ed.composing)
        assertEquals("hel", s.c.candidates.first().text)
        s.pick("hello")
        assertEquals("hello ", s.ed.text.toString())
        assertEquals("", s.ed.composing)
        // No double space, and punctuation attaches to the picked word.
        s.typeRaw(" ")
        assertEquals("hello ", s.ed.text.toString())
        s.typeRaw("how")
        s.pick("how")
        s.typeRaw("?")
        assertEquals("hello how?", s.ed.text.toString())
    }

    @Test fun nextWordAfterASpaceFromTheBigramPack() {
        val s = session()
        s.typeRaw("good ")
        assertEquals("morning", s.c.candidates.first().text)
        assertTrue(s.c.candidates.all { it.kind == SuggestionKind.PREDICTION })
        s.pick("morning")
        assertEquals("good morning ", s.ed.text.toString())
        // Off in the settings: no predictions.
        val off = session(prefs = Prefs(next = false))
        off.typeRaw("good ")
        assertTrue(off.c.candidates.isEmpty())
    }

    @Test fun autocorrectionOnSpaceIsMarkedAndBackspaceUndoesIt() {
        val s = session(engine = engineKnowingKeyboard())
        s.typeRaw("my keybaord")
        assertTrue(s.c.autocorrectIndex >= 0)
        assertEquals("keyboard", s.c.candidates[s.c.autocorrectIndex].text)
        s.typeRaw(" ")
        assertEquals("my keyboard ", s.ed.text.toString())
        s.backspace()
        assertEquals("my keybaord", s.ed.text.toString())
        assertEquals("keybaord", s.ed.composing)
        assertEquals(-1, s.c.autocorrectIndex)
        s.typeRaw(" ")
        assertEquals("my keybaord ", s.ed.text.toString())
        // Turned off in the settings: never corrected, still suggested.
        val off = session(prefs = Prefs(correct = false), engine = engineKnowingKeyboard())
        off.typeRaw("my keybaord")
        assertEquals(-1, off.c.autocorrectIndex)
        assertTrue(off.c.candidates.any { it.text == "keyboard" })
        off.typeRaw(" ")
        assertEquals("my keybaord ", off.ed.text.toString())
    }

    @Test fun noAutocorrectionInAddressNameAndNoSuggestionFields() {
        for (type in listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
        )) {
            val s = CoreTestEnv.Session(type, languages = all, prefs = Prefs(), engine = engineKnowingKeyboard())
            s.c.switchLanguage("en")
            s.typeRaw("my keybaord ")
            assertEquals("type $type", "my keybaord ", s.ed.text.toString())
        }
    }

    @Test fun passwordFieldsGetNoStripAndNoContextIsRead() {
        val s = CoreTestEnv.Session(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, languages = all, prefs = Prefs())
        s.ed.calls.clear()
        s.typeRaw("good ")
        assertFalse(s.c.showCandidateStrip)
        assertTrue(s.c.candidates.isEmpty())
        assertFalse(s.ed.calls.contains("getTextAfterCursor"))
    }

    @Test fun afterACursorMoveTheStripPredictsAndAPickRespectsTheSpaceThere() {
        val s = session()
        s.typeRaw("good  day")
        s.ed.userMovesCursor(5) // right after "good "
        s.ed.deliver(s.adapter)
        assertEquals("morning", s.c.candidates.first().text)
        s.pick("morning")
        // A space already follows: none is added.
        assertEquals("good morning day", s.ed.text.toString())
    }

    @Test fun phoneticPredictsTheNextWordAfterASpace() {
        val s = session(mode = TypingMode("am", LayoutKind.PHONETIC))
        s.type("selam ")
        assertEquals("ነው", s.c.candidates.first().text)
        assertEquals(SuggestionKind.PREDICTION, s.c.candidates.first().kind)
        s.pick("ነው")
        assertEquals("ሰላም ነው ", s.ed.text.toString())
    }

    @Test fun fidelGridShowsCompletionsAndAPickReplacesTheTypedLetters() {
        val s = session(mode = TypingMode("am", LayoutKind.FIDEL))
        assertTrue(s.c.showCandidateStrip)
        fun form(series: String, text: String) =
            s.c.layout.rows.flatten().first { it.kind == KeyKind.FIDEL_CONSONANT && it.text == series }.popup.first { it.text == text }
        s.pick(form("S", "ሰ"))
        s.pick(form("L", "ላ"))
        assertEquals("ሰላ", s.ed.text.toString())
        s.pick("ሰላም")
        assertEquals("ሰላም ", s.ed.text.toString())
    }

    @Test fun arabicLearnsAndSuggestsTheUsersOwnWordsWithAMirroredStrip() {
        val engine = CoreTestEnv.freshEngine()
        assertTrue(engine.learnUserWord("ar", "كتاب", null))
        val s = session(mode = TypingMode("ar", LayoutKind.ARABIC), engine = engine)
        assertTrue(s.c.candidatesRtl && s.c.showCandidateStrip)
        assertFalse(s.c.candidatesAreDraft) // the user's own words, not DRAFT data
        s.typeRaw("كت")
        assertTrue(s.c.candidates.any { it.text == "كتاب" })
        assertEquals(-1, s.c.autocorrectIndex)
        s.pick("كتاب")
        assertEquals("كتاب ", s.ed.text.toString())
    }

    @Test fun learningCanBeSwitchedOff() {
        val learned = ArrayList<String>()
        val sink = com.qalsmartkeyboard.ime.userdict.WordLearningSink { _, w, _ -> learned += w }
        val on = session(dictionary = sink)
        on.typeRaw("zebra zebra ")
        assertEquals(listOf("zebra", "zebra"), learned)
        learned.clear()
        val off = session(prefs = Prefs(learn = false), dictionary = sink)
        off.typeRaw("zebra zebra ")
        assertTrue(learned.isEmpty())
    }
}
