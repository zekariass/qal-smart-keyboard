package com.qalsmartkeyboard.app.monetization

import android.content.Context
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import com.qalsmartkeyboard.ime.theme.RemoteThemeParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

/**
 * Keeps the keyboard's remote visual-theme catalogue current. The network lives only in the companion app; the IME
 * consumes the validated in-memory catalogue. A small plain cache holds public colour configuration so a cold-started
 * keyboard can render the last published themes offline.
 */
class ThemeCatalogSync(
    private val context: Context,
    private val api: MonetizationApi,
    private val rewardedThemes: RewardedThemeStore?,
) {
    private val cacheFile: File = File(context.noBackupFilesDir, CACHE_NAME)

    /** Loads the last validated catalogue without network. Safe to call more than once. */
    fun loadCached() {
        val text = runCatching { if (cacheFile.isFile) cacheFile.readText() else null }.getOrNull() ?: return
        RemoteThemeCatalog.replace(parseCache(text))
    }

    /** Fetches the backend catalogue and authoritative `/me/themes`, then atomically replaces both device caches. */
    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        try {
            val themes = api.themes()
            if (themes.isEmpty()) return@withContext false
            val rows = JSONArray()
            val parsed = ArrayList<KeyboardTheme>()
            for (theme in themes) {
                val keyboardTheme = RemoteThemeParser.parse(theme.id, theme.name, theme.accessType, theme.manifest, theme.rewardPermanent, theme.rewardDurationSeconds, theme.rewardEnabled, theme.premiumAccessEnabled) ?: continue
                parsed += keyboardTheme
                rows.put(JSONObject()
                    .put("themeId", theme.id)
                    .put("name", theme.name)
                    .put("accessType", theme.accessType)
                    .put("manifest", theme.manifest)
                    .put("rewardPermanent", theme.rewardPermanent)
                    .put("rewardDurationSeconds", theme.rewardDurationSeconds ?: JSONObject.NULL)
                    .put("rewardEnabled", theme.rewardEnabled)
                    .put("premiumAccessEnabled", theme.premiumAccessEnabled))
            }
            RemoteThemeCatalog.replace(parsed)
            val tmp = File(cacheFile.parentFile, "$CACHE_NAME.tmp")
            tmp.writeText(rows.toString())
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.delete()
                tmp.renameTo(cacheFile)
            }

            val mine = api.myThemes()
            rewardedThemes?.replace(mine.filter { it.accessType == "REWARDED_AD" }.map {
                it.themeId to it.expiresAt?.let { value -> runCatching { Instant.parse(value).toEpochMilli() }.getOrNull() }
            })
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val CACHE_NAME = "remote-themes.json"

        /** Cold-process cache load. No network and no auth construction. */
        fun preload(context: Context) {
            val file = File(context.noBackupFilesDir, CACHE_NAME)
            val text = runCatching { if (file.isFile) file.readText() else null }.getOrNull() ?: return
            RemoteThemeCatalog.replace(parseCache(text))
        }

        private fun parseCache(text: String): List<KeyboardTheme> = try {
            val array = JSONArray(text)
            buildList {
                for (i in 0 until array.length()) {
                    val row = array.optJSONObject(i) ?: continue
                    val id = row.optString("themeId")
                    val access = row.optString("accessType")
                    val manifest = row.optString("manifest")
                    if (id.isBlank() || access.isBlank() || manifest.isBlank()) continue
                    RemoteThemeParser.parse(id, row.optString("name", id), access, manifest, row.optBoolean("rewardPermanent"), if (row.isNull("rewardDurationSeconds")) null else row.optInt("rewardDurationSeconds"), row.optBoolean("rewardEnabled"), row.optBoolean("premiumAccessEnabled"))?.let(::add)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
