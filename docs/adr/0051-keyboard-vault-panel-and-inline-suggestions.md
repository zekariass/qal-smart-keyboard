# ADR 0051 — The keyboard's vault panel and inline autofill suggestions

**Status:** Accepted · **Date:** 2026-12-06 · **Plan step:** vault review, package F (R2 P4, P5, P6) · **Related:** ADR 0003
(custom View surface, no learning in password fields), ADR 0035 (toolbar, tools panel, clipboard), the Autofill service
and "Search Zekey" (R2 P1, P2), R2 D9, D10, D12.

## Context
People save their passwords in Zekey's vault and need them wherever they log in. Until now the keyboard only opened the
companion app ("Passwords" tile), and the autofill service showed its suggestions only in the system dropdown. Two gaps
remained: the keyboard could not show autofill suggestions in its own bar (Android 11 and later can), and in an app that the
autofill framework does not serve well there was no way to fill a saved login from the keyboard at all.

Constraints that shaped the design:

- `:ime` stays network-free and knows nothing about the vault's storage or cryptography (`NoNetworkTest`, ADR 0003).
- The keyboard must never keep, log, learn or suggest from a password; password fields keep no learning, no candidates, no
  clipboard and no AI (ADR 0003, 0035).
- `EditorInfo` carries the editor's package name (checked by the system against the app's uid) but no web address.
- An auto-lock of "Immediately" locks the vault when the last activity of the app closes; the keyboard is a service and does
  not count as one.

## Decisions

### Inline suggestions (P4 autofill side, P5 keyboard side)

1. **The keyboard asks for inline suggestions** (`android:supportsInlineSuggestions` in `method.xml`, API 30+):
   `onCreateInlineSuggestionsRequest` returns one presentation spec in the v1 inline UI style of `androidx.autofill`
   (chip height 32dp, the keyboard theme's key colour and text colours), at most 6 chips. Any autofill service the person
   chose can answer, Zekey or another.
2. **The chips sit in the bar's middle**, over the candidate strip, between the tools button and the microphone
   (`InlineSuggestionRow`); pinned chips stay at the end. They show in every kind of field, password fields included, because
   they are drawn by the system for the autofill service and a tap fills through the framework: the keyboard never receives
   the value. While a word is composed the candidates take the middle; a tool panel (its title is shown there) or a typing
   strip in the bar's place hides the row.
3. **Lifecycle.** Each response replaces the last one. Chips inflate asynchronously; every response and every clear bumps a
   generation, and a chip that inflates for an older generation (or after the input view was recreated) is dropped
   (`InlineRowState`). The row is cleared on a new field (not on a restart of the same one), when the keyboard hides, on an
   empty response, on a new input view and when the service is destroyed. Both overrides catch every failure.
4. **Zekey's autofill service answers inline** (`supportsInlineSuggestions` in its configuration): when the fill request
   carries an `InlineSuggestionsRequest`, the datasets get inline presentations as well as the dropdown views. The keyboard
   shows only datasets with an inline presentation, so `InlineChipRules` allots the keyboard's maximum: logins first (newest
   first), then "Suggest strong password", then "Search Zekey" (an icon-only chip, pinned last, described as "Search
   Zekey"); when the maximum allows, a slot each is kept for the generator and the search. A login chip shows the login's
   name and the **masked** login (`al•••@example.com`), never a password. The locked response's "Unlock Zekey" is a pinned
   chip with its icon and title; the unlock activity reads `EXTRA_INLINE_SUGGESTIONS_REQUEST` so the unlocked response has
   chips too. A spec without the v1 style, a maximum of 0, or a release below 11 gives no chip; the dropdown is unchanged.
   The chips' attribution (long press) opens the password manager through an immutable PendingIntent with no secret. Icons
   are fixed-colour vectors (no theme attributes: the system draws them).

### The vault panel (P6)

5. **A tool panel like the others.** The "Passwords" tile (and, in password fields, the first bar shortcut) opens
   `ToolPanel.PASSWORDS` in place of the keys at the keys' height; the bar shows the back arrow and "Passwords". The panel
   lists the logins linked to the focused app (package **and** signing certificate, the autofill rule) and offers a search
   over names, logins, addresses and linked domains (typed with the keys in a strip above them, like the QR panel's text;
   no microphone, no clipboard). "Open vault" opens the companion app from every state.
6. **A port, not a dependency.** `:ime` defines `VaultFillPort` (state, requester, matches, search, release, requestUnlock,
   addListener, finished) and the views; `:app` implements it (`KeyboardVaultPort`) over the process-shared repository and
   registers it in `QalApplication` through `VaultFillPortHolder`, like the AI and theme ports. The port makes no network
   call; `:ime` keeps no reference to crypto or storage.
7. **Labels only, values on the tap.** The panel's state holds entry ids, names and masked logins. A value is asked for only
   when the person taps a login (`release`), off the main thread; the port answers only while the vault is unlocked at that
   moment, only for a login, only the value of the field's role, and never for Zekey's own package. The keyboard commits it
   only if the field the panel was opened for (package, field id, input type, profile) still has focus when it arrives, and
   overwrites the array right after, whatever happened. `VaultLabel.toString()` is redacted; nothing is logged.
8. **The commit path bypasses everything that keeps text.** `SecretCommitter` commits what the person typed first (as
   typed), then the value straight to the InputConnection (a `CharBuffer` over the array, no String of ours), then tells the
   controller (`onSecretCommitted`) to forget the open word and the word before it without reading text around the cursor.
   The value never passes the composer, the word learner, the candidate strip, the clipboard or its history, and no
   suggestion is computed from it.
9. **Password fields.** The panel works there and is the deliberate exception to "no features in password fields": a tap
   fills **the password only**. Every other text field gets the login (username, else e-mail). Address (URI) fields and raw
   key-event fields (`TYPE_NULL`) take nothing: the panel says so. While the panel or its search is open the keyboard window
   has `FLAG_SECURE`.
10. **Browsers and unlinked apps.** The keyboard is not told which site a browser shows, so a browser gets no automatic
    match: every login is listed with "check the address bar" (R2 D10). An app with no linked login gets every login with
    "make sure you fill the right one". The person may fill any login they pick, as in "Search Zekey", but **the keyboard
    does not link logins**: linking stays in Search Zekey, where the requester is shown and confirmed. This is a known
    limitation, not an oversight.
11. **Locked vault.** The panel shows "Unlock", which opens `KeyboardVaultUnlockActivity` (the shared unlock pane; secure
    window, no Recents thumbnail, `excludeFromRecents`, `noHistory`, not exported, `taskAffinity=""`). It reports only yes or
    no (`KeyboardUnlockRelay`); a cancel, Back or the screen being closed reports no. When the same field takes focus again
    within 5 minutes the panel opens again by itself; nothing is filled without a tap.
12. **Grace.** On a successful keyboard unlock the activity opens one grace window (`grantGrace`, 60 s) so "Immediately"
    does not lock the vault the moment that screen closes; the port owns it and ends it (`endGrace`) when the panel closes or
    a password was filled. Grace windows opened by other screens are left alone. Every release still checks `isUnlocked()`,
    and a lock while the panel is open drops the list at once (the port's listener).
13. **Login, then password.** After a login is filled into a field whose Enter is "Next", the keyboard moves to the next
    field; when a password field of the same app takes focus within 2 minutes, the panel opens again with that login first
    ("Fill password next"). A field of another app in between (Zekey's own unlock screen) neither opens the panel nor ends
    the wait. A second tap fills the password; nothing is submitted.
14. **No second hand-off.** The panel does not use or add a secret hand-off; `PendingSecretHandoff.shared` remains the only
    one (P2). No secret is put in an Intent, PendingIntent, saved state, preferences, notification or the clipboard.

## Consequences
- The bar's shortcuts in a password field are now Passwords, Settings, Theme (ADR 0035's list gains Passwords first); the
  Passwords tile opens the panel instead of the app.
- New dependency `androidx.autofill:autofill:1.3.0` in `:ime` and `:app` (the inline UI style and content builders; no
  network, it depends only on `androidx.core`).
- Needs a device to verify: chips in Zekey's bar from Zekey and from another autofill service (Android 11+), the unlock
  round trip with "Immediately", login-then-password on a real login form, `FLAG_SECURE` on the keyboard window.
