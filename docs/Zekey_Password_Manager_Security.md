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

A master-password change derives a new KEK and re-wraps the same DEK. Entry ciphertexts do not need re-encryption.

### Entry encryption

Every entry payload is a JSON document encrypted with AES-256-GCM under the DEK.

- nonce: fresh random 96-bit value for every encryption; never reused under the same DEK
- tag length: 128 bits
- plaintext: UTF-8 JSON `VaultEntryPayload`
- AAD: ASCII `QPM1|vault=<uuid lowercase>|entry=<uuid lowercase>|version=1`

Tampering with ciphertext, vault id, entry id or version fails AEAD authentication. Binary API fields use canonical standard base64.

### Payload schema v1

The payload has `schemaVersion=1`, `kind` (`LOGIN` or `SECURE_NOTE`), website metadata, username/email/password, notes, secure note, category, favourite/custom flags and timestamps. Additional kinds (cards, identities) can be added without changing the AEAD envelope.

## Recovery

Recovery decrypts only the recovery-wrapped DEK with the user-entered recovery secret, then immediately re-wraps the same DEK under a newly chosen master password. Recovery does not transmit the old or new master password. Losing both master password and recovery key makes the vault cryptographically unrecoverable by design.

## Local Android storage

- Local vault files contain only ciphertext envelopes and revisions.
- Files are written atomically under `noBackupFilesDir/password-vault` so cloud backup/device transfer does not copy sync state.
- The unlocked DEK is held only in process memory by `VaultSession` and overwritten on lock where Java/Kotlin memory semantics permit. The runtime may already have copied immutable strings; this limitation is documented rather than concealed.
- Optional biometric unlock wraps the DEK with a device-local AES key in Android Keystore. That key requires user authentication and is invalidated by biometric-enrolment changes. It never leaves the device. Master-password unlock remains the portable/new-device path.
- The repository currently stores ciphertext JSON in app-private files rather than a SQLCipher database. This is ciphertext-only at rest and therefore does not expose credentials, but database-level defense-in-depth remains a documented future hardening item.

## Automatic locking

`MainActivity.onStop()` locks the vault as a conservative default. This means vault state is cleared whenever the app leaves the foreground. Configurable delayed locking is a future UX enhancement; immediate lock is the secure default.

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
| Unauthorised account access | bearer auth, user-scoped rows, device registration/revocation, revision checks | a hijacked account can overwrite vault metadata/entries but cannot decrypt existing data |
| Lost/stolen locked device | no-backup ciphertext files, biometric Keystore key, immediate foreground lock | rooted/unlocked devices and memory disclosure are outside complete protection |
| Network interception | HTTPS/TLS required; ciphertext is additionally end-to-end protected | TLS endpoint/device compromise |
| Malicious autofill request | exact/subdomain hostname rules, package+signing-cert verification, explicit selection | compromised verified app or malicious browser web-domain presentation |
| Deceptive domains | IDNA normalisation, no substring matching, HTTPS-only custom URLs | visually similar legitimate domains still require user attention |
| Sync conflicts | monotonically increasing server revisions and compare-and-set conflict responses | last-writer UI conflict resolution is still limited; conflict copies are not yet surfaced |
| Master-password attacks | Argon2id memory hardness and minimum-length UX | user-chosen low-entropy passwords remain vulnerable offline |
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
