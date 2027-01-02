# admin-web

Next.js admin console, deployed separately. Admins sign in with Google and a code e-mailed to a second address. Plan step H3.6.

It talks only to the backend `/admin/v1` API. Every screen is permission-aware: a 403 renders an "access denied" panel, a 401 ends the session.

## Run

```bash
npm install
npm run dev          # http://localhost:3000
npm run build && npm start
```

| Variable | Default | Purpose |
|---|---|---|
| `NEXT_PUBLIC_ZEKEY_API_BASE_URL` | `http://localhost:8081` | Backend base URL (see `infra/scripts/run-backend-dev.sh`). |
| `NEXT_PUBLIC_GOOGLE_CLIENT_ID` | (none) | The **web** OAuth client id from Google Cloud, the same one the app uses (it is also in the backend's `ZEKEY_GOOGLE_CLIENT_IDS`). Without it the sign-in screen says so. |

Both are read when the console is built (`npm run build`) or started in dev mode, so set them first, for example in `.env.local` (not committed).

The backend must run with `qal.admin.enabled=true` (otherwise every admin operation is 404) and allow this origin through its admin CORS settings.

## Sign-in

1. **Sign in with Google.** Use the Google account that holds your admin role. The console passes a fresh random nonce to Google; the backend checks the ID token (our client id, the nonce, a verified e-mail) and that the account is a Zekey user with an admin role.
2. **Enter the 6-digit code** e-mailed to your second ("code") address, shown masked (`s*****@example.com`). It works for 10 minutes and allows 5 tries. "Send a new code" is available after 60 seconds; after 5 wrong tries or expiry, sign in with Google again.

The session is kept in `sessionStorage` (this tab only), renews itself about a minute before the access token runs out, and **Sign out** revokes it on the server. Admin permissions are still checked on every call.

### One-time setup

- **Google Cloud console** → APIs & Services → Credentials → the web OAuth client → **Authorized JavaScript origins**: add the console's address, e.g. `https://admin.example.com`, and `http://localhost:3000` for local use. No redirect URI is needed (the button uses a popup).
- **Backend settings:** `ZEKEY_ADMIN_ENABLED=true`; `ZEKEY_ADMIN_CORS_ALLOWED_ORIGINS=https://admin.example.com` (exact origins, comma separated); `ZEKEY_GOOGLE_CLIENT_IDS` including the web client id; `ZEKEY_ADMIN_CODE_EMAILS=you@example.com=you.codes@example.com` (your Google address = where codes go; comma separate more admins); a working e-mail provider (`ZEKEY_EMAIL_PROVIDER=zeptomail` and its settings).
- **Console settings:** `NEXT_PUBLIC_ZEKEY_API_BASE_URL=https://api.example.com`, `NEXT_PUBLIC_GOOGLE_CLIENT_ID=<web client id>`.
- **First admin:** sign in once in the app with Google, then grant the role (see "Local backend" step 3; for a Google account match on `user_auth_identities.provider_email`, as in the backend README "Admin console sign-in").

### Security headers

`next.config.ts` sends a Content-Security-Policy (this origin, the API, and Google's `https://accounts.google.com/gsi/` for the sign-in button), `frame-ancestors 'none'` and `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin` and `Cross-Origin-Opener-Policy: same-origin-allow-popups` (the Google popup reports back to the page). The API origin in the CSP comes from `NEXT_PUBLIC_ZEKEY_API_BASE_URL` at build time.

## Local backend and sign-in

```bash
# 1. Backend on :8081 (JDK 25; starts compose Postgres if needed). Admin API is off unless enabled.
#    The dev profile captures e-mail instead of sending it: codes appear at /dev/email/last.
export JAVA_HOME='/c/Program Files/Java/jdk-25.0.5.1' ZEKEY_ADMIN_ENABLED=true
export ZEKEY_ADMIN_CORS_ALLOWED_ORIGINS='http://localhost:3000,http://127.0.0.1:3000'
export ZEKEY_GOOGLE_CLIENT_IDS='<web client id>.apps.googleusercontent.com'
export ZEKEY_ADMIN_CODE_EMAILS='you@example.com=you.codes@example.com'
bash infra/scripts/run-backend-dev.sh

# 2. Console on :3000 with the same web client id (http://localhost:3000 must be an authorised JavaScript origin).
cd admin-web && NEXT_PUBLIC_GOOGLE_CLIENT_ID='<web client id>.apps.googleusercontent.com' npm run dev

# 3. Once: sign in with that Google account in the app (or POST /api/v1/auth/oauth/GOOGLE), then give it a role
#    (checked per request, so no new sign-in is needed). SUPER_ADMIN allows everything.
docker compose -f infra/compose/docker-compose.yml exec -T postgres psql -U qal -d qal -c \
  "INSERT INTO user_admin_roles (user_id, admin_role_id) SELECT i.user_id, r.id FROM user_auth_identities i, admin_roles r
   WHERE i.identity_provider='GOOGLE' AND lower(i.provider_email)='you@example.com' AND r.role_code='SUPER_ADMIN'
   ON CONFLICT DO NOTHING;"

# 4. Click "Sign in with Google", then read the code from the capture endpoint (loopback only):
curl 'http://localhost:8081/dev/email/last?to=you.codes%40example.com'   # the "code" member
```

**Without Google (development builds only):** `npm run dev` also shows "Development: paste an access token". Get a token from an e-mail account (`POST /api/v1/auth/email/register` with `{"email","password","ageConfirmed":true}`; the dev profile skips e-mail verification), grant it a role with `WHERE u.email_normalized='admin@example.com'` on `users u`, and paste `accessToken`. It is not renewed (about 15 minutes). Production builds (`npm run build`) never show this box.

Tokens are signed with an ephemeral key in dev, so restarting the backend ends every session: sign in again.

## Screens

| Route | Area | Backend |
|---|---|---|
| `/` | Overview: KPIs, switch status, recent activity | `/admin/v1/advertising/*`, `/monetization/audit-events` |
| `/advertising` | Master switches, placements, AdMob ad-unit profiles | `/admin/v1/advertising/*` |
| `/rewards` | Reward rules, custom regions, reward transactions | `/admin/v1/advertising/reward-*` |
| `/themes` | Catalogue, manifest editor with live preview, rewarded access | `/admin/v1/themes*` |
| `/packs` | Upload, stage, approve, publish and retire packs; datasets; signing keys | `/admin/v1/language-*`, `/pack-signer`, `/resource-signing-keys` |
| `/billing` | Products and prices, market offerings, provider routes | `/admin/v1/billing/*` |
| `/guest-trial` | Free AI credits for guests and their daily pool | `/admin/v1/guest-trial/settings` |
| `/password-vault` | How many passwords an account without Premium can save | `/admin/v1/password-manager/settings` |
| `/users` | Find an account, see its plan, give or remove Premium by hand | `/admin/v1/users/*` |
| `/audit` | Monetisation audit events | `/admin/v1/monetization/audit-events` |

Not built yet (they need backend endpoints first, see the plan): AI operations and kill switches (H3.6e), a cross-domain audit viewer (H3.6g).

The backend has no list endpoint for language resources, so `/packs` opens a resource by id and remembers the ones you touched in this tab.

## Structure

```
app/(console)/        one folder per screen; the layout adds auth, toasts and the shell
components/ui.tsx     design-system primitives (Button, Card, Modal, Table, fields, ...)
components/shell.tsx  sidebar, top bar, sign-in gate
lib/api.ts            fetch wrapper, Problem Details to ApiError
lib/auth.tsx          session store (sessionStorage), silent renewal, sign-out, 401 handling
components/login.tsx  Google button (Google Identity Services) and the e-mailed code step
lib/hooks.ts          useQuery (GET) and useAction (mutation + toast)
lib/nav.ts            navigation model
app/globals.css       design tokens (light and dark) and Tailwind theme
```

To add a screen: create `app/(console)/<name>/page.tsx`, add it to `lib/nav.ts`, load data with `useQuery`, wrap it in `<Async>`, and save with `useAction().run(...)`.

## Conventions

- Colours come from the CSS variables in `globals.css`; use the semantic classes (`bg-surface`, `text-muted`, `border-line`, `bg-brand`) rather than raw palette colours so light and dark both work.
- Every feature explains itself to a new admin: pass `help="…"` to `PageHeader`, `CardHeader`, `Stat`, the field components, `SwitchRow` and `Table` head cells — an `(i)` tooltip appears automatically (`InfoTip` in `components/ui.tsx` for one-off spots). Write for a newcomer: what it is, what it affects, what breaks if it is wrong.
- Mutating calls must go through `useAction` so failures surface as toasts with the server's problem detail.
- Never render or log user content; the console handles configuration and metadata only (rule N2).
- This is not the Next.js you may know. Read the relevant guide in `node_modules/next/dist/docs/` before changing routing, caching or layouts (see `AGENTS.md`).
