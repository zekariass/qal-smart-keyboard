# Zekey Password Manager security and encryption specification

This document defines the production zero-knowledge format implemented by the Android client and the Spring Boot backend. It is intentionally platform-neutral so a future iOS client can interoperate without a backend redesign.

## Scope and trust boundaries

- The backend stores opaque ciphertext, vault metadata, tombstones, devices and the public website catalogue.
- Plaintext passwords, usernames, URLs, notes, master passwords, plaintext KEKs, plaintext DEKs and plaintext recovery secrets are never valid API inputs.
- The catalogue is not private user data. It is globally managed by administrators and can be updated without an Android release.
- The keyboard input pipeline is not used to capture or deliver passwords. Android Autofill/Credential Manager operating-system flows are used.

## QPM1 envelope format

Version fields (`cryptoVersion`, `kdfVersion`) are currently `1` and are collectively called **QPM1**.

### Key hierarchy

1. Generate a random 256-bit data encryption key (DEK).
2. Generate a random 128-bit vault salt.
3. Derive a 256-bit key encryption key (KEK) with Argon2id using the master password UTF-8 bytes:
   - memory: 32 MiB (`memoryKiB = 32768`) — chosen for Android device memory constraints; parameters are stored per vault so they can be raised in a future `kdfVersion`
   - iterations: 3
   - parallelism: 1
   - output length: 32 bytes
4. Wrap the DEK with AES-256-GCM using the KEK and a fresh random 96-bit nonce.
5. Generate a random 128-bit recovery secret (256-bit in vaults created before the key-length reduction; both lengths stay valid forever). Display it only once to the user in grouped base32 form (26 characters, dashes every four).
6. Derive a 256-bit recovery wrapping key with HKDF-SHA-256:
   - input key material: recovery secret
   - salt: ASCII `zekey-password-manager-recovery-v1`
   - info: ASCII `recovery-wrapping-key`
7. Separately wrap the DEK with AES-256-GCM under that recovery key.
8. Upload only salt, KDF parameters, wrapped DEKs, nonces and crypto versions.

A master-password change derives a new KEK and re-wraps the same DEK under a new salt. Entry ciphertexts do not need re-encryption, and the recovery wrap is left unchanged: the recovery key the user wrote down keeps working. A new recovery key is a separate action ("Create a new recovery key"): the client generates a new recovery secret and wrap, shows the key, asks for its last group, and only then sends the wrap. From the confirmation on, the new recovery wrap (the DEK encrypted under the new key: ciphertext, like the server copy) is kept in the vault directory until the server has answered 200, so a lost answer or an app kill is completed by the next sync, even while locked. The recovery key itself is never written to disk; it stays in memory until it is confirmed. Until the server holds the new wrap, the app flags the new key as unconfirmed (a non-secret flag) and keeps asking; a key that was never confirmed can be cancelled and the old one stays valid.

A new vault is created in two steps: the client generates all key material and shows the recovery key first; the vault is uploaded only after the user has typed the key's last group. A retried create whose first answer was lost is recognised (same vault id and wrap) instead of failing.

New master passwords (create, change, recovery) must have at least 10 characters and must not be a common or trivially predictable string (keyboard rows, runs, repetitions, a short list of common passwords). Unlocking never applies these rules, so vaults created under the earlier 4-character minimum keep opening.

KDF parameters come from the server before anything authenticates them, so the client refuses parameters outside `memoryKiB` 8192–262144, `iterations` 1–20 and `parallelism` 1–8. The backend enforces the same bounds, a salt of exactly 16 bytes, 12-byte nonces and 48-byte DEK wraps.

Key-material updates are compare-and-set on the server: every change of the salt, KDF parameters or either wrap moves a `cryptoRevision`, and an update states the revision it was based on (`expectedCryptoRevision`; older clients send the entry `expectedRevision`). Two devices changing the master password or recovery key at the same time therefore cannot silently overwrite each other; the loser gets 409 and reads again. A client that finds server wraps it cannot open with a key it already proved (for example a corrupted or replayed wrap) keeps its local crypto cache, keeps the vault usable and offers to upload the known-good wraps again.

### Entry encryption

Every entry payload is a JSON document encrypted with AES-256-GCM under the DEK.

- nonce: fresh random 96-bit value for every encryption; never reused under the same DEK
- tag length: 128 bits
- plaintext: UTF-8 JSON `VaultEntryPayload`
- AAD: ASCII `QPM1|<vault uuid lowercase>|<entry uuid lowercase>` (for example `QPM1|11111111-2222-3333-4444-555555555555|aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee`)
- DEK wrap AAD (master and recovery wraps): ASCII `QPM1-DEK`

Tampering with ciphertext, vault id or entry id fails AEAD authentication; the format version is carried by `cryptoVersion` rather than the AAD. Binary API fields use canonical standard base64. `VaultCryptoTest.fixedEntryEnvelopeVector` pins one complete envelope (key, nonce, AAD, ciphertext) that every client must reproduce.

### Payload schema v1

The payload has `schemaVersion=1`, `kind` (`LOGIN` or `SECURE_NOTE`), website metadata, username/email/password, notes, secure note, category, favourite/custom flags, timestamps and `previousPasswords` (the last five replaced passwords with the time they changed; optional, so older payloads and older clients still read). Additional kinds (cards, identities) can be added without changing the AEAD envelope.

A payload is at most 48 KiB of plaintext (the server accepts ciphertext of 17 to 65,536 bytes; base64 and the GCM tag fit inside that). The client refuses a larger entry before storing it, so an entry that would never upload cannot sit in the queue. Linked apps and websites are capped at 20 per entry.

Unsaved editor text (a half-typed login) is sealed with AES-256-GCM under the DEK with AAD `QPM1-DRAFT|<vault uuid>|<draft name>` before it is written to the vault directory; it opens only for the same vault while it is unlocked.

## Recovery

Recovery decrypts only the recovery-wrapped DEK with the user-entered recovery secret, then re-wraps the same DEK under a newly chosen (and confirmed) master password. The recovery wrap is left unchanged, so the recovery key the user keeps continues to work afterwards. Recovery does not transmit the old or new master password. Losing both master password and recovery key makes the vault cryptographically unrecoverable by design; "Reset vault" (available while locked, after a typed confirmation) then deletes the server vault and the local copy so a new vault can be created.

## Server-side deletion and the product switch

Deleting a vault is a soft delete on the server: the vault answers 404 at once and is purged for good after 30 days. Creating a vault with the id of the caller's own deleted vault reactivates it with the supplied key material and no entry rows; the entry revision carries on, `createdAt` changes and device rows stay (a revoked device stays revoked). After the purge the same id starts again at revision 0.

When the password manager is switched off server-side, every vault and catalogue call answers 503 `PASSWORD_MANAGER_DISABLED` (never 404, which would look like a deleted vault). The client treats any 503 as "server unavailable": the local copy stays readable and writable and edits wait in the queue.

## Local Android storage

- Local vault files contain only ciphertext envelopes and revisions.
- Files are written atomically under `noBackupFilesDir/password-vault` (temporary file, fsync, rename over the target — the target is never deleted first) so cloud backup/device transfer does not copy sync state and readers never see a missing or partial vault.
- The local snapshot, the crypto cache and the biometric wrap are bound to one vault id and one account (the access-token subject). A first unlock on a new device or after a reinstall creates the snapshot; a snapshot of another vault or account is replaced, never synchronised into the current vault. The crypto cache is replaced only after the master password has opened the new server metadata.
- An explicit sign-out, a blocked account and an account switch lock the vault, end the session and delete the biometric wrap; the local ciphertext is deleted too unless it still holds unsynchronised edits (it then stays owner-tagged and unusable by any other account). A session that ends without the user's choice (a rejected refresh or access token, refresh-token reuse) only locks: the ciphertext, crypto cache and biometric wrap stay, so saved passwords remain readable offline with the master password until the same account signs in again.
- Unlock is local-first: the master password opens the DEK from the owned crypto cache without any network call, and only a missing or non-opening cache asks the server (which also covers a password changed on another device; the cache is then refreshed). An unwell server, a captive portal or no network never blocks reading a vault this device already has. The unlock reports a typed result (wrong password, offline without a copy, signed out, no vault, unsupported parameters, server trouble), and a sign-out that happens while the unlock runs leaves the vault locked.
- A 404 for a vault this device holds never deletes anything: the copy stays readable but read-only, and the user can restore it to the account (it is uploaded again, every row as new) or, when the account now holds another vault, switch to that vault and carry the old entries over. A snapshot of another vault replaced by an unlock is kept aside (ciphertext only) for the same import.
- Deleted entries (locally or reported by the server) are kept as ciphertext in "Recently deleted" for 30 days and can be restored.
- Saves write the local snapshot and return; a background job (WorkManager, network-constrained, exponential backoff) uploads the queue and downloads other devices' changes, also while the vault is locked (ciphertext only; conflicts wait for an unlocked sync). A row the server refuses is set aside as "not uploaded" with the server's reason and no longer blocks the queue; downloads run even when an upload fails.
- The unlocked DEK is held only in process memory by `VaultSession` and overwritten on lock where Java/Kotlin memory semantics permit. The runtime may already have copied immutable strings; this limitation is documented rather than concealed.
- Optional biometric unlock wraps the DEK with a device-local AES key in Android Keystore. That key requires user authentication and is invalidated by biometric-enrolment changes (the wrap is then discarded and biometric unlock is no longer offered). It is only offered when a strong biometric is enrolled, never survives the account or vault it was created for, and never leaves the device. Master-password unlock remains the portable/new-device path.
- The repository currently stores ciphertext JSON in app-private files rather than a SQLCipher database. This is ciphertext-only at rest and therefore does not expose credentials, but database-level defense-in-depth remains a documented future hardening item.

## Automatic locking

The keyboard runs in the app's process, so the process (and an unlocked DEK) can live for hours after the app was closed. The auto-lock is therefore tied to the app's foreground state for the whole process: when the last visible activity stops (Home, Recents, screen off, another app — not a rotation), the timeout starts. The user chooses immediately, 1, 5 or 15 minutes (default 1 minute). Immediate mode locks at once; timed modes lock when a main-thread timer fires and, independently, on every vault access after the deadline (the autofill and Credential Manager services checking `isUnlocked()` are enough), and when the screen turns on or off after the deadline. Deadlines use the monotonic `elapsedRealtime` clock, so changing the wall clock cannot extend them, and a timer that fires early (it counts uptime, not deep sleep) is re-armed. A short grace window (at most five minutes, ended explicitly) keeps an immediate lock from interrupting a flow the app itself started, such as a system picker. Unlocks made through the autofill unlock screen follow the same rule. Every lock is observable: the vault UI drops decrypted entries and returns to the unlock screen.

Vault screens and the autofill unlock screen set `FLAG_SECURE` (no screenshots, recordings, casting or Recents thumbnail). Copied passwords, secure notes and the recovery key are flagged sensitive and removed from the clipboard after 45 seconds if they are still there. The recovery key, notes and secure notes are entered in no-learning (visible-password) fields.

## Website/app matching

Website matching normalises Unicode hostnames with IDNA, requires HTTPS for custom websites, rejects userinfo/wildcards/fragments/unsafe schemes and permits only exact-host or proper-subdomain matches. No substring matching is used.

Android app matching requires both:

- an approved package name on the encrypted entry/catalogue association; and
- a verified SHA-256 signing-certificate digest match.

Browsers are matched by web domain, not by the browser package identity. The user must explicitly select a dataset before values are returned.

## Threat model and mitigations

| Threat | Mitigation | Residual risk |
|---|---|---|
| Backend database compromise | ciphertext only; no master password hashes; AEAD integrity; Argon2id | offline master-password guessing if weak master password |
| Malicious/compelled backend administrator | zero-knowledge envelope; catalogue separate; audit metadata contains no credential plaintext | backend can deny service, delete ciphertext, or serve stale catalogue versions |
| Unauthorised account access | bearer auth, user-scoped rows, device registration/revocation, revision checks | a hijacked account can overwrite vault metadata/entries but cannot decrypt existing data; device ids are client-chosen, so revocation stops a lost installation's sync, not a bearer-token holder |
| Lost/stolen locked device | no-backup ciphertext files, biometric Keystore key, background auto-lock, device revocation (a revoked device id cannot register or sync again; the installation re-enrols under a new id only after a master-password or recovery-key unlock) | rooted/unlocked devices and memory disclosure are outside complete protection |
| Network interception | HTTPS/TLS required; ciphertext is additionally end-to-end protected | TLS endpoint/device compromise |
| Malicious autofill request | exact/subdomain hostname rules, package+signing-cert verification, explicit selection | compromised verified app or malicious browser web-domain presentation |
| Deceptive domains | IDNA normalisation, no substring matching, HTTPS-only custom URLs | visually similar legitimate domains still require user attention |
| Sync conflicts and server data loss | monotonically increasing server revisions and compare-and-set conflict responses; the change-feed cursor moves only through received revisions; on a conflict the client keeps its offline edit as a separate copy (a stale delete yields to the newer edit); a server revision below the cursor (database restore, purge and re-create) or a changed vault `createdAt` (reactivation) makes the client pull everything again and upload what the server lost; a 409 for a row the server no longer has is resent as new; key-material updates are compare-and-set on a crypto revision | conflict copies appear as a second entry the user tidies up manually; a deletion the server lost can reappear |
| Master-password attacks | Argon2id memory hardness; new passwords need 10+ characters and are checked against common/predictable patterns | user-chosen low-entropy passwords remain vulnerable offline; vaults created under the old 4-character minimum keep their password until it is changed |
| Recovery-key theft | recovery key is random and independent; backend stores only wrapped DEK | anyone with the key and account access can recover the vault |
| Analytics/logs | no credential or key fields in backend audit events; Android code does not log them | OS/vendor keyboard or compromised process memory is outside the app's control |

## Backend catalogue administration

Catalogue rows are validated server-side: stable slugs, HTTPS canonical URLs, DNS-shape domains, controlled categories, package-name syntax and SHA-256 certificate fingerprints. Deactivation removes entries from public responses but keeps audit/change history. Catalogue version increments on every change; the Android client caches the full active catalogue and can continue offline.

## Test evidence expected

- fixed deterministic key-derivation regression test;
- wrong password/recovery and tampered ciphertext/AAD failure tests;
- password generator character-class tests;
- deceptive-domain and app-certificate matching tests;
- PostgreSQL integration tests for vault isolation, tombstones, incremental sync, revocation and catalogue administration.
