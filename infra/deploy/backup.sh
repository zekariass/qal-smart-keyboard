#!/usr/bin/env bash
# Encrypted PostgreSQL backup of the Zekey database.
#
#   backup.sh [--reason NAME] [--rollback-point FILE] [--no-upload]
#
# pg_dump (custom format, compressed) inside the postgres container -> checked with pg_restore --list -> encrypted
# with age to the PUBLIC key(s) in ZEKEY_BACKUP_AGE_RECIPIENT -> /opt/zekey/backups/zekey-<UTC time>-<reason>.dump.age
# -> the newest ZEKEY_BACKUP_KEEP (7) kept -> uploaded to the S3-compatible bucket (Cloudflare R2) when configured.
# The VPS holds only the public key, so neither it nor anyone who copies its disk can read the backups.
# --rollback-point FILE also keeps the unencrypted dump at FILE (deploy.sh does this for a quick, key-free rollback;
# it holds the same data as the live database on the same disk and is replaced by the next deploy).
#
# Nightly, as the zekey user (crontab -u zekey -e), before the 03:30 UTC KMS re-wrap job:
#   30 2 * * * /opt/zekey/app/infra/deploy/backup.sh >> /opt/zekey/logs/backup.log 2>&1
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

reason=nightly
rollback_point=""
upload=1
while (($#)); do
  case "$1" in
    --reason) reason="${2:?--reason needs a value}"; shift 2 ;;
    --rollback-point) rollback_point="${2:?--rollback-point needs a file}"; shift 2 ;;
    --no-upload) upload=0; shift ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) die "unknown argument: $1 (see --help)" ;;
  esac
done
[[ "$reason" =~ ^[A-Za-z0-9._-]{1,64}$ ]] || die "--reason may only contain letters, digits, . _ -"

[[ -r "$ZEKEY_ENV_FILE" ]] || die "cannot read $ZEKEY_ENV_FILE"
take_lock 1800

recipients="$(env_get ZEKEY_BACKUP_AGE_RECIPIENT)"
[[ "$recipients" == age1* ]] || die "ZEKEY_BACKUP_AGE_RECIPIENT must be an age public key (age1...); make one with age-keygen on your own computer"
age_args=()
IFS=',' read -r -a keys <<< "$recipients"
for k in "${keys[@]}"; do
  k="${k//[[:space:]]/}"
  [[ "$k" =~ ^age1[0-9a-z]{58}$ ]] || die "not an age public key in ZEKEY_BACKUP_AGE_RECIPIENT: ${k:0:12}..."
  age_args+=(-r "$k")
done
keep="$(env_get ZEKEY_BACKUP_KEEP)"; keep="${keep:-7}"
[[ "$keep" =~ ^[0-9]+$ && "$keep" -ge 1 ]] || die "ZEKEY_BACKUP_KEEP must be a whole number >= 1"

if [[ -z "${ZEKEY_TOOLS_IMAGE:-}" && -z "$(current_version)" ]]; then
  die "no deployed version in $ZEKEY_VERSIONS_FILE, so the tools image is unknown (set ZEKEY_TOOLS_IMAGE)"
fi
tools="$(tools_image)"
docker image inspect "$tools" >/dev/null 2>&1 || pull_or_local "$tools"

export ZEKEY_VERSION="${ZEKEY_VERSION:-$(current_version)}"
postgres_running || die "postgres is not running (docker compose -p $ZEKEY_PROJECT ps)"

umask 077
mkdir -p "$ZEKEY_BACKUP_DIR"
stamp="$(date -u +%Y%m%dT%H%M%SZ)"
name="zekey-$stamp-$reason.dump.age"
plain="$ZEKEY_BACKUP_DIR/.zekey-$stamp-$reason.dump.partial"
crypt="$ZEKEY_BACKUP_DIR/.$name.partial"
trap 'rm -f "$plain" "$crypt"' EXIT

info "backup $name: dumping database qal"
start=$SECONDS
compose exec -T postgres pg_dump -U "$(db_user)" -d qal --format=custom --compress=6 > "$plain"
[[ -s "$plain" ]] || die "pg_dump wrote nothing"
compose exec -T postgres pg_restore --list < "$plain" > /dev/null || die "the dump does not read back (pg_restore --list failed)"
tables="$(compose exec -T postgres pg_restore --list < "$plain" | grep -c ' TABLE DATA ' || true)"

tools_run --offline "$tools" age "${age_args[@]}" < "$plain" > "$crypt"
[[ -s "$crypt" ]] || die "age wrote nothing"
mv "$crypt" "$ZEKEY_BACKUP_DIR/$name"
if [[ -n "$rollback_point" ]]; then
  mv "$plain" "$rollback_point"
  info "rollback point (unencrypted, for rollback.sh): $rollback_point"
fi
size="$(du -h "$ZEKEY_BACKUP_DIR/$name" | cut -f1)"
info "encrypted backup written: $ZEKEY_BACKUP_DIR/$name ($size, $tables tables with data, $((SECONDS - start))s)"

# keep the newest $keep encrypted backups
mapfile -t old < <(find "$ZEKEY_BACKUP_DIR" -maxdepth 1 -name 'zekey-*.dump.age' -printf '%f\n' | sort -r | tail -n +"$((keep + 1))")
for f in "${old[@]}"; do rm -f "$ZEKEY_BACKUP_DIR/$f"; info "removed old local backup $f"; done

uploaded="no"
bucket="$(env_get ZEKEY_BACKUP_S3_BUCKET)"
endpoint="$(env_get ZEKEY_BACKUP_S3_ENDPOINT)"
if (( upload )) && [[ -n "$bucket" && -n "$endpoint" ]]; then
  prefix="$(env_get ZEKEY_BACKUP_S3_PREFIX)"; prefix="${prefix:-postgres}"
  region="$(env_get ZEKEY_BACKUP_S3_REGION)"
  AWS_ACCESS_KEY_ID="$(env_get ZEKEY_BACKUP_S3_ACCESS_KEY)"
  AWS_SECRET_ACCESS_KEY="$(env_get ZEKEY_BACKUP_S3_SECRET_KEY)"
  AWS_DEFAULT_REGION="${region:-auto}"
  # R2 does not support every checksum mode of newer AWS CLIs; only send what the API requires.
  AWS_REQUEST_CHECKSUM_CALCULATION=when_required
  AWS_RESPONSE_CHECKSUM_VALIDATION=when_required
  export AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_DEFAULT_REGION AWS_REQUEST_CHECKSUM_CALCULATION AWS_RESPONSE_CHECKSUM_VALIDATION
  info "uploading to s3://$bucket/$prefix/$name"
  if tools_run -e AWS_ACCESS_KEY_ID -e AWS_SECRET_ACCESS_KEY -e AWS_DEFAULT_REGION \
       -e AWS_REQUEST_CHECKSUM_CALCULATION -e AWS_RESPONSE_CHECKSUM_VALIDATION "$tools" \
       aws s3 cp --only-show-errors --endpoint-url "$endpoint" - "s3://$bucket/$prefix/$name" < "$ZEKEY_BACKUP_DIR/$name"; then
    uploaded="yes"
  else
    warn "upload failed: the backup exists only on this VPS ($ZEKEY_BACKUP_DIR/$name)"
  fi
elif (( upload )); then
  warn "no off-site copy: ZEKEY_BACKUP_S3_BUCKET / ZEKEY_BACKUP_S3_ENDPOINT are not set"
fi

printf '%s\t%s\t%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$name" "uploaded=$uploaded" > "$ZEKEY_BACKUP_DIR/last-success"
info "backup done (uploaded: $uploaded)"
[[ "$uploaded" == yes || $upload -eq 0 || -z "$bucket" ]] || exit 2
