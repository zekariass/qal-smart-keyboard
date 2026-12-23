# Design tokens — UI/UX redesign 2026-12 (ADR 0053)

Exported from the Figma file `WXPJvV88a38bg16QuL3pKQ` (variables collections "Theme" and "Dimensions", local text
styles). This file is the code-side source of truth for U0.2 (companion app) and U0.4 (keyboard). If Figma changes,
update this file in the same change as the code.

## Colour — Theme collection (Light / Dark)

| Token | Light | Dark | Use |
|---|---|---|---|
| surface/app | #FAFAFC | #111115 | Screen background |
| surface/default | #FFFFFF | #1A1A20 | Cards, sheets, bars |
| surface/raised | #FFFFFF | #222229 | Menus, popups |
| surface/muted | #F4F4F8 | #222229 | Search fields, segmented tracks, meter tracks |
| surface/inverse | #1A1A20 | #F4F4F8 | Snackbars |
| border/subtle | #EBEBF1 | #2C2D37 | Card outlines, dividers |
| border/default | #D4D6E0 | #3B3C48 | Inputs, outlined buttons |
| text/primary | #1A1A20 | #F4F4F8 | |
| text/secondary | #5B5D6D | #9A9CAD | Subtitles |
| text/tertiary | #9A9CAD | #7B7D8E | Section labels, placeholders |
| text/inverse | #FFFFFF | #1A1A20 | |
| text/on-accent | #FFFFFF | #FFFFFF | On accent and AI gradient |
| icon/default | #41424F | #E1E2EA | |
| icon/muted | #7B7D8E | #9A9CAD | |
| accent/default | #6B3FE6 | #7F56F5 | The one accent (primary) |
| accent/pressed | #5A2FCC | #6B3FE6 | |
| accent/soft | #F5F1FF | #2A1A5E | Tonal buttons, selected rows, icon tiles |
| accent/on-soft | #5A2FCC | #D6C7FF | Text/icons on accent/soft |
| ai/start | #7F56F5 | #9C78FF | AI gradient start (AI entry points and AI meters only) |
| ai/end | #E255C4 | #E255C4 | AI gradient end |
| status/success | #1F9D55 | #1F9D55 | |
| status/success-soft | #E8F7EE | #0E3B24 | |
| status/warning | #D98A04 | #D98A04 | |
| status/warning-soft | #FDF4E1 | #47320A | |
| status/danger | #E5484D | #E5484D | |
| status/danger-soft | #FDECEC | #4A1618 | |
| status/info | #3B82F6 | #3B82F6 | |
| status/info-soft | #EAF2FE | #132B52 | |

## Keyboard — Classic Light / Classic Dark

| Token | Classic Light | Classic Dark |
|---|---|---|
| kb/board | #ECEDF2 | #121216 |
| kb/key | #FFFFFF | #2C2D37 |
| kb/key-fn | #D3D5DF | #3E3F4B |
| kb/key-pressed | #D3D5DF | #5B5D6D |
| kb/key-shadow | #B9BBC8 | #08080A |
| kb/text | #1A1A20 | #F4F4F8 |
| kb/hint | #9A9CAD | #80828F |
| kb/popup | #FFFFFF | #3B3C48 |
| accent (enter, active) | #6B3FE6 | #7F56F5 |

## Dimensions (dp)

| Token | Value |
|---|---|
| space | 2, 4, 6, 8, 12, 16, 20, 24, 32, 40 |
| radius/key, radius/sm | 8 |
| radius/md | 12 |
| radius/lg | 16 |
| radius/xl | 24 (cards use 20, sheets 28, phone-frame mockups 32) |
| radius/full | 999 (pills, chips, toggles) |
| kb/key-height | 48 (landscape phone 38, tablet portrait 60) |
| kb/row-gap | 8 |
| kb/key-gap | 6 |
| kb/bar-height | 48 (landscape phone 40) |

## Type (sp; Figma uses Inter, the app uses the system font per ADR 0053 §12)

| Style | Weight | Size | Line height | Letter spacing |
|---|---|---|---|---|
| Display | Bold | 32 | 40 | -2% |
| Headline | Bold | 24 | 32 | -1% |
| Title/L | SemiBold | 20 | 28 | -0.5% |
| Title/M | SemiBold | 17 | 24 | -0.3% |
| Body/L | Regular | 16 | 24 | 0 |
| Body/M | Regular | 14 | 20 | 0 |
| Body/S | Regular | 13 | 18 | 0 |
| Label/L | SemiBold | 15 | 20 | 0 |
| Label/M | Medium | 13 | 16 | 0 |
| Label/S | SemiBold | 11 | 14 | +4% (uppercase section labels) |
| Keyboard/Key | Regular | 22 | 28 | 0 |
| Keyboard/Key small | Medium | 16 | 20 | 0 |
| Keyboard/Hint | Medium | 10 | 12 | 0 |
| Keyboard/Suggestion | Regular | 17 | 24 | 0 |

Material 3 mapping for U0.2: displaySmall=Display, headlineSmall=Headline, titleLarge=Title/L, titleMedium=Title/M,
bodyLarge=Body/L, bodyMedium=Body/M, bodySmall=Body/S, labelLarge=Label/L, labelMedium=Label/M, labelSmall=Label/S.
primary=accent/default, onPrimary=text/on-accent, primaryContainer=accent/soft, onPrimaryContainer=accent/on-soft,
background=surface/app, surface=surface/default, surfaceVariant=surface/muted, outline=border/default,
outlineVariant=border/subtle, onSurface=text/primary, onSurfaceVariant=text/secondary, error=status/danger,
errorContainer=status/danger-soft.
