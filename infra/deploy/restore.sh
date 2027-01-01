#!/usr/bin/env bash
# Restore a Zekey database backup.
#
#   restore.sh --test <backup> [--key <age identity file>]   restore into a throwaway database, check it, remove it
#   restore.sh <backup> [--key <age identity file>]          REPLACE the live database (asks you to type RESTORE)
#
# <backup> is an encrypted zekey-*.dump.age (needs --key: the age PRIVATE key, which lives off the VPS; copy it in only
# for the restore and delete it afterwards) or an unencrypted .dump (a deploy rollback point).
# Live restore: takes a safety backup of the current database first, stops the server, recreates database qal,
# restores, and starts the server again. Options: --yes (no question; for rollback.sh), --no-start (leave the server
# stopped), --no-safety-backup.
# Monthly restore test: copy the newest backup and your key to the VPS (or any machine with Docker and this folder),
# run --test, then delete the key copy.
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

test_mode=0 key="" file="" yes=0 start=1 safety=1
while (($#)); do
  case "$1" in
    --test) test_mode=1; shift ;;
    --key) key="${2:?--key needs the age identity file}"; shift 2 ;;
    --yes) yes=1; shift ;;
    --no-start) start=0; shift ;;
    --no-safety-backup) safety=0; shift ;;
    -h|--help) sed -n '2,15p' "$0"; exit 0 ;;
    -*) die "unknown option: $1 (see --help)" ;;
    *) [[ -z "$file" ]] || die "only one backup file, please"; file="$1"; shift ;;
  esac
done
[[ -n "$file" ]] || die "which backup? restore.sh [--test] <backup file> [--key <age identity file>]"
[[ -f "$file" && -r "$file" ]] || die "cannot read $file"
case "$file" in
  *.age) [[ -n "$key" ]] || die "$file is encrypted: give the age private key with --key <file>"
         [[ -r "$key" ]] || die "cannot read the key file $key" ;;
  *.dump) key="" ;;
  *) die "expected a .dump.age (encrypted) or .dump file" ;;
esac

if [[ -n "$key" ]]; then
  if [[ -n "${ZEKEY_TOOLS_IMAGE:-}" || -n "$(current_version)" ]]; then
    tools="$(tools_image)"
  else
    die "no deployed version in $ZEKEY_VERSIONS_FILE, so the tools image is unknown (set ZEKEY_TOOLS_IMAGE)"
  fi
  docker image inspect "$tools" >/dev/null 2>&1 || pull_or_local "$tools"
  # (pwd -W: Windows form under Git Bash, for local tests; plain pwd elsewhere)
  key_abs="$(cd "$(dirname "$key")" && { pwd -W 2>/dev/null || pwd; })/$(basename "$key")"
fi

# the backup as a plain pg_dump stream on stdout
stream() {
  if [[ -n "$key" ]]; then
    tools_run --offline --mount "type=bind,source=$key_abs,target=/run/age-key,readonly" "$tools" \
      age -d -i /run/age-key < "$file"
  else
    cat "$file"
  fi
}

pg_image="$(env_get ZEKEY_POSTGRES_IMAGE)"; pg_image="${pg_image:-postgres:18}"

if (( test_mode )); then
  name="zekey-restore-test-$$"
  pw="$(head -c 18 /dev/urandom | base64 | tr -d '/+=')"
  # shellcheck disable=SC2329  # called by the EXIT trap
  cleanup() { docker rm -f "$name" >/dev/null 2>&1 || true; }
  trap cleanup EXIT
  info "restore test of $(basename "$file") into a throwaway $pg_image container ($name, no network)"
  docker run -d --name "$name" --network none --memory 768m -e POSTGRES_USER=zekey -e POSTGRES_DB=qal \
    -e POSTGRES_PASSWORD="$pw" "$pg_image" >/dev/null
  for _ in $(seq 1 60); do
    docker exec "$name" pg_isready -U zekey -d qal -q 2>/dev/null && break
    sleep 2
  done
  # the entrypoint restarts postgres once after init; wait for the final server
  sleep 3
  for _ in $(seq 1 30); do docker exec "$name" pg_isready -U zekey -d qal -q 2>/dev/null && break; sleep 2; done
  start_t=$SECONDS
  stream | docker exec -i "$name" pg_restore -U zekey -d qal --no-owner --exit-on-error
  q() { docker exec "$name" psql -U zekey -d qal -v ON_ERROR_STOP=1 -tAc "$1"; }
  tables="$(q "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'")"
  schema="$(q "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1")"
  users="$(q "SELECT count(*) FROM users")"
  failed="$(q "SELECT count(*) FROM flyway_schema_history WHERE NOT success")"
  info "restored in $((SECONDS - start_t))s: $tables tables, schema version $schema, $users accounts, $failed failed migrations"
  (( tables >= 80 )) || die "restore test FAILED: only $tables tables"
  [[ "$failed" == 0 ]] || die "restore test FAILED: the backup records failed migrations"
  info "restore test PASSED"
  exit 0
fi

# --- live restore ------------------------------------------------------------------------------------------------
[[ -r "$ZEKEY_ENV_FILE" ]] || die "cannot read $ZEKEY_ENV_FILE"
take_lock 1800
export ZEKEY_VERSION="${ZEKEY_VERSION:-$(current_version)}"
cat <<EOF

  !!!  This REPLACES the live Zekey database (project $ZEKEY_PROJECT, database qal) with:
  !!!    $file
  !!!  Everything written since that backup was taken (sign-ups, purchases, settings) is LOST.
  !!!  A safety backup of the current database is taken first$( ((safety)) || echo " -- NOT, --no-safety-backup was given" ).

EOF
if (( ! yes )); then
  [[ -t 0 ]] || die "no terminal to confirm on; run it interactively (or pass --yes)"
  read -r -p "Type RESTORE to continue: " answer
  [[ "$answer" == RESTORE ]] || die "not confirmed; nothing changed"
fi

ensure_postgres
if (( safety )); then
  rc=0
  "$ZEKEY_LIB_DIR/backup.sh" --reason pre-restore || rc=$?
  (( rc == 0 || rc == 2 )) || die "safety backup failed; nothing changed (use --no-safety-backup to skip it)"
fi

was_running=0
[[ "$(service_health server)" =~ ^(healthy|starting|unhealthy|running)$ ]] && was_running=1
info "stopping the server"
compose stop server >/dev/null 2>&1 || true

user="$(db_user)"
info "recreating database qal"
compose exec -T postgres dropdb -U "$user" --force --if-exists qal
compose exec -T postgres createdb -U "$user" -O "$user" qal
info "restoring $(basename "$file")"
stream | compose exec -T postgres pg_restore -U "$user" -d qal --no-owner --role="$user" --exit-on-error
info "restored: schema version $(schema_top), $(db_query 'SELECT count(*) FROM users') accounts"
event_log "restore $(basename "$file")"

if (( start )) && [[ -n "$ZEKEY_VERSION" ]]; then
  info "starting the server ($ZEKEY_VERSION)"
  compose up -d server >/dev/null
  wait_healthy server 600 || die "the server did not become healthy after the restore: docker compose -p $ZEKEY_PROJECT logs server"
elif (( was_running )); then
  info "the server stays stopped (--no-start)"
fi
info "restore done"
