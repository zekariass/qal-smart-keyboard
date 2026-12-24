package com.qalsmartkeyboard.api

import com.qalsmartkeyboard.api.generated.apis.AuthApi
import com.qalsmartkeyboard.api.generated.apis.ConfigApi
import com.qalsmartkeyboard.api.generated.models.AuthSession
import okhttp3.Call
import okhttp3.CertificatePinner
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Transport settings. [certificatePins] is the optional pinning hook of ADR 0016: the decision
 * is NOT to pin the API (SD 18), so production config leaves it empty. When non-empty it maps a
 * host pattern to `sha256/...` SPKI pins (OkHttp [CertificatePinner]); it is ignored for
 * loopback hosts.
 */
data class TransportConfig(
    val baseUrl: String,
    val client: ClientInfo,
    val certificatePins: Map<String, List<String>> = emptyMap(),
    /** Separate from the call timeouts: an unreachable server fails fast instead of stalling the UI (ADR 0040, B). */
    val connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    val readTimeoutMs: Long = 30_000,
    val writeTimeoutMs: Long = 30_000,
    val callTimeoutMs: Long = 60_000,
    val logger: CallLogger = CallLogger { _, _, _ -> },
    /** The phone's network/SIM country hints for billing calls (ADR 0045); null sends none. */
    val countryHints: CountryHintSource? = null,
    /**
     * Additional hosts allowed to use cleartext, beyond [LOCAL_HOSTS]. Intended for debug builds pointed at a dev
     * machine on the LAN (`-Pqal.apiBaseUrl=http://<pc-ip>:<port>`) — the app passes none in release, so cleartext
     * stays loopback-only there.
     */
    val extraCleartextHosts: Set<String> = emptySet(),
) {
    init {
        val url = baseUrl.toHttpUrl()
        require(url.isHttps || url.host in LOCAL_HOSTS + extraCleartextHosts) { "plain http is only allowed for the local stack" }
        certificatePins.forEach { (host, pins) ->
            require(host.isNotBlank() && pins.isNotEmpty() && pins.all { it.startsWith("sha256/") }) {
                "pins must be sha256/ SPKI hashes"
            }
        }
    }

    companion object {
        /** Hosts that may use cleartext: the local stack (`10.0.2.2` is the emulator's host loopback). */
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

        /** The emulator's alias for the development machine: unreachable from a physical phone. */
        const val EMULATOR_HOST = "10.0.2.2"

        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000L

        /**
         * True when [baseUrl] points at the emulator-only host [EMULATOR_HOST]. A build like that on a physical phone
         * can never reach the server (every AI call used to hang until its timeout); see `android/README.md` for
         * building against a phone (`-Pqal.apiBaseUrl=http://localhost:8080` with `adb reverse`).
         */
        fun isEmulatorOnly(baseUrl: String): Boolean =
            try {
                baseUrl.toHttpUrl().host == EMULATOR_HOST
            } catch (e: IllegalArgumentException) {
                false
            }
    }
}

/**
 * Wires the OkHttp stack and the generated APIs for one process.
 *
 * Main client interceptors, in order: client headers, country hints (billing paths only, ADR 0045), bearer,
 * correlation-id capture; the
 * [TokenAuthenticator] handles 401. Refresh calls use a second client with the same headers and
 * logging but neither bearer nor authenticator, so a refresh can never recurse. [anonymousAuth] is the auth API over
 * that bearer-free client: sign-in calls that must not carry the stored session (ADR 0035).
 */
class ApiClients(val config: TransportConfig, val session: SessionManager) {

    private val base: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(config.writeTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .apply {
            val url = config.baseUrl.toHttpUrl()
            if (config.certificatePins.isNotEmpty() && url.host !in TransportConfig.LOCAL_HOSTS + config.extraCleartextHosts) {
                val pinner = CertificatePinner.Builder()
                config.certificatePins.forEach { (host, pins) -> pinner.add(host, *pins.toTypedArray()) }
                certificatePinner(pinner.build())
            }
        }
        .build()

    private val refreshClient: OkHttpClient = base.newBuilder()
        .addInterceptor(ClientHeadersInterceptor(config.client))
        .addInterceptor(CorrelationIdInterceptor(config.logger))
        .build()

    /**
     * The refresh call alone: [refreshClient] with timeouts short enough that a lost answer, sent once more by
     * [TokenAuthenticator], still reaches the server inside its 30 s reuse grace window (ADR 0007 D8). Sign-in calls keep
     * the longer timeouts (an attested guest creation waits for the platform's verdict).
     */
    private val refreshOnlyClient: OkHttpClient = refreshClient.newBuilder()
        .readTimeout(capped(config.readTimeoutMs, REFRESH_READ_TIMEOUT_MS), TimeUnit.MILLISECONDS)
        .writeTimeout(capped(config.writeTimeoutMs, REFRESH_READ_TIMEOUT_MS), TimeUnit.MILLISECONDS)
        .callTimeout(capped(config.callTimeoutMs, REFRESH_CALL_TIMEOUT_MS), TimeUnit.MILLISECONDS)
        .build()

    val okHttpClient: OkHttpClient = base.newBuilder()
        .addInterceptor(ClientHeadersInterceptor(config.client))
        .apply { config.countryHints?.let { addInterceptor(CountryHintsInterceptor(it)) } }
        .addInterceptor(BearerInterceptor(session))
        .addInterceptor(CorrelationIdInterceptor(config.logger))
        .authenticator(TokenAuthenticator(session, AuthApi(config.baseUrl, refreshOnlyClient)))
        .build()

    /** Any generated API class over the main client: `clients.api(::AuthApi)`. */
    fun <A> api(create: (String, Call.Factory) -> A): A = create(config.baseUrl, okHttpClient)

    val auth: AuthApi by lazy { api(::AuthApi) }

    /**
     * The auth API without the session: no `Authorization` header and no refresh on 401. For sign-in calls that must
     * not present the stored token (ADR 0035: only a guest session meant for linking is sent on sign-in).
     */
    val anonymousAuth: AuthApi by lazy { AuthApi(config.baseUrl, refreshClient) }

    /** The client behind [anonymousAuth] (client headers and logging, no bearer, no refresh) for hand-written sign-in calls. */
    val anonymousClient: OkHttpClient get() = refreshClient
    val appConfig: ConfigApi by lazy { api(::ConfigApi) }

    private companion object {
        const val REFRESH_READ_TIMEOUT_MS = 10_000L
        const val REFRESH_CALL_TIMEOUT_MS = 12_000L

        /** [value] when it is a real limit below [cap], else [cap] (0 means "no timeout" to OkHttp). */
        fun capped(value: Long, cap: Long): Long = if (value <= 0) cap else minOf(value, cap)
    }
}

/** Stores the tokens of a sign-in, guest creation or refresh response and marks the session signed in. */
fun SessionManager.signedIn(session: AuthSession) = signedIn(TokenPair(session.accessToken, session.refreshToken))
