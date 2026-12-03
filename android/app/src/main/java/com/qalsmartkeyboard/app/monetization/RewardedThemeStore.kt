package com.qalsmartkeyboard.app.monetization

import com.qalsmartkeyboard.data.secure.EncryptedFileStore
import com.qalsmartkeyboard.data.secure.StoreRead
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device cache of backend-confirmed rewarded theme access. It is encrypted at rest and memory-only at runtime. This
 * cache can display/use access offline, but it cannot create access: entitlements are written only after the backend
 * reports a verified reward session or lists the theme in `/me/themes`, and are revalidated whenever the app is online.
 */
class RewardedThemeStore(private val files: EncryptedFileStore) {
    private data class Entry(val expiresAtMillis: Long?) {
        fun active(now: Long) = expiresAtMillis == null || expiresAtMillis > now
    }

    @Volatile private var entries: Map<String, Entry> = load()

    fun isAllowed(themeId: String): Boolean = entries[themeId]?.active(System.currentTimeMillis()) == true

    /** Replaces the cache with the authoritative `/me/themes` rows for REWARDED_AD themes. */
    @Synchronized
    fun replace(themeRows: List<Pair<String, Long?>>) {
        val next = themeRows.associate { it.first to Entry(it.second) }
        entries = next
        persist(next)
    }

    /**
     * Adds one backend-confirmed entitlement without discarding the other cached rows. Used when the reward session is
     * already VERIFIED but the immediately following `/me/themes` read fails; the next successful catalogue sync still
     * replaces this cache authoritatively.
     */
    @Synchronized
    fun put(themeId: String, expiresAtMillis: Long?) {
        val next = entries + (themeId to Entry(expiresAtMillis))
        entries = next
        persist(next)
    }

    @Synchronized
    fun clear() {
        entries = emptyMap()
        files.delete(FILE)
    }

    private fun persist(rows: Map<String, Entry>) {
        val array = JSONArray()
        for ((id, row) in rows) {
            array.put(JSONObject().put("themeId", id).put("expiresAt", row.expiresAtMillis ?: JSONObject.NULL))
        }
        runCatching { files.write(FILE, array.toString().toByteArray(Charsets.UTF_8)) }
    }

    private fun load(): Map<String, Entry> {
        val read = runCatching { files.read(FILE) }.getOrNull()
        if (read !is StoreRead.Ok) return emptyMap()
        return try {
            val array = JSONArray(String(read.bytes, Charsets.UTF_8))
            buildMap {
                for (i in 0 until array.length()) {
                    val row = array.optJSONObject(i) ?: continue
                    val id = row.optString("themeId")
                    if (id.isBlank()) continue
                    val expiry = if (row.isNull("expiresAt")) null else row.optLong("expiresAt")
                    put(id, Entry(expiry))
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private companion object {
        const val FILE = "rewarded-themes"
    }
}
