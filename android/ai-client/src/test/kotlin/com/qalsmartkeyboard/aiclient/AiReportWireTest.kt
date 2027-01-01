package com.qalsmartkeyboard.aiclient

import com.qalsmartkeyboard.ime.ai.AiOutcome
import com.qalsmartkeyboard.ime.ai.AiReportReason
import com.qalsmartkeyboard.ime.ai.AiRequest
import com.qalsmartkeyboard.ime.ai.AiTask
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The "Report" of an AI answer on the wire: `POST /ai/feedback` with the request's id and a reason, and no text. */
class AiReportWireTest {
    private lateinit var server: MockWebServer
    private lateinit var rig: Rig
    private val connectivity = FakeConnectivity()

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        rig = Rig(server)
    }

    @After fun tearDown() = server.shutdown()

    private fun actions(): ServerAiActions {
        val entitlements = EntitlementManager(rig.clients.okHttpClient, rig.baseUrl, FakeSession(), EntitlementTokenVerifier(PinnedKeys.NONE), EntitlementTokenStore(rig.files))
        return ServerAiActions(
            rig.clients.okHttpClient, rig.baseUrl, FakeSession(), connectivity,
            { emptyList<com.qalsmartkeyboard.sync.DestinationProfile>() to emptyList() },
            entitlements, { false }, Executor { it.run() },
        )
    }

    private fun report(a: ServerAiActions, reason: AiReportReason): Boolean {
        val answer = LinkedBlockingQueue<Boolean>()
        a.report("0193a5c2-6f1e-7c3a-9b2d-4e5f6a7b8c9d", reason) { answer.put(it) }
        return answer.poll(10, TimeUnit.SECONDS) ?: error("no answer")
    }

    @Test fun aReportIsANegativeRatingWithTheReasonAndNoText() {
        val a = actions()
        val codes = listOf(
            AiReportReason.OFFENSIVE to "OFFENSIVE",
            AiReportReason.WRONG to "WRONG_MEANING",
            AiReportReason.OTHER to "OTHER",
        )
        for ((reason, code) in codes) {
            server.enqueue(MockResponse().setResponseCode(202))
            assertEquals(true, report(a, reason))
            val sent = server.takeRequest()
            assertEquals("POST", sent.method)
            assertEquals("/api/v1/ai/feedback", sent.path)
            assertEquals("Bearer access-token", sent.getHeader("Authorization"))
            val body = Json.parseToJsonElement(sent.body.readUtf8()).jsonObject
            assertEquals(setOf("aiRequestId", "rating", "reasonCodes"), body.keys)
            assertEquals("0193a5c2-6f1e-7c3a-9b2d-4e5f6a7b8c9d", body["aiRequestId"]!!.jsonPrimitive.content)
            assertEquals("NEGATIVE", body["rating"]!!.jsonPrimitive.content)
            assertEquals(listOf(code), body["reasonCodes"]!!.jsonArray.map { it.jsonPrimitive.content })
        }
    }

    @Test fun aRefusedOrBrokenReportAnswersFalseOnce() {
        val a = actions()
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals(false, report(a, AiReportReason.OTHER))
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals(false, report(a, AiReportReason.OTHER))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertEquals(false, report(a, AiReportReason.OTHER))
    }

    @Test fun offlineNothingIsSentOrKept() {
        val a = actions()
        connectivity.online = false
        assertEquals(false, report(a, AiReportReason.OFFENSIVE))
        connectivity.online = true
        assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
    }

    @Test fun aResultCarriesTheRequestIdAReportNames() {
        val a = actions()
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                .setBody("""{"requestId":"req-9","task":"GRAMMAR_CORRECTION","resultText":"Fixed.","qualityTier":"BETA","replayed":false}"""),
        )
        val waiter = Waiter()
        a.submit(AiRequest("11111111-2222-4333-8444-555555555555", AiTask.Grammar, "fix"), waiter.callback)
        assertEquals("req-9", (waiter.await() as AiOutcome.Success).result.requestId)
    }
}
