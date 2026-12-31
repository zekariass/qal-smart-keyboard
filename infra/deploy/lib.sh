#!/usr/bin/env bash
# Shared helpers for the Zekey deploy scripts (sourced, not run). Bash 4+, GNU userland, Docker Compose v2.24+.
#
# Layout on the VPS (override any of these from the environment, e.g. for a local test):
#   ZEKEY_HOME      /opt/zekey             data root, owned by the zekey user
#   ZEKEY_APP_DIR   <this repository>      git checkout of the public repository (/opt/zekey/app)
#   ZEKEY_ENV_FILE  $ZEKEY_HOME/zekey.env  settings (zekey.env.example)
#   ZEKEY_PROJECT   zekey                  Compose project name
#   ZEKEY_COMPOSE_OVERRIDE                 optional extra compose file (docker-compose.local-test.yml)
# shellcheck disable=SC2034  # variables are used by the scripts that source this file

ZEKEY_LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ZEKEY_HOME="${ZEKEY_HOME:-/opt/zekey}"
ZEKEY_APP_DIR="${ZEKEY_APP_DIR:-$(cd "$ZEKEY_LIB_DIR/../.." && pwd)}"
ZEKEY_ENV_FILE="${ZEKEY_ENV_FILE:-$ZEKEY_HOME/zekey.env}"
ZEKEY_PROJECT="${ZEKEY_PROJECT:-zekey}"
ZEKEY_SECRETS_DIR="${ZEKEY_SECRETS_DIR:-$ZEKEY_HOME/secrets}"
ZEKEY_BACKUP_DIR="${ZEKEY_BACKUP_DIR:-$ZEKEY_HOME/backups}"
ZEKEY_LOG_DIR="${ZEKEY_LOG_DIR:-$ZEKEY_HOME/logs}"
ZEKEY_VERSIONS_FILE="${ZEKEY_VERSIONS_FILE:-$ZEKEY_HOME/versions}"
export ZEKEY_ENV_FILE ZEKEY_SECRETS_DIR

# The version tag format accepted everywhere (git tag = image tag).
ZEKEY_VERSION_RE='^v[0-9A-Za-z][0-9A-Za-z._-]{0,62}$'

info() { printf '[zekey] %s\n' "$*"; }
warn() { printf '[zekey] WARNING: %s\n' "$*" >&2; }
die() { printf '[zekey] ERROR: %s\n' "$1" >&2; exit "${2:-1}"; }

# Value of KEY in the env file (last occurrence, surrounding quotes removed). Never sourced: values are data.
env_get() {
  local key="$1" line val=""
  [[ -r "$ZEKEY_ENV_FILE" ]] || { printf ''; return 0; }
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    [[ "$line" == "$key="* ]] || continue
    val="${line#*=}"
  done < "$ZEKEY_ENV_FILE"
  if [[ ${#val} -ge 2 && ( ( "${val:0:1}" == '"' && "${val: -1}" == '"' ) || ( "${val:0:1}" == "'" && "${val: -1}" == "'" ) ) ]]; then
    val="${val:1:${#val}-2}"
  fi
  printf '%s' "$val"
}

# Names of settings whose value still contains CHANGE_ME (comments ignored).
env_placeholders() {
  [[ -r "$ZEKEY_ENV_FILE" ]] || return 0
  sed -e 's/\r$//' "$ZEKEY_ENV_FILE" | grep -E '^[A-Za-z_][A-Za-z0-9_]*=.*CHANGE_ME' | cut -d= -f1 || true
}

require_env_file() {
  [[ -f "$ZEKEY_ENV_FILE" ]] || die "settings file $ZEKEY_ENV_FILE is missing: run install.sh first"
  [[ -r "$ZEKEY_ENV_FILE" ]] || die "cannot read $ZEKEY_ENV_FILE (run this as the zekey user: sudo -u zekey ...)"
  local left
  left="$(env_placeholders)"
  if [[ -n "$left" ]]; then
    die "these settings in $ZEKEY_ENV_FILE still say CHANGE_ME: $(echo "$left" | tr '\n' ' ')"
  fi
}

image_repo() {
  local repo
  repo="$(env_get ZEKEY_IMAGE_REPO)"
  [[ -n "$repo" ]] || die "ZEKEY_IMAGE_REPO is not set in $ZEKEY_ENV_FILE"
  printf '%s' "$repo"
}

# --- version history: one line per deployed version, newest last: <utc time> TAB <version> TAB <schema> TAB <rollback point>
current_version() {
  [[ -s "$ZEKEY_VERSIONS_FILE" ]] || return 0
  tail -n 1 "$ZEKEY_VERSIONS_FILE" | cut -f2
}
previous_version() {
  [[ -s "$ZEKEY_VERSIONS_FILE" ]] || return 0
  local n
  n="$(wc -l < "$ZEKEY_VERSIONS_FILE")"
  (( n >= 2 )) || return 0
  sed -n "$((n - 1))p" "$ZEKEY_VERSIONS_FILE" | cut -f2
}
history_field() { # history_field <column> : that column of the newest line
  [[ -s "$ZEKEY_VERSIONS_FILE" ]] || return 0
  tail -n 1 "$ZEKEY_VERSIONS_FILE" | cut -f"$1"
}
history_push() { # history_push <version> <schema> <rollback point or ->
  printf '%s\t%s\t%s\t%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "${2:--}" "${3:--}" >> "$ZEKEY_VERSIONS_FILE"
}
history_pop() {
  [[ -s "$ZEKEY_VERSIONS_FILE" ]] || return 0
  local tmp="$ZEKEY_VERSIONS_FILE.tmp"
  sed '$d' "$ZEKEY_VERSIONS_FILE" > "$tmp" && mv "$tmp" "$ZEKEY_VERSIONS_FILE"
}
event_log() { mkdir -p "$ZEKEY_LOG_DIR" && printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*" >> "$ZEKEY_LOG_DIR/deploy.log"; }

# --- docker compose with this project's files; ZEKEY_VERSION must be exported by the caller (or "none")
compose() {
  local files=(-f "$ZEKEY_APP_DIR/infra/deploy/docker-compose.yml")
  [[ -n "${ZEKEY_COMPOSE_OVERRIDE:-}" ]] && files+=(-f "$ZEKEY_COMPOSE_OVERRIDE")
  ZEKEY_VERSION="${ZEKEY_VERSION:-none}" docker compose -p "$ZEKEY_PROJECT" --env-file "$ZEKEY_ENV_FILE" "${files[@]}" "$@"
}

container_of() { compose ps -a -q "$1" 2>/dev/null | head -n 1; }

# health of a service's container: healthy | unhealthy | starting | running (no healthcheck) | exited | missing
service_health() {
  local id
  id="$(container_of "$1")"
  [[ -n "$id" ]] || { echo missing; return; }
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null || echo missing
}

# wait_healthy <service> <seconds>: 0 when healthy, 1 on timeout or when the container stopped
wait_healthy() {
  local svc="$1" limit="$2" waited=0 state
  while (( waited < limit )); do
    state="$(service_health "$svc")"
    case "$state" in
      healthy) info "$svc is healthy (${waited}s)"; return 0 ;;
      exited|dead|missing) warn "$svc is $state"; return 1 ;;
    esac
    (( waited % 30 == 0 )) && info "waiting for $svc to be healthy ($state, ${waited}s of ${limit}s)"
    sleep 5
    waited=$((waited + 5))
  done
  warn "$svc did not become healthy within ${limit}s (state: $(service_health "$svc"))"
  return 1
}

db_user() { local u; u="$(env_get ZEKEY_DB_USER)"; printf '%s' "${u:-zekey}"; }
pgdata_volume_exists() { docker volume inspect "${ZEKEY_PROJECT}_pgdata" >/dev/null 2>&1; }
postgres_running() { [[ "$(service_health postgres)" == healthy ]]; }

ensure_postgres() {
  postgres_running && return 0
  info "starting postgres"
  compose up -d postgres >/dev/null
  wait_healthy postgres 120 || die "postgres did not become healthy"
}

# psql -tA against the app database
db_query() { compose exec -T postgres psql -U "$(db_user)" -d qal -v ON_ERROR_STOP=1 -tAc "$1"; }

# Newest applied Flyway version in the live database ("" for an empty database).
schema_top() {
  local has
  has="$(db_query "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL" 2>/dev/null || echo f)"
  [[ "$has" == t ]] || { printf ''; return 0; }
  db_query "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1"
}

# Highest migration version in a git ref of the checkout (V44__x.sql -> 44, V1_2__x.sql -> 1.2).
migrations_max() {
  git -C "$ZEKEY_APP_DIR" ls-tree --name-only "$1" -- backend/src/main/resources/db/migration/ 2>/dev/null \
    | sed -n 's#.*/V\([0-9][0-9._]*\)__.*\.sql$#\1#p' | tr '_' '.' | sort -V | tail -n 1
}

# version_gt A B: true when Flyway version A is newer than B
version_gt() { [[ "$1" != "$2" && "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -n 1)" == "$1" ]]; }

# One deploy/rollback/backup/restore at a time. Child scripts inherit the lock (ZEKEY_LOCK_HELD).
take_lock() {
  [[ "${ZEKEY_LOCK_HELD:-}" == 1 ]] && return 0
  mkdir -p "$ZEKEY_HOME"
  if command -v flock >/dev/null 2>&1; then
    exec 9>"$ZEKEY_HOME/.lock"
    flock -w "${1:-600}" 9 || die "another Zekey deploy, rollback, backup or restore is running (lock $ZEKEY_HOME/.lock)"
  fi
  export ZEKEY_LOCK_HELD=1
}

# Re-run the calling script from a private copy of this folder, so a `git checkout` of /opt/zekey/app while it runs
# cannot change the script under bash's feet. ZEKEY_APP_DIR keeps pointing at the checkout.
run_from_copy() {
  [[ -n "${ZEKEY_RUNNING_COPY:-}" ]] && return 0
  local tmp script
  tmp="$(mktemp -d "${TMPDIR:-/tmp}/zekey-run.XXXXXX")"
  cp -p "$ZEKEY_LIB_DIR"/*.sh "$tmp"/
  script="$(basename "$0")"
  export ZEKEY_RUNNING_COPY="$tmp" ZEKEY_APP_DIR
  exec bash "$tmp/$script" "$@"
}
cleanup_copy() { [[ -n "${ZEKEY_RUNNING_COPY:-}" && -d "$ZEKEY_RUNNING_COPY" ]] && rm -rf "$ZEKEY_RUNNING_COPY"; return 0; }

# Images of a version: <repo>-server|-admin|-tools:<version>
image_of() { printf '%s-%s:%s' "$(image_repo)" "$1" "$2"; }

# pull_or_local <image>: pull; when the registry is unreachable fall back to a local copy
pull_or_local() {
  local img="$1"
  if docker pull -q "$img" >/dev/null 2>&1; then
    info "pulled $img"
  elif docker image inspect "$img" >/dev/null 2>&1; then
    warn "could not pull $img; using the copy already on this machine"
  else
    die "image $img is neither pullable nor present locally (did the Release workflow finish for this tag? is the GHCR package public?)"
  fi
}

tools_image() { printf '%s' "${ZEKEY_TOOLS_IMAGE:-$(image_of tools "$(current_version)")}"; }

# run a command in the tools image as the calling user (stdin/stdout piped); --offline: no network at all
tools_run() {
  local net="${ZEKEY_TOOLS_NETWORK:-bridge}"
  if [[ "${1:-}" == --offline ]]; then net=none; shift; fi
  docker run --rm -i --network "$net" --user "$(id -u):$(id -g)" "$@"
}
