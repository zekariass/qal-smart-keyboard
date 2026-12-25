package com.qalsmartkeyboard.api

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The refresh of [TokenAuthenticator] over a fake [Refresher] (no sockets): single-flight across threads, and the
 * immediate second send of a refresh whose answer was lost, so it lands in the server's reuse grace window instead of
 * being replayed as token reuse much later.
 */
class RefreshSingleFlightTest {
    private val store = InMemoryTokenStore(TokenPair("a1", "r1"))
    private val session = SessionManager(store)
    private val sent = CopyOnWriteArrayList<String>()

    private fun expired(bearer: String): Response {
        val request = Request.Builder().url("http://localhost/api/v1/config").header("Authorization", "Bearer $bearer").build()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .body("""{"type":"about:blank","title":"t","status":401,"code":"TOKEN_EXPIRED"}""".toResponseBody())
            .build()
    }

    private fun authenticator(refresh: (String) -> RefreshOutcome) = TokenAuthenticator(session) { token ->
        sent += token
        refresh(token)
    }

    @Test
    fun twoConcurrentRefreshesMakeOneCallAndTheSecondUsesTheRotatedToken() {
        val inRefresh = CountDownLatch(1)
        val release = CountDownLatch(1)
        val auth = authenticator {
            inRefresh.countDown()
            release.await(10, TimeUnit.SECONDS)
            RefreshOutcome.Renewed(TokenPair("a2", "r2"))
        }
        val pool = Executors.newFixedThreadPool(2)
        val first = pool.submit<Request?> { auth.authenticate(null, expired("a1")) }
        assertTrue(inRefresh.await(10, TimeUnit.SECONDS)) // the first holds the session lock inside the refresh
        val second = pool.submit<Request?> { auth.authenticate(null, expired("a1")) }
        release.countDown()
        assertEquals("Bearer a2", first.get(10, TimeUnit.SECONDS)!!.header("Authorization"))
        assertEquals("Bearer a2", second.get(10, TimeUnit.SECONDS)!!.header("Authorization"))
        pool.shutdown()
        assertEquals("one refresh call", listOf("r1"), sent.toList())
        assertEquals(TokenPair("a2", "r2"), store.load())
    }

    @Test
    fun aLostRefreshAnswerIsSentAgainAtOnceWithTheSameToken() {
        var calls = 0
        val auth = authenticator {
            if (++calls == 1) throw IOException("unexpected end of stream") else RefreshOutcome.Renewed(TokenPair("a2", "r2"))
        }
        val retry = auth.authenticate(null, expired("a1"))
        assertEquals("Bearer a2", retry!!.header("Authorization"))
        assertEquals(listOf("r1", "r1"), sent.toList())
        assertEquals(TokenPair("a2", "r2"), store.load())
    }

    @Test
    fun aRefreshThatTimedOutWaitingForTheAnswerIsSentAgain() {
        var calls = 0
        val auth = authenticator {
            if (++calls == 1) throw SocketTimeoutException("timeout") else RefreshOutcome.Renewed(TokenPair("a2", "r2"))
        }
        assertEquals("Bearer a2", auth.authenticate(null, expired("a1"))!!.header("Authorization"))
        assertEquals(2, sent.size)
    }

    @Test
    fun twoLostAnswersKeepTheSessionAndStopAfterOneRepeat() {
        val auth = authenticator { throw IOException("unexpected end of stream") }
        try {
            auth.authenticate(null, expired("a1"))
            fail("expected the transport failure")
        } catch (_: IOException) {
        }
        assertEquals(listOf("r1", "r1"), sent.toList())
        assertEquals(TokenPair("a1", "r1"), store.load())
        assertEquals(SessionState.SignedIn, session.state.value)
    }

    @Test
    fun aRefreshThatNeverReachedTheServerIsNotRepeated() {
        val auth = authenticator { throw ConnectException("Connection refused") }
        try {
            auth.authenticate(null, expired("a1"))
            fail("expected the transport failure")
        } catch (_: ConnectException) {
        }
        assertEquals(listOf("r1"), sent.toList())
        assertEquals(TokenPair("a1", "r1"), store.load())
    }

    @Test
    fun aRefusedConnectAfterADroppedExchangeIsSentAgain() {
        // OkHttp retried the dropped exchange on the next route itself; that connect was refused.
        var calls = 0
        val auth = authenticator {
            if (++calls == 1) {
                throw ConnectException("Failed to connect to localhost/[::1]").apply { addSuppressed(IOException("unexpected end of stream")) }
            } else {
                RefreshOutcome.Renewed(TokenPair("a2", "r2"))
            }
        }
        assertEquals("Bearer a2", auth.authenticate(null, expired("a1"))!!.header("Authorization"))
        assertEquals(listOf("r1", "r1"), sent.toList())
    }

    @Test
    fun aRepeatAnsweredWithReuseStillEndsTheSession() {
        var calls = 0
        val auth = authenticator {
            if (++calls == 1) {
                throw IOException("unexpected end of stream")
            } else {
                RefreshOutcome.Rejected(401, ProblemDetails(401, ProblemCodes.REFRESH_TOKEN_REUSED, "t", null, null, null, emptyList(), emptyMap()))
            }
        }
        try {
            auth.authenticate(null, expired("a1"))
            fail("expected the session to end")
        } catch (e: SessionEndedException) {
            assertEquals(SignedOutReason.REFRESH_TOKEN_REUSED, e.reason)
        }
        assertEquals(SessionState.SignedOut(SignedOutReason.REFRESH_TOKEN_REUSED), session.state.value)
    }
}
