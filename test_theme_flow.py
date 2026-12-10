"""End-to-end check of the theme reward backend flow against the dev backend on :8081.

1. Register a throwaway dev user (dev profile: no e-mail verification needed).
2. Create rewarded-ad sessions for `custom`, `midnight` (seeded) and `nonexistent_theme` (must fail).
3. Print the session responses: token + ad unit prove the whole chain (theme published, config valid).
"""
import json
import sys
import urllib.request
import urllib.error

BASE = "http://localhost:8081"
EMAIL = "theme-test@example.com"
PASSWORD = "dev-test-password-123"


def call(method, path, body=None, token=None):
    req = urllib.request.Request(
        BASE + path,
        method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})},
    )
    try:
        with urllib.request.urlopen(req) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except Exception:
            return e.code, {}


# 1. register (or fall back to login when the address exists from a previous run)
status, body = call("POST", "/api/v1/auth/email/register", {"email": EMAIL, "password": PASSWORD, "ageConfirmed": True})
if status == 409:
    status, body = call("POST", "/api/v1/auth/email/login", {"email": EMAIL, "password": PASSWORD})
token = (body or {}).get("accessToken") or (body or {}).get("access_token")
print(f"auth: {status}, token: {'yes' if token else 'MISSING — response: ' + json.dumps(body)[:200]}")
if not token:
    sys.exit(1)

# 2. the catalogue the app would sync
status, body = call("GET", "/api/v1/themes", token=token)
themes = body.get("items", [])
print(f"catalogue: {status}, {len(themes)} published themes")

# 3. reward sessions
for tid in ["custom", "midnight", "forest_green", "nonexistent_theme"]:
    status, body = call("POST", "/api/v1/rewarded-ads/sessions", {"placement": "REWARDED_THEME", "themeId": tid}, token)
    if status in (200, 201):
        print(f"session {tid}: {status} CREATED — status={body.get('status')} adUnit={body.get('adUnitId')} token={'yes' if body.get('verificationToken') or body.get('token') else 'no'}")
    else:
        code = (body or {}).get("code") or (body or {}).get("title") or json.dumps(body)[:120]
        print(f"session {tid}: {status} — {code}")
