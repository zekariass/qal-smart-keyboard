package com.qalsmartkeyboard.ime.ai

import com.qalsmartkeyboard.ime.ai.AiDiff.Kind.ADDED
import com.qalsmartkeyboard.ime.ai.AiDiff.Kind.REMOVED
import com.qalsmartkeyboard.ime.ai.AiDiff.Kind.SAME
import com.qalsmartkeyboard.ime.ai.AiDiff.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** U2.1 C: "Show changes" marks removed and added words, computed on the device, word by word, in every script. */
class AiDiffTest {
    /** Removing every removed run and keeping the rest gives the result; keeping removed and dropping added, the original. */
    private fun assertRebuilds(original: String, result: String, s: List<Segment>) {
        assertEquals("the result", result, s.filter { it.kind != REMOVED }.joinToString("") { it.text })
        assertEquals("the original", original, s.filter { it.kind != ADDED }.joinToString("") { it.text })
    }

    @Test fun theFigmaExampleMarksTheChangedWordsAsRuns() {
        val original = "hey can you send me the report before friday because i need to review it before the meeting"
        val result = "Could you send me the report before Friday? I need to review it before the meeting."
        val s = AiDiff.diff(original, result)
        assertRebuilds(original, result, s)
        assertEquals(Segment(REMOVED, "hey can"), s[0])
        assertEquals(Segment(ADDED, "Could"), s[1])
        assertTrue(s.contains(Segment(REMOVED, "friday because i")))
        assertTrue(s.contains(Segment(ADDED, "Friday? I")))
        assertEquals("the full stop is a changed last word", Segment(ADDED, "meeting."), s.last())
        assertEquals(Segment(REMOVED, "meeting"), s[s.size - 2])
        assertEquals("hey can friday because i meeting / Could Friday? I meeting.", 6 to 4, AiDiff.counts(s))
    }

    @Test fun identicalTextIsOneUnchangedRun() {
        assertEquals(listOf(Segment(SAME, "ሰላም ነው")), AiDiff.diff("ሰላም ነው", "ሰላም ነው"))
        assertEquals(emptyList<Segment>(), AiDiff.diff("", ""))
        assertEquals(listOf(Segment(ADDED, "new")), AiDiff.diff("", "new"))
        assertEquals(listOf(Segment(REMOVED, "old")), AiDiff.diff("old", ""))
    }

    @Test fun geEzWithSpacesDiffsWordByWord() {
        val original = "ነገ ስብሰባ አለ ብዬ አስባለሁ"
        val result = "ነገ ስብሰባ አለን ብዬ አስባለሁ።"
        val s = AiDiff.diff(original, result)
        assertRebuilds(original, result, s)
        assertEquals(Segment(SAME, "ነገ ስብሰባ "), s[0])
        assertTrue(s.contains(Segment(REMOVED, "አለ")))
        assertTrue(s.contains(Segment(ADDED, "አለን")))
        // The Ethiopic full stop is a separator of its own: "አስባለሁ" is kept, "።" added.
        assertEquals(Segment(ADDED, "።"), s.last())
        assertEquals(1 to 1, AiDiff.counts(s))
    }

    @Test fun geEzWithTheTraditionalWordMarkSplitsOnIt() {
        assertEquals(listOf("ሰላም", "፡", "ነው", "።"), AiDiff.tokens("ሰላም፡ነው።"))
        val s = AiDiff.diff("ሰላም፡ነው።", "ሰላም፡ናቸው።")
        assertRebuilds("ሰላም፡ነው።", "ሰላም፡ናቸው።", s)
        assertEquals(listOf(Segment(SAME, "ሰላም፡"), Segment(REMOVED, "ነው"), Segment(ADDED, "ናቸው"), Segment(SAME, "።")), s)
    }

    @Test fun tigrinyaAndOromoKeepTheirApostrophesAndPunctuationInTheWord() {
        val s = AiDiff.diff("Akkam jirta? Bu'aa gaarii", "Akkam jirtu? Bu'aa gaarii dha.")
        assertRebuilds("Akkam jirta? Bu'aa gaarii", "Akkam jirtu? Bu'aa gaarii dha.", s)
        assertTrue(s.contains(Segment(REMOVED, "jirta?")))
        assertTrue(s.contains(Segment(ADDED, "jirtu?")))
        val ti = AiDiff.diff("ከመይ ኣለኹም", "ከመይ ኣለኹም፧")
        assertRebuilds("ከመይ ኣለኹም", "ከመይ ኣለኹም፧", ti)
        assertEquals(Segment(ADDED, "፧"), ti.last())
    }

    @Test fun aHugeTextFallsBackToOldThenNewWithoutBuildingTheTable() {
        val original = "word ".repeat(AiDiff.MAX_TOKENS)
        val result = "other ".repeat(10)
        val s = AiDiff.diff(original, result)
        assertEquals(listOf(Segment(REMOVED, original), Segment(ADDED, result)), s)
    }
}
