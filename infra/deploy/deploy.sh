#!/usr/bin/env bash
# Deploy one released version of Zekey (a git tag, e.g. v1.0.1) on this VPS. Run as the zekey user:
#
#   sudo -u zekey /opt/zekey/app/infra/deploy/deploy.sh v1.0.1
#   sudo -u zekey /opt/zekey/app/infra/deploy/deploy.sh --build v1.0.1   # GitHub/GHCR down: build here instead
#
# Images come from GHCR (built by .github/workflows/release.yml): <ZEKEY_IMAGE_REPO>-server|-admin|-tools:<tag>.
# The compose file and these scripts come from the git checkout /opt/zekey/app, which this script moves to the same
# tag first. A checkout (rather than copying files over SSH) keeps the compose file, the scripts and the images on
# exactly one version, lets rollback.sh read the old version's migrations from git, and needs nothing from the
# GitHub runner but one restricted SSH command.
#
# Steps: move the checkout to the tag -> pull the images (no downtime yet) -> stop the server -> encrypted backup +
# local rollback point (with the server stopped, so the backup misses nothing) -> start the new version -> wait for
# the server's healthcheck. If it does not become healthy, the previous version is put back by itself (and, when the
# new version had already changed the schema, the database is restored from the rollback point taken a minute earlier).
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

build=0
version=""
for a in "$@"; do
  case "$a" in
    --build) build=1 ;;
    -h|--help) sed -n '2,17p' "$0"; exit 0 ;;
    -*) die "unknown option: $a (see --help)" ;;
    *) [[ -z "$version" ]] || die "one version only"; version="$a" ;;
  esac
done
[[ -n "$version" ]] || die "usage: deploy.sh [--build] <version tag, e.g. v1.0.1>"
[[ "$version" =~ $ZEKEY_VERSION_RE ]] || die "not a release tag: $version (expected v1.2.3 or similar)"

health_timeout="${ZEKEY_HEALTH_TIMEOUT:-600}"

# ---- stage 1: move the checkout to the tag, then continue with that tag's own deploy script -----------------------
if [[ -z "${ZEKEY_DEPLOY_STAGE2:-}" ]]; then
  require_env_file
  take_lock 900
  mkdir -p "$ZEKEY_LOG_DIR"
  info "deploy $version requested ($(date -u +%Y-%m-%dT%H:%M:%SZ))"
  if [[ "${ZEKEY_SKIP_GIT:-}" != 1 ]]; then
    git -C "$ZEKEY_APP_DIR" fetch --quiet --force --tags origin || die "git fetch failed in $ZEKEY_APP_DIR"
    git -C "$ZEKEY_APP_DIR" rev-parse -q --verify "refs/tags/$version^{commit}" >/dev/null \
      || die "tag $version does not exist in the repository"
    git -C "$ZEKEY_APP_DIR" -c advice.detachedHead=false checkout --quiet --force --detach "refs/tags/$version"
    info "checkout $ZEKEY_APP_DIR is at $version ($(git -C "$ZEKEY_APP_DIR" rev-parse --short HEAD))"
  fi
  export ZEKEY_DEPLOY_STAGE2=1
  # The new version's script runs from a private copy (lib.sh run_from_copy), with the lock still held (fd 9).
  exec bash "$ZEKEY_APP_DIR/infra/deploy/deploy.sh" "$@"
fi

# ---- stage 2 ----------------------------------------------------------------------------------------------------
run_from_copy "$@"
require_env_file
take_lock 900

previous="$(current_version)"
# Until the new version is started, a failure leaves the old one running: put the checkout back to match it.
started=0
# shellcheck disable=SC2329  # called by the EXIT trap
on_exit() {
  local rc=$?
  if (( rc != 0 && started == 0 )) && [[ -n "$previous" && "${ZEKEY_SKIP_GIT:-}" != 1 ]]; then
    git -C "$ZEKEY_APP_DIR" -c advice.detachedHead=false checkout --quiet --force --detach "refs/tags/$previous" \
      && info "checkout back at $previous (still running)"
  fi
  cleanup_copy
  return "$rc"
}
trap on_exit EXIT
server_img="$(image_of server "$version")"
admin_img="$(image_of admin "$version")"
tools_img="$(image_of tools "$version")"
export ZEKEY_TOOLS_IMAGE="$tools_img"

# Settings that point at key files must find them in the secrets folder.
for setting in ZEKEY_CLOUD_KMS_CREDENTIALS_FILE ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE; do
  path="$(env_get "$setting")"
  [[ "$path" == /run/secrets/zekey/* ]] || continue
  host="$ZEKEY_SECRETS_DIR/${path#/run/secrets/zekey/}"
  [[ -e "$host" ]] || die "$setting=$path, but $host does not exist on the VPS"
done

# 1. images (the old version keeps serving meanwhile)
if (( build )); then
  info "--build: building the images here from $ZEKEY_APP_DIR (this takes a while and uses a lot of memory)"
  [[ -n "$(env_get ZEKEY_ADMIN_API_BASE_URL)" ]] || die "--build needs ZEKEY_ADMIN_API_BASE_URL in $ZEKEY_ENV_FILE"
  ZEKEY_VERSION="$version" compose build server admin
  docker build -q -t "$tools_img" "$ZEKEY_APP_DIR/infra/deploy/tools" >/dev/null
else
  for img in "$server_img" "$admin_img" "$tools_img"; do pull_or_local "$img"; done
fi

# 2. backup with the old server stopped
schema_before=""
rollback_point="-"
if pgdata_volume_exists; then
  export ZEKEY_VERSION="${previous:-none}"
  ensure_postgres
  schema_before="$(schema_top)"
  if [[ -n "$schema_before" ]]; then
    info "stopping the running server (${previous:-unknown version}) for the pre-update backup"
    compose stop server >/dev/null 2>&1 || true
    rollback_point="$ZEKEY_BACKUP_DIR/rollback-point-$version.dump"
    rc=0
    "$ZEKEY_LIB_DIR/backup.sh" --reason "pre-$version" --rollback-point "$rollback_point" || rc=$?
    if (( rc != 0 && rc != 2 )); then
      if [[ -n "$previous" ]]; then
        warn "pre-update backup failed: starting $previous again"
        compose up -d server >/dev/null || true
      fi
      die "pre-update backup failed; nothing was changed"
    fi
  fi
else
  info "first deploy: no database yet, so no backup"
fi

# 3. start the new version
export ZEKEY_VERSION="$version"
started=1
info "starting $version"
healthy=0
if compose up -d --remove-orphans; then
  wait_healthy server "$health_timeout" && healthy=1
else
  warn "docker compose could not start $version"
fi
if (( healthy )); then
  for svc in admin cloudflared; do
    state="$(service_health "$svc")"
    [[ "$state" == missing ]] && continue
    wait_healthy "$svc" 120 || warn "$svc is not healthy: docker compose -p $ZEKEY_PROJECT logs $svc"
  done
  schema_after="$(schema_top)"
  if [[ "$previous" == "$version" ]]; then
    info "$version was already the current version: restarted, history unchanged"
  else
    history_push "$version" "$schema_after" "$rollback_point"
  fi
  event_log "deploy $version ok (from ${previous:-nothing}, schema ${schema_before:-empty} -> $schema_after)"
  # keep only the newest rollback point
  find "$ZEKEY_BACKUP_DIR" -maxdepth 1 -name 'rollback-point-*.dump' ! -path "$rollback_point" -delete 2>/dev/null || true
  # remove the images of versions that dropped out of the last three in the history (others are left alone)
  keep_versions=" $(tail -n 3 "$ZEKEY_VERSIONS_FILE" | cut -f2 | tr '\n' ' ') "
  repo="$(image_repo)"
  while read -r old_version; do
    [[ "$keep_versions" == *" $old_version "* ]] && continue
    for kind in server admin tools; do docker image rm "$repo-$kind:$old_version" >/dev/null 2>&1 || true; done
  done < <(cut -f2 "$ZEKEY_VERSIONS_FILE" | sort -u)
  info "deployed $version (schema ${schema_before:-empty} -> $schema_after)"
  compose ps
  exit 0
fi

# 4. not healthy: put the previous version back
warn "$version did not become healthy. Last server log lines:"
compose logs --no-color --tail 60 server >&2 || true
event_log "deploy $version FAILED health check"
if [[ -z "$previous" ]]; then
  die "first deploy failed and there is no previous version to go back to; fix the cause (log above) and deploy again"
fi
info "putting $previous back"
compose stop server >/dev/null 2>&1 || true
schema_now="$(schema_top)"
if [[ "$schema_now" != "$schema_before" && "$rollback_point" != "-" ]]; then
  warn "$version changed the schema ($schema_before -> $schema_now): restoring the pre-update rollback point"
  "$ZEKEY_LIB_DIR/restore.sh" --yes --no-start --no-safety-backup "$rollback_point"
fi
if [[ "${ZEKEY_SKIP_GIT:-}" != 1 ]]; then
  git -C "$ZEKEY_APP_DIR" -c advice.detachedHead=false checkout --quiet --force --detach "refs/tags/$previous"
fi
export ZEKEY_VERSION="$previous"
if compose up -d --remove-orphans && wait_healthy server "$health_timeout"; then
  event_log "deploy $version failed; $previous restored"
  die "deploy of $version FAILED; $previous is running again (schema $(schema_top))"
fi
event_log "deploy $version failed; $previous did not become healthy either"
die "deploy of $version FAILED and $previous did not come back healthy either: docker compose -p $ZEKEY_PROJECT logs server"
