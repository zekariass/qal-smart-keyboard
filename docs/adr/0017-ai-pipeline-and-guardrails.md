# ADR 0017 — AI request pipeline, prompt templates and output guardrails

**Status:** Accepted · **Date:** 2026-11-18 · **Plan step:** B5.3 (depends on B5.2, B4.2) · **Spec:** SD §11.1 (pipeline),
§11.4 (templates, guardrails, "one retry on the same route and then a fallback route; if both fail
`OUTPUT_GUARDRAIL_FAILED` with no charge"), §11.5 (addressee, calendar, clock, numerals), §11.6 (idempotency), §14.4,
§15.3, §19 (no content in logs or storage); contract `TranslateRequest/Response`, `TransformRequest/Response`,
`DetectLanguageRequest/Response`, `UsageSummary`, `AiNote`, `IdempotencyKey`; V1 `ai_prompt_templates`, `ai_requests`;
ADR 0011 (metering), ADR 0014 (SPI, routing), ADR 0007 D22, D25, D29.

## Context
B5.1 gave a provider SPI, B5.2 a router, B4.2 a metering engine. B5.3 joins them into the one path every server AI action
takes, so B5.4 (replay cache) and B5.5 (endpoints) only add a cache and HTTP mapping.

## Decision

### Order and transaction boundaries
`AiPipeline.execute(AiCommand)`; it refuses to run inside a transaction.

| # | Step | Transaction | Failure |
|---|---|---|---|
| 1 | Account state from `EntitlementResolver` (ACTIVE only); optional `AI_PROCESSING` consent | read | 403 `ACCOUNT_SUSPENDED` / `DELETION_PENDING` (D22), 401 `GUEST_SESSION_INVALID` / `UNAUTHENTICATED` |
| 2 | Validation and defaults (request → destination profile → preferences) | reads | 400 `VALIDATION_FAILED` / `INPUT_TOO_LONG` / `LANGUAGE_NOT_SUPPORTED` |
| 3 | Entitlement | none | 403 `FEATURE_NOT_ENTITLED`, REJECTED row |
| 4 | `Metering.reserve` with the `Idempotency-Key` (estimate 1 per text request, or characters) | own, short | 429 `QUOTA_EXCEEDED` (no provider call), REJECTED row without the key |
| 5 | Replay seam (`AiIdempotency`) when the key was used before | — | decision of the seam |
| 6 | Prompt rendered per candidate provider (before any call) | snapshot reads | — |
| 7 | `AiRouter.route` | **none** (no lock held) | route code |
| 8 | Guardrails; retry same provider; fallback route | none | 422 `OUTPUT_GUARDRAIL_FAILED` |
| 9 | `settle` (success) / `release` (every other path) | own, short | — |
| 10 | `ai_requests` insert | own, short | logged, never changes the outcome |

Validation runs before the entitlement check and before reserving, so a malformed request never holds allowance.
`release` failures are logged; the expiry sweep releases them, so a failure is still never charged. An AI reservation
lives the feature's deadline plus `AiPipeline.RESERVATION_MARGIN` (30 s), not the general `qal.usage.reservation-ttl`
(15 min): a request whose instance died is swept, and its key stops answering `REQUEST_IN_PROGRESS`, about a minute
after its deadline (AI-15, 2026-12). Preference defaults are read once per request and shared by the consent check and
step 2 (AI-14).

### Consent
SD 19.3 lists `AI_PROCESSING`, but no SD section requires it for an explicit server action; SD 17 makes server fallback
under PREFER_ON_DEVICE a per-action client confirmation. The gate is therefore behind
`qal.ai.pipeline.require-ai-processing-consent` (default false) and uses `ConsentGate` when on.

### Prompt templates
Stored only in V1 `ai_prompt_templates` (no resource files: `ai_requests.prompt_template_id` is a foreign key, so a
resource template could not be recorded). Served rows: `is_active` (V1 CHECK: only APPROVED) — one per (feature, language
scope, model family). Selection: exact language before `*`, then exact model family before `*`; the family is
`ai_models.configuration->>'modelFamily'`, else the model code. Templates are rendered before routing for every
candidate provider, so a template problem never counts against a provider's health. The served template id is written to
`ai_requests` (the version is that row's `template_version`). Syntax `{{name}}` from a fixed allow-list; **user text has
no placeholder** (it travels next to the instructions as delimited data, SPI contract), and a row with an unknown
placeholder is skipped. No template is seeded: wording needs the G0 native-speaker review and an evaluation run (SD
11.4); without an active row the adapter receives no instructions, which the SPI allows.

### Cultural context (SD 11.5)
Addressee formality and gender: request field, then destination profile, then preferences, per field.
`addresseeInstruction` turns them into one English sentence (honorific forms skip the gender sentence). Calendar, clock
and numeral options default to the preferences; `culturalInstruction` describes the conversions. `calendarContext` gives
today in the user's time zone in both calendars, from a small Java `EthiopianDate` (Julian-day arithmetic, Amete Mihret;
the backend does not link the Rust core). Notes are static: `QUALITY` for BETA tiers, `AMBIGUITY` when translating into
Ethiopic script with unknown gender and no honorific.

### Guardrails
`Guardrails.check` returns flag names, stored in `ai_requests.guardrail_flags`:
EMPTY_OUTPUT; SCRIPT_MISMATCH (>= 90 % of letters in the destination's `supported_languages.script_code`; URLs, e-mails,
handles and, for translations, words copied from the input do not count unless everything was copied; transforms only
need about the input's own share, because code-switched input is normal); LANGUAGE_MISMATCH (mostly English function
words in a translation into a Latin-script language other than English; Amharic vs Tigrinya is not separable without a
LID model); LENGTH_EXCEEDED / LENGTH_TOO_SHORT (per feature and mode, generous for Ge'ez density); NO_OP (translation, or
SHORTEN/EXPAND rewrites, identical to the input); REFUSAL (model refusal phrases the input does not contain);
PROTECTED_TOKEN_LOST (URLs, e-mails, numbers of 3+ digits unless a calendar/clock/numeral conversion is in play);
PROMPT_LEAK (output repeats an instruction line). Alternatives that fail are dropped.

Flow: a failed check → one route **pinned** to the same provider (`RouteRequest.pinnedTo`) → one fallback route over the
providers not yet tried (`RouteRequest.excluding`) → `OUTPUT_GUARDRAIL_FAILED`, release. All share
`qal.ai.pipeline.deadline` (8 s). A provider error during retry/fallback leaves the guardrail failure as the answer, except
CANCELLED (abort) and CONTENT_REJECTED (final). Guardrail failures never touch the circuit breaker (they are successes
for it); each successful provider call is still booked for cost control.

Text already in the destination language (AI-08, 2026-12): a TRANSLATE with a detected source whose only failed check is
NO_OP skips the same-provider retry (the same model echoes again). When that provider reported the destination as the
detected source, nothing more is tried; otherwise one other provider decides. If every answer was NO_OP only, the answer
is 400 `VALIDATION_FAILED` with field error `destinationLanguage` / `SAME_LANGUAGE` (like an explicit source equal to the
destination), released as FAILED, never charged: at most two provider calls instead of three, and no "unsafe result".
The other provider must have answered: when it failed, was skipped (kill switch, open breaker, cost cap) or no time was
left, one echo is no proof, and the answer is `OUTPUT_GUARDRAIL_FAILED` as for any other provider error during the
fallback. Only when there is no other provider at all does the first echo decide alone.

### Metering on each path
Success: `settle(reservation, usage.units(unit))` with the **serving** provider's usage. Provider failure, guardrail
failure, unexpected exception: `release(FAILED)`. Cancellation: `release(CANCELLED)`, `AiRequestCancelledException`
(no body), interrupt flag cleared for the database work and restored. Quota or entitlement refusal: nothing reserved.
Settle finding the reservation already closed by the sweep: answered, not charged (`UNMETERED`). Settle finding it
released as CANCELLED (by `cancelAiRequest`, on any instance): not charged, recorded CANCELLED, nothing delivered, cached
or offered to history (`AiRequestCancelledException`).

### `ai_requests`
id = reservation id (ADR 0011: credit ledger rows already reference it), else UUIDv7; subject USER, device, feature,
surface, execution SERVER, source (or detected) and destination language, provider, model, template, status
(SUCCEEDED, FAILED, CANCELLED, REJECTED for content refusals and pre-reservation refusals), usage source, units, credits,
character and token counts, provider duration (serving call, or all attempts), flags, idempotency key (only on the
reserving request; refusals and recomputes store none, so V1's unique index never blocks a retry), error code,
`content_retained` FALSE, created/completed. No text column exists or is written; `AiPipelineIT` scans whole rows.

### Idempotency seam (B5.4)
`AiIdempotency.onReplay(command, reservation)` → `Respond(result)` | `Recompute` | `Fail(problem)`, and
`onCompleted(command, requestId, result)` after a settled success. B5.3's `ReplayWithoutCache` (replaceable,
`@ConditionalOnMissingBean`): RESERVED → 409 `REQUEST_IN_PROGRESS` + `Retry-After: 2`; SETTLED → uncharged recompute;
RELEASED → the original `error_code` again (D25), `PROVIDER_UNAVAILABLE` when it was cancelled or has no row. Recomputing a
released key would hand out a result for a key that was never charged.
Since B5.4 the default bean is `EncryptedReplayCache`, which keeps this behaviour as its fallback (see "Replay cache
(B5.4)" below).

### Router changes
`RouteRequest` gained `onlyProviders`/`excludedProviders` (`pinnedTo`, `excluding`, `withCall`); `RouteResult` gained the
serving `capability` (quality tier for the response).

## Consequences
- No migration. B5.5 maps `AiResult` records to HTTP directly (validated against the contract in `AiPipelineIT`).
- The pipeline reads `user_preferences`, `user_destination_profiles` (enum/language columns, never the label) and
  `supported_languages` through read-only ports (`AiUserContext`, `LanguageCatalog`) instead of the owning modules' APIs,
  to stay clear of the preferences/languages work in flight; swap for module APIs later.
- DETECT_LANGUAGE runs through the pipeline unmetered. As built in B5.3 it was refused for every non-ACTIVE account;
  ADR 0007 D33 / B5.5 changed that: it is served while the deletion is pending and refused for SUSPENDED (the contract
  now declares the 403, and 401/422/503). Also D33: `ON_DEVICE_ONLY` users get 403 `ON_DEVICE_ONLY_PREFERRED`.

## Contract gaps (not changed here)
1. `AiNote.type` lacks `CONVERSION` (SD 11.5 lists it); calendar/clock conversion notes cannot be sent.
2. `detect-language` declares no 403 (suspended / deletion pending) and no `Idempotency-Key`.
3. `REQUEST_IN_PROGRESS` and the D25 replay of a cancelled original have no documented outcome.
4. `TranslateRequest.glossaryId` / profile glossary are accepted but not applied (no glossary step yet).

## Open
- Language-ID beyond scripts (am vs ti, om vs other Latin) needs a server LID model or the provider's own detection.
- Template authoring/approval tooling (admin) and the evaluation gate for promotion.
- `estimated_cost_micros` is not written: the router books cost but does not return it.
- Prompt wording, refusal phrases and length bounds need native-speaker and evaluation-run review (G0).

## Replay cache (B5.4)

**Plan step:** B5.4 (depends on B5.3, B1.5) · **Spec:** plan rule N5; SD §8.3 ("keys are stored with a hash of the
request body for 24 hours"), §11.6, §19; contract `IdempotencyKey`, `Conflict` (`IDEMPOTENCY_KEY_REUSED`,
`REQUEST_IN_PROGRESS`); ADR 0005, ADR 0011, ADR 0015, ADR 0007 D25/D33.

### Context
Metering already charges at most once per (user, key) and reports a replay with the original reservation's status. It
only compares feature and estimate, and text features are metered per REQUEST (estimate 1), so it cannot tell the same
body from another one under the same key. B5.3 recomputed every settled replay uncharged: correct for the charge, but a
provider call each time, and any body could be sent under an old key to get an uncharged result.

### Decisions
1. **Storage: PostgreSQL, not Redis.** SD §8.1/§11.6 name Redis for the cache "once AI idempotent replay is enabled",
   but the stack has no Redis yet (SD §17.3 adds it once PostgreSQL contention is measured) and the cache must
   work across instances. Two tables in `V14__ai_replay_cache.sql`, both keyed by the request id (= reservation id,
   unique per user and key):
   - `ai_replay_cache`, **UNLOGGED**: its rows never enter the WAL, so they never reach WAL archives, point-in-time or
     base backups or replicas, where ciphertext would outlive the 10 minutes; a crash empties it, which only means an
     uncharged recompute. A CHECK caps `expires_at - created_at` at 10 minutes. (`pg_dump` still includes unlogged data
     unless `--no-unlogged-table-data`; operators should pass it.)
   - `ai_request_fingerprints` (logged): needed for 24 h and for in-flight comparison, cheap to lose only at the cost of
     a 409 on a legitimate retry.
   A Redis cache would be a drop-in replacement of `EncryptedReplayCache`'s storage (same seam).
2. **Encryption with the user's data key, not "a rotating server key".** SD §11.6 suggests AES-GCM under a server key.
   `UserDataEncryption` (ADR 0005) is the existing per-user AES-256-GCM envelope and adds crypto-shred: account deletion
   makes every row unreadable, including copies. Contexts: (`ai_replay_cache`, `response_ciphertext`, request id) and
   (`ai_request_fingerprints`, `fingerprint_ciphertext`, request id), so a value moved to another row or user does not
   open. The plaintext is the contract JSON of the `AiResult` (a private Jackson mapper; the response type follows the
   command, so no type tag), wiped after sealing.
3. **Fingerprint** (`RequestFingerprint`): SHA-256 over a versioned, length-prefixed encoding of the body as sent
   (feature, languages, style, mode, tone, target length, addressee, cultural options, preserveNames, glossary,
   destination profile, exact text; not headers, not resolved defaults, which may change between retries of the same
   body). It is not keyed by an HMAC secret; instead the digest is **only stored sealed** under the user's key, so it is
   no text oracle without that key and is shredded with it. That avoids a new server secret and per-user HMAC key; the
   cost is one AES-GCM seal per metered request and one open per replay. Compared in constant time.
4. **When it is written.** A new `AiIdempotency.onReserved(command, reservation)` hook runs right after a new
   reservation, before the provider call, so a different body is refused while the original is in flight. A failure is
   logged and the request goes on (metering already guarantees the single charge); the later replays then fall under
   decision 6.
5. **Replay matrix** (`onReplay`, after the fingerprint check; a mismatch is 409 `IDEMPOTENCY_KEY_REUSED` in every state):

   | Reservation | Fingerprint | Cache | Answer |
   |---|---|---|---|
   | RESERVED | any | — | 409 `REQUEST_IN_PROGRESS`, `Retry-After: 2` |
   | SETTLED | matches | live entry | the original response, `replayed: true`, same `requestId` and `usage`; no provider call, no charge, no `ai_requests` row |
   | SETTLED | matches | none / unreadable, within the cache lifetime (counted from the fingerprint) | recompute, `usageSource UNMETERED`; never cached (only `onCompleted` of a reserving request writes the cache) |
   | SETTLED | matches | expired (past the cache lifetime) | 409 `IDEMPOTENCY_KEY_REUSED` ("no longer kept; use a new key"): the key is spent (AI-03, 2026-12: recomputing here gave uncharged provider calls for 24 h) |
   | SETTLED | absent (older than 24 h, or never written) | — | 409 `IDEMPOTENCY_KEY_REUSED` ("no longer recognised; use a new key") |
   | RELEASED | matches / absent | live entry | the cached response (the original succeeded uncharged after the sweep released it) |
   | RELEASED | matches / absent | none | the original failure (D25, `ReplayWithoutCache`) |

6. **Expired keys are refused, not recomputed.** Recomputing an unverifiable body would let a client reuse any key older
   than the fingerprint retention to get uncharged AI results. The contract keeps keys "at least 24 h"; after that a key
   is spent. Keys used before B5.4 was deployed behave the same.
7. **TTL and sweep.** `qal.ai.idempotency.cache-ttl` 10 min (0 = off, above 10 min refused at startup),
   `fingerprint-retention` 24 h (below refused). Reads compare `expires_at` with the application clock, so expired rows
   are never served before the db-scheduler task `ai-replay-cache-sweeper` (1 min, batches of 1000) deletes them.
8. **Concurrency.** Two identical requests race in `Metering.reserve`: the counter lock and `ON CONFLICT` let exactly
   one reserve; the other gets a RESERVED replay → `REQUEST_IN_PROGRESS` (whether or not the fingerprint is written yet),
   or, once settled, the cached response. `AiReplayCacheIT` runs six identical requests at once against a slow
   provider: one provider call, one charge, five `REQUEST_IN_PROGRESS`, then a late duplicate gets the cache.
9. **Account deletion and guest merge.** `AiIdempotencyDeletion` (new order `UserDeletionParticipant.AI_GATEWAY` = 750)
   deletes both tables' rows (ADR 0015 table). Guest merge moves nothing: reservations stay with the guest (ADR 0011),
   and its rows expire.

### Consequences
- One extra insert and AES-GCM seal per metered request before the provider call; one more after settling. A cache hit
  costs a read and an open, no provider call.
- The cache's lifetime ceiling is enforced three times: configuration, CHECK constraint, read filter.
- `AiPipelineIT.replaysNeverChargeTwice` now expects the cached response; `AiReplayCacheIT` holds the done-when.

### Open
- SD §11.6 / contract say "PostgreSQL never stores AI input or output text, except as encrypted opt-in history". The
  cache stores AI output **only as ciphertext**, ≤ 10 min, in an unlogged table; the wording should be amended (or a
  Redis cache adopted) by the owner of SD/contract. Same for SD's "rotating server key" (here: per-user data key).
- Contract `IdempotencyKey` could say that a key older than 24 h may be answered `IDEMPOTENCY_KEY_REUSED` and that
  replayed responses keep the original `requestId` and `usage` (D20 batch).
- Redis/Valkey replacement when measured load requires it (SD §17.3).

## HTTP endpoints (B5.5)

`aigateway.AiController` maps `translateText`, `transformText`, `detectLanguage` and `getAiCapabilities` to
`AiPipeline.execute` and the `AiResult` records (details and the error table: `backend/README.md` "AI gateway: HTTP
endpoints"). Decisions:

1. **No framework binding of request bodies.** The controller takes `byte[]` and `AiRequestParser` reads the JSON. A
   Jackson/Spring binding error quotes the rejected value and Spring logs resolved exceptions (DEBUG), so a wrong enum or
   UUID next to the user's text would reach a log; the log-scrub IT (web loggers at DEBUG) found it. Parse errors are
   static 400 `VALIDATION_FAILED` problems naming the field. No Bean Validation on request text for the same reason.
2. **`/grammar` and `/rewrite` are tasks of `/transform`** (the contract). `/transliterate` is partner-only and waits for
   the server-side keyboard core: not built. SUMMARIZE, EXPLAIN_TEXT and SCRIPT_CONVERSION are 400 until they have
   templates, guardrails and metering rows; SSE streaming is not implemented.
3. **ON_DEVICE_ONLY (D33)** is checked in the pipeline right after the account check (one `user_preferences` read, which
   the later defaults lookup repeats; acceptable), so it holds for every caller of `AiPipeline`, not only HTTP. Code
   `ON_DEVICE_ONLY_PREFERRED`, 403, nothing reserved, an `ai_requests` row is not written (no `Prepared` yet; counted in
   `qal.ai.pipeline.requests{outcome}`).
4. **DETECT_LANGUAGE for DELETION_PENDING (D33)**: `AccessState.DELETED` (DELETION_PENDING or DELETED; the security chain
   already refuses real DELETED accounts) is let through for that feature only. It is unmetered and stores nothing but the
   metadata row.
5. **Cancellation:** `AiRequestCancelledException` -> empty 499 (not a contract status), interrupt flag cleared. A servlet
   container does not interrupt the request thread when the client disconnects (and a blocking servlet cannot see the
   disconnect while it waits on the provider), so cancellation is explicit (AI-01, 2026-12): `POST
   /api/v1/ai/requests/{idempotencyKey}/cancel` (`cancelAiRequest`, 60/min per user). `AiPipeline.cancel` finds the
   caller's reservation by key and releases it as CANCELLED (`COMPLETED` when it had already settled, `NOT_FOUND` when
   there is none). The release is the decision and holds across instances: the worker's settle then finds the
   reservation closed and drops the result. The answer follows the reason the release reports, because a release keeps
   an earlier one: FAILED is `CANCELLED` (nothing was delivered); EXPIRED (the sweep came first, so a worker past its
   provider calls still answers uncharged and caches the result) and NOTHING_USED (answered with nothing to charge) are
   `COMPLETED`, the closest contract value ("replay the key for the result"), unless this instance stopped the worker
   while it was still routing: then it drops its result and the answer is `CANCELLED`. On the instance running the request the worker is also interrupted, only
   while it is inside a provider call (an in-memory registry by reservation id). The template, routing-policy and
   cost-store work around the calls is JDBC and is never interrupted: a cancel there only keeps the next provider call
   from being made, and the interrupt of a cancelled call is cleared when the call returns.
6. **Rate limits** per user (translate/transform 30/min, detect 60/min, capabilities 120/min per user or address) because
   the contract declares 429 on all four; quota is metering's.
7. **`AiNote.type CONVERSION`** is not added: calendar/clock/numeral conversions are reported as `CULTURAL` (the pipeline
   emits only QUALITY and AMBIGUITY today); the contract says so.
8. **Capabilities** are derived from the registry's active descriptors (BETA/PRODUCTION only), filtered by the caller's
   entitlements when signed in; `execution` is always `SERVER` until on-device model capabilities exist.

### Open
- Disconnect detection without a client cancel (decision 5): an async execution that cancels on disconnect. The explicit
  cancel covers the client's Cancel button; a client that dies silently is still charged when the provider answers.
- `saveToHistory` / `applyStyleProfile` are ignored until history (B5.7) and PERSONAL_STYLE exist; the contract says they
  are honoured "only when enabled", so ignoring is within it.
- Rate limits are in-memory per instance (platform limiter); revisit with a shared store.
