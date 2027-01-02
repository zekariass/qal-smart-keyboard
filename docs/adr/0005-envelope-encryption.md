# ADR 0005 — Per-user envelope encryption and crypto-shredding

**Status:** Accepted · **Date:** 2026-11-17 · **Plan step:** B1.5 · **Spec:** SD §18, §19.4, §20.1; Review D17; plan N13; `user_data_keys` in `V1__baseline.sql`

## Context
User-authored content that the server stores (history, synced dictionary words, destination-profile
labels, style sign-offs/phrases, feedback comments) must be application-encrypted under a per-user data
key, so destroying that key on account deletion makes every copy unreadable, including backups (SD §19.4
step 1). V1 already has `user_data_keys` (versioned, `wrapped_dek`, `kms_key_id`, `ACTIVE/ROTATED/DESTROYED`,
`ck_user_data_key_destroyed`, one ACTIVE per user) and `*_ciphertext BYTEA` + `key_version` columns on the
content tables. SD §8.1 says "Cloud KMS + secret manager"; the cloud and region are still open (ADR 0001
OI-04).

## Decision

### Placement and API
- Code lives in the `platform` module (SD §8.2: cross-cutting infrastructure). The API is the named
  interface `platform.crypto` (`UserDataEncryption`, `EncryptionContext`, `EncryptedValue`, exceptions).
  Implementation (`platform.crypto.internal`) and the KMS port (`platform.crypto.kms`) are module-internal.
- `privacy` calls `UserDataEncryption.cryptoShred(userId)` in its account-deletion job (B6.2).

### Keys
- One 256-bit random DEK per user and key version, created lazily on the first `encrypt`. Stored only
  KMS-wrapped in `user_data_keys.wrapped_dek`; `kms_key_id` records the KEK that wrapped it.
- The DEK is wrapped with KMS context `{purpose: "qal.user-data-key", userId, keyVersion}`. A wrapped DEK
  copied into another user's row, or to another version, fails to unwrap.
- Key creation, rotation and shredding take a transaction-scoped PostgreSQL advisory lock keyed by the
  user id (`pg_advisory_xact_lock(hashtextextended('qal.user_data_keys:<uuid>', 0))`). This serialises
  them per user across all instances without touching identity's `users` row. Creation also re-reads
  state under the lock, and a unique-index violation (`ux_user_data_keys_one_active`,
  `ux_user_data_key_version`) is handled by re-reading. So two concurrent first uses always end up with
  one ACTIVE key. The new DEK is wrapped (KMS call) **before** that short transaction opens.
- Creation and rotation run in their own transaction (`REQUIRES_NEW`), so a losing racer never poisons
  the caller's transaction. Reads join the caller's transaction, so a shred that the caller has made but
  not yet committed is already visible to it.

### Ciphertext format v1 (self-describing)
```
offset size field
  0     1   format = 0x01
  1     4   key_version, big-endian, 1..2^31-1   (= user_data_keys.key_version INTEGER)
  5    12   nonce, random per value (SecureRandom)
 17     n   AES-256-GCM ciphertext
17+n   16   GCM tag
```
Overhead: 33 bytes. It fits every V1 `*_ciphertext BYTEA` column. The row's `key_version` column must
equal the header's version (`EncryptedValue.keyVersion()`). The column stays useful for "rows still on
version N" queries when re-encryption is added. A new format byte is needed for any change of
algorithm or layout. Readers reject unknown format bytes.

### Associated data (authenticated, not stored)
```
"qal.user-content.v1" || 0x01 || user_id (16 bytes, RFC 4122 order) || key_version (4, BE)
  || u16 len || table || u16 len || column || u16 len || row_id          (UTF-8, big-endian lengths)
```
`EncryptionContext(table, column, rowId)` is supplied by the caller (table and column are lower-case SQL
identifiers; rowId is 1–128 printable ASCII, normally the row's UUID). Ciphertext moved to another
user, row, column or table, or with an edited version or nonce, fails authentication. Because of this,
callers must generate row UUIDs in the application, before the insert.

### KMS port
`KeyManagementService { activeKeyId(); wrap(dek, Map context); unwrap(WrappedKey, Map context) }`.
The context is a string map so it maps 1:1 to an AWS KMS `EncryptionContext`. For byte-AAD KMSs it is
encoded canonically (`KmsContext.canonicalBytes`: sorted, length-prefixed).
- **Local dev KMS** (`provider=local`): AES-256-GCM under a KEK from `qal.crypto.local-kms.kek` (env
  `ZEKEY_LOCAL_KMS_KEK`, base64 of 32 bytes). No key exists in source. Its wrapped format is
  `0x01 || nonce || ct || tag`, and its AAD includes the key id. It is **refused at startup** under the
  `prod`, `production` and `staging` profiles. Without a KEK, startup fails unless the dev/test-only
  `qal.crypto.local-kms.allow-ephemeral-kek=true` is set. That switch generates a random KEK per JVM
  (logged as a WARN, and data is unreadable after a restart). Tests set it in
  `src/test/resources/config/application.yaml`.
- **Cloud KMS** (`provider=cloud`): `CloudKeyManagementService` delegates to a `CloudKmsClient` bean.
  No client and no SDK dependency are shipped yet, so selecting `cloud` without one fails startup.
  `kms_key_id` stores the key name, and unwrap uses the stored name, so changing the configured key only
  affects new wraps. Provider errors are rethrown without their message.
  - GCP: `KeyManagementServiceClient.encrypt/decrypt(name = projects/../cryptoKeys/.., additionalAuthenticatedData = canonicalBytes(context))`.
    Cloud KMS selects the key version itself, so KEK rotation is transparent.
  - AWS: `KmsClient.encrypt/decrypt(keyId = ARN, encryptionContext = context)`.
- `qal.crypto.kms.provider` has **no default**. If it is unset, the application does not start.

### Cache and memory hygiene
- Unwrapped DEKs are cached in memory: LRU bounded by `qal.crypto.dek-cache.max-entries` (default
  10 000), and each entry expires after `ttl` (default 5 min). Setting either to 0 disables the cache.
  The cache keeps its own copy and returns copies. Evicted entries are zeroed, and callers zero their
  copies after use. Generated DEKs and decoded KEK arrays are zeroed.
- Limits: a JCA `SecretKeySpec` copy and caller `String`s cannot be wiped. A shredded user's DEK can
  stay in another instance's memory until its TTL ends, but it is never *used*, because every operation
  re-reads the key row (see below).
- Nothing logs keys, plaintext or ciphertext. Exception messages carry no key material, content or user
  id. `EncryptedValue`, `WrappedKey` and the properties override `toString`.

### Rotation
`rotateKey(userId)` marks the ACTIVE version `ROTATED` (`rotated_at` set, wrapped DEK kept) and creates
version N+1. Old ciphertext still decrypts, and new values use N+1. If another rotation finishes at the
same time, that rotation's key is returned instead of creating a second one. **Re-encrypting existing
rows to the new version is out of scope** (a later batch job can find them by `key_version`). KEK
rotation is the KMS's concern. Re-wrapping DEKs under a new KEK id is not implemented. (Superseded for KEK
versions by the re-wrap job, amendment 2026-12-30 below.)

### Crypto-shred
- `cryptoShred(userId)` sets every non-destroyed key to `DESTROYED`, with `wrapped_dek = NULL` and
  `destroyed_at = now()`, which satisfies `ck_user_data_key_destroyed`. It also evicts the user's cache
  entries. It is idempotent (a second call returns 0 and changes nothing). It joins the caller's
  transaction, so it commits or rolls back with the rest of the account deletion.
- Every encrypt and decrypt reads the key row first, so after the shred commits **every** instance
  fails at once with `CryptoShreddedException` (it does not wait for the cache TTL).
- **A shredded user can never get a new key.** Shredding is the irreversible step of account deletion
  (SD §19.4; V1 notes §11 keep the anonymised `users` row with status `DELETED`). Any later attempt to
  store content for that user id is a bug, so `encrypt` and `rotateKey` throw `CryptoShreddedException`.
  If the user had no key, shredding inserts a marker row (version 1, `DESTROYED`,
  `kms_key_id = 'none:shredded'`) so the rule still holds. No API reactivates a user. A returning person
  gets a new account and user id. Shredding an unknown user id is a no-op.
- Backups: a restored backup taken before the shred still holds the wrapped DEK. It is unreadable only
  if the KEK (or the KEK version) that wrapped it is unavailable to the restore. For this reason, backup
  retention and KEK-version destruction policy need an operational decision (see Consequences).

## Consequences
- Every user-content write needs `(userId, EncryptionContext)` and stores `ciphertext` + `keyVersion`.
  Moving data between users (guest → registered merge, B2.6) or between rows means decrypt + re-encrypt.
  It can never be a byte copy.
- Each operation costs one indexed read of `user_data_keys`, plus a KMS unwrap on a cache miss. Key
  creation and rotation also cost one KMS wrap and a short transaction.
- Creation and rotation use a second pooled connection while the caller holds one (`REQUIRES_NEW`).
- Open items: choose the cloud KMS and implement `CloudKmsClient` with the hosting decision (OI-04; the KMS part is
  closed by the amendment 2026-12-30 below).
  Decide the KEK-version destruction and backup retention policy, so that crypto-shredding also covers
  backups restored before the shred. A re-encryption job after rotation. The keyed HMAC for
  `user_dictionary_entries.word_hmac` (Review F17) is not provided here (see the B1.5 report: an HMAC
  key derived from a rotating DEK would break the uniqueness index across rotations). Decide the HMAC
  key's lifecycle in B3.6.

## Amendment 2026-12-30: Google Cloud KMS

The owner chose **Google Cloud KMS**. This closes OI-04 **for the KMS**; the hosting region and transfer basis
(OI-04 in ADR 0001) stay open, and the key's location should follow that decision.

- **Adapter.** `GoogleCloudKmsClient` (in `platform.crypto.kms`) implements `CloudKmsClient` over the Cloud KMS REST
  API with the JDK HTTP client behind Spring's `RestClient` (HTTP/1.1, no redirects, connect and read timeouts, at most
  30 s each). No Google SDK and no new dependency.
  - Wrap: `POST {api}/v1/{keyName}:encrypt` with `plaintext`, `additionalAuthenticatedData` =
    `KmsContext.canonicalBytes(context)`, and the CRC32C of both. The answer must name a version of the configured key,
    set `verifiedPlaintextCrc32c` and `verifiedAdditionalAuthenticatedDataCrc32c`, and carry a `ciphertextCrc32c` that
    matches the ciphertext.
  - Unwrap: `POST {api}/v1/{keyName}:decrypt` with `ciphertext`, the same AAD, and the CRC32C of both (Google refuses a
    mismatch). The answer's `plaintextCrc32c` must match the plaintext.
  - `keyName` is a CryptoKey, `projects/*/locations/*/keyRings/*/cryptoKeys/*`, never a version. Cloud KMS encrypts
    with the primary version and finds the version from the ciphertext, so automatic rotation needs no change here.
    Every call checks the name's shape, including the name stored with a row; a row wrapped by another provider (for
    example `local:dev-1`) cannot be unwrapped by this adapter.
  - A 401 drops the cached access token and is tried once more. Every other failure is a `CloudKmsCallException` that
    carries a reason code only (`http_403`, `crc_mismatch`, `timeout`, ...); `CloudKeyManagementService` reduces it to
    its type. There is no other retry. Logged: the operation, the HTTP status, Google's error status code (for example
    `PERMISSION_DENIED`) and the reason; never plaintext, ciphertext, AAD, a token or a response body.
- **Credentials.** OAuth scope `https://www.googleapis.com/auth/cloudkms`, from exactly one of:
  - a service-account JSON key file (`qal.crypto.cloud-kms.credentials-file`, env `ZEKEY_CLOUD_KMS_CREDENTIALS_FILE`): the
    JWT-bearer grant that Play Integrity already uses (ADR 0008 amendment 2026-12-24). That code moved from `identity`
    to the platform's `google` named interface (`GoogleServiceAccountTokens`), with the scope and setting names as
    parameters; Play Integrity behaves as before;
  - the Cloud Run / Compute Engine metadata server (`qal.crypto.cloud-kms.use-metadata-server=true`, env
    `ZEKEY_CLOUD_KMS_USE_METADATA_SERVER`): `GET http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token`
    with `Metadata-Flavor: Google`; an answer without that response header is refused. This is an explicit opt-in,
    never a silent fallback.
  Both cache the token until 5 minutes before it expires, with one refresh at a time.
- **Startup checks** (fail closed, under `provider=cloud` only): the key name is set and has the CryptoKey shape;
  exactly one credential source; the key file is readable and valid (messages name the setting, never the content);
  the API URL (`ZEKEY_CLOUD_KMS_API_BASE_URL`, default `https://cloudkms.googleapis.com`) and the key file's `token_uri`
  use https, with plain http allowed only to a loopback host outside `prod`/`production`/`staging`; the metadata server
  URL is `metadata.google.internal` or `169.254.169.254`; timeouts are above 0 and at most 30 s. A `CloudKmsClient`
  bean registered before `CryptoConfiguration` (tests) takes the place of the Google one.
- **Owner setup** (Google Cloud): a key ring in the chosen location, a key with purpose `ENCRYPT_DECRYPT` and
  protection level `SOFTWARE` (or `HSM`; the code does not change), automatic rotation, and the role
  `roles/cloudkms.cryptoKeyEncrypterDecrypter` **on that key only** for the backend's service account.
- **Still open.** Destroying old key versions (ADR 0007 D1) makes every data key wrapped under them unreadable: there
  is no re-wrap job yet, so do not destroy or disable versions until one exists. (Closed by the re-wrap job below:
  disable a version only once the job reports no data key on it.) Moving data wrapped by the local KMS to
  Cloud KMS is not supported (a fresh production database starts on Cloud KMS).

## Amendment 2026-12-30: KEK re-wrap job

Google Cloud KMS rotates the key-encryption key by adding a **key version** and making it primary. A data key wrapped
before the rotation still needs its old version to unwrap, so until now no old version could ever be disabled. The
re-wrap job removes that constraint: it wraps every live data key again under the current primary version, and reports
when no data key is left on an old one.

- **What records the version.** V44 adds `user_data_keys.kms_key_version` (nullable, not secret). Every wrap stores the
  version the KMS reports: Cloud KMS names the CryptoKeyVersion in each encrypt answer
  (`CloudKmsClient.encryptReportingVersion`, `WrappedKey.keyVersion`); the local dev KMS has one version, its key id.
  `NULL` means "not known" (wrapped before V44) and counts as old. `kms_key_id` keeps the CryptoKey name that unwrap
  uses; Cloud KMS still finds the version from the ciphertext.
- **The primary version** is found without any extra permission: a run first wraps a dummy all-zero key under the
  context `{purpose: "qal.kek-version-probe"}` (never a data key's context) and keeps only the reported version. If
  the KMS gives no version, the run stops before touching a row.
- **One row.** Outside any transaction: unwrap the DEK with the stored `kms_key_id` and the same context
  `{purpose, userId, keyVersion}` (so the AAD is unchanged), wrap it again under the configured key, unwrap the new blob
  and compare (constant time) with the DEK. Then one short `REQUIRES_NEW` transaction takes the user's advisory lock
  (the one creation, rotation and shredding take) and runs `UPDATE ... SET wrapped_dek, kms_key_id, kms_key_version
  WHERE id = ? AND key_status <> 'DESTROYED' AND wrapped_dek = <old> AND kms_key_id = <old>`. Zero rows changed means
  someone changed the row meanwhile (a shred, another run): it is **skipped**, never overwritten. A KMS error or a
  failed check is a **failure**: the row is unchanged and tried again next run. DEK copies are wiped. The DEK does not
  change, so neither does any `*_ciphertext` value, its `key_version`, or the DEK cache. `key_status` is not touched:
  ROTATED keys are re-wrapped too (they still decrypt old data); DESTROYED rows are never read.
- **Batches and resumption.** Rows not on the primary version are read in batches (`batch-size`, default 100) in row
  id order with keyset paging, so a failing row is tried once per run, with `batch-pause` (100 ms) between batches.
  Idempotent: a finished run leaves nothing for the next one, which then costs one KMS call and one query. A run cut
  short (shutdown) is simply continued by the next. If the primary version changes during a run, re-wrapped rows carry
  whatever version the KMS used and the next run catches up.
- **Several instances.** A run holds a session-level advisory lock (`pg_try_advisory_lock`, key
  `qal.crypto.kek-rewrap`) on a connection of its own for its duration; PostgreSQL drops it if the instance dies. A
  second run anywhere finds it held and does nothing. The per-row optimistic check keeps rows correct even without it.
  A run executes on the job's own thread, never on the shared single db-scheduler thread, so the outbox is not held
  up.
- **How it runs.** `qal.crypto.rewrap.enabled` (env `ZEKEY_KMS_REWRAP_ENABLED`, **on** in `application.yaml`) adds a db-scheduler
  recurring task (`crypto-kek-rewrap`, cron `ZEKEY_KMS_REWRAP_CRON`, default 03:30 UTC) that starts a run. Admins with
  `data_keys:manage` (SUPER_ADMIN) can start one at any time with `POST /admin/v1/data-keys/rewrap` (202, or 409
  `REQUEST_IN_PROGRESS`; audited `DATA_KEY_REWRAP_START`) and read `GET /admin/v1/data-keys/wrapping`: rows per key
  version, the primary version, `rowsOnOtherVersions` and `running`.
- **Observability.** Each run logs one line with the primary version and the re-wrapped, skipped, failed and remaining
  counts; a failed row is logged with its row id (`user_data_keys.id`, not the user id) and the exception type, never
  key material. Metrics `qal.crypto.rewrap.rows{outcome=rewrapped|skipped|failed}`, `qal.crypto.rewrap.runs{outcome}`,
  timer `qal.crypto.rewrap.run`.
- **Operating rule.** After a rotation, let a run finish and check that `rowsOnOtherVersions` is 0 (and the log line
  says `0 data key(s) still on other key versions`). Only then **disable** the old version (reversible). **Destroy** it
  only later still, once no database backup taken before that run can be restored anymore: such a backup holds data
  keys wrapped under the old version. Destroying versions on that schedule also makes crypto-shredding reach old
  backups, which was the open backup point in Consequences.
- **Not covered.** Rows wrapped by another provider (a `local:` key id in a cloud deployment) cannot be unwrapped by the
  cloud adapter; they are counted as failures every run (they were unreadable there already). Moving the data keys to a
  different CryptoKey works the same way (the job wraps under the configured key name) but is not a goal of this
  amendment and was not tested against Google.
