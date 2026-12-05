package com.qalsmartkeyboard.app.monetization

import android.content.Context
import com.qalsmartkeyboard.app.auth.AuthGraph
import com.qalsmartkeyboard.sync.SyncHttp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/** Backend-resolved rewarded-credit placement. All amounts and limits come from the server. */
data class CreditAdConfig(
    val enabled: Boolean,
    val credits: Int,
    val remainingToday: Int,
    val adUnitId: String?,
    val unavailableReason: String?,
    val dailyLimit: Int? = null,
    val cooldownSeconds: Int? = null,
    val cooldownUntil: String? = null,
)

data class AdPlacementConfig(
    val placement: String,
    val rewardType: String,
    val enabled: Boolean,
    val credits: Int?,
    val dailyLimit: Int?,
    val remainingToday: Int?,
    val cooldownSeconds: Int?,
    val cooldownUntil: String?,
    val adUnitId: String?,
    val unavailableReason: String?,
)

data class AdvertisingConfig(
    val enabled: Boolean,
    val rewardedAdsEnabled: Boolean,
    val creditRewardsEnabled: Boolean,
    val themeRewardsEnabled: Boolean,
    val platformEnabled: Boolean,
    val countryCode: String?,
    val regionCode: String?,
    val placements: List<AdPlacementConfig>,
)

/** A server-created reward session. `token` is present only immediately after creation. */
data class RewardSession(
    val id: UUID,
    val token: String?,
    val status: String,
    val credits: Int?,
    val adUnitId: String?,
    val permanent: Boolean?,
    val rewardDurationSeconds: Int?,
    val rewardedAt: String?,
)

/** One published backend theme. [manifest] is the non-executable schemaVersion-1 visual token document. */
data class BackendTheme(
    val id: String,
    val name: String,
    val accessType: String,
    val manifest: String,
    val canActivate: Boolean,
    val accessReason: String?,
    val expiresAt: String?,
    val rewardEnabled: Boolean,
    val premiumAccessEnabled: Boolean = false,
    val rewardPermanent: Boolean,
    val rewardDurationSeconds: Int?,
    val description: String? = null,
    val rewardRepeatActivation: Boolean = true,
    val rewardDailyLimit: Int? = null,
    val rewardCooldownSeconds: Int? = null,
)

/** Backend-confirmed theme access row of `/me/themes`. */
data class UserThemeAccess(val themeId: String, val accessType: String, val source: String, val expiresAt: String?)

/** Thin hand-written client over the app's authenticated OkHttp stack. */
class MonetizationApi(context: Context) {
    private val http = SyncHttp(AuthGraph.get(context).clients)

    suspend fun advertisingConfig(): AdvertisingConfig {
        val doc = http.get("/app-config/advertising") as? JsonObject
            ?: return AdvertisingConfig(false, false, false, false, false, null, null, emptyList())
        val placements = (doc["placements"] as? JsonArray).orEmpty().mapNotNull { row ->
            val p = row as? JsonObject ?: return@mapNotNull null
            AdPlacementConfig(
                placement = (p["placement"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                rewardType = (p["rewardType"] as? JsonPrimitive)?.contentOrNull ?: "",
                enabled = (p["enabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
                credits = (p["credits"] as? JsonPrimitive)?.intOrNull,
                dailyLimit = (p["dailyLimit"] as? JsonPrimitive)?.intOrNull,
                remainingToday = (p["remainingToday"] as? JsonPrimitive)?.intOrNull,
                cooldownSeconds = (p["cooldownSeconds"] as? JsonPrimitive)?.intOrNull,
                cooldownUntil = (p["cooldownUntil"] as? JsonPrimitive)?.contentOrNull,
                adUnitId = (p["adUnitId"] as? JsonPrimitive)?.contentOrNull,
                unavailableReason = (p["unavailableReason"] as? JsonPrimitive)?.contentOrNull,
            )
        }
        return AdvertisingConfig(
            enabled = (doc["enabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            rewardedAdsEnabled = (doc["rewardedAdsEnabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            creditRewardsEnabled = (doc["creditRewardsEnabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            themeRewardsEnabled = (doc["themeRewardsEnabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            platformEnabled = (doc["platformEnabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            countryCode = (doc["countryCode"] as? JsonPrimitive)?.contentOrNull,
            regionCode = (doc["regionCode"] as? JsonPrimitive)?.contentOrNull,
            placements = placements,
        )
    }

    suspend fun creditConfig(): CreditAdConfig {
        val config = advertisingConfig()
        val p = config.placements.firstOrNull { it.placement == "REWARDED_CREDITS" }
            ?: return CreditAdConfig(false, 0, 0, null, "PLACEMENT_MISSING")
        return CreditAdConfig(
            enabled = p.enabled,
            credits = p.credits ?: 0,
            remainingToday = p.remainingToday ?: 0,
            adUnitId = p.adUnitId,
            unavailableReason = p.unavailableReason,
            dailyLimit = p.dailyLimit,
            cooldownSeconds = p.cooldownSeconds,
            cooldownUntil = p.cooldownUntil,
        )
    }

    suspend fun createCreditSession(): RewardSession {
        val doc = http.post("/rewarded-ads/sessions", buildJsonObject { put("placement", "REWARDED_CREDITS") }) as? JsonObject
            ?: throw IllegalStateException("empty reward session")
        return session(doc)
    }

    suspend fun session(id: UUID): RewardSession {
        val doc = http.get("/rewarded-ads/sessions/$id") as? JsonObject ?: throw IllegalStateException("empty reward session")
        return session(doc)
    }

    suspend fun createThemeSession(themeId: String): RewardSession {
        val doc = http.post("/rewarded-ads/sessions", buildJsonObject {
            put("placement", "REWARDED_THEME")
            put("themeId", themeId)
        }) as? JsonObject ?: throw IllegalStateException("empty reward session")
        return session(doc)
    }

    suspend fun themes(): List<BackendTheme> {
        val doc = http.get("/themes") as? JsonObject
        val items = checkNotNull(doc?.get("items") as? JsonArray) { "theme catalogue without items" }
        return items.mapNotNull { row ->
            val o = row as? JsonObject ?: return@mapNotNull null
            val id = (o["themeId"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val manifest = (o["manifest"] as? JsonObject)?.toString() ?: return@mapNotNull null
            val access = o["access"] as? JsonObject
            val reward = o["reward"] as? JsonObject
            BackendTheme(
                id = id,
                name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: id,
                accessType = (o["accessType"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                manifest = manifest,
                canActivate = (access?.get("canActivate") as? JsonPrimitive)?.booleanOrNull ?: false,
                accessReason = (access?.get("reason") as? JsonPrimitive)?.contentOrNull,
                expiresAt = (access?.get("expiresAt") as? JsonPrimitive)?.contentOrNull,
                rewardEnabled = (reward?.get("enabled") as? JsonPrimitive)?.booleanOrNull ?: false,
                premiumAccessEnabled = (o["premiumAccessEnabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
                rewardPermanent = (reward?.get("permanent") as? JsonPrimitive)?.booleanOrNull ?: false,
                rewardDurationSeconds = (reward?.get("durationSeconds") as? JsonPrimitive)?.intOrNull,
                description = (o["description"] as? JsonPrimitive)?.contentOrNull,
                rewardRepeatActivation = (reward?.get("repeatActivation") as? JsonPrimitive)?.booleanOrNull ?: true,
                rewardDailyLimit = (reward?.get("dailyLimit") as? JsonPrimitive)?.intOrNull,
                rewardCooldownSeconds = (reward?.get("cooldownSeconds") as? JsonPrimitive)?.intOrNull,
            )
        }
    }

    suspend fun myThemes(): List<UserThemeAccess> {
        val doc = http.get("/me/themes") as? JsonObject ?: return emptyList()
        val items = doc["items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { row ->
            val o = row as? JsonObject ?: return@mapNotNull null
            val id = (o["themeId"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            UserThemeAccess(
                themeId = id,
                accessType = (o["accessType"] as? JsonPrimitive)?.contentOrNull ?: "",
                source = (o["source"] as? JsonPrimitive)?.contentOrNull ?: "",
                expiresAt = (o["expiresAt"] as? JsonPrimitive)?.contentOrNull,
            )
        }
    }

    private fun session(doc: JsonObject): RewardSession = RewardSession(
        id = UUID.fromString((doc["sessionId"] as JsonPrimitive).content),
        token = (doc["verificationToken"] as? JsonPrimitive)?.contentOrNull,
        status = (doc["status"] as? JsonPrimitive)?.contentOrNull ?: "PENDING",
        credits = (doc["credits"] as? JsonPrimitive)?.intOrNull,
        adUnitId = (doc["adUnitId"] as? JsonPrimitive)?.contentOrNull,
        permanent = (doc["permanent"] as? JsonPrimitive)?.booleanOrNull,
        rewardDurationSeconds = (doc["rewardDurationSeconds"] as? JsonPrimitive)?.intOrNull,
        rewardedAt = (doc["rewardedAt"] as? JsonPrimitive)?.contentOrNull,
    )
}
