#!/usr/bin/env bash
# Downloads India's official international boundary from Survey of India and converts it for the web map.
#
#   bash deploy/fetch-soi-boundary.sh
#
# Source: Survey of India, "International Boundary Vector data (Outline of India)", generalized at 1:16m,
# https://surveyofindia.gov.in/pages/outline-maps-of-india
#
# IMPORTANT: Survey of India's copyright policy requires its WRITTEN PERMISSION to reproduce its material, with the
# credit "Source: Survey of India, Government of India". So the converted file is NOT stored in Git (the repository
# is public), and a public site should only serve it once permission has been granted (docs/map-boundaries.md).
#
# Output: frontend/public/boundaries/india-soi.geojson (WGS84, simplified to about 250 m). The web map draws it when
# the file is present. Needs Docker (uses the official GDAL image).
set -euo pipefail

URL="${SOI_BOUNDARY_URL:-https://surveyofindia.gov.in/documents/Outline_of_India.zip}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="$ROOT/frontend/public/boundaries"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

echo "Downloading $URL"
curl -fsSL -A "aerotrack-boundary-fetch" "$URL" -o "$WORK/outline.zip"
(cd "$WORK" && unzip -q outline.zip)
shp="$(cd "$WORK" && find . -maxdepth 1 -name "*.shp" | head -1)"
[ -n "$shp" ] || { echo "No .shp in the download"; exit 1; }

# Docker needs a host path it understands; Git Bash on Windows uses /tmp-style paths, so convert them there.
host_work="$WORK"
if command -v cygpath >/dev/null; then
  host_work="$(cygpath -m "$WORK")"
fi

MSYS_NO_PATHCONV=1 docker run --rm -v "$host_work:/data" ghcr.io/osgeo/gdal:alpine-normal-latest \
  ogr2ogr -f GeoJSON -t_srs EPSG:4326 -simplify 250 -lco COORDINATE_PRECISION=5 \
  -select Country /data/india-soi.geojson "/data/${shp#./}"

mkdir -p "$OUT_DIR"
cp "$WORK/india-soi.geojson" "$OUT_DIR/india-soi.geojson"
echo "Wrote $OUT_DIR/india-soi.geojson ($(wc -c < "$OUT_DIR/india-soi.geojson") bytes)"
