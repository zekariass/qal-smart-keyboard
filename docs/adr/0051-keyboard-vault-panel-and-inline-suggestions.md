# ADR 0051 — The keyboard's vault panel and inline autofill suggestions

**Status:** Accepted, amended by the V2 review fixes (decisions 5, 7, 9, 10, 12, 13, 15) · **Date:** 2026-12-06 ·
**Plan step:** vault review, package F (R2 P4, P5, P6) · **Related:** ADR 0003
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
   first names the app the field belongs to: its label and package, and "Not installed from Play Store" as a warning when
   neither Play installed it nor is it preinstalled (V2 H1; the same lines Search Zekey shows). It lists the logins linked
   to the focused app (package **and** signing certificate, the autofill rule) and offers a search over names, logins,
   addresses and linked domains (typed with the keys in a strip above them, like the QR panel's text; no microphone, no
   clipboard) and "Show all logins". "Open vault" opens the companion app from every state.
6. **A port, not a dependency.** `:ime` defines `VaultFillPort` (state, requester, matches, search, release, requestUnlock,
   addListener, finished) and the views; `:app` implements it (`KeyboardVaultPort`) over the process-shared repository and
   registers it in `QalApplication` through `VaultFillPortHolder`, like the AI and theme ports. The port makes no network
   call; `:ime` keeps no reference to crypto or storage.
7. **Labels only, values on the tap.** The panel's state holds entry ids, names and masked logins. A value is asked for only
   when the person taps a login (`release`), off the main thread; the port answers only while the vault is unlocked and the
   phone is not locked at that moment, only for a login, only the value of the field's role, and never for Zekey's own
   package. A **password** of a login that is not linked to the app is released only when the panel says the person
   confirmed it for that app (decision 10); the port checks this itself, not only the panel. The keyboard commits it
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
   has `FLAG_SECURE`. **Visible-password and number-password fields** (V2 M1) follow the autofill classifier's R2-11 rule:
   apps use them to turn suggestions off in customer-id, promo-code, PIN and one-time-code fields, so they count as password
   fields for the panel only with a supporting signal: the hint, label or field name says "pass" or "pwd", or the field
   follows the login the panel just filled (decision 13). Without one, Passwords is not the first bar shortcut there, the
   panel fills the login and says why, and no password is ever written there in plain text. They still count as password
   fields for privacy (no learning, candidates, clipboard or AI).
10. **Browsers and unlinked apps** (V2 H1, replacing the accepted risk of the first version). The keyboard is not told which
    site a browser shows, so a browser gets no automatic match; an app with no linked login has none either. Neither is
    shown the vault by default: the panel names the app and asks the person to search, or to tap "Show all logins". A tap
    on a login's **username** fills it. A tap on the **password** of a login that is not linked to this app (every login, in
    a browser) first shows one line, "Fill the password for Bank into Google Security Check (com.evil.check)? This login is
    not linked to this app." (in a browser: "… Check that the address bar shows this login's site."), with Cancel and Fill
    password; only the second tap releases it. A sideloaded look-alike asking for the Google password therefore gets
    nothing from one habitual tap, and the person reads the app's name and package before the second. **The keyboard
    still does not link logins**: linking stays in Search Zekey, where the requester is shown and confirmed. Logins linked
    to the app are listed first and fill with one tap, as before.
11. **Locked vault, locked phone.** While the phone itself is locked (`KeyguardManager.isDeviceLocked`, a text field
    over the lock screen) the panel lists and fills nothing, even if the vault's own auto-lock has not run yet, and offers
    no unlock (V2 L2). Otherwise a locked vault: the panel shows "Unlock", which opens `KeyboardVaultUnlockActivity` (the shared unlock pane; secure
    window, no Recents thumbnail, `excludeFromRecents`, `noHistory`, not exported, `taskAffinity=""`). It reports only yes or
    no (`KeyboardUnlockRelay`); a cancel, Back or the screen being closed reports no. When the same field takes focus again
    within 5 minutes the panel opens again by itself; nothing is filled without a tap.
12. **Grace.** On a successful keyboard unlock the activity opens one grace window (`grantGrace`, 60 s) so "Immediately"
    does not lock the vault the moment that screen closes; the port owns it and ends it (`endGrace`) when the panel closes or
    a password was filled. Every grace window has an owner (`GraceOwner`: autofill, keyboard, the app's own screens) and
    each screen ends only its own (V2 L4): a Search Zekey screen closing no longer ends the keyboard's window, nor the
    panel closing the window the autofill unlock opened for the system sheet. Every release still checks `isUnlocked()`,
    and a lock while the panel is open drops the list at once (the port's listener).
13. **Login, then password.** After a login is filled into a field whose Enter is "Next", the keyboard moves to the next
    field; when a password field of the same app takes focus within 2 minutes, the panel opens again with that login first
    ("Fill password next"). A field of another app in between (Zekey's own unlock screen) neither opens the panel nor ends
    the wait. A second tap fills the password (after the confirmation of decision 10 when the login is not linked);
    nothing is submitted. **Not in browsers** (V2 L3): every web field has the same id there and the next one may belong
    to another site (a redirect, a cross-origin frame), so the keyboard moves to the next field but does not reopen the
    panel by itself; the person opens it again.
14. **No second hand-off.** The panel does not use or add a secret hand-off; `PendingSecretHandoff.shared` remains the only
    one (P2). No secret is put in an Intent, PendingIntent, saved state, preferences, notification or the clipboard.

15. **What the panel shows is not the boundary; the port is.** The panel's rules (no list by default, the confirmation)
    keep a person from handing a password over by habit. The port enforces the confirmation and the locked-phone rule
    again, so a future caller in `:ime` cannot skip them by accident.

## Consequences
- The bar's shortcuts in a password field are now Passwords, Settings, Theme (ADR 0035's list gains Passwords first); the
  Passwords tile opens the panel instead of the app. A visible-password or number-password field without a password hint
  keeps the ordinary order (V2 M1).
- Filling an unlinked login's password takes two taps instead of one, in every browser and every unlinked app. Linking
  the login in Search Zekey (or the autofill save) brings an app back to one tap; a browser always takes two, because the
  keyboard cannot see the site.
- New dependency `androidx.autofill:autofill:1.3.0` in `:ime` and `:app` (the inline UI style and content builders; no
  network, it depends only on `androidx.core`).
- Needs a device to verify: chips in Zekey's bar from Zekey and from another autofill service (Android 11+), the unlock
  round trip with "Immediately", login-then-password on a real login form, `FLAG_SECURE` on the keyboard window.

## Amendment (2026-12): the panel's visual redesign

The first implementation drew the panel as bare strips of text: rows were plain lines, the warnings were indistinguishable
from ordinary text, and the action links floated free. The panel is now drawn in the keyboard's card language (the
clipboard panel's, ADR 0035):

- **Login rows are cards**: the theme's key fill and corner radius, a ripple in the pressed colour, the site's initial in
  a small accent squircle, the name over the masked login, and an outlined pill chip that says what a tap fills ("Fill
  password", "Fill username", "Fill password next"). The card itself remains the tap target — the chip is a label, not a
  button — so the target size and the single-tap rule are unchanged. The login that waits for the password field keeps
  its accent ring, now a stroke on the card.
- **The warnings are one warn-tinted rounded card** above the list, one line per warning, instead of loose text.
- **The context line** (the app the field belongs to) gained the app's initial in a small squircle beside the label and
  package, so it reads as a header rather than a caption.
- **Search is an icon button** in the header; the text actions keep 40 dp minimum targets.
- **States that cannot serve a login** (locked, no vault, nothing found) show the glyph in a key-coloured circle over the
  message, and the whole message area lives in a scroll view so a small keyboard height or large text never pushes the
  buttons out of reach.
- **The confirmation is a focused prompt**: the list header and the warnings it repeats step out of the way, the slim
  context line stays, and the question — which names the login, the app and its package — sits alone with Cancel and the
  accent Fill button. This also settled a real defect the redesign exposed: with the old loose layout the confirmation's
  buttons could be clipped away entirely when the warnings were long.

Colours remain theme tokens only, and the contract the tests pin (tags, texts, dimming, the busy guard) is unchanged.

A throwaway Robolectric harness (`VaultPanelRenderHarness`) renders the panel's states to PNGs under
`build/vault-renders/`; it exists because the panel is `FLAG_SECURE` on device, so screenshots are impossible by design
and visual iteration needs the harness. It is not a verification test.

## Amendment (2026-12): the panel is as tall as what it shows, and the keys stay when it has no login to list

Tried on a phone, the first redesign still took the whole key area for a one-line message: tapping the lock in a password
field with a locked vault gave a tall, empty window with a plain Unlock link, and the keys were gone, so the password
could not even be typed by hand.

- **Content height.** The panel measures itself: as tall as what it shows, never taller than the keys it replaces
  (`heightProvider` is now a maximum, not the height). One login is a short panel; a long list scrolls inside the keys'
  height.
- **A strip over the keys while there is nothing to list.** `VaultPanelState.keepsKeys` is true for every state but
  `Ready` (locked, no vault, device locked, loading, unavailable, own app, no text field, failed). The panel is then one
  card above the keys (lock badge, the message, the one button that helps) and the keys remain, so a password can be
  typed by hand. The panel moved above the keys in the column for this; a list still hides the keys as before. The
  window stays `FLAG_SECURE` while the panel is open, strip or not.
- **Unlock is a pill with a lock glyph** (accent fill, `onAccent` label, a ripple); Open vault is the pill where the
  vault has to be set up or reached in the app (no vault, unavailable, failed), and a plain link under the message
  otherwise. The confirmation's Fill password uses the same pill.
- **A way back to the keys from a list.** The footer of every list state has a keyboard button (`ToolIcon.KEYBOARD`, the
  writing-mode keyboard outline) that closes the panel, besides the bar's back arrow.

No string was added: the keyboard button speaks the existing "Back to keyboard" label.

## Amendment (2026-12): an inline chip no longer stretches the keyboard window

Found on a phone, signing in to an app whose field Zekey's autofill answers with "Unlock Zekey": the keyboard window grew
to nearly the whole screen, covering the app, with only the tools button, the chip and the microphone at its top and no
keys. The chips are system-drawn surfaces; a surface measures as large as it is allowed to when asked to wrap, and the bar
(a `FrameLayout` whose inline row is `MATCH_PARENT`) took the largest child's height, so the chip's row filled the
window's available height and pushed the keys off the bottom. Not the vault panel: it was reproduced with the panel
closed, and with the fix reverted.

`KeyboardBar` now measures itself as tall as its strip (always `CandidateStripView.HEIGHT_DP`) and gives the inline row
exactly that height; the chips get a fixed height (`InlineSuggestionRow.CHIP_DP`) instead of wrap-content.

## Amendment (2026-12): Passwords in username fields, and one tap fills both fields

Passwords was a bar shortcut in password fields only, so a login form's username field had no way in except the tools
panel's tile, and a login still took two taps (username, then the password's "Fill password next").

- **The shortcut also shows in a field that takes a login name** (`InputProfile.looksLikeLogin`): an e-mail field, a text
  field whose hint, label or name says user, login, e-mail, account or sign in, or a user-id field typed as a visible
  password. Only the app's own description of the field is read, never its content.
- **The password goes in by itself after the username** (supersedes decision 13's second tap, for linked logins only).
  When a login's username was filled and the password field of the same app takes focus within two minutes, the panel
  opens on that login and, if the login is linked to the app, fills its password at once; the first tap was the person's
  consent. Everything else keeps the explicit step: a login not linked to the app still asks on the confirmation line that
  names the app, a browser never opens the continuation, a locked vault shows Unlock, and nothing is ever submitted.
  The attempt happens once per continuation.
- **Only in a field made for it** (2026-12-15). The password goes in without a tap only in a hidden text password field
  whose hint, label or name does not ask for a PIN, a code or a new or repeated password (`InputProfile.takesSavedPassword`).
  A visible-password or number-password field that follows the username, which may be a PIN or a one-time code and may show
  what is typed, opens the panel with the login first and waits for the tap.

Follow-up, same amendment: browsers (Chrome, Samsung Internet) describe every page text box as `TYPE_TEXT_VARIATION_WEB_EDIT_TEXT`
with no hint, label or name, so a site's username box matched none of the words above. A single-line web text box whose
Enter is not Search now counts as a login field too (an e-mail box already did, as `WEB_EMAIL_ADDRESS`).

## Amendment (2026-12): the empty state of an app or browser with no linked login

The state shown when no login is linked to the app, or the field is in a browser, was a paragraph of text with a small link
under a heading and a search icon that did the same job. It is now a focused empty state: the app line, a search glyph in
an accent-tinted circle, a short title (what is wrong: "No login linked to Bank", or "Which site is this?" in a browser),
one sentence on what to do, and two buttons, Search (the accent pill) and Show all logins (the outlined pill). The heading
row gives way; the footer (keys, Open vault) stays. New strings `vault_unlinked_title` and `vault_browser_title` (en, am,
ti, om); the two body strings are shorter and the unlinked one no longer names the app (the title does).
