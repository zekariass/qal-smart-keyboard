package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.app.privacy.PrivacyRig.Companion.json
import com.qalsmartkeyboard.app.privacy.PrivacyRig.Companion.problem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.util.UUID

/**
 * An in-memory stand-in for the backend's zero-knowledge vault endpoints with the same rules as PasswordVaultService:
 * per-user vaults ([user] is the caller), compare-and-set entry revisions with an all-or-nothing batch (409
 * REVISION_CONFLICT), a change feed by revision, device registration that refuses revoked devices (403), and
 * [offline] to make every call fail at the transport level.
 */
class FakeVaultServer {
    class Entry(val id: String, var nonce: String?, var ciphertext: String?, var revision: Long, var deleted: Boolean)
    class Device(val rowId: String, val deviceId: String, var status: String)
    class Vault(val id: String, var crypto: JsonObject) {
        var revision = 0L
        val entries = LinkedHashMap<String, Entry>()
        val devices = LinkedHashMap<String, Device>()
    }

    val vaults = HashMap<String, Vault>()
    @Volatile var user = "user-a"
    @Volatile var offline = false
    /** Entry ids of every mutation the server accepted, per user. */
    val accepted = HashMap<String, MutableList<String>>()

    private val parser = Json { ignoreUnknownKeys = true; isLenient = true }
    private val ts = "2026-12-01T10:00:00Z"

    fun vault(): Vault = vaults.getValue(user)

    @Synchronized
    fun dispatch(r: RecordedRequest): MockResponse {
        if (offline) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
        val path = r.path!!.removePrefix("/api/v1").substringBefore('?')
        val url = r.requestUrl!!
        val body = r.body.clone().readUtf8().takeIf { it.isNotBlank() }?.let { parser.parseToJsonElement(it).jsonObject }
        val vault = vaults[user]
        return when {
            r.method == "POST" && path == "/me/password-vault" -> {
                if (vault != null) return problem(409, "REVISION_CONFLICT")
                val created = Vault(body!!.str("vaultId")!!, crypto(body))
                vaults[user] = created
                json(201, metadata(created))
            }
            vault == null -> problem(404, "NOT_FOUND")
            r.method == "GET" && path == "/me/password-vault" -> json(200, metadata(vault))
            r.method == "DELETE" && path == "/me/password-vault" -> { vaults.remove(user); MockResponse().setResponseCode(204) }
            r.method == "PUT" && path == "/me/password-vault/crypto" -> {
                val expected = body!!["expectedRevision"]?.jsonPrimitive?.long
                if (expected != null && expected != vault.revision) return problem(409, "REVISION_CONFLICT")
                vault.crypto = crypto(body)
                json(200, metadata(vault))
            }
            r.method == "POST" && path == "/me/password-vault/devices" -> {
                val id = body!!.str("deviceId")!!
                val existing = vault.devices[id]
                if (existing?.status == "REVOKED") return problem(403, "FORBIDDEN")
                val device = existing ?: Device(UUID.randomUUID().toString(), id, "ACTIVE").also { vault.devices[id] = it }
                json(201, device(device))
            }
            r.method == "GET" && path == "/me/password-vault/devices" ->
                json(200, """{"devices":[${vault.devices.values.joinToString(",") { device(it) }}]}""")
            r.method == "POST" && path.startsWith("/me/password-vault/devices/") && path.endsWith("/revoke") -> {
                val id = path.removePrefix("/me/password-vault/devices/").removeSuffix("/revoke")
                val device = vault.devices[id] ?: return problem(404, "NOT_FOUND")
                device.status = "REVOKED"
                json(200, device(device))
            }
            r.method == "POST" && path == "/me/password-vault/entries/batch" -> {
                if (!active(vault, body!!.str("deviceId"))) return problem(403, "FORBIDDEN")
                mutate(vault, body)
            }
            r.method == "GET" && path == "/me/password-vault/changes" -> {
                if (!active(vault, url.queryParameter("deviceId"))) return problem(403, "FORBIDDEN")
                val since = url.queryParameter("sinceRevision")?.toLong() ?: 0
                val limit = url.queryParameter("limit")?.toInt() ?: 200
                val rows = vault.entries.values.filter { it.revision > since }.sortedBy { it.revision }
                val page = rows.take(limit)
                json(200, """{"entries":[${page.joinToString(",") { entry(it) }}],"vaultRevision":${vault.revision},"hasMore":${rows.size > limit}}""")
            }
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun mutate(vault: Vault, body: JsonObject): MockResponse {
        val mutations = body["mutations"]!!.jsonArray.map { it.jsonObject }
        // Validate everything first: one conflict rejects the whole batch (the service runs it in one transaction).
        for (m in mutations) {
            val existing = vault.entries[m.str("entryId")]
            val base = m["baseRevision"]!!.jsonPrimitive.long
            val delete = m["deleted"]?.jsonPrimitive?.booleanOrNull == true
            if (existing == null) {
                if (base != 0L) return problem(409, "REVISION_CONFLICT")
                continue
            }
            val unchanged = (!delete && !existing.deleted && existing.nonce == m.str("nonce") && existing.ciphertext == m.str("ciphertext")) ||
                (delete && existing.deleted)
            if (!unchanged && base != existing.revision) return problem(409, "REVISION_CONFLICT")
        }
        val results = ArrayList<String>()
        for (m in mutations) {
            val id = m.str("entryId")!!
            val delete = m["deleted"]?.jsonPrimitive?.booleanOrNull == true
            val existing = vault.entries[id]
            if (existing == null && delete) {
                results += """{"entryId":"$id","revision":0,"status":"UNCHANGED"}"""
                continue
            }
            if (existing != null && ((delete && existing.deleted) ||
                    (!delete && !existing.deleted && existing.nonce == m.str("nonce") && existing.ciphertext == m.str("ciphertext")))) {
                results += """{"entryId":"$id","revision":${existing.revision},"status":"UNCHANGED"}"""
                continue
            }
            vault.revision++
            val entry = existing ?: Entry(id, null, null, 0, false).also { vault.entries[id] = it }
            entry.revision = vault.revision
            entry.deleted = delete
            entry.nonce = if (delete) null else m.str("nonce")
            entry.ciphertext = if (delete) null else m.str("ciphertext")
            accepted.getOrPut(user) { mutableListOf() } += id
            results += """{"entryId":"$id","revision":${entry.revision},"status":"APPLIED"}"""
        }
        return json(200, """{"vaultRevision":${vault.revision},"results":[${results.joinToString(",")}]}""")
    }

    private fun active(vault: Vault, deviceId: String?) = vault.devices[deviceId]?.status == "ACTIVE"

    private fun crypto(b: JsonObject) = buildJsonObject {
        for (k in listOf("kdfSalt", "wrappedDekNonce", "wrappedDekCiphertext", "recoveryWrappedDekNonce", "recoveryWrappedDekCiphertext")) {
            put(k, b.str(k))
        }
        put("kdfParameters", b["kdfParameters"]!!)
    }

    fun metadata(v: Vault): String {
        val c = v.crypto
        return """{"vaultId":"${v.id}","status":"ACTIVE","revision":${v.revision},"createdAt":"$ts","updatedAt":"$ts",""" +
            """"kdfAlgorithm":"ARGON2ID","kdfVersion":1,"kdfSalt":"${c.str("kdfSalt")}","kdfParameters":${c["kdfParameters"]},""" +
            """"wrappedDekNonce":"${c.str("wrappedDekNonce")}","wrappedDekCiphertext":"${c.str("wrappedDekCiphertext")}",""" +
            """"recoveryWrappedDekNonce":"${c.str("recoveryWrappedDekNonce")}","recoveryWrappedDekCiphertext":"${c.str("recoveryWrappedDekCiphertext")}","cryptoVersion":1}"""
    }

    private fun device(d: Device) =
        """{"id":"${d.rowId}","deviceId":"${d.deviceId}","deviceName":"Phone","platform":"ANDROID","status":"${d.status}","lastSyncRevision":0,"registeredAt":"$ts"}"""

    private fun entry(e: Entry): String {
        val payload = if (e.deleted) "" else ""","nonce":"${e.nonce}","ciphertext":"${e.ciphertext}""""
        return """{"entryId":"${e.id}","revision":${e.revision},"cryptoVersion":1,"deleted":${e.deleted},"createdAt":"$ts","updatedAt":"$ts"$payload}"""
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
