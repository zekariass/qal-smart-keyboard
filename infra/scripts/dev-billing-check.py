# LOCAL DEV ONLY: end-to-end check of the billing options a direct-build client receives from the dev backend.
# Creates a throwaway guest (mock attestation), then prints market resolution, purchase flow, methods, products,
# and the guest's credit balance. Usage: python infra/scripts/dev-billing-check.py [base-url]
import json
import subprocess
import uuid
import sys

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8081"


def post(path, body, token=None):
    cmd = ["curl", "-s", "-X", "POST", BASE + path, "-H", "Content-Type: application/json"]
    if token:
        cmd += ["-H", "Authorization: Bearer " + token]
    cmd += ["-d", json.dumps(body)]
    out = subprocess.run(cmd, capture_output=True, text=True).stdout
    return json.loads(out) if out else {}


def get(path, token):
    out = subprocess.run(["curl", "-s", BASE + path, "-H", "Authorization: Bearer " + token],
                         capture_output=True, text=True).stdout
    return json.loads(out) if out else {}


nonce = post("/api/v1/auth/attestation-nonces", {"clientPlatform": "ANDROID"}).get("nonce")
if not nonce:
    print("FAIL: no attestation nonce (is the dev backend running with mock attestation?)")
    sys.exit(1)
r = post("/api/v1/auth/guest", {
    "platform": "ANDROID",
    "installationId": str(uuid.uuid4()),
    "attestation": {"provider": "PLAY_INTEGRITY",
                    "token": "mock-play-integrity.v1." + nonce + ".valid",
                    "nonce": nonce},
})
token = r.get("accessToken")
if not token:
    print("FAIL: guest auth:", r)
    sys.exit(1)
print("guest user:", r.get("user", {}).get("id", "?")[:8], "type:", r.get("user", {}).get("accountType"))

opts = get("/api/v1/billing/options?clientPlatform=ANDROID&distributionChannel=DIRECT_DOWNLOAD", token)
print("market:", opts.get("marketCountry"), "| flow:", opts.get("purchaseFlow"),
      "| uiAllowed:", opts.get("purchaseUiAllowed"))
print("methods:", [m.get("methodCode") for m in opts.get("paymentMethods", [])])
print("products:", [(p["productCode"], sorted(pr["billingPeriod"] for pr in p["prices"])) for p in opts.get("products", [])])
print("notice:", opts.get("notice"))

creds = get("/api/v1/me/credits", token)
print("credits:", creds)
