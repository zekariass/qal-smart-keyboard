# ADR 0052 — AI tasks live in the key area, and switching never loses anything

**Status:** Accepted (strings in am / ti / om DRAFT until the G0 panel) · **Date:** 2026-12-06 · **Requested by:** product
owner · **Amends:** ADR 0044 §4 (taller AI panels), ADR 0041 (panels beside the keys), ADR 0037 (translate panel above the
keys), ADR 0038 (the typing strips) · **Builds on:** ADR 0031 (AI panels), ADR 0035 (toolbar, tools grid), ADR 0007
(cancellation, idempotency), ADR 0027 (text actions)

## Context
The owner asked for a more modern, intuitive AI window where the AI task replaces the typing keys inside the keyboard
area instead of appearing as an extra panel, and where moving between an AI task and plain typing never loses the user's
text or context. A review of every AI surface found:

| Surface | Before |
|---|---|
| AI tools grid, AI Assist, Write Email, Ask AI chat | In place of the keys, but ADR 0044 made them 56-72 dp taller than the keys: the keyboard grew when AI opened. |
| Translate | A panel **above** the keys with the keys still visible: the keyboard was taller by the whole panel. Choosing a language list shrank the list (`SEARCH_HEIGHT_DP`) when its search field took the keys. |
| Quick actions (Rewrite, Grammar ... from the bar) | A review card above the bar. |
| Typing into an AI field (Assist note, Email, Chat, Translate box) | A fixed 104 dp editor strip over the keys: 60 dp more than the bar. |
| Every switch | Back, the toolbar AI button, a tile, hiding the keyboard: all closed the task and wiped its text, chosen action, tone, language and result. Opening the next one dropped the previous one's draft. |

## Decision
1. **One height.** Every AI surface renders at exactly `KeyboardSurface.preferredHeightPx()` (the key area): the tools
   grid, Assist, Email, Chat, Translate (and its language lists) and the quick-action card (now a key-area panel as
   well; it shows the review or the working state with the result's text scrolling and the actions fixed). The
   panels take their height from a `heightProvider` (`MeasureSpec.EXACTLY`) like the tools and clipboard panels. The whole
   keyboard (bar + key area) is therefore never taller because of AI. `KeyboardMetrics.aiPanelHeightPx` stays only for
   the QR, sticker and draw panels (not AI). This removes ADR 0044 §4's extra height for AI.
2. **Header and primary actions fixed, content scrolls.** Each panel is header (back arrow, title / context, a keyboard
   button) + scrolling body + footer with the state's primary actions (Run / Translate; Cancel while working; Copy,
   Replace, Insert for a result; Retry or the link button after an error). Footer buttons are 48 dp and sit at the bottom,
   within thumb reach.
3. **Typing while an AI task is open: a compact strip, not a taller panel.** When a field of an AI task needs the keys
   (Assist note, Email prompt / draft, Chat message, Translate box, the language search), the panel gives way to a
   **one-line strip at the bar's height** (`EditorStrip(compact = true)`: the existing `KeyboardTextField` with a
   character count at 80 % of the limit, mic and Done) and the keys come back below it. Bar + strip + keys is one row
   shorter than a normal keyboard plus the bar; nothing extra is added. Tapping a text box in a panel (or the box's
   focus) raises the keys; Done, Enter in a one-line field, Translate / Send, Back, or opening another panel end typing
   and bring the panel back. The open composition is committed into the task's own field first. The host field's text
   and selection are never touched while an AI field has the keys.
4. **Park and resume, in memory only.** Leaving a task (back arrow, system Back, the keyboard button, the toolbar, another
   panel) **parks** it: controllers keep their texts, the chosen action, tone and language, the result and a running
   request (`AiWorkspace.park`, `TranslateController.park`, `AiToolbarController.park`; `hasSession` per controller says
   whether there is anything to resume). Opening the task again resumes it instead of resetting it. A running request keeps
   running while parked and its result is shown on return; it is cancelled, as before, when the keyboard hides (ADR 0007)
   and then the text stays for the grace period below. Nothing is persisted or logged; texts are never written to disk.
5. **When the state is dropped.** `discard` runs when the field or app changes (a different editor with a different
   package or field id starts; a restart in the *same* field, e.g. the app setting its text, keeps everything) and when the keyboard has
   been hidden for **2 minutes** (`AI_GRACE_MS`). Until then the keyboard returns to the task it was hidden from, with its
   text. Password, incognito, email, URL and number fields still never show AI (`AiAccess` unchanged).
6. **Back hierarchy.** Typing or a list closes first; then the task parks and the **AI tools grid** comes back when the
   task was opened from it (otherwise the keys). The grid is how the user jumps between tasks without the keys; the tiles
   and the bar's AI button show a small dot while a task has a session or a request running, so a parked task is
   discoverable and cannot be silently forgotten. The keyboard button in each header goes straight to the keys.
   A pending request is never dropped by navigating: it is shown on return, or cancelled explicitly (Cancel, hiding the
   keyboard, a field change).
7. **Where the quick actions fit.** The bar's quick actions keep their behaviour (one tap runs on the selection or the
   field's text, review before anything is applied, Cancel); only the card moves into the key area.
8. **Guarantees kept.** No AI in password, incognito, email, URL or number fields; results are never inserted
   automatically; idempotency keys and cancellation are unchanged; `:ime` stays network-free (`NoNetworkTest`); nothing
   sensitive is logged; the locked, quota, offline, signed-out and "not available" states of ADR 0041 are unchanged and
   render in the same panel height.

## Visual and accessibility
- One header pattern, the theme's strip / key / accent / onAccent / warn tokens (checked in light, dark, bordered and
  gradient themes by `ThemeContrastTest` and the render tests). Loading uses a progress bar and a Cancel action; errors
  show a readable message with Retry or the relevant link; empty states say what to do.
- Targets are 48 dp; every icon button has a content description; the in-progress dot is announced ("in progress") for
  the grid tile and the bar button. Motion goes through `Motion.reveal` and honours "Remove animations".
- Checked with am / ti / om at 360 dp and with the largest font scale: the body scrolls, the footer wraps its buttons.

## Bugs fixed on the way
- `AiToolbarController.onFieldStarted` tested the panel's state after dropping it, so a dropped quick-action card was
  never re-rendered and could stay on screen over a new field.
- The translate language search shrank its list to make room for the keys; the list now keeps its height (the strip
  carries the search field).
- AI buttons and chips used `isSingleLine`, whose horizontally scrolling layout left the labels undrawn in the Robolectric
  renders. They use `maxLines = 1` now and the labels draw. (A real-device glance is listed under "needs a device".)
- Hiding the keyboard while a quick-action result was waiting for review dropped it without a way back; it is parked.

## Consequences
- Switching tasks and typing is lossless but the state lives in memory: a process kill or the 2 minute grace loses it,
  by design (drafts may be private).
- The strip is one line: a long note shows its last part; the full text is in the panel when the keys go away.
- Needs a device pass: the compact strip's caret and selection handles with real touch, the feel of the key-area
  panels with a gesture navigation bar, TalkBack order in the header, and a real am / ti / om read-through of the DRAFT
  strings.

## Amendment: client fixes from the AI audit (2026-12)
- **Cancel is real.** `ServerAiActions` sends `POST /ai/requests/{key}/cancel` (best effort, on its own thread, never the
  UI) when a call that reached a connection is aborted: Cancel, a field change, hiding the keyboard. `NOT_FOUND` is asked
  once more after a second. When the answer was `COMPLETED` the request was charged, so the next identical request (same
  path and body, within 10 minutes) goes out with the cancelled request's key and the server replays it. A run queued
  behind a cancel still in flight waits for it (same thread, in order).
- **Replace never duplicates.** `EditorAiAccess.allText` is only text the editor provably reports whole; otherwise the
  quick actions use the sentence and Assist the text before the cursor (`AiSourceKind.BEFORE_CURSOR`), and Replace
  verifies exactly that tail. A Replace that cannot be verified returns `AiApplied.ORIGINAL_CHANGED`, changes nothing and
  leaves Insert and Copy.
- **Cue.** While a request runs on text taken without a selection the panel shows "Using: first words..." above Cancel.
- **Retry.** "Another result" from a review sends the next `variation` (1..20, cycling); a same-key retry re-reads the
  field and starts over (new key) when it changed; `Retry-After` of 429 and 409 holds Retry back and the message shows the
  seconds left; a chat turn refused for good goes back into the input and out of the transcript.
- **Privacy.** Voice dictation sends nothing for translation and offers no strip where `InputProfile.allowsAi` is false.
  Every AI result is copied as a sensitive clip (`AiClipboard.copyResult`).
- **Codes.** `SAME_LANGUAGE`, a gone destination profile (`NOT_FOUND` / `PROFILE_NOT_ACTIVE`; Translate offers "Choose
  destination") and `IDEMPOTENCY_KEY_REUSED` have their own messages; `OUTPUT_GUARDRAIL_FAILED` also covers a truncated
  answer. Deferred: a rating control for `submitAiFeedback` (AI-12).

## Amendment: the same field has to be proven (2026-12-15)
- **Decision 5.** A restart keeps the AI tasks only when `AiFieldIdentity` proves it is the same field: package, field id,
  name, hint, label, input type and profile all match, and the id can tell fields apart. A browser page, a Jetpack Compose
  screen and a Flutter screen draw many fields in one view with one id, so there every restart drops the tasks and cancels
  a running request. The cost is a lost draft when such an app restarts its own field; the alternative was one site's
  private message offered in another site's box.
- **Replace of the whole field** selects by offsets and reads the selection back. The "select all" menu action answers
  false in Compose fields although it selected the text. A refused Replace puts the cursor back, so nothing stays selected.
