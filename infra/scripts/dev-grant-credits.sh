#!/usr/bin/env bash
# LOCAL DEVELOPMENT ONLY: grant AI credits to a dev account in the compose Postgres.
#
#   infra/scripts/dev-grant-credits.sh <+E164 phone | user-uuid> <units> [expiry-days=0]
#
# Example: infra/scripts/dev-grant-credits.sh +251911223344 100 30   -> 100 credits expiring in 30 days.
# units accepts decimals (e.g. 2.5); expiry-days 0 (the default) means the lot never expires.
# Inserts a GRANT lot into ai_credit_lots (sql/dev-grant-credits.sql), creating the credit account when missing.
# A phone number is resolved through users.phone_e164; otherwise pass the user id (the `sub` claim of the access
# token). Guest users can be credited the same way once they exist (auto-guest creates them on first AI use).
# Refuses unless the container compose-postgres-1 is running with host port 5434 (the local compose database).
# The app reads the balance on the plans/credits screen and in the keyboard quota hints; reopen the screen to refresh.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
container="compose-postgres-1"
if [[ $# -lt 2 || $# -gt 3 ]]; then
  sed -n '2,11p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//' >&2
  exit 64
fi
target="$1"; units="$2"; days="${3:-0}"

[[ "$units" =~ ^[0-9]+(\.[0-9]{1,6})?$ ]] || { echo "units must be a positive decimal number, got '$units'." >&2; exit 64; }
[[ "$days" =~ ^[0-9]{1,4}$ ]] || { echo "expiry-days must be a non-negative integer (max 9999, 0 = no expiry)." >&2; exit 64; }

# --- guard: only the local compose database ------------------------------------------------------------------------
if [[ "$(docker inspect -f '{{.State.Running}}' "$container" 2>/dev/null || true)" != "true" ]]; then
  echo "REFUSING: container $container is not running (this script only touches the local compose Postgres)." >&2
  exit 2
fi
if ! docker port "$container" 5432/tcp 2>/dev/null | grep -q ':5434$'; then
  echo "REFUSING: $container does not publish host port 5434; not the local compose database." >&2
  exit 2
fi
psql_() { MSYS_NO_PATHCONV=1 docker exec -i "$container" psql -U qal -d qal -v ON_ERROR_STOP=1 -X -q "$@"; }

# --- resolve the user ----------------------------------------------------------------------------------------------
if [[ "$target" =~ ^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$ ]]; then
  user_id="${target,,}"
elif [[ "$target" =~ ^\+[1-9][0-9]{6,14}$ ]]; then
  user_id="$(psql_ -tA -v "phone=$target" <<< "SELECT id FROM users WHERE phone_e164 = :'phone' AND deleted_at IS NULL;")"
  if [[ -z "$user_id" ]]; then
    echo "No registered user with phone $target. Sign in on the device first, or pass the user id (the 'sub' claim of the access token)." >&2
    exit 1
  fi
else
  echo "'$target' is neither a +E164 phone number nor a user UUID." >&2
  exit 64
fi
exists="$(psql_ -tA -v "uid=$user_id" <<< "SELECT count(*) FROM users WHERE id = :'uid'::uuid;")"
[[ "$exists" == "1" ]] || { echo "No user with id $user_id." >&2; exit 1; }

psql_ -tA -F ' | ' -v "user_id=$user_id" -v "units=$units" -v "days=$days" -f - < "$here/sql/dev-grant-credits.sql" \
  | while IFS= read -r row; do echo "Granted $units credit(s) to $user_id: lot $row"; done
cat <<'MSG'
Note: credit costs per feature are configured in feature_catalog.credit_cost_per_unit (pay-per-use on any plan,
including FREE). Reopen the plans/credits screen in the app to see the new balance; the keyboard's AI grid quota
hint picks it up on the next refresh (~5 min or panel reopen).
MSG
