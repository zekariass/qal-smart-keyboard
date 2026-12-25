package com.qalsmartkeyboard.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.qalsmartkeyboard.ime.userdict.UserDictionary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One word of the personal dictionary: in which typing [language], and whether the user [added] it (else the keyboard learned it). */
data class PersonalWord(val language: String, val word: String, val added: Boolean)

/**
 * What the personal dictionary page reads and changes (A1.8, U3.6). In the app it is the keyboard's own [UserDictionary]
 * ([UserDictionaryWords]); tests give it a fake, since the JVM has no native core. Words are for the screen only, never logged.
 */
interface PersonalWordsSource {
    /** The typing languages the dictionary keeps words for, in display order. */
    val languages: List<String>

    /** Every word of every language (loading the stored dictionary first). Off the main thread. */
    suspend fun load(): List<PersonalWord>

    /** Adds [word] on purpose; false if it is not acceptable (empty, has a space, too long) or the dictionary is full. */
    suspend fun add(language: String, word: String): Boolean

    suspend fun forget(language: String, word: String)

    /** Removes the words learned from typing (and the learned word pairs) in every language, keeping the added ones; returns how many words went. */
    suspend fun clearLearned(): Int
}

/**
 * The keyboard's process-wide [UserDictionary] as a [PersonalWordsSource]: the same instance the keyboard service uses, so a
 * change is applied to a running keyboard at once. The dictionary is only opened when the page first needs it.
 */
class UserDictionaryWords(private val context: Context) : PersonalWordsSource {
    private val dictionary: UserDictionary by lazy { UserDictionary.get(context) }

    override val languages: List<String> get() = UserDictionary.LANGUAGES

    override suspend fun load(): List<PersonalWord> = withContext(Dispatchers.IO) {
        dictionary.load()
        UserDictionary.LANGUAGES.flatMap { language ->
            dictionary.entries(language).map { PersonalWord(language, it.word, it.added) }
        }
    }

    override suspend fun add(language: String, word: String): Boolean = withContext(Dispatchers.IO) { dictionary.add(language, word) }

    override suspend fun forget(language: String, word: String) {
        withContext(Dispatchers.IO) { dictionary.forget(language, word) }
    }

    override suspend fun clearLearned(): Int = withContext(Dispatchers.IO) { dictionary.clearLearned() }
}

@Composable
fun rememberUserDictionaryWords(): PersonalWordsSource {
    val context = LocalContext.current.applicationContext
    return remember(context) { UserDictionaryWords(context) }
}
