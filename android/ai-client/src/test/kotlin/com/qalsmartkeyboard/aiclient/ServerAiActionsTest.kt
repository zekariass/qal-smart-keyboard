package com.qalsmartkeyboard.aiclient

import com.qalsmartkeyboard.ime.ai.AiBlock
import com.qalsmartkeyboard.ime.ai.AiDestination
import com.qalsmartkeyboard.ime.ai.AiFailure
import com.qalsmartkeyboard.ime.ai.AiLink
import com.qalsmartkeyboard.ime.ai.AiOutcome
import com.qalsmartkeyboard.ime.ai.AiRequest
import com.qalsmartkeyboard.ime.ai.AiTask
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import com.qalsmartkeyboard.ime.ai.AiTone
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The `AiActions` implementation over the real `:api` client against MockWebServer. */
class ServerAiActionsTest {
    private lateinit var server: MockWebServer
    private lateinit var rig: Rig
    private val conn = FakeConnectivity()
    private val session = FakeSession()
    private val direct = Executor { it.run() }
    private var profiles = listOf(profile("p1", "Mum", "am", serverId = "11111111-1111-4111-8111-111111111111"), profile("p2", "Boss", "en", sort = 50))
    private var rules = listOf(rule("com.chat", profileId = "p1"), rule("com.mail", lang = "ti"))
    private var updateRequired = false
    private var saveToHistory = false

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        rig = Rig(server)
    }

    @After fun tearDown() = server.shutdown()

    private fun actions(
        client: okhttp3.OkHttpClient = rig.clients.okHttpClient,
        callTimeouts: (AiTaskKind) -> Long = AiTimeouts::callTimeoutSeconds,
        cancelRunner: Executor = direct,
    ): ServerAiActions {
        val entitlements = EntitlementManager(client, rig.baseUrl, session, EntitlementTokenVerifier(PinnedKeys.NONE), EntitlementTokenStore(rig.files))
        return ServerAiActions(client, rig.baseUrl, session, conn, { profiles to rules }, entitlements, { updateRequired }, direct, saveToHistory = { saveToHistory }, callTimeouts = callTimeouts, cancelRunner = cancelRunner, cancelRetryDelayMs = 0)
    }

    private fun json(code: Int, body: String, vararg headers: Pair<String, String>) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body).also { r -> headers.forEach { r.setHeader(it.first, it.second) } }

    private fun problem(code: Int, errorCode: String, extra: String = "") =
        json(code, """{"type":"about:blank","title":"t","status":$code,"code":"$errorCode","correlationId":"c-1"$extra}""")

    private val tr = AiTask.Translate(AiDestination("p1", "Mum", "am", true, serverProfileId = "11111111-1111-4111-8111-111111111111", formality = "HONORIFIC", addresseeGender = "FEMININE", style = "POLITE"))

    private fun run(a: ServerAiActions, task: AiTask, text: String = "How are you?", key: String = "7d0a3c7e-1b1a-4c55-8a0e-1d2a3b4c5d6e"): AiOutcome {
        val w = Waiter()
        a.submit(AiRequest(key, task, text), w.callback)
        return w.await()
    }

    private fun failure(o: AiOutcome) = (o as AiOutcome.Failure).failure

    // ------------------------------------------------------------ requests

    @Test fun translateSendsTheContractRequest() {
        server.enqueue(
            json(
                200,
                """{"requestId":"0193a5c2-6f1e-7c3a-9b2d-4e5f6a7b8c9d","destinationLanguage":"am","translatedText":"እንዴት ነህ?",
                   "alternatives":[{"label":"Addressing a woman","text":"እንዴት ነሽ?"}],"notes":[{"type":"AMBIGUITY","message":"Gender unknown"}],
                   "qualityTier":"BETA","replayed":false,"usage":{"featureCode":"TRANSLATE","unitsCharged":1,"unit":"REQUEST","usageSource":"PLAN_ALLOWANCE","remaining":9,"creditBalance":4.75,"resetsAt":"2026-11-17T21:00:00Z"}}""",
            ),
        )
        val a = actions()
        val out = run(a, tr)
        val r = (out as AiOutcome.Success).result
        assertEquals("እንዴት ነህ?", r.text)
        assertEquals("እንዴት ነሽ?", r.alternatives.single().text)
        assertEquals("Addressing a woman", r.alternatives.single().label)
        assertEquals(listOf("Gender unknown"), r.notes)
        assertEquals(9, r.remaining)
        assertEquals(4.75, r.creditBalance!!, 0.0001)
        assertEquals(1_794_949_200_000L, r.resetsAtMs)
        assertEquals(4L, a.availability.creditBalance) // the strip sees the spent balance immediately, before the next poll
        assertFalse(r.replayed)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/ai/translate", req.path)
        assertEquals("7d0a3c7e-1b1a-4c55-8a0e-1d2a3b4c5d6e", req.getHeader("Idempotency-Key"))
        assertEquals("KEYBOARD", req.getHeader("X-Client-Surface"))
        assertEquals("ANDROID", req.getHeader("X-Client-Platform"))
        assertEquals("Bearer access-token", req.getHeader("Authorization"))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("How are you?", body["text"]!!.jsonPrimitive.content)
        assertEquals("am", body["destinationLanguage"]!!.jsonPrimitive.content)
        assertEquals("11111111-1111-4111-8111-111111111111", body["destinationProfileId"]!!.jsonPrimitive.content)
        assertEquals("POLITE", body["style"]!!.jsonPrimitive.content)
        assertEquals("HONORIFIC", body["addressee"]!!.jsonObject["formality"]!!.jsonPrimitive.content)
        assertEquals("FEMININE", body["addressee"]!!.jsonObject["gender"]!!.jsonPrimitive.content)
        assertFalse("source language is detected by the server", "sourceLanguage" in body)
        assertFalse("history is not saved", "saveToHistory" in body)
    }

    @Test fun saveToHistoryIsSentOnlyWhileHistoryIsOn() {
        val translated = """{"requestId":"r","destinationLanguage":"en","translatedText":"Hi","qualityTier":"BETA","replayed":false}"""
        val transformed = """{"requestId":"r","resultText":"Hi","qualityTier":"BETA","replayed":false}"""
        server.enqueue(json(200, translated))
        server.enqueue(json(200, transformed))
        server.enqueue(json(200, translated))
        val a = actions()
        saveToHistory = true // read per request: it takes effect on the next call
        run(a, tr)
        run(a, AiTask.Grammar)
        saveToHistory = false
        run(a, tr)
        val bodies = (1..3).map { Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject }
        assertEquals("true", bodies[0]["saveToHistory"]!!.jsonPrimitive.content)
        assertEquals("true", bodies[1]["saveToHistory"]!!.jsonPrimitive.content)
        assertFalse("off again: the member is absent (contract default false)", "saveToHistory" in bodies[2])
    }

    @Test fun plainLanguageTranslateOmitsProfileAndAddressee() {
        server.enqueue(json(200, """{"requestId":"r","destinationLanguage":"en","translatedText":"Hi","qualityTier":"BETA","replayed":false}"""))
        run(actions(), AiTask.Translate(AiDestination("lang:en", "English", "en")), "ሰላም")
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(setOf("text", "destinationLanguage", "preserveNames"), body.keys)
    }

    @Test fun grammarRewriteAndToneUseTheTransformEndpoint() {
        val ok = """{"requestId":"r","task":"X","resultText":"Fixed","qualityTier":"BETA","replayed":false}"""
        repeat(3) { server.enqueue(json(200, ok)) }
        val a = actions()
        run(a, AiTask.Grammar, "teh cat")
        run(a, AiTask.Rewrite(null), "teh cat")
        run(a, AiTask.Rewrite(AiTone.POLITE), "teh cat")
        fun next() = server.takeRequest().let { it.path to Json.parseToJsonElement(it.body.readUtf8()).jsonObject }
        val (p1, b1) = next()
        val (_, b2) = next()
        val (p3, b3) = next()
        assertEquals("/api/v1/ai/transform", p1)
        assertEquals("/api/v1/ai/transform", p3)
        assertEquals("GRAMMAR_CORRECTION", b1["task"]!!.jsonPrimitive.content)
        assertEquals("GRAMMAR", b1["options"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        assertEquals("REWRITE", b2["task"]!!.jsonPrimitive.content)
        assertEquals("NATURAL", b2["options"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        assertEquals("TONE_ADJUST", b3["task"]!!.jsonPrimitive.content)
        assertEquals("POLITE", b3["options"]!!.jsonObject["tone"]!!.jsonPrimitive.content)
        assertEquals("teh cat", b3["text"]!!.jsonPrimitive.content)
    }

    /** A3-04: availability is read on every key; it is rebuilt only when something changed. */
    @Test fun availabilityIsReusedUntilSomethingChanges() {
        val a = actions()
        val first = a.availability
        assertSame(first, a.availability)
        a.changed()
        assertNotSame(first, a.availability)
        conn.online = false
        assertEquals(AiBlock.OFFLINE, a.availability.block)
    }

    @Test fun anAnswerUpdatesThePlanHint() {
        server.enqueue(json(200, """{"requestId":"r","task":"GRAMMAR_CORRECTION","resultText":"Ok","qualityTier":"BETA","replayed":false,"usage":{"featureCode":"GRAMMAR_CORRECTION","unitsCharged":1,"unit":"REQUEST","usageSource":"PLAN_ALLOWANCE","remaining":3}}"""))
        val a = actions()
        var changed = 0
        a.addAvailabilityListener { changed++ }
        run(a, AiTask.Grammar)
        assertEquals(3, a.availability.quota[AiTaskKind.GRAMMAR]!!.remaining)
        assertTrue(changed > 0)
    }

    // ------------------------------------------------------------ retry, replay, cancel, timeout

    @Test fun retryAfterANetworkErrorSendsTheSameKeyAndTheServerReplays() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(json(200, """{"requestId":"r","destinationLanguage":"am","translatedText":"ሰላም","qualityTier":"BETA","replayed":true}"""))
        val a = actions()
        val first = run(a, tr, key = "key-A")
        assertTrue(failure(first).retrySameKey)
        val second = run(a, tr, key = "key-A")
        assertTrue((second as AiOutcome.Success).result.replayed)
        assertEquals("key-A", server.takeRequest().getHeader("Idempotency-Key"))
        assertEquals("key-A", server.takeRequest().getHeader("Idempotency-Key"))
    }

    /** ADR 0007 D25: the server's own failure answer is final (a new key next time); a bare gateway timeout is not. */
    @Test fun aServerFailureAnswerRotatesTheKeyButAGatewayTimeoutKeepsIt() {
        val a = actions()
        server.enqueue(problem(503, "PROVIDER_UNAVAILABLE"))
        assertFalse(failure(run(a, tr, key = "key-A")).retrySameKey)
        server.enqueue(problem(504, "PROVIDER_TIMEOUT"))
        assertFalse(failure(run(a, tr, key = "key-B")).retrySameKey)
        server.enqueue(json(504, "<html>gateway timeout</html>"))
        val gateway = failure(run(a, tr, key = "key-C"))
        assertEquals(AiFailure.Timeout, gateway)
        assertTrue(gateway.retrySameKey)
    }

    @Test fun cancelAbortsTheCallAndNoOutcomeIsDelivered() {
        server.enqueue(json(200, "{}").setHeadersDelay(3, TimeUnit.SECONDS))
        val a = actions()
        val w = Waiter()
        val call = a.submit(AiRequest("k", AiTask.Grammar, "text"), w.callback)
        server.takeRequest(2, TimeUnit.SECONDS)
        call.cancel()
        assertTrue("no outcome after cancel", w.none(1_000))
    }

    @Test fun aSlowServerEndsInTimeoutAtTheClientLimit() {
        server.enqueue(json(200, "{}").setHeadersDelay(3, TimeUnit.SECONDS))
        server.enqueue(json(200, """{"outcome":"CANCELLED"}""")) // the server hears of the timeout
        val out = run(actions(callTimeouts = { 1L }), AiTask.Grammar, key = "k")
        assertEquals(AiFailure.Timeout, failure(out))
    }

    /** Reliability (ADR 0040, B): a refused connection is "can't reach the server", fast, retried with the same key. */
    @Test fun anUnreachableServerIsReportedAsUnreachableWithTheSameKeyRetry() {
        server.shutdown()
        val t0 = System.nanoTime()
        val out = run(actions(), AiTask.Grammar, key = "k")
        assertEquals(AiFailure.Unreachable, failure(out))
        assertTrue(failure(out).retrySameKey)
        assertTrue("fails fast", System.nanoTime() - t0 < TimeUnit.SECONDS.toNanos(5))
    }

    /** A host that never answers the connection attempt (the phone build with 10.0.2.2) ends at the connect timeout. */
    @Test fun aConnectTimeoutIsUnreachableNotTooLong() {
        // 10.255.255.1 is a non-routable address: the TCP connect hangs until the connect timeout.
        val client = rig.clients.okHttpClient.newBuilder().connectTimeout(300, TimeUnit.MILLISECONDS).build()
        val a = ServerAiActions(client, "http://10.255.255.1:8080", session, conn, { profiles to rules },
            EntitlementManager(client, rig.baseUrl, session, EntitlementTokenVerifier(PinnedKeys.NONE), EntitlementTokenStore(rig.files)),
            { false }, direct)
        val w = Waiter()
        a.submit(AiRequest("k", AiTask.Grammar, "text"), w.callback)
        assertEquals(AiFailure.Unreachable, failure(w.await(10_000)))
    }

    /** The connect timeout of the AI calls is short and separate from their call timeouts. */
    @Test fun theConnectTimeoutIsShortAndTheCallTimeoutsStay() {
        val a = actions()
        for (kind in AiTaskKind.values()) {
            val c = a.clientFor(kind)
            assertTrue(kind.name, c.connectTimeoutMillis <= AiTimeouts.CONNECT_SECONDS * 1000)
            assertEquals(kind.name, AiTimeouts.callTimeoutSeconds(kind) * 1000, c.callTimeoutMillis.toLong())
        }
    }

    /** A server that took the request and then went silent is still "That took too long". */
    @Test fun aSilentServerAfterTheRequestIsATimeout() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(json(200, """{"outcome":"CANCELLED"}""")) // the server hears of the timeout
        val out = run(actions(callTimeouts = { 1L }), AiTask.Grammar, key = "k")
        assertEquals(AiFailure.Timeout, failure(out))
    }

    /** A request that cannot even be built (a broken base URL) still ends with an outcome, and nothing is sent. */
    @Test fun aBrokenBaseUrlEndsWithAnOutcome() {
        val entitlements = EntitlementManager(rig.clients.okHttpClient, rig.baseUrl, session, EntitlementTokenVerifier(PinnedKeys.NONE), EntitlementTokenStore(rig.files))
        val a = ServerAiActions(rig.clients.okHttpClient, "not a url", session, conn, { profiles to rules }, entitlements, { false }, direct)
        val w = Waiter()
        a.submit(AiRequest("k", AiTask.Grammar, "text"), w.callback)
        assertEquals(AiFailure.Other, failure(w.await()))
        assertEquals(0, server.requestCount)
    }

    @Test fun offlineMakesNoRequestAtAll() {
        conn.online = false
        val a = actions()
        assertEquals(AiBlock.OFFLINE, a.availability.block)
        assertEquals(AiFailure.Offline, failure(run(a, AiTask.Grammar)))
        assertEquals(0, server.requestCount)
    }

    // ------------------------------------------------------------ every error state, through the real client

    @Test fun quotaExceededCarriesTheResetTimeAndUpgradeHint() {
        server.enqueue(problem(429, "QUOTA_EXCEEDED", ""","featureCode":"TRANSLATE","resetAt":"2026-11-17T21:00:00Z","upgradeOptions":[{"planCode":"PREMIUM"}]""").setHeader("Retry-After", "3600"))
        val f = failure(run(actions(), tr)) as AiFailure.QuotaExceeded
        assertEquals(1_794_949_200_000L, f.resetAtMs)
        assertTrue(f.canUpgrade)
        server.enqueue(problem(429, "QUOTA_EXCEEDED", ""","resetAt":"2026-11-17T21:00:00Z","upgradeOptions":[]"""))
        assertFalse((failure(run(actions(), tr)) as AiFailure.QuotaExceeded).canUpgrade)
    }

    @Test fun quotaExceededSeparatesPlanOptionsFromCreditPackOptions() {
        val a = actions()
        fun quota(options: String): AiFailure.QuotaExceeded {
            server.enqueue(problem(429, "QUOTA_EXCEEDED", ""","featureCode":"TRANSLATE","creditBalance":0,"upgradeOptions":$options"""))
            return failure(run(a, tr)) as AiFailure.QuotaExceeded
        }
        val both = quota("""[{"type":"PLAN","productCode":"PLAN_PREMIUM"},{"type":"CREDIT_PACK","productCode":"CREDITS_500"}]""")
        assertEquals(0L, a.availability.creditBalance) // an insufficient-credit refusal updates the strip at once
        assertTrue(both.canUpgrade)
        assertTrue(both.canBuyCredits)
        val creditsOnly = quota("""[{"type":"CREDIT_PACK","productCode":"CREDITS_100"},{"type":"CREDIT_PACK","productCode":"CREDITS_500"}]""")
        assertEquals(0.0, creditsOnly.creditBalance!!, 0.0001)
        assertFalse(creditsOnly.canUpgrade)
        assertTrue(creditsOnly.canBuyCredits)
        assertEquals(AiLink.BUY_CREDITS, creditsOnly.link)
        val plansOnly = quota("""[{"type":"PLAN","productCode":"PLAN_PREMIUM"}]""")
        assertTrue(plansOnly.canUpgrade)
        assertFalse(plansOnly.canBuyCredits)
        val none = quota("[]")
        assertFalse(none.canUpgrade)
        assertFalse(none.canBuyCredits)
        assertEquals(AiLink.UPGRADE, none.link) // nothing offered: the plans screen still
    }

    @Test fun serverCodesMapToToolbarStates() {
        val cases = listOf(
            problem(429, "RATE_LIMITED").setHeader("Retry-After", "20") to AiFailure.RateLimited(20),
            problem(403, "FEATURE_NOT_ENTITLED") to AiFailure.NotEntitled,
            problem(403, "ON_DEVICE_ONLY_PREFERRED") to AiFailure.OnDeviceOnly,
            problem(403, "CONSENT_REQUIRED", ""","consentCode":"AI_PROCESSING"""") to AiFailure.ConsentRequired("AI_PROCESSING"),
            problem(422, "OUTPUT_GUARDRAIL_FAILED") to AiFailure.GuardrailFailed,
            problem(422, "CONTENT_REJECTED") to AiFailure.ContentRejected,
            problem(422, "LANGUAGE_PAIR_UNAVAILABLE") to AiFailure.LanguageUnsupported,
            problem(409, "REQUEST_IN_PROGRESS") to AiFailure.Busy(),
            problem(409, "REQUEST_IN_PROGRESS").setHeader("Retry-After", "7") to AiFailure.Busy(7),
            problem(409, "IDEMPOTENCY_KEY_REUSED") to AiFailure.ResultExpired,
            problem(409, "PROFILE_NOT_ACTIVE") to AiFailure.DestinationGone,
            problem(400, "VALIDATION_FAILED", ""","errors":[{"field":"destinationLanguage","code":"SAME_LANGUAGE","message":"m"}]""") to AiFailure.SameLanguage,
            problem(400, "VALIDATION_FAILED", ""","errors":[{"field":"destinationProfileId","code":"NOT_FOUND","message":"m"}]""") to AiFailure.DestinationGone,
            problem(403, "GUEST_NOT_ALLOWED") to AiFailure.SignInRequired,
            problem(403, "ATTESTATION_REQUIRED") to AiFailure.SignInRequired,
            problem(403, "ACCOUNT_SUSPENDED") to AiFailure.AccountBlocked,
            problem(503, "PROVIDER_UNAVAILABLE") to AiFailure.ServiceUnavailable,
            json(502, "<html>bad gateway</html>") to AiFailure.ServiceUnavailable,
            problem(400, "VALIDATION_FAILED") to AiFailure.Invalid(null),
            problem(400, "INPUT_TOO_LONG", ""","errors":[{"field":"originalEmail","code":"TOO_LONG","message":"m"}]""") to AiFailure.InputTooLong("originalEmail"),
            problem(426, "APP_VERSION_UNSUPPORTED", ""","minSupportedAppVersion":"2.1.0"""") to AiFailure.UpdateRequired,
        )
        val a = actions()
        for ((response, expected) in cases) {
            server.enqueue(response)
            assertEquals(expected, failure(run(a, AiTask.Grammar)))
        }
    }

    @Test fun anUnreadableSuccessBodyIsAnOtherFailure() {
        server.enqueue(json(200, "not json"))
        server.enqueue(json(200, """{"requestId":"r","translatedText":"   "}"""))
        val a = actions()
        assertEquals(AiFailure.Other, failure(run(a, tr)))
        assertEquals(AiFailure.Other, failure(run(a, tr)))
    }

    // ------------------------------------------------------------ availability and destinations

    @Test fun availabilityReflectsSessionUpdateAndNetwork() {
        val a = actions()
        assertEquals(AiBlock.NONE, a.availability.block)
        conn.set(false)
        assertEquals(AiBlock.OFFLINE, a.availability.block)
        conn.set(true)
        session.signedIn = false
        assertEquals(AiBlock.SIGNED_OUT, a.availability.block)
        updateRequired = true
        assertEquals(AiBlock.UPDATE_REQUIRED, a.availability.block)
    }

    @Test fun connectivityChangesNotifyListeners() {
        val a = actions()
        var n = 0
        val h = a.addAvailabilityListener { n++ }
        conn.set(false)
        conn.set(true)
        assertEquals(2, n)
        h.close()
        conn.set(false)
        assertEquals(2, n)
    }

    @Test fun destinationsListProfilesFirstThenPlainLanguages() {
        val d = actions().destinations()
        assertEquals(listOf("Boss", "Mum"), d.take(2).map { it.label }) // by sort order
        assertTrue(d.take(2).all { it.isProfile })
        assertEquals(listOf("en", "am", "ti", "om", "ar"), d.drop(2).map { it.language })
        assertTrue(d.drop(2).none { it.isProfile })
        val mum = d.first { it.label == "Mum" }
        assertEquals("11111111-1111-4111-8111-111111111111", mum.serverProfileId)
        assertEquals("HONORIFIC", mum.formality)
    }

    @Test fun defaultDestinationFollowsAppRulesThenTheFirstProfileThenEnglish() {
        val a = actions()
        assertEquals("Mum", a.defaultDestination("com.chat").label)
        assertEquals("ti", a.defaultDestination("com.mail").language)
        assertEquals("Boss", a.defaultDestination("com.unknown").label)
        assertEquals("Boss", a.defaultDestination(null).label)
        profiles = emptyList()
        rules = emptyList()
        assertEquals("en", actions().defaultDestination("com.chat").language)
    }

    // ------------------------------------------------------------ cancel (AI-01)

    private val translated = """{"requestId":"r","destinationLanguage":"en","translatedText":"Hi","qualityTier":"BETA","replayed":false}"""
    private val plain = AiTask.Translate(AiDestination("lang:en", "English", "en"))

    /**
     * Starts a request the server never answers, waits until it has arrived, then aborts it like the user's Cancel; the
     * server's answers to the cancel ([cancelAnswers]) are queued only after the request arrived (the queue is in order).
     */
    private fun startAndAbort(a: ServerAiActions, key: String, vararg cancelAnswers: MockResponse, text: String = "ሰላም"): okhttp3.mockwebserver.RecordedRequest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val call = a.submit(AiRequest(key, plain, text)) { }
        val sent = server.takeRequest(5, TimeUnit.SECONDS)!!
        cancelAnswers.forEach { server.enqueue(it) }
        call.cancel()
        return sent
    }

    @Test fun cancellingARunningRequestTellsTheServerToReleaseIt() {
        val a = actions()
        val sent = startAndAbort(a, "7d0a3c7e-1b1a-4c55-8a0e-1d2a3b4c5d6e", json(200, """{"outcome":"CANCELLED"}"""))
        assertEquals("/api/v1/ai/translate", sent.path)
        val cancel = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", cancel.method)
        assertEquals("/api/v1/ai/requests/7d0a3c7e-1b1a-4c55-8a0e-1d2a3b4c5d6e/cancel", cancel.path)
        assertEquals("Bearer access-token", cancel.getHeader("Authorization"))
        assertEquals(0L, cancel.bodySize) // no text goes with a cancel
    }

    @Test fun aFinishedRequestIsNotCancelledOnTheServer() {
        server.enqueue(json(200, translated))
        val a = actions()
        val w = Waiter()
        val call = a.submit(AiRequest("7d0a3c7e-1b1a-4c55-8a0e-1d2a3b4c5d6e", plain, "ሰላም"), w.callback)
        w.await()
        call.cancel()
        assertEquals(1, server.requestCount)
    }

    /** The cancelled request had finished and was charged: the same request asked again replays it, no second charge. */
    @Test fun anIdenticalRunAfterACancelThatFoundTheRequestCompletedReusesItsKey() {
        val a = actions()
        startAndAbort(a, "11111111-aaaa-4bbb-8ccc-111111111111", json(200, """{"outcome":"COMPLETED"}"""))
        server.takeRequest() // the cancel
        server.enqueue(json(200, translated))
        run(a, plain, "ሰላም", key = "22222222-aaaa-4bbb-8ccc-222222222222")
        assertEquals("11111111-aaaa-4bbb-8ccc-111111111111", server.takeRequest().getHeader("Idempotency-Key"))
    }

    @Test fun aCancelledRequestsKeyIsNeverReusedAndADifferentTextGetsItsOwnKey() {
        val a = actions()
        startAndAbort(a, "11111111-aaaa-4bbb-8ccc-111111111111", json(200, """{"outcome":"CANCELLED"}"""))
        server.takeRequest() // the cancel
        server.enqueue(json(200, translated))
        run(a, plain, "ሰላም", key = "22222222-aaaa-4bbb-8ccc-222222222222")
        assertEquals("22222222-aaaa-4bbb-8ccc-222222222222", server.takeRequest().getHeader("Idempotency-Key"))
        startAndAbort(a, "33333333-aaaa-4bbb-8ccc-333333333333", json(200, """{"outcome":"COMPLETED"}"""), text = "first text")
        server.takeRequest() // the cancel: completed
        server.enqueue(json(200, translated))
        run(a, plain, "another text", key = "44444444-aaaa-4bbb-8ccc-444444444444")
        assertEquals("a changed text is another request", "44444444-aaaa-4bbb-8ccc-444444444444", server.takeRequest().getHeader("Idempotency-Key"))
    }

    @Test fun aCancelThatFindsNothingIsAskedOnceMore() {
        val a = actions()
        startAndAbort(a, "11111111-aaaa-4bbb-8ccc-111111111111", json(200, """{"outcome":"NOT_FOUND"}"""), json(200, """{"outcome":"CANCELLED"}"""))
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS)!!.path!!.endsWith("/cancel"))
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS)!!.path!!.endsWith("/cancel"))
    }

    @Test fun aFailingCancelNeverBreaksTheNextRun() {
        val a = actions()
        startAndAbort(a, "11111111-aaaa-4bbb-8ccc-111111111111", MockResponse().setResponseCode(500))
        server.takeRequest()
        server.enqueue(json(200, translated))
        assertTrue(run(a, plain, "ሰላም", key = "22222222-aaaa-4bbb-8ccc-222222222222") is AiOutcome.Success)
    }

    /** A cancel found the request completed, the replaying run then timed out: Retry (same key) still replays it. */
    @Test fun aRetryAfterATimedOutReplayStillReplaysTheCompletedKey() {
        val a = actions(callTimeouts = { 1L })
        startAndAbort(a, "11111111-aaaa-4bbb-8ccc-111111111111", json(200, """{"outcome":"COMPLETED"}"""))
        server.takeRequest() // the cancel: completed
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) // the replay times out
        server.enqueue(json(200, """{"outcome":"COMPLETED"}""")) // its cancel
        assertEquals(AiFailure.Timeout, failure(run(a, plain, "ሰላም", key = "22222222-aaaa-4bbb-8ccc-222222222222")))
        assertEquals("11111111-aaaa-4bbb-8ccc-111111111111", server.takeRequest().getHeader("Idempotency-Key"))
        server.takeRequest(5, TimeUnit.SECONDS) // the cancel after the timeout
        server.enqueue(json(200, translated))
        assertTrue(run(a, plain, "ሰላም", key = "22222222-aaaa-4bbb-8ccc-222222222222") is AiOutcome.Success) // Retry
        assertEquals("11111111-aaaa-4bbb-8ccc-111111111111", server.takeRequest().getHeader("Idempotency-Key"))
        // A final answer ends the replay: the next run is a new request with its own key.
        server.enqueue(json(200, translated))
        run(a, plain, "ሰላም", key = "33333333-aaaa-4bbb-8ccc-333333333333")
        assertEquals("33333333-aaaa-4bbb-8ccc-333333333333", server.takeRequest().getHeader("Idempotency-Key"))
    }

    /** The client's timeout does not stop the server: it hears of it, like of the user's Cancel. */
    @Test fun aClientTimeoutCancelsTheRequestOnTheServer() {
        val a = actions(callTimeouts = { 1L })
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(json(200, """{"outcome":"COMPLETED"}"""))
        assertEquals(AiFailure.Timeout, failure(run(a, plain, "ሰላም", key = "11111111-aaaa-4bbb-8ccc-111111111111")))
        server.takeRequest()
        val cancel = server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("/api/v1/ai/requests/11111111-aaaa-4bbb-8ccc-111111111111/cancel", cancel?.path)
        // Completed: Retry (same key) replays it.
        server.enqueue(json(200, translated))
        run(a, plain, "ሰላም", key = "11111111-aaaa-4bbb-8ccc-111111111111")
        assertEquals("11111111-aaaa-4bbb-8ccc-111111111111", server.takeRequest().getHeader("Idempotency-Key"))
    }

    /** The cancel after a timeout stopped the request: its key is spent, so Retry is sent with another one. */
    @Test fun aRetryAfterATimeoutTheServerCancelledUsesANewKey() {
        val a = actions(callTimeouts = { 1L })
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(json(200, """{"outcome":"CANCELLED"}"""))
        assertEquals(AiFailure.Timeout, failure(run(a, plain, "ሰላም", key = "11111111-aaaa-4bbb-8ccc-111111111111")))
        server.takeRequest()
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS)!!.path!!.endsWith("/cancel"))
        server.enqueue(json(200, translated))
        assertTrue(run(a, plain, "ሰላም", key = "11111111-aaaa-4bbb-8ccc-111111111111") is AiOutcome.Success)
        val retry = server.takeRequest().getHeader("Idempotency-Key")!!
        assertTrue(retry, retry != "11111111-aaaa-4bbb-8ccc-111111111111" && java.util.UUID.fromString(retry) != null)
    }

    /** Cancel right after the answer arrived (it is then dropped): the same request run again replays the charged result. */
    @Test fun aCancelJustAfterTheAnswerArrivedKeepsTheResultForTheNextIdenticalRun() {
        val a = actions()
        server.enqueue(json(200, translated))
        val submitted = java.util.concurrent.CountDownLatch(1)
        val cancelled = java.util.concurrent.CountDownLatch(1)
        val call = java.util.concurrent.atomic.AtomicReference<com.qalsmartkeyboard.ime.ai.AiCall>()
        call.set(a.submit(AiRequest("11111111-aaaa-4bbb-8ccc-111111111111", plain, "ሰላም")) {
            // The answer is on its way to the main thread when the user taps Cancel.
            submitted.await(5, TimeUnit.SECONDS)
            call.get().cancel()
            cancelled.countDown()
        })
        submitted.countDown()
        assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        server.takeRequest()
        server.enqueue(json(200, translated))
        run(a, plain, "ሰላም", key = "22222222-aaaa-4bbb-8ccc-222222222222")
        assertEquals("11111111-aaaa-4bbb-8ccc-111111111111", server.takeRequest().getHeader("Idempotency-Key"))
        assertEquals("no cancel was sent for a finished request", 2, server.requestCount)
    }

    /** A slow cancel never holds an identical run for long: after about 2 s it is sent with its own key. */
    @Test fun anIdenticalRunWaitsForASlowCancelAtMostAboutTwoSeconds() {
        val runner = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val a = actions(cancelRunner = runner)
            startAndAbort(a, "11111111-aaaa-4bbb-8ccc-111111111111", json(200, """{"outcome":"COMPLETED"}""").setHeadersDelay(5, TimeUnit.SECONDS))
            server.enqueue(json(200, translated))
            val t0 = System.nanoTime()
            val w = Waiter()
            a.submit(AiRequest("22222222-aaaa-4bbb-8ccc-222222222222", plain, "ሰላም"), w.callback)
            assertTrue(w.await(10_000) is AiOutcome.Success)
            val waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
            assertTrue("waited $waitedMs ms", waitedMs in 1_500..4_000)
            assertTrue(server.takeRequest(5, TimeUnit.SECONDS)!!.path!!.endsWith("/cancel"))
            assertEquals("22222222-aaaa-4bbb-8ccc-222222222222", server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("Idempotency-Key"))
        } finally {
            runner.shutdownNow()
        }
    }
}
