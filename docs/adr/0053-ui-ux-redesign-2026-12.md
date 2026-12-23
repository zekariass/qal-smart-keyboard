# ADR 0053 — UI/UX redesign 2026-12: one accent, a seven-button bar, a four-tab companion app

**Status:** Accepted (strings in am / ti / om DRAFT until the G0 panel) · **Date:** 2026-12-23 · **Requested by:** product
owner · **Design:** Figma file `WXPJvV88a38bg16QuL3pKQ`, pages 02–11, all approved 2026-12-23 · **Plan:**
`docs/Zekey_UI_Redesign_Implementation_Plan_2026_12.md` (Phase U) · **Amends:** ADR 0035 (toolbar and tools grid), ADR
0037 (translate panel), ADR 0042 (theme gallery presentation only; the access rule is unchanged), ADR 0047 (payments UI
presentation only) · **Builds on:** ADR 0007, ADR 0051, ADR 0052

## Context
The owner asked for a review of the keyboard and the companion app and a modern, polished, easy-to-understand redesign
covering every screen. The review (Figma page 01) found, among others: two accents (green keyboard, purple app), an
eight-icon toolbar whose icons were hard to tell apart, the writing-mode pill (A→አ / ሀለመ / abc) that new users did not
understand, a translate text box inside the keyboard, emoji, stickers and word art as three separate tools, a companion
app that opened on a long settings list, a six-step onboarding with an account wall, and no tablet layout. The redesign
was built and approved in five sets plus a tablet page.

## Decision
1. **One accent.** Violet (`#6B3FE6` light, `#7F56F5` dark) is the only accent, in the app and in the Classic Light and
   Classic Dark keyboard themes. The AI gradient `#7F56F5 → #E255C4` marks AI entry points and AI meters only.
2. **Smart bar:** Tools · Write (AI) · Translate · Clipboard · Emoji · Settings · Voice. The settings gear stays on the bar
   (owner); Theme moves into the Tools hub. The bar also has a Suggestions state and, for am/ti, a Fidel row state.
3. **Language & mode sheet.** Long-pressing the globe key opens one sheet with the active languages and, for am/ti, the
   three input modes with an example each. It replaces the writing-mode pill. The space bar names the active language.
4. **Tools hub** is a grouped grid (AI, Write & create, Utilities, Keyboard).
5. **Live translate.** The person types in the app's own field; the bar previews the translation after a pause and a tap
   replaces the typed text. The in-keyboard translate text box is removed. **Metering (owner, Q1):** one AI action per
   inserted translation; previews are debounced (700 ms), limited to the current message and capped per message.
   Charging only on insert needs a contract change (preview flag, charged on insert) made contract-first; until it
   ships, every request counts and the meter is shown.
6. **One emoji panel** with tabs Emoji · Stickers · Word Art.
7. **New keyboard modes:** one-handed (left/right), floating, and on screens with smallest width ≥ 600 dp a split keyboard
   in landscape (on by default only there). **All modes are free (owner, Q3)**: they are typing, not premium features.
8. **Companion app:** four tabs Home · Themes · Create · Settings (navigation rail on expanded widths). Home is a dashboard
   with the keyboard status (amber with one Fix button when something is wrong). Settings gets search. Create gathers
   Card maker, Email writer, Word Art, Annotate and Stickers.
9. **Onboarding has three steps** (Welcome, Turn on, Languages, then Try it). Sign-in is asked for only when it is needed:
   buying, Vault backup, sync.
10. **Paywall is server-driven:** plan names, periods, prices, benefit codes, tabs and payment methods come from the API;
    the client only localises benefit codes. No price or plan code in client code or strings.
11. **Vault:** fingerprint-first unlock. **New:** showing a password asks for biometric or device credential again when the
    vault was unlocked more than 5 minutes ago; right after unlocking it shows at once.
12. **Fonts (owner, Q2):** system fonts. Ge'ez relies on the platform's Noto Sans Ethiopic; Menbere (OFL) is bundled only
    if device tests show missing glyphs, with its licence recorded (N10).
13. **Release (owner, Q4):** four slices, each with its own device test round: (a) foundations, bar, navigation, Home;
    (b) panels, settings, search, Create; (c) themes, paywall, account, Vault; (d) one-handed, floating, landscape and tablet.

Unchanged by this ADR: the theme access rule (only System, Classic Light and Classic Dark are free; every other theme,
custom included, costs one rewarded ad per change; Premium sees no ads), clipboard history (1 hour, pinning, sensitive
clips skipped), sensitive flag on copied passwords, account deletion (typed confirmation word, 14-day grace), every
consent and its effect text, AI panel behaviour from ADR 0052.

## Consequences
- `MainActivity` moves from boolean screen flags to one route model and back stack (navigation-compose); every deep link
  is re-mapped and tested.
- Classic theme screenshots, store screenshots and help texts change.
- New strings in four locales stay DRAFT until the G0 native-speaker panel.
- One-handed, floating and split change the IME window insets and touchable region; they need device tests on phone and
  tablet emulators.
- The live-translate metering change is a contract change (plan rule 3) and lands before the UI counts per insert.
