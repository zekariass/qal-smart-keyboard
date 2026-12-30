# Zekey — real phone check and one guest trial per phone (plan, 2026-12-24)

**Status:** Phase A built (real verifier merged 2d11d9c, off until the owner's Play Console setup). **Changed
2026-12-30 (owner decision): guests are never refused over Play Integrity** — see "Update 2026-12-30" below; Phase B
stays deferred. **Builds on:** ADR 0008 (attestation and guest accounts, amendments 2026-12-24 and 2026-12-30), ADR
0010 (guest merge), V35 (daily guest credits), V43 (guest trial tiers).

## Update 2026-12-30: two trial tiers instead of a refusal

Built on `feat/guest-trial-tiers` (ADR 0008 amendment 2026-12-30). Every phone and build gets a guest:

- **VERIFIED** (Play Integrity passed): 5 free credits a day.
- **BASIC** (everything else: Play Integrity not set up yet, no Google Play services, the sideloaded `direct` build, a
  failed check): 2 free credits a day.
- Abuse is bounded by caps instead of refusals: at most 10 new BASIC guests per internet connection a day get free
  credits on their first day (later ones get none that day), and all guests together get at most 2,000 free credits a
  day. The owner changes all four numbers in the admin console ("Guest trial").
- Play Integrity is optional: turning it on (Phase A owner steps below) only moves genuine Play installs to VERIFIED.
  Statements below that a failed or missing check "refuses" a guest are history; it now makes a BASIC guest.

## Why

- **The live server can't create guests yet.** The app already asks Google Play Integrity for a verdict
  (`PlayIntegrityAttestationProvider`, a classic request over the server nonce). The server, however, has only a mock
  verifier (`MockPlayIntegrityVerifier`). A production server therefore has no verifier, answers UNAVAILABLE, and
  refuses every guest (ADR 0008, "fail closed"). Guest AI works only against the dev server.
- **Reinstalling resets the trial.** Each install has a random id, and one guest exists per id. Uninstalling or
  clearing the app's data gives a new id, and that id gets a new guest with fresh daily credits.
- **The owner's requirement (2026-12-24):** guests can try AI without signing up, and must sign up to buy credits.
  The second half already holds: `OrderService` and `StorePurchases` refuse a guest ("Sign in to buy"), the app's
  plans screen lets only registered accounts buy, and sign-up carries the guest's data over (ADR 0010). The first half
  needs Phase A. One trial per phone (Phase B) is optional; the owner chose not to build it before launch.

## What Google offers

Facts below are from Google's documentation, read 2026-12-24:

- **Who checks the verdict.** The server checks it, never the app. The server sends the app's token to Google
  (`decodeIntegrityToken`) with its own service account, then checks every field itself:
  - `requestDetails` comes first: the package name, the nonce it issued, and the timestamp.
  - `appIntegrity`: is this our app, signed by our key, from Play?
  - `deviceIntegrity`: is this a genuine Android device?
  - `accountDetails`: does the Play account hold a licence for the app?
- **Device recall (beta).** Google stores 3 yes/no values per phone for the developer account. These values come
  back inside every verdict (`deviceIntegrity.deviceRecall`), and the server sets them with `deviceRecall:write`.
  - **What survives:** uninstall, reinstall and factory reset all keep the values.
  - **What it reads:** no device or user identifier. The data is kept for 3 years after the last read or write.
  - **Where it doesn't work:** emulators; and about 0.05 % of mostly older phones, where it can't tell devices apart.
  - **When it comes back empty:** the Play account isn't licensed, or the phone can't be identified.
- **The catch.** Device recall is open only to apps that already have active Play Integrity **and** Google Play
  billing integrations above a minimum production usage, and only after an interest form. Zekey can apply only after
  launch, once it has real traffic. Until then the per-phone limit can't come from Google.

## Recommended plan

### Phase A — the real check (before launch, needed anyway)

| Step | Work | Model |
|---|---|---|
| A1 | **Real verifier on the server** (`GooglePlayIntegrityVerifier`). It calls `decodeIntegrityToken` with a service-account key read from the environment (never from the repo). It accepts a verdict only when all of these hold: the package matches; the nonce equals the nonce just consumed; the timestamp is within the 5-minute nonce lifetime; `PLAY_RECOGNIZED` with our release certificate digest; `MEETS_DEVICE_INTEGRITY`; licence `LICENSED`. Any Google error or timeout means UNAVAILABLE, and therefore no guest. Startup refuses a prod profile with no verifier configured. Tests run against recorded verdict JSON for each failure case. **Built 2026-12-24** on `feat/play-integrity` (not merged): `GooglePlayIntegrityVerifier` + `GoogleServiceAccountTokens` (JWT-bearer grant, Nimbus, no new dependency), settings `qal.identity.attestation.play-integrity.*` (off by default; startup fails on an incomplete setup, refuses the mock and the real verifier together, and logs one WARN under prod when it is off). Tested with WireMock only; not yet tried against Google. | Opus (security) |
| A2 | **A richer verdict type.** `AttestationVerdict` also carries the device-recall values (empty when absent), so step B2 can read them without calling Google again. The mock verifier gains a "recall bit set" token for tests. | Opus (with A1) |
| A3 | **App build settings.** Pass `qal.playIntegrityProjectNumber` to release builds; without it the app hides "Continue as guest". Release builds already use the real check (`MOCK_ATTESTATION` is fixed to false there), so no code change is needed. | — (settings only) |
| A4 | **Docs.** An amendment to ADR 0008, the server README's environment variables, and `.dev-secrets.env.example` (the key's path, never its content). **Built 2026-12-24** with A1. | Haiku |

### Phase B — one trial per phone (later, optional: only if the usage numbers show trial abuse after launch)

| Step | Work | Model |
|---|---|---|
| B1 | **Meaning of the first value:** "this phone has had a Zekey guest". The other two values stay unused. | — |
| B2 | **Guest creation checks it.** The setting is `qal.identity.guest.one-per-device` (default off). When it is on and the verdict says the value is set, the server refuses the guest with the same 403 `GUEST_NOT_ALLOWED` it already uses, so no new error code and no contract change. When the recall data is empty (unlicensed account, rare phone), the server falls back to today's rules. | Opus |
| B3 | **The value is written after the guest exists.** Once the guest is committed, the server calls `deviceRecall:write` with the same token. If that call fails, a retry job tries again, because Google accepts the token for 14 days. The token is held encrypted only until the write succeeds, then deleted. | Opus |
| B4 | **What the app shows.** When a guest is refused, the app shows "Sign up to keep using AI on this phone" with the sign-in buttons, instead of an error. Typing never needs an account. The guest-recovery fix from 24 Dec retries at most once with a new id; that retry is refused too, and the app then shows this screen. | Sonnet |
| B5 | **Signing up still works.** A registered account isn't limited by the value. A guest that signs up keeps its data (ADR 0010) whether or not the value is set. | — (no change) |

### Owner steps (only you can do these)

1. **Google Cloud:** link a Google Cloud project to the app in the Play Console, and enable the Play Integrity API there.
2. **Service account:** create one with access to the Play Integrity API. Send me the key file's location, not its
   content; it goes only into `infra/scripts/.dev-secrets.env` and the production secret store.
3. **For the app build:** send me the project number and the SHA-256 of the Play app-signing certificate (the Play
   Console shows both).
4. **Internal testing:** upload a build to the internal testing track. Play Integrity works only for a build installed
   from Play, so the real check can't be tested from a sideloaded APK.
5. **After launch:** fill in the device-recall interest form and, once approved, turn on device recall in the Play
   Console (Protected with Play → Play Integrity API → Manage → Change responses → Device recall). Then I switch on
   `one-per-device`.

## The gap before Google approves

Between launch and approval, reinstalling still resets the trial. Several things keep that cheap:

- the real check (only genuine phones running the Play copy of the app);
- the creation limits (10 guests per hour per internet address, 5 per hour per id);
- the small daily allowance (5 credits).

**Alternative, not recommended:** a per-phone number derived from Android's app-scoped device id (`ANDROID_ID`). The app
would send it, and the server would keep only a keyed hash. It survives reinstall and resets on a factory reset. It
works from day one. But it breaks the "no device identifiers" promise. It also needs a Data safety and privacy-policy
entry, and a contract change (`openapi.yaml`, which needs the owner). Choose it only if trial abuse before approval
would really cost money.

## Done when

- [ ] On a build installed from Play's internal testing track, "Continue as guest" works against the real verifier,
      and a sideloaded or modified build is refused.
- [ ] Every rejection case (wrong nonce, stale timestamp, wrong package or certificate, failed device integrity,
      unlicensed, Google down) has a test and gets 403.
- [ ] With `one-per-device` on, a second guest on the same phone is refused after reinstall (tested on the owner's phone
      once Google approves), and the app shows the sign-up screen.
