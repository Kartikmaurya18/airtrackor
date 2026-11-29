#!/usr/bin/env bash
# One-time setup of an Ubuntu 22.04/24.04 server for AeroTrack (written for Oracle Cloud Always Free, Ampere A1).
# Run as the default user (ubuntu), which has sudo:
#     bash server-setup.sh
# Safe to run again: each step checks what is already done. See docs/deploy-oracle.md.
set -euo pipefail

REPO_URL="${REPO_URL:-https://github.com/Kartikmaurya18/airtrackor.git}"
APP_DIR="${APP_DIR:-$HOME/airtrackor}"
SITE_ADDRESS="${SITE_ADDRESS:-}"   # optional: your domain; default is <public-ip>.sslip.io

step() { printf '\n== %s\n' "$*"; }

step "1/7 System updates and automatic security updates"
sudo apt-get update -y
sudo DEBIAN_FRONTEND=noninteractive apt-get upgrade -y
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y ca-certificates curl git unattended-upgrades
sudo dpkg-reconfigure -f noninteractive unattended-upgrades

step "2/7 Open ports 80 and 443 in the server's own firewall"
# Oracle's Ubuntu images ship iptables rules that reject everything except SSH. The cloud "security list"
# must ALSO allow 80/443 (see the guide); both are needed.
if sudo iptables -L INPUT -n | grep -q 'dpt:443'; then
  echo "already open"
else
  reject_line=$(sudo iptables -L INPUT --line-numbers -n | awk '/REJECT/ {print $1; exit}')
  if [ -n "${reject_line}" ]; then
    sudo iptables -I INPUT "${reject_line}" -p udp --dport 443 -j ACCEPT
    sudo iptables -I INPUT "${reject_line}" -p tcp -m state --state NEW --dport 443 -j ACCEPT
    sudo iptables -I INPUT "${reject_line}" -p tcp -m state --state NEW --dport 80 -j ACCEPT
    if command -v netfilter-persistent >/dev/null; then
      sudo netfilter-persistent save
    fi
    echo "opened 80/tcp, 443/tcp, 443/udp"
  else
    echo "no REJECT rule found: nothing to open"
  fi
fi

step "3/7 Swap (2 GB) so a memory spike cannot kill the database"
if [ "$(swapon --show | wc -l)" -eq 0 ]; then
  sudo fallocate -l 2G /swapfile
  sudo chmod 600 /swapfile
  sudo mkswap /swapfile
  sudo swapon /swapfile
  echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab >/dev/null
else
  echo "swap already present"
fi

step "4/7 Docker"
if ! command -v docker >/dev/null; then
  curl -fsSL https://get.docker.com -o /tmp/get-docker.sh   # Docker's official install script
  sudo sh /tmp/get-docker.sh
  sudo usermod -aG docker "$USER"
fi
sudo systemctl enable --now docker
DOCKER="sudo docker"   # the docker group only applies after logging in again

step "5/7 AeroTrack code"
if [ -d "$APP_DIR/.git" ]; then
  git -C "$APP_DIR" pull --ff-only
else
  git clone "$REPO_URL" "$APP_DIR"
fi
cd "$APP_DIR"

step "6/7 Settings (.env)"
if [ -f .env ]; then
  echo ".env exists: keeping it"
else
  if [ -z "$SITE_ADDRESS" ]; then
    ip=$(curl -fsS https://api.ipify.org)
    SITE_ADDRESS="${ip//./-}.sslip.io"   # free name for this IP; HTTPS works with it
  fi
  db_password=$(openssl rand -base64 24 | tr -d '/+=')
  site_password=$(openssl rand -base64 12 | tr -d '/+=')
  hash=$($DOCKER run --rm caddy:2-alpine caddy hash-password --plaintext "$site_password")
  umask 077
  cat > .env <<EOF
AEROTRACK_DB_PASSWORD=${db_password}
SITE_ADDRESS=${SITE_ADDRESS}
HTTP_PORT=80
HTTPS_PORT=443
AEROTRACK_PUBLIC_ORIGINS=https://${SITE_ADDRESS}
SITE_PASSWORD=on
BASIC_AUTH_USER=aerotrack
BASIC_AUTH_HASH='${hash}'
SOI_BOUNDARY=off
AEROTRACK_HISTORY_RETENTION=7d
BACKUP_KEEP_DAYS=7
EOF
  echo "created .env for https://${SITE_ADDRESS}"
  printf '\n   SITE LOGIN (shown once, write it down): user aerotrack, password %s\n' "$site_password"
fi

step "7/7 Build and start (the first build takes several minutes)"

# India's official boundary (Survey of India) only when switched on in .env; removed otherwise.
if grep -q '^SOI_BOUNDARY=on' .env 2>/dev/null; then
  bash deploy/fetch-soi-boundary.sh
else
  rm -f frontend/public/boundaries/india-soi.geojson
fi
$DOCKER compose -f docker-compose.prod.yml up -d --build
site=$(grep '^SITE_ADDRESS=' .env | cut -d= -f2)
for _ in $(seq 1 60); do
  status=$($DOCKER inspect -f '{{.State.Health.Status}}' aerotrack-backend-1 2>/dev/null || true)
  [ "$status" = "healthy" ] && break
  sleep 5
done
$DOCKER compose -f docker-compose.prod.yml ps
if [ "${status:-}" != "healthy" ]; then
  echo "The backend is not healthy yet. Logs: sudo docker compose -f docker-compose.prod.yml logs --tail 100 backend"
  exit 1
fi
printf '\nDone. Open https://%s (the HTTPS certificate can take a minute on first visit).\n' "$site"
printf 'Updates later: bash %s/deploy/update.sh\n' "$APP_DIR"
