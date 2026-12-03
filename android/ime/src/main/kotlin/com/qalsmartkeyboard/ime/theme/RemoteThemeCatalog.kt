package com.qalsmartkeyboard.ime.theme

import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Backend-supplied themes registered by the companion app. The remote visual format is data only (schemaVersion 1
 * colour/shape tokens); it is never executable code. Remote entries intentionally take precedence over bundled themes
 * with the same stable id, so publication/access/manifest corrections do not need an app release.
 */
object RemoteThemeCatalog {
    @Volatile private var remote: List<KeyboardTheme> = emptyList()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    val all: List<KeyboardTheme> get() = remote

    fun addListener(listener: () -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    fun find(id: String?): KeyboardTheme? = id?.let { wanted -> remote.firstOrNull { it.id == wanted } }

    fun replace(themes: List<KeyboardTheme>) {
        val unique = themes.distinctBy { it.id }.filter { it.id.length <= ThemeCatalog.MAX_ID_LENGTH && it.id != ThemeCatalog.SYSTEM_ID }
        remote = unique
        for (listener in listeners) runCatching { listener() }
    }

    fun clear() {
        remote = emptyList()
    }
}

/** Strict parser of the non-executable backend manifest format. Invalid themes are dropped, never partially applied. */
object RemoteThemeParser {
    private val colors = listOf(
        "bgTop", "bgBottom", "key", "special", "pressed", "accent", "onAccent", "accentText", "keyText",
        "specialText", "hintText", "border", "shadow", "stripBg", "stripText", "stripDivider", "warn", "popupBg",
        "popupText", "popupBorder",
    )

    fun parse(id: String, name: String, accessType: String, manifest: String, rewardPermanent: Boolean = false, rewardDurationSeconds: Int? = null, rewardEnabled: Boolean = false, premiumAccessEnabled: Boolean = false): KeyboardTheme? {
        return try {
        val root = JSONObject(manifest)
        if (root.optInt("schemaVersion") != 1) return null
        val tokens = root.optJSONObject("tokens") ?: return null
        if (!tokens.has("isLight")) return null
        val values = HashMap<String, Int>()
        for (key in colors) {
            val text = tokens.optString(key, "")
            if (!Regex("[0-9A-Fa-f]{8}").matches(text)) return null
            values[key] = text.toLong(16).toInt()
        }
        for (key in listOf("borderWidthDp", "shadowDyDp", "cornerRadiusDp")) {
            if (!tokens.has(key)) return null
            val dimension = tokens.optDouble(key, Double.NaN)
            if (dimension.isNaN() || dimension < 0.0 || dimension > 24.0) return null
        }
        if (values.getValue("stripBg") != values.getValue("bgTop")) return null
        val tier = runCatching { ThemeTier.valueOf(accessType) }.getOrNull() ?: return null
        KeyboardTheme(
            id = id,
            name = name.ifBlank { id },
            tier = tier,
            isLight = tokens.getBoolean("isLight"),
            bgTop = values.getValue("bgTop"),
            bgBottom = values.getValue("bgBottom"),
            key = values.getValue("key"),
            special = values.getValue("special"),
            pressed = values.getValue("pressed"),
            accent = values.getValue("accent"),
            onAccent = values.getValue("onAccent"),
            accentText = values.getValue("accentText"),
            keyText = values.getValue("keyText"),
            specialText = values.getValue("specialText"),
            hintText = values.getValue("hintText"),
            border = values.getValue("border"),
            borderWidthDp = tokens.optDouble("borderWidthDp", 0.0).toFloat(),
            shadow = values.getValue("shadow"),
            shadowDyDp = tokens.optDouble("shadowDyDp", 0.0).toFloat(),
            cornerRadiusDp = tokens.optDouble("cornerRadiusDp", 6.0).toFloat(),
            stripBg = values.getValue("stripBg"),
            stripText = values.getValue("stripText"),
            stripDivider = values.getValue("stripDivider"),
            warn = values.getValue("warn"),
            popupBg = values.getValue("popupBg"),
            popupText = values.getValue("popupText"),
            popupBorder = values.getValue("popupBorder"),
            rewardPermanent = rewardPermanent,
            rewardDurationSeconds = rewardDurationSeconds,
            rewardEnabled = rewardEnabled,
            premiumAccessEnabled = premiumAccessEnabled,
        )
    } catch (_: Exception) {
        null
    }
}
}
