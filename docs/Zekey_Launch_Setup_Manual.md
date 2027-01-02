# Zekey launch setup manual

As of 2026-12-31.

## How to use this manual

This manual lists every outside account and setting Zekey needs before real users, in the order to set them up. Each section names the account to open, what to copy from it, and the server or app setting that value goes into.

Set things up in this order. Later steps need values from earlier ones.

1. Domain and Cloudflare. The domain comes first, because email, payment callbacks and the app all point at it.
2. The server on your VPS ("Deploying the server on your VPS").
3. Email codes (ZeptoMail) and SMS codes.
4. Google sign-in and the Google Play Console.
5. Payments: RevenueCat and Play billing for most countries, ArifPay and Chapa for Ethiopia.
6. Rewarded ads (AdMob) and crash reports (Sentry).
7. A full test on your phone, then the launch checklist.

What you need before you start:

- The domain `zekeysmartkeyboard.com` (bought).
- Your OVHcloud VPS with Docker, about 2.5 GB of free memory and 10 GB of free disk. Zekey runs next to your other app without touching it.
- A GitHub account (you have one): GitHub builds each new version and deploys it when you press a button.
- Cloudflare R2 (or other S3-compatible storage) for language packs, data exports and database backups.
- A Google account for the Play Console ($25 one-time fee) and Google Cloud.
- A business or personal account with each payment provider you will use.

### The secrets rule

A secret is any key, token or password that lets someone act as Zekey. Secrets go only into the server's environment variables or a secrets manager. They never go into the git repository, a chat, a screenshot or this document. On your own computer they live only in `infra/scripts/.dev-secrets.env`, which git ignores. Key files, such as a Google service-account JSON, stay outside the repository; only their path goes into a setting.

Some values are public and safe to put in the app: the Google web client id, the RevenueCat `goog_` key, the AdMob app id and the Sentry DSN. They still differ per environment, so they go in `android/local.properties`, never in git.

## How Zekey is built

A short map of the pieces, so the rest of this manual makes sense.

```
Phone: Zekey keyboard + Zekey app
   │  HTTPS
   ▼
Cloudflare: api.zekeysmartkeyboard.com, admin.zekeysmartkeyboard.com
   │  tunnel
   ▼
Your VPS, Docker project "zekey":
   cloudflared ─► server (Java 25) ─► PostgreSQL 18
   cloudflared ─► admin console (Next.js)
```

The server also calls: Google Cloud KMS (the master key), ZeptoMail (email codes), SMS Ethiopia, OpenAI and Google Translate (AI), RevenueCat, ArifPay and Chapa (payments), Cloudflare R2 (packs, exports, backups) and Sentry (crash reports).

- **The keyboard** does all typing on the phone, with its word lists built in. It works with no internet. It never talks to the server itself; the app does that for it.
- **The app** (the companion app) holds settings, the account, themes, the password vault and the AI tools. It talks to the server for sign-in, AI, sync, payments and downloads.
- **The server** is one Java program. It holds accounts, plans and credits, runs the AI requests, checks purchases and keeps each user's synced data locked with their own key. That key is locked by the master key in Google Cloud KMS.
- **The database** (PostgreSQL) holds everything the server stores. The server creates and updates its tables itself when it starts.
- **The admin console** is a website for you only, at `admin.zekeysmartkeyboard.com`: prices, themes, ads, language packs, guest trial numbers.
- **Cloudflare** is the front door. Phones reach `api.zekeysmartkeyboard.com`, Cloudflare passes the request through the tunnel to the server, and adds the country the phone is in (that picks the payment method).
- **GitHub** holds the code, tests every change, builds each release into ready-to-run images, and deploys them to the VPS when you press Deploy.

The design in full detail is in `docs/Ethiopian_AI_Keyboard_System_Design_v2_0.md`; you do not need it to run Zekey.

## Domain and Cloudflare

Cloudflare sits in front of the server and tells it which country each request comes from. The server uses that country to pick the payment method: ArifPay or Chapa in Ethiopia, Play billing through RevenueCat everywhere else. Without Cloudflare, every user is treated as "global" and Ethiopian payments never show. The free plan is enough.

The request path is: phone → Cloudflare (adds the `CF-IPCountry` header and a secret header) → the tunnel → your server. The server trusts the country header only when the secret header matches, so nobody can fake their country by sending the header themselves.

### Steps

1. Create a free account at cloudflare.com and add your domain.
2. At your domain registrar, replace the nameservers with the two Cloudflare gives you. This can take up to 24 hours.
3. You do not add an address for `api`, `admin` or the bare domain by hand: the tunnel does it in "Deploying the server on your VPS", step 1. You also need no certificate on the server; Cloudflare handles HTTPS.
4. In **SSL/TLS → Overview**, choose **Full (strict)**.
5. In **Network**, turn **IP Geolocation** on. This adds `CF-IPCountry` to every request.
6. Make the edge secret: a random string of at least 24 characters, for example from `openssl rand -base64 32`. Keep it with your other secrets.
7. In **Rules → Transform Rules → Modify Request Header**, create a rule for all requests to `api.zekeysmartkeyboard.com`: **Set static** header `X-Qal-Edge-Secret` to the edge secret.
8. Nothing to open on the VPS firewall. The tunnel connects out to Cloudflare, so Zekey needs no open port, and nobody can reach it except through Cloudflare.

### Server settings

| Setting | Value |
| --- | --- |
| `ZEKEY_GEO_EDGE_SECRET` | the edge secret from step 6 (at least 24 characters in production) |
| `ZEKEY_GEO_TRUSTED_PROXIES` | leave empty: through the tunnel, requests come from the tunnel container, not from Cloudflare's addresses, so the edge secret is the check |
| `ZEKEY_PUBLIC_BASE_URL` | `https://api.zekeysmartkeyboard.com`, used for payment callback addresses |
| `ZEKEY_PUBLIC_CONTACT_EMAIL` | a public address for privacy questions, for example `privacy@zekeysmartkeyboard.com`; shown on the home, privacy, terms and account deletion pages |
| `ZEKEY_BILLING_MIN_COUNTRY_CONFIDENCE` | leave at the default `MEDIUM` |

The app also sends the phone's network and SIM country as hints. Hints alone never unlock a country. The server keeps the IP address only with sign-in codes (deleted 24 hours after the code expires) and sign-in sessions (deleted 30 days after the session ends), for security.

## Server hosting and settings

The server is one Java 25 application (Spring Boot) with a PostgreSQL database and S3-compatible file storage. It does not use Redis. It runs with the `prod` profile (`SPRING_PROFILES_ACTIVE=prod`). Under `prod` it refuses to start when a required setting is missing, or when a test-only option is on.

All the settings below go into one file on the VPS, `/opt/zekey/zekey.env`, and key files go into `/opt/zekey/secrets/`. "Deploying the server on your VPS" shows where each goes.

### The key vault (Google Cloud KMS)

**What it is, in plain words.** The server locks each user's stored data (for example the password vault and backups) with one master key. On your computer that master key sits in a plain file next to the data. That is fine for testing. On a real server, anyone who copied the server's disk would get the key and the data together. So the server refuses to start for real users while the master key is a plain file.

The safe way is a cloud "key vault" (KMS, key management service). The vault keeps the master key and never gives it out. The server can only ask it "lock this" or "unlock this". A stolen copy of the server's disk is then useless without access to the vault.

**Why Google Cloud.** Google Cloud KMS was chosen on 2026-12-30 over AWS KMS, because Zekey already needs a Google Cloud project for Google sign-in and the Play phone check. AWS would only make sense if the server ran on Amazon.

**What it costs.** It is not free, but it is small. Google's listed prices, effective 17 March 2025 ([Cloud KMS pricing](https://cloud.google.com/kms/pricing)):

| What | Price |
| --- | --- |
| One master key (software protection, the normal kind) | about $0.06 a month |
| Lock or unlock requests | $0.03 per 10,000 |
| Managing and rotating the key | free |
| HSM key (hardware protection, not needed for Zekey) | about $1 a month per key, and its requests cost more |

Zekey needs one master key. The server asks the vault to unlock a user's key at most about once every 5 minutes while that user is active, and keeps it in memory in between. A rough estimate (not a Google figure):

| Daily active users | Estimated cost |
| --- | --- |
| A few thousand (launch) | under $1 a month |
| About 10,000 | about $2–5 a month |

The free allowance (100 keys and 10,000 requests a month) covers only keys made with Google's "Autokey" feature, so expect a small bill. Check the pricing page again before launch, as prices can change.

**What you set up.** Use the Google Cloud project from the Play Console section. In the commands, replace `PROJECT_ID` with your project id and `LOCATION` with the region the server runs in, for example `europe-west1`. The region cannot be changed later.

1. Turn on billing for the project, then the KMS service: `gcloud services enable cloudkms.googleapis.com --project PROJECT_ID`.
2. Create the key ring. A key ring can never be deleted or renamed, so name it carefully: `gcloud kms keyrings create zekey --location LOCATION --project PROJECT_ID`.
3. Create the master key, with automatic rotation every 90 days: `gcloud kms keys create user-dek --keyring zekey --location LOCATION --project PROJECT_ID --purpose encryption --protection-level software --rotation-period 90d --next-rotation-time 2027-04-01T00:00:00Z`. In the console this is "Symmetric encrypt/decrypt", protection "Software".
4. Create a service account just for the server: `gcloud iam service-accounts create zekey-backend --project PROJECT_ID --display-name "Zekey backend"`.
5. Allow it to use this one key, and nothing else: `gcloud kms keys add-iam-policy-binding user-dek --keyring zekey --location LOCATION --project PROJECT_ID --member serviceAccount:zekey-backend@PROJECT_ID.iam.gserviceaccount.com --role roles/cloudkms.cryptoKeyEncrypterDecrypter`.
6. Give the server its identity, in one of two ways:
    - **Server on Google Cloud Run or Compute Engine (preferred, no key file):** run the server as `zekey-backend@PROJECT_ID.iam.gserviceaccount.com` and set `ZEKEY_CLOUD_KMS_USE_METADATA_SERVER=true`. On Compute Engine the VM also needs the `cloud-platform` access scope.
    - **Server anywhere else (your VPS):** make a key file: `gcloud iam service-accounts keys create /secure/path/zekey-kms-sa.json --iam-account zekey-backend@PROJECT_ID.iam.gserviceaccount.com`. Keep it outside the repository, readable only by the server's user, and set `ZEKEY_CLOUD_KMS_CREDENTIALS_FILE` to its path. On your VPS: copy it to `/opt/zekey/secrets/zekey-kms-sa.json` and set the path as the server sees it, `/run/secrets/zekey/zekey-kms-sa.json`.
7. Print the full key name for the setting below: `gcloud kms keys describe user-dek --keyring zekey --location LOCATION --project PROJECT_ID --format='value(name)'`.

| Setting | Value |
| --- | --- |
| `ZEKEY_KMS_PROVIDER` | `cloud` |
| `ZEKEY_CLOUD_KMS_KEY_NAME` | the name from step 7: `projects/PROJECT_ID/locations/LOCATION/keyRings/zekey/cryptoKeys/user-dek`, without a `/cryptoKeyVersions/...` ending |
| `ZEKEY_CLOUD_KMS_USE_METADATA_SERVER` or `ZEKEY_CLOUD_KMS_CREDENTIALS_FILE` | exactly one of the two, from step 6 |
| `ZEKEY_CLOUD_KMS_CONNECT_TIMEOUT`, `ZEKEY_CLOUD_KMS_READ_TIMEOUT` | optional; defaults 2s and 5s |

The server checks these at startup and stops with a message naming the wrong setting.

> ⚠️ Three rules for the key:
> - **Never disable or destroy an old key version until the re-wrap job says it is free** (next section). Data locked under a destroyed version can never be read again. Keeping old versions is cheap: about $0.06 a month each (about $0.25 a month after a year of 90-day rotation).
> - **Start production on a fresh database.** Data locked with the test key on your computer cannot be opened by the cloud key.
> - **Test once on a staging server first.** The code was tested against a stand-in for Google, not the real service. Start the server and sign up one user before launch.

### After a key rotation: the re-wrap job

**What it is, in plain words.** Every 90 days Google makes a new *version* of the master key and uses it from then on. Each user's own key is still locked with the version that was current when that user joined. So the old versions stay needed, and you must keep them. The re-wrap job fixes that: it unlocks each user's key and locks it again with the newest version. The users' data itself is not touched, and nobody notices anything; the server keeps running normally while the job works.

**It is on by default.** Nothing to set: the job runs every night at 03:30 UTC (change the time with `ZEKEY_KMS_REWRAP_CRON`, or turn it off with `ZEKEY_KMS_REWRAP_ENABLED=false`). On a night with nothing to do it costs one request to Google. After Google rotates the key, the next night's run moves every user key to the new version: about three requests per user key, so about $0.01 for every 1,000 users. Leave it on. Even with it off, you (as SUPER_ADMIN) can start one run by hand: `POST /admin/v1/data-keys/rewrap` on the server API.

**How to see that it finished.** Either of these:
- In the server log, look for the line that starts with `KEK re-wrap finished`. It ends with `0 data key(s) still on other key versions` when everything is moved. If it says `N failed`, some keys could not be moved; they are tried again the next night. If failures repeat, look at the lines just above it (they start with `KEK re-wrap of data key row`) and ask a developer.
- On the server API, `GET /admin/v1/data-keys/wrapping` (SUPER_ADMIN) shows how many user keys sit on each key version. Look for `"rowsOnOtherVersions": 0` and `"running": false`.

**When an old version may be turned off.** Only after a run reported **0** keys left on other versions, as above:
1. **Disable** the old version first, never destroy it straight away: in the Google Cloud console, Security → Key Management → key ring `zekey` → key `user-dek` → the old version → Disable. Or: `gcloud kms keys versions disable VERSION_NUMBER --key user-dek --keyring zekey --location LOCATION --project PROJECT_ID`. Disabling can be undone at any time (Enable).
2. Watch the app for a few days. If anything goes wrong, enable the version again.
3. **Destroy** it only much later: not before every database backup made before that re-wrap run has been deleted. Those old backups still hold user keys locked with the old version; once it is destroyed they can never be read. (That is also what makes deleted accounts truly gone from old backups.) Google waits a set time before it really destroys a version (30 days by default), and you can cancel during that time.

Never disable or destroy the version marked **Primary** in the console, and never the version the job reports as `primaryKeyVersion`.

### What to run

Everything runs on your VPS in Docker, as one project named `zekey`, separate from your other app:

- **server**: the Java server.
- **postgres**: its own PostgreSQL 18 database, with its data in a Docker volume. Not shared with your other app, and not open to the internet.
- **admin**: the admin console, at `admin.zekeysmartkeyboard.com`.
- **cloudflared**: the Cloudflare Tunnel that brings requests in.

Each has a memory limit, so Zekey can never take memory your other app needs. File storage stays outside the VPS: two Cloudflare R2 buckets (language packs, data exports) and a third for database backups.

### Keys to generate once

Make each with the command shown, store it in your secrets manager, and never change it without a planned rotation.

| Setting | What it is | How to make it |
| --- | --- | --- |
| `ZEKEY_JWT_PRIVATE_KEY`, `ZEKEY_JWT_PUBLIC_KEY`, `ZEKEY_JWT_KEY_ID` | signs sign-in tokens (P-256) | `openssl ecparam -name prime256v1 -genkey -noout \| openssl pkcs8 -topk8 -nocrypt -out jwt-private.pem`, then `openssl ec -in jwt-private.pem -pubout -out jwt-public.pem` |
| `ZEKEY_ENTITLEMENT_TOKEN_PRIVATE_KEY`, `ZEKEY_ENTITLEMENT_TOKEN_PUBLIC_KEY` | signs plan entitlements (Ed25519); the public key is also built into the app | `openssl genpkey -algorithm ed25519 -out ent-private.pem`, then `openssl pkey -in ent-private.pem -pubout -out ent-public.pem` |
| `ZEKEY_OTP_SECRET_KEY` | protects SMS and email codes | `openssl rand -base64 32` |
| `ZEKEY_PACK_SIGNING_KEY_ID`, `ZEKEY_PACK_SIGNING_PRIVATE_KEY` | signs language packs (Ed25519 seed) | 32 random bytes, base64 |

The app pins the entitlement public key at build time: put the server's `/.well-known/jwks.json` content in a file and point `qal.entitlementJwksFile` at it. Without it the app never unlocks a paid plan offline.

### All server settings by area

| Area | Settings |
| --- | --- |
| Database | `DB_URL`, `DB_USER`, `DB_PASSWORD` |
| Encryption | `ZEKEY_KMS_PROVIDER`, `ZEKEY_CLOUD_KMS_KEY_NAME`, `ZEKEY_CLOUD_KMS_USE_METADATA_SERVER` or `ZEKEY_CLOUD_KMS_CREDENTIALS_FILE`, optional `ZEKEY_KMS_REWRAP_CRON` / `ZEKEY_KMS_REWRAP_ENABLED` (re-wrap job, on by default) |
| Sign-in | `ZEKEY_JWT_*`, `ZEKEY_OTP_SECRET_KEY`, `ZEKEY_GOOGLE_CLIENT_IDS` |
| Email | `ZEKEY_EMAIL_PROVIDER`, `ZEKEY_ZEPTOMAIL_TOKEN`, `ZEKEY_EMAIL_FROM_ADDRESS`, `ZEKEY_EMAIL_FROM_NAME`, `ZEKEY_ZEPTOMAIL_BASE_URL`, `ZEKEY_EMAIL_VERIFICATION_REQUIRED` |
| SMS | `ZEKEY_SMS_PROVIDER`, `ZEKEY_SMS_ETHIOPIA_API_KEY` |
| Guest trial | `ZEKEY_PLAY_INTEGRITY_ENABLED`, `ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE`, `ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS` |
| Guest cleanup | `ZEKEY_RETENTION_INACTIVE_GUESTS_ENABLED` (default `true`; `false` keeps every guest), `ZEKEY_RETENTION_PERIODS_INACTIVE_GUEST_ACCOUNTS` (default `90d`) |
| Public pages | `ZEKEY_PUBLIC_CONTACT_EMAIL` |
| AI | `ZEKEY_OPENAI_API_KEY`, `ZEKEY_OPENAI_MODEL`, `ZEKEY_OPENAI_REASONING_EFFORT`, `ZEKEY_GOOGLE_TRANSLATE_API_KEY` |
| Country | `ZEKEY_GEO_EDGE_SECRET`, `ZEKEY_GEO_TRUSTED_PROXIES` |
| Payments | `ZEKEY_BILLING_ENVIRONMENT`, `ZEKEY_PUBLIC_BASE_URL`, `ARIFPAY_SECRET_KEY`, `ZEKEY_ARIFPAY_WEBHOOK_SECRET`, `ZEKEY_ARIFPAY_ENVIRONMENT`, `CHAPA_SECRET_KEY`, `CHAPA_WEBHOOK_SECRET`, `ZEKEY_CHAPA_ENVIRONMENT`, `REVENUECAT_SECRET_API_KEY`, `REVENUECAT_WEBHOOK_AUTH`, `ZEKEY_REVENUECAT_ENVIRONMENT` |
| Entitlements | `ZEKEY_ENTITLEMENT_TOKEN_*` |
| Language packs | `ZEKEY_PACKS_S3_ENDPOINT`, `ZEKEY_PACKS_S3_BUCKET`, `ZEKEY_PACKS_S3_REGION`, `ZEKEY_PACKS_S3_ACCESS_KEY`, `ZEKEY_PACKS_S3_SECRET_KEY`, `ZEKEY_PACKS_S3_WRITE_*`, `ZEKEY_PACK_SIGNING_*` |
| Data exports | `ZEKEY_EXPORTS_S3_ENDPOINT`, `ZEKEY_EXPORTS_S3_BUCKET`, `ZEKEY_EXPORTS_S3_ACCESS_KEY`, `ZEKEY_EXPORTS_S3_SECRET_KEY` |
| Admin | `ZEKEY_ADMIN_ENABLED`, `ZEKEY_ADMIN_CORS_ALLOWED_ORIGINS`, `ZEKEY_ADMIN_CODE_EMAILS` |
| Crash reports | `ZEKEY_SENTRY_DSN`, `ZEKEY_SENTRY_ENVIRONMENT` |

Every setting and its default is in `backend/src/main/resources/application.yaml`. The details for each area are in `backend/README.md`.

## Deploying the server on your VPS

**How it works, in plain words.** You never copy code to the VPS or compile anything there. When a version is ready, it gets a version number (a git tag such as `v1.0.0`). GitHub then builds the server and the admin console into ready-to-run packages ("images") and keeps them in GitHub's package store. When you press **Deploy** in GitHub and approve it, GitHub logs in to the VPS and runs one script there. The script downloads the new images, stops the server, backs up the database, starts the new version and checks that it is healthy. Your other app keeps running the whole time.

```
You:    tag v1.0.0 ─► GitHub builds the images ─► you press Deploy and Approve
VPS:    download images ─► stop server ─► back up database ─► start new version ─► health check
```

Merging code never puts it live. Only your Deploy click does.

### One-time setup

Do these once, in order. Steps 1 and 2 are on the Cloudflare website, step 3 is on your computer, steps 4 to 7 are on the VPS (log in with `ssh` as you do for your other app), step 8 connects your computer, the VPS and GitHub, and step 9 is on the GitHub website.

**1. Create the Cloudflare Tunnel.**
1. In Cloudflare, open **Zero Trust → Networks → Tunnels → Create a tunnel**, choose **Cloudflared**, name it `zekey`.
2. On the install page, do not run the command it shows. Copy only the **token** (the long text after `--token`). It is a secret.
3. Add three **public hostnames**:
    - `api.zekeysmartkeyboard.com` → type **HTTP**, URL `server:8080`
    - `admin.zekeysmartkeyboard.com` → type **HTTP**, URL `admin:3000`
    - `zekeysmartkeyboard.com` (leave the subdomain empty) → type **HTTP**, URL `server:8080`. This serves the home page, `/privacy`, `/terms` and `/delete-account`.
4. Save. Cloudflare adds the `api`, `admin` and bare-domain addresses to your DNS itself. If the bare domain already points somewhere else (for example a ZEY Drive site), the tunnel cannot take it: use `www.zekeysmartkeyboard.com` instead and read that address wherever this manual says `https://zekeysmartkeyboard.com/...`. The tunnel shows "Down" until step 10; that is expected.

**2. Create the R2 buckets.** In Cloudflare, **R2 → Create bucket**, three times: `zekey-packs`, `zekey-exports` and `zekey-backups`. On `zekey-exports`, add a lifecycle rule that deletes objects after 7 days. Then **R2 → Manage API tokens → Create**, twice, each with **Object Read & Write**:
- `zekey-server`, limited to `zekey-packs` and `zekey-exports`. Its keys go into all the `ZEKEY_PACKS_S3_*` and `ZEKEY_EXPORTS_S3_*` settings (the read and the write pack settings can use the same keys).
- `zekey-backups`, limited to `zekey-backups`. Its keys go into `ZEKEY_BACKUP_S3_ACCESS_KEY` and `ZEKEY_BACKUP_S3_SECRET_KEY`.

For each, note the access key and the secret key. The endpoint is the same for both: `https://<account id>.r2.cloudflarestorage.com`.

**3. Make the backup key pair, on your own computer.** Backups are locked with a key whose secret half never goes on the VPS, so someone who breaks into the VPS cannot read old backups. Install `age` (on Windows: `winget install FiloSottile.age`), then run `age-keygen -o zekey-backup-key.txt`. It prints a line starting `Public key: age1...`. Keep `zekey-backup-key.txt` safe, with a second copy offline (a USB stick in a drawer). Without it, no backup can ever be restored.

**4. Check the VPS has room.** On the VPS run `free -h; df -h /; uname -m; docker --version; docker compose version`. You need about 2.5 GB of memory free ("available"), 10 GB of disk free, `x86_64` from `uname -m` (the images are built for that; tell me if it says `aarch64`), and Docker with the compose plugin. ZEY Drive already uses Docker, so it is probably there.

**5. Get the Zekey files onto the VPS.**

```
sudo git clone https://github.com/zekariass/qal-smart-keyboard.git /opt/zekey/app
sudo bash /opt/zekey/app/infra/deploy/install.sh
```

`install.sh` makes a separate `zekey` user that owns everything under `/opt/zekey`, makes the `secrets` and `backups` folders, and copies the settings template to `/opt/zekey/zekey.env`. It checks Docker but never installs or changes anything your other app uses. The first time, it stops with a list of settings still to fill in; that is expected.

**6. Fill in the settings.** Open `/opt/zekey/zekey.env` (`sudo nano /opt/zekey/zekey.env`). Each line has a short comment, and every value you must fill in says `CHANGE_ME`. The values come from:
- this step: `ZEKEY_IMAGE_REPO` is `ghcr.io/zekariass/qal-smart-keyboard`; the database password `ZEKEY_DB_PASSWORD` is one you make up now with `openssl rand -base64 24`;
- step 1 (tunnel token), step 2 (R2 keys) and step 3 (the backup public key, `age1...`, into `ZEKEY_BACKUP_AGE_RECIPIENT`);
- the earlier sections of this manual: the keys you generated ("Keys to generate once"), Google Cloud KMS, ZeptoMail, SMS, Google sign-in, the admin console, payments, AI and Sentry.

The server will not start under `prod` without SMS Ethiopia, ZeptoMail, the Google client ids and the pack and export buckets, so have those ready. Two typing rules: a key in PEM form (`-----BEGIN ...`) goes on one line, with or without the BEGIN and END lines; and a value that contains a `$` must be put in single quotes (`'like$this'`).

Then copy the key files into `/opt/zekey/secrets/` (the KMS key file `zekey-kms-sa.json`, and the Play Integrity one if you use it) and run `sudo bash /opt/zekey/app/infra/deploy/install.sh` again. It sets the right owner and permissions on the key files, and refuses to go on while a value still says `CHANGE_ME`. Repeat until it says **the settings look complete**.

**7. Turn on nightly backups.** When the settings are complete, `install.sh` prints one line to add with `sudo crontab -u zekey -e`:

```
30 2 * * * /opt/zekey/app/infra/deploy/backup.sh >> /opt/zekey/logs/backup.log 2>&1
```

It runs the backup every night at 02:30, before the 03:30 UTC key job. The time is in the VPS's own clock zone; `install.sh` prints that zone, and if it is not UTC, change the `2` to the hour that is 02:30 UTC there.

**8. Make the deploy key and give it to GitHub.** GitHub needs to log in to the VPS to deploy. It gets its own key that can only run the deploy and rollback scripts, nothing else.
1. On your computer: `ssh-keygen -t ed25519 -f zekey-deploy -C zekey-deploy` (no passphrase). This makes `zekey-deploy` (secret) and `zekey-deploy.pub`.
2. On the VPS, add the public key for the `zekey` user: `sudo -u zekey nano ~zekey/.ssh/authorized_keys` and paste one line in the form `install.sh` printed at the end, with your `zekey-deploy.pub` content in place of `ssh-ed25519 AAAA...`:

    ```
    command="/opt/zekey/app/infra/deploy/ssh-gate.sh",no-port-forwarding,no-X11-forwarding,no-agent-forwarding,no-pty ssh-ed25519 AAAA... zekey-deploy
    ```

    The `command=` part is what limits this key: whatever GitHub asks, the VPS only runs deploy, rollback or status. The `zekey` user can control Docker, which is as powerful as the server's administrator, so this limit matters.
3. Still on your computer: `ssh-keyscan -p <ssh port> <VPS address>` and keep the output (it lets GitHub check it is really your VPS).

**9. Set up GitHub.** In the repository → **Settings**:
1. **Environments → New environment**, name it `production`. Tick **Required reviewers** and add yourself: every deploy and rollback then waits until you click **Approve**. Under **Deployment branches and tags**, choose **Selected** and allow `main` only.
2. Still in the `production` environment, **Add environment secret**, five times: `ZEKEY_SSH_KEY` (the whole `zekey-deploy` file from step 8), `ZEKEY_SSH_HOST` (the VPS address), `ZEKEY_SSH_PORT` (usually `22`), `ZEKEY_SSH_USER` (`zekey`) and `ZEKEY_SSH_KNOWN_HOSTS` (the `ssh-keyscan` output). Then delete `zekey-deploy` from your computer, or keep it with your other secrets.
3. **Secrets and variables → Actions → Variables → New repository variable**, twice: `ZEKEY_API_BASE_URL` = `https://api.zekeysmartkeyboard.com` and `ZEKEY_GOOGLE_WEB_CLIENT_ID` = the Google web client id (from "Google sign-in"). They are built into the admin console; they are public, not secrets. A new domain later means a new release.
4. **Rules → Rulesets → New tag ruleset**: target tags matching `v*`, restrict creation, update and deletion to you. A version tag decides what code runs on your VPS, so only you may make one.

**10. The first deploy.** Follow "Shipping a server update" below with the version `v1.0.0`, with one extra step after the Release workflow turns green (first release only): GitHub makes the three new packages private. Open your GitHub profile → **Packages**, and for each of `qal-smart-keyboard-server`, `-admin` and `-tools`: **Package settings → Change visibility → Public**. They hold no secrets. Then run Deploy. The first start takes a minute or two longer, because the server creates all its tables. When it finishes, the tunnel in Cloudflare shows "Healthy".

**11. Check it.** Open `https://api.zekeysmartkeyboard.com/actuator/health` in a browser: it should say `UP`. Open `https://admin.zekeysmartkeyboard.com` and sign in. On the VPS, `sudo -u zekey /opt/zekey/app/infra/deploy/status.sh` shows each part, its memory, free disk and the age of the last backup. Then sign up one test account from the release app and check its email code arrives.

If the server refuses to start, the deploy stops, puts the previous version back if there was one, and says so. `sudo -u zekey docker compose -p zekey logs server --tail 80` shows why: look for the last line that starts with `Caused by: java.lang.IllegalStateException`. Under `prod` it names the exact setting that is missing or wrong, for example:

```
Caused by: java.lang.IllegalStateException: The Cloud KMS service-account key file does not exist or is not readable (qal.crypto.cloud-kms.credentials-file, env ZEKEY_CLOUD_KMS_CREDENTIALS_FILE)
```

The server stops at the first wrong setting, so fix that one in `/opt/zekey/zekey.env`, deploy again, and repeat if another is named.

### Shipping a server update

The server and the admin console always go out together, as one version.

1. Make sure every change you want is merged into `main` and its checks passed.
2. Give it a version number. In GitHub, **Releases → Draft a new release → Choose a tag**, type the next number (for example `v1.0.1`), target `main`, and **Publish release**. (Or ask me to tag it.) Use the next number each time: the last part for fixes, the middle part for new features.
3. Wait for the **Release** workflow in the **Actions** tab to turn green (about 10 minutes). It has built the images.
4. **Actions → Deploy → Run workflow**, type the version (`v1.0.1`), action `deploy`, **Run**.
5. GitHub asks for your approval: open the run, **Review deployments → Approve**.
6. Wait for the run to turn green (about 2 minutes). It has downloaded the new version, backed up the database, started the new version and checked its health. If the health check fails, the script puts the previous version back by itself (and the database too, if the new version had already changed it) and the run turns red.
7. Open the app once and check the thing you changed.

The server is off for about 30 to 60 seconds while the backup runs and the new version starts. Meanwhile the app shows "can't reach the server" for AI and sync. Typing is never affected. Pick a quiet hour.

To see what is running without changing anything: **Actions → Deploy → Run workflow**, action `status`.

**Old apps keep working.** People update the app at their own pace, so the server must keep working for older app versions. That is how the code is written; for you it means: deploy the server **before** releasing an app version that needs a new server feature.

### Rolling back

If a new version misbehaves:

1. **Actions → Deploy → Run workflow**, action `rollback` (no version needed), **Run**, then approve.
2. It puts the previous version back, usually in under a minute.

One limit: the database only moves forward. Most updates do not change the database, and the rollback just swaps the version. If the update you are undoing did change it, the rollback stops (the run turns red) and explains. You then choose:
- **Fix forward** (better): leave the new version running and ship a fixed one.
- **Go back anyway:** run the rollback again with **restore_backup** ticked. It first saves a copy of the database as it is now, then restores the backup taken just before that update. **Anything users saved after that update (new accounts, purchases, synced data) is then lost.**

By hand on the VPS: `sudo -u zekey /opt/zekey/app/infra/deploy/rollback.sh`, and `rollback.sh --restore-backup` for the second choice. On the VPS it asks you to type `RESTORE` first.

### When GitHub is down

The same scripts run by hand on the VPS:

```
sudo -u zekey /opt/zekey/app/infra/deploy/deploy.sh v1.0.1
```

If GitHub's package store is down too, add `--build`. The VPS then builds the images itself, which takes about 10 minutes and uses 1 to 2 GB of memory; ZEY Drive may feel slower meanwhile.

### Shipping an app update (Google Play)

1. If the update needs a new server feature, ship the server update first.
2. Raise `versionCode` (and `versionName`) in `android/app/build.gradle.kts`.
3. Build: `cd android && ./gradlew.bat :app:bundlePlayRelease`. Upload the R8 mapping to Sentry ("Readable crash reports from the release app").
4. In Play Console, **Testing → Internal testing → Create new release**, upload the `.aab`, and install it on your phone from the Play Store link. Try sign-in, typing in each language, AI and one purchase screen.
5. **Production → Create new release**, same bundle, and choose a **staged rollout** of 10%.
6. Watch Sentry and the Play Console (crashes, ANRs, ratings) for a day or two. If fine, raise it to 50%, then 100%. If not, **Halt rollout**: nobody new gets it while you fix it. (Play cannot take an update back from phones that already have it; a fixed version with a higher `versionCode` replaces it.)

The keyboard's word lists are built into the app, so new word lists go out as an app update too ("Keyboard word lists").

### Changes that need no deploy

These are made in the admin console and take effect at once, without a new version: prices and plans, themes and which are free, ads and reward rules, guest trial limits, payment providers per country, and language packs (upload, approve by a second admin, publish).

## Day-to-day running

**Backups.** Every night the database is backed up, locked with your backup key, kept on the VPS (the last 7) and copied to the `zekey-backups` bucket. Every deploy also makes one, plus an unlocked "rollback point" that only the VPS keeps (the newest only, in a folder only `zekey` can read), so a rollback works without your backup key. `status.sh` shows the age of the newest; if it is over a day old, look at `/opt/zekey/logs/backup.log`. In R2, add a lifecycle rule on `zekey-backups` that deletes backups after 30 days, so deleted accounts are truly gone from old backups within 30 days (the account deletion page promises this).

**Test a restore once a month.** It takes five minutes and is the only proof the backups work. Copy your backup key to the VPS for the test only, then delete it. From your computer: `scp zekey-backup-key.txt <you>@<VPS address>:/tmp/`. Then on the VPS:

```
sudo chown zekey /tmp/zekey-backup-key.txt
sudo -u zekey ls -t /opt/zekey/backups/          # the newest zekey-*.dump.age is first
sudo -u zekey /opt/zekey/app/infra/deploy/restore.sh --test /opt/zekey/backups/<newest file> --key /tmp/zekey-backup-key.txt
sudo rm /tmp/zekey-backup-key.txt
```

It restores into a throw-away database next to the real one, checks the tables and the number of accounts, and removes it again. Your real data is not touched.

**A real restore** (after a disaster) is the same command without `--test`. It saves a copy of the current database first, then asks you to type `RESTORE`, because it replaces the live database.

**Moving to another server later.** On the new server, do one-time setup steps 4 to 7, copy `/opt/zekey/zekey.env` and `/opt/zekey/secrets/`, restore the newest backup, change `ZEKEY_SSH_HOST` in GitHub, and deploy. Cloudflare follows the tunnel, so the app needs no change.

**What to look at, and where.**

| What | Where |
| --- | --- |
| Is everything running, memory, disk, last backup | `sudo -u zekey /opt/zekey/app/infra/deploy/status.sh`, or Actions → Deploy → action `status`. It lists anything wrong at the bottom |
| Server errors | Sentry, project for the server |
| The server's log | `sudo -u zekey docker compose -p zekey logs server --since 1h` |
| App crashes | Sentry (app project) and Play Console → Quality |
| The tunnel | Cloudflare Zero Trust → Networks → Tunnels (should be "Healthy") |
| AI spend | OpenAI dashboard (set a monthly limit there) and admin console |
| The key job after a rotation | "After a key rotation: the re-wrap job" above |

**Disk.** Logs are capped by Docker, and only 7 local backups are kept, so Zekey's disk use grows only with the database. Keep at least 5 GB free on the VPS for both apps; `status.sh` warns below that.

**Security updates.** Keep the VPS's own updates on (Ubuntu or Debian: `sudo apt install unattended-upgrades`). Zekey's own updates come with each new version, which also picks up a patched Java and PostgreSQL image.

## Email codes with ZeptoMail

ZeptoMail (by Zoho) sends the 6-digit codes for email sign-up and password reset. The emails are plain text and say Zekey. Until it is set up, production must run with email verification off, which also turns off password reset.

### Steps

1. Sign up at zeptomail.zoho.com. Note which data center your account is in (US, EU, India, Australia): it sets the API address below.
2. Create a **Mail Agent**, for example "Zekey codes".
3. Add your sending domain, for example `mail.zekeysmartkeyboard.com`, and add the SPF and DKIM records ZeptoMail shows to Cloudflare DNS. Set those records to **DNS only** (grey cloud). Wait until both show as verified.
4. Add a DMARC record too, for example `_dmarc` TXT `v=DMARC1; p=none`. Gmail rejects mail more often without one.
5. In the Mail Agent, open **SMTP/API → API** and copy the **Send Mail token**: the part after `Zoho-enczapikey`.
6. Pick the sender address, for example `noreply@mail.zekeysmartkeyboard.com`.
7. Send yourself a test sign-up code to a Gmail address and an Ethiopian provider's address. Check that it lands in the inbox, not spam.

### Server settings

| Setting | Value |
| --- | --- |
| `ZEKEY_EMAIL_PROVIDER` | `zeptomail` |
| `ZEKEY_ZEPTOMAIL_TOKEN` | the Send Mail token (secret) |
| `ZEKEY_EMAIL_FROM_ADDRESS` | the sender address on the verified domain |
| `ZEKEY_EMAIL_FROM_NAME` | leave blank for `Zekey` |
| `ZEKEY_ZEPTOMAIL_BASE_URL` | blank for the US center; `https://api.zeptomail.eu`, `.in` or `.com.au` for the others |
| `ZEKEY_EMAIL_VERIFICATION_REQUIRED` | `true` once the test email arrives |

Bounce and complaint webhooks are not connected yet, so check the ZeptoMail dashboard for bounces in the first weeks.

## SMS sign-in codes

Phone sign-in codes go through SMS Ethiopia. It sends only to Ethio Telecom numbers (`+2519` and 8 digits). The server refuses to start in production without a working SMS provider.

1. Open an account at smsethiopia.com and buy an SMS bundle.
2. Register the sender name, for example `Zekey`, if they ask for one.
3. Copy the API key from the dashboard.
4. Sign in with your own phone number after launch setup, to check that the code arrives.

| Setting | Value |
| --- | --- |
| `ZEKEY_SMS_PROVIDER` | `sms-ethiopia` |
| `ZEKEY_SMS_ETHIOPIA_API_KEY` | the API key (secret) |

Numbers on other networks, for example Safaricom Ethiopia, cannot receive codes yet. Those users sign in with email or Google.

## Google sign-in

Google sign-in needs OAuth client ids from Google Cloud. The app shows the button only when a web client id is built in. The server accepts a Google sign-in only when the token was made for one of its listed client ids. Under `prod` the server refuses to start without any.

1. In [Google Cloud console](https://console.cloud.google.com/), create a project for Zekey, or reuse the one you make for Play Integrity in the next section.
2. In **APIs & Services → OAuth consent screen**, set the app name Zekey, your support email, and the privacy policy link. Publish it.
3. In **Credentials**, create an OAuth client of type **Web application**. Copy its client id.
4. Create an OAuth client of type **Android** with package `com.zekeysmartkeyboard.app` and the SHA-1 of the Play app-signing certificate (Play Console → App integrity). Add a second Android client with your debug keystore's SHA-1 for testing.

| Where | Setting | Value |
| --- | --- | --- |
| App | `qal.googleWebClientId` in `android/local.properties` | the **web** client id |
| Server | `ZEKEY_GOOGLE_CLIENT_IDS` | the web and Android client ids, comma separated |

These client ids are public, not secrets.

## Admin console sign-in

The admin console is your private website for prices, ads, themes, language packs and reports. You sign in with **your Google account**, then type a **6-digit code** that the server e-mails to a **second address**, for example a second Gmail. Someone who steals your Google password still cannot get in without that second mailbox.

### How a sign-in goes

1. Open `https://admin.zekeysmartkeyboard.com` and press **Sign in with Google**.
2. The server checks that this Google account belongs to a Zekey user with an admin role.
3. A code arrives at your second address within a minute. The console shows where it went, for example `s*****@gmail.com`.
4. Type the code. You stay signed in while the browser tab is open; **Sign out** ends it.

The code works for 10 minutes and allows 5 tries. "Send again" sends a new code after 60 seconds.

### One-time setup

1. **Google Cloud:** in **APIs & Services → Credentials**, open the **web** OAuth client from the Google sign-in section. Under **Authorized JavaScript origins**, add `https://admin.zekeysmartkeyboard.com` (and `http://localhost:3000` for testing on your computer).
2. **Make yourself an admin:** sign in once in the Zekey app with your Google account. Then run this once on the database, with your Google address:

    ```sql
    INSERT INTO user_admin_roles (user_id, admin_role_id)
    SELECT i.user_id, r.id FROM user_auth_identities i, admin_roles r
    WHERE i.identity_provider='GOOGLE' AND lower(i.provider_email)=lower('you@example.com') AND r.role_code='SUPER_ADMIN'
    ON CONFLICT DO NOTHING;
    ```

3. **Server settings:**

| Setting | Value |
| --- | --- |
| `ZEKEY_ADMIN_ENABLED` | `true` |
| `ZEKEY_ADMIN_CORS_ALLOWED_ORIGINS` | `https://admin.zekeysmartkeyboard.com` |
| `ZEKEY_ADMIN_CODE_EMAILS` | `your-google-address=your-second-address`. More admins: comma separated. Restart the server after a change. |
| `ZEKEY_GOOGLE_CLIENT_IDS` | must include the web client id |
| Email settings | ZeptoMail must work (Email codes section), because the code is e-mailed |

4. **Console settings** (set when the console is built and hosted):

| Setting | Value |
| --- | --- |
| `NEXT_PUBLIC_ZEKEY_API_BASE_URL` | `https://api.zekeysmartkeyboard.com` |
| `NEXT_PUBLIC_GOOGLE_CLIENT_ID` | the web client id |

5. **Host the console** (`admin-web` folder) on its own subdomain, for example on Vercel or Cloudflare Pages, as `admin.zekeysmartkeyboard.com`.

### If something goes wrong

- **"does not have access":** that Google account has no admin role, or you never signed in with it in the app. Repeat step 2.
- **"No code address is set up":** add your Google address to `ZEKEY_ADMIN_CODE_EMAILS` and restart the server.
- **Lost the second mailbox:** change `ZEKEY_ADMIN_CODE_EMAILS` to a new address on the server and restart.
- **Testing on your computer:** the local server does not send e-mail. Read the code with `curl 'http://localhost:8081/dev/email/last?to=<second address, @ written as %40>'`.

### Optional extra lock: Cloudflare Access

For one more layer, Cloudflare can hide the whole admin site from everyone but you. It is free for up to 50 people.

1. In Cloudflare, open **Zero Trust** and choose a team name.
2. **Settings → Authentication:** add **Google** as a login method (Cloudflare shows the steps), or use the built-in **One-time PIN**.
3. **Access → Applications → Add → Self-hosted:** domain `admin.zekeysmartkeyboard.com`, session 24 hours.
4. Add a policy: **Allow**, include **Emails** = your Google address.

Strangers then see a Cloudflare login page instead of the console. Do not put the `api` subdomain behind Access: the app needs it.

## Google Play Console

The Play Console is where the app is published. It also lets the server check that a guest's copy of the app is the real one from Play (Play Integrity). That check is **optional**: guests get a free trial with or without it. It only decides how many free credits they get (see [Free AI trial for guests](#free-ai-trial-for-guests)).

### Create the app

1. Open a developer account at play.google.com/console ($25 once). Identity checks can take a few days.
2. Create the app Zekey with package `com.zekeysmartkeyboard.app`.
3. Fill in **App content**: privacy policy, data safety form, content rating, target audience and ads (yes: rewarded ads for themes).
4. Set up a payments profile (**Settings → Payments profile**). Play billing needs it, and it must be in a country Google supports for merchants.

### App signing and the release build

1. Make an upload key once: `keytool -genkeypair -v -keystore zekey-upload.jks -alias zekey -keyalg RSA -keysize 2048 -validity 10000`. Keep the file and both passwords outside the repository and backed up.
2. Set `qal.releaseStoreFile`, `qal.releaseStorePassword`, `qal.releaseKeyAlias` and `qal.releaseKeyPassword` in `android/local.properties`, or as `ZEKEY_RELEASE_*` environment variables.
3. Build the bundle: `cd android && ./gradlew.bat :app:bundlePlayRelease`. The build refuses to finish while any launch value is missing or still a placeholder.
4. Upload it to **Testing → Internal testing** and accept Play App Signing. Add your own Google account as a tester.
5. In **Setup → App integrity → App signing**, copy the **SHA-256** of the app-signing key. The server needs it below.

### Play Integrity for the guest trial (optional)

You can launch without this step. Until it is done, every guest is a **basic** guest (2 free credits a day). Do it when you can, so that real Play installs get the larger trial.


1. In **App integrity → Play Integrity API**, link a Google Cloud project. Note the project **number** (Cloud console home page).
2. In that Cloud project, check that the **Play Integrity API** is enabled.
3. In **IAM → Service accounts**, create a service account, for example `zekey-integrity`. Create a JSON key and download it. Keep it outside the repository.
4. Install the app on your phone from the internal testing link. A sideloaded APK is always refused.

| Where | Setting | Value |
| --- | --- | --- |
| App | `qal.playIntegrityProjectNumber` | the Cloud project number |
| Server | `ZEKEY_PLAY_INTEGRITY_ENABLED` | `true` |
| Server | `ZEKEY_ATTESTATION_MOCK` | `false` (the two are never on together) |
| Server | `ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE` | the path of the JSON key file on the server |
| Server | `ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS` | the app-signing SHA-256, as shown in Play Console |
| Server | `ZEKEY_PLAY_INTEGRITY_REQUIRE_LICENSED` | leave at `true` |

From then on a guest is a **verified** guest (5 free credits a day) when Play says the app is the real one, the phone passes device integrity, and the copy was installed from Play. Every other guest is still let in, as a basic guest. The server never turns a guest away because of Play Integrity.

### Free AI trial for guests

Anyone can open the app and try AI without an account. Nobody is refused over Play Integrity. The server puts each guest in one of two tiers:

| Tier | Who | Free credits a day |
| --- | --- | --- |
| Verified | Play Integrity passed: the real app, installed from Play, on a normal phone | 5 |
| Basic | Everyone else: Play Integrity not set up yet, APK shared by Bluetooth or ShareIt, Huawei and other phones without Google Play, rooted phones, or a check that failed | 2 |

Two limits stop one person from making endless guests:

- **Per connection.** At most 10 new basic guests a day from one internet connection get free credits. More guests from that connection are still let in, but get 0 credits on their first day, so the app asks them to sign up. The server does not store the IP address, only a scrambled code that changes every day.
- **Daily pool.** All guests together can use at most 2000 free credits a day. When the pool is used up, guests are asked to sign up until the next day. Registered users are never affected.

Change the four numbers at any time, with no new release, in **admin console → Platform → Guest trial**: verified credits, basic credits, basic guests per connection, and the daily pool. Each change is written to the audit log.

**Unused guests are deleted.** A guest that never signs in to a real account and is not used for 90 days is deleted, the same way as an account whose owner asks for deletion. Guests that ever paid, or hold bought credits or a subscription, are never deleted. It is on by default; the settings are in the "Guest cleanup" row of "All server settings by area". On the first night after launch, every guest already idle for 90 days is deleted in one go, so the server is busy for a while.

A rough guide: most AI actions (a rewrite, a translation) cost one credit; AI chat costs 2 a turn. If AI costs you too much, lower the basic credits or the daily pool first. If many people in one school or office share a connection and complain, raise the per-connection number.

## Payments

Zekey sells one plan (Premium, monthly or yearly) and three AI credit packs. Users in Ethiopia pay through ArifPay, with Chapa as the second choice. Everyone else pays through Google Play billing, which the server checks through RevenueCat. Guests can try AI for free but must sign up to buy. Everything is seeded **off**. Nothing is sold until you switch it on, as below.

| Market | How users pay | Accounts needed |
| --- | --- | --- |
| Ethiopia (ET) | ArifPay checkout (telebirr, CBE and others); Chapa as the alternative | ArifPay and Chapa merchant accounts |
| Everywhere else (ZZ) | Google Play billing | Play payments profile and RevenueCat |

### Google Play products

In Play Console → **Monetize**, create these with exactly these ids:

| Type | Product id | Base plans |
| --- | --- | --- |
| Subscription | `qal_premium` | `monthly`, `annual` |
| In-app product (consumable) | `credits_100`, `credits_500`, `credits_1500` | — |

Set the prices per country there. Play shows its own prices to users.

### RevenueCat

1. Create a project at revenuecat.com and add a Google Play app with package `com.zekeysmartkeyboard.app`.
2. Upload a Google service-account key with Play financial access, as RevenueCat's setup guide shows. Turn on Play real-time developer notifications to RevenueCat.
3. Import the products above. RevenueCat names a subscription `qal_premium:monthly`. Add the entitlement `premium` and one offering.
4. Copy two keys: the **public** Android SDK key (starts with `goog_`) for the app, and a **secret** v1 API key (starts with `sk_`) for the server.
5. Add a webhook to `https://api.zekeysmartkeyboard.com/api/v1/billing/store-notifications/REVENUECAT`. Set its Authorization value to a random string of at least 32 characters. Send a test event.

| Where | Setting | Value |
| --- | --- | --- |
| App | `qal.revenuecatAndroidKey` | the `goog_` key. A `sk_` key fails the build on purpose. |
| Server | `REVENUECAT_SECRET_API_KEY` | the `sk_` key (secret) |
| Server | `REVENUECAT_WEBHOOK_AUTH` | the webhook Authorization value (secret) |
| Server | `ZEKEY_REVENUECAT_ENVIRONMENT` | `PRODUCTION` (sandbox purchases then never grant anything) |

### ArifPay and Chapa (Ethiopia)

1. Finish merchant onboarding with ArifPay. Copy the production API key.
2. Make a webhook secret of at least 32 characters for ArifPay. The server adds it to each payment's callback address itself; nothing to paste in the ArifPay dashboard.
3. Finish merchant onboarding with Chapa. Copy the live secret key.
4. In the Chapa dashboard, set the webhook to `https://api.zekeysmartkeyboard.com/api/v1/billing/webhooks/CHAPA/chapa-et-production` and copy its secret hash.

| Setting | Value |
| --- | --- |
| `ZEKEY_BILLING_ENVIRONMENT` | `PRODUCTION` |
| `ARIFPAY_SECRET_KEY`, `ZEKEY_ARIFPAY_WEBHOOK_SECRET` | ArifPay key and the webhook secret (secrets) |
| `ZEKEY_ARIFPAY_ENVIRONMENT` | `PRODUCTION` |
| `CHAPA_SECRET_KEY`, `CHAPA_WEBHOOK_SECRET` | Chapa live key and secret hash (secrets) |
| `ZEKEY_CHAPA_ENVIRONMENT` | `PRODUCTION` |
| `ZEKEY_PUBLIC_BASE_URL` | `https://api.zekeysmartkeyboard.com` |

### Switch selling on

Selling needs two people by design: one edits prices, a second approves them. Use two admin accounts, or approve with a reviewer account you keep only for that.

1. In the admin console → **Billing**, set the final prices and credit amounts per market. Editing needs the `prices:edit` permission.
2. With an account that has `prices:approve`, set the plans and packs to **ACTIVE**.
3. Turn on the providers and approve each market's policy (ET for ArifPay and Chapa, ZZ for Google Play). Until the admin console has a policy screen, this is done with the SQL in `docs/adr/0045-payments-country-resolution-arifpay.md` ("Go-live switches") and `docs/adr/0046-revenuecat-store-billing.md` ("Go-live checklist"). Each approval records the reviewer and time.

When Google opens Play billing in Ethiopia, Ethiopian Play users must move to RevenueCat. That is one data change, also in ADR 0045.

### Free passwords in the vault

The password vault is a Premium feature with a small free allowance: an account without Premium can save **3** passwords, and Premium has no limit. Secure notes count too.

Change the number at any time, with no new release, in **admin console → Platform → Password vault**. 0 means saving any password needs Premium. If you lower the number, or someone's Premium ends, nobody loses a password: what is saved can still be used, edited and deleted. Only adding new ones needs Premium.

### Give someone Premium by hand

For app store reviewers, testers, or to make up for a problem:

1. The person signs up in the app first (guests cannot get Premium).
2. In **admin console → Platform → Users**, type the start of their email address or phone number and open the account.
3. Under **Give Premium**, choose the last day and a reason, and press **Give Premium**. It stops by itself after that day. **Remove** ends it earlier.

You need the SUPER_ADMIN role for this. It never changes a subscription the person paid for.

## Rewarded ads for themes

Rewarded ads unlock the paid themes (one verified ad per theme change) and can give AI credits. Only System, Classic Light and Classic Dark are free. Google checks each ad view directly with the server, so a reward cannot be faked.

1. Create an AdMob account at admob.google.com and add the Android app (link it to the Play listing).
2. Create the rewarded ad units: one for themes and one for credits. Set each unit's reward item and amount; they must match what you enter in the admin console.
3. Turn on **server-side verification** for every rewarded unit, with callback `https://api.zekeysmartkeyboard.com/api/v1/integrations/admob/ssv`.
4. Set up the consent message (**Privacy & messaging**) for users in Europe and elsewhere that need it.
5. Put the AdMob app id (`ca-app-pub-...~...`) in `qal.admobApplicationId`. Without it, debug builds use Google's test id, and release builds refuse to finish.
6. In the admin console → **Advertising**, create ad-unit profiles for `PRODUCTION` with the unit ids and reward item and amount. Then switch on, in order: ads overall, rewarded ads, theme rewards and credit rewards, the placements, and the reward rules per country (**Rewards**).

The seeded Google test profile and both placements start off. Never use test ad units in production.

## Crash reports with Sentry

Sentry collects crash reports with no typed text in them. It is optional: blank settings send nothing.

1. Create an account at sentry.io and two projects: one Android, one Java (Spring Boot).
2. Copy each project's DSN (**Settings → Client Keys**). A DSN only allows sending reports; it is not a secret.

| Where | Setting | Value |
| --- | --- | --- |
| App | `qal.sentryDsn` in `android/local.properties`, or env `ZEKEY_SENTRY_DSN_ANDROID` | the Android DSN |
| Server | `ZEKEY_SENTRY_DSN` | the Java DSN |
| Server | `ZEKEY_SENTRY_ENVIRONMENT` | `production` |

### Readable crash reports from the release app

The release app is shrunk (R8): unused code is removed and the rest gets short, meaningless names, so it is about half the size and harder to copy. Crash reports from it show those short names until Sentry has the **mapping file** of that release.

1. Raise `versionCode` in `android/app/build.gradle.kts` for every release. The mapping id depends on it.
2. Build the release. At the start, the build prints one `sentry-cli upload-proguard --uuid ...` command per flavour.
3. Install sentry-cli once (sentry.io docs) and sign it in with `sentry-cli login`.
4. From the `android` folder, run the printed command for each flavour you publish.
5. Keep a copy of `app/build/outputs/mapping/playRelease/mapping.txt` (and `directRelease`) for each published release. The next build overwrites it. Play also keeps its own copy from the `.aab`.

If the release app crashes where a debug build does not, R8 removed something the app needs. Details are in `android/app/README.md`, "Release shrinking (R8)".

## Keyboard word lists

The keyboard ships with large word lists for suggestions, autocorrect and next-word prediction. They are built from openly licensed text, so nothing needs to be bought or set up.

| Language | Words | Next-word pairs |
| --- | --- | --- |
| English | 92,343 | 85,375 |
| Amharic | 100,000 | 82,369 |
| Tigrinya | 70,000 | 40,005 |
| Afaan Oromoo | 60,000 | 50,004 |

The sources are SCOWL, Wikipedia (Simple English, am, ti, om), Tatoeba and MADLAD-400. They add about 3.5 MB to the download. The app names them on its About page, and `THIRD_PARTY_NOTICES.md` holds the attribution the licences ask for.

Amharic and Tigrinya are never auto-corrected, only suggested. Oromo autocorrect is off until a native speaker has checked the list.

Two checks remain before launch:

1. **Native speakers.** Ask one person per language to read `language-data/review/am-top300.md` (and `ti`, `om`, `en`). They mark misspellings, words from other languages, leftovers from web pages, and words that should never be suggested. Send the marked files back, and the lists are rebuilt.
2. **Licences.** Some sources are CC BY-SA, which means the word lists themselves must stay shareable under the same licence (this is already stated). If you use a lawyer for the store listing or privacy policy, ask them to look at `language-data/licenses.json` too.

How to rebuild the lists is in `language-data/README.md`.

### The app's own wording

The app and the keyboard can be shown in five languages: English, Amharic, Tigrinya, Afaan Oromoo and Arabic. People choose one in **Settings → App language**. The Amharic, Tigrinya, Afaan Oromoo and Arabic wording was written by Claude, not by a native speaker, so it needs a check before launch, the same as the word lists:

- **Amharic, Tigrinya, Afaan Oromoo:** `language-data/review/ui-strings-2026-12-30.md` lists the wording that was fixed or is still unsure. A native speaker reads it and marks what sounds wrong.
- **Arabic:** has no review list yet. The quickest check is for an Arabic speaker to use the app in Arabic for ten minutes: Home, Settings, the plans page and the keyboard's tools. Worth a close look: the word used for "phonetic" typing (صوتي), the Ethiopian month and holiday names, and how credits are counted.

In Arabic the app's screens run right to left. The keyboard's own keys stay left to right on purpose, so the Latin and Fidel layouts look the same in every language.

## Testing on your phone before launch

Test every flow with sandbox accounts first, on a local server on your computer, then once more against the real server with the internal testing build.

### Local test server

1. Start Docker, then the database: `docker start compose-postgres-1` (port 5434).
2. Start the server: `SERVER_PORT=8081 bash infra/scripts/run-backend-dev.sh`. Use another port, for example `8082`, if 8081 is taken. The script loads your keys from `infra/scripts/.dev-secrets.env` and prints only their names.
3. Connect the phone over wireless debugging on the same Wi-Fi, then forward the port: `adb reverse tcp:8080 tcp:8081` (or `tcp:8082`).
4. Build and install a test app that talks to it: `cd android && ./gradlew.bat :app:assemblePlayDebug -Pqal.apiBaseUrl=http://localhost:8080`, then `adb install -r app/build/outputs/apk/play/debug/app-play-arm64-v8a-debug.apk`.

The local server uses a fake phone check for guests, fake AI unless an OpenAI key is set, and a capture box for SMS codes (`GET /dev/sms/last`). Email codes are captured at `GET /dev/email/last` unless ZeptoMail is set up.

### Pretend country and test purchases

- Set `DEV_MOCK_COUNTRY=ET` in `.dev-secrets.env` to see the Ethiopian payment options, or leave it blank for global. The real server refuses to start with it set.
- After any database reset, run the operator SQL in `AGENTS.md` again. It switches on global Play billing and the test prices; resets turn them off.
- ArifPay and Chapa: use the sandbox keys (`ARIFPAY_SECRET_KEY`, `CHAPA_SECRET_KEY` starting `CHASECK_TEST-`). Callbacks need a public https tunnel set as `ZEKEY_PUBLIC_BASE_URL`.
- Google Play: add your Google account under Play Console → **Settings → License testing**. Purchases from the internal testing build then cost nothing and RevenueCat marks them sandbox.
- Rewarded ads: turn on the seeded Google test ad profile in the admin console. Real ad-view checks only work against the real server.

### What to try

- [ ] Guest: open the app without signing up and use AI until the free credits run out.
- [ ] Guest tries to buy: the app asks to sign up first.
- [ ] Sign up with email (6-digit code), with phone (SMS code) and with Google.
- [ ] Buy a plan and a credit pack, global and as ET.
- [ ] Change to a paid theme: one ad, then the theme applies.
- [ ] Reset password by email.
- [ ] Switch **Settings → App language** to each language once, Arabic included; the screens should read naturally and nothing should be cut off.

## Submitting to Google Play

The first public release takes about three to four weeks, mostly waiting: fix the blockers below, fill in the Play Console, run an internal test, run the 14-day closed test Google requires for personal accounts, then apply for production and wait for review. Later updates skip all of this and follow "Shipping an app update (Google Play)".

```
Fix blockers ─► Store listing + App content ─► Internal test ─► Closed test, 12+ testers, 14 days ─► Apply for production ─► Review (up to 7 days) ─► Staged rollout
```

### Fix these first

A check of the code against Google's rules (31 December 2026) found these. Each would make the Play forms untrue or break a Play rule, so they come before anything else.

| Problem | Why Play cares | Who |
| --- | --- | --- |
| The privacy policy and terms links in the app still point to `zekeysmartkeyboard.example` | Play needs a real privacy policy URL; the release build also refuses to finish | **Pages done** (PR #32): the server serves `https://zekeysmartkeyboard.com/privacy` and `/terms` with draft text. You fill in the `[brackets]` (your name, address, contact, law) in `backend/src/main/resources/public-pages/privacy.html` and `terms.html`, ideally with a lawyer's read, and ship a release. **Links done**: the two links in `strings.xml` point to the domain |
| No web page to ask for account deletion | Apps with accounts must offer deletion in the app (Zekey has it) **and** on the web | **Done** (PR #32): `https://zekeysmartkeyboard.com/delete-account`. People sign in with their phone code or email and password, then ask for deletion or cancel it. Google accounts and guests are told to use the app |
| The advertising ID is sent, although the code said it was removed (the ads library adds it back) | The Advertising ID declaration and Data safety must say so | **Decided: keep and declare it** (PR #29). Answer **Yes** in App content → Advertising ID |
| No way to report an offensive AI answer inside the app | Play's AI-Generated Content policy requires in-app reporting | **Done** (PR #30): every AI answer has a Report button (a flag in chat and Translate) |
| Opening the AI tools quietly creates a guest account, yet the Privacy screen said "nothing is stored about you"; unused guest accounts were never deleted | Data safety and the privacy policy must match what happens | **Done** (PR #31): the wording now explains guest accounts, and guests unused for 90 days are deleted |
| OpenAI keeps requests for up to 30 days for abuse checks (no zero-retention agreement yet) | You must not claim "not stored" for AI text | Say it in the privacy policy; optionally ask OpenAI for zero retention |
| Crash reports may store the sender's IP address in Sentry | Data safety lists crash reports as "no personal data" only if IPs are off | You: in Sentry, project **Settings → Security & Privacy → Prevent Storing of IP Addresses** |

### 1. Store listing

In Play Console, **Grow users → Store presence → Store listings → Default store listing**.

| Field | What to put |
| --- | --- |
| App name (30 characters) | `Zekey Smart Keyboard` |
| Short description (80) | `Type Amharic, Tigrinya and Afaan Oromoo phonetically. Offline, private, with AI.` |
| Full description (4,000) | Draft below |
| App icon | 512 × 512 PNG, no transparency: export the launcher icon from the Figma file |
| Feature graphic | 1024 × 500 PNG or JPG, no text near the edges: make it in Figma from the Home screen and the logo |
| Phone screenshots | The 5 in `docs/store/screenshots-2026-12/phone/` (at least 2 needed); add an AI result and the sign-in screen from a run against the real server if you like |
| Tablet screenshots | The 3 in `docs/store/screenshots-2026-12/tablet/` |
| Category | **Tools** |
| Contact email | A public address for support (not your private Gmail) |
| Website | `https://zekeysmartkeyboard.com` (the product website, with links to the three pages below) |
| Privacy policy | `https://zekeysmartkeyboard.com/privacy` |

**Full description, draft** (edit freely; keep the privacy paragraph true):

> Zekey is a keyboard for Amharic (አማርኛ), Tigrinya (ትግርኛ), Afaan Oromoo, Arabic and English.
>
> Type the way you speak: write "selam" and get ሰላም. Or use the ሀለመ layout to pick each fidel directly. Ethiopic numerals, punctuation and word suggestions are built in, and everything works offline.
>
> Optional AI tools fix grammar, translate, change the tone, write emails and answer in a chat, right inside the keyboard. They run only when you tap them.
>
> Also: themes, a floating and one-handed keyboard, a split keyboard on tablets, voice typing, a clipboard, and a password manager protected by end-to-end encryption.
>
> Your typing stays on your phone. The keyboard never sends what you type. Only text you choose to send to an AI tool leaves the phone, to Zekey's server and its AI provider. You can delete your account and data at any time in the app or at zekeysmartkeyboard.com/delete-account.

Google shows a warning when anyone turns on a new keyboard ("this keyboard may be able to collect all the text you type"). That is normal for every keyboard; the privacy paragraph above is there to answer it.

### 2. App content

In Play Console, **Policy and programs → App content**. Fill in every item; Play will not review the app until they all show a tick.

- **Privacy policy:** the URL above.
- **Ads:** Yes, the app contains ads (rewarded ads for themes).
- **App access:** "All or some functionality is restricted". Give the reviewers a test account so they can reach AI, the vault and paid themes: sign up in the release app with an email address and password made only for this, then give that account Premium for a year in **admin console → Platform → Users** (reason **App store reviewer**). Enter the email address and password in Play Console, never in the project files. Before you submit, sign in with it once on a phone that has never used it, to check that it does not ask for a code only you can read.
- **Content rating:** answer the questionnaire honestly. Choose the **Utility, Productivity, Communication or other** category. Answer **yes** where it asks whether the app has AI-generated content or lets users create content, and **no** to violence, sexual content, gambling and drugs.
- **Target audience:** 13 and over (13–15, 16–17, 18 and over). Not under 13: Zekey is not made for children, and choosing an under-13 age group brings the Families rules.
- **Advertising ID:** if you keep it (see the blockers), **Yes**, for **Advertising or marketing** and **Analytics**.
- **Data safety:** the next section.
- **Government app, financial features, health, news:** No, none.
- **Account deletion:** in the Data safety form, the web link `https://zekeysmartkeyboard.com/delete-account`.

### 3. Data safety answers

From the check of the code. "Shared" means sent to another company for its own use: here only the ads library (AdMob) counts. OpenAI, Google Translate, Sentry, RevenueCat, ZeptoMail, SMS Ethiopia, Chapa, ArifPay and Cloudflare work for Zekey under contract, so Play treats them as service providers, not sharing (this needs their data processing agreements in place before launch).

**General questions:**
- Does the app collect or share any of the required user data types? **Yes.**
- Is all user data encrypted in transit? **Yes** (the app allows HTTPS only).
- Do you provide a way for users to request that their data is deleted? **Yes**, in the app (**Settings → Privacy & data → Delete my account**) and on the web link.

**Data types.** Everything not listed here: **not collected** (precise location, contacts, calendar, photos, audio, files, SMS, health, financial info other than purchases, web browsing, search history).

| Data type | Collected | Shared | Purposes | Required or optional |
| --- | --- | --- | --- | --- |
| Approximate location (the country, from the network) | Yes | Yes (ads) | App functionality, Fraud prevention, Advertising | Optional |
| Name | Yes | No | Account management, App functionality | Optional |
| Email address | Yes | No | Account management, App functionality, Fraud prevention | Optional |
| User IDs | Yes | No | Account management, App functionality, Fraud prevention | Optional |
| Phone number | Yes | No | Account management, Fraud prevention | Optional |
| Purchase history | Yes | No | App functionality, Account management, Fraud prevention | Optional |
| Emails (the email writer: the email you answer and your draft) | Yes | No | App functionality | Optional |
| Other in-app messages (AI chat, smart replies) | Yes | No | App functionality | Optional |
| Installed apps (only apps you made a translation rule for) | Yes | No | App functionality | Optional |
| Other user-generated content (text sent to AI tools, synced dictionary words, opt-in drawing backup and AI history) | Yes | No | App functionality | Optional |
| Other actions (synced settings, consents, theme unlocks) | Yes | No | App functionality | Optional |
| App interactions (AI usage counts and reports of AI answers, no text; ad views) | Yes | Yes (ads) | App functionality, Fraud prevention, Advertising, Analytics | Optional |
| Crash logs | Yes | Yes (ads) | Analytics, App functionality | Optional |
| Diagnostics | Yes | Yes (ads) | Analytics, App functionality | Optional |
| Device or other IDs (installation ID, Play Integrity check, advertising ID) | Yes | Yes (ads) | Fraud prevention, Account management, App functionality, Advertising, Analytics | Optional |

For every type, "Is this data processed ephemerally?" is **No**. The password vault is not declared: it is end-to-end encrypted, so Zekey cannot read it, which Play exempts.

### 4. Internal test, then the closed test

Google makes new personal developer accounts prove the app with real testers before it can go public: **at least 12 testers, opted in for 14 days in a row**. Production stays locked until then.

1. **Internal test first** (no waiting time): **Testing → Internal testing**, upload the release `.aab`, add your own account, install from the Play link and try every flow in "What to try".
2. **Create the closed test:** **Testing → Closed testing → Create track**. Add testers by email list or a Google Group. Invite **15 to 20 people**, not 12: if anyone leaves, the 14 days start again.
3. **Send them the opt-in link** (the track's **Testers** tab). Each tester opens it on their phone, taps **Become a tester**, then installs Zekey from the Play Store. Ask them to really use it (type, try an AI tool) and to send feedback through the Play Store listing.
4. **Wait 14 days.** The dashboard counts the days and opted-in testers. Fix what testers find and upload new builds to the same track meanwhile.

Friends, family and colleagues who use Android are the usual testers. They need a Google account and Android; they do not need to know anything about apps.

### 5. Apply for production and the review

1. When the dashboard allows it, **Dashboard → Apply for production**. Google asks how you found testers, what feedback came back and what you changed; answer in a few plain sentences.
2. Google reviews the application, usually in **7 days or less**.
3. After approval: **Production → Create new release**, the same bundle, **countries and regions** (start with Ethiopia and the countries where Ethiopian and Eritrean communities live, or all countries), and a **staged rollout** as in "Shipping an app update (Google Play)".
4. The app itself is then reviewed once more, usually within a few days.

**If Google rejects something**, Play Console shows it under **Policy and programs → Policy status**, and an email names the policy. Fix it, upload a new build if needed, and resubmit. If you think the reviewer is wrong, the same page has **Appeal**. Tell me the exact wording and I will help with the fix.

Sources: [App testing requirements for new personal developer accounts](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en), [Account deletion requirements](https://support.google.com/googleplay/android-developer/answer/13327111?hl=en), [AI-Generated Content policy](https://support.google.com/googleplay/android-developer/answer/14094294?hl=en), [Target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878) (Zekey already targets Android 16, API 36, which new apps need from 31 August 2026).

## Launch checklist

Tick each item before the first real user. The server refuses to start under `prod` while many of them are missing, which is a safety net, not a substitute for this list.

**Accounts and domain**

- [ ] Domain on Cloudflare, SSL Full (strict), IP Geolocation on
- [ ] Cloudflare Tunnel `zekey` with `api`, `admin` and bare-domain hostnames, showing "Healthy"
- [ ] Edge-secret header rule in Cloudflare
- [ ] Play Console developer account, app created, payments profile set
- [ ] Privacy policy published on your domain and linked in Play and the OAuth consent screen

**Server**

- [ ] Google Cloud KMS key created and `ZEKEY_KMS_PROVIDER=cloud` set (the code is ready)
- [ ] VPS set up as in "Deploying the server on your VPS"; `/opt/zekey/zekey.env` complete; key files in `/opt/zekey/secrets/` readable only by `zekey`
- [ ] GitHub `production` environment: you as required reviewer, `main` only, the five `ZEKEY_SSH_*` secrets; the two repository variables; the `v*` tag ruleset
- [ ] The three GitHub packages made public after the first release
- [ ] First deploy green; `https://api.zekeysmartkeyboard.com/actuator/health` says `UP`
- [ ] Nightly backup running, copied to R2, and one `restore.sh --test` passed; backup key stored offline too
- [ ] Language-pack, export and backup buckets created, with the 7-day and 30-day lifecycle rules
- [ ] Sign-in, entitlement, OTP and pack-signing keys generated and kept with your other secrets
- [ ] `SPRING_PROFILES_ACTIVE=prod`; `ZEKEY_ATTESTATION_MOCK`, `DEV_MOCK_COUNTRY` and all mock providers unset
- [ ] `ZEKEY_GEO_EDGE_SECRET` and `ZEKEY_PUBLIC_BASE_URL` set
- [ ] Admin console on its own subdomain, `ZEKEY_ADMIN_ENABLED=true`, CORS limited to it
- [ ] You are an admin, `ZEKEY_ADMIN_CODE_EMAILS` set, and a Google sign-in plus code works

**Sign-in and codes**

- [ ] ZeptoMail domain verified (SPF, DKIM, DMARC); test code reaches Gmail inbox
- [ ] `ZEKEY_EMAIL_VERIFICATION_REQUIRED=true`
- [ ] SMS Ethiopia key set; test code arrives
- [ ] Google OAuth web and Android client ids in app and server

**Guest trial**

- [ ] Guest trial works from the internal testing install (basic tier is enough to launch)
- [ ] Guest trial numbers checked in admin console → Platform → Guest trial
- [ ] Optional: Play Integrity linked; service-account key on the server; app-signing SHA-256 in `ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS`; `qal.playIntegrityProjectNumber` in the release build

**Payments**

- [ ] Play subscriptions and credit packs created with the exact ids
- [ ] RevenueCat project, products, entitlements, offering; webhook test event received
- [ ] ArifPay and Chapa live keys and webhooks; `ZEKEY_BILLING_ENVIRONMENT=PRODUCTION`
- [ ] Final prices set, approved by a second account, products ACTIVE
- [ ] Free password limit checked in admin console → Platform → Password vault (starts at 3)
- [ ] ET and ZZ market policies approved; providers switched on
- [ ] One real purchase in each market, then refunded

**Ads, AI and crash reports**

- [ ] AdMob app id in the build; real rewarded units with server-side verification
- [ ] Production ad profiles, placements and reward rules switched on in the admin console
- [ ] OpenAI and Google Translate keys set; AI spending limit set in the OpenAI dashboard
- [ ] Sentry DSNs in app and server
- [ ] Word lists checked by a native speaker of am, ti and om; licences looked at
- [ ] App wording checked by a native speaker of am, ti, om and ar (see "The app's own wording")

**Release build**

- [ ] Upload key backed up outside the repository
- [ ] `qal.apiBaseUrl` points to `https://api.zekeysmartkeyboard.com`; entitlement JWKS file pinned
- [ ] `bundlePlayRelease` builds without a placeholder warning
- [ ] `versionCode` raised; R8 mapping uploaded to Sentry and a copy kept
- [ ] Internal testing run of every flow in the previous section, then closed testing, then production

**Google Play submission**

- [ ] `[brackets]` in the privacy policy and terms filled in, `ZEKEY_PUBLIC_CONTACT_EMAIL` set, and `https://zekeysmartkeyboard.com/`, `/privacy`, `/terms` and `/delete-account` open in a browser
- [x] The two links in `strings.xml` point to `https://zekeysmartkeyboard.com/privacy` and `/terms`
- [ ] Sentry set to not store IP addresses
- [ ] Store listing complete: icon, feature graphic, screenshots, descriptions
- [ ] Every App content item ticked, Data safety as in the table
- [ ] Reviewer test account with a plan on the real server
- [ ] Closed test: 12 or more testers opted in for 14 days in a row
- [ ] Production access approved
