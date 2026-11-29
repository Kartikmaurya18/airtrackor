#!/usr/bin/env bash
# Update AeroTrack on the server to the latest code on GitHub, keeping the data.
#     bash ~/airtrackor/deploy/update.sh            # latest main
#     bash ~/airtrackor/deploy/update.sh <commit>   # a specific version (roll back)
set -euo pipefail
cd "$(dirname "$0")/.."

target="${1:-}"
before=$(git rev-parse --short HEAD)
git fetch --quiet origin
if [ -n "$target" ]; then
  git checkout --quiet "$target"
else
  git checkout --quiet main
  git pull --ff-only --quiet
fi
after=$(git rev-parse --short HEAD)
echo "Version: $before -> $after"

export AEROTRACK_VERSION="$after"

# India's official boundary (Survey of India) only when switched on in .env; removed otherwise.
if grep -q '^SOI_BOUNDARY=on' .env 2>/dev/null; then
  bash deploy/fetch-soi-boundary.sh
else
  rm -f frontend/public/boundaries/india-soi.geojson
fi
sudo docker compose -f docker-compose.prod.yml up -d --build

echo "Waiting for the backend to be healthy..."
for _ in $(seq 1 60); do
  status=$(sudo docker inspect -f '{{.State.Health.Status}}' aerotrack-backend-1 2>/dev/null || true)
  if [ "$status" = "healthy" ]; then
    echo "Healthy. Running version $after."
    sudo docker image prune -f >/dev/null
    exit 0
  fi
  sleep 5
done
echo "Backend did not become healthy. Logs: sudo docker compose -f docker-compose.prod.yml logs --tail 100 backend"
echo "Roll back with: bash deploy/update.sh $before"
exit 1
