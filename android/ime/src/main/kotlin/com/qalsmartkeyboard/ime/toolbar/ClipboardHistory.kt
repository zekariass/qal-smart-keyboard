package com.qalsmartkeyboard.ime.toolbar

/** One remembered clip. [id] is stable while it is kept (delete and paste refer to it); [atMs] when it was copied. */
class Clip(val id: Long, val text: String, val atMs: Long)

/**
 * The clipboard panel's history (ADR 0035): text the user copied while the keyboard process is alive.
 *
 * Privacy rules, all enforced here or by its only caller ([SystemClipboardSource]):
 * - **Memory only.** Nothing is written to disk, synced, logged or sent; the history dies with the process, and
 *   [clear] (Clear all, the setting turned off) drops it at once.
 * - **Short-lived.** A clip is dropped [TTL_MS] after it was copied; at most [MAX_ITEMS] are kept, newest first.
 * - **Never sensitive.** The caller skips clips marked `EXTRA_IS_SENSITIVE` and clips copied while a password or
 *   incognito field is focused; here empty, blank and oversized ([MAX_CHARS]) texts are refused.
 * - Copying the same text again moves it to the top instead of adding a duplicate.
 * - **Pin (U2.4, the redesign's one addition).** The person can pin up to [MAX_PINNED] clips; a pinned clip is the only one
 *   that outlives [TTL_MS], and newer copies never evict it. It is still memory only: Clear all, the setting turned off
 *   and the end of the process drop it like any other clip. Sensitive clips never enter the history, so they cannot be pinned.
 */
class ClipboardHistory(private val clock: () -> Long = System::currentTimeMillis) {
    private val items = ArrayList<Clip>()
    private val pinned = HashSet<Long>()
    private var nextId = 1L

    /** Remembers [text] as the newest clip. False when it is refused (blank or too long). */
    fun add(text: String): Boolean {
        if (text.isBlank() || text.length > MAX_CHARS) return false
        val now = clock()
        prune(now)
        // Copying a pinned clip again leaves it where it is, pinned.
        if (items.any { it.text == text && it.id in pinned }) return true
        items.removeAll { it.text == text }
        items.add(0, Clip(nextId++, text, now))
        while (items.size > MAX_ITEMS) {
            val last = items.indexOfLast { it.id !in pinned }
            if (last < 0) break
            items.removeAt(last)
        }
        return true
    }

    /** The kept clips, newest first (expired ones are dropped first). */
    fun items(): List<Clip> {
        prune(clock())
        return items.toList()
    }

    fun find(id: Long): Clip? = items().firstOrNull { it.id == id }

    fun remove(id: Long): Boolean {
        pinned.remove(id)
        return items.removeAll { it.id == id }
    }

    /** Clear all (and the setting turned off): pinned clips go too. */
    fun clear() {
        items.clear()
        pinned.clear()
    }

    /** Whether clip [id] is pinned. */
    fun isPinned(id: Long): Boolean = id in pinned

    /** Pins clip [id]. False when there is no such clip or [MAX_PINNED] clips are pinned already. */
    fun pin(id: Long): Boolean {
        prune(clock())
        if (id in pinned) return true
        if (items.none { it.id == id } || pinned.size >= MAX_PINNED) return false
        pinned += id
        return true
    }

    fun unpin(id: Long) {
        pinned.remove(id)
    }

    /** Pins an unpinned clip or unpins a pinned one; false when a pin was refused (the cap). */
    fun togglePin(id: Long): Boolean {
        if (id in pinned) {
            unpin(id)
            return true
        }
        return pin(id)
    }

    /** Drops the unpinned clips older than [TTL_MS]. Also called when the keyboard is shown or hidden. */
    fun prune(now: Long = clock()) {
        items.removeAll { it.id !in pinned && (now - it.atMs >= TTL_MS || now < it.atMs) }
    }

    val isEmpty: Boolean get() = items().isEmpty()

    companion object {
        const val MAX_ITEMS = 20

        /** At most this many clips can be pinned. */
        const val MAX_PINNED = 3
        const val TTL_MS = 60L * 60_000

        /** Longer clips are not kept (they would be impractical to show and costly to hold); pasting them works from the app. */
        const val MAX_CHARS = 20_000
    }
}
