# ADR 0041 — The "AI" entry and the AI tools grid

**Status:** Accepted · **Date:** 2026-11-19 · **Requested by:** product owner · **Benchmark:** Google Gboard's tools
grid (its patterns, not its colours or branding) · **Builds on:** ADR 0027 (text actions), ADR 0031 (AI panels, plan
locks), ADR 0035 (toolbar, tools and clipboard panels), ADR 0037 (translate panel), ADR 0038 (keyboard text fields)

## Context
> **Amended by ADR 0052 (2026-12-06):** the tools grid and every AI task render at exactly the key area's height; an
> AI task that needs the keys shows a one-line strip at the bar's height, and leaving a task parks it with its text, action
> and result (a dot on the tile shows it) instead of resetting it. The locked / quota / offline states are unchanged.

The AI entry was a sparkle that opened a narrow chip row over the bar's middle (Translate, Assist, Email, Grammar,
Rewrite and a tone chip). The row scrolled sideways, hid most actions, and the sparkle did not say "AI" to users. The
tools panel had a second AI tile (AI Assist, also a sparkle) and a Write Email tile. The product owner asked for an "AI"
mark like the other tools and for the AI actions as a well-organised grid in the key area, like the tools and clipboard
panels. QA also found the text field's action row ("Select all") cut by the translate box's clear (×) at 360 dp.

## Decisions

### 1. One AI entry, drawn as an "AI" mark
`ToolIcon.AI` is a bold "A" and a serifed "I" inside a subtle rounded outline, drawn as paths of the icon family
(`ToolIcons`; outline 1.6 units, letters 2.2 units on the 24-unit grid). It is drawn at the 22 dp icon size in the bar and
24 dp in tiles, so it never grows with the font scale, and takes the same active state (accent circle, on-accent mark)
and lock badge as every tool. It is a mark, not text: TalkBack reads its name, "AI tools" (`top_bar_ai_open`, localised).
`Tool.AI` replaces `AI_ACTIONS`, `AI_ASSIST` and `EMAIL` (the bar shortcut and one tools-panel tile); it is locked when
the plan state blocks AI (signed out, update, offline) or includes no AI feature. The sparkle remains only inside other
marks (Word Art, the Assist wand).

### 2. The AI tools grid replaces the AI row
`ToolPanel.AI` / `AiToolsPanelView`: the same pattern as the tools panel (ADR 0035): in place of the keys at their
height, the bar showing a back arrow and "AI tools", 4 columns of icon + label tiles (two lines at most), vertical scroll
with a fading edge when they do not fit, back arrow and system Back return to the keys, the 180 ms rise. The tools and AI
grids share one implementation (`TileGridView`); a new tool is one enum value, a label, a place in `ToolSet` and a branch
in `ToolsController.activate`.

Tiles are exactly the AI features that work today, in this order:

| Tiles | Flow | Backend |
|---|---|---|
| Translate | translate mode (ADR 0037) | `/ai/translate` |
| Fix grammar, Rewrite, Simplify | quick action on the selection, else the whole field (the sentence before the cursor when the editor does not report the whole field); review panel above the bar (Replace / Insert / Copy / Retry) | `/ai/transform` `GRAMMAR_CORRECTION`, `REWRITE`, `REWRITE`+`SIMPLIFY` |
| Reply, Explain, Summarise | AI Assist opened on that action (they read a received or selected text; the result is inserted) | `/ai/replies`, `/ai/transform` `EXPLAIN_TEXT`, `SUMMARIZE` |
| Write Email | the Write Email panel | `/ai/drafts` |
| Professional, Friendly, Polite, Concise, Apologetic, Honorific | quick action, `TONE_ADJUST` with that tone | `/ai/transform` |
| AI Assist | the Assist panel | all of the above |

Write Email comes first in fields that look like an e-mail body (as the Email chip did). The quick actions are
`AiQuickAction` on `AiToolbarController.run`; idempotency keys, same-key retries, one request at a time, cancel on field
change and keyboard hide, and never auto-inserting are unchanged. Simplify and the five other tones were reachable only
in Assist or through the tone chip before; they are the same tasks.

**Plan and states.** Tiles read only the cached plan state (`AiAvailability`); a tile the plan excludes carries the lock
(and ", locked" for TalkBack) and still opens to say why (upgrade link), sending nothing. Opening the grid triggers the
same throttled background plan refresh the AI row did (D40); it never reads or sends text. Signed out, update needed and
offline are one line above the tiles with its action (Sign in, Update; offline has none), not locks on every tile;
otherwise a quiet line gives the remaining translation allowance when known (as the row did). No AI tools in fields that
do not allow AI (passwords, incognito, email/URL/number fields): no entry, no tiles.

### 3. The old AI row is retired
`AiToolbarView.actionsRow`, the tone chip and picker (`AiPicker`), the bar's AI close (×) target (`AiEntry`,
`Target.AiClose`) and the row layout in `KeyboardBar` are removed. `AiToolbarView` remains as the quick actions' result
panel above the bar; the AI entry is drawn active while that panel or an AI panel is open. There is one AI UI.

### 4. The text field's action row always fits
`KeyboardTextField` measures its action row against the field's width: labelled pills, then the same with tighter
padding, then 40 dp icon pills (cut, copy, paste, select all; each keeps its name for TalkBack and a tooltip). At 360 dp
the translate box (beside its clear × and Translate button) and the typing strips fit in en/am/ti/om; only a field
narrower than four icons would still scroll (with a fading edge).

### 5. Strings
New: `ai_tile_tone_description` ("Rewrite, tone: %1$s"), `ai_grid_offline`, `ai_grid_quota`, with DRAFT am/ti/om
(ADR 0032). Removed (unused): `top_bar_ai_label`, `top_bar_ai_close`, `ai_grammar`, `ai_rewrite`, `ai_tone_natural`,
`ai_assist_chip`, `ai_email_chip`. Tile labels reuse the Assist action and tone names.

## Consequences
- Every AI feature is visible in one grid, two taps from the keys at most; the row's sideways scroll is gone.
- Users who opened Assist or Email from the tools panel now go through the AI tile (still two taps).
- Tests: `AiBarLabelTest` (the mark drawn, size under font scale, active, locked, TalkBack in four languages),
  `AiToolsGridTest` (opening at the keys' height and Back, tile set, order, email first, no AI in password/incognito,
  locks, signed-out/offline/update/quota line, a tile on the same controller path with fake `AiActions`, Assist actions,
  labels at 360 dp in en/am/ti/om, every theme), `EditorActionRowFitTest` (360 dp, four languages, translate box and
  strip, label → icon fallback), and the updated `ToolsTest`, `KeyboardBarTest`, `BarAccessibilityTest`, `ToolPanelsTest`,
  `AiToolbarControllerTest`. `ToolbarRenderTest` renders the bar (idle, active, locked) and the AI grid (light, dark,
  bordered and gradient themes, signed out, plan locks, am/ti/om at 360 dp) and the action row.
- To verify on a device: the mark's legibility next to the other icons on a real screen at 360 dp and with the largest
  font and display size, TalkBack order in the grid (line, then tiles), the grid's scroll in landscape, the tone results'
  quality per language, and the icon fallback of the action row.

## Open
- The tone tiles' labels are adjectives ("Friendly"); if users read them as states rather than actions, "Make friendly"
  style labels need a second line in Oromo.

## Amendment (2026-12-01): section colours, row-aligned sections, the bare AI Assist tile removed
**Requested by:** product owner.

**Cause.** The grid was 23 same-coloured tiles under three grey headers; the sections read as one long list, and the
last tile, "AI Assist", only opened the Assist panel whose actions (reply, explain, summarise, format) are the grid's
own tiles — a redundant duplicate. The owner asked for a colour scheme per section and the redundant tile gone.

**Decisions.**

1. **Each section has its own colour scheme** (`AiSection` on `AiTool`, `AiSectionColors`): Fix text is blue,
   Understand & reply emerald, Change tone violet (the brand family). A tile's fill is the theme's key colour blended
   toward the section hue (20% on light themes, 34% on dark — a soft tint that keeps every keyboard theme
   recognisable), the glyph and the section header take the saturated hue, in the light or dark variant that reads on
   that tint. `TileGridView` tiles accept an optional `TileColors` (fill, pressed, glyph); null falls back to the
   theme's key colours, so the tools and clipboard panels are unchanged.
2. **Sections never share a row.** `TileGridView` packs rows of four greedily by default; the AI grid overrides the
   packing to break a row at every section boundary, so a coloured tile never sits under another section's header.
   Partial rows keep their remaining slots empty — Ask AI, the fifth understand tile, gets a row of its own (which
   suits the grid's one conversational feature). A Write Email promoted to the front in e-mail bodies leads the fix
   block it precedes (packed with it, in its own section's colour) rather than sitting alone in the first row.
3. **The bare "AI Assist" tile is removed.** Its four actions are grid tiles in their sections; the Assist panel
   itself is unchanged (reply, explain, summarise and format tiles still open it on their action). Ask AI moves from
   the tail into Understand & reply, the section of its conversational purpose. `ToolIcon.ASSIST` remains — it marks
   the Assist panel itself. The tile-order enum order *is* the grid order, so the sections are contiguous runs of it.

**Consequences.** The strings `tool_ai_assist` / `ai_assist_chip_description` lost their last use. `AiToolsGridTest`
gained: one colour scheme per section, three distinct schemes, every tile coloured, Ask AI sharing reply's scheme, the
fill a tint between key and hue, hue variants per theme lightness; the render test draws the coloured grid for the
visual review. Users who opened Assist from the grid now open it on a concrete action — one tap less to a result.

## Amendment (2026-12-08): tiles back to the theme's key colours, the hues only on the headers
**Requested by:** product owner.

**Cause.** Reviewed on a device, the three tinted tile families did not look good: twenty-odd tiles in three tint
families read as noise and no longer like the keyboard's keys, while the grouping they were meant to show is carried
by the section headers alone. The owner asked for the tiles in the default look — the theme's key fill and key-text
glyph, as the tools and clipboard panels — keeping the per-section hues only on the section titles.

**Decisions.**

1. **Tiles carry no section colour scheme.** `GridTile` loses its `TileColors` override and `TileGridView` the fill /
   pressed / glyph plumbing (it had no other user); `AiSectionColors` keeps only the header hues. Row-aligned sections
   and the headers in their hues (blue Fix text, emerald Understand & reply, violet Change tone) are unchanged, so
   the grid's grouping reads exactly as before.

**Consequences.** `AiToolsGridTest` gained: the tiles draw in the theme's key fill whatever their section, the headers
keep their per-section hues in light and dark themes; the render test draws the grid as before for the visual review.
