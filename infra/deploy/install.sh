#!/usr/bin/env bash
# First-time setup of Zekey on a VPS that may already run other apps. Safe to run again (it only fills in what is
# missing and re-checks the settings). As root, from the checkout:
#
#   sudo git clone https://github.com/<owner>/<repository>.git /opt/zekey/app
#   sudo bash /opt/zekey/app/infra/deploy/install.sh
#
# It does NOT install or reconfigure Docker (the other app depends on it): it only checks that Docker and the
# Compose plugin are there and tells you how to get them if not. What it does:
#   - creates the system user "zekey" (member of the docker group) and gives it /opt/zekey and the checkout
#   - creates /opt/zekey/{backups,logs,secrets} with tight permissions
#   - copies zekey.env.example to /opt/zekey/zekey.env (once) and refuses to go on while CHANGE_ME values remain
#   - fixes the permissions of the key files in /opt/zekey/secrets (root:10001 0640; 10001 = the server's user)
#   - prints the nightly backup line for cron and the restricted authorized_keys line for the GitHub deploy key
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
source "$here/lib.sh"

[[ "$(id -u)" == 0 ]] || die "run as root: sudo bash $0"

# ---- prerequisites (checked, never installed) ---------------------------------------------------------------------
missing=0
if ! command -v docker >/dev/null 2>&1; then
  warn "Docker is not installed. Install Docker Engine: https://docs.docker.com/engine/install/ (then run this again)"
  missing=1
elif ! docker compose version >/dev/null 2>&1; then
  warn "the Docker Compose plugin is missing. On Debian/Ubuntu with Docker's apt repository: apt-get install docker-compose-plugin"
  missing=1
else
  cv="$(docker compose version --short 2>/dev/null | sed 's/^v//')"
  if ! printf '%s\n%s\n' 2.24.0 "$cv" | sort -V -C; then
    warn "Docker Compose $cv is too old (2.24 or newer needed): apt-get install --only-upgrade docker-compose-plugin"
    missing=1
  fi
fi
command -v git >/dev/null 2>&1 || { warn "git is missing: apt-get install git"; missing=1; }
(( missing == 0 )) || die "install the missing tools above, then run install.sh again"
git -c safe.directory="$ZEKEY_APP_DIR" -C "$ZEKEY_APP_DIR" rev-parse --git-dir >/dev/null 2>&1 || die "$ZEKEY_APP_DIR is not a git checkout (clone the repository there)"
info "Docker $(docker version --format '{{.Server.Version}}' 2>/dev/null || echo '?'), Compose $(docker compose version --short)"

# ---- user and folders ---------------------------------------------------------------------------------------------
getent group docker >/dev/null || die "there is no docker group; is Docker installed the standard way?"
if id zekey >/dev/null 2>&1; then
  info "user zekey exists"
else
  useradd --system --create-home --home-dir /home/zekey --shell /bin/bash --comment "Zekey deploy" zekey
  info "created user zekey"
fi
grep -qw docker <<< "$(id -nG zekey)" || { usermod -aG docker zekey; info "added zekey to the docker group"; }

install -d -o zekey -g zekey -m 0750 "$ZEKEY_HOME"
install -d -o zekey -g zekey -m 0700 "$ZEKEY_BACKUP_DIR"
install -d -o zekey -g zekey -m 0750 "$ZEKEY_LOG_DIR"
install -d -o root -g 10001 -m 0750 "$ZEKEY_SECRETS_DIR"
install -d -o zekey -g zekey -m 0700 /home/zekey/.ssh
[[ -e /home/zekey/.ssh/authorized_keys ]] || install -o zekey -g zekey -m 0600 /dev/null /home/zekey/.ssh/authorized_keys
touch "$ZEKEY_VERSIONS_FILE" && chown zekey:zekey "$ZEKEY_VERSIONS_FILE" && chmod 0640 "$ZEKEY_VERSIONS_FILE"
if [[ "$(stat -c %U "$ZEKEY_APP_DIR")" != zekey ]]; then
  chown -R zekey:zekey "$ZEKEY_APP_DIR"
  info "gave the checkout $ZEKEY_APP_DIR to zekey (deploy.sh moves it between tags)"
fi

# ---- secrets folder -----------------------------------------------------------------------------------------------
shopt -s nullglob
for f in "$ZEKEY_SECRETS_DIR"/*; do
  [[ -f "$f" ]] || continue
  chown root:10001 "$f"
  chmod 0640 "$f"
done
shopt -u nullglob

# ---- settings -----------------------------------------------------------------------------------------------------
if [[ ! -f "$ZEKEY_ENV_FILE" ]]; then
  install -o zekey -g zekey -m 0600 "$here/zekey.env.example" "$ZEKEY_ENV_FILE"
  info "created $ZEKEY_ENV_FILE from the template"
else
  chown zekey:zekey "$ZEKEY_ENV_FILE"
  chmod 0600 "$ZEKEY_ENV_FILE"
fi
left="$(env_placeholders)"
if [[ -n "$left" ]]; then
  echo
  echo "Fill in $ZEKEY_ENV_FILE (sudo -u zekey nano $ZEKEY_ENV_FILE); these still say CHANGE_ME:"
  # shellcheck disable=SC2086  # one name per word
  printf "  %s\n" $left
  echo
  die "settings incomplete: edit the file, then run install.sh again"
fi
for setting in ZEKEY_CLOUD_KMS_CREDENTIALS_FILE ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE; do
  path="$(env_get "$setting")"
  [[ -n "$path" ]] || continue
  [[ "$path" == /run/secrets/zekey/* ]] || die "$setting must be a path under /run/secrets/zekey/ (the server's view of $ZEKEY_SECRETS_DIR)"
  host="$ZEKEY_SECRETS_DIR/${path#/run/secrets/zekey/}"
  [[ -f "$host" ]] || die "$setting points at $path, so the file $host must exist: copy the key file there and run install.sh again"
done
info "the settings look complete"

# ---- what to add by hand ------------------------------------------------------------------------------------------
cat <<EOF

Next steps
----------
1. Nightly encrypted backup at 02:30 (before the 03:30 UTC key re-wrap job). The VPS clock zone is: $(cat /etc/timezone 2>/dev/null || date +%Z)
   (if it is not UTC, shift the hour). Run:  crontab -u zekey -e   and add the line:

   30 2 * * * $ZEKEY_APP_DIR/infra/deploy/backup.sh >> $ZEKEY_LOG_DIR/backup.log 2>&1

2. GitHub deploy key: make a key pair on your computer (ssh-keygen -t ed25519 -f zekey-deploy -N ""), put the
   private key in the GitHub secret ZEKEY_SSH_KEY, and add this ONE line to /home/zekey/.ssh/authorized_keys
   (replace the last part with the content of zekey-deploy.pub):

   command="$ZEKEY_APP_DIR/infra/deploy/ssh-gate.sh",no-port-forwarding,no-X11-forwarding,no-agent-forwarding,no-pty ssh-ed25519 AAAA...your-public-key... zekey-github-deploy

   The key can then only run "deploy <tag>", "rollback [--restore-backup]" and "status" (see ssh-gate.sh).
   ZEKEY_SSH_KNOWN_HOSTS for GitHub: ssh-keyscan -p <ssh port> <this server's address>   (run it from your computer)

3. First deploy (after the Release workflow built the tag):  sudo -u zekey $ZEKEY_APP_DIR/infra/deploy/deploy.sh v1.0.0
EOF
