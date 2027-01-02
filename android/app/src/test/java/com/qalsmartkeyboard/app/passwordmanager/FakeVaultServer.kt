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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.util.Base64
import java.util.UUID

/**
 * An in-memory stand-in for the backend's zero-knowledge vault endpoints with the same rules as PasswordVaultService
 * (after the 2026-12 server package):
 * - per-user vaults ([user] is the caller); a vault id of another account is refused (409);
 * - envelope validation answering 400 VALIDATION_FAILED with a field error: salt exactly 16 bytes, Argon2id memory
 *   8192..262144 KiB, iterations 1..20, parallelism 1..8, 12-byte nonces, 48-byte DEK wraps, entry ciphertext
 *   17..[maxEntryBytes] bytes, cryptoVersion 1, 1..100 mutations per batch;
 * - compare-and-set entry revisions with an all-or-nothing batch (409 REVISION_CONFLICT with `currentRevision`),
 *   UNCHANGED idempotency, a change feed by revision (page size at most 200);
 * - key-material compare-and-set: `expectedCryptoRevision` against the crypto revision when sent, otherwise the old rule
 *   (`expectedRevision` against the entry revision); every crypto update bumps the crypto revision;
 * - soft delete (404 afterwards); creating the same id again reactivates it with the entry rows it held, the revision
 *   continuing, a new `createdAt` and the device rows kept (a revocation stays final); [purge] removes it for good;
 * - device registration that refuses revoked devices (403);
 * - [entryLimit]: a batch that ends with more live entries than before and over the limit is refused as a whole (403
 *   PASSWORD_LIMIT_REACHED); the metadata carries `entryCount` and, when there is a limit, `entryLimit`;
 * - [offline] makes every call fail at the transport level; [failure] makes every vault call answer like an unwell or
 *   switched-off server.
 */
class FakeVaultServer {
    class Entry(val id: String, var nonce: String?, var ciphertext: String?, var revision: Long, var deleted: Boolean) {
        fun copy() = Entry(id, nonce, ciphertext, revision, deleted)
    }
    class Device(val rowId: String, val deviceId: String, var status: String)
    class Vault(val id: String, var crypto: JsonObject) {
        var revision = 0L
        var cryptoRevision = 0L
        var deleted = false
        var createdAt = "2026-12-01T10:00:00Z"
        val entries = LinkedHashMap<String, Entry>()
        val devices = LinkedHashMap<String, Device>()
    }

    /** How every vault call fails while set. */
    enum class Failure {
        /** The product switch: 503 PASSWORD_MANAGER_DISABLED (the server since package C). */
        DISABLED,
        /** The product switch as the server answered it before package C: 404 NOT_FOUND, like "no vault". */
        DISABLED_AS_404,
        SERVER_ERROR,
        RATE_LIMITED,
        /** A captive portal: 200 with an HTML page. */
        CAPTIVE_PORTAL,
    }

    /** Every vault row of every user, including soft-deleted ones. */
    val allVaults = ArrayList<Pair<String, Vault>>()
    @Volatile var user = "user-a"
    @Volatile var offline = false
    @Volatile var failure: Failure? = null
    @Volatile var maxEntryBytes = 65536
    /** The free limit on saved entries; null for Premium. */
    @Volatile var entryLimit: Int? = null
    /** Plays a server from before the crypto revision: metadata has no `cryptoRevision`, so clients cannot send one. */
    @Volatile var omitCryptoRevision = false
    /** Entry ids of every mutation the server accepted, per user. */
    val accepted = HashMap<String, MutableList<String>>()
    /** Count of requests per "METHOD path" (query stripped). */
    val calls = HashMap<String, Int>()

    private val parser = Json { ignoreUnknownKeys = true; isLenient = true }
    private val ts = "2026-12-01T10:00:00Z"
    private var created = 0

    fun vault(): Vault = activeVault(user)!!
    fun activeVault(user: String): Vault? = allVaults.firstOrNull { it.first == user && !it.second.deleted }?.second

    /** The retention job: soft-deleted vaults of [user] disappear completely. */
    fun purge(user: String = this.user) {
        allVaults.removeAll { it.first == user && it.second.deleted }
    }

    /** A copy of the active vault's entries and revision, for [restoreBackup]. */
    fun backup(): Pair<Long, List<Entry>> = vault().let { v -> v.revision to v.entries.values.map { it.copy() } }

    /** Restores the active vault's entries and revision from a [backup] (a database restore). */
    fun restoreBackup(b: Pair<Long, List<Entry>>) {
        val v = vault()
        v.revision = b.first
        v.entries.clear()
        b.second.forEach { v.entries[it.id] = it.copy() }
    }

    /** The next this many requests are processed (their effect is kept) but the connection drops before the answer. */
    @Volatile var dropResponses = 0

    @Synchronized
    fun dispatch(r: RecordedRequest): MockResponse {
        if (offline) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
        val response = handle(r)
        if (dropResponses > 0) {
            dropResponses--
            return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        return response
    }

    private fun handle(r: RecordedRequest): MockResponse {
        val path = r.path!!.removePrefix("/api/v1").substringBefore('?')
        calls.merge("${r.method} $path", 1, Int::plus)
        when (failure) {
            Failure.DISABLED -> return problem(503, "PASSWORD_MANAGER_DISABLED")
            Failure.DISABLED_AS_404 -> return problem(404, "NOT_FOUND")
            Failure.SERVER_ERROR -> return problem(500, "INTERNAL_ERROR")
            Failure.RATE_LIMITED -> return problem(429, "RATE_LIMITED", "", "Retry-After" to "30")
            Failure.CAPTIVE_PORTAL -> return MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html")
                .setBody("<html><body>Sign in to the hotel Wi-Fi</body></html>")
            null -> Unit
        }
        val url = r.requestUrl!!
        val body = r.body.clone().readUtf8().takeIf { it.isNotBlank() }?.let { parser.parseToJsonElement(it).jsonObject }
        val vault = activeVault(user)
        return when {
            r.method == "POST" && path == "/me/password-vault" -> create(body!!)
            vault == null -> problem(404, "NOT_FOUND")
            r.method == "GET" && path == "/me/password-vault" -> json(200, metadata(vault))
            r.method == "DELETE" && path == "/me/password-vault" -> { vault.deleted = true; MockResponse().setResponseCode(204) }
            r.method == "PUT" && path == "/me/password-vault/crypto" -> {
                validateCrypto(body!!)?.let { return it }
                val expectedCrypto = body["expectedCryptoRevision"]?.jsonPrimitive?.longOrNull
                val expected = body["expectedRevision"]?.jsonPrimitive?.longOrNull
                val unchanged = if (expectedCrypto != null) expectedCrypto == vault.cryptoRevision else expected == null || expected == vault.revision
                if (!unchanged) return conflict(vault.revision, ""","currentCryptoRevision":${vault.cryptoRevision}""")
                vault.crypto = crypto(body)
                vault.cryptoRevision++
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
                val mutations = body!!["mutations"]?.jsonArray
                if (mutations == null || mutations.isEmpty() || mutations.size > 100) return invalid("mutations", "SIZE")
                if (!active(vault, body.str("deviceId"))) return problem(403, "FORBIDDEN")
                mutate(vault, mutations.map { it.jsonObject })
            }
            r.method == "GET" && path == "/me/password-vault/changes" -> {
                if (!active(vault, url.queryParameter("deviceId"))) return problem(403, "FORBIDDEN")
                val since = url.queryParameter("sinceRevision")?.toLong() ?: 0
                val limit = minOf(url.queryParameter("limit")?.toInt() ?: 200, 200)
                val rows = vault.entries.values.filter { it.revision > since }.sortedBy { it.revision }
                val page = rows.take(limit)
                json(200, """{"entries":[${page.joinToString(",") { entry(it) }}],"vaultRevision":${vault.revision},"hasMore":${rows.size > limit}}""")
            }
            r.method == "GET" && path == "/me/password-vault/export" ->
                json(200, """{"vault":${metadata(vault)},"entries":[${vault.entries.values.filter { !it.deleted }.joinToString(",") { entry(it) }}],"exportedAt":"$ts"}""")
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun create(body: JsonObject): MockResponse {
        validateCrypto(body)?.let { return it }
        val id = body.str("vaultId") ?: return invalid("vaultId", "REQUIRED")
        if (activeVault(user) != null) return conflict(0)
        val existing = allVaults.firstOrNull { it.second.id == id }
        val v = when {
            existing == null -> Vault(id, crypto(body)).also { allVaults += user to it }
            existing.first != user || !existing.second.deleted -> return conflict(0)
            else -> existing.second.apply {
                // Reactivation: the entry rows stay, the revision carries on, the crypto revision moves on, devices stay.
                crypto = crypto(body)
                cryptoRevision++
                deleted = false
            }
        }
        v.createdAt = "2026-12-01T10:%02d:%02dZ".format((++created / 60) % 60, created % 60)
        return json(201, metadata(v))
    }

    private fun mutate(vault: Vault, mutations: List<JsonObject>): MockResponse {
        // Validate everything first: one invalid row or conflict rejects the whole batch (one transaction).
        for (m in mutations) {
            val delete = m["deleted"]?.jsonPrimitive?.booleanOrNull == true
            val base = m["baseRevision"]?.jsonPrimitive?.longOrNull
            if (m.str("entryId") == null || base == null || base < 0) return invalid("entryId", "INVALID")
            if (!delete) {
                if (bytes(m.str("nonce"))?.size != 12) return invalid("nonce", "INVALID")
                val size = bytes(m.str("ciphertext"))?.size ?: return invalid("ciphertext", "INVALID")
                if (size < 17 || size > maxEntryBytes) return invalid("ciphertext", "INVALID")
                if (m["cryptoVersion"]?.jsonPrimitive?.intOrNull != 1) return invalid("cryptoVersion", "UNSUPPORTED")
            }
            val existing = vault.entries[m.str("entryId")]
            if (existing == null) {
                if (base != 0L) return conflict(0)
                continue
            }
            val unchanged = (!delete && !existing.deleted && existing.nonce == m.str("nonce") && existing.ciphertext == m.str("ciphertext")) ||
                (delete && existing.deleted)
            if (!unchanged && base != existing.revision) return conflict(existing.revision)
        }
        entryLimit?.let { limit ->
            val before = vault.entries.values.filter { !it.deleted }.map { it.id }.toSet()
            val after = before.toMutableSet()
            for (m in mutations) if (m["deleted"]?.jsonPrimitive?.booleanOrNull == true) after -= m.str("entryId")!! else after += m.str("entryId")!!
            if (after.size > before.size && after.size > limit) {
                return problem(403, "PASSWORD_LIMIT_REACHED", ""","entryLimit":$limit,"entryCount":${before.size}""")
            }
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

    private fun validateCrypto(b: JsonObject): MockResponse? {
        if (b.str("kdfAlgorithm") != "ARGON2ID" || b["kdfVersion"]?.jsonPrimitive?.intOrNull != 1 ||
            b["cryptoVersion"]?.jsonPrimitive?.intOrNull != 1) return invalid("kdfAlgorithm", "UNSUPPORTED")
        val p = b["kdfParameters"] as? JsonObject ?: return invalid("kdfParameters", "INVALID")
        val memory = p["memoryKiB"]?.jsonPrimitive?.intOrNull ?: 0
        val iterations = p["iterations"]?.jsonPrimitive?.intOrNull ?: 0
        val parallelism = p["parallelism"]?.jsonPrimitive?.intOrNull ?: 0
        if (memory !in 8192..262144 || iterations !in 1..20 || parallelism !in 1..8) return invalid("kdfParameters", "INVALID")
        if (bytes(b.str("kdfSalt"))?.size != 16) return invalid("kdfSalt", "INVALID")
        for (k in listOf("wrappedDekNonce", "recoveryWrappedDekNonce")) if (bytes(b.str(k))?.size != 12) return invalid(k, "INVALID")
        for (k in listOf("wrappedDekCiphertext", "recoveryWrappedDekCiphertext")) if (bytes(b.str(k))?.size != 48) return invalid(k, "INVALID")
        return null
    }

    /** Canonical standard base64 only, like the service. */
    private fun bytes(value: String?): ByteArray? = value?.let {
        runCatching { Base64.getDecoder().decode(it) }.getOrNull()?.takeIf { d -> Base64.getEncoder().encodeToString(d) == it }
    }

    private fun invalid(field: String, code: String) = problem(400, "VALIDATION_FAILED",
        ""","errors":[{"field":"$field","code":"$code","message":"m"}]""")

    private fun conflict(current: Long, extra: String = "") = problem(409, "REVISION_CONFLICT", ""","currentRevision":$current$extra""")

    private fun active(vault: Vault, deviceId: String?) = vault.devices[deviceId]?.status == "ACTIVE"

    private fun crypto(b: JsonObject) = buildJsonObject {
        for (k in listOf("kdfSalt", "wrappedDekNonce", "wrappedDekCiphertext", "recoveryWrappedDekNonce", "recoveryWrappedDekCiphertext")) {
            put(k, b.str(k))
        }
        put("kdfParameters", b["kdfParameters"]!!)
    }

    fun metadata(v: Vault): String {
        val c = v.crypto
        val cryptoRevisionField = if (omitCryptoRevision) "" else "\"cryptoRevision\":${v.cryptoRevision},"
        val limitField = entryLimit?.let { "\"entryLimit\":$it," }.orEmpty()
        return """{"vaultId":"${v.id}","status":"ACTIVE","revision":${v.revision},$cryptoRevisionField""" +
            """"entryCount":${v.entries.values.count { !it.deleted }},$limitField""" +
            """"createdAt":"${v.createdAt}","updatedAt":"$ts",""" +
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
