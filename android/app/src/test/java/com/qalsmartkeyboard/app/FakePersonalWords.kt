package com.qalsmartkeyboard.app

/** A [PersonalWordsSource] in memory, for JVM tests (the real one needs the native core). Records what the page asked of it. */
class FakePersonalWords(
    words: List<PersonalWord> = emptyList(),
    override val languages: List<String> = listOf("am", "ti", "om", "en", "ar"),
) : PersonalWordsSource {
    val words: MutableList<PersonalWord> = words.toMutableList()
    val forgotten = mutableListOf<Pair<String, String>>()
    var clearLearnedCalls = 0

    override suspend fun load(): List<PersonalWord> = words.toList()

    override suspend fun add(language: String, word: String): Boolean {
        if (word.isEmpty() || word.any { it.isWhitespace() }) return false
        words.removeAll { it.language == language && it.word == word }
        words += PersonalWord(language, word, added = true)
        return true
    }

    override suspend fun forget(language: String, word: String) {
        forgotten += language to word
        words.removeAll { it.language == language && it.word == word }
    }

    override suspend fun clearLearned(): Int {
        clearLearnedCalls++
        val learned = words.count { !it.added }
        words.removeAll { !it.added }
        return learned
    }
}
