# Zekey Password Manager — Complete UI Design Brief

> Purpose: this document describes every screen, flow, state, and piece of copy of the
> Zekey Password Manager / Vault feature as implemented, so an external design AI can
> produce high-fidelity designs without reading the source code.

---

## 1. Product context

- **Host app**: "Zekey Smart Keyboard" — an Android AI keyboard app. The Password Manager
  is a full end-to-end encrypted credential vault embedded in the app.
- **Platform**: Android, Jetpack Compose, Material 3. Phone portrait only.
- **Design language** (see `images/auth-screen.png` for reference):
  - Dark, deep-purple/near-black background with soft violet gradient waves/blobs.
  - Primary brand color is a vivid purple/violet gradient (Material baseline `Purple80 #D0BCFF`,
    light-theme `Purple40 #6650A4`; the marketing surfaces use richer violet gradients).
  - Large white bold headings, gray-violet secondary text.
  - Rounded corner language: cards 16–20 dp radius, buttons 14–18 dp radius (primary CTAs
    are tall ~54 dp, full-width, semi-bold 16 sp labels), text fields 14–16 dp radius.
  - Primary buttons are purple-gradient filled; secondary actions are outlined buttons;
    destructive actions use error red; tertiary actions are text buttons.
  - Benefit/feature icons sit in small rounded squircle tiles.

### Product security story (relevant to visual tone)

- Zero-knowledge / end-to-end encrypted: the master password never leaves the device,
  Zekey servers only ever store ciphertext. Copy throughout the UI reassures the user
  ("End-to-end encrypted" badge text, "Zekey never receives it and cannot reset it").
- The vault is protected by its own **master password** (different from the Zekey account
  password) plus a one-time **recovery key**.
- Unlocking supports device biometrics (fingerprint) via the Android BiometricPrompt.

---

## 2. Entry points & navigation map

### Entry points

1. **Settings home** → row "Zekey Password Manager" with a shield icon.
2. **Deep link** (`AiLink.PASSWORD_MANAGER`) — e.g. from upsell/AI features.
3. **Android Autofill / Credential Manager** — the OS triggers the vault unlock activity
   when the user tries to autofill while the vault is locked.

### Screen flow (state machine)

```
                    ┌────────────────────────────────────────────┐
                    │  entry: has local vault?                   │
                    └───────────────┬────────────────────────────┘
                       no           │             yes
                ┌───────────────────┘              │
                ▼                                  ▼
        ┌──────────────┐   Create Vault   ┌────────────────┐
        │  START (welcome) ──────────────▶ │  SETUP master   │
        │  (gated by sign-in)              │  password       │
        └──────┬───────┘                  └───────┬────────┘
               │ Unlock existing                  │ vault created
               ▼                                  ▼
        ┌──────────────┐                  ┌────────────────┐
        │  UNLOCK       │                  │  RECOVERY KEY   │
        │  (password /  │                  │  (save key)     │
        │  biometric /  │                  └───────┬────────┘
        │  recovery)    │                          │ confirmed
        └──────┬───────┘                          ▼
               │ unlocked                 ┌────────────────┐
               └─────────────────────────▶│  DASHBOARD      │
                                          │  (entry list)   │
                                          └──┬───┬───┬─────┘
                       FAB "Add Password" ───┘   │   └─ top-bar "tune" icon
                       ▼                          │        ▼
              ┌──────────────┐        tap entry   │   ┌──────────────┐
              │  ADD/EDIT     │        ▼          │   │  SECURITY     │
              │  step 1: pick │   ┌──────────────┐│   │  settings     │
              │  website      │   │  DETAIL       ││   └──────────────┘
              │  step 2: form │   │  (view/copy/  ││
              │  (+ generator │   │  edit/delete) ││
              │   dialog)     │   └──────────────┘│
              └──────────────┘                    │
```

**Gating rule:** if the user is not a registered (signed-in) account — or any API call
fails with 401/`GUEST_NOT_ALLOWED` — the START and SETUP screens are replaced by the
**SIGN-IN REQUIRED** screen.

**Back navigation:**
- SETUP → back goes to START.
- DASHBOARD / START / UNLOCK → back exits the password manager entirely.
- All other screens → back goes to DASHBOARD.

**Top app bar (shared across all in-app screens):**
- Back arrow (left).
- Title: "Zekey Password Manager" everywhere except: "Add Password"/"Edit credential" on the
  add/edit screen, "Security" on the security screen.
- On DASHBOARD: a tune/settings icon button (right) → Security screen.
- Whenever the vault is unlocked (except on recovery screen): a "Lock" text button (right)
  which locks the vault and returns to UNLOCK.

**Global overlays:** a thin linear progress bar under the top bar while busy, and an error
banner (error-container red background) below the top bar when an error occurs. Errors:
- "Can't reach the Zekey server. Check your connection and try again." (network)
- "Something went wrong. Please try again." (generic)
- "That master password is incorrect." (wrong master password — crypto failure)

---

## 3. Screen-by-screen specification

### 3.1 SIGN-IN REQUIRED (account gate)

Centered, vertically scrollable column, 24 dp horizontal padding, 14 dp gaps.

Contents top → bottom:
1. **Hero badge** — 88 dp circle, purple→violet linear gradient, white shield icon (44 dp) centered.
2. Title: **"Sign in to protect your passwords"** — headline-small, bold, centered.
3. Body: *"Your vault is encrypted on this phone and backed up to your Zekey account, so you never lose it. Create a free account or sign in first."* — body-large, secondary color, centered.
4. **Steps card** — rounded-20 card with 3 numbered rows:
   - numbered circle (32 dp, primary-container) "1/2/3" + text:
     1. "Create an account or sign in"
     2. "Choose a master password"
     3. "Save your recovery key"
5. Primary CTA: **"Create account or sign in"** → leaves to the app's sign-in flow.
6. Caption: **"End-to-end encrypted"** — small label, secondary color.

### 3.2 START (welcome)

Same centered layout family.

1. Hero badge (shield gradient circle).
2. Title: **"Welcome to Zekey Password Manager"** — headline-small bold, centered.
3. Body: *"Create an encrypted vault protected by its own master password. It is different from your Zekey account password."* — body-large, secondary, centered.
4. Primary CTA: **"Create Vault"** → SETUP.
5. Secondary (outlined) CTA: **"Unlock existing vault"** → UNLOCK.
6. Caption: **"End-to-end encrypted"**.

### 3.3 SETUP — create master password

1. Title: **"Set your master password"** — headline-small bold.
2. Explainer: *"This password encrypts your vault on this device. Zekey never receives it and cannot reset it."* — secondary.
3. Password field **"Master password"** — masked (password visual transformation), single-line.
4. Password field **"Confirm master password"** — masked.
5. Row: live match feedback + visibility toggle:
   - When confirm is non-empty: **"Passwords match"** (green #16A34A) or **"Passwords do not match"** (error red), small text.
   - Text button right: **"Show password" / "Hide password"** toggles masking of both fields.
6. **Strength meter** (always visible):
   - 6 dp rounded linear progress bar. Strength = length/16·0.65 + character-variety/4·0.35.
   - Labels & colors: **Weak** (red, if length < 10 or score < 0.4), **Fair** (amber #F59E0B, < 0.65),
     **Good** (green #22A06B, < 0.85), **Strong** (green #16A34A).
   - Guidance caption left: *"Use at least 10 characters. A long unique passphrase is strongest."*
7. Primary CTA **"Create Vault"** — enabled only when password ≥ 10 chars AND matches confirm.
   On success → RECOVERY KEY screen.

### 3.4 RECOVERY KEY (post-setup, one-time)

1. Title: **"Save your recovery key"**.
2. Explainer: *"This recovery key is the only way to open your vault if you forget the master password. Store it offline."*
3. **Key card** — rounded-20 card on secondary-container background, padding 20:
   - the recovery key in monospace, 18 sp, medium weight;
   - a **"Copy"** text button beneath it (copies to clipboard).
4. Warning in error red: *"If you lose both the master password and this recovery key, the vault cannot be recovered."*
5. Row: switch + label **"I saved the recovery key safely"**.
6. Primary CTA **"Continue"** — enabled only when the switch is on → DASHBOARD.

> Note: this screen also appears after changing the master password (a new recovery key is issued).

### 3.5 UNLOCK

Centered layout, hero badge on top.

1. Hero badge, title **"Unlock vault"**.
2. Default mode:
   - masked field **"Master password"**;
   - primary CTA **"Unlock"** (enabled when non-empty);
   - if biometrics enrolled: secondary outlined button **"Unlock with fingerprint"** → triggers the OS
     BiometricPrompt (title "Unlock Zekey vault", subtitle "Authenticate to decrypt this device's vault key",
     negative "Cancel");
   - text button **"Use recovery key"** → switches to recovery mode.
3. Recovery mode (replaces the default block):
   - plain field **"Recovery key"**;
   - masked field **"New master password"**;
   - primary CTA **"Recover vault"** — enabled when key non-blank and new password ≥ 10 chars.
4. Wrong password surfaces the error banner "That master password is incorrect."
5. If no vault exists server-side (404), flow falls back to START.

### 3.6 DASHBOARD (vault home)

Structure top → bottom (20 dp horizontal padding):

1. **Search field** — rounded-16 outline, placeholder "Search", leading search icon.
   Filters live on website name, username, email (case-insensitive).
2. **Filter row**:
   - FilterChip **"Favourites"** — toggleable, filters to starred entries;
   - FilterChip showing **"N notes"** (count of secure-note entries — display only, not interactive);
   - spacer, then right-aligned count label **"N saved passwords"** (small, secondary).
3. **Entry list** — lazy column, 10 dp gaps, bottom padding 96 (for FAB). Each row is a
   rounded-18 card (surface-container-low), click → DETAIL:
   - **Letter icon**: 44 dp rounded-14 squircle, primary-container background, bold uppercase
     first letter of the website name centered;
   - Title: website name (title-medium, semi-bold);
   - Subtitle: username, else email, else URL — single line, secondary color;
   - trailing **★** in amber #F59E0B if favourite.
4. **Empty state** (no entries): centered hero badge + title **"No passwords yet"** + body
   *"Add your first login. Everything is encrypted on this device before it is stored or synced."* centered, secondary.
5. **FAB** — extended FAB, rounded-18, "+" icon + label **"Add Password"** → ADD flow.

### 3.7 ADD/EDIT — step 1: choose website

Shown only when adding a new login (not editing, no website chosen yet, not custom):

1. Title **"Choose a website"** — title-large bold.
2. Search field (same style as dashboard) — filters catalogue by name/domain.
3. **Catalogue list** — lazy column of rounded-16 cards. Each row:
   - website icon (44 dp rounded-14; fetched from catalogue icon URL, falls back to letter icon);
   - website name (semi-bold) + canonical URL (small, secondary).
   Tap → selects site, advances to step 2 form.
4. Secondary outlined button **"Add custom website"** → step 2 form in custom mode.
5. Text button **"Cancel"**.

The catalogue is server-provided (verified popular websites incl. domains, app package
names, icons) — visual treatment should feel like a trusted directory.

### 3.8 ADD/EDIT — step 2: credential form

Scrollable column of two section cards + actions. Title in top bar is "Add Password" or
"Edit credential" when editing.

**Card 1 — site/identity:**
- Row: label **"Secure note"** + switch. Toggling converts the entry between a login and a secure note.
- If custom website (or editing): fields **"Website name"** and **"Website URL"**;
  inline validation error under URL in red: *"Use a valid HTTPS URL. Unsafe schemes are not allowed."*
- If a catalogue site was picked instead: a line showing `Site name — canonical URL` (semi-bold).

**Card 2 — credentials:**
- For logins:
  - field **"Username"** (single-line),
  - field **"Email"** (single-line),
  - masked field **"Password"**,
  - outlined button **"Generate password"** → opens generator dialog.
- For secure notes: multiline field **"Secure note"** (min 4 lines).
- field **"Notes"** (free text, shown for both kinds).
- Row: **"Favourite"** label + switch.

**Actions:**
- Primary CTA **"Save"** — enabled when (secure note OR password non-empty) AND a site is chosen/valid.
- Text button **"Cancel"**.

Editing pre-fills every field. Saved entries sync encrypted in the background.

### 3.9 PASSWORD GENERATOR (modal dialog)

Rounded-24 alert dialog, title **"Password generator"**:

1. Generated password displayed in monospace inside a rounded-14 secondary-container surface (14 dp padding).
2. Label **"Length: N"** + slider, range **12–64**, default **20**.
3. Row: **"Symbols"** + switch (default on).
4. Row: **"Exclude ambiguous characters"** + switch (default on). Ambiguous = `I O l o 0 1` and `` ` ' " \ < > | ``.
5. Outlined button **"Regenerate"**.
6. Dialog actions: **"Use Password"** (fills the form's password field, closes) / **"Cancel"**.
7. The password regenerates live when any option changes. Uppercase/lowercase/digits are
   always included; the generated secret never leaves the device.

### 3.10 DETAIL — credential view

Scrollable column, 20 dp padding.

1. Header row: letter icon + website name (title-large bold) + URL (body-medium, secondary).
2. Section card with rows (label small secondary over value body-large, **"Copy"** text button at right):
   - **Username** row (if present) — copy to clipboard;
   - **Email** row (if present) — copy;
   - divider, then **Password** row: value masked as `••••••••••••` by default, copy button copies plaintext;
     a **"Reveal password"/"Hide password"** text button toggles visibility;
   - divider + notes text (if present); divider + secure note text (if present).
3. Primary CTA **"Edit"** → edit form.
4. Text button **"Delete"** in error red — deletes immediately (currently no confirmation dialog;
   a confirmation step is a reasonable design improvement to propose).

### 3.11 SECURITY settings

Scrollable column of titled section cards. Section titles render uppercase, small, brand-primary color.

**Section "UNLOCKING":**
- Row: **"Biometric unlock"** + Enable/Disable text button. Enabling triggers the OS BiometricPrompt.
- Caption: *"The vault locks when the app closes. Short inactivity locking is applied in the app shell."*
- Row of filter chips for auto-lock timeout: **"Immediately" (0s), "1 min" (60s, default), "5 min", "15 min"** — single-select.
- Full-width outlined button **"Android autofill settings"** → opens system settings.

**Section "CHANGE MASTER PASSWORD":**
- masked field **"Current master password"**;
- masked field **"New master password"**;
- primary CTA **"Change master password"** — enabled when current non-empty and new ≥ 10 chars.
  Success issues a NEW recovery key → user is routed to the RECOVERY KEY screen again.

**Section "DEVICES":**
- Label **"N authorised devices"**.
- One row per active device: device name (semi-bold) + platform (small, secondary),
  trailing **"Revoke"** text button in error red. (Revoking deauthorises sync on that device.)

**Section "DATA":**
- Full-width outlined button **"Export encrypted vault"** — exports the still-encrypted vault as JSON
  (`zekey-vault-export.json`) through the Android share sheet. Emphasize: export stays encrypted.

**Section "DANGER ZONE":**
- Row: **"I understand this deletes the encrypted vault"** + confirm switch.
- Full-width red filled button **"Delete vault"** — enabled only when the switch is on.
  Deleting returns the user to the START screen.

---

## 4. System-level surfaces (part of the UX, design-optional)

### 4.1 Autofill unlock activity (OS-triggered)

When the user picks Zekey as the autofill provider and the vault is locked, Android shows:

- Title **"Unlock Zekey Password Manager"** (headline-small).
- Body: *"The vault is locked. Unlock it to fill credentials into the requesting app."*
- Masked field **"Master password"**, inline error **"Incorrect master password"** in red.
- Filled button **"Unlock"** (full width).
- Outlined button **"Unlock with biometrics"** (full width, if enrolled).
- Text button **"Cancel"**.
- Success closes the screen; Android then re-issues the fill request.
- BiometricPrompt copy here: title "Unlock Zekey Password Manager", subtitle
  "Authentication is required before filling", negative "Cancel".

### 4.2 Autofill suggestion rows (rendered by Android over other apps)

Simple two-line row: bold title = website name, subtitle = username. When vault is locked
the row reads "Unlock Zekey Password Manager" / "Authentication is required before filling".

---

## 5. Shared components inventory

| Component | Spec |
|---|---|
| HeroBadge | 88 dp circle, primary→tertiary purple gradient, centered white shield icon 44 dp |
| ScreenColumn | centered horizontal layout, scrollable, 24 dp horizontal / 20 dp vertical padding, 14 dp gaps |
| PrimaryButton | filled purple, full width, 54 dp height, rounded-16, semi-bold 16 sp white label |
| SecondaryButton | outlined, full width, 54 dp height, rounded-16, medium 16 sp label |
| SectionCard | rounded-20 card, surface-container-low fill, 18 dp inner padding, 12 dp gaps; optional uppercase small primary-colored section title |
| SecretField | rounded-14 outlined text field, masked input, password keyboard |
| LetterIcon | 44 dp rounded-14 squircle, primary-container fill, bold uppercase first letter |
| ErrorBanner | full-width error-container strip, 20/12 dp padding, error text |
| StrengthMeter | 6 dp rounded linear progress + guidance caption + colored label |
| FilterChip | Material 3 filter chips for favourites/auto-lock options |
| FAB | extended, rounded-18, "+" icon + label, bottom-end |

---

## 6. Data model reference (what a design may surface)

**Vault entry kinds:** `LOGIN` | `SECURE_NOTE`.

**Entry fields:** website name, website URL, username, email, password, notes, secure note,
favourite (bool), timestamps, domains, linked Android apps. The model also carries a
**category** enum — `SOCIAL_MEDIA, EMAIL_AND_ACCOUNTS, SHOPPING, ENTERTAINMENT,
WORK_AND_DEVELOPMENT, OTHER` — which the current UI does **not** expose yet (opportunity
for the redesign: category grouping/filtering).

**Catalogue website:** name, canonical URL, icon URL, domains, category, verified flag.

**Device:** name, platform, status (active/revoked).

---

## 7. States, validation & edge cases checklist for designs

- [ ] Signed-out / guest user gate (sign-in required)
- [ ] First-run (no vault): welcome → setup → recovery key → empty dashboard
- [ ] Returning user: unlock (password / biometric / recovery-key mode)
- [ ] Wrong master password error
- [ ] Offline/network error banner
- [ ] Busy/loading progress indicator
- [ ] Password strength: empty / weak / fair / good / strong + match-mismatch feedback
- [ ] Empty dashboard vs populated list; search with no results
- [ ] Favourites filter active
- [ ] Add flow: catalogue picker vs custom website; invalid (non-HTTPS) URL error
- [ ] Login form vs secure-note form (kind toggle)
- [ ] Password generator dialog with live regeneration
- [ ] Detail view: masked vs revealed password
- [ ] Security: biometric on/off, auto-lock selection, device list (multi-device),
      change-password re-issue of recovery key, delete-vault armed/disarmed
- [ ] Locked state after auto-lock timeout (immediately / 1 / 5 / 15 min)
- [ ] Autofill unlock sheet (system context)

---

## 8. Copy deck (verbatim English strings)

```
pm_title:                 Zekey Password Manager
pm_signin_required_title: Sign in to protect your passwords
pm_signin_required_body:  Your vault is encrypted on this phone and backed up to your Zekey
                          account, so you never lose it. Create a free account or sign in first.
pm_signin_step1/2/3:      Create an account or sign in / Choose a master password / Save your recovery key
pm_signin_cta:            Create account or sign in
pm_welcome:               Welcome to Zekey Password Manager
pm_start_body:            Create an encrypted vault protected by its own master password.
                          It is different from your Zekey account password.
pm_create_vault:          Create Vault
pm_unlock_existing:       Unlock existing vault
pm_setup_title:           Set your master password
pm_setup_explain:         This password encrypts your vault on this device. Zekey never receives
                          it and cannot reset it.
pm_master_password:       Master password
pm_confirm_password:      Confirm master password
pm_show/hide_password:    Show password / Hide password
pm_passwords_match/differ:Passwords match / Passwords do not match
pm_strength_weak..strong: Weak / Fair / Good / Strong
pm_strength_guidance:     Use at least 10 characters. A long unique passphrase is strongest.
pm_recovery_title:        Save your recovery key
pm_recovery_explain:      This recovery key is the only way to open your vault if you forget the
                          master password. Store it offline.
pm_recovery_loss_warning: If you lose both the master password and this recovery key, the vault
                          cannot be recovered.
pm_recovery_confirmed:    I saved the recovery key safely
pm_continue:              Continue
pm_unlock_title:          Unlock vault
pm_unlock:                Unlock
pm_unlock_biometric:      Unlock with fingerprint
pm_use_recovery_key:      Use recovery key
pm_recovery_key:          Recovery key
pm_new_master_password:   New master password
pm_recover_vault:         Recover vault
pm_search:                Search
pm_favourites:            Favourites
pm_notes_count:           %d notes
pm_saved_count:           %d saved passwords
pm_empty_title:           No passwords yet
pm_empty_body:            Add your first login. Everything is encrypted on this device before it
                          is stored or synced.
pm_add_password:          Add Password
pm_choose_website:        Choose a website
pm_add_custom_website:    Add custom website
pm_custom_website:        Custom website
pm_secure_note:           Secure note
pm_edit_credential:       Edit credential
pm_website_name:          Website name
pm_website_url:           Website URL
pm_url_https_required:    Use a valid HTTPS URL. Unsafe schemes are not allowed.
pm_username:              Username
pm_email:                 Email
pm_password:              Password
pm_generate_password:     Generate password
pm_notes:                 Notes
pm_favourite:             Favourite
pm_save:                  Save
pm_cancel:                Cancel
pm_copy:                  Copy
pm_reveal_password:       Reveal password
pm_edit:                  Edit
pm_delete:                Delete
pm_generator_title:       Password generator
pm_length:                Length: %d
pm_symbols:               Symbols
pm_exclude_ambiguous:     Exclude ambiguous characters
pm_regenerate:            Regenerate
pm_use_password:          Use Password
pm_security:              Security
pm_section_unlock:        Unlocking
pm_section_devices:       Devices
pm_section_data:          Data
pm_section_danger:        Danger zone
pm_biometric_unlock:      Biometric unlock
pm_enable/disable:        Enable / Disable
pm_autolock_explain:      The vault locks when the app closes. Short inactivity locking is applied
                          in the app shell.
pm_autolock_*:            Immediately / 1 min / 5 min / 15 min
pm_autofill_settings:     Android autofill settings
pm_current_password:      Current master password
pm_change_master_password:Change master password
pm_device_count:          %d authorised devices
pm_revoke:                Revoke
pm_export_vault:          Export encrypted vault
pm_export_title:          Zekey encrypted vault export
pm_delete_vault_confirm:  I understand this deletes the encrypted vault
pm_delete_vault:          Delete vault
pm_lock:                  Lock
pm_back:                  Back
pm_e2e_badge:             End-to-end encrypted
pm_err_network:           Can't reach the Zekey server. Check your connection and try again.
pm_err_generic:           Something went wrong. Please try again.
pm_err_wrong_password:    That master password is incorrect.
biometric prompt:         "Unlock Zekey vault" / "Authenticate to decrypt this device's vault key"
autofill unlock:          "Unlock Zekey Password Manager" /
                          "The vault is locked. Unlock it to fill credentials into the requesting app." /
                          "Authentication is required before filling" /
                          "Incorrect master password" / "Unlock with biometrics"
```
