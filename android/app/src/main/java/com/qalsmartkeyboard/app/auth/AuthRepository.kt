package com.qalsmartkeyboard.app.auth

import com.qalsmartkeyboard.api.ApiClients
import com.qalsmartkeyboard.api.ApiError
import com.qalsmartkeyboard.api.ApiErrors
import com.qalsmartkeyboard.api.ProblemCodes
import com.qalsmartkeyboard.api.SessionState
import com.qalsmartkeyboard.api.SignedOutReason
import com.qalsmartkeyboard.api.apiCall
import com.qalsmartkeyboard.api.generated.apis.AuthApi
import com.qalsmartkeyboard.api.generated.models.AttestationEvidence
import com.qalsmartkeyboard.api.generated.models.AuthSession
import com.qalsmartkeyboard.api.generated.models.ClientPlatformEnum
import com.qalsmartkeyboard.api.generated.models.DeviceRegistration
import com.qalsmartkeyboard.api.generated.models.EmailLoginRequest
import com.qalsmartkeyboard.api.generated.models.EmailRegisterRequest
import com.qalsmartkeyboard.api.generated.models.EmailResendRequest
import com.qalsmartkeyboard.api.generated.models.EmailVerificationChallenge
import com.qalsmartkeyboard.api.generated.models.EmailVerifyRequest
import com.qalsmartkeyboard.api.generated.models.PasswordForgotRequest
import com.qalsmartkeyboard.api.generated.models.PasswordResetRequest
import com.qalsmartkeyboard.api.generated.infrastructure.Serializer
import com.qalsmartkeyboard.api.generated.models.GuestSessionRequest
import com.qalsmartkeyboard.api.generated.models.LogoutRequest
import com.qalsmartkeyboard.api.generated.models.OAuthExchangeRequest
import com.qalsmartkeyboard.api.generated.models.OtpStartRequest
import com.qalsmartkeyboard.api.generated.models.OtpVerifyRequest
import com.qalsmartkeyboard.api.generated.models.UserProfile
import com.qalsmartkeyboard.api.signedIn
import com.qalsmartkeyboard.data.secure.EncryptedFileStore
import com.qalsmartkeyboard.data.secure.StoreRead
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID

enum class AccountKind { GUEST, REGISTERED }

/** What the UI shows as "who am I": derived from the session state and the stored kind. */
sealed interface AccountStatus {
    data class SignedOut(val reason: SignedOutReason?) : AccountStatus
    data object Guest : AccountStatus
    data object Registered : AccountStatus
}

/** What happened to a guest's data when a sign-in carried the guest bearer (B2.6). */
enum class GuestLink {
    /** No guest was linked (no guest session, or it could not link and was discarded). */
    NONE,

    /** New identity: the guest account itself became the registered account (same user id). */
    UPGRADED_IN_PLACE,

    /** Existing account: the guest's data was merged into it. */
    MERGED,
}

class SignInOutcome(val kind: AccountKind, val isNewUser: Boolean, val guestLink: GuestLink)

class OtpChallengeInfo(val challengeId: UUID, val codeLength: Int, val expiresAtMs: Long, val resendAtMs: Long?)

/** Result of an e-mail sign-up (ADR 0033): signed in at once, or a code was e-mailed first. */
sealed interface EmailSignUp {
    class SignedIn(val outcome: SignInOutcome) : EmailSignUp
    class VerificationNeeded(val challenge: OtpChallengeInfo) : EmailSignUp
}

/**
 * The verification challenge a 403 `EMAIL_NOT_VERIFIED` carries (`challengeId`, `expiresAt`,
 * `resendAvailableAt`, `codeLength`), or null for any other error.
 */
fun ApiError.emailVerificationChallenge(): OtpChallengeInfo? {
    val http = this as? ApiError.Http ?: return null
    if (http.code != ProblemCodes.EMAIL_NOT_VERIFIED) return null
    fun str(name: String) = (http.extensions[name] as? JsonPrimitive)?.contentOrNull
    val id = str("challengeId")?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
    val length = (http.extensions["codeLength"] as? JsonPrimitive)?.intOrNull ?: 6
    fun ms(name: String) = str(name)?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
    return OtpChallengeInfo(id, length, ms("expiresAt") ?: 0, ms("resendAvailableAt"))
}

/** Device facts sent with a sign-in (`device`); no hardware identifiers. */
class DeviceInfo(val appVersion: String, val osVersion: String)


/**
 * Sign-in operations of the companion app over the typed client (A2.1). Failures are
 * [ApiError]s (see `ApiError`). No operation logs or
 * stores anything but the token pair (in the Keystore-backed [EncryptedTokenStore] behind the session) and
 * the account kind.
 *
 * **Bearer policy of sign-in calls (ADR 0035):** the calls that link a guest (`otp/start`, `otp/verify`,
 * `oauth/GOOGLE`, and the e-mail `register`, `login` and `verify` of ADR 0033) carry a bearer only when the stored session
 * is a guest's, so the server links the guest (B2.6). Any other stored session (a registered account, or one whose kind is
 * unknown) is never presented: the call goes out without it ([ApiClients.anonymousAuth]) and a successful sign-in
 * replaces it locally. If the guest bearer is refused and the session ends ([ApiError.SignedOut]: `GUEST_SESSION_INVALID`,
 * or a token the server cannot verify whose refresh failed; the authenticator has cleared the tokens), the same call is
 * repeated exactly once without a bearer: the guest's data is unreachable for this device anyway, and the user still gets
 * signed in. The e-mail calls that link nothing (`verify/resend`, `password/forgot`, `password/reset`) never carry one.
 */
class AuthRepository(
    private val clients: ApiClients,
    private val kinds: AccountKindStore,
    private val installations: InstallationIds,
    private val attestation: AttestationProvider,
    private val device: DeviceInfo,
    private val labels: AccountLabelStore? = null,
) {
    private val session get() = clients.session
    private val auth: AuthApi get() = clients.auth
    private val kind = MutableStateFlow(kinds.load())
    private val label = MutableStateFlow(labels?.load())
    private val guestCreation = Mutex()

    /**
     * Who is signed in, for "Signed in as ...": the masked phone number or the masked e-mail address of the last
     * sign-in, or null (unknown, a guest, or signed out). Only meaningful while [status] is [AccountStatus.Registered].
     */
    val accountLabel: StateFlow<String?> = label.asStateFlow()

    /**
     * Always true: since the ADR 0008 amendment of 2026-12-30 the server creates a guest whether or not this build can
     * attest (Play Integrity only decides the trial tier), so "Continue as guest" and the keyboard's auto-guest are
     * offered everywhere, the `direct` flavour and phones without Google Play services included.
     */
    val guestSupported: Boolean get() = true

    fun status(): Flow<AccountStatus> = combine(session.state, kind) { s, k -> toStatus(s, k) }

    fun currentStatus(): AccountStatus = toStatus(session.state.value, kind.value)

    private fun toStatus(s: SessionState, k: AccountKind?): AccountStatus = when (s) {
        is SessionState.SignedOut -> AccountStatus.SignedOut(s.reason)
        SessionState.SignedIn -> if (k == AccountKind.GUEST) AccountStatus.Guest else AccountStatus.Registered
    }

    suspend fun startOtp(phoneE164: String): OtpChallengeInfo {
        val request = OtpStartRequest(
            phoneNumber = phoneE164,
            channel = OtpStartRequest.Channel.SMS,
            installationId = installations.get(),
        )
        val c = signInCall { it.startPhoneOtp(request) }
        return OtpChallengeInfo(c.challengeId, c.codeLength, c.expiresAt.toInstant().toEpochMilli(), c.resendAvailableAt?.toInstant()?.toEpochMilli())
    }

    suspend fun verifyOtp(challengeId: UUID, code: String, ageConfirmed: Boolean): SignInOutcome {
        val request = OtpVerifyRequest(
            challengeId = challengeId,
            code = code,
            ageConfirmed = ageConfirmed.takeIf { it },
            device = deviceRegistration(),
        )
        return accept(signInCall { it.verifyPhoneOtp(request) })
    }

    suspend fun signInWithGoogle(idToken: String, nonce: String, displayName: String?, ageConfirmed: Boolean): SignInOutcome {
        val request = OAuthExchangeRequest(
            idToken = idToken,
            nonce = nonce,
            displayName = displayName?.take(120),
            ageConfirmed = ageConfirmed.takeIf { it },
            device = deviceRegistration(),
        )
        return accept(signInCall { it.exchangeOAuthIdToken(AuthApi.ProviderExchangeOAuthIdToken.GOOGLE, request) })
    }

    /**
     * E-mail sign-up (ADR 0033). The server answers 201 with a session when it does not require
     * verification, or 202 with a challenge (a code was e-mailed; no account exists yet). The
     * generated client types one success body per operation, so this call is made by hand over the
     * same OkHttp stack (client headers, error mapping) under the bearer policy: the main client with the guest bearer
     * when it links a guest, else the bearer-free one ([ApiClients.anonymousClient]). Neither the address nor the
     * password is logged.
     */
    suspend fun registerWithEmail(email: String, password: String, ageConfirmed: Boolean, displayName: String? = null): EmailSignUp {
        val request = EmailRegisterRequest(
            email = email.trim(),
            password = password,
            ageConfirmed = ageConfirmed,
            displayName = displayName?.trim()?.take(120)?.takeIf { it.isNotEmpty() },
            device = deviceRegistration(),
        )
        return signInVia { anonymous ->
            val json = Serializer.kotlinxSerializationJson
            val http = Request.Builder()
                .url(clients.config.baseUrl.trimEnd('/') + "/api/v1/auth/email/register")
                .post(json.encodeToString(EmailRegisterRequest.serializer(), request).toRequestBody(JSON))
                .header("Accept", "application/json")
                .build()
            (if (anonymous) clients.anonymousClient else clients.okHttpClient).newCall(http).execute().use { r ->
                val text = r.body?.string()
                if (!r.isSuccessful) throw ApiErrors.fromHttp(r.code, text, r.headers.toMultimap())
                try {
                    when (r.code) {
                        201 -> RegisterResponse.Session(json.decodeFromString(AuthSession.serializer(), text.orEmpty()))
                        202 -> RegisterResponse.Challenge(json.decodeFromString(EmailVerificationChallenge.serializer(), text.orEmpty()))
                        else -> throw ApiError.Unexpected(r.code)
                    }
                } catch (e: SerializationException) {
                    throw ApiError.Unexpected(r.code, e)
                } catch (e: IllegalArgumentException) {
                    throw ApiError.Unexpected(r.code, e)
                }
            }
        }.let {
            when (it) {
                is RegisterResponse.Session -> EmailSignUp.SignedIn(accept(it.session))
                is RegisterResponse.Challenge -> EmailSignUp.VerificationNeeded(it.challenge.toInfo())
            }
        }
    }

    /** E-mail sign-in. A 403 `EMAIL_NOT_VERIFIED` carries the challenge ([emailVerificationChallenge]). */
    suspend fun loginWithEmail(email: String, password: String): SignInOutcome {
        val request = EmailLoginRequest(email = email.trim(), password = password, device = deviceRegistration())
        return accept(signInCall { it.loginWithEmail(request) })
    }

    /** Proves the mailbox with the e-mailed code; creates the account (sign-up) or verifies it, and signs in. */
    suspend fun verifyEmail(challengeId: UUID, code: String): SignInOutcome {
        val request = EmailVerifyRequest(challengeId = challengeId, code = code, device = deviceRegistration())
        return accept(signInCall { it.verifyEmailCode(request) })
    }

    suspend fun resendEmailCode(challengeId: UUID): OtpChallengeInfo =
        apiCall { clients.anonymousAuth.resendEmailCode(EmailResendRequest(challengeId = challengeId)) }.toInfo()

    /** Always succeeds for a well-formed address (the server never says whether an account exists). */
    suspend fun forgotPassword(email: String) {
        apiCall { clients.anonymousAuth.forgotPassword(PasswordForgotRequest(email = email.trim())) }
    }

    /** Sets a new password with the e-mailed code; the server ends every session of the account. */
    suspend fun resetPassword(email: String, code: String, newPassword: String) {
        apiCall { clients.anonymousAuth.resetPassword(PasswordResetRequest(email = email.trim(), token = code, newPassword = newPassword)) }
    }

    private fun EmailVerificationChallenge.toInfo() = OtpChallengeInfo(
        challengeId, codeLength, expiresAt.toInstant().toEpochMilli(), resendAvailableAt?.toInstant()?.toEpochMilli(),
    )

    private sealed interface RegisterResponse {
        class Session(val session: AuthSession) : RegisterResponse
        class Challenge(val challenge: EmailVerificationChallenge) : RegisterResponse
    }

    /**
     * Guest session (`/auth/guest`, no bearer). When this build can attest ([AttestationProvider.isSupported]) it first
     * gets a server nonce and the Integrity (or mock) token over it and sends both: a valid verdict gives the VERIFIED
     * trial tier. When it cannot (the `direct` flavour, no Cloud project number), or the nonce call or the attestation
     * fails (no Google Play services, Play Integrity errors), the request goes out without an attestation and the server
     * makes a BASIC guest. Attestation never stops a guest from being created (ADR 0008 amendment 2026-12-30).
     *
     * One at a time (the keyboard's auto-guest and the app's button can overlap); a caller that waited for another's
     * guest gets that guest instead of a second one.
     *
     * **A lost guest (ADR 0008, "one guest per installation, no resume"):** the server refuses a second guest for an
     * installation id that already has one, and it cannot resume the old one. When this device lost its guest's tokens
     * (the session ended, for example by refresh-token reuse) and no registered account is signed in, a 403
     * `GUEST_NOT_ALLOWED` makes the client take a fresh installation id, as the ADR says, and try again **once** with a
     * new nonce and a new attestation. An id this client made itself and never used for a guest
     * ([InstallationIds.mayOwnGuest] false) is never replaced: the refusal cannot be about that id. Any other error (429,
     * 5xx, offline) and any registered account leave the id as it is.
     */
    suspend fun continueAsGuest(): SignInOutcome = guestCreation.withLock {
        if (kind.value == AccountKind.GUEST && session.tokens() != null) {
            return@withLock SignInOutcome(AccountKind.GUEST, isNewUser = false, guestLink = GuestLink.NONE)
        }
        try {
            createGuest()
        } catch (e: ApiError.Http) {
            if (!lostGuestHoldsTheInstallation(e)) throw e
            installations.rotate()
            createGuest()
        }
    }

    private suspend fun createGuest(): SignInOutcome {
        val request = GuestSessionRequest(
            installationId = installations.get(),
            platform = ClientPlatformEnum.ANDROID,
            attestation = evidenceOrNull(),
        )
        return accept(apiCall { clients.anonymousAuth.createGuestSession(request) })
    }

    /** The attestation to send, or null when this build or phone cannot produce one (the guest is then BASIC). */
    private suspend fun evidenceOrNull(): AttestationEvidence? {
        if (!attestation.isSupported) return null
        val nonce = try {
            apiCall { clients.anonymousAuth.createAttestationNonce() }.nonce
        } catch (_: ApiError.Http) {
            return null // e.g. the nonce limit: a BASIC guest is still better than none
        }
        return when (val r = attestation.attest(nonce)) {
            is AttestationResult.Token ->
                AttestationEvidence(provider = AttestationEvidence.Provider.PLAY_INTEGRITY, token = r.token, nonce = nonce)
            AttestationResult.Unavailable, AttestationResult.Failed -> null
        }
    }

    /** True when [e] may be the server's "this installation already has a guest" about a guest this device lost. */
    private fun lostGuestHoldsTheInstallation(e: ApiError.Http): Boolean =
        e.status == 403 && e.code == ProblemCodes.GUEST_NOT_ALLOWED &&
            session.tokens() == null && kind.value != AccountKind.REGISTERED && installations.mayOwnGuest()

    /**
     * Revokes the session on the server (best effort: offline or an already ended session must not
     * keep the user signed in locally) and wipes the tokens and the account kind.
     */
    suspend fun signOut() {
        if (session.state.value == SessionState.SignedIn) {
            try {
                apiCall { auth.logout(LogoutRequest(allDevices = false)) }
            } catch (_: ApiError) {
                // local sign-out proceeds; the refresh token expires on its own if the call never got through
            }
        }
        session.signedOut(SignedOutReason.SIGNED_OUT)
        forgetKind()
    }

    private fun forgetKind() {
        kind.value = null
        kinds.clear()
        label.value = null
        labels?.clear()
    }

    /** True when the stored session is a guest's that a sign-in should link (B2.6). */
    private fun linksGuest(): Boolean = kind.value == AccountKind.GUEST && session.tokens() != null

    /** One generated sign-in call under the bearer policy (class doc). */
    private suspend fun <T> signInCall(call: (AuthApi) -> T): T = signInVia { anonymous -> call(if (anonymous) clients.anonymousAuth else auth) }

    /**
     * One sign-in call under the bearer policy (class doc): [call] gets `anonymous = false` only to link a live guest
     * session (main client: guest bearer, refresh), else `true` (no bearer). At most one retry, and that one is anonymous.
     */
    private suspend fun <T> signInVia(call: (anonymous: Boolean) -> T): T {
        if (!linksGuest()) return apiCall { call(true) }
        return try {
            apiCall { call(false) }
        } catch (e: ApiError.SignedOut) {
            // The authenticator ended the dead guest session; make sure nothing of it is presented again.
            if (session.tokens() != null) session.signedOut(e.reason)
            forgetKind()
            apiCall { call(true) }
        }
    }

    private fun accept(s: AuthSession): SignInOutcome {
        val k = if (s.user.accountType == UserProfile.AccountType.GUEST) AccountKind.GUEST else AccountKind.REGISTERED
        if (k == AccountKind.GUEST) installations.guestCreated()
        kinds.save(k)
        kind.value = k
        val who = if (k == AccountKind.REGISTERED) AccountLabels.of(s.user) else null
        if (who != null) labels?.save(who) else labels?.clear()
        label.value = who
        session.signedIn(s)
        val merged = s.mergedGuestUserId
        val link = when {
            merged == null -> GuestLink.NONE
            merged == s.user.id -> GuestLink.UPGRADED_IN_PLACE
            else -> GuestLink.MERGED
        }
        return SignInOutcome(k, s.isNewUser == true, link)
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }

    private fun deviceRegistration() = DeviceRegistration(
        installationId = installations.get(),
        platform = ClientPlatformEnum.ANDROID,
        appVersion = device.appVersion.take(40),
        osVersion = device.osVersion.take(80),
    )
}

/** The account kind survives a restart next to the tokens (the session itself does not say it). */
class AccountKindStore(private val files: EncryptedFileStore) {
    fun load(): AccountKind? = (files.read(NAME) as? StoreRead.Ok)
        ?.let { String(it.bytes, Charsets.UTF_8) }
        ?.let { v -> AccountKind.entries.firstOrNull { it.name == v } }

    fun save(kind: AccountKind) {
        try {
            files.write(NAME, kind.name.toByteArray(Charsets.UTF_8))
        } catch (_: IOException) {
        } catch (_: GeneralSecurityException) {
        }
    }

    fun clear() = files.delete(NAME)

    private companion object {
        const val NAME = "account-kind"
    }
}

/** "Signed in as ..." without showing a full identifier: the server's masked phone number, else a masked e-mail. */
object AccountLabels {
    fun of(user: UserProfile): String? = user.phoneNumberMasked?.takeIf { it.isNotBlank() } ?: user.email?.let(::maskEmail)

    /** Keeps the first character and the domain (`zemen@example.com` gives `z` + three bullets + `@example.com`); no usable `@` gives null. */
    fun maskEmail(email: String): String? {
        val at = email.lastIndexOf('@')
        if (at < 1 || at == email.lastIndex) return null
        return email.first() + "\u2022\u2022\u2022" + email.substring(at)
    }
}

/** The masked account label next to the tokens (encrypted, excluded from backups like them). */
class AccountLabelStore(private val files: EncryptedFileStore) {
    fun load(): String? = (files.read(NAME) as? StoreRead.Ok)?.let { String(it.bytes, Charsets.UTF_8) }?.takeIf { it.isNotBlank() }

    fun save(label: String) {
        try {
            files.write(NAME, label.toByteArray(Charsets.UTF_8))
        } catch (_: IOException) {
        } catch (_: GeneralSecurityException) {
        }
    }

    fun clear() = files.delete(NAME)

    private companion object {
        const val NAME = "account-label"
    }
}

/**
 * The installation id the client sends with guest creation, sign-ins and OTP starts: a random value, not a hardware
 * identifier. The server keeps one guest per installation id (ADR 0008). A plain lambda gives a fixed id that is never
 * replaced (tests, and any caller without a store).
 */
fun interface InstallationIds {
    fun get(): UUID

    /**
     * True when a guest may have been created with the current id, so a guest refusal may be about the id and a fresh id
     * can help. False when it certainly had none. The default, a fixed id, answers false: it is never replaced.
     */
    fun mayOwnGuest(): Boolean = false

    /** Replaces the id with a fresh one (a lost guest, ADR 0008) and returns it. */
    fun rotate(): UUID = get()

    /** A guest session was created with the current id. */
    fun guestCreated() {}
}

/**
 * A random per-install id (not a hardware identifier), created once and kept with the tokens.
 *
 * Next to it, `install-id-unused` names an id this store made itself that no guest was created with yet. Such an id is
 * never rotated for a guest refusal ([AuthRepository.continueAsGuest]). An id stored before that file existed counts as
 * possibly holding a guest. A failed write leaves the id usable for this process, as before.
 */
class InstallationIdStore(private val files: EncryptedFileStore) : InstallationIds {
    private var cached: UUID? = null

    @Synchronized
    override fun get(): UUID {
        cached?.let { return it }
        val stored = (files.read(NAME) as? StoreRead.Ok)?.let { runCatching { UUID.fromString(String(it.bytes, Charsets.UTF_8)) }.getOrNull() }
        val id = stored ?: fresh()
        cached = id
        return id
    }

    @Synchronized
    override fun mayOwnGuest(): Boolean {
        val id = get()
        val unused = (files.read(UNUSED) as? StoreRead.Ok)?.let { String(it.bytes, Charsets.UTF_8) }
        return unused != id.toString()
    }

    @Synchronized
    override fun rotate(): UUID = fresh().also { cached = it }

    @Synchronized
    override fun guestCreated() {
        files.delete(UNUSED)
    }

    private fun fresh(): UUID = UUID.randomUUID().also {
        val bytes = it.toString().toByteArray(Charsets.UTF_8)
        write(NAME, bytes)
        write(UNUSED, bytes)
    }

    private fun write(name: String, bytes: ByteArray) {
        try {
            files.write(name, bytes)
        } catch (_: IOException) {
        } catch (_: GeneralSecurityException) {
        }
    }

    private companion object {
        const val NAME = "install-id"
        const val UNUSED = "install-id-unused"
    }
}
