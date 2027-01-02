# ADR 0008 — Attestation nonces, verifier ports and guest accounts

**Status:** Accepted · **Date:** 2026-11-17 · **Plan steps:** B2.3 (with B2.5 for the device record) · **Spec:** SD §9.1,
§9.4, §15.5; contract `/auth/attestation-nonces`, `/auth/guest`, `/devices/{deviceId}/attestations`; V1 `users`,
`user_devices`, `subscription_plans`, `plan_entitlements`; V5

## Context
Offline typing needs no account. A guest account exists only for the small AI trial and only after device attestation
(Play Integrity on Android, App Attest on iOS) over a server nonce, so attestation tokens cannot be replayed (SD 9.4,
D31). No real verifier can be built before Google and Apple credentials exist, so the ports must be real and the
adapters mockable, and production must fail closed until real adapters exist.

## Decision

### Nonces (V5 `attestation_nonces`)
- 256 bits from `SecureRandom`, base64url (43 characters, inside the contract's 16-128). Valid 5 minutes (the contract's
  value; the setting cannot exceed it). Stored as SHA-256 only: nonces are high-entropy, so an unkeyed hash is enough
  and a table dump yields nothing usable.
- Optional bindings, because the contract's request has no body: the caller (an optional bearer token) and the
  `X-Client-Platform` header. A bound nonce cannot be spent by another user (or anonymously) or for another platform. A
  nonce cannot be bound to the installation id; the guest request names it later.
- Single use by one atomic `UPDATE ... WHERE consumed_at IS NULL AND expires_at > now AND (bindings match)` in its own
  transaction (`REQUIRES_NEW`) that commits whatever the verdict says: replaying a verdict fails, and a failed verdict
  burns its nonce (the client asks for a new one). A mismatching binding does not burn the nonce.
- Rate limit per client IP via `platform.ratelimit` (120/h, PROVISIONAL).
- No purge job yet (retention scheduler, B6.3).

### Verifier ports
- `PlayIntegrityVerifier` and `AppAttestVerifier` are ports with `verify(evidence, expectedNonce)` returning VALID /
  REJECTED / UNAVAILABLE. The verdict must cover the expected nonce (Play Integrity `requestDetails.nonce`, App Attest
  client data hash): the service passes the nonce it just consumed, so a verdict for another nonce is rejected.
- `AttestationVerifier` picks the adapter by platform; a platform without adapter is UNAVAILABLE. An adapter that throws
  is UNAVAILABLE (only the exception class is logged). The call runs outside any transaction (SD 8.3).
- `identity.AttestationChecker` (root of the identity module) is the port the `devices` module uses for
  `POST /devices/{id}/attestations`; devices depends on identity, never the reverse (ADR 0006, B2.5).
- **Mock adapters** accept a published token format (`MockAttestationTokens`) and reject everything else. They exist only
  with `qal.identity.attestation.mock.enabled=true`, which startup refuses under `prod`/`production`/`staging`.
- **Production adapters are not implemented. Fail closed:** no adapter, so UNAVAILABLE, so no guest and no attested device.

### Guest
- Order: platform (native only) → rate limits (per IP 10/h, per installation 5/h) → attestation → transaction: claim the
  installation, create the user, register the device with the VALID verdict, issue the session through `SessionIssuer`.
- **All attestation failures are 403 `GUEST_NOT_ALLOWED`**, one generic body. This is the plan's "done when". The
  contract lists `GUEST_NOT_ALLOWED` and `ATTESTATION_REQUIRED` under 403; a single code gives an attacker no oracle on
  nonces or installation ids. `ATTESTATION_REQUIRED` / `ATTESTATION_FAILED` stay reserved for the AI endpoints (guest AI
  needs a VALID device, D31). A missing `attestation` member is treated as a failed attestation (403) although the
  schema marks it required, so "a guest without a valid attestation" is one case; wrongly shaped values (bad UUID,
  unknown provider, oversize) are 400.
- **One guest per installation, no resume.** The contract says "creates (or resumes)". The installation id is random
  but sent by the client and not bound to the attestation, so resuming on the id would let anyone who learns it take over
  that guest. A second request is refused (403); a client that lost its tokens and wants a guest again uses a fresh
  installation id. Revisit when the attestation can be bound to the installation (App Attest key id, Play Integrity
  request hash).
- **Plan:** `GUEST` is the effective plan of a GUEST account with no subscription (SD 15.5). V1 seeds the `GUEST` plan
  (rank -10, ACTIVE) and its entitlements, so no `user_subscriptions` row is written. The entitlement resolver is B4.1.
- The GUEST user has no identity rows (V1 `ck_users_guest_has_no_identity`), no age confirmation (no personal data, no
  purchases) and is `ACTIVE`. Guest → registered merge is B2.6.

## Consequences
- V5 adds `attestation_nonces` and `ix_user_devices_installation` (guest-per-installation lookup; V1 indexes only
  `(user_id, installation_id)`). The lookup joins `users` from the devices module, read-only, to classify the owner.
- Rate limits are in memory per instance (ADR 0006): move to the shared store before running several instances.
- Until real adapters exist the app cannot create guests in production; clients must handle 403 `GUEST_NOT_ALLOWED`
  (phone sign-in remains).

## Open
- Real Play Integrity / App Attest adapters, and App Attest assertion handling (the contract's evidence is one shape
  for attestation and assertion).
- Resume of a guest session, once the attestation can be bound to the installation.
- Purge of `attestation_nonces` (B6.3). `validUntil` of a verdict is returned but not stored (no column).

## Amendment 2026-12-24: the real Play Integrity adapter

The owner's requirement: guests can try AI without signing up, and must sign up to buy credits. The live server
therefore needs a real Android verifier; until now production had none and refused every guest. Plan:
`docs/Zekey_Guest_Trial_Per_Phone_Plan_2026_12.md`, Phase A.

- **Adapter.** `GooglePlayIntegrityVerifier` implements `PlayIntegrityVerifier`. The app makes a *classic* request over
  the server nonce (`IntegrityTokenRequest.setNonce`). The server sends the token to
  `POST https://playintegrity.googleapis.com/v1/{package}:decodeIntegrityToken` (`{"integrity_token": ...}`) with an
  access token of its own service account. That token comes from the OAuth 2.0 JWT-bearer grant: an RS256 assertion
  signed with the service account's key (`iss` = `client_email`, `aud` = the token URI, scope `playintegrity`, 1 h),
  cached until 5 minutes before it expires, with one refresh at a time. The key is a JSON key file read from a path in
  configuration; it is never in the repository. Nimbus JOSE+JWT (already on the classpath) signs; no new dependency.
- **Checks.** A verdict is VALID only when all of these hold. A missing field counts as a failure; unknown fields are
  ignored.
  - `requestDetails.requestPackageName` is the configured package (`com.zekeysmartkeyboard.app`).
  - `requestDetails.nonce` is the nonce the service has just consumed. The comparison is on the decoded bytes in
    constant time, so padding and the standard or url-safe alphabet don't matter.
  - `requestDetails.timestampMillis` is at most the nonce lifetime (5 min) plus a clock skew (30 s) old, and at most
    the skew in the future.
  - `appIntegrity`: `PLAY_RECOGNIZED`, the same package, and one of the configured SHA-256 digests of the app-signing
    certificate among `certificateSha256Digest`.
  - `deviceIntegrity.deviceRecognitionVerdict` contains `MEETS_DEVICE_INTEGRITY`.
  - `accountDetails.appLicensingVerdict` is `LICENSED` (`require-licensed`, default on).
- **Fail closed.**
  - REJECTED: Google's 400 (a bad, garbled or foreign token), or any failed check.
  - UNAVAILABLE: 401/403 (our credentials; the cached access token is dropped), 404, 429, 5xx, a timeout, an I/O
    error, an unreadable answer, or any failure at the token endpoint.
  - Both give 403 `GUEST_NOT_ALLOWED`. A VALID verdict holds for 1 h (`validUntil`, as with the mock).
  - Only the outcome, a reason code, the HTTP status or the exception class is logged; never the token, the verdict,
    the nonce, the access token or the key. Metric: `qal.identity.attestation.play_integrity{outcome,reason}`.
- **Configuration and startup** (`qal.identity.attestation.play-integrity.*`, off by default):
  - When it is on, startup fails if the key file is missing or unreadable, if there is no or a bad certificate
    digest, if a URL is bad or isn't https under `prod`/`production`/`staging`, or if the package name is bad.
  - The mock and the real verifier are never active together: startup refuses both switches at once.
  - Without the real verifier, one startup WARN says that guests are refused. The `dev` profile keeps the mock by
    default.
- **Unchanged.** No contract change (the guest request already carries the token). App Attest (iOS) still has no real
  adapter. One trial per phone (device recall) is Phase B of the plan, deferred until Google grants access.
- **Not yet proven against Google.** The tests use WireMock. The first real check needs a build installed from Play's
  internal testing track, the owner's service-account key, and the Play app-signing certificate digest.

## Amendment 2026-12-30: guest trial tiers, never refuse a guest over Play Integrity

The owner's decision: guests must be able to try AI without signing up, and must sign up to buy. Play Integrity is not
set up yet (no Play Console setup), and some phones and builds can never attest (the `direct` flavour, phones without
Google Play services). So attestation no longer decides whether a guest exists; it decides how much free AI it gets.
This replaces the "fail closed" rule for guests above. Device attestation (`POST /devices/{id}/attestations`) and every
check of the real verifier are unchanged.

- **Tiers** (`users.guest_trial_tier`, V43; fixed at creation):
  - `VERIFIED`: a VALID verdict over a fresh server nonce (the real `GooglePlayIntegrityVerifier`, or the dev mock).
  - `BASIC`: everything else. No `attestation` member (the app cannot attest), no verifier on the server (production
    today: the startup log says all guests are BASIC), a rejected or unavailable verdict, a spent, expired, foreign or
    wrong-platform nonce, the wrong provider. The device keeps what the check said (`FAILED`, `UNSUPPORTED`, or
    `NOT_CHECKED` without evidence); a BASIC guest's device is never `VALID`.
  - Guests created before the tiers are `VERIFIED` (they all needed a valid verdict); a guest row without a tier counts
    as `VERIFIED`.
- **Daily free credits by tier** (the V35 daily grant): VERIFIED 5, BASIC 2 by default. The old setting
  `qal.usage.daily-grant-guest-credits` is gone; the numbers live in `guest_trial_settings`.
- **Per-connection limit (BASIC only).** At most N new BASIC guests per client IP and UTC day get free credits on their
  first day (default **10**; carriers put many users behind one address, so it is not tight). The next ones are still
  created, marked `guest_trial_connection_limited`, and get no free credits on the market day they were created (the
  BASIC grant from the next day on). VERIFIED guests neither count nor are limited.
  - The IP is never stored or logged (ADR 0045). The count is keyed by hex HMAC-SHA-256 over the UTC day and the IP,
    under a key derived from the OTP secret with its own label (`GuestConnections`), in
    `guest_connection_daily_counts`. The day inside the MAC rotates the effective key daily, and rows older than
    yesterday are deleted on the next creation. A database table, not memory, so restarts and several instances agree.
  - The client IP is the trusted edge's `CF-Connecting-IP` (the same trust check as `CF-IPCountry`:
    `qal.geo.trusted-proxies` and/or the edge secret), else the peer address (`CountryResolver.clientAddress`). The
    existing hourly guest limits use it too. Their per-IP default goes from 10/h to 30/h: they only stop floods now.
- **Daily guest pool.** All guest grants of one market day together are at most the pool (default **2,000 credits**;
  at 2-5 credits a guest that is 400-1,000 guests' first day of AI, a bounded daily cost while the app is new, and the
  owner raises it when real use grows). Each guest grant charges `guest_trial_pool_days` in the grant's transaction
  with one conditional `UPDATE ... WHERE granted + units <= pool`: no overshoot at all, even under concurrent grants; a
  grant that turns out to be a replay gives its charge back. When the pool is spent, guests get no grant that day and
  see the app's usual "out of credits / sign up" prompt; the next market day starts a new pool. Registered users never
  touch the pool.
  - The pool day is the **market day** (`qal.usage.default-time-zone`, Africa/Addis_Ababa), not UTC: it is the day the
    grant lots themselves use (they expire at market midnight), so the pool and the daily credits renew at the same
    moment.
  - The grant job pre-funds recently active VERIFIED guests only. BASIC guests cost nothing to create, so they draw from
    the pool only when they use AI (the lazy grant).
- **The owner edits the numbers** in the admin console ("Guest trial"): `GET`/`PUT /admin/v1/guest-trial/settings`
  (`getGuestTrialSettings`, `replaceGuestTrialSettings`; `billing:read` / `prices:edit`, so FINANCE and SUPER_ADMIN).
  Optimistic concurrency on the row's revision (409 `REVISION_CONFLICT`); every change is audited as
  `GUEST_TRIAL_SETTINGS_UPDATE` with the numbers before and after. A change applies from the next grant. Ranges: daily
  credits 0-1,000 (0: that tier gets none), per-connection 1-100,000, pool 0-10,000,000 (0: guests get no free credits).
  The identity module reads the per-connection limit through the `identity.GuestTrialLimits` port (implemented by
  usage), so identity still never depends on usage.
- **The endpoint.** `POST /auth/guest` is 200 in every case except a non-native platform (400), the hourly rate limits
  (429) and an installation that already has a guest (403 `GUEST_NOT_ALLOWED`, the only 403 left). The contract change
  is additive: `attestation` is no longer required in `GuestSessionRequest`.
- **The app.** "Continue as guest" and the keyboard's auto-guest are offered in every build. With a working attestation
  provider the app sends the token over a server nonce; without one (the `direct` flavour, no Cloud project number), or
  when the nonce call or Play Integrity fails, it sends the request without `attestation`.
- **Unchanged.** The guest-to-registered merge (ADR 0010), "guests cannot buy" (`GUEST_NOT_ALLOWED` on orders and store
  purchases), one guest per installation with no resume, nonce single use, and every check of the real Play Integrity
  verifier. Turning Play Integrity on later only moves genuine Play installs from BASIC to VERIFIED.
- **Consequences.** Without Play Integrity a reinstall still gives a new BASIC guest; the per-connection limit and the
  pool bound what that costs. Metrics: `qal.identity.guest.tier{tier,reason,connection_limited}`,
  `qal.usage.guest_daily_grant{outcome=granted|pool_empty|replay|none}`.
