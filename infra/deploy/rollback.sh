#!/usr/bin/env bash
# Go back to the previously deployed Zekey version (the line before the last in /opt/zekey/versions). As zekey:
#
#   sudo -u zekey /opt/zekey/app/infra/deploy/rollback.sh                    # stops if the schema moved (see below)
#   sudo -u zekey /opt/zekey/app/infra/deploy/rollback.sh --restore-backup   # ...and then restores the backup
#
# Database migrations (Flyway) only go forward. If the current version applied migrations the previous version does
# not know (newest version in flyway_schema_history > newest V*.sql in the previous tag), the old code may not work
# on the new schema. Then rollback.sh stops and explains, unless:
#   --restore-backup   restore the database as it was just before the current version was deployed (the local
#                      rollback point; or --backup <file> [--key <age identity>]). Everything written since that
#                      deploy is LOST. On a terminal you are asked instead.
#   --keep-schema      start the old version on the newer schema anyway (only when you know the migrations are
#                      backward compatible, e.g. they only added tables or nullable columns).
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
run_from_copy "$@"
trap cleanup_copy EXIT

restore=0 keep_schema=0 backup="" key=""
while (($#)); do
  case "$1" in
    --restore-backup) restore=1; shift ;;
    --keep-schema) keep_schema=1; shift ;;
    --backup) backup="${2:?--backup needs a file}"; shift 2 ;;
    --key) key="${2:?--key needs a file}"; shift 2 ;;
    -h|--help) sed -n '2,15p' "$0"; exit 0 ;;
    *) die "unknown argument: $1 (see --help)" ;;
  esac
done
(( restore && keep_schema )) && die "--restore-backup and --keep-schema exclude each other"

require_env_file
take_lock 900
current="$(current_version)"
previous="$(previous_version)"
[[ -n "$current" ]] || die "no deployed version recorded in $ZEKEY_VERSIONS_FILE"
[[ -n "$previous" ]] || die "only one version ($current) was ever deployed: there is nothing to go back to"
[[ "$previous" =~ $ZEKEY_VERSION_RE ]] || die "unexpected version in $ZEKEY_VERSIONS_FILE: $previous"
info "rollback: $current -> $previous"

export ZEKEY_VERSION="$current"
ensure_postgres
db_top="$(schema_top)"
if [[ "${ZEKEY_SKIP_GIT:-}" != 1 ]]; then
  git -C "$ZEKEY_APP_DIR" rev-parse -q --verify "refs/tags/$previous^{commit}" >/dev/null \
    || git -C "$ZEKEY_APP_DIR" fetch --quiet --force --tags origin
fi
old_max="$(migrations_max "refs/tags/$previous")"
[[ -n "$old_max" ]] || die "cannot read the migrations of $previous from git (tag missing in $ZEKEY_APP_DIR?)"
info "database schema: $db_top; newest migration $previous knows: $old_max"

do_restore=0
if [[ -n "$db_top" ]] && version_gt "$db_top" "$old_max"; then
  point="$(history_field 4)"
  [[ -n "$backup" ]] && point="$backup"
  cat >&2 <<EOF

  The database schema ($db_top) is newer than what $previous knows ($old_max): $current applied migrations
  that $previous has never seen, and they cannot be undone. Choices:
    1. restore the backup taken just before $current was deployed: rollback.sh --restore-backup
       Everything written since that deploy (sign-ups, purchases, settings) is LOST.
       Backup: ${point:-none recorded}
    2. keep the schema and start $previous on it anyway: rollback.sh --keep-schema
       Only when you know these migrations are backward compatible.
    3. do nothing, and deploy a fixed version instead.

EOF
  if (( restore )); then
    do_restore=1
  elif (( keep_schema )); then
    warn "--keep-schema: starting $previous on schema $db_top"
  elif [[ -t 0 ]]; then
    read -r -p "Type RESTORE to restore the backup (data since that deploy is lost), anything else to stop: " answer
    [[ "$answer" == RESTORE ]] || die "stopped; nothing changed" 3
    do_restore=1
  else
    die "stopped; nothing changed (choose --restore-backup or --keep-schema)" 3
  fi
  if (( do_restore )); then
    [[ -n "$point" && "$point" != "-" && -f "$point" ]] \
      || die "no backup to restore: $point is missing. Give one with --backup <zekey-...-pre-$current.dump.age> --key <age identity>"
    [[ "$point" != *.age || -n "$key" ]] || die "$point is encrypted: add --key <age identity file>"
  fi
fi

# images of the previous version (normally still on this machine)
for kind in server admin tools; do
  img="$(image_of "$kind" "$previous")"
  docker image inspect "$img" >/dev/null 2>&1 || pull_or_local "$img"
done

info "stopping $current"
compose stop server >/dev/null 2>&1 || true
if (( do_restore )); then
  key_args=()
  [[ -n "$key" ]] && key_args=(--key "$key")
  ZEKEY_TOOLS_IMAGE="$(image_of tools "$previous")" \
    "$ZEKEY_LIB_DIR/restore.sh" --yes --no-start ${key_args[@]+"${key_args[@]}"} "$point"
fi

if [[ "${ZEKEY_SKIP_GIT:-}" != 1 ]]; then
  git -C "$ZEKEY_APP_DIR" -c advice.detachedHead=false checkout --quiet --force --detach "refs/tags/$previous"
fi
export ZEKEY_VERSION="$previous"
compose up -d --remove-orphans
if ! wait_healthy server "${ZEKEY_HEALTH_TIMEOUT:-600}"; then
  compose logs --no-color --tail 60 server >&2 || true
  event_log "rollback $current -> $previous FAILED health check"
  die "$previous did not become healthy (log above). The history still lists $current as current."
fi
history_pop
event_log "rollback $current -> $previous ok (schema $(schema_top)$( ((do_restore)) && echo ', backup restored'))"
info "rolled back to $previous (schema $(schema_top))"
compose ps
