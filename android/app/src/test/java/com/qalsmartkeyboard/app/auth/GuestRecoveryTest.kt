package com.qalsmartkeyboard.app.auth

import com.qalsmartkeyboard.api.ApiClients
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.ClientInfo
import com.qalsmartkeyboard.api.ClientSurface
import com.qalsmartkeyboard.api.SessionManager
import com.qalsmartkeyboard.api.SignedOutReason
import com.qalsmartkeyboard.api.TransportConfig
import com.qalsmartkeyboard.api.apiCall
import com.qalsmartkeyboard.data.secure.AesGcmCipher
import com.qalsmartkeyboard.data.secure.EncryptedFileStore
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator

/**
 * ADR 0008 "one guest per installation, no resume": a device that lost its guest's tokens gets a fresh installation id
 * and one more try when the server refuses a second guest for the old id; nothing else rotates the id. Over the real
 * `:api` client, the encrypted stores (injected key) and `MockWebServer`.
 */
class GuestRecoveryTest {
    private lateinit var server: MockWebServer
    private lateinit var dir: File
    private lateinit var files: EncryptedFileStore
    private lateinit var session: SessionManager
    private lateinit var clients: ApiClients
    private lateinit var ids: InstallationIdStore
    private lateinit var repo: AuthRepository
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val now = Instant.parse("2026-12-24T10:00:00Z")

    /** Installation ids the server already gave a guest: a second guest for them is refused. */
    private val guestOwned = mutableSetOf<String>()
    private var guestAnswer: (RecordedRequest, String) -> MockResponse = { _, id ->
        if (!guestOwned.add(id)) problem(403, "GUEST_NOT_ALLOWED") else guestSession()
    }

    @Before fun setUp() {
        dir = Files.createTempDirectory("qal-guest").toFile()
        files = EncryptedFileStore(dir, AesGcmCipher { key })
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.path) {
                    "/api/v1/auth/attestation-nonces" -> json(201, """{"nonce":"NONCE_${requests.size}_0123456789_abcdefghijkl","expiresAt":"${now.plusSeconds(300)}"}""")
                    "/api/v1/auth/guest" -> guestAnswer(request, installationIdOf(request))
                    "/api/v1/auth/refresh" -> problem(401, "REFRESH_TOKEN_REUSED")
                    else -> if (request.getHeader("Authorization") != null) problem(401, "TOKEN_EXPIRED") else json(404, "{}")
                }
            }
        }
        server.start()
        build()
    }

    @After fun tearDown() {
        runCatching { server.shutdown() }
        dir.deleteRecursively()
    }

    /** A process start: everything read again from the files. */
    private fun build() {
        session = SessionManager(EncryptedTokenStore(files))
        clients = ApiClients(
            TransportConfig(baseUrl = "http://localhost:${server.port}", client = ClientInfo("1.0", ClientSurface.KEYBOARD), readTimeoutMs = 5_000),
            session,
        )
        ids = InstallationIdStore(files)
        repo = AuthRepository(clients, AccountKindStore(files), ids, MockAttestationProvider, DeviceInfo("1.0", "Android 16 (API 36)"), AccountLabelStore(files))
    }

    private fun json(code: Int, body: String) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun problem(status: Int, code: String) = MockResponse().setResponseCode(status)
        .setHeader("Content-Type", "application/problem+json")
        .apply { if (status == 429) setHeader("Retry-After", "60") }
        .setBody("""{"type":"about:blank","title":"t","status":$status,"code":"$code"}""")

    private fun guestSession() = json(
        201,
        """{"tokenType":"Bearer","accessToken":"guest-acc","accessTokenExpiresAt":"${now.plusSeconds(600)}",""" +
            """"refreshToken":"guest-ref","refreshTokenExpiresAt":"${now.plusSeconds(86_400)}",""" +
            """"user":{"id":"${UUID.randomUUID()}","accountType":"GUEST","accountStatus":"ACTIVE"}}""",
    )

    private fun installationIdOf(r: RecordedRequest): String =
        Regex("\"installationId\":\"([0-9a-f-]+)\"").find(r.body.clone().readUtf8())!!.groupValues[1]

    private fun guestCalls() = requests.filter { it.path == "/api/v1/auth/guest" }.map(::installationIdOf)
    private fun nonceCalls() = requests.count { it.path == "/api/v1/auth/attestation-nonces" }
    private fun status() = runBlocking { repo.status().first() }

    /** An id stored by a build before the `install-id-unused` marker existed (the owner's phone). */
    private fun legacyInstallationId(id: UUID = UUID.randomUUID()): UUID {
        files.write("install-id", id.toString().toByteArray(Charsets.UTF_8))
        build()
        return id
    }

    /** The guest's refresh token was reused: the authenticator ends the session (tokens gone, the kind stays GUEST). */
    private fun loseTheGuestByRefreshReuse() = runBlocking {
        try {
            apiCall { clients.appConfig.getClientConfig() }
            fail("expected the session to end")
        } catch (e: ApiError.SignedOut) {
            assertEquals(SignedOutReason.REFRESH_TOKEN_REUSED, e.reason)
        }
        assertNull(session.tokens())
    }

    @Test fun aLostGuestGetsAFreshInstallationIdAndOneRetry() = runBlocking {
        val old = legacyInstallationId()
        guestOwned += old.toString() // the guest made on this id earlier, whose tokens are gone
        val outcome = repo.continueAsGuest()
        assertEquals(AccountKind.GUEST, outcome.kind)
        val calls = guestCalls()
        assertEquals(2, calls.size)
        assertEquals(old.toString(), calls[0])
        assertNotEquals(old.toString(), calls[1])
        assertEquals("a fresh nonce and attestation for the retry", 2, nonceCalls())
        assertEquals(AccountStatus.Guest, status())
        build() // restart: the new id is kept
        assertEquals(calls[1], ids.get().toString())
        assertEquals(AccountStatus.Guest, status())
    }

    @Test fun aGuestLostToRefreshReuseRecoversEndToEnd() = runBlocking {
        repo.continueAsGuest()
        val first = ids.get()
        loseTheGuestByRefreshReuse()
        build() // the keyboard comes back later
        assertTrue(status() is AccountStatus.SignedOut)
        requests.clear()
        assertTrue(AutoGuestProviderImpl(repo).tryStart())
        val calls = guestCalls()
        assertEquals(listOf(first.toString()), calls.take(1))
        assertEquals(2, calls.size)
        assertEquals(AccountStatus.Guest, status())
        assertNotEquals(first, ids.get())
    }

    @Test fun aSecondRefusalStopsAndTheFreshIdIsNeverReplacedLater() = runBlocking {
        val old = legacyInstallationId()
        guestAnswer = { _, _ -> problem(403, "GUEST_NOT_ALLOWED") } // attestation keeps failing as well
        val e = runCatching { repo.continueAsGuest() }.exceptionOrNull()
        assertEquals("GUEST_NOT_ALLOWED", (e as ApiError.Http).code)
        assertEquals(2, guestCalls().size)
        val fresh = ids.get()
        assertNotEquals(old, fresh)

        requests.clear()
        build() // another attempt later (a new keyboard session)
        assertFalse(AutoGuestProviderImpl(repo).tryStart())
        assertEquals("no second rotation for an id that never had a guest", listOf(fresh.toString()), guestCalls())
        assertEquals(fresh, ids.get())
    }

    @Test fun aRegisteredAccountNeverRotatesTheId() = runBlocking {
        val old = legacyInstallationId()
        AccountKindStore(files).save(AccountKind.REGISTERED) // its session ended; the account is still the device's
        build()
        guestOwned += old.toString()
        val e = runCatching { repo.continueAsGuest() }.exceptionOrNull()
        assertEquals("GUEST_NOT_ALLOWED", (e as ApiError.Http).code)
        assertEquals(listOf(old.toString()), guestCalls())
        assertEquals(old, ids.get())
    }

    @Test fun rateLimitsAndOtherErrorsNeverRotateTheId() = runBlocking {
        val old = legacyInstallationId()
        for ((status, code) in listOf(429 to "RATE_LIMITED", 503 to "PROVIDER_UNAVAILABLE", 400 to "VALIDATION_FAILED")) {
            requests.clear()
            guestAnswer = { _, _ -> problem(status, code) }
            val e = runCatching { repo.continueAsGuest() }.exceptionOrNull()
            assertEquals(status, (e as ApiError).status)
            assertEquals(listOf(old.toString()), guestCalls())
            assertEquals(old, ids.get())
        }
    }

    @Test fun aNewInstallationsFirstRefusalIsAboutAttestationAndKeepsTheId() = runBlocking {
        val id = ids.get() // made by this store: no guest was ever created with it
        guestAnswer = { _, _ -> problem(403, "GUEST_NOT_ALLOWED") }
        assertFalse(AutoGuestProviderImpl(repo).tryStart())
        assertEquals(listOf(id.toString()), guestCalls())
        assertEquals(id, ids.get())
    }

    @Test fun overlappingAttemptsMakeOneGuest() = runBlocking {
        val a = async { repo.continueAsGuest() }
        val b = async { repo.continueAsGuest() }
        assertEquals(AccountKind.GUEST, a.await().kind)
        assertEquals(AccountKind.GUEST, b.await().kind)
        assertEquals(1, guestCalls().size)
    }
}
