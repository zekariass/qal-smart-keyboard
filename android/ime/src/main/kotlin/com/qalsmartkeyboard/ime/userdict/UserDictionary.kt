package com.qalsmartkeyboard.ime.userdict

import android.content.Context
import android.util.Log
import com.qalsmartkeyboard.data.secure.EncryptedFileStore
import com.qalsmartkeyboard.data.secure.KeystoreKeys
import com.qalsmartkeyboard.data.secure.StoreRead
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import uniffi.qal_keyboard_core.KeyboardEngine
import uniffi.qal_keyboard_core.Lexicon
import uniffi.qal_keyboard_core.Ranker

/** A word of the personal dictionary: [added] by the user on purpose, or else learned from typing. */
data class UserWord(val word: String, val added: Boolean)

/**
 * The user's personal dictionary: words added or learned per language, plus learned word pairs
 * (A1.8, SD 7.4). Local only: nothing here touches the network; sync is a later, consented
 * feature (`DICTIONARY_SYNC`).
 *
 * Design:
 * - The canonical copy is a user-overlay-only core `Lexicon` + `Ranker` per language, so word
 *   validation, NFC folding, caps and the byte formats are the core's, and the settings screen
 *   can list and edit words with no engine running.
 * - When the engine is [attach]ed (after the packs load) every change is also applied to it, so
 *   a learned word is suggested at once; the overlay is re-imported into the engine on attach.
 * - Persistence: one encrypted file per language ([EncryptedFileStore], AES-256-GCM, Keystore key).
 *   Changes are saved after [debounceMs] in the background, on [saveSoon] (field finished) and
 *   on [flush] (service destroyed). A missing file starts empty; an unreadable or undecryptable
 *   one also starts empty and only its reason code is logged (never any word). That language is
 *   reported by [lostLanguages] (kept in a marker file across restarts) until [acknowledgeLoss],
 *   so sync does not mistake the missing words for deletions.
 * - A typed word is learned on its second sighting, not its first (ADR 0007 D18). Until then it is
 *   a pending entry: a per-language count of sightings, bounded to [MAX_PENDING] words (oldest
 *   evicted), kept in the same encrypted file so a sighting before a restart still counts after it.
 *   An explicit add is immediate; forget and clear also drop the pending entries they cover.
 * - The overlay tells words the user added ([add]; "My words") from words the keyboard learned from typing
 *   ([entries], [clearLearned]): a set of added words is kept in the same file. An older file without it counts
 *   the words never used since they were added as added, and the rest as learned.
 * - Until [load] has run (or if there is no [store]: Keystore unavailable) changes are kept in
 *   memory only; nothing is ever written unencrypted.
 *
 * Thread-safe. One instance per process ([get]): the keyboard service and the settings screen share it.
 */
class UserDictionary(
    private val store: EncryptedFileStore?,
    private val scheduler: ScheduledExecutorService,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val log: (String) -> Unit = {},
) : WordLearningSink {
    private class Overlay(val lexicon: Lexicon = Lexicon.newEmpty()) {
        val ranker: Ranker = Ranker(lexicon)

        /** Typed words not yet learned: NFC word to sightings so far, oldest first. */
        val pending = LinkedHashMap<String, Int>()

        /** The words the user added on purpose ([add]); every other word of the overlay was learned from typing. NFC. */
        val mine = HashSet<String>()
    }

    private val lock = Any()
    private val overlays = HashMap<String, Overlay>()
    private val dirty = HashSet<String>()

    /** Languages whose stored words were lost and not yet acknowledged. */
    private val lost = HashSet<String>()

    /** The part of [lost] whose marker file is not written yet; it is written before the damaged file is replaced. */
    private val unmarked = HashSet<String>()
    private var loaded = false
    private var engine: KeyboardEngine? = null
    private var pending: ScheduledFuture<*>? = null
    private val saveLock = Any()

    /** True once [load] has finished (the overlay then accepts changes). */
    val isLoaded: Boolean get() = synchronized(lock) { loaded }

    /** Reads the stored overlays. Call off the main thread; idempotent. */
    fun load() {
        synchronized(lock) {
            if (loaded) return
            for (lang in LANGUAGES) {
                val overlay = Overlay()
                overlays[lang] = overlay
                val s = store
                if (s == null) {
                    lost += lang // nothing can be kept: every start is a start without the stored words
                    continue
                }
                if (s.read(lostName(lang)) != StoreRead.Missing) lost += lang
                when (val r = s.read(fileName(lang))) {
                    StoreRead.Missing -> {}
                    is StoreRead.Corrupt -> {
                        log("user dictionary $lang unusable: ${r.reason}; starting empty")
                        markLost(lang)
                        dirty += lang // overwrite the bad file with the (empty) state on the next save
                    }
                    is StoreRead.Ok -> if (!decodeInto(overlay, r.bytes)) {
                        log("user dictionary $lang unusable: INVALID_DATA; starting empty")
                        overlays[lang] = Overlay()
                        markLost(lang)
                        dirty += lang
                    }
                }
            }
            loaded = true
        }
    }

    private fun markLost(language: String) {
        lost += language
        unmarked += language
    }

    /** The languages whose stored words could not be read back and that [acknowledgeLoss] has not cleared. */
    fun lostLanguages(): Set<String> = synchronized(lock) { lost.toSet() }

    /** Whoever tracked the words of [language] elsewhere (sync) has reset what it knew. Call off the main thread. */
    fun acknowledgeLoss(language: String) {
        synchronized(saveLock) {
            synchronized(lock) {
                lost -= language
                unmarked -= language
            }
            store?.delete(lostName(language))
        }
    }

    /** Hands the overlays to the engine and keeps it updated. Call after [load] and the packs. */
    fun attach(engine: KeyboardEngine) {
        synchronized(lock) {
            this.engine = engine
            for (lang in LANGUAGES) {
                val o = overlays[lang] ?: continue
                try {
                    engine.importUserData(lang, o.lexicon.exportUserDictionary(), o.ranker.exportUserBigrams())
                } catch (e: Exception) {
                    log("user dictionary $lang not applied: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    /** The engine is going away (service destroyed). */
    fun detach(engine: KeyboardEngine) {
        synchronized(lock) { if (this.engine === engine) this.engine = null }
    }

    // ------------------------------------------------------------------ editing

    /**
     * A committed word typed by the user (a sighting). A word already in the user dictionary is
     * learned at once (one more use, and the pair with [previous]). Any other word becomes or
     * stays pending and is learned on its [LEARN_AFTER_SIGHTINGS]th sighting.
     */
    override fun learn(language: String, word: String, previous: String?) {
        mutate(language) { o, e ->
            val key = pendingKey(word)
            if (!o.lexicon.contains(word)) {
                val sightings = (o.pending[key] ?: 0) + 1
                if (sightings < LEARN_AFTER_SIGHTINGS) {
                    o.pending[key] = sightings
                    trimPending(o)
                    return@mutate true
                }
            }
            val hadPending = o.pending.remove(key) != null
            if (!o.lexicon.learnWord(word)) return@mutate hadPending
            if (previous != null) o.ranker.learnBigram(previous, word)
            live(e) { it.learnUserWord(language, word, previous) }
            true
        }
    }

    /** Explicit add (immediate). False if the word is not acceptable (empty, too long, whitespace) or the overlay is full. */
    override fun add(language: String, word: String): Boolean {
        var added = false
        mutate(language) { o, e ->
            added = o.lexicon.addUserWord(word)
            val hadPending = o.pending.remove(pendingKey(word)) != null
            if (added) {
                o.mine += pendingKey(word)
                live(e) { it.addUserWord(language, word) }
            }
            added || hadPending
        }
        return added
    }

    /** Deletes a word the user added or learned, and any pending sightings of it. Words of the shipped dictionary stay. */
    fun forget(language: String, word: String): Boolean {
        var removed = false
        mutate(language) { o, e ->
            removed = o.lexicon.forgetUserWord(word)
            o.mine.remove(pendingKey(word))
            if (removed) live(e) { it.forgetUserWord(language, word) }
            val hadPending = o.pending.remove(pendingKey(word)) != null
            removed || hadPending
        }
        return removed
    }

    /** "Clear all" for one language (words, learned pairs and pending sightings). */
    fun clear(language: String) {
        mutate(language) { o, e ->
            o.lexicon.clearUserDictionary()
            o.ranker.clearUserBigrams()
            o.pending.clear()
            o.mine.clear()
            live(e) { it.clearUserData(language) }
            true
        }
    }

    fun clearAll() = LANGUAGES.forEach { clear(it) }

    /**
     * "Clear learned words" for one language: the words learned from typing, the learned word pairs and the pending
     * sightings go; the words the user added stay. Returns how many learned words were removed.
     */
    fun clearLearned(language: String): Int {
        var removed = 0
        mutate(language) { o, e ->
            val learned = o.lexicon.userWords().filter { it !in o.mine }
            learned.forEach { o.lexicon.forgetUserWord(it) }
            o.ranker.clearUserBigrams()
            o.pending.clear()
            removed = learned.size
            // The engine has no "forget the learned pairs" call: hand it the overlay as it is now (as [attach] does).
            live(e) { it.importUserData(language, o.lexicon.exportUserDictionary(), o.ranker.exportUserBigrams()) }
            true
        }
        return removed
    }

    /** [clearLearned] for every language; returns how many learned words were removed. */
    fun clearLearned(): Int = LANGUAGES.sumOf { clearLearned(it) }

    /** The words of [language], alphabetical (empty before [load]). */
    fun words(language: String): List<String> = synchronized(lock) { overlays[language]?.lexicon?.userWords() ?: emptyList() }

    /** The words of [language], alphabetical, each marked as added by the user or learned from typing (empty before [load]). */
    fun entries(language: String): List<UserWord> = synchronized(lock) {
        val o = overlays[language] ?: return emptyList()
        o.lexicon.userWords().map { UserWord(it, added = it in o.mine) }
    }

    /** How many words of [language] were learned from typing. */
    fun learnedCount(language: String): Int = synchronized(lock) {
        val o = overlays[language] ?: return 0
        o.lexicon.userWords().count { it !in o.mine }
    }

    /** Applies a change to the live engine; an engine that was closed meanwhile is dropped, the overlay stays canonical. */
    private inline fun live(e: KeyboardEngine?, change: (KeyboardEngine) -> Unit) {
        if (e == null) return
        try {
            change(e)
        } catch (_: Exception) {
            if (engine === e) engine = null
        }
    }

    /** Applies [change] under the lock; the block returns true if it changed the stored state. */
    private inline fun mutate(language: String, change: (Overlay, KeyboardEngine?) -> Boolean): Boolean {
        val changed = synchronized(lock) {
            if (!loaded) return false
            val o = overlays[language] ?: return false
            change(o, engine).also { if (it) dirty += language }
        }
        if (changed) scheduleSave(debounceMs)
        return changed
    }

    /** Drops the oldest pending words beyond [MAX_PENDING]. */
    private fun trimPending(o: Overlay) {
        while (o.pending.size > MAX_PENDING) o.pending.remove(o.pending.keys.first())
    }

    // ------------------------------------------------------------------ persistence

    /** Saves on the background thread now (field finished, app backgrounded). */
    fun saveSoon() = scheduleSave(0)

    /** Saves on the calling thread and waits (service destroyed). */
    fun flush() {
        synchronized(lock) { pending?.cancel(false); pending = null }
        persist()
    }

    private fun scheduleSave(delayMs: Long) {
        synchronized(lock) {
            if (dirty.isEmpty() || store == null) return
            pending?.cancel(false)
            pending = try {
                scheduler.schedule({ persist() }, delayMs, TimeUnit.MILLISECONDS)
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                null
            }
        }
    }

    private fun persist() {
        val s = store ?: return
        synchronized(saveLock) {
            val snapshot = synchronized(lock) {
                val langs = dirty.toList()
                dirty.clear()
                langs.map { it to encode(overlays.getValue(it)) }
            }
            for ((lang, bytes) in snapshot) {
                try {
                    if (synchronized(lock) { lang in unmarked }) {
                        s.write(lostName(lang), ByteArray(0))
                        synchronized(lock) { unmarked -= lang }
                    }
                    s.write(fileName(lang), bytes)
                } catch (e: Exception) {
                    // IOException or a cipher/Keystore failure: keep the change and try again later.
                    log("user dictionary $lang not saved: ${e.javaClass.simpleName}")
                    synchronized(lock) { dirty += lang }
                }
            }
        }
    }

    // ------------------------------------------------------------------ file content

    /**
     * `"QUF3" | int dictLength | dictionary | int bigramLength | bigrams | int pendingCount | (int len | word | int sightings)*
     * | int addedCount | (int len | word)*` (core "QUD1" and "QBG1" payloads). A "QUF2" file (no added-words block) and a
     * "QUF1" file (no pending block either) still load.
     */
    private fun encode(o: Overlay): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.write(MAGIC)
            val dict = o.lexicon.exportUserDictionary()
            d.writeInt(dict.size)
            d.write(dict)
            val big = o.ranker.exportUserBigrams()
            d.writeInt(big.size)
            d.write(big)
            d.writeInt(o.pending.size)
            for ((word, sightings) in o.pending) {
                val bytes = word.toByteArray(Charsets.UTF_8)
                d.writeInt(bytes.size)
                d.write(bytes)
                d.writeInt(sightings)
            }
            d.writeInt(o.mine.size)
            for (word in o.mine) {
                val bytes = word.toByteArray(Charsets.UTF_8)
                d.writeInt(bytes.size)
                d.write(bytes)
            }
        }
        return out.toByteArray()
    }

    private fun decodeInto(o: Overlay, bytes: ByteArray): Boolean = try {
        DataInputStream(ByteArrayInputStream(bytes)).use { d ->
            val magic = ByteArray(MAGIC.size).also { d.readFully(it) }
            val withAdded = magic.contentEquals(MAGIC)
            val withPending = withAdded || magic.contentEquals(MAGIC_V2)
            if (!withPending && !magic.contentEquals(MAGIC_V1)) return false
            val dict = readBlock(d, bytes.size) ?: return false
            val big = readBlock(d, bytes.size) ?: return false
            val pending = if (withPending) readPending(d) ?: return false else LinkedHashMap<String, Int>()
            val added = if (withAdded) readAdded(d) ?: return false else null
            if (d.read() != -1) return false
            o.lexicon.importUserDictionary(dict)
            o.ranker.importUserBigrams(big)
            o.pending.clear()
            o.pending.putAll(pending)
            val words = o.lexicon.userWords()
            o.mine.clear()
            // An older file did not record who added a word: one never used since it was added counts as added.
            if (added != null) o.mine.addAll(words.filter { it in added }) else o.mine.addAll(words.filter { o.lexicon.wordScore(it) == 0u })
            true
        }
    } catch (_: IOException) {
        false
    } catch (_: Exception) {
        false // core rejected the payload (malformed)
    }

    private fun readBlock(d: DataInputStream, max: Int): ByteArray? {
        val n = d.readInt()
        if (n < 0 || n > max) return null
        return ByteArray(n).also { d.readFully(it) }
    }

    /** The pending block, in stored (oldest-first) order; null if malformed. */
    private fun readPending(d: DataInputStream): LinkedHashMap<String, Int>? {
        val n = d.readInt()
        if (n < 0 || n > MAX_PENDING) return null
        val out = LinkedHashMap<String, Int>()
        repeat(n) {
            val len = d.readInt()
            if (len <= 0 || len > MAX_PENDING_WORD_BYTES) return null
            val word = String(ByteArray(len).also { d.readFully(it) }, Charsets.UTF_8)
            val sightings = d.readInt()
            if (sightings !in 1 until LEARN_AFTER_SIGHTINGS || pendingKey(word) != word || out.put(word, sightings) != null) return null
        }
        return out
    }

    /** The added-words block; null if malformed. */
    private fun readAdded(d: DataInputStream): Set<String>? {
        val n = d.readInt()
        if (n < 0 || n > MAX_ADDED) return null
        val out = HashSet<String>()
        repeat(n) {
            val len = d.readInt()
            if (len <= 0 || len > MAX_PENDING_WORD_BYTES) return null
            out += String(ByteArray(len).also { d.readFully(it) }, Charsets.UTF_8)
        }
        return out
    }

    companion object {
        val LANGUAGES = listOf("am", "ti", "om", "en", "ar")
        const val DEFAULT_DEBOUNCE_MS = 5_000L

        /** A typed word is learned on this sighting (ADR 0007 D18). */
        const val LEARN_AFTER_SIGHTINGS = 2

        /** Most pending (typed, not yet learned) words kept per language; the oldest is evicted. */
        const val MAX_PENDING = 2_000
        private const val MAX_PENDING_WORD_BYTES = 256
        private const val MAX_ADDED = 50_000

        private val MAGIC = "QUF3".toByteArray(Charsets.US_ASCII)
        private val MAGIC_V2 = "QUF2".toByteArray(Charsets.US_ASCII)
        private val MAGIC_V1 = "QUF1".toByteArray(Charsets.US_ASCII)
        private fun pendingKey(word: String): String = Normalizer.normalize(word, Normalizer.Form.NFC)
        private const val KEY_ALIAS = "qal.userdict.v1"
        private const val TAG = "QalUserDict"

        fun fileName(language: String) = "userdict-$language"

        private fun lostName(language: String) = "userdict-$language-lost"

        @Volatile
        private var instance: UserDictionary? = null

        /** The process-wide instance, stored under `noBackupFilesDir` (a backup could not restore the Keystore key anyway). */
        fun get(context: Context): UserDictionary = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(context: Context): UserDictionary {
            val store = try {
                EncryptedFileStore(File(context.noBackupFilesDir, "userdict"), KeystoreKeys.aesGcm(KEY_ALIAS))
            } catch (e: Exception) {
                Log.e(TAG, "no encrypted storage: ${e.javaClass.simpleName}")
                null
            }
            val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "qal-userdict").apply { isDaemon = true } }
            return UserDictionary(store, scheduler) { Log.w(TAG, it) }
        }
    }
}
