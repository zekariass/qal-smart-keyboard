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

A master-password change derives a new KEK and re-wraps the same DEK under a new salt. Entry ciphertexts do not need re-encryption, and the recovery wrap is left unchanged: the recovery key the user wrote down keeps working. A new recovery key is a separate action ("Create a new recovery key"): the client generates a new recovery secret and wrap, shows the key, asks for its last group, and only then sends the wrap. From the confirmation on, the new recovery wrap (the DEK encrypted under the new key: ciphertext, like the server copy) is kept in the vault directory, together with the server recovery wrap it replaces, until the server has answered 200, so a lost answer or an app kill is completed by the next sync, even while locked. Each retry uploads only while the server still holds the wrap it replaces: when another device has made a newer recovery key in the meantime, the pending wrap is dropped, the newer key keeps working, and the app tells the user that their new key was not saved. The recovery key itself is never written to disk; it stays in memory from the moment it is shown until it is confirmed (also across locks, so the app can keep asking), and is dropped from memory as soon as the confirmed wrap is on disk. Until the server holds the new wrap, the app flags the new key as unconfirmed (a non-secret flag) and keeps asking; a key that was never confirmed can be cancelled and the old one stays valid.

A new vault is created in two steps: the client generates all key material and shows the recovery key first; the vault is uploaded only after the user has typed the key's last group. A retried create whose first answer was lost is recognised (same vault id and wrap) instead of failing.

New master passwords (create, change, recovery) must have at least 10 characters and must not be a common or trivially predictable string (keyboard rows, runs, repetitions, a short list of common passwords). Unlocking never applies these rules, so vaults created under the earlier 4-character minimum keep opening.

KDF parameters come from the server before anything authenticates them, so the client refuses parameters outside `memoryKiB` 8192–262144, `iterations` 1–20 and `parallelism` 1–8. The backend enforces the same bounds, a salt of exactly 16 bytes, 12-byte nonces and 48-byte DEK wraps.

Key-material updates are compare-and-set on the server: every change of the salt, KDF parameters or either wrap moves a `cryptoRevision`, and an update states the revision it was based on (`expectedCryptoRevision`; older clients send the entry `expectedRevision`). Two devices changing the master password or recovery key at the same time therefore cannot overwrite each other; the loser gets 409 and reads again. Every write keeps the part it does not change as the server currently holds it (a password change keeps the server's recovery wrap; a recovery-key upload keeps the server's master wrap), and a delayed recovery-key upload checks the wrap it replaces (see above), so a change made on another device is not reverted by a later write from this one.

Each sync compares the server's key material with the local crypto cache. A different recovery wrap (a recovery key made on another device) is taken into the cache: it is never used to unlock, and a later restore or re-upload then keeps it. A different master-password wrap (the password was changed on another device, or the server copy was damaged or replaced) is shown to the user. The client keeps its own cache, which still opens with the password it proved: a server wrap this device has not opened never replaces one that opens. The user can unlock once with the new password (which proves the server wrap and replaces the cache) or, if they did not change it, put this device's master wrap back on the server; that action keeps the server's recovery wrap.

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

Deleting a vault is a soft delete on the server: the vault answers 404 at once and is purged for good after 30 days. Creating a vault with the id of the caller's own deleted vault reactivates it with the supplied key material and the entry rows it held when it was deleted (the restoring device may hold an older copy); the entry revision carries on, `createdAt` changes and device rows stay (a revoked device stays revoked). Clients that see the new `createdAt` pull everything and merge. After the purge the same id starts again at revision 0.

"Reset vault" deletes on the server only the vault the device holds: when the account has meanwhile switched to another vault (made on another device), that vault stays and only the device's copy is removed.

When the password manager is switched off server-side, every vault and catalogue call answers 503 `PASSWORD_MANAGER_DISABLED` (never 404, which would look like a deleted vault). The client treats any 503 as "server unavailable": the local copy stays readable and writable and edits wait in the queue.

## Local Android storage

- Local vault files contain only ciphertext envelopes and revisions.
- Files are written atomically under `noBackupFilesDir/password-vault` (temporary file, fsync, rename over the target — the target is never deleted first) so cloud backup/device transfer does not copy sync state and readers never see a missing or partial vault.
- The local snapshot, the crypto cache and the biometric wrap are bound to one vault id and one account (the access-token subject). A first unlock on a new device or after a reinstall creates the snapshot; a snapshot of another vault or account is replaced, never synchronised into the current vault. The crypto cache is replaced only after the master password has opened the new server metadata.
- An explicit sign-out, a blocked account and an account switch lock the vault, end the session and delete the biometric wrap; the local ciphertext is deleted too unless it holds data that exists only on this device: queued or refused rows, or the copy of a vault the server reported missing or replaced. Such a snapshot stays owner-tagged and is never synchronised into another account's vault. When another account then unlocks or creates a vault on the phone, the snapshot (with its crypto cache and any pending recovery wrap) is moved into a set-aside slot instead of being overwritten; the owner's next online unlock of that vault brings it back and uploads the queue. A session that ends without the user's choice (a rejected refresh or access token, refresh-token reuse) only locks: the ciphertext, crypto cache and biometric wrap stay, so saved passwords remain readable offline with the master password until the same account signs in again.
- Unlock is local-first: the master password opens the DEK from the owned crypto cache without any network call, and only a missing, damaged or non-opening cache asks the server. A password changed on another device therefore takes effect on this device the first time the new password is typed here (the server wrap then opens and replaces the cache); until then the old password keeps opening this device's copy, also offline, and the vault shows that the server has a different master password. This is a deliberate trade-off: refusing the old password would let anyone who can write the account's key material (account access is enough, see the threat table) lock every device out of its own copy. After a leaked master password, change it and then unlock each device once with the new one (or reset devices you no longer hold). An unwell server, a captive portal or no network never blocks reading a vault this device already has. The unlock reports a typed result (wrong password, offline without a copy, signed out, no vault, unsupported parameters, server trouble), and a sign-out that happens while the unlock runs leaves the vault locked.
- A 404 for a vault this device holds never deletes anything: the copy stays readable but read-only, and the user can restore it to the account or, when the account now holds another vault, switch to that vault and carry the old entries over. A restore re-creates the vault with the same id and the device's cached key material (including the latest recovery wrap the device has seen), then pulls everything the server still holds and compares: rows the server lacks go up again, a queued edit of the version the server holds goes up, and any other difference is kept as a separate copy. Snapshots of other vaults replaced on this device are kept aside, one slot per vault (ciphertext only), for the same import; creating or resetting a vault never removes them.
- A snapshot file that cannot be parsed is renamed aside (`vault.json.corrupt-<time>`) rather than treated as absent, so a later write cannot destroy it.
- Deleted entries (locally or reported by the server) are kept as ciphertext in "Recently deleted" for 30 days and can be restored.
- Saves write the local snapshot and return; a background job (WorkManager, network-constrained, exponential backoff) uploads the queue and downloads other devices' changes, also while the vault is locked (ciphertext only). While changes are queued, an hourly network-constrained job keeps trying after the one-off job gives up. A row the server refuses is set aside as "not uploaded" with the server's reason and no longer blocks the queue; downloads run even when an upload fails.
- Conflicts never drop a change. A queued edit whose entry another device changed is kept as a separate copy. A conflict downloaded while locked is settled at the next unlock (local work, before anything is saved), so the list never shows the other device's version while hiding this device's edit. After a server rollback or a re-created vault, revision numbers prove nothing: a queued edit is uploaded over the server's row only when that row is exactly the version the edit was made on (each queued change records the nonce of its base version), and a synchronised local row that differs from the server's is kept as a copy unless the server's row is clearly newer.
- The unlocked DEK is held only in process memory by `VaultSession` and overwritten on lock where Java/Kotlin memory semantics permit. One exception: a new recovery key that is shown but not yet confirmed is kept in memory with its wrap (which together give the DEK) across locks, until it is confirmed or cancelled. Decrypted entries are dropped on every lock. The runtime may already have copied immutable strings; this limitation is documented rather than concealed.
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

## Import and export

Both go through the system file picker (`OpenDocument`, `CreateDocument`): the app asks for no storage permission, never copies a chosen file into its own storage, never logs a file's content and never hands passwords to the share sheet.

### Import

Formats: Chrome / Google Password Manager (`name,url,username,password,note`), Firefox (`url,username,password,...`), Apple Passwords / Safari (`Title,URL,Username,Password,Notes,OTPAuth`), Bitwarden (`type,name,notes,login_uri,login_username,login_password,login_totp,...`), any other CSV that has a password column and a website or name column, and Zekey's own encrypted export. Columns are found by their header names, not by position. The CSV reader follows RFC 4180 (quoted commas and quotes, line breaks inside quoted fields, CRLF/LF/CR, UTF-8 and UTF-16 byte-order marks, comma/semicolon/tab, Windows-1252 when the bytes are not UTF-8) and never drops a record silently: a quote that is never closed keeps the rest as that field and is reported, fields beyond the header go into the notes, and every non-blank record is counted as an entry, invalid (no password, or no name) or unsupported (Bitwarden cards and identities). CSV files are refused above 5 MB or 5,000 records after the header (the whole file, so nothing is cut off); an encrypted export up to 32 MB or 20,000 entries.

Mapping keeps what cannot be matched: an `http://`, IP or unparsable address stays as text with no autofill domain; `android://hash@package/` gives the package only (no certificate, so no app matching); unknown columns, folders and one-time-code secrets (`OTPAuth`, `login_totp`) go into the notes under their own column name (Zekey does not generate codes). A row with only a name and text becomes a secure note. The preview shows new entries, duplicates (same website host and user name, case-insensitive, and the same password, against the vault and within the file), invalid entries and entries over the 48 KiB entry limit; duplicates are skipped by default or kept as copies. A known login whose password differs counts as new, so a newer password is never skipped silently. Entries are written with one snapshot write (`importEntries`) and uploaded in the usual chunks. The parsed entries live only in the import screen's state: they are dropped when the person goes back, after the import, and when the vault locks. The plain-text file stays the person's responsibility; the app reminds them to delete it.

### Zekey encrypted export, format `zekey-vault-export` version 1

A UTF-8 JSON file. The envelope is readable, everything else is not:

```json
{
  "format": "zekey-vault-export",
  "version": 1,
  "createdAt": 1733500000000,
  "kdf": { "name": "argon2id", "memoryKiB": 65536, "iterations": 3, "parallelism": 1, "salt": "<base64, 16 bytes>" },
  "cipher": { "name": "aes-256-gcm", "nonce": "<base64, 12 bytes>" },
  "ciphertext": "<base64: AES-256-GCM ciphertext followed by the 16-byte tag>"
}
```

- Key: Argon2id (version 0x13) over the UTF-8 password and the salt, 32 bytes. The password is the master password (typed again and checked first) or a separate export password (same strength rules as a new master password). New exports use 64 MiB, 3 iterations, 1 lane; a reader accepts the same bounds as the vault's own (8 MiB to 256 MiB, at most 20 iterations, at most 8 lanes) and refuses anything else before deriving a key.
- Plaintext: UTF-8 JSON `{"entries":[<entry payload>, ...]}` where an entry payload is exactly the QPM1 payload (schema v1, including `previousPasswords`, linked apps and certificates, timestamps). Unknown fields are ignored on reading, so a later version can add fields.
- AAD: ASCII `ZEKEY-EXPORT|<version>|ARGON2ID|<memoryKiB>|<iterations>|<parallelism>|<createdAt>`, so the version, the key-derivation settings and the timestamp cannot be changed without failing authentication.
- Reading: `format` must match; a `version` above 1 is refused with a request to update the app; a wrong password and a changed file both fail the GCM tag (reported as wrong password) and a file that is not valid JSON or has wrong sizes is reported as damaged. The key and the plaintext buffer are zeroed after use. The number of entries is inside the ciphertext.
- The file is independent of the vault key and of the server: it opens with its password alone. Importing it creates new entry ids under the current vault key and keeps each entry's timestamps.

### Plain CSV export

A separate action ("Plain CSV (unencrypted)") for moving to another app: Chrome's columns `name,url,username,password,note` (secure notes as a row with a name and the text in `note`), UTF-8 without a byte-order mark, CRLF. It needs the master password or a biometric confirmation again, shows a warning first, writes only through the system `CreateDocument` picker and is built at the moment the picker answers (the screen state holds no plain text while the picker is open). The vault stays open for the picker (a grace window of at most three minutes) and the file is the person's responsibility afterwards. Values are written as they are (escaping would change passwords on re-import), so an entry name that starts with `=`, `+`, `-` or `@` can act as a formula when the file is opened in a spreadsheet; the screen says to open the file only in the app being moved to.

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
| Sync conflicts and server data loss | monotonically increasing server revisions and compare-and-set conflict responses; the change-feed cursor moves only through received revisions; on a conflict the client keeps its offline edit as a separate copy (a stale delete yields to the newer edit), also when the conflict was downloaded while locked; a server revision below the cursor (database restore, purge and re-create) or a changed vault `createdAt` (reactivation) makes the client pull everything again, upload what the server lost and keep every other difference as a copy; a reactivated vault keeps its entry rows; a 409 for a row the server no longer has is resent as new; key-material updates are compare-and-set on a crypto revision, and a delayed recovery-key upload never replaces a newer key | conflict copies appear as a second entry the user tidies up manually (after a rollback this can include a copy identical in meaning to the server's version); a deletion the server lost can reappear |
| Master-password attacks | Argon2id memory hardness; new passwords need 10+ characters and are checked against common/predictable patterns | user-chosen low-entropy passwords remain vulnerable offline; vaults created under the old 4-character minimum keep their password until it is changed |
| Recovery-key theft | recovery key is random and independent; backend stores only wrapped DEK | anyone with the key and account access can recover the vault |
| Exported files | the default export is Argon2id + AES-256-GCM under a password the person chooses; a plain CSV needs re-authentication, a warning and the system picker only (no share sheet, no cache copy); imports never copy or log the chosen file | an export is an offline guessing target for its password; a plain CSV or a plain-text import file is readable by anyone who finds it until the person deletes it |
| Analytics/logs | no credential or key fields in backend audit events; Android code does not log them | OS/vendor keyboard or compromised process memory is outside the app's control |

## Backend catalogue administration

Catalogue rows are validated server-side: stable slugs, HTTPS canonical URLs, DNS-shape domains, controlled categories, package-name syntax and SHA-256 certificate fingerprints. Deactivation removes entries from public responses but keeps audit/change history. Catalogue version increments on every change; the Android client caches the full active catalogue and can continue offline.

## Test evidence expected

- fixed deterministic key-derivation regression test;
- wrong password/recovery and tampered ciphertext/AAD failure tests;
- password generator character-class tests;
- deceptive-domain and app-certificate matching tests;
- PostgreSQL integration tests for vault isolation, tombstones, incremental sync, revocation and catalogue administration.
