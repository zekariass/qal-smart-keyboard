#!/usr/bin/env bash
# Forced command for the GitHub deploy key (~zekey/.ssh/authorized_keys; install.sh prints the exact line):
#
#   command="/opt/zekey/app/infra/deploy/ssh-gate.sh",no-port-forwarding,no-X11-forwarding,no-agent-forwarding,no-pty ssh-ed25519 AAAA... zekey-github-deploy
#
# Whatever the client asks to run arrives in SSH_ORIGINAL_COMMAND; only these are carried out:
#   deploy <tag>                    -> deploy.sh <tag>
#   rollback [--restore-backup]     -> rollback.sh [--restore-backup]
#   status                          -> status.sh
# Why: the zekey user is in the docker group, which is as powerful as root on this VPS (it can start a container
# that mounts /). The key stored in GitHub therefore must not open a shell. With this gate a leaked key can only
# redeploy or roll back released versions. What it cannot prevent: a deploy runs the code of the tag it is given, so
# protect the tags (GitHub: rules for v* tags) and keep the "production" environment's required reviewer.
set -euo pipefail
dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
deny() { echo "zekey ssh-gate: refused: ${SSH_ORIGINAL_COMMAND:-<no command>}" >&2; logger -t zekey-ssh-gate "refused: ${SSH_ORIGINAL_COMMAND:-}" 2>/dev/null || true; exit 126; }

cmd="${SSH_ORIGINAL_COMMAND:-}"
[[ "$cmd" =~ ^[A-Za-z0-9\ ._-]{1,100}$ ]] || deny
read -r -a words <<< "$cmd"
logger -t zekey-ssh-gate "accepted: $cmd" 2>/dev/null || true
case "${words[0]:-}" in
  deploy)
    [[ ${#words[@]} -eq 2 && "${words[1]}" =~ ^v[0-9A-Za-z][0-9A-Za-z._-]{0,62}$ ]] || deny
    exec "$dir/deploy.sh" "${words[1]}" ;;
  rollback)
    if [[ ${#words[@]} -eq 1 ]]; then exec "$dir/rollback.sh"; fi
    [[ ${#words[@]} -eq 2 && "${words[1]}" == --restore-backup ]] || deny
    exec "$dir/rollback.sh" --restore-backup ;;
  status)
    [[ ${#words[@]} -eq 1 ]] || deny
    exec "$dir/status.sh" ;;
  *) deny ;;
esac
