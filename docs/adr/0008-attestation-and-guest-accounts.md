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
  - `requestDetails.requestPackageName` is the configured package (`com.qalsmartkeyboard.app`).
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
