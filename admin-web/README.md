# admin-web

Next.js admin console, deployed separately behind SSO and IP allow-list. Plan step H3.6.

It talks only to the backend `/admin/v1` API. Every screen is permission-aware: a 403 renders an "access denied" panel, a 401 ends the session.

## Run

```bash
npm install
npm run dev          # http://localhost:3000
npm run build && npm start
```

| Variable | Default | Purpose |
|---|---|---|
| `NEXT_PUBLIC_QAL_API_BASE_URL` | `http://localhost:8081` | Backend base URL (see `infra/scripts/run-backend-dev.sh`). |

The backend must run with `qal.admin.enabled=true` (otherwise every admin operation is 404) and allow this origin through its admin CORS settings.

## Local backend and an admin token

```bash
# 1. Backend on :8081 (JDK 25; starts compose Postgres if needed). Admin API is off unless enabled.
export JAVA_HOME='/c/Program Files/Java/jdk-25.0.5.1' QAL_ADMIN_ENABLED=true
export QAL_ADMIN_CORS_ALLOWED_ORIGINS='http://localhost:3000,http://127.0.0.1:3000'
bash infra/scripts/run-backend-dev.sh

# 2. A dev account (e-mail sign-up needs no verification in the dev profile); the response holds accessToken (15 min).
curl -X POST http://localhost:8081/api/v1/auth/email/register -H 'Content-Type: application/json' \
  -d '{"email":"admin@example.com","password":"a-long-dev-password","ageConfirmed":true}'
# later: POST /api/v1/auth/email/login with {"email","password"} for a fresh token

# 3. Give it a role (checked per request, so the token needs no reissue). SUPER_ADMIN allows everything.
docker compose -f infra/compose/docker-compose.yml exec -T postgres psql -U qal -d qal -c \
  "INSERT INTO user_admin_roles (user_id, admin_role_id) SELECT u.id, r.id FROM users u, admin_roles r
   WHERE u.email_normalized='admin@example.com' AND r.role_code='SUPER_ADMIN' ON CONFLICT DO NOTHING;"
```

Tokens are signed with an ephemeral key in dev, so restarting the backend invalidates them: log in again and paste the new one.

## Sign-in (interim)

Paste an access token for a user that holds an admin role. The token is kept in `sessionStorage` (this tab only) and is never persisted. Workforce SSO with MFA and an IP allow-list replaces this in plan step H3.2.

## Screens

| Route | Area | Backend |
|---|---|---|
| `/` | Overview: KPIs, switch status, recent activity | `/admin/v1/advertising/*`, `/monetization/audit-events` |
| `/advertising` | Master switches, placements, AdMob ad-unit profiles | `/admin/v1/advertising/*` |
| `/rewards` | Reward rules, custom regions, reward transactions | `/admin/v1/advertising/reward-*` |
| `/themes` | Catalogue, manifest editor with live preview, rewarded access | `/admin/v1/themes*` |
| `/packs` | Upload, stage, approve, publish and retire packs; datasets; signing keys | `/admin/v1/language-*`, `/pack-signer`, `/resource-signing-keys` |
| `/billing` | Products and prices, market offerings, provider routes | `/admin/v1/billing/*` |
| `/audit` | Monetisation audit events | `/admin/v1/monetization/audit-events` |

Not built yet (they need backend endpoints first, see the plan): AI operations and kill switches (H3.6e), user lookup (H3.6f), a cross-domain audit viewer (H3.6g).

The backend has no list endpoint for language resources, so `/packs` opens a resource by id and remembers the ones you touched in this tab.

## Structure

```
app/(console)/        one folder per screen; the layout adds auth, toasts and the shell
components/ui.tsx     design-system primitives (Button, Card, Modal, Table, fields, ...)
components/shell.tsx  sidebar, top bar, sign-in gate
lib/api.ts            fetch wrapper, Problem Details to ApiError
lib/auth.tsx          session token store, JWT claims, 401 handling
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
