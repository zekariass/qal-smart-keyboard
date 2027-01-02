# infra/deploy

Production deployment of the Zekey server and admin console on one VPS that also runs other apps, behind a
Cloudflare Tunnel. Technical reference; the step-by-step owner walkthrough is in `docs/Zekey_Launch_Setup_Manual.md`.

## How a version reaches the VPS

1. Push a tag `v*` (or publish a GitHub Release). **Release** (`.github/workflows/release.yml`) builds three images
   and pushes them to GHCR: `ghcr.io/<owner>/<repo>-server|-admin|-tools:<tag>` (plus `sha-<commit>`).
2. Run **Deploy** (`.github/workflows/deploy.yml`, `workflow_dispatch`: `action` = deploy/rollback/status,
   `version`, `restore_backup`). It waits for approval in the `production` environment, then runs
   `ssh zekey@vps "deploy <tag>"`. The key is restricted by `ssh-gate.sh` to deploy / rollback / status.
3. On the VPS, `deploy.sh <tag>` moves the checkout `/opt/zekey/app` to the tag, pulls the images, stops the server,
   takes a backup, starts the new version, waits for health, and puts the old version back if it never gets healthy.

The VPS never compiles. If GitHub or GHCR is down: `deploy.sh --build <tag>` builds the images on the VPS from the
checkout (needs `ZEKEY_ADMIN_*` in the env file, about 2 GB of free memory and some minutes).

## Files

| File | Purpose |
| --- | --- |
| `docker-compose.yml` | Project `zekey`: `postgres` (18, volume `zekey_pgdata`), `server` (:8080), `admin` (:3000), `cloudflared`. No host ports. Networks: `db` (internal, postgres + server), `edge` (cloudflared, server, admin). Memory limits, healthchecks, json-file log rotation. |
| `zekey.env.example` | Every setting, no values. Copied to `/opt/zekey/zekey.env` (zekey, 0600). `CHANGE_ME` = must fill. |
| `docker-compose.local-test.yml` | Local smoke test only: leaves cloudflared out. |
| `lib.sh` | Shared helpers (paths, env parsing, compose wrapper, history, health wait, lock). |
| `install.sh` | Root, once (re-runnable): checks Docker/Compose/git (never installs them), user `zekey` in group docker, folders and permissions, env template, placeholder and key-file checks; prints the cron and `authorized_keys` lines. |
| `deploy.sh [--build] <tag>` | See above. Exit 0 = deployed and healthy. |
| `rollback.sh [--restore-backup \| --keep-schema] [--backup F --key K]` | Back to the previous version in `/opt/zekey/versions`. Stops (exit 3) when the live schema is newer than the old tag's newest migration, unless told what to do; asks on a terminal. |
| `backup.sh [--reason R] [--rollback-point F] [--no-upload]` | `pg_dump -Fc` → `pg_restore --list` check → age (public key) → `/opt/zekey/backups/zekey-<time>-<reason>.dump.age`, keeps `ZEKEY_BACKUP_KEEP` (7) → R2 upload. Exit 2 = written locally, upload failed. |
| `restore.sh [--test] <backup> [--key K]` | `--test`: throwaway container, no network, checks table count, schema version, accounts, failed migrations. Without: replaces database `qal` after typing `RESTORE` (safety backup first). |
| `status.sh` | Version, container health, memory, free disk (warns < 5 GB), newest backup age (warns > 26 h). Exit 1 on a warning. |
| `ssh-gate.sh` | Forced command for the deploy key. |
| `tools/Dockerfile` | age + AWS CLI, so the host needs only Docker. |
| `../../backend/Dockerfile`, `../../admin-web/Dockerfile` | Server (Temurin 25 JRE, uid 10001, heap 70% of the limit) and admin console (Next standalone, user `node`). |

## Layout on the VPS

```
/opt/zekey/            zekey:zekey 0750
  app/                 git checkout (moved to the deployed tag by deploy.sh / rollback.sh; never edit it)
  zekey.env            settings, zekey 0600
  secrets/             root:10001 0750, files 0640; mounted read-only at /run/secrets/zekey in the server
  backups/             zekey 0700: *.dump.age, rollback-point-<tag>.dump (unencrypted, newest only), last-success
  logs/                backup.log, deploy.log
  versions             history, newest last: <time> TAB <tag> TAB <schema> TAB <rollback point>
```

By hand, as `zekey`: `docker compose -p zekey ps|logs -f server|restart server` work by project name. Commands that
need the file (`up`, `config`): `cd /opt/zekey/app/infra/deploy && ZEKEY_VERSION=$(tail -n1 /opt/zekey/versions | cut -f2) docker compose --env-file /opt/zekey/zekey.env up -d`.

## Cloudflare Tunnel and the client's country / address

Remotely managed tunnel (token in `CLOUDFLARE_TUNNEL_TOKEN`). Public hostnames: `api.<domain>` → `http://server:8080`,
`admin.<domain>` → `http://admin:3000`, and the bare `<domain>` → `http://server:8080` for the public pages
`/privacy`, `/terms` and `/delete-account` (Google Play links to them; their text is in
`backend/src/main/resources/public-pages/`, the contact address in `ZEKEY_PUBLIC_CONTACT_EMAIL`). Keep **IP Geolocation** on and the Transform Rule that sets
`X-Qal-Edge-Secret` on `api.<domain>`. Requests then arrive from the cloudflared container, so:

- the server trusts `CF-IPCountry` through `ZEKEY_GEO_EDGE_SECRET` only; `ZEKEY_GEO_TRUSTED_PROXIES` is forced empty
  (a peer-address check cannot work behind the tunnel);
- Tomcat takes the client address from `CF-Connecting-IP` when the peer is a private (Docker) address
  (`SERVER_FORWARD_HEADERS_STRATEGY=native`, `SERVER_TOMCAT_REMOTEIP_REMOTE_IP_HEADER=CF-Connecting-IP`), so
  per-address limits see real clients. Nothing else can reach the server: it publishes no port.

`https://api.<domain>/actuator/health` is public and answers only `{"status":"UP"}` (no details).

## Backups

age encryption to a public key (`ZEKEY_BACKUP_AGE_RECIPIENT`); the private key stays off the VPS, so the VPS cannot
read its own backups. Restoring an `.age` file needs `--key <identity file>` copied in for the occasion. The pre-update
rollback point is kept unencrypted (same data as the live database on the same disk) so a rollback needs no key; only
the newest one is kept. Give the R2 bucket a lifecycle rule (e.g. delete after 35 days).

Nightly (crontab of `zekey`): `30 2 * * * /opt/zekey/app/infra/deploy/backup.sh >> /opt/zekey/logs/backup.log 2>&1`

## Local smoke test

With images tagged locally as `<repo>-server|admin|tools:<tag>` and a filled test env file (dev profile, local KMS):

```bash
export ZEKEY_HOME=/tmp/zekey-test ZEKEY_PROJECT=zekey-localtest ZEKEY_SKIP_GIT=1 \
       ZEKEY_COMPOSE_OVERRIDE=$PWD/infra/deploy/docker-compose.local-test.yml
infra/deploy/deploy.sh v0.0.1-test && infra/deploy/backup.sh --no-upload && infra/deploy/status.sh
```
