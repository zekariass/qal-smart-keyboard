package com.qalsmartkeyboard.ime

import android.text.InputType
import com.qalsmartkeyboard.ime.userdict.WordLearningSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A value from the vault goes into the field without passing the composer or the word learner (ADR 0051): it is never
 * learned, never the "previous word" of a learned word, and leaves no candidates. Drives the real core.
 */
class SecretCommitterTest {
    private class Learned : WordLearningSink {
        val words = ArrayList<Triple<String, String, String?>>()
        override fun learn(language: String, word: String, previous: String?) {
            words += Triple(language, word, previous)
        }
    }

    private fun session(type: Int, learned: Learned) =
        CoreTestEnv.Session(type, languages = { listOf("en") }, dictionary = learned)

    private fun committer(s: CoreTestEnv.Session, commits: MutableList<String>) = SecretCommitter(
        s.c,
        commit = { text ->
            commits += text.toString()
            s.ed.commitText(text.toString())
        },
        afterCommit = { s.adapter.editedExternally() },
    )

    @Test fun theValueIsCommittedAsIsAndNeverLearned() {
        val learned = Learned()
        val s = session(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, learned)
        val commits = ArrayList<String>()
        s.type("me ")
        val secret = "alice.secret@example.com".toCharArray()
        assertTrue(committer(s, commits).commit(secret))
        s.ed.deliver(s.adapter)
        assertEquals(listOf("alice.secret@example.com"), commits)
        assertTrue(s.ed.text.toString().endsWith("alice.secret@example.com"))
        assertEquals("", s.ed.composing)
        assertTrue(s.c.candidates.isEmpty())
        s.type(" next ")
        val all = learned.words.flatMap { listOf(it.second, it.third.orEmpty()) }
        assertFalse(all.any { it.contains("alice") || it.contains("secret") })
    }

    @Test fun whatWasTypedBeforeTheTapGoesInFirstAsTyped() {
        val learned = Learned()
        val s = session(InputType.TYPE_CLASS_TEXT, learned)
        val commits = ArrayList<String>()
        s.type("hello wor")
        assertTrue(committer(s, commits).commit("Pa55word!".toCharArray()))
        s.ed.deliver(s.adapter)
        assertEquals("hello worPa55word!", s.ed.text.toString())
        s.type(" again ")
        assertTrue(learned.words.none { it.second.contains("Pa55") || it.third.orEmpty().contains("Pa55") })
        // The word after the value does not get it, or the open word before it, as its previous word.
        assertTrue(learned.words.filter { it.second == "again" }.all { it.third == null })
    }

    @Test fun anEmptyValueOrARefusingEditorIsReported() {
        val s = session(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, Learned())
        val c = SecretCommitter(s.c, commit = { false }, afterCommit = {})
        assertFalse(c.commit(CharArray(0)))
        assertFalse(c.commit("x".toCharArray()))
        val throwing = SecretCommitter(s.c, commit = { throw IllegalStateException("dead connection") }, afterCommit = {})
        assertFalse(throwing.commit("x".toCharArray()))
    }
}
