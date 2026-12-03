package com.qalsmartkeyboard.ime

import com.qalsmartkeyboard.ime.userdict.WordLearningSink
import org.junit.Test

/** Temporary diagnostic: learning (3-pass), per mode. */
class SuggestionDiagnosticTest {
    private val all = EnabledLanguages { listOf("am", "ti", "om", "en", "ar") }

    private class Prefs : InMemoryModePreferences() {
        override val nextWordPredictions get() = true
        override fun autocorrect(language: String) = language == "en"
    }

    /** A sink that really learns on the 2nd sighting, backed by the engine overlay like production. */
    private fun learningSession(mode: TypingMode, engine: uniffi.qal_keyboard_core.KeyboardEngine): CoreTestEnv.Session {
        val seen = HashMap<String, Int>()
        val sink = WordLearningSink { lang, word, prev ->
            val n = (seen["$lang:$word"] ?: 0) + 1
            seen["$lang:$word"] = n
            if (n >= 2) {
                engine.learnUserWord(lang, word, prev)
                println("    LEARNED '$word' ($lang, after '$prev')")
            }
        }
        return CoreTestEnv.Session(languages = all, prefs = Prefs(), dictionary = sink, engine = engine).also { it.mode(mode) }
    }

    private fun CoreTestEnv.Session.typeRaw(s: String, tag: String) {
        println("=== $tag ===")
        for (ch in s) {
            tap(if (ch == ' ') key(KeyKind.SPACE) else Key(KeyKind.CHAR, ch.toString(), ch.toString()))
        }
        val cands = c.candidates.take(5).joinToString(" | ") { "[${it.kind}]${it.text}" }
        println("  after '$tag' field='${ed.text}' cand: $cands")
    }

    @Test fun englishLearningThreePass() {
        val s = learningSession(TypingMode("en", LayoutKind.ENGLISH), CoreTestEnv.freshEngine())
        s.typeRaw("zekarias ", "pass1")
        s.typeRaw("zekarias ", "pass2")
        s.typeRaw("zeka", "pass3 prefix — expect completion")
    }

    @Test fun phoneticLearningThreePass() {
        val s = learningSession(TypingMode("am", LayoutKind.PHONETIC), CoreTestEnv.freshEngine())
        s.typeRaw("zemena ", "pass1")
        s.typeRaw("zemena ", "pass2")
        s.typeRaw("zeme", "pass3 prefix — expect completion of ዘመና")
    }

    @Test fun qubeeLearningThreePass() {
        val s = learningSession(TypingMode("om", LayoutKind.QUBEE), CoreTestEnv.freshEngine())
        s.typeRaw("akkamilta ", "pass1")
        s.typeRaw("akkamilta ", "pass2")
        s.typeRaw("akka", "pass3 prefix — expect completion")
    }

    @Test fun arabicLearningThreePass() {
        val s = learningSession(TypingMode("ar", LayoutKind.ARABIC), CoreTestEnv.freshEngine())
        s.typeRaw("مرحبا ", "pass1")
        s.typeRaw("مرحبا ", "pass2")
        s.typeRaw("مرح", "pass3 prefix — expect completion")
    }

    @Test fun englishAutocorrectNowFires() {
        val s = learningSession(TypingMode("en", LayoutKind.ENGLISH), CoreTestEnv.freshEngine())
        println("=== 'teh'+space: expect committed 'the ' ===")
        for (ch in "teh ") s.tap(if (ch == ' ') s.key(KeyKind.SPACE) else Key(KeyKind.CHAR, ch.toString(), ch.toString()))
        println("  field='${s.ed.text}' (want 'the ')")
        println("=== 'thnak'+space: expect 'thank ' ===")
        for (ch in "thnak ") s.tap(if (ch == ' ') s.key(KeyKind.SPACE) else Key(KeyKind.CHAR, ch.toString(), ch.toString()))
        println("  field='${s.ed.text}'")
    }

    @Test fun correctionNoiseGone() {
        val s = learningSession(TypingMode("en", LayoutKind.ENGLISH), CoreTestEnv.freshEngine())
        println("=== 'z' and 'ze': expect NO junk corrections ===")
        for (ch in "ze") {
            s.tap(Key(KeyKind.CHAR, ch.toString(), ch.toString()))
            println("  '${s.ed.text}' cand: " + s.c.candidates.take(4).joinToString(" | ") { "[${it.kind}]${it.text}" })
        }
        println("=== 'hel': completions of expanded dictionary ===")
        for (ch in "hel") {
            s.tap(Key(KeyKind.CHAR, ch.toString(), ch.toString()))
        }
        println("  cand: " + s.c.candidates.take(5).joinToString(" | ") { "[${it.kind}]${it.text}" })
    }

    @Test fun fidelPendingConsonantCompletes() {
        val s = learningSession(TypingMode("am", LayoutKind.FIDEL), CoreTestEnv.freshEngine())
        println("=== S then L pending: expect completions (ስለ/ሰላም family via vowel orders) ===")
        s.consonant("S")
        println("  after S cand: " + s.c.candidates.take(4).joinToString(" | ") { "[${it.kind}]${it.text}" })
        s.vowel(1)
        println("  after vowel(1)=ሰ committed: " + s.c.candidates.take(4).joinToString(" | ") { "[${it.kind}]${it.text}" })
        s.consonant("L")
        println("  after L(pending) cand: " + s.c.candidates.take(4).joinToString(" | ") { "[${it.kind}]${it.text}" })
    }

    @Test fun nextWordUsesBigrams() {
        val s = learningSession(TypingMode("en", LayoutKind.ENGLISH), CoreTestEnv.freshEngine())
        println("=== 'how ' then strip: expect 'are' ranked high (bigram) ===")
        for (ch in "how ") s.tap(if (ch == ' ') s.key(KeyKind.SPACE) else Key(KeyKind.CHAR, ch.toString(), ch.toString()))
        println("  cand: " + s.c.candidates.take(5).joinToString(" | ") { "[${it.kind}]${it.text}" })
    }
}
