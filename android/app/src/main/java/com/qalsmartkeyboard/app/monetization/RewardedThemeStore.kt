package com.qalsmartkeyboard.app.monetization

import com.qalsmartkeyboard.data.secure.EncryptedFileStore
import com.qalsmartkeyboard.data.secure.StoreRead
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device cache of backend-confirmed rewarded theme access. It is encrypted at rest and memory-only at runtime. This
 * cache can display/use access offline, but it cannot create access: entitlements are written only after the backend
 * reports a verified reward session or lists the theme in `/me/themes`, and are revalidated whenever the app is online.
 *
 * The cache belongs to the account it was fetched for: it answers only while that account is signed in, so a sign-out or
 * another account (also one that happens while the app is not running) never inherits it.
 *
 * @param account the signed-in user's id, or null when signed out; answers from memory.
 */
class RewardedThemeStore(private val files: EncryptedFileStore, private val account: () -> String?) {
    private data class Entry(val expiresAtMillis: Long?) {
        fun active(now: Long) = expiresAtMillis == null || expiresAtMillis > now
    }

    private data class Cache(val owner: String, val entries: Map<String, Entry>)

    @Volatile private var cache: Cache? = load()

    /** The account to fetch for: read before asking the server, and hand to [replace] or [put] with its answer. */
    fun currentAccount(): String? = account()

    fun isAllowed(themeId: String): Boolean {
        val c = cache ?: return false
        return c.owner == account() && c.entries[themeId]?.active(System.currentTimeMillis()) == true
    }

    /**
     * Replaces the cache with the authoritative `/me/themes` rows for REWARDED_AD themes of [owner]. Ignored when that
     * account is no longer the signed-in one (the answer arrived after a sign-out or a switch).
     */
    @Synchronized
    fun replace(owner: String?, themeRows: List<Pair<String, Long?>>) {
        if (owner == null || owner != account()) return
        val next = Cache(owner, themeRows.associate { it.first to Entry(it.second) })
        cache = next
        persist(next)
    }

    /**
     * Adds one backend-confirmed entitlement without discarding the other cached rows. Used when the reward session is
     * already VERIFIED but the immediately following `/me/themes` read fails; the next successful catalogue sync still
     * replaces this cache authoritatively.
     */
    @Synchronized
    fun put(owner: String?, themeId: String, expiresAtMillis: Long?) {
        if (owner == null || owner != account()) return
        val kept = cache?.takeIf { it.owner == owner }?.entries.orEmpty()
        val next = Cache(owner, kept + (themeId to Entry(expiresAtMillis)))
        cache = next
        persist(next)
    }

    @Synchronized
    fun clear() {
        cache = null
        files.delete(FILE)
    }

    private fun persist(next: Cache) {
        val array = JSONArray()
        for ((id, row) in next.entries) {
            array.put(JSONObject().put("themeId", id).put("expiresAt", row.expiresAtMillis ?: JSONObject.NULL))
        }
        val doc = JSONObject().put("owner", next.owner).put("themes", array)
        runCatching { files.write(FILE, doc.toString().toByteArray(Charsets.UTF_8)) }
    }

    /** A file without an owner (the earlier format) is not used: the next sync writes it again. */
    private fun load(): Cache? {
        val read = runCatching { files.read(FILE) }.getOrNull()
        if (read !is StoreRead.Ok) return null
        return try {
            val doc = JSONObject(String(read.bytes, Charsets.UTF_8))
            val owner = doc.optString("owner").ifBlank { return null }
            val array = doc.getJSONArray("themes")
            Cache(owner, buildMap {
                for (i in 0 until array.length()) {
                    val row = array.optJSONObject(i) ?: continue
                    val id = row.optString("themeId")
                    if (id.isBlank()) continue
                    val expiry = if (row.isNull("expiresAt")) null else row.optLong("expiresAt")
                    put(id, Entry(expiry))
                }
            })
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val FILE = "rewarded-themes"
    }
}
