# Zekey UI/UX Redesign — Implementation Plan (Phase U)

**Audience:** AI coding agents and the humans supervising them. This is an execution plan. The design is decided and approved: do not redesign, implement what the Figma file shows.

**Design source of truth:** Figma file `WXPJvV88a38bg16QuL3pKQ` ("Zekey Smart Keyboard — UI/UX Redesign"). All pages were approved by the owner on 2026-12-23. Each step names the frames it implements. Open a frame with the Figma MCP (`get_design_context` / `get_screenshot`, fileKey above, nodeId from the tables), or in a browser at `https://www.figma.com/design/WXPJvV88a38bg16QuL3pKQ?node-id=<id with - instead of :>`. The notes under every frame in Figma are part of the spec.

Everything in the main plan (`Ethiopian_AI_Keyboard_Implementation_Plan_v2_0.md`) still applies. That includes rules N1–N13, the definition of done (§0.3), the status protocol (§0.4) and the agent checklist. This document adds Phase U only.

## 0. Rules specific to this phase

| # | Rule |
|---|---|
| U-R1 | **Keyboard themes:** only System, Classic Light and Classic Dark are free. Every other theme, the custom theme included, costs one rewarded ad per change. Premium applies everything without ads. Never loosen this, and if ads or the server cannot support it, fix that side. Every themes step needs a test that asserts the badge and apply path per tier. |
| U-R2 | **One accent.** The violet accent is light `#6B3FE6` and dark `#7F56F5` (Figma Theme `accent/default`). The AI gradient `#7F56F5 → #E255C4` is used **only** on AI entry points and AI meters. No green accent remains in the app or in the Classic keyboard themes. |
| U-R3 | **The paywall is server-driven.** Plan names, periods, prices, benefit codes, visible tabs and payment methods come from the API. The client only maps benefit codes to localised strings, as `PaywallScreen.benefitRows` does today. No price or plan code appears in client code or strings. |
| U-R4 | **Offline typing is untouched (N1).** No new UI step may add work on the key path. Live translate (U2.2) runs off the key path, debounced and cancellable. |
| U-R5 | **Four locales.** Every new string goes into `values`, `values-am`, `values-om` and `values-ti`, with apostrophes escaped as `\'` (see AGENTS.md). Ge'ez text must render in every screen (see open question Q2). |
| U-R6 | **Accessibility is part of done.** The TalkBack labels follow the board in Figma `36:948`, text scales to 200% without truncation, and touch targets are at least 48 dp. Remove-animations turns off panel slides and the AI shimmer. |
| U-R7 | **Dropped features stay dropped:** social media assistant, form assistant, GIF maker, OCR, media AI, server ASR, Phases 6–7. The design does not bring them back. |
| U-R8 | **Visual check.** Each UI step ends with a phone screenshot (emulator `adb -s emulator-NNNN`, never the owner's device) placed next to the Figma frame in the PR description. |

## 1. Approved decisions this phase implements

Step U0.1 records these in ADR 0053.

1. The smart bar is **Tools · Write (AI) · Translate · Clipboard · Emoji · Settings · Voice**. The settings gear stays on the bar, and Theme moves into Tools.
2. The writing-mode pill (A→አ / ሀለመ / abc) is replaced by a **language & mode sheet** opened by long-pressing the globe key. The space bar shows the active language.
3. **Tools hub:** a grouped grid instead of a flat icon list.
4. **Live translate:** you type in the app's own field and the translation previews in the bar. The in-keyboard translate text box is removed.
5. **One emoji panel** with tabs: Emoji, Stickers, Word Art.
6. **New keyboard modes:** one-handed (left/right), floating, and on tablets a split keyboard in landscape (on by default in tablet landscape only).
7. **Companion app:** four tabs (Home, Themes, Create, Settings), a Home dashboard with keyboard status, settings search, and a Create hub.
8. **Onboarding has 3 steps.** Sign-in is asked for only when needed (buying, Vault backup, sync).
9. **Vault:** fingerprint-first unlock, plus a new rule that showing a password asks for the fingerprint again when the vault was unlocked more than 5 minutes ago.
10. **Tablet:** the companion app gets a navigation rail and list-detail settings.

Some behaviour stays exactly as it is today:
- copied passwords are flagged sensitive;
- deleting the account means typing a confirmation word, then a 14-day grace period;
- clipboard history keeps items for 1 hour, with pinning;
- all consent effect texts.

## 2. Figma frame index

| Page | Frames (node IDs) |
|---|---|
| 02 Foundations | tokens and principles `9:2` (variables: Theme Light `2:1` / Dark `2:2`, Dimensions) |
| 03 Components | icons `3:2`, Key `4:38`, bar buttons `4:55` `4:56` `4:68`, popups `4:69` `4:75`, key layouts `5:213` (Amharic) `5:392` (English) `5:571` (Symbols), smart bar `5:699`, Button `15:608`, Chip `15:765`, Toggle `24:583`, List row `24:638`, Bottom nav `24:751`, App bar `24:768`, Text field `24:784` |
| 04 Keyboard — core typing | screens 1–8: `7:39` `7:448` `7:707` `7:972` `8:1184` `8:1487` `8:1563` `8:1800` |
| 05 Keyboard — AI | Write `17:573`, Working `17:692`, Result `17:810`, Ask AI `17:927`, Daily limit `17:1034` |
| 06 Keyboard — panels | Translate live `19:541`, Language picker `19:722`, Clipboard `19:846`, Emoji/Stickers/Word Art `19:1023`, Voice `20:759`, Passwords `20:876`, Calculator `20:1063`, Layout & size `20:1224`, One-handed `20:1484` |
| 07 Onboarding | O1 `25:334`, O2 `25:562`, O3 `25:639`, O4 `25:733` |
| 08 Home & settings | Home `26:330`, Settings `26:482`, Search `26:711`, Languages `26:1083`, Language detail `30:958`, Typing `30:1066`, Keys & layout `30:1193`, Dictionary `30:1478`, Create `30:1667` |
| 09 Themes, plans, account | Gallery `31:330`, Apply sheet `31:849`, Custom theme `31:1318`, Premium `32:485`, Sign in `32:584`, Account `32:642`, Privacy `32:783` |
| 10 Vault & edge states | Unlock `33:330`, Passwords `33:407`, Login detail `33:582`, Generator `33:698`, Home setup needed `35:517`, Empty & error states `35:605`, Landscape `35:792`, Accessibility `36:948` |
| 11 Tablet | Portrait `38:331`, Landscape split `38:657`, Two-pane app `38:925` |

## 3. Steps

**Model column:** the subagent model per the delegation workflow. **Haiku** is for text-only work, **Sonnet** is the default, and **Opus** is for money, security, or subtle correctness (IME window geometry, input-connection edits, navigation that every entry point depends on). **Size:** S is under 1 day of agent work, M is 1–3 days, L is more than 3 days.

### U0 — Foundations (do first; everything depends on these)

| ID | Step | Depends on | Done when | Model | Size | Status |
|---|---|---|---|---|---|---|
| U0.1 | ADR 0053 "UI/UX redesign 2026-12": the decisions in §1, the rules in §0, the owner decisions in §5. | — | ADR merged; cross-linked from this plan. | Haiku | S | 🟩 DONE |
| U0.2 | **Companion design tokens.** Rewrite `app/ui/theme` (Color, Theme, Type) from the Figma Theme variables: light/dark colour schemes, the type ramp (Display … Label/S), shapes (radius 12/16/20/28), and spacing constants. Turn dynamic colour off. Remove `Purple40` and similar values, and remove the ad-hoc colours in `PaywallTheme.kt` / `VaultTheme.kt` where they duplicate tokens. | U0.1 | Existing app tests green; one Robolectric test asserts the light/dark primary and surface colours. | Sonnet | M | 🟩 DONE |
| U0.3 | **Shared Compose components** in `app/ui/components`. These map one-to-one to page 03: AppBar (large/small + action), ListRow (trailing Chevron / Toggle / Value / None, optional icon and subtitle), grouped card with inset dividers, Button (Primary / Secondary / Tonal / Ghost × M / S), Chip (default/selected/Pro), Segmented control, Slider card, StatusCard (success/warning), Badge (Free / ▶ 1 ad / In use / AI / Recommended), EmptyState (icon, title, body, up to 2 actions), BottomSheet scaffold, Meter (plain / AI gradient). | U0.2 | Compose UI tests per component (semantics, 200% font scale, dark mode); a previews file renders all of them. | Sonnet | M | 🟩 DONE |
| U0.4 | **Keyboard visual foundation.** In `ime/theme/ThemeCatalog.kt`, Classic Light and Classic Dark take the violet accent (replacing `0xFF2E7D32` / `0xFF66BB6A`), plus the key radius, key gap 6 dp, default key height 48 dp and bar height 48 dp from the Dimensions collection. Other themes keep their own palettes. `KeyboardSurface` draws the AI gradient only for the Write button. | U0.1 | Theme tests updated; screenshots of Classic Light/Dark match `7:39` and the dark screen on page 04. | Sonnet | S | 🟩 DONE |
| U0.5 | **Icon set.** Export the 68 icons from `3:2` as vector drawables in `:ime` (used by both modules), replacing the duplicated paths in `ToolIcons.kt` and the `ic_settings_*` / `ic_pw_*` drawables where an equivalent exists. Use a 24 dp grid and a 1.75 stroke, tinted at runtime. | U0.1 | No missing-icon references; the visual diff of the tools grid and settings icons is reviewed. | Sonnet | S | 🟩 DONE |

### U1 — Keyboard core typing (page 04)

| ID | Step | Depends on | Done when | Model | Size | Status |
|---|---|---|---|---|---|---|
| U1.1 | **Smart bar** (`KeyboardBar`, `CandidateStripView`, `AiToolbarView`). Three states: Tools (Tools · Write pill · Translate · Clipboard · Emoji · Settings · Voice), Suggestions (3 slots, the middle one emphasised, corrections marked), and the Fidel row for am/ti. Inline autofill chips (ADR 0051) keep their place. | U0.4, U0.5 | Bar tests for each state and width (360–600 dp); TalkBack labels per `36:948`. | Sonnet | M | 🟩 DONE |
| U1.2 | **Language & mode sheet.** Long-pressing globe opens a sheet listing the active languages and, for am/ti, the input modes (Phonetic / Fidel two-key / Long-press) with examples. Tapping switches. Remove the writing-mode pill; the space bar shows the language name. Language/mode switching logic stays in `TypingMode` / `InputProfile`; only the UI moves. | U1.1 | Switching tests (language, mode, persistence across restarts); the composer state is reset correctly on a mode switch. | Opus | M | 🟩 DONE |
| U1.3 | **Tools hub** (`ToolsPanelView`, `TileGridView`). A grouped grid as in page 04: AI, Write & create, Utilities, Keyboard (Theme, Layout, Languages, Passwords). Labels in all locales. Dropped tools stay hidden. | U0.5 | Tile order and grouping test; every Tool enum entry is reachable or explicitly hidden. | Sonnet | S | 🟩 DONE |
| U1.4 | **Key preview and long-press popups** (`KeyPreview`, `PopupOverlay`): the preview bubble and the variant-cell grid for the fidel family, plus the Symbols layout per `5:571`. | U0.4 | Popup geometry tests at the screen edges; device screenshot against page 04. | Sonnet | S | 🟩 DONE |

### U2 — Keyboard AI and panels (pages 05–06)

| ID | Step | Depends on | Done when | Model | Size | Status |
|---|---|---|---|---|---|---|
| U2.1 | **Write with AI** (`AiPanelView`, `AiToolsPanelView`, `AiWorkspace`): the chips grid, the working state (shimmer, off with remove-animations), the result with highlighted changes plus Replace / Retry / Copy, Ask AI chat, and the daily-limit state with Get Pro / Earn credits. Behaviour of the panels from PR #4 (Replace never duplicates, retry honours Retry-After) unchanged. | U1.1 | Existing AI panel tests green; new state tests; screenshots of `17:573`–`17:1034`. | Sonnet | M | 🟩 DONE |
| U2.2 | **Live translate.** Remove the in-keyboard text box (`TranslateFieldBar`). The person types in the app's field; after a pause the bar shows the translation of the current message, and tapping it replaces the typed text through the input connection. Source auto-detect and target picker per `19:541`. Requests are debounced, cancel stale ones, never block a keystroke (U-R4), are skipped in password/no-AI fields, and follow Q1 for metering. | U1.1 (Q1 decided: contract change first) | Tests: no request on the key path; stale results never replace newer text; the replace is a single undoable edit; secure fields are excluded. Device test in am→en and en→am. | Opus | L | ⬜ TODO |
| U2.3 | **Language picker panel** (`TranslateLanguagesView`) per `19:722`: search, recents, native-script names. | U2.2 | Search tests in all four UI locales. | Sonnet | S | ⬜ TODO |
| U2.4 | **Clipboard panel** (`ClipboardPanelView`) per `19:846`: two-column cards, pinned section, a "kept for 1 hour" note, and the empty state. TTL and the sensitive-clip rules are unchanged. | U0.4 | Existing clipboard tests green; layout test with 0, 1 and 20 items. | Sonnet | S | 🟩 DONE |
| U2.5 | **One emoji panel** (`EmojiPanelView`, `StickerPanelView`, word art) per `19:1023`: tabs Emoji · Stickers · Word Art share one panel, one search and one recents. Remove the separate tool entries from the bar and hub. | U1.3 | Tab switching keeps scroll/search state; sticker entitlement gating unchanged (T8.7 tests green). | Sonnet | M | 🟨 IN PROGRESS |
| U2.6 | **Voice panel** (`VoicePanelView`) per `20:759`: listening state, language chip, and the Fix grammar / Translate chain from T8.12. | U1.1 | T8.12 tests green; screenshot match. | Sonnet | S | ⬜ TODO |
| U2.7 | **Passwords panel and calculator** (`VaultPanelView`, `CalculatorPanelView`) per `20:876`, `20:1063`. | U0.4 | Vault panel tests (ADR 0051) green. | Sonnet | S | 🟩 DONE |
| U2.8 | **Layout & size panel** (`LayoutPanelView`) per `20:1224`: mode cards (Full / One-handed / Floating, plus Split on tablets), key height, number row. The mode cards start disabled behind a flag until U2.9/U2.10 land. | U0.4 | Settings persist through `SettingsAdapter`; layout tests. | Sonnet | S | ⬜ TODO |
| U2.9 | **One-handed mode (new)** per `20:1484`: keyboard about 80% wide, docked left or right, a side column with switch-side and expand. Remembered per orientation. Insets and touchable region updated so the app is usable beside the keyboard. | U2.8 | Tests for geometry, insets and the touchable region on 360/411/600 dp widths; device test with both hands, TalkBack focus order correct. | Opus | M | ⬜ TODO |
| U2.10 | **Floating mode (new):** a narrower keyboard with a drag handle, kept inside the screen, positions remembered per orientation. Window insets report zero content inset so the app uses the full screen; touches outside go to the app. | U2.9 | Drag/bounds tests; device test in portrait and landscape; no lost touches outside the keyboard. | Opus | M | ⬜ TODO |

### U3 — Companion app core (pages 07–08)

| ID | Step | Depends on | Done when | Model | Size | Status |
|---|---|---|---|---|---|---|
| U3.1 | **Navigation shell.** Replace the boolean flags in `MainActivity` (`showPlans`, `privacyRoute`, `themesOpen`, …) with one route model and back stack (navigation-compose, added to the version catalogue), plus the four-tab bottom bar: Home · Themes · Create · Settings. Every `DeepLinkAction` maps to a route, and the update-required and sign-in gates keep their priority. | U0.3 | Tests: every deep link opens the right route with the right back behaviour; process-death restore; existing MainActivity tests green. | Opus | L | 🟩 DONE |
| U3.2 | **Onboarding in 3 steps** (`onboarding/*`) per `25:334`–`25:733`: Welcome → Turn on (enable + select) → Languages → Try it. Remove the account step (`OnboardingAccount`); sign-in moves to on-demand routes. Rerun-setup still works. | U3.1 | Onboarding model tests rewritten; fresh-install test on the Pixel_9 emulator ends typing in the try field. | Sonnet | M | 🟩 DONE |
| U3.3 | **Home dashboard** per `26:330`, with the setup-needed state `35:517`: a status card (enabled / selected / missing pack / mic permission, one issue at a time, the Fix button goes to the right system screen), a try field, four tiles (Languages, Themes, Dictionary, Passwords), AI usage from the existing `/me` entitlement data, and one tip. | U3.1 | Status-detection tests for each case; the Fix intents are verified. | Sonnet | M | 🟩 DONE |
| U3.4 | **Settings hub and language pages** (`SettingsHome`, `SettingsNavigator`, `LanguagePages`) per `26:482`, `26:1083`, `30:958`. The language detail uses the mode cards with examples, Western/Ethiopic numerals as a segmented control, and Remove at the bottom. | U0.3, U3.1 | Settings tests green; SettingsLocalisationTest extended. | Sonnet | M | 🟩 DONE |
| U3.5 | **Typing & autocorrect** and **Keys & layout** (`SettingsPages`) per `30:1066`, `30:1193`: per-language autocorrect (am states plainly that it uses suggestions), a key-height slider with a live keyboard preview, number row, key preview, haptics, sound, and the keyboard mode row. | U3.4, U0.4 | Preferences round-trip to the IME; the preview reflects the slider immediately. | Sonnet | M | 🟩 DONE |
| U3.6 | **Personal dictionary** (`PersonalDictionarySection`, `userdict`) per `30:1478`: My words / Learned tabs, search, language filter, swipe to delete, an add sheet with an optional shortcut, and Clear learned words with a count and confirmation. Sync (`DictionarySyncSection`) unchanged. | U3.4 | Dictionary tests; confirm dialog before clearing. | Sonnet | S | 🟨 IN PROGRESS |
| U3.7 | **Settings search** per `26:711`: a static index of every setting (title, synonyms, path, inline toggle where the row has one), localised in all four locales, highlighting the matched text. No network. | U3.5 | Index-completeness test (every settings row has an entry); search tests per locale. | Sonnet | M | ⬜ TODO |
| U3.8 | **Create hub** per `30:1667`: Card maker hero, then Email writer (AI badge), Word Art, Annotate and Stickers, opening the existing screens (`CreativeStudio`, `EmailWriterRoute`, `WordArtScreen`, annotate, stickers). | U3.1 | Each tile opens its screen and returns to Create; entitlement gating unchanged. | Sonnet | S | ⬜ TODO |

### U4 — Themes, plans & account (page 09)

| ID | Step | Depends on | Done when | Model | Size | Status |
|---|---|---|---|---|---|---|
| U4.1 | **Themes gallery and apply sheet** (`ThemesScreen`, `ThemePickerModel`, `ThemePreview`, `RewardedThemeController`) per `31:330`, `31:849`. Mini keyboard previews are drawn from `KeyboardTheme`. Badges and the apply path follow U-R1. Filters: All / Light / Dark / Gradient / Ethiopian. The sheet shows the ad cost, a Premium option and Not now, plus the states for ad loading, no ad and ad closed early. | U3.1, U0.4 | Tier × plan matrix test (free theme / ad theme / custom; Free vs Premium user); a theme never applies without a verified reward; screenshots. | Sonnet | M | ⬜ TODO |
| U4.2 | **Custom theme editor** (`CustomThemeEditor`, `ColorPickerDialog`, `CustomTheme`) per `31:1318`: a pinned live preview; background as colour, gradient or photo (system picker plus a crop-and-dim step); key colour; key style. Key text colour is picked automatically for at least 4.5:1 contrast. Save and apply costs one ad (U-R1). | U4.1 | Contrast test over a range of backgrounds; save/apply tests. | Sonnet | M | ⬜ TODO |
| U4.3 | **Premium paywall** (`PaywallScreen`, `PlansScreen`, `PaywallTheme`) per `32:485`: tabs Premium / AI credits / Free credits, plan cards from the server, terms text by channel (Play vs direct). Everything follows U-R3. Checkout, confirming and failure flows are unchanged. | U0.3 | Existing billing tests green; a test proves no price or plan code is rendered from client constants; a play and a direct build both checked. | Opus | M | ⬜ TODO |
| U4.4 | **Sign in and Account** (`SignInScreen`, `SignInDesign`, the account section) per `32:584`, `32:642`: Google, Phone and Email with Not now; a profile card; the plan card with the AI-actions meter and credits; Earn free credits shown only when the rewarded placement is on; sign out with the existing dialog. | U3.1 | Sign-in tests green; the meter uses `/me` values; the rewarded button is hidden when the placement is off. | Sonnet | M | ⬜ TODO |
| U4.5 | **Privacy & data** (`PrivacyScreens`, `PrivacyHost`) per `32:783`: the promise card, consent switches with a short description and the existing effect text shown when switching off, AI history, Download my data, and Delete account (flow unchanged). | U0.3 | Privacy tests green; every consent in `ConsentCatalog` is listed. | Sonnet | S | ⬜ TODO |

### U5 — Vault, edge states, landscape, tablet, accessibility (pages 10–11)

| ID | Step | Depends on | Done when | Model | Size | Status |
|---|---|---|---|---|---|---|
| U5.1 | **Vault screens** (`VaultAccessScreens`, `VaultListScreens`, `VaultEditorScreens`, `VaultTheme`) per `33:330`–`33:698`: fingerprint-first unlock, then the list with search, a security card, category chips, monograms (no third-party logos), a copy action per row and an Add FAB. Also the login detail with strength, and the generator with colour-coded characters. Crypto, sync and autofill are untouched. | U0.3, U3.1 | Vault UI tests green; PasswordManagerIT unaffected. | Sonnet | M | ⬜ TODO |
| U5.2 | **Reveal re-auth (new).** Showing a password (app detail and keyboard panel) asks for biometric or device credential when the vault was unlocked more than 5 minutes ago; right after unlocking it shows at once. A failed or cancelled prompt keeps it hidden. | U5.1 | Clock-controlled tests at 4:59 / 5:01 and cancel; no secret rendered before success. | Opus | S | ⬜ TODO |
| U5.3 | **Empty and error states** per `35:605`, all using the EmptyState component: AI signed out, AI offline, Clipboard empty, Voice without mic, Passwords locked, Dictionary empty, Plans offline, Passwords empty. | U0.3, U2.x | Each state reachable in a test with its actions wired. | Sonnet | S | ⬜ TODO |
| U5.4 | **Landscape phone keyboard** per `35:792`: keys 38 dp and bar 40 dp in landscape; function keys keep their width. | U1.1 | Geometry tests for portrait/landscape; device rotation test. | Sonnet | S | ⬜ TODO |
| U5.5 | **Tablet keyboard** per `38:331`, `38:657`. Portrait: keys 60 dp, 24 dp side margins. Landscape on screens with smallest width at least 600 dp: a split keyboard with the bar whole across the top, a space key in both halves, on by default only in tablet landscape, and a toggle in Keys & layout and in the Layout panel. | U2.8, U5.4 | Split geometry tests (key-to-half assignment, hit areas, no dead zones); 10-inch tablet emulator test in both orientations. | Opus | M | ⬜ TODO |
| U5.6 | **Tablet companion app** per `38:925`: window size classes; a navigation rail replaces the bottom bar on expanded widths; Settings as list-detail; Home in two columns. | U3.x | Tests at compact / medium / expanded widths; rotation keeps the selection. | Sonnet | M | ⬜ TODO |
| U5.7 | **Accessibility pass** per `36:948`: TalkBack labels and announcements for the bar, keys, space, globe, enter (from the field's IME action) and the suggestions ("Suggestion 1 of 3, …"); explore-by-touch types on lift; 200% font across the app; remove-animations honoured. | U1–U5 | Accessibility test suite plus a TalkBack device run of typing, AI Write and the Vault. | Sonnet | M | ⬜ TODO |

### U6 — Strings, verification, release

| ID | Step | Depends on | Done when | Model | Size | Status |
|---|---|---|---|---|---|---|
| U6.1 | **Strings.** Collect every new and changed string; translate into am/om/ti; run `StringResourcesTest`. Native-speaker review is the owner's gate (G0). | each step | No missing translations; apostrophes escaped; owner review done. | Haiku | M | ⬜ TODO |
| U6.2 | **Device verification** on the emulator (fresh install on `Pixel_9`, plus a tablet AVD), then on the owner's phone after the owner agrees: all frames compared with Figma, and the full CI command set run locally (`testDebugUnitTest`, `:app:testPlayDebugUnitTest`, `:app:testDirectDebugUnitTest`, both assembles). | U5.7 | Screenshot set attached to the PR; CI green. | — (lead) | M | ⬜ TODO |
| U6.3 | **Store assets:** new Play screenshots from the redesigned screens (phone + tablet) for the H3.5 listing. | U6.2 | Assets in `docs/` and handed to the owner. | Haiku | S | ⬜ TODO |

**Exit Phase U:** every frame in pages 04–11 is implemented or explicitly deferred in the Notes log; U-R1…U-R8 hold; CI is green.

## 4. Order and parallel tracks

1. **Foundations first:** U0.1 → U0.2, U0.4, U0.5 in parallel, then U0.3.
2. Then two tracks in separate worktrees. Their files do not overlap (`:ime` vs `:app`), so they can run at the same time; keep heavy Gradle builds sequential on this machine.
   - **Keyboard track (`:ime`):** U1.1 → U1.2, U1.3, U1.4 → U2.1, U2.4–U2.8 → U2.9 → U2.10 → U5.4 → U5.5. U2.2 starts with the contract change for Q1.
   - **App track (`:app`):** U3.1 → U3.2, U3.3, U3.4 → U3.5 → U3.6, U3.7, U3.8 → U4.1 → U4.2, U4.3, U4.4, U4.5 → U5.1 → U5.2 → U5.6.
3. **Join:** U5.3, U5.7, U6.1, U6.2, U6.3.

Two sync points:
- U3.5's live preview needs U0.4 merged.
- U5.2 changes both the app Vault and the keyboard panel; merge it after U2.7.

Suggested release slices, each shippable on its own:
- **(a)** U0 + U1 + U3.1–U3.3: new look, new home, new bar.
- **(b)** the rest of U2 and U3: panels, settings, search, Create.
- **(c)** U4 + U5.1–U5.3: themes, paywall, account, vault.
- **(d)** the new keyboard modes and tablet: U2.9, U2.10, U5.4–U5.6.

## 5. Owner decisions (2026-12-23: "go with your recommendations")

All four recommendations below were approved and are recorded in ADR 0053.

| # | Question | Decision |
|---|---|---|
| Q1 | **Live translate metering.** Each preview is a `/ai/translate` call. Should every preview count against the daily AI allowance, or only the translation the person inserts? | Translate after a 700 ms pause, only for the current message, and cap previews per message. Count **one action per inserted translation**. That needs a small server change: a preview flag charged on insert, contract-first. Until it exists, count each call and show the meter. |
| Q2 | **Font for Ge'ez.** The design uses Inter + Menbere; Android's system font covers Ethiopic through Noto Sans Ethiopic on most devices. | Keep the system fonts (no APK growth, no licence work). Bundle Menbere (OFL, licence recorded per N10) only if device tests show missing glyphs. |
| Q3 | **Who gets the new keyboard modes?** One-handed, floating and split. | Free for everyone: they are core typing, not premium features. |
| Q4 | **Release slicing:** ship in the four slices in §4, or as one big update? | Four slices, so each gets its own device test round. |

## 6. Notes log

Append one line per step: date, step ID, PR/commit, what was verified.

- 2026-12-23 · U0.1 · ADR 0053 written; owner approved the plan and the four recommendations (Q1–Q4).
- 2026-12-23 · U0.4 · f2749d3 + c103a3f, merged ddca249. Classic Light/Dark violet; key height 48, key gap 6, row gap 8, bar 48, radius 8 (the keyboard is about 12% taller: 294 → 334 dp for 5 rows + bar; revert via `KeyboardMetrics.ROW_DP`). Hint colours deviate from the spec for the 3:1 rule (#6E7080 / #B8BAC8); dark accentText #B9A2FF. V41 updates the server's classic manifests (skips rows an admin edited, bumps manifest_version); BackendThemeSeedTest applies manifest UPDATEs and has no exemption.
- 2026-12-23 · U0.2 · 1f04f42, merged 42f06b9. Light/dark M3 schemes from the tokens, `ZekeyColors` via `LocalZekeyColors`, type ramp, shapes 8/12/16/20/28, spacing; dynamic colour off (parameter kept, ignored). Paywall/Vault palettes untouched (their screens are restyled in U4.3/U5.1). ZekeyThemeTest 5/5; :app play + direct 1216 tests green per agent.
- 2026-12-23 · U0.2+U0.4 verified together on ui/redesign (2fba92b): all-module unit tests, :app play + direct, both assembles green. One play-only failure was a test race (PasswordManagerHostTransferTest read vault.json.tmp mid-save; fixed to retry, never skip).
- 2026-12-23 · U0.5 · 0ab22b1, merged b9623de. 68 Lucide vectors in `:ime` res, drawn through `ToolIcons` (parsed once, tinted in the caller's colour); `AiIcons`/`AiIconDrawable` folded into `ToolIcon`; 24 `ic_settings_*`/`ic_pw_*` replaced, 7 kept (no match); 29 hand-built glyphs kept (AI tone icons etc., 2-unit stroke). `THIRD_PARTY_NOTICES.md` added (Lucide ISC + Feather MIT). :ime 1604 green, app icon tests green. Visual check pending (tools grid, AI icons, settings icons).
- 2026-12-23 · U0.3 · dbc88f7, merged dace607. `app/ui/components`: ZekeyAppBar, ListRow + GroupedCard, ZekeyButton, ZekeyChip, SegmentedControl, SliderCard, StatusCard, ZekeyBadge, EmptyState, ZekeyBottomSheet, Meter, previews. 66 component tests (semantics, 200% font, dark tokens). New am/om/ti strings to review: In use, Loading, "N of M", Success, Warning. Dark-mode tests assert tokens, not pixels (captureToImage times out under Robolectric).
- 2026-12-23 · U1.1 · 2f2c820, merged b72c783. Tools state (grid, Write pill with the brand gradient in every theme, Translate, Clipboard, Emoji ≥380 dp, Settings, mic); suggestions (middle = what space commits, semibold; Latin autocorrect tinted accentText, typed word quoted at left; extra candidates scroll); Fidel row (current form accent-soft; a tap sends the same FidelVowel key as the order key). Back chevron removed; icons use stripText. :ime 1621 green. New am/om/ti drafts to review: top_bar_write, top_bar_write_with_ai, top_bar_candidate_insert, top_bar_candidate_keep_typed.
- 2026-12-23 · U3.1 · 7336c74 + 1904ac0, merged ecd74a1. navigation-compose 2.9.7, string routes (`app/navigation`); bottom bar only on the four tab roots; every DeepLinkAction → a stack starting at Home, a link replaces its target tab's stack; gates (loading → update-required → onboarding/setup → app) sit in front of the NavHost, links behind a gate wait. ZekeyIcons use zk_ic_* (RTL flipped in code). :app play + direct 1305 green. Open: tab-root insets need an emulator look; Themes root still has a back arrow (U4.1); Create has no Stickers screen to open. New am/om/ti drafts: nav_home, nav_themes, nav_create.
- 2026-12-23 · U1.2 · a3d6b0b + 38247f7, merged ea8d8f1. Globe tap = next language, long-press (and the Writing mode tile) = the Language & typing sheet in the key area, "Manage" opens the app's Languages page. Rows: native name + English name + how it types (from the real settings); mode chip on am/ti (Phonetic → Two-key → Long-press → ABC; ABC kept so a saved ABC never strands anyone) and on om/en (layout ⇄ ABC; review fix: om's temporary ABC was otherwise unreachable). Pill removed; the space bar names the language in its own script. Mode switches commit the open word once, then reset the composer (tested). :ime 1638 green. Drafted strings to review: lang_sheet_*, lang_desc_*, key_globe_long_action.
- 2026-12-23 · U3.3 · 7c57605 + af71060, merged 32a61b2. `app/home` (HomeModel / HomeScreen / HomeRoute): greeting + plan line from the cached entitlement hints, status card (not enabled → not selected → pack missing → mic), try field, four tiles (vault count only while unlocked), AI meter from the existing allowance data with Get Pro hidden for Premium, daily tip. Review fix: the mic issue shows only after the keyboard's mic actually asked (VoicePermissionActivity opened), so new users are not shown a false problem. :app play + direct 1350 green. Gaps: no first name (the app never stores one); meter reads "Actions left today … 18 of 20"; drafted home_* strings to review.
- 2026-12-23 · U1.3 + U1.4 · bbdc6e4 + e27bf82, merged d16a977. Tools hub: WRITE / INSERT / UTILITIES / KEYBOARD & PRIVACY, five per row, scrolls at key height; pin derived from the bar's shortcuts; gold crown for plan-gated tools (other locks keep the lock badge); Write is the only gradient tile; new Tool.ASK_AI and Tool.EMAIL open the existing AI tasks; no Tool entry hidden (exhaustive group). "Edit bar" not built (new feature, owner to decide). Popups: preview 52×60 r12; long-press panel r16 with 38×46 cells, kept 4 dp inside the screen, 9+ forms wrap in balanced rows. am/ti symbols: ፩…፱ hints, ብር key, Ge'ez punctuation row, ABC in ?123's place, ፩፪ toggles Ethiopic numerals; every old character still reachable ($ % on page 2 and ብር long-press). :ime 1671 green. Drafted strings: tool_group_*, tool_pro, tool_on_bar, kb_key_birr, kb_key_ethiopic_numerals_toggle.
- 2026-12-23 · Review fixes (AI "Fix next" #3, #4, #5, #8, #10) started on fix/ai-review-next; #6, #7 folded into U2.1; #9 (backend cost booking) in the backend batch.
- 2026-12-23 · AI review fixes · ac291a6 (#3 Translate resume commits the host word), 0257446 (#4 rotation keeps Assist/Email/Chat; another field still drops them), c7d2d26 (#5 offline Retry keeps Retry and the sent request's key decision), d061cbd (#8 one Assist session per tile; quick actions set an answered request aside), 2e8c2c5 (#10 regenerate/retry blocked offline use a new key; the same flaw fixed in Email and Translate). Merged d1ebce7. :ime 1686, :ai-client 138, :data 164 green; the new tests fail with the fixes reverted. U2.1 started (includes #6, #7).
- 2026-12-23 · U3.2 · 94707ea, merged 20d861b. Welcome → Turn on (live checklist, one button that always does the next thing) → Languages (Default badge, handles only on chosen rows) → Try it (live coaching selam → ameseginalehu, tip chips). Account step and the dark onboarding design removed (~60 dead onb_* strings, 8 drawables); setup follows the app's light/dark theme; old saved step names map to the new steps; Skip unchanged. :app play + direct 1372 green. Gaps: privacy link still opens the browser (onboarding is in front of the NavHost); drafted onb_* strings to review. Slice (a) complete.
- 2026-12-23 · U3.4 started on ui/u3.4; backend review #9 (provider cost booking for cancelled, timed-out and truncated answers) started on fix/ai-cost-booking.
- 2026-12-23 · U2.1 · 78bc417, 4473c72, merged 134838e. Actions panel (usage pill, three chip rows, Ask AI prompt line), working state with AI-gradient shimmer (still under Remove animations) and "Cancel anytime, not counted" note, result with Result / Show changes (word diff, Ge'ez punctuation aware), Replace text / Insert at cursor / Copy, plain daily-limit/offline/sign-in/update states. Review #6 (landscape: header/scroll body/fixed 48 dp footer, WriteWithAiLandscapeTest) and #7 (Email Insert at cursor after a refused Replace) fixed. :ime 1711 tests green. Gaps: no prompt line on transforms (contract has no instruction field), no feedback menu (submitAiFeedback not in client), chips 40 dp, diff colours use theme tokens; "Watch a short ad" shows only after the app has loaded the ad config in this process and lands on Plans, not straight on the Ads tab. Draft am/om/ti: ai_limit_*, ai_state_typing_works, ai_link_earn_credits, ai_changes_desc, ai_prompt_*, ai_working_*, ai_cancel_not_counted, ai_replace_text, ai_insert_at_cursor, ai_show_changes.
- 2026-12-23 · U2.4 + U2.7 (clipboard, passwords panel, calculator) started on ui/u2.4.
- 2026-12-23 · Review #9 · 804b293, merged c015281. AiRouter books provider spend (CostControl only, never the user's quota) for sent calls that fail: reported usage on truncation/refusal, else an estimate (input + qal.ai.routing.aborted-call-output-share, default 0.5, of the adapter's output cap) on cancel/timeout; nothing for unsent calls, connect timeouts, 5xx, auth or quota errors. ADR 0014 amended. 363 aigateway unit tests green; ITs via CI. Also f8fbcc8: FlywayBaselineIT counts V41 (CI showed V41 applies on PostgreSQL 17/18).
- 2026-12-23 · Review #11, #15, #16 · f41b094, 4881cd9, 098cc77, merged a42f79e. A cancel interrupts only the provider call (between calls it just stops the next one), so JDBC work never fails with INTERNAL_ERROR; SAME_LANGUAGE needs the fallback to agree, an echo plus a failed/skipped fallback is OUTPUT_GUARDRAIL_FAILED; the cancel answer follows the release (EXPIRED/NOTHING_USED → COMPLETED unless this instance stopped the worker; new metric qal.ai.cancel.too-late). ADR 0017 wording updated. 247 unit tests green; contract unchanged (COMPLETED's description says 'already charged', which is not true after an expiry, to tidy in a later contract edit).
- 2026-12-23 · U2.4 + U2.7 · 9b2bac7, 6499888, ADR 0035 amendment, merged f508c8d. Clipboard: note row ("Kept for 1 hour, up to 20 items. Passwords are never kept.") with Clear all, pinned full-width cards, two-column recent cards with age and link glyph, empty and history-off states. **New behaviour from the approved design: pin** (long-press or TalkBack action, max 3, outlives the hour, memory only, dropped by Clear all / history off / process end; ADR 0035 amended). Passwords: "Filling for <app>" card (shield + "from Google Play" when Play-installed), rows with key-icon fill chip, Show all in the header, footer lock note "Passwords are filled, never shown here."; fixed a stale hidden strip answering "open". Calculator: display moved into the panel (expression over "= result", Insert pill), all 24 keys kept. :ime 1736 tests green. Gaps vs Figma: no "Password · hidden" card (sensitive clips are never kept), no undo on Clear all, cards keep the × delete, calculator keeps all keys (Figma's five-column pad drops Clear, ^, Copy, ","). Draft am/om/ti: clip_note, clip_empty_note, clip_age_*, clip_pinned_meta, clip_paste_pinned_item, clip_(un)pin_item, clip_pin_limit, vault_filling_for, vault_from_play, vault_never_shown.
- 2026-12-23 · U2.5 (one Emoji · Stickers · Word Art panel) started on ui/u2.5.
- 2026-12-23 · U3.4 · d155d92, merged 8ef7242. Settings hub (Settings tab root, search field, four grouped cards with real summaries: Keyboard / AI and tools / Account and privacy / App); theme strip removed (Themes is a tab); Write Email, Word Art, Creative studio only in Create. Languages & layouts (drag + TalkBack reorder, Default badge, packs-on-mobile-data toggle, shared `ui/components/Reorder.kt` also used by onboarding). Language detail: am/ti mode cards Phonetic / Two-key / Long-press / ABC (ABC added so a saved ABC mode is never stranded), Western/Ethiopic numerals, Remove with confirmation, last language guarded. Search is a stub page until U3.7. :app 1382 tests green (play and direct). Left out as untrue: "Show language on space bar", "Letter hints", "Fidel row" settings, "≈2 MB / weekly". Fidel example uses the keyboard's ሰ + ሁ → ሱ. Old pages (Preferences, Voice, Advanced, About, App language, Translate, All languages) not restyled yet. Draft am/om/ti: 29 settings_*/lang_* strings.
- 2026-12-23 · U3.5 (Typing & autocorrect, Keys & layout pages) started on ui/u3.5.
- 2026-12-23 · U3.5 · 9e20dfa, merged 0f932ce. Typing & autocorrect (per-language suggestion switches, next-word, learning, autocorrect for en and om; am/ti say "Uses suggestions. Autocorrect is not available." — verified in SettingsPreferences.autocorrect()) and Keys & layout (key-height slider 80–130 % with Short/Medium/Tall and a live preview that follows the drag, number row, key preview, haptics, keyboard mode row dimmed "coming soon" until U2.8). Old Preferences page removed; every setting reachable (test). Values round-trip through the IME's SettingsPreferences (test). :app 1394 tests green on both flavours. Dropped: sound on keypress (no such setting), one global "Show suggestions" (the setting is per language). Preview uses app tokens, not the keyboard theme. Draft am/om/ti: 19 typing_*/keys_* strings.
- 2026-12-23 · U3.6 (Personal dictionary) started on ui/u3.6.
