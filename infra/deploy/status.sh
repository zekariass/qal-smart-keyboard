#!/usr/bin/env bash
# Zekey at a glance: version, containers and health, memory per container, free disk, newest backup.
#   sudo -u zekey /opt/zekey/app/infra/deploy/status.sh
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

export ZEKEY_VERSION="${ZEKEY_VERSION:-$(current_version)}"
problems=0
prev="$(previous_version)"
echo "Version:  ${ZEKEY_VERSION:-none deployed} (previous: ${prev:-none})"
echo
echo "Containers:"
for svc in postgres server admin cloudflared; do
  state="$(service_health "$svc")"
  printf '  %-12s %s\n' "$svc" "$state"
  [[ "$state" == healthy ]] || problems=1
done
echo
echo "Memory (used / limit):"
ids="$(compose ps -q 2>/dev/null || true)"
if [[ -n "$ids" ]]; then
  # shellcheck disable=SC2086  # one id per word
  docker stats --no-stream --format '  {{.Name}}\t{{.MemUsage}}\t{{.CPUPerc}} CPU' $ids
fi
echo
avail_kb="$(df -Pk "$ZEKEY_HOME" | awk 'NR==2 {print $4}')"
avail_gb=$((avail_kb / 1024 / 1024))
echo "Free disk on $ZEKEY_HOME: ${avail_gb} GB ($(docker system df --format '{{.Type}} {{.Size}}' 2>/dev/null | tr '\n' ',' | sed 's/,$//; s/,/, /g'))"
if (( avail_gb < 5 )); then
  echo "  WARNING: less than 5 GB free (backups, images and logs need room)"
  problems=1
fi
echo
newest="$(find "$ZEKEY_BACKUP_DIR" -maxdepth 1 -name 'zekey-*.dump.age' -printf '%T@ %f\n' 2>/dev/null | sort -n | tail -n 1)"
if [[ -z "$newest" ]]; then
  echo "Backups:  none in $ZEKEY_BACKUP_DIR"
  problems=1
else
  age_h=$(( ($(date +%s) - ${newest%%.*}) / 3600 ))
  echo "Backups:  newest ${newest#* } (${age_h} h old); $(cut -f3 "$ZEKEY_BACKUP_DIR/last-success" 2>/dev/null || echo 'upload unknown')"
  if (( age_h > 26 )); then
    echo "  WARNING: the newest backup is older than a day (cron: crontab -u zekey -l; log: $ZEKEY_LOG_DIR/backup.log)"
    problems=1
  fi
fi
exit "$problems"
